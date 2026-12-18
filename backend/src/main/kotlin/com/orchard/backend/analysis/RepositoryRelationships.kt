package com.orchard.backend.analysis

import com.orchard.backend.agent.CodingRepositoryContext

internal fun deriveRepositoryRelationships(
    revision: String,
    evidenceByScope: Map<String, List<String>>,
    context: CodingRepositoryContext,
    anchors: Set<String>,
    graph: RepositoryIntelligenceGraph? = null,
): List<RepositoryRelationship> {
    val files = context.files.associateBy { it.path }
    val supplied = evidenceByScope.values.flatten().intersect(files.keys)
    val scopes = evidenceByScope.flatMap { (id, paths) ->
        paths.filter { it in anchors && it in supplied }.map { it to id }
    }.groupBy({ it.first }, { it.second })
    val observations = linkedSetOf<RepositoryRelationship>()
    for ((path, ids) in scopes) {
        for (target in files.getValue(path).content.quotedRepositoryPaths()) {
            if (target == path || target !in supplied) continue
            for (id in ids) observations += RepositoryRelationship(id, path, target)
        }
    }
    if (graph != null && graph.repositoryRevision == revision) {
        val nodes = graph.nodes.filter { it.path in supplied && it.contentHash == files[it.path]?.contentHash }
            .associateBy { it.nodeId }
        for (edge in graph.edges) {
            val source = nodes[edge.fromNodeId]?.path ?: continue
            val target = nodes[edge.toNodeId]?.path ?: continue
            if (source == target || edge.kind.isBlank()) continue
            for (id in scopes[source].orEmpty() + scopes[target].orEmpty()) {
                observations += RepositoryRelationship(id, source, target, edge.kind)
            }
        }
    }
    return observations.sortedWith(compareBy({ it.scopeId }, { it.source }, { it.target }, { it.graphRelation }))
}
