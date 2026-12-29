// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

enum class ImpactKind(val label: String) {
    MODIFIED_CODE("Modified SQL/Code"),
    MODIFIED_CONFIG("Modified Config"),
    MODIFIED_SCHEMA("Modified Schema/Docs"),
    ADDED("Added"),
    REMOVED("Removed"),
    DOWNSTREAM_IMPACTED("Downstream Impacted")
}

enum class ImpactRisk(val severityRank: Int, val label: String) {
    CRITICAL(4, "CRITICAL"),
    HIGH(3, "HIGH"),
    MEDIUM(2, "MEDIUM"),
    LOW(1, "LOW")
}

data class ImpactItem(
    val uniqueId: String,
    val name: String,
    val resourceType: DbtResourceType,
    val kind: ImpactKind,
    val risk: ImpactRisk,
    val hopDistance: Int,
    val triggeredBy: Set<String>,
    val impactPath: List<String>,
    val originalFilePath: String,
    val materialized: String,
    val detail: String,
    val ownerName: String = "",
    val url: String = ""
)

data class ImpactReport(
    val prodProject: String,
    val localProject: String,
    val items: List<ImpactItem>,
    val modifiedCount: Int,
    val addedCount: Int,
    val removedCount: Int,
    val downstreamModelsCount: Int,
    val downstreamTestsCount: Int,
    val exposuresAtRiskCount: Int,
    val snapshotsImpactedCount: Int,
    val metricsImpactedCount: Int
) {
    val rootChangedIds: List<String>
        get() = items.filter { it.hopDistance == 0 && it.kind != ImpactKind.DOWNSTREAM_IMPACTED }
            .map { it.uniqueId }
            .sorted()

    val rootChangedModelNames: List<String>
        get() = items.filter {
            it.hopDistance == 0 &&
                it.kind != ImpactKind.REMOVED &&
                (it.resourceType == DbtResourceType.MODEL ||
                    it.resourceType == DbtResourceType.SEED ||
                    it.resourceType == DbtResourceType.SNAPSHOT)
        }.map { it.name }.distinct().sorted()

    fun toMarkdownReport(): String {
        val sb = StringBuilder()
        sb.appendLine("# dbt Studio — State Impact Report")
        sb.appendLine()
        sb.appendLine("- **Modified:** $modifiedCount · **Added:** $addedCount · **Removed:** $removedCount")
        sb.appendLine("- **Downstream Models:** $downstreamModelsCount · **Tests:** $downstreamTestsCount · **Snapshots:** $snapshotsImpactedCount · **Metrics:** $metricsImpactedCount · **Exposures at Risk:** $exposuresAtRiskCount")
        sb.appendLine()
        if (items.isEmpty()) {
            sb.appendLine("_No changes detected between prod state and local manifest._")
            return sb.toString()
        }
        sb.appendLine("| Risk | Change | Hop | Resource | Type | Detail |")
        sb.appendLine("|---|---|---:|---|---|---|")
        for (item in items) {
            val mdDetail = item.detail.replace("|", "\\|").replace("\n", " ")
            sb.appendLine("| ${item.risk.label} | ${item.kind.label} | ${item.hopDistance} | `${item.uniqueId}` | ${item.resourceType.wireName} | $mdDetail |")
        }
        return sb.toString()
    }
}

/**
 * Deterministic prod-vs-local manifest.json diff + transitive downstream blast-radius analyzer.
 * Zero network calls, zero external dependencies, cycle-safe BFS.
 */
object ManifestImpactAnalyzer {

    fun analyze(prod: DbtManifest, local: DbtManifest, maxDepth: Int = 16): ImpactReport {
        val directChanges = LinkedHashMap<String, Pair<ImpactKind, String>>()
        val allIds = LinkedHashSet<String>()
        allIds.addAll(prod.nodes.keys)
        allIds.addAll(local.nodes.keys)

        for (id in allIds.sorted()) {
            val pNode = prod.nodes[id]
            val lNode = local.nodes[id]
            when {
                pNode == null && lNode != null -> {
                    directChanges[id] = ImpactKind.ADDED to "New ${lNode.resourceType.wireName} in local manifest"
                }
                pNode != null && lNode == null -> {
                    directChanges[id] = ImpactKind.REMOVED to "Removed ${pNode.resourceType.wireName} (present in prod state)"
                }
                pNode != null && lNode != null -> {
                    val change = classifyModification(pNode, lNode)
                    if (change != null) {
                        directChanges[id] = change
                    }
                }
            }
        }

        // Propagate downstream blast radius using local childMap merged with prod childMap (so REMOVED nodes reveal broken consumers!).
        val mergedChildren = LinkedHashMap<String, Set<String>>()
        val edgeKeys = LinkedHashSet<String>()
        edgeKeys.addAll(local.childMap.keys)
        edgeKeys.addAll(prod.childMap.keys)
        for (k in edgeKeys) {
            val set = LinkedHashSet<String>()
            local.childMap[k]?.let { set.addAll(it) }
            prod.childMap[k]?.let { set.addAll(it) }
            mergedChildren[k] = set
        }

        data class Propagated(
            val minHop: Int,
            val triggers: MutableSet<String>,
            val shortestPath: List<String>
        )

        val downstream = LinkedHashMap<String, Propagated>()
        for (rootId in directChanges.keys.sorted()) {
            val visited = HashSet<String>()
            visited.add(rootId)
            val queue = ArrayDeque<Pair<String, List<String>>>()
            queue.addLast(rootId to listOf(rootId))

            while (queue.isNotEmpty()) {
                val (curr, path) = queue.removeFirst()
                val nextHop = path.size // path contains rootId -> hop distance of next child is path.size
                if (nextHop > maxDepth) continue
                for (child in mergedChildren[curr].orEmpty().sorted()) {
                    if (!visited.add(child)) continue
                    val childPath = path + child
                    if (!directChanges.containsKey(child)) {
                        val existing = downstream[child]
                        if (existing == null) {
                            downstream[child] = Propagated(nextHop, linkedSetOf(rootId), childPath)
                        } else {
                            existing.triggers.add(rootId)
                            if (nextHop < existing.minHop) {
                                downstream[child] = Propagated(nextHop, existing.triggers, childPath)
                            }
                        }
                    }
                    queue.addLast(child to childPath)
                }
            }
        }

        val items = ArrayList<ImpactItem>()
        for ((id, pair) in directChanges) {
            val (kind, detail) = pair
            val node = local.nodes[id] ?: prod.nodes[id] ?: continue
            val hasDependents = mergedChildren[id].orEmpty().isNotEmpty()
            val risk = scoreRisk(node, kind, hop = 0, hasDependents = hasDependents)
            items.add(
                ImpactItem(
                    uniqueId = id,
                    name = node.displayName,
                    resourceType = node.resourceType,
                    kind = kind,
                    risk = risk,
                    hopDistance = 0,
                    triggeredBy = linkedSetOf(id),
                    impactPath = listOf(id),
                    originalFilePath = node.originalFilePath,
                    materialized = node.materialized,
                    detail = detail,
                    ownerName = node.ownerName,
                    url = node.url
                )
            )
        }

        for ((id, prop) in downstream) {
            val node = local.nodes[id] ?: prod.nodes[id] ?: continue
            val risk = scoreRisk(node, ImpactKind.DOWNSTREAM_IMPACTED, prop.minHop, hasDependents = false)
            val triggerPreview = prop.triggers.take(3).joinToString(", ") { it.substringAfterLast('.') }
            val extra = if (prop.triggers.size > 3) " +${prop.triggers.size - 3} more" else ""
            items.add(
                ImpactItem(
                    uniqueId = id,
                    name = node.displayName,
                    resourceType = node.resourceType,
                    kind = ImpactKind.DOWNSTREAM_IMPACTED,
                    risk = risk,
                    hopDistance = prop.minHop,
                    triggeredBy = prop.triggers.toSet(),
                    impactPath = prop.shortestPath,
                    originalFilePath = node.originalFilePath,
                    materialized = node.materialized,
                    detail = "Impacted (+${prop.minHop}) by $triggerPreview$extra",
                    ownerName = node.ownerName,
                    url = node.url
                )
            )
        }

        items.sortWith(
            compareByDescending<ImpactItem> { it.risk.severityRank }
                .thenBy { it.hopDistance }
                .thenBy { it.uniqueId }
        )

        val modifiedCount = directChanges.values.count {
            it.first == ImpactKind.MODIFIED_CODE ||
                it.first == ImpactKind.MODIFIED_CONFIG ||
                it.first == ImpactKind.MODIFIED_SCHEMA
        }
        val addedCount = directChanges.values.count { it.first == ImpactKind.ADDED }
        val removedCount = directChanges.values.count { it.first == ImpactKind.REMOVED }
        val downstreamModels = items.count {
            it.kind == ImpactKind.DOWNSTREAM_IMPACTED && it.isModelLike()
        }
        val downstreamTests = items.count {
            (it.kind == ImpactKind.DOWNSTREAM_IMPACTED || it.kind == ImpactKind.MODIFIED_CODE) &&
                (it.resourceType == DbtResourceType.TEST || it.resourceType == DbtResourceType.UNIT_TEST)
        }
        val exposuresAtRisk = items.count { it.resourceType == DbtResourceType.EXPOSURE }
        val snapshotsImpacted = items.count {
            it.kind == ImpactKind.DOWNSTREAM_IMPACTED && it.resourceType == DbtResourceType.SNAPSHOT
        }
        val metricsImpacted = items.count {
            it.resourceType == DbtResourceType.METRIC || it.resourceType == DbtResourceType.SEMANTIC_MODEL
        }

        return ImpactReport(
            prodProject = prod.metadata.projectName,
            localProject = local.metadata.projectName,
            items = items,
            modifiedCount = modifiedCount,
            addedCount = addedCount,
            removedCount = removedCount,
            downstreamModelsCount = downstreamModels,
            downstreamTestsCount = downstreamTests,
            exposuresAtRiskCount = exposuresAtRisk,
            snapshotsImpactedCount = snapshotsImpacted,
            metricsImpactedCount = metricsImpacted
        )
    }

    private fun ImpactItem.isModelLike(): Boolean =
        resourceType == DbtResourceType.MODEL ||
            resourceType == DbtResourceType.SEED ||
            resourceType == DbtResourceType.SNAPSHOT

    private fun classifyModification(prod: DbtNode, local: DbtNode): Pair<ImpactKind, String>? {
        val codeChanged = when {
            prod.checksumValue.isNotEmpty() && local.checksumValue.isNotEmpty() ->
                prod.checksumValue != local.checksumValue
            else -> normalizeWs(prod.rawCode) != normalizeWs(local.rawCode)
        }
        val rawBodyChanged = prod.rawCode.isNotEmpty() && local.rawCode.isNotEmpty() &&
            normalizeWs(prod.rawCode) != normalizeWs(local.rawCode)
        val configChanged = prod.configSignature != local.configSignature
        val schemaChanged = prod.schemaSignature != local.schemaSignature
        val depsChanged = prod.dependsOnNodes.toSet() != local.dependsOnNodes.toSet()

        return when {
            codeChanged || rawBodyChanged || depsChanged -> {
                val reasons = buildList {
                    if (codeChanged && !rawBodyChanged) add("checksum")
                    if (rawBodyChanged) add("raw_code")
                    if (depsChanged) add("depends_on")
                    if (configChanged) add("config")
                    if (schemaChanged) add("schema")
                }
                ImpactKind.MODIFIED_CODE to "Changed: ${reasons.joinToString(", ")}"
            }
            configChanged -> {
                val matNote = if (prod.materialized != local.materialized) {
                    "materialized ${prod.materialized} -> ${local.materialized}"
                } else {
                    "config updated"
                }
                ImpactKind.MODIFIED_CONFIG to matNote
            }
            schemaChanged -> {
                val addedCols = local.columns.keys - prod.columns.keys
                val removedCols = prod.columns.keys - local.columns.keys
                val parts = buildList {
                    if (addedCols.isNotEmpty()) add("+${addedCols.size} col(s)")
                    if (removedCols.isNotEmpty()) add("-${removedCols.size} col(s)")
                    if (prod.description != local.description) add("description")
                    if (prod.tags != local.tags) add("tags")
                    if (isEmpty()) add("column metadata")
                }
                ImpactKind.MODIFIED_SCHEMA to "Schema: ${parts.joinToString(", ")}"
            }
            else -> null
        }
    }

    private fun scoreRisk(node: DbtNode, kind: ImpactKind, hop: Int, hasDependents: Boolean): ImpactRisk {
        if (node.resourceType == DbtResourceType.EXPOSURE) return ImpactRisk.CRITICAL
        if (kind == ImpactKind.REMOVED && hasDependents) return ImpactRisk.CRITICAL
        if (node.resourceType == DbtResourceType.SNAPSHOT && kind != ImpactKind.MODIFIED_SCHEMA) return ImpactRisk.HIGH
        if (kind == ImpactKind.MODIFIED_CONFIG && node.isExecutableModelLike) return ImpactRisk.HIGH
        if (kind == ImpactKind.MODIFIED_CODE && node.isExecutableModelLike) return ImpactRisk.HIGH
        if (node.resourceType == DbtResourceType.MODEL && (node.materialized == "table" || node.materialized == "incremental")) {
            return ImpactRisk.HIGH
        }
        if (node.resourceType == DbtResourceType.TEST || node.resourceType == DbtResourceType.UNIT_TEST) {
            return ImpactRisk.LOW
        }
        if (kind == ImpactKind.MODIFIED_SCHEMA) return ImpactRisk.LOW
        return if (hop <= 1 && node.isExecutableModelLike) ImpactRisk.MEDIUM else ImpactRisk.LOW
    }

    private fun normalizeWs(s: String): String = s.replace("\r\n", "\n").trim()
}
