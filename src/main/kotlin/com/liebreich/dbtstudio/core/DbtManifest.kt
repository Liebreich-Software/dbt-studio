// Copyright 2026 Liebreich Software. Licensed under the Apache License, Version 2.0.
package com.liebreich.dbtstudio.core

import java.nio.file.Files
import java.nio.file.Path

enum class DbtResourceType(val wireName: String) {
    MODEL("model"),
    SEED("seed"),
    SNAPSHOT("snapshot"),
    TEST("test"),
    UNIT_TEST("unit_test"),
    SOURCE("source"),
    EXPOSURE("exposure"),
    METRIC("metric"),
    SEMANTIC_MODEL("semantic_model"),
    SAVED_QUERY("saved_query"),
    ANALYSIS("analysis"),
    OPERATION("operation"),
    MACRO("macro"),
    OTHER("other");

    companion object {
        fun fromWire(value: String?): DbtResourceType {
            if (value.isNullOrBlank()) return OTHER
            return entries.firstOrNull { it.wireName == value } ?: OTHER
        }
    }
}

data class DbtMetadata(
    val dbtSchemaVersion: String = "",
    val dbtVersion: String = "",
    val projectName: String = "",
    val adapterType: String = "",
    val generatedAt: String = ""
)

data class DbtNode(
    val uniqueId: String,
    val name: String,
    val resourceType: DbtResourceType,
    val packageName: String = "",
    val sourceName: String = "",
    val originalFilePath: String = "",
    val compiledPath: String? = null,
    val rawCode: String = "",
    val compiledCode: String? = null,
    val checksumValue: String = "",
    val checksumName: String = "",
    val materialized: String = "",
    val database: String = "",
    val schema: String = "",
    val relationName: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val configSignature: String = "",
    val schemaSignature: String = "",
    val dependsOnNodes: List<String> = emptyList(),
    val columns: Map<String, String> = emptyMap(),
    val exposureType: String = "",
    val ownerName: String = "",
    val url: String = ""
) {
    val displayName: String
        get() = when {
            resourceType == DbtResourceType.SOURCE && sourceName.isNotEmpty() -> "$sourceName.$name"
            else -> name
        }

    val isExecutableModelLike: Boolean
        get() = resourceType == DbtResourceType.MODEL ||
            resourceType == DbtResourceType.SEED ||
            resourceType == DbtResourceType.SNAPSHOT
}

data class LineageHop(
    val uniqueId: String,
    val node: DbtNode?,
    val depth: Int,
    val path: List<String>
)

data class LineageView(
    val rootId: String,
    val root: DbtNode?,
    val upstream: List<LineageHop>,
    val downstream: List<LineageHop>
)

data class DbtManifest(
    val metadata: DbtMetadata,
    val nodes: Map<String, DbtNode>,
    val parentMap: Map<String, Set<String>>,
    val childMap: Map<String, Set<String>>,
    val sourceKind: SourceKind = SourceKind.MANIFEST_JSON
) {
    enum class SourceKind { MANIFEST_JSON, GRAPH_SUMMARY_JSON }

    val sortedNodes: List<DbtNode> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        nodes.values.sortedBy { it.uniqueId }
    }

    private val pathIndex: Map<String, DbtNode> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val idx = HashMap<String, DbtNode>(nodes.size * 2)
        for (node in nodes.values) {
            val norm = normalizeRelPath(node.originalFilePath)
            if (norm.isNotEmpty()) {
                idx.putIfAbsent(norm, node)
            }
        }
        idx
    }

    private val modelIndex: Map<String, List<DbtNode>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        nodes.values.filter {
            it.resourceType == DbtResourceType.MODEL ||
                it.resourceType == DbtResourceType.SEED ||
                it.resourceType == DbtResourceType.SNAPSHOT
        }.groupBy { it.name }
    }

    private val sourceIndex: Map<Pair<String, String>, DbtNode> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val idx = HashMap<Pair<String, String>, DbtNode>()
        for (node in nodes.values) {
            if (node.resourceType == DbtResourceType.SOURCE) {
                idx.putIfAbsent(node.sourceName to node.name, node)
            }
        }
        idx
    }

    fun warmIndexes() {
        sortedNodes
        pathIndex
        modelIndex
        sourceIndex
    }

    fun findByOriginalPath(relativePath: String): DbtNode? {
        val norm = normalizeRelPath(relativePath)
        if (norm.isEmpty()) return null
        return pathIndex[norm]
    }

    fun findModel(name: String, packageName: String? = null): DbtNode? {
        val candidates = modelIndex[name] ?: return null
        if (candidates.isEmpty()) return null
        if (!packageName.isNullOrBlank()) {
            candidates.firstOrNull { it.packageName == packageName }?.let { return it }
        }
        candidates.firstOrNull { it.packageName == metadata.projectName }?.let { return it }
        return candidates.first()
    }

    fun findSource(sourceName: String, tableName: String): DbtNode? {
        return sourceIndex[sourceName to tableName]
    }

    fun lineageFor(rootId: String, maxDepth: Int = 8): LineageView {
        val upstream = bfs(rootId, parentMap, maxDepth)
        val downstream = bfs(rootId, childMap, maxDepth)
        return LineageView(
            rootId = rootId,
            root = nodes[rootId],
            upstream = upstream,
            downstream = downstream
        )
    }

    private fun bfs(
        rootId: String,
        adjacency: Map<String, Set<String>>,
        maxDepth: Int
    ): List<LineageHop> {
        val visited = HashSet<String>()
        visited.add(rootId)
        val queue = ArrayDeque<LineageHop>()
        val result = ArrayList<LineageHop>()

        val firstNeighbors = adjacency[rootId].orEmpty().sorted()
        for (n in firstNeighbors) {
            if (visited.add(n)) {
                queue.addLast(LineageHop(n, nodes[n], 1, listOf(rootId, n)))
            }
        }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            result.add(current)
            if (current.depth >= maxDepth) continue
            val nexts = adjacency[current.uniqueId].orEmpty().sorted()
            for (n in nexts) {
                if (visited.add(n)) {
                    queue.addLast(LineageHop(n, nodes[n], current.depth + 1, current.path + n))
                }
            }
        }
        return result
    }

    companion object {
        const val MAX_MANIFEST_BYTES: Long = 128L * 1024L * 1024L

        fun normalizeRelPath(path: String): String {
            var p = path.replace('\\', '/').trim()
            while (p.startsWith("./")) p = p.substring(2)
            return p.trimStart('/')
        }

        fun loadFromFile(path: Path): DbtManifest {
            val sizeBytes = Files.size(path)
            if (sizeBytes > MAX_MANIFEST_BYTES) {
                throw IllegalArgumentException(
                    "Manifest exceeds ${MAX_MANIFEST_BYTES / (1024 * 1024)} MiB safety limit ($sizeBytes bytes)"
                )
            }
            val raw = Files.readString(path, Charsets.UTF_8)
            val fileName = path.fileName?.toString()?.lowercase() ?: ""
            return if (fileName == "graph_summary.json") {
                parseGraphSummaryJson(raw)
            } else {
                parseManifestJson(raw)
            }
        }

        @Suppress("UNCHECKED_CAST")
        fun parseManifestJson(json: String): DbtManifest {
            val root = MiniJson.parseObject(json)
            val metaObj = root["metadata"] as? Map<String, Any?> ?: emptyMap()
            val metadata = DbtMetadata(
                dbtSchemaVersion = metaObj["dbt_schema_version"].asStr(),
                dbtVersion = metaObj["dbt_version"].asStr(),
                projectName = metaObj["project_name"].asStr(),
                adapterType = metaObj["adapter_type"].asStr(),
                generatedAt = metaObj["generated_at"].asStr()
            )

            val allNodes = LinkedHashMap<String, DbtNode>()
            val sections = listOf(
                "nodes", "sources", "exposures", "metrics",
                "semantic_models", "unit_tests", "saved_queries"
            )
            for (section in sections) {
                val secMap = root[section] as? Map<String, Any?> ?: continue
                for ((uid, rawEntry) in secMap) {
                    val entry = rawEntry as? Map<String, Any?> ?: continue
                    val node = parseNodeEntry(uid, entry, section)
                    allNodes[uid] = node
                }
            }

            val parents = LinkedHashMap<String, MutableSet<String>>()
            val children = LinkedHashMap<String, MutableSet<String>>()

            fun addEdge(parent: String, child: String) {
                if (parent == child) return
                children.getOrPut(parent) { LinkedHashSet() }.add(child)
                parents.getOrPut(child) { LinkedHashSet() }.add(parent)
            }

            (root["parent_map"] as? Map<String, Any?>)?.forEach { (nodeId, listObj) ->
                (listObj as? List<*>)?.forEach { p ->
                    val parentId = p.asStr()
                    if (parentId.isNotEmpty()) addEdge(parentId, nodeId)
                }
            }
            (root["child_map"] as? Map<String, Any?>)?.forEach { (nodeId, listObj) ->
                (listObj as? List<*>)?.forEach { c ->
                    val childId = c.asStr()
                    if (childId.isNotEmpty()) addEdge(nodeId, childId)
                }
            }
            // Also merge explicit depends_on.nodes so partial manifests still have full edges.
            for (node in allNodes.values) {
                for (dep in node.dependsOnNodes) {
                    if (dep.isNotEmpty()) addEdge(dep, node.uniqueId)
                }
            }

            return DbtManifest(
                metadata = metadata,
                nodes = allNodes,
                parentMap = parents,
                childMap = children,
                sourceKind = SourceKind.MANIFEST_JSON
            ).also { it.warmIndexes() }
        }

        /**
         * Lightweight fallback parser for dbt target/graph_summary.json (compatible with
         * the legacy JetBrains dbt plugin lineage format).
         */
        @Suppress("UNCHECKED_CAST")
        fun parseGraphSummaryJson(json: String): DbtManifest {
            val root = MiniJson.parseObject(json)
            val linked = root["linked"] as? Map<String, Any?> ?: emptyMap()
            val idToName = LinkedHashMap<String, String>()
            val nodes = LinkedHashMap<String, DbtNode>()
            val parents = LinkedHashMap<String, MutableSet<String>>()
            val children = LinkedHashMap<String, MutableSet<String>>()

            for ((numId, rawEntry) in linked) {
                val entry = rawEntry as? Map<String, Any?> ?: continue
                val fullName = entry["name"].asStr()
                if (fullName.isEmpty()) continue
                idToName[numId] = fullName
                val type = DbtResourceType.fromWire(entry["type"].asStr())
                val parts = fullName.split('.')
                val pkg = if (parts.size >= 3) parts[1] else ""
                val shortName = parts.lastOrNull() ?: fullName
                nodes[fullName] = DbtNode(
                    uniqueId = fullName,
                    name = shortName,
                    resourceType = type,
                    packageName = pkg
                )
            }
            for ((numId, rawEntry) in linked) {
                val parentUid = idToName[numId] ?: continue
                val entry = rawEntry as? Map<String, Any?> ?: continue
                val succ = entry["succ"] as? List<*> ?: continue
                for (s in succ) {
                    val childKey = s?.toString() ?: continue
                    val childUid = idToName[childKey] ?: continue
                    if (parentUid != childUid) {
                        children.getOrPut(parentUid) { LinkedHashSet() }.add(childUid)
                        parents.getOrPut(childUid) { LinkedHashSet() }.add(parentUid)
                    }
                }
            }
            return DbtManifest(
                metadata = DbtMetadata(),
                nodes = nodes,
                parentMap = parents,
                childMap = children,
                sourceKind = SourceKind.GRAPH_SUMMARY_JSON
            ).also { it.warmIndexes() }
        }

        @Suppress("UNCHECKED_CAST")
        private fun parseNodeEntry(uid: String, entry: Map<String, Any?>, section: String): DbtNode {
            val defaultType = when (section) {
                "sources" -> DbtResourceType.SOURCE
                "exposures" -> DbtResourceType.EXPOSURE
                "metrics" -> DbtResourceType.METRIC
                "semantic_models" -> DbtResourceType.SEMANTIC_MODEL
                "unit_tests" -> DbtResourceType.UNIT_TEST
                "saved_queries" -> DbtResourceType.SAVED_QUERY
                else -> DbtResourceType.OTHER
            }
            val typeStr = entry["resource_type"].asStr()
            val resourceType = if (typeStr.isNotEmpty()) DbtResourceType.fromWire(typeStr) else defaultType

            val checksumObj = entry["checksum"] as? Map<String, Any?>
            val configObj = entry["config"] as? Map<String, Any?> ?: emptyMap()
            val dependsOnObj = entry["depends_on"] as? Map<String, Any?>
            val dependsOnNodes = (dependsOnObj?.get("nodes") as? List<*>)
                ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotEmpty() } }
                ?: emptyList()

            val tags = (entry["tags"] as? List<*>)
                ?.mapNotNull { it?.toString() }
                ?.sorted()
                ?: emptyList()

            val columnsObj = entry["columns"] as? Map<String, Any?> ?: emptyMap()
            val colDescriptions = LinkedHashMap<String, String>()
            val schemaMapForSig = LinkedHashMap<String, Any?>()
            for ((colName, colRaw) in columnsObj) {
                val colMap = colRaw as? Map<String, Any?> ?: emptyMap()
                val desc = colMap["description"].asStr()
                colDescriptions[colName] = desc
                val sigEntry = LinkedHashMap<String, Any?>()
                sigEntry["description"] = desc
                sigEntry["data_type"] = colMap["data_type"].asStr()
                sigEntry["tags"] = (colMap["tags"] as? List<*>)?.map { it.asStr() }?.sorted() ?: emptyList<String>()
                sigEntry["meta"] = colMap["meta"] ?: emptyMap<String, Any?>()
                sigEntry["constraints"] = colMap["constraints"] ?: emptyList<Any?>()
                schemaMapForSig[colName] = sigEntry
            }

            // Exclude volatile keys from config signature so unrelated metadata doesn't spam false positives.
            val stableConfig = LinkedHashMap<String, Any?>()
            for ((k, v) in configObj) {
                if (k != "meta" || (v is Map<*, *> && v.isNotEmpty())) {
                    stableConfig[k] = v
                }
            }
            val schemaSigPayload = linkedMapOf<String, Any?>(
                "description" to entry["description"].asStr(),
                "columns" to schemaMapForSig,
                "tags" to tags
            )

            val rawCode = entry["raw_code"].asStr().ifEmpty { entry["raw_sql"].asStr() }
            val compiledCode = (entry["compiled_code"] ?: entry["compiled_sql"])?.toString()
            val compiledPath = entry["compiled_path"]?.toString()?.takeIf { it.isNotBlank() }

            val ownerObj = entry["owner"] as? Map<String, Any?>
            val ownerName = ownerObj?.get("name").asStr()

            return DbtNode(
                uniqueId = uid,
                name = entry["name"].asStr().ifEmpty { uid.substringAfterLast('.') },
                resourceType = resourceType,
                packageName = entry["package_name"].asStr(),
                sourceName = entry["source_name"].asStr(),
                originalFilePath = entry["original_file_path"].asStr(),
                compiledPath = compiledPath,
                rawCode = rawCode,
                compiledCode = compiledCode,
                checksumValue = checksumObj?.get("checksum").asStr(),
                checksumName = checksumObj?.get("name").asStr(),
                materialized = configObj["materialized"].asStr(),
                database = entry["database"].asStr(),
                schema = entry["schema"].asStr(),
                relationName = entry["relation_name"].asStr(),
                description = entry["description"].asStr(),
                tags = tags,
                configSignature = MiniJson.canonicalStringify(stableConfig),
                schemaSignature = MiniJson.canonicalStringify(schemaSigPayload),
                dependsOnNodes = dependsOnNodes,
                columns = colDescriptions,
                exposureType = entry["type"].asStr(),
                ownerName = ownerName,
                url = entry["url"].asStr()
            )
        }

        private fun Any?.asStr(): String = when (this) {
            null -> ""
            is String -> this
            else -> this.toString()
        }
    }
}
