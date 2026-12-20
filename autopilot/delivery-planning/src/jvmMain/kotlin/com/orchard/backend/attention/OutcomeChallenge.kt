package com.orchard.backend.attention

import com.orchard.backend.workspace.AcceptanceCriterion
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class OutcomeChallenge(
    val criterion: AcceptanceCriterion,
    val claim: AttentionClaim,
    val references: List<String>,
    val decision: CapabilityDecision,
    val runIds: Set<Long>,
) {
    fun matches(capability: String, admitted: AcceptanceCriterion): Boolean =
        claim.capability == capability && criterion == admitted
}

fun List<OutcomeChallenge>.outcomeEdges(
    requirement: AttentionRequirement, admitted: List<AcceptanceCriterion>,
): List<Pair<AttentionRequirement, AttentionEvidence?>> {
    if (requirement.claim.condition != AttentionCondition.NECESSARY || isEmpty()) return emptyList()
    val coverage = requirement.criterionIndexes.associateWith { index ->
        filter { it.matches(requirement.claim.capability, admitted[index]) }
    }
    val matched = coverage.values.flatten()
    if (matched.isEmpty()) return emptyList()
    // Independent successes from different runs need not describe one working alternative.
    val commonRuns = matched.map { it.runIds }.reduce { shared, runs -> shared intersect runs }
    val missing = coverage.entries.firstOrNull { (_, checks) ->
        checks.isEmpty() || checks.any { it.decision != CapabilityDecision.CONTRADICTED }
    }?.key
    val complete = missing == null && commonRuns.isNotEmpty()
    val purpose = when {
        missing != null -> admitted[missing].description
        !complete -> "Verify all affected criteria together without ${requirement.claim.capability}."
        coverage.size == 1 -> admitted[coverage.keys.single()].description
        else -> requirement.purpose
    }
    val basis = matched.map { it.claim }.distinct().sortedBy { it.method }
    val claim = requirement.claim.copy(
        scope = basis.map { it.scope }.distinct().singleOrNull() ?: requirement.claim.scope,
        method = "outcome:${stagedPlanHash(Json.encodeToString(basis))}:${coverage.keys.joinToString(",")}",
    )
    val outcome = requirement.copy(claim = claim, purpose = purpose,
        criterionIndexes = missing?.let { listOf(it) } ?: requirement.criterionIndexes)
    val decision = if (complete) CapabilityDecision.CONTRADICTED else CapabilityDecision.UNRESOLVED
    return matched.flatMap { it.references }.distinct().map { reference ->
        outcome to AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL, reference, decision))
    }
}
