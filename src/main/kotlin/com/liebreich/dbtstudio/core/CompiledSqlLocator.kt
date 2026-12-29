// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import java.nio.file.Files
import java.nio.file.Path

data class ResolvedSqlPair(
    val leftTitle: String,
    val leftSql: String,
    val leftSource: String,
    val rightTitle: String,
    val rightSql: String,
    val rightSource: String
)

data class SqlDiffSummary(
    val identical: Boolean,
    val addedLines: Int,
    val removedLines: Int,
    val unifiedDiff: String
)

/**
 * Resolves local Jinja source SQL, local compiled SQL, and prod compiled SQL strictly within
 * allowed project/state boundaries (path-traversal hardened).
 */
object CompiledSqlLocator {

    fun findCompiledSql(
        projectRoot: Path,
        manifest: DbtManifest?,
        node: DbtNode?,
        originalRelPath: String,
        targetDirName: String = "target"
    ): Pair<String, String>? {
        val normRoot = projectRoot.toAbsolutePath().normalize()
        val normRel = DbtManifest.normalizeRelPath(originalRelPath)

        // 1. Check node.compiledPath inside projectRoot (or remapped under targetDirName)
        if (node?.compiledPath != null) {
            val rawCompiled = node.compiledPath.replace('\\', '/')
            val remapped = if (targetDirName != "target" && rawCompiled.startsWith("target/")) {
                "$targetDirName/${rawCompiled.removePrefix("target/")}"
            } else {
                rawCompiled
            }
            resolveSafely(normRoot, remapped)?.takeIf { Files.isRegularFile(it) }?.let {
                return Files.readString(it, Charsets.UTF_8) to it.toString()
            }
        }

        // 2. Check conventional <targetDirName>/compiled/<pkg>/<originalRelPath>
        val pkg = node?.packageName?.takeIf { it.isNotBlank() } ?: manifest?.metadata?.projectName.orEmpty()
        if (pkg.isNotEmpty() && normRel.isNotEmpty()) {
            val candidate = "$targetDirName/compiled/$pkg/$normRel"
            resolveSafely(normRoot, candidate)?.takeIf { Files.isRegularFile(it) }?.let {
                return Files.readString(it, Charsets.UTF_8) to it.toString()
            }
        }

        // 3. Fallback to embedded compiled_code in manifest.json
        if (!node?.compiledCode.isNullOrBlank()) {
            return node.compiledCode to "manifest.json:${node.uniqueId} (compiled_code)"
        }

        return null
    }

    fun resolveSourceVsLocalCompiled(
        projectRoot: Path,
        localManifest: DbtManifest?,
        originalRelPath: String
    ): ResolvedSqlPair? {
        val normRoot = projectRoot.toAbsolutePath().normalize()
        val normRel = DbtManifest.normalizeRelPath(originalRelPath)
        val sourceFile = resolveSafely(normRoot, normRel) ?: return null
        val node = localManifest?.findByOriginalPath(normRel)
        val sourceSql = when {
            Files.isRegularFile(sourceFile) -> Files.readString(sourceFile, Charsets.UTF_8)
            node != null && node.rawCode.isNotEmpty() -> node.rawCode
            else -> return null
        }
        val compiled = findCompiledSql(normRoot, localManifest, node, normRel, "target") ?: return null
        return ResolvedSqlPair(
            leftTitle = "Source Jinja: $normRel",
            leftSql = sourceSql,
            leftSource = if (Files.isRegularFile(sourceFile)) sourceFile.toString() else "manifest.json:${node?.uniqueId}",
            rightTitle = "Local Compiled SQL: $normRel",
            rightSql = compiled.first,
            rightSource = compiled.second
        )
    }

    fun findCompiledSqlInArtifactDir(
        artifactDir: Path,
        manifest: DbtManifest?,
        node: DbtNode?,
        originalRelPath: String
    ): Pair<String, String>? {
        val normDir = artifactDir.toAbsolutePath().normalize()
        val normRel = DbtManifest.normalizeRelPath(originalRelPath)

        // 1. Check node.compiledPath stripped of leading target/ or state/ inside artifactDir directly
        if (node?.compiledPath != null) {
            val rawCompiled = node.compiledPath.replace('\\', '/')
            val stripped = when {
                rawCompiled.startsWith("target/") -> rawCompiled.removePrefix("target/")
                rawCompiled.startsWith("state/") -> rawCompiled.removePrefix("state/")
                else -> rawCompiled
            }
            resolveSafely(normDir, stripped)?.takeIf { Files.isRegularFile(it) }?.let {
                return Files.readString(it, Charsets.UTF_8) to it.toString()
            }
            if (stripped != rawCompiled) {
                resolveSafely(normDir, rawCompiled)?.takeIf { Files.isRegularFile(it) }?.let {
                    return Files.readString(it, Charsets.UTF_8) to it.toString()
                }
            }
        }

        // 2. Check conventional <artifactDir>/compiled/<pkg>/<originalRelPath>
        val pkg = node?.packageName?.takeIf { it.isNotBlank() } ?: manifest?.metadata?.projectName.orEmpty()
        if (pkg.isNotEmpty() && normRel.isNotEmpty()) {
            val candidate = "compiled/$pkg/$normRel"
            resolveSafely(normDir, candidate)?.takeIf { Files.isRegularFile(it) }?.let {
                return Files.readString(it, Charsets.UTF_8) to it.toString()
            }
        }

        return null
    }

    fun resolveProdVsLocalCompiled(
        projectRoot: Path,
        prodStateRoot: Path?,
        prodManifest: DbtManifest?,
        localManifest: DbtManifest?,
        originalRelPath: String,
        uniqueIdOverride: String? = null
    ): ResolvedSqlPair? {
        val normRel = DbtManifest.normalizeRelPath(originalRelPath)
        val localNode = uniqueIdOverride?.let { localManifest?.nodes?.get(it) }
            ?: localManifest?.findByOriginalPath(normRel)
        val prodNode = uniqueIdOverride?.let { prodManifest?.nodes?.get(it) }
            ?: localNode?.uniqueId?.let { prodManifest?.nodes?.get(it) }
            ?: prodManifest?.findByOriginalPath(normRel)

        val effectiveRel = localNode?.originalFilePath?.takeIf { it.isNotBlank() }
            ?: prodNode?.originalFilePath?.takeIf { it.isNotBlank() }
            ?: normRel

        val prodCompiled = if (prodStateRoot != null) {
            val normProdDir = prodStateRoot.toAbsolutePath().normalize()
            findCompiledSqlInArtifactDir(normProdDir, prodManifest, prodNode, effectiveRel)
                ?: normProdDir.parent?.let { parentDir ->
                    if (normProdDir.fileName?.toString() != "state" && Files.isDirectory(parentDir.resolve("state"))) {
                        findCompiledSql(parentDir, prodManifest, prodNode, effectiveRel, "state")
                    } else {
                        null
                    }
                }
                ?: findCompiledSql(normProdDir, prodManifest, prodNode, effectiveRel, "state")
                ?: prodNode?.compiledCode?.takeIf { it.isNotBlank() }?.let { it to "state/manifest.json:${prodNode.uniqueId}" }
                ?: prodNode?.rawCode?.takeIf { it.isNotBlank() }?.let { it to "state/manifest.json:${prodNode.uniqueId} (raw_code)" }
        } else {
            prodNode?.compiledCode?.takeIf { it.isNotBlank() }?.let { it to "state/manifest.json:${prodNode.uniqueId}" }
                ?: prodNode?.rawCode?.takeIf { it.isNotBlank() }?.let { it to "state/manifest.json:${prodNode.uniqueId} (raw_code)" }
        } ?: return null

        val localCompiled = findCompiledSql(projectRoot, localManifest, localNode, effectiveRel, "target")
            ?: localNode?.rawCode?.takeIf { it.isNotBlank() }?.let { it to "target/manifest.json:${localNode.uniqueId} (raw_code)" }
            ?: return null

        return ResolvedSqlPair(
            leftTitle = "Prod Compiled SQL: $effectiveRel",
            leftSql = prodCompiled.first,
            leftSource = prodCompiled.second,
            rightTitle = "Local Compiled SQL: $effectiveRel",
            rightSql = localCompiled.first,
            rightSource = localCompiled.second
        )
    }

    /**
     * Resolves a relative path safely inside [root], blocking traversal attacks (`../`, absolute/UNC escapes,
     * Windows drive letters, NUL bytes, and symlink escapes via `toRealPath()` containment checks).
     */
    fun resolveSafely(root: Path, relativePath: String): Path? {
        if (relativePath.isBlank() || relativePath.indexOf('\u0000') >= 0) return null
        val cleaned = relativePath.replace('\\', '/')
        if (cleaned.startsWith("/") || cleaned.matches(Regex("^[A-Za-z]:.*"))) return null
        val normRoot = root.toAbsolutePath().normalize()
        val candidate = normRoot.resolve(cleaned).normalize()
        if (!candidate.startsWith(normRoot)) return null

        val realRoot = try {
            if (Files.exists(normRoot)) normRoot.toRealPath() else return candidate
        } catch (_: Exception) {
            return null
        }

        // Canonical check for existing targets AND symlinks (including broken symlinks & symlinked parent dirs)
        if (Files.exists(candidate) || Files.isSymbolicLink(candidate)) {
            val realCandidate = try {
                candidate.toRealPath()
            } catch (_: Exception) {
                return null
            }
            if (!realCandidate.startsWith(realRoot)) return null
            return candidate
        }

        var ancestor: Path? = candidate.parent
        while (ancestor != null && ancestor.startsWith(normRoot)) {
            if (Files.exists(ancestor) || Files.isSymbolicLink(ancestor)) {
                val realAncestor = try {
                    ancestor.toRealPath()
                } catch (_: Exception) {
                    return null
                }
                if (!realAncestor.startsWith(realRoot)) return null
                break
            }
            if (ancestor == normRoot) break
            ancestor = ancestor.parent
        }
        return candidate
    }

    /**
     * Lightweight LCS line diff for summary KPIs & unit verification (bounded to avoid O(n^2) on huge files).
     */
    fun summarizeDiff(left: String, right: String, maxLines: Int = 600): SqlDiffSummary {
        val normL = left.replace("\r\n", "\n")
        val normR = right.replace("\r\n", "\n")
        if (normL == normR) {
            return SqlDiffSummary(identical = true, addedLines = 0, removedLines = 0, unifiedDiff = "")
        }
        val a = normL.split('\n')
        val b = normR.split('\n')
        if (a.size > maxLines || b.size > maxLines) {
            val aCounts = a.groupingBy { it }.eachCount()
            val bCounts = b.groupingBy { it }.eachCount()
            var added = 0
            var removed = 0
            for (k in (aCounts.keys + bCounts.keys)) {
                val delta = (bCounts[k] ?: 0) - (aCounts[k] ?: 0)
                if (delta > 0) added += delta else removed -= delta
            }
            return SqlDiffSummary(
                identical = false,
                addedLines = added,
                removedLines = removed,
                unifiedDiff = "(Diff truncated for preview: ${a.size} vs ${b.size} lines; open native IDE Diff viewer for full comparison.)"
            )
        }

        val m = a.size
        val n = b.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        var i = 0
        var j = 0
        var added = 0
        var removed = 0
        val sb = StringBuilder()
        while (i < m || j < n) {
            when {
                i < m && j < n && a[i] == b[j] -> {
                    sb.append(' ').append(a[i]).append('\n')
                    i++
                    j++
                }
                j < n && (i == m || dp[i][j + 1] >= dp[i + 1][j]) -> {
                    sb.append('+').append(b[j]).append('\n')
                    added++
                    j++
                }
                else -> {
                    sb.append('-').append(a[i]).append('\n')
                    removed++
                    i++
                }
            }
        }
        return SqlDiffSummary(
            identical = false,
            addedLines = added,
            removedLines = removed,
            unifiedDiff = sb.toString().trimEnd()
        )
    }
}
