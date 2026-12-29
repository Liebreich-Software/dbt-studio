// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path

class DbtManifestTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun parsesV12ManifestAndResolvesLineageRefsAndSources() {
        val json = """
            {
              "metadata": {
                "dbt_schema_version": "https://schemas.getdbt.com/dbt/manifest/v12.json",
                "dbt_version": "1.9.0",
                "project_name": "acme_analytics",
                "adapter_type": "snowflake"
              },
              "nodes": {
                "model.acme_analytics.stg_orders": {
                  "name": "stg_orders",
                  "resource_type": "model",
                  "package_name": "acme_analytics",
                  "original_file_path": "models/staging/stg_orders.sql",
                  "compiled_path": "target/compiled/acme_analytics/models/staging/stg_orders.sql",
                  "raw_code": "select * from {{ source('raw', 'orders') }}",
                  "compiled_code": "select * from raw.orders",
                  "checksum": {"name": "sha256", "checksum": "aaa111"},
                  "config": {"materialized": "view"},
                  "depends_on": {"nodes": ["source.acme_analytics.raw.orders"]}
                },
                "model.acme_analytics.mart_revenue": {
                  "name": "mart_revenue",
                  "resource_type": "model",
                  "package_name": "acme_analytics",
                  "original_file_path": "models/marts/mart_revenue.sql",
                  "checksum": {"name": "sha256", "checksum": "bbb222"},
                  "config": {"materialized": "table"},
                  "depends_on": {"nodes": ["model.acme_analytics.stg_orders"]}
                }
              },
              "sources": {
                "source.acme_analytics.raw.orders": {
                  "name": "orders",
                  "source_name": "raw",
                  "resource_type": "source",
                  "package_name": "acme_analytics",
                  "original_file_path": "models/staging/sources.yml"
                }
              },
              "exposures": {
                "exposure.acme_analytics.exec_dashboard": {
                  "name": "exec_dashboard",
                  "resource_type": "exposure",
                  "type": "dashboard",
                  "owner": {"name": "Finance"},
                  "depends_on": {"nodes": ["model.acme_analytics.mart_revenue"]}
                }
              },
              "parent_map": {
                "model.acme_analytics.stg_orders": ["source.acme_analytics.raw.orders"],
                "model.acme_analytics.mart_revenue": ["model.acme_analytics.stg_orders"],
                "exposure.acme_analytics.exec_dashboard": ["model.acme_analytics.mart_revenue"]
              },
              "child_map": {
                "source.acme_analytics.raw.orders": ["model.acme_analytics.stg_orders"],
                "model.acme_analytics.stg_orders": ["model.acme_analytics.mart_revenue"],
                "model.acme_analytics.mart_revenue": ["exposure.acme_analytics.exec_dashboard"]
              }
            }
        """.trimIndent()

        val manifest = DbtManifest.parseManifestJson(json)
        assertEquals("acme_analytics", manifest.metadata.projectName)
        assertEquals(4, manifest.nodes.size)
        assertNotNull(manifest.findModel("stg_orders"))
        assertNotNull(manifest.findSource("raw", "orders"))

        val lineage = manifest.lineageFor("model.acme_analytics.stg_orders")
        assertEquals(1, lineage.upstream.size)
        assertEquals("source.acme_analytics.raw.orders", lineage.upstream[0].uniqueId)
        assertEquals(2, lineage.downstream.size)
        assertEquals("model.acme_analytics.mart_revenue", lineage.downstream[0].uniqueId)
        assertEquals(1, lineage.downstream[0].depth)
        assertEquals("exposure.acme_analytics.exec_dashboard", lineage.downstream[1].uniqueId)
        assertEquals(2, lineage.downstream[1].depth)
    }

    @Test
    fun parsesLegacyGraphSummaryAndSurvivesCycles() {
        val summary = """
            {
              "linked": {
                "0": {"name": "model.pkg.a", "type": "model", "succ": [1]},
                "1": {"name": "model.pkg.b", "type": "model", "succ": [0]}
              }
            }
        """.trimIndent()
        val manifest = DbtManifest.parseGraphSummaryJson(summary)
        assertEquals(DbtManifest.SourceKind.GRAPH_SUMMARY_JSON, manifest.sourceKind)
        val view = manifest.lineageFor("model.pkg.a", maxDepth = 10)
        assertEquals(1, view.downstream.size)
        assertTrue(view.downstream.any { it.uniqueId == "model.pkg.b" })
    }

    @Test
    fun preIndexesSortedNodesAndNormalizedPaths() {
        val manifest = DbtManifest.parseManifestJson(
            """
            {
              "metadata": {"project_name": "acme"},
              "nodes": {
                "model.acme.z_last": {"name": "z_last", "resource_type": "model", "original_file_path": "models\\z_last.sql"},
                "model.acme.a_first": {"name": "a_first", "resource_type": "model", "original_file_path": "./models/a_first.sql"}
              }
            }
            """.trimIndent()
        )
        assertEquals(listOf("model.acme.a_first", "model.acme.z_last"), manifest.sortedNodes.map { it.uniqueId })
        assertEquals("model.acme.z_last", manifest.findByOriginalPath("models/z_last.sql")?.uniqueId)
        assertEquals("model.acme.a_first", manifest.findByOriginalPath("models/a_first.sql")?.uniqueId)
    }

    @Test
    fun parsesManifestWithUtf8BomFromFile() {
        val file = tempDir.resolve("manifest.json")
        Files.writeString(file, "\uFEFF{\"metadata\":{\"project_name\":\"win_proj\"},\"nodes\":{}}", Charsets.UTF_8)
        val manifest = DbtManifest.loadFromFile(file)
        assertEquals("win_proj", manifest.metadata.projectName)
    }

    @Test
    fun rejectsOversizedManifestBeforeReadingIntoMemory() {
        val sparse = tempDir.resolve("huge_manifest.json")
        RandomAccessFile(sparse.toFile(), "rw").use { raf ->
            raf.setLength(DbtManifest.MAX_MANIFEST_BYTES + 1L)
        }
        val ex = assertThrows(IllegalArgumentException::class.java) {
            DbtManifest.loadFromFile(sparse)
        }
        assertTrue(ex.message!!.contains("safety limit"))
    }
}
