// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.intellij

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.liebreich.dbtstudio.core.DbtCliEngine
import com.liebreich.dbtstudio.core.DbtManifest
import com.liebreich.dbtstudio.core.DbtProjectScanner
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Project-scoped dbt Studio settings & mtime/VFS-cached root/executable/manifest loader.
 * Uses stable PersistentStateComponent (no brittle WorkspaceModel internal codegen).
 * Never performs recursive filesystem walks on the EDT.
 */
@Service(Service.Level.PROJECT)
@State(name = "DbtStudioSettings", storages = [Storage("dbtStudio.xml")])
class DbtStudioProjectService(private val project: Project) :
    PersistentStateComponent<DbtStudioProjectService.State>, Disposable {

    class State {
        var projectRootOverride: String = ""
        var dbtExecutableOverride: String = ""
        var localManifestOverride: String = ""
        var prodStatePath: String = ""
        var defaultTarget: String = ""
        var preferDbtFusion: Boolean = false
        var welcomeShown: Boolean = false
    }

    private var state = State()
    private val manifestCache = ConcurrentHashMap<Path, CachedManifest>()
    private val rootsCache = AtomicReference<CachedRoots?>(null)
    private val executableCache = ConcurrentHashMap<ExecutableCacheKey, CachedExecutable>()

    private data class CachedManifest(
        val mtimeMs: Long,
        val sizeBytes: Long,
        val manifest: DbtManifest
    )

    private data class CachedRoots(
        val basePath: String,
        val scannedAtMs: Long,
        val roots: List<Path>
    )

    private data class ExecutableCacheKey(
        val rootPath: String,
        val engine: DbtCliEngine,
        val strictEngine: Boolean,
        val overridePath: String
    )

    private data class CachedExecutable(
        val resolvedAtMs: Long,
        val executable: String
    )

    init {
        val connection = project.messageBus.connect(this)
        connection.subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                for (event in events) {
                    val path = event.path
                    if (path.endsWith("/${DbtProjectScanner.DBT_PROJECT_FILE}") ||
                        path.endsWith("\\${DbtProjectScanner.DBT_PROJECT_FILE}") ||
                        path == DbtProjectScanner.DBT_PROJECT_FILE
                    ) {
                        rootsCache.set(null)
                        executableCache.clear()
                        return
                    }
                    if (path.endsWith("/manifest.json") || path.endsWith("/graph_summary.json") ||
                        path.endsWith("\\manifest.json") || path.endsWith("\\graph_summary.json")
                    ) {
                        manifestCache.clear()
                    }
                }
            }
        })
    }

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
        clearCache()
    }

    fun clearCache() {
        manifestCache.clear()
        rootsCache.set(null)
        executableCache.clear()
    }

    /**
     * Non-blocking lookup suitable for EDT and `AnAction.update()`.
     * Never triggers a recursive filesystem walk.
     */
    fun getCachedProjectRoot(): Path? {
        val override = state.projectRootOverride.trim()
        if (override.isNotEmpty()) {
            val p = DbtProjectScanner.pathOfOrNull(override)
            val base = DbtProjectScanner.pathOfOrNull(project.basePath)
            if (p != null) {
                return if (p.isAbsolute || base == null) p.toAbsolutePath().normalize()
                else base.resolve(p).toAbsolutePath().normalize()
            }
        }
        return rootsCache.get()?.roots?.firstOrNull()
    }

    fun hasCachedRootScan(): Boolean = rootsCache.get() != null

    /**
     * Fast, pure-VFS check (no `Files.list()` disk walk) indicating whether [vf] sits inside a dbt project.
     */
    fun isFileInDbtProjectFast(vf: VirtualFile): Boolean {
        val cachedRoot = getCachedProjectRoot()
        if (cachedRoot != null) {
            val nio = try { vf.toNioPath() } catch (_: Exception) { null }
            if (nio != null && relativePathInsideProject(cachedRoot, nio) != null) return true
        }
        val boundary = DbtProjectScanner.pathOfOrNull(project.basePath)?.toAbsolutePath()?.normalize()
        return hasDbtProjectAncestorVfs(vf, boundary)
    }

    fun discoveredRoots(forceRefresh: Boolean = false): List<Path> {
        val basePathStr = project.basePath ?: return emptyList()
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            rootsCache.get()?.let { cached ->
                if (cached.basePath == basePathStr && now - cached.scannedAtMs < ROOT_CACHE_TTL_MS) {
                    return cached.roots
                }
            }
        }
        val basePath = DbtProjectScanner.pathOfOrNull(basePathStr) ?: return emptyList()
        val discovered = DbtProjectScanner.discoverProjectRoots(basePath)
        rootsCache.set(CachedRoots(basePathStr, now, discovered))
        return discovered
    }

    /**
     * Call on a background thread. Resolves and caches the active dbt project root.
     */
    fun resolveProjectRoot(forceRefresh: Boolean = false): Path? {
        val override = state.projectRootOverride.trim()
        if (override.isNotEmpty()) {
            val p = DbtProjectScanner.pathOfOrNull(override)
            val base = DbtProjectScanner.pathOfOrNull(project.basePath)
            if (p != null) {
                val resolved = if (p.isAbsolute || base == null) p else base.resolve(p)
                if (Files.isDirectory(resolved)) return resolved.toAbsolutePath().normalize()
            }
        }
        return discoveredRoots(forceRefresh).firstOrNull()
    }

    /**
     * Call on a background thread. Resolves BYO `dbt`/`dbtf` respecting venvs, `~/.local/bin`, and `$PATH`.
     */
    fun resolveDbtExecutable(
        root: Path? = resolveProjectRoot(),
        preferredEngine: DbtCliEngine = if (state.preferDbtFusion) DbtCliEngine.DBT_FUSION else DbtCliEngine.DBT_CORE,
        strictEngine: Boolean = state.preferDbtFusion,
        ignoreSettingsOverride: Boolean = false,
        forceRefresh: Boolean = false
    ): String {
        val override = if (ignoreSettingsOverride) "" else state.dbtExecutableOverride.trim()
        if (override.isNotEmpty()) return override

        val key = ExecutableCacheKey(
            rootPath = root?.toAbsolutePath()?.normalize()?.toString().orEmpty(),
            engine = preferredEngine,
            strictEngine = strictEngine,
            overridePath = override
        )
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            executableCache[key]?.let { cached ->
                if (now - cached.resolvedAtMs < EXEC_CACHE_TTL_MS) return cached.executable
            }
        }
        val found = if (root != null) {
            DbtProjectScanner.guessDbtExecutable(
                projectRoot = root,
                preferredEngine = preferredEngine,
                strictEngine = strictEngine
            )
        } else {
            val fallbackBase = DbtProjectScanner.pathOfOrNull(project.basePath)
            fallbackBase?.let {
                DbtProjectScanner.guessDbtExecutable(
                    projectRoot = it,
                    preferredEngine = preferredEngine,
                    strictEngine = strictEngine
                )
            }
        }
        val resolved = found ?: preferredEngine.binary
        executableCache[key] = CachedExecutable(now, resolved)
        return resolved
    }

    fun resolveLocalManifestPath(root: Path? = resolveProjectRoot()): Path? {
        val override = state.localManifestOverride.trim()
        if (override.isNotEmpty()) {
            val raw = DbtProjectScanner.pathOfOrNull(override)
            val base = DbtProjectScanner.pathOfOrNull(project.basePath)
            if (raw != null) {
                val resolved = when {
                    raw.isAbsolute -> raw
                    root != null -> root.resolve(raw).normalize()
                    base != null -> base.resolve(raw).normalize()
                    else -> raw
                }
                if (Files.isRegularFile(resolved)) return resolved
            }
        }
        if (root == null) return null
        return DbtProjectScanner.findLocalManifest(root)
    }

    fun resolveProdStateManifestPath(root: Path? = resolveProjectRoot()): Path? {
        if (root == null && state.prodStatePath.isBlank()) return null
        if (root != null) {
            return DbtProjectScanner.findProdStateManifest(root, state.prodStatePath)
        }
        val raw = DbtProjectScanner.pathOfOrNull(state.prodStatePath) ?: return null
        return when {
            Files.isRegularFile(raw) -> raw
            Files.isRegularFile(raw.resolve("manifest.json")) -> raw.resolve("manifest.json")
            else -> null
        }
    }

    fun loadLocalManifest(forceRefresh: Boolean = false): Pair<Path, DbtManifest>? {
        val path = resolveLocalManifestPath() ?: return null
        return loadCached(path, forceRefresh)?.let { path to it }
    }

    fun loadProdManifest(forceRefresh: Boolean = false): Pair<Path, DbtManifest>? {
        val path = resolveProdStateManifestPath() ?: return null
        return loadCached(path, forceRefresh)?.let { path to it }
    }

    private fun loadCached(path: Path, forceRefresh: Boolean): DbtManifest? {
        if (!Files.isRegularFile(path)) return null
        val norm = path.toAbsolutePath().normalize()
        val mtime = try { Files.getLastModifiedTime(norm).toMillis() } catch (_: Exception) { return null }
        val size = try { Files.size(norm) } catch (_: Exception) { return null }
        if (!forceRefresh) {
            manifestCache[norm]?.let {
                if (it.mtimeMs == mtime && it.sizeBytes == size) return it.manifest
            }
        }
        val parsed = DbtManifest.loadFromFile(norm)
        manifestCache[norm] = CachedManifest(mtime, size, parsed)
        return parsed
    }

    fun relativePathInsideProject(root: Path, filePath: Path): String? {
        val normRoot = root.toAbsolutePath().normalize()
        val normFile = filePath.toAbsolutePath().normalize()
        return if (normFile.startsWith(normRoot)) {
            normRoot.relativize(normFile).toString().replace('\\', '/')
        } else {
            null
        }
    }

    override fun dispose() {
        clearCache()
    }

    companion object {
        private const val ROOT_CACHE_TTL_MS = 60_000L
        private const val EXEC_CACHE_TTL_MS = 60_000L
        private const val MAX_ANCESTOR_HOPS = 8

        fun getInstance(project: Project): DbtStudioProjectService = project.service()

        fun hasDbtProjectAncestorVfs(file: VirtualFile, boundaryRoot: Path?, maxHops: Int = MAX_ANCESTOR_HOPS): Boolean {
            var dir: VirtualFile? = if (file.isDirectory) file else file.parent
            var hops = 0
            while (dir != null && hops <= maxHops) {
                if (dir.findChild(DbtProjectScanner.DBT_PROJECT_FILE) != null) {
                    return true
                }
                if (boundaryRoot != null) {
                    val dirNio = try { dir.toNioPath().toAbsolutePath().normalize() } catch (_: Exception) { null }
                    if (dirNio != null && dirNio == boundaryRoot) {
                        return false
                    }
                    if (dirNio != null && !dirNio.startsWith(boundaryRoot)) {
                        return false
                    }
                }
                dir = dir.parent
                hops++
            }
            return false
        }
    }
}
