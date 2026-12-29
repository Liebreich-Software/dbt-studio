// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ManifestImpactAnalyzerTest {

    private fun manifest(
        stgChecksum: String = "hash_v1",
        stgMat: String = "view",
        martDesc: String = "Revenue mart",
        includeLegacy: Boolean = true,
        cycleMartToStg: Boolean = false
    ): DbtManifest {
        val legacyEntry = if (includeLegacy) {
            """
            ,"model.acme.legacy_helper": {
              "name": "legacy_helper",
              "resource_type": "model",
              "package_name": "acme",
              "checksum": {"name": "sha256", "checksum": "leg1"},
              "config": {"materialized": "view"},
              "depends_on": {"nodes": []}
            }
            """.trimIndent()
        } else ""
        val martDeps = if (cycleMartToStg) {
            """["model.acme.stg_orders"]"""
        } else {
            if (includeLegacy) """["model.acme.stg_orders", "model.acme.legacy_helper"]"""
            else """["model.acme.stg_orders"]"""
        }
        val extraChild = if (cycleMartToStg) ""","model.acme.stg_orders"""" else ""

        val json = """
            {
              "metadata": {"project_name": "acme"},
              "nodes": {
                "model.acme.stg_orders": {
                  "name": "stg_orders",
                  "resource_type": "model",
                  "package_name": "acme",
                  "original_file_path": "models/stg_orders.sql",
                  "checksum": {"name": "sha256", "checksum": "$stgChecksum"},
                  "config": {"materialized": "$stgMat"},
                  "depends_on": {"nodes": []}
                },
                "model.acme.mart_revenue": {
                  "name": "mart_revenue",
                  "resource_type": "model",
                  "package_name": "acme",
                  "original_file_path": "models/mart_revenue.sql",
                  "description": "$martDesc",
                  "checksum": {"name": "sha256", "checksum": "mart1"},
                  "config": {"materialized": "table"},
                  "depends_on": {"nodes": $martDeps}
                },
                "test.acme.not_null_mart_revenue_id": {
                  "name": "not_null_mart_revenue_id",
                  "resource_type": "test",
                  "package_name": "acme",
                  "checksum": {"name": "sha256", "checksum": "tst1"},
                  "config": {},
                  "depends_on": {"nodes": ["model.acme.mart_revenue"]}
                }
                $legacyEntry
              },
              "exposures": {
                "exposure.acme.cfo_dashboard": {
                  "name": "cfo_dashboard",
                  "resource_type": "exposure",
                  "type": "dashboard",
                  "owner": {"name": "CFO Team"},
                  "depends_on": {"nodes": ["model.acme.mart_revenue"]}
                }
              },
              "child_map": {
                "model.acme.stg_orders": ["model.acme.mart_revenue"],
                "model.acme.mart_revenue": ["test.acme.not_null_mart_revenue_id", "exposure.acme.cfo_dashboard"$extraChild]
              }
            }
        """.trimIndent()
        return DbtManifest.parseManifestJson(json)
    }

    @Test
    fun identicalManifestsProduceZeroChanges() {
        val prod = manifest()
        val local = manifest()
        val report = ManifestImpactAnalyzer.analyze(prod, local)
        assertEquals(0, report.items.size)
        assertEquals(0, report.modifiedCount)
        assertEquals(0, report.exposuresAtRiskCount)
    }

    @Test
    fun detectsCodeChangeAndTracesTransitiveBlastRadiusToExposure() {
        val prod = manifest(stgChecksum = "hash_v1")
        val local = manifest(stgChecksum = "hash_v2")
        val report = ManifestImpactAnalyzer.analyze(prod, local)

        assertEquals(1, report.modifiedCount)
        assertEquals(1, report.downstreamModelsCount)
        assertEquals(1, report.downstreamTestsCount)
        assertEquals(1, report.exposuresAtRiskCount)

        val stg = report.items.first { it.uniqueId == "model.acme.stg_orders" }
        assertEquals(ImpactKind.MODIFIED_CODE, stg.kind)
        assertEquals(0, stg.hopDistance)

        val exposure = report.items.first { it.uniqueId == "exposure.acme.cfo_dashboard" }
        assertEquals(ImpactKind.DOWNSTREAM_IMPACTED, exposure.kind)
        assertEquals(ImpactRisk.CRITICAL, exposure.risk)
        assertEquals(2, exposure.hopDistance)
        assertTrue(report.toMarkdownReport().contains("exposure.acme.cfo_dashboard"))
    }

    @Test
    fun detectsConfigOnlySchemaOnlyAndRemovedNodeCriticalRisk() {
        val prodConfigSchema = manifest(stgMat = "view", martDesc = "Old", includeLegacy = true)
        val localConfigSchema = manifest(stgMat = "table", martDesc = "New", includeLegacy = true)
        val cfgReport = ManifestImpactAnalyzer.analyze(prodConfigSchema, localConfigSchema)

        assertEquals(ImpactKind.MODIFIED_CONFIG, cfgReport.items.first { it.uniqueId == "model.acme.stg_orders" }.kind)
        assertEquals(ImpactKind.MODIFIED_SCHEMA, cfgReport.items.first { it.uniqueId == "model.acme.mart_revenue" }.kind)

        val prodRemoved = manifest(includeLegacy = true)
        val localRemoved = manifest(includeLegacy = false)
        val remReport = ManifestImpactAnalyzer.analyze(prodRemoved, localRemoved)
        val removed = remReport.items.firstOrNull { it.uniqueId == "model.acme.legacy_helper" }
        assertNotNull(removed)
        assertEquals(ImpactKind.REMOVED, removed!!.kind)
        assertEquals(ImpactRisk.CRITICAL, removed.risk)
        // mart_revenue depended on legacy_helper, so removing legacy_helper marks mart_revenue modified (depends_on)
        assertEquals(ImpactKind.MODIFIED_CODE, remReport.items.first { it.uniqueId == "model.acme.mart_revenue" }.kind)
    }

    @Test
    fun terminatesSafelyOnCyclicDependencies() {
        val prod = manifest(stgChecksum = "v1", cycleMartToStg = true)
        val local = manifest(stgChecksum = "v2", cycleMartToStg = true)
        val report = ManifestImpactAnalyzer.analyze(prod, local)
        assertTrue(report.items.isNotEmpty())
        assertEquals(1, report.exposuresAtRiskCount)
    }
}
