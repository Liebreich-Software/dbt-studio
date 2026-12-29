// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class CompiledSqlLocatorTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun resolvesSourceVsLocalCompiledAndProdVsLocalDiff() {
        val modelDir = tempDir.resolve("models/marts")
        val targetCompiled = tempDir.resolve("target/compiled/acme/models/marts")
        Files.createDirectories(modelDir)
        Files.createDirectories(targetCompiled)

        Files.writeString(modelDir.resolve("orders.sql"), "select * from {{ ref('stg_orders') }}")
        Files.writeString(targetCompiled.resolve("orders.sql"), "select id, amount\nfrom analytics.stg_orders")

        val localManifest = DbtManifest.parseManifestJson(
            """
            {
              "metadata": {"project_name": "acme"},
              "nodes": {
                "model.acme.orders": {
                  "name": "orders",
                  "resource_type": "model",
                  "package_name": "acme",
                  "original_file_path": "models/marts/orders.sql",
                  "compiled_path": "target/compiled/acme/models/marts/orders.sql"
                }
              }
            }
            """.trimIndent()
        )
        val prodManifest = DbtManifest.parseManifestJson(
            """
            {
              "metadata": {"project_name": "acme"},
              "nodes": {
                "model.acme.orders": {
                  "name": "orders",
                  "resource_type": "model",
                  "package_name": "acme",
                  "original_file_path": "models/marts/orders.sql",
                  "compiled_code": "select id\nfrom analytics.stg_orders"
                }
              }
            }
            """.trimIndent()
        )

        val srcPair = CompiledSqlLocator.resolveSourceVsLocalCompiled(tempDir, localManifest, "models/marts/orders.sql")
        assertNotNull(srcPair)
        assertTrue(srcPair!!.leftSql.contains("ref('stg_orders')"))
        assertTrue(srcPair.rightSql.contains("amount"))

        val prodPair = CompiledSqlLocator.resolveProdVsLocalCompiled(
            projectRoot = tempDir,
            prodStateRoot = null,
            prodManifest = prodManifest,
            localManifest = localManifest,
            originalRelPath = "models/marts/orders.sql"
        )
        assertNotNull(prodPair)
        val summary = CompiledSqlLocator.summarizeDiff(prodPair!!.leftSql, prodPair.rightSql)
        assertFalse(summary.identical)
        assertEquals(1, summary.addedLines)
        assertEquals(1, summary.removedLines)

        assertTrue(CompiledSqlLocator.summarizeDiff("select 1", "select 1").identical)
    }

    @Test
    fun resolvesProdCompiledSqlFromCustomProdStateAndTargetProdDirs() {
        val localCompiled = tempDir.resolve("target/compiled/acme/models/orders.sql")
        val prodStateCompiled = tempDir.resolve("prod_state/compiled/acme/models/orders.sql")
        val targetProdCompiled = tempDir.resolve("target_prod/compiled/acme/models/orders.sql")
        Files.createDirectories(localCompiled.parent)
        Files.createDirectories(prodStateCompiled.parent)
        Files.createDirectories(targetProdCompiled.parent)
        Files.writeString(localCompiled, "select id, amount from raw")
        Files.writeString(prodStateCompiled, "select id from prod_state_raw")
        Files.writeString(targetProdCompiled, "select id from target_prod_raw")

        val manifestJson = """
            {
              "metadata": {"project_name": "acme"},
              "nodes": {
                "model.acme.orders": {
                  "name": "orders",
                  "resource_type": "model",
                  "package_name": "acme",
                  "original_file_path": "models/orders.sql",
                  "compiled_path": "target/compiled/acme/models/orders.sql"
                }
              }
            }
        """.trimIndent()
        val manifest = DbtManifest.parseManifestJson(manifestJson)

        val p1 = CompiledSqlLocator.resolveProdVsLocalCompiled(
            projectRoot = tempDir,
            prodStateRoot = tempDir.resolve("prod_state"),
            prodManifest = manifest,
            localManifest = manifest,
            originalRelPath = "models/orders.sql"
        )
        assertNotNull(p1)
        assertEquals("select id from prod_state_raw", p1!!.leftSql)

        val p2 = CompiledSqlLocator.resolveProdVsLocalCompiled(
            projectRoot = tempDir,
            prodStateRoot = tempDir.resolve("target_prod"),
            prodManifest = manifest,
            localManifest = manifest,
            originalRelPath = "models/orders.sql"
        )
        assertNotNull(p2)
        assertEquals("select id from target_prod_raw", p2!!.leftSql)
    }

    @Test
    fun resolvesProdCompiledSqlFromSiblingStateDirFallback() {
        val localCompiled = tempDir.resolve("target/compiled/acme/models/orders.sql")
        val siblingStateCompiled = tempDir.resolve("state/compiled/acme/models/orders.sql")
        val customMetaDir = tempDir.resolve("ci_meta")
        Files.createDirectories(localCompiled.parent)
        Files.createDirectories(siblingStateCompiled.parent)
        Files.createDirectories(customMetaDir)
        Files.writeString(localCompiled, "select 2")
        Files.writeString(siblingStateCompiled, "select 1 /* sibling state */")

        val manifest = DbtManifest.parseManifestJson(
            """
            {
              "metadata": {"project_name": "acme"},
              "nodes": {
                "model.acme.orders": {
                  "name": "orders",
                  "resource_type": "model",
                  "package_name": "acme",
                  "original_file_path": "models/orders.sql"
                }
              }
            }
            """.trimIndent()
        )
        val pair = CompiledSqlLocator.resolveProdVsLocalCompiled(
            projectRoot = tempDir,
            prodStateRoot = customMetaDir,
            prodManifest = manifest,
            localManifest = manifest,
            originalRelPath = "models/orders.sql"
        )
        assertNotNull(pair)
        assertEquals("select 1 /* sibling state */", pair!!.leftSql)
    }

    @Test
    fun blocksPathTraversalAttacks() {
        assertNull(CompiledSqlLocator.resolveSafely(tempDir, "../../etc/passwd"))
        assertNull(CompiledSqlLocator.resolveSafely(tempDir, "/etc/passwd"))
        assertNull(CompiledSqlLocator.resolveSafely(tempDir, "\\\\server\\share\\secret"))
        assertNull(CompiledSqlLocator.resolveSafely(tempDir, "C:\\Windows\\win.ini"))
        assertNull(CompiledSqlLocator.resolveSafely(tempDir, "models/a\u0000.sql"))
    }

    @Test
    fun blocksSymlinkEscapeInsideTargetDirectory() {
        val projectRoot = tempDir.resolve("proj")
        val outsideSecret = tempDir.resolve("outside_secret.txt")
        val targetCompiledDir = projectRoot.resolve("target/compiled/acme/models")
        Files.createDirectories(targetCompiledDir)
        Files.writeString(outsideSecret, "TOP_SECRET_SSH_KEY")
        val evilLink = targetCompiledDir.resolve("evil.sql")
        Files.createSymbolicLink(evilLink, outsideSecret)

        assertNull(
            CompiledSqlLocator.resolveSafely(projectRoot, "target/compiled/acme/models/evil.sql"),
            "Symlink escaping project root must be blocked!"
        )
    }

    @Test
    fun blocksSymlinkedParentDirectoryEscape() {
        val projectRoot = tempDir.resolve("proj2")
        val outsideDir = tempDir.resolve("outside_dir")
        val targetDir = projectRoot.resolve("target")
        Files.createDirectories(outsideDir)
        Files.createDirectories(targetDir)
        Files.createSymbolicLink(targetDir.resolve("linked_out"), outsideDir)

        assertNull(
            CompiledSqlLocator.resolveSafely(projectRoot, "target/linked_out/future.sql"),
            "Path beneath symlinked escaping parent directory must be blocked!"
        )
    }
}
