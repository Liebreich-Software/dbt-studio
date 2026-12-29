// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Pure filesystem scanner for dbt_project.yml roots, manifests, and BYO dbt/dbtf executables.
 * Strictly local, depth-bounded, ignores vendor/virtualenv/cache directories.
 */
object DbtProjectScanner {

    const val DBT_PROJECT_FILE = "dbt_project.yml"
    private const val DEFAULT_MAX_DEPTH = 5

    private val IGNORED_DIRS = setOf(
        ".git", ".hg", ".svn", ".idea", ".vscode",
        ".venv", "venv", "env", ".tox", "__pycache__",
        "node_modules", "dbt_packages", "dbt_modules",
        "target", "logs", "build", "dist", ".gradle"
    )

    fun discoverProjectRoots(baseDir: Path, maxDepth: Int = DEFAULT_MAX_DEPTH): List<Path> {
        if (!Files.isDirectory(baseDir)) return emptyList()
        val roots = ArrayList<Path>()
        walk(baseDir.toAbsolutePath().normalize(), 0, maxDepth, roots)
        return roots.sorted()
    }

    private fun walk(dir: Path, depth: Int, maxDepth: Int, out: MutableList<Path>) {
        if (Files.isRegularFile(dir.resolve(DBT_PROJECT_FILE))) {
            out.add(dir)
            // Keep descending one level only? No: stop at a dbt root to avoid scanning huge model/data trees.
            return
        }
        if (depth >= maxDepth) return
        val stream = try {
            Files.list(dir)
        } catch (_: Exception) {
            return
        }
        stream.use { s ->
            for (child in s) {
                val name = child.fileName?.toString() ?: continue
                if (name in IGNORED_DIRS) continue
                if (Files.isDirectory(child) && !Files.isSymbolicLink(child)) {
                    walk(child, depth + 1, maxDepth, out)
                }
            }
        }
    }

    fun findLocalManifest(projectRoot: Path): Path? {
        val manifest = projectRoot.resolve("target").resolve("manifest.json")
        if (Files.isRegularFile(manifest)) return manifest
        val graphSummary = projectRoot.resolve("target").resolve("graph_summary.json")
        if (Files.isRegularFile(graphSummary)) return graphSummary
        return null
    }

    fun pathOfOrNull(raw: String?): Path? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.indexOf('\u0000') >= 0) return null
        return try {
            Path.of(trimmed)
        } catch (_: InvalidPathException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun stripSqlExtension(fileName: String): String =
        if (fileName.endsWith(".sql", ignoreCase = true)) fileName.dropLast(4) else fileName

    fun findProdStateManifest(projectRoot: Path, customStatePath: String? = null): Path? {
        if (!customStatePath.isNullOrBlank()) {
            val raw = pathOfOrNull(customStatePath)
            if (raw != null) {
                val resolved = if (raw.isAbsolute) raw else projectRoot.resolve(raw).normalize()
                if (Files.isRegularFile(resolved)) return resolved
                val nested = resolved.resolve("manifest.json")
                if (Files.isRegularFile(nested)) return nested
            }
        }
        val candidates = listOf(
            projectRoot.resolve("state").resolve("manifest.json"),
            projectRoot.resolve("prod_state").resolve("manifest.json"),
            projectRoot.resolve("target_prod").resolve("manifest.json")
        )
        return candidates.firstOrNull { Files.isRegularFile(it) }
    }

    fun findModelFileByName(projectRoot: Path, modelName: String, maxDepth: Int = 8): Path? {
        val modelsDir = projectRoot.resolve("models")
        if (!Files.isDirectory(modelsDir)) return null
        val target = "$modelName.sql"
        return findNamedFile(modelsDir, target, 0, maxDepth)
    }

    fun findSeedFileByName(projectRoot: Path, seedName: String, maxDepth: Int = 8): Path? {
        val seedsDir = projectRoot.resolve("seeds")
        if (!Files.isDirectory(seedsDir)) return null
        return findNamedFile(seedsDir, "$seedName.csv", 0, maxDepth)
    }

    private fun findNamedFile(dir: Path, fileName: String, depth: Int, maxDepth: Int): Path? {
        if (depth > maxDepth) return null
        val stream = try {
            Files.list(dir)
        } catch (_: Exception) {
            return null
        }
        stream.use { s ->
            val subdirs = ArrayList<Path>()
            for (child in s) {
                if (Files.isRegularFile(child) && child.fileName?.toString() == fileName) {
                    return child
                }
                if (Files.isDirectory(child) && !Files.isSymbolicLink(child) && child.fileName?.toString() !in IGNORED_DIRS) {
                    subdirs.add(child)
                }
            }
            for (sub in subdirs.sorted()) {
                findNamedFile(sub, fileName, depth + 1, maxDepth)?.let { return it }
            }
        }
        return null
    }

    /**
     * Locates BYO `dbt` or `dbtf` executable inside project virtualenvs, parent venvs, `~/.local/bin`, or PATH.
     * Supports Windows `.exe`/`.cmd`/`.bat` shims and avoids unstable Pythonid internal APIs.
     */
    fun guessDbtExecutable(
        projectRoot: Path,
        preferredEngine: DbtCliEngine = DbtCliEngine.DBT_CORE,
        strictEngine: Boolean = false,
        isWindows: Boolean = System.getProperty("os.name", "").lowercase().contains("win"),
        pathEnv: String = System.getenv("PATH").orEmpty(),
        userHome: String = System.getProperty("user.home").orEmpty()
    ): String? {
        val coreNames = if (isWindows) listOf("dbt.exe", "dbt.cmd", "dbt.bat") else listOf("dbt")
        val fusionNames = if (isWindows) listOf("dbtf.exe", "dbtf.cmd", "dbtf.bat") else listOf("dbtf")
        val names = when {
            strictEngine && preferredEngine == DbtCliEngine.DBT_FUSION -> fusionNames
            strictEngine && preferredEngine == DbtCliEngine.DBT_CORE -> coreNames
            preferredEngine == DbtCliEngine.DBT_FUSION -> fusionNames + coreNames
            else -> coreNames + fusionNames
        }
        val venvDirs = listOf(".venv", "venv", "env")
        val searchRoots = buildList {
            add(projectRoot)
            projectRoot.parent?.let { add(it) }
        }
        for (root in searchRoots) {
            for (venv in venvDirs) {
                val binDir = if (isWindows) root.resolve(venv).resolve("Scripts") else root.resolve(venv).resolve("bin")
                for (binName in names) {
                    val candidate = binDir.resolve(binName)
                    if (Files.isRegularFile(candidate) && (isWindows || Files.isExecutable(candidate))) {
                        return candidate.toAbsolutePath().normalize().toString()
                    }
                }
            }
        }
        if (userHome.isNotBlank()) {
            val localBin = pathOfOrNull(userHome)?.resolve(".local")?.resolve("bin")
            if (localBin != null) {
                for (binName in names) {
                    val candidate = localBin.resolve(binName)
                    if (Files.isRegularFile(candidate) && (isWindows || Files.isExecutable(candidate))) {
                        return candidate.toAbsolutePath().normalize().toString()
                    }
                }
            }
        }
        val sep = if (isWindows) ";" else ":"
        for (entry in pathEnv.split(sep)) {
            if (entry.isBlank()) continue
            val dir = pathOfOrNull(entry) ?: continue
            for (binName in names) {
                val candidate = dir.resolve(binName)
                if (Files.isRegularFile(candidate) && (isWindows || Files.isExecutable(candidate))) {
                    return candidate.toAbsolutePath().normalize().toString()
                }
            }
        }
        return null
    }
}
