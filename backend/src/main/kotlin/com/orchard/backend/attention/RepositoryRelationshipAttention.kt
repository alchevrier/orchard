package com.orchard.backend.attention

import com.orchard.backend.agent.CodingRepositoryContext
import com.orchard.backend.agent.sha256Content
import com.orchard.backend.analysis.RepositoryRelationship
import com.orchard.backend.analysis.quotedRepositoryPaths
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.serialization.json.Json

internal fun compileRelationshipAttention(
    frame: AnalysisAttentionFrame,
    relationships: List<RepositoryRelationship>,
    context: CodingRepositoryContext,
    pinned: CodingRepositoryContext,
): AttentionEvaluation {
    val files = context.files.associateBy { it.path }
    val blobs = pinned.files.groupBy { it.path }.mapValues { (_, matches) ->
        matches.singleOrNull()?.takeIf { sha256Content(it.content) == it.contentHash }
    }
    val requirements = relationships.mapIndexed { index, relationship ->
        val (scope, source, target) = relationship
        // Recheck both blobs at each revision; unchanged pairs retain their content identity.
        val basis = stagedPlanHash(Json.encodeToString(listOf(frame.objective.sourceHash,
            source, files.getValue(source).contentHash, target, files.getValue(target).contentHash)))
        val relation = relationship.graphRelation?.let { "graph:$it" } ?: "mentions"
        AttentionRequirement(index + 1, AttentionClaim("$source $relation $target", AttentionCondition.AVAILABLE,
            scope, "pinned-source-pair", basis), true, emptyList(), frame.objective.text)
    }
    val observations = requirements.mapIndexedNotNull { index, requirement ->
        val (_, source, target) = relationships[index]
        val origin = blobs[source] ?: return@mapIndexedNotNull null
        val destination = blobs[target] ?: return@mapIndexedNotNull null
        if (origin.contentHash != files.getValue(source).contentHash ||
            destination.contentHash != files.getValue(target).contentHash ||
            (relationships[index].graphRelation == null && target !in origin.content.quotedRepositoryPaths())) return@mapIndexedNotNull null
        AttentionEvidence(requirement.claim, AttentionFact(AttentionEvidenceKind.LOCAL,
            "${origin.contentHash}:${destination.contentHash}", CapabilityDecision.SUPPORTED))
    }
    // Source identity is decidable locally. The consequence for this scope is a separate uncertainty.
    val impacts = requirements.map { source ->
        source.copy(order = requirements.size + source.order, mandatory = false,
            claim = source.claim.copy(condition = AttentionCondition.APPLICABLE, method = "scope-impact"))
    }
    val dependencies = requirements.associate { it.order to emptyList<Int>() } +
        impacts.associate { it.order to listOf(it.order - requirements.size) }
    return AttentionDependencyGraph(dependencies, requirements + impacts).evaluate(observations)
}
