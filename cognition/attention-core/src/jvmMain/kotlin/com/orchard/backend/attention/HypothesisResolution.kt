package com.orchard.backend.attention

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class OutcomeHypothesis(
    val subject: String,
    val prediction: String,
    val support: String,
    val refutation: String,
)

/** A control is a versioned observation method, not a command or permission to execute it. */
class HypothesisCheck(
    val hypothesis: OutcomeHypothesis,
    basis: String,
    controls: List<String>,
    condition: AttentionCondition = AttentionCondition.APPLICABLE,
    val criterion: Int? = null,
    val parents: List<Int> = emptyList(),
    val evidenceKind: AttentionEvidenceKind = AttentionEvidenceKind.LOCAL,
) {
    init {
        require(basis.isNotBlank() && controls.isNotEmpty() && controls.distinct() == controls && controls.none { it.isBlank() })
    }

    private val identity = attentionDigest(Json.encodeToString(listOf(basis, evidenceKind.name, Json.encodeToString(hypothesis))))
    val claims = controls.associateWith { method ->
        AttentionClaim(hypothesis.prediction, condition, hypothesis.subject, method, identity)
    }
}

class HypothesisResolution internal constructor(
    val evaluation: AttentionEvaluation,
    val outstanding: List<OutcomeHypothesis>,
)

/** Callers supply independently collected, current facts. No textual similarity or positional matching. */
fun resolveHypotheses(checks: List<HypothesisCheck>, observations: List<AttentionEvidence>): HypothesisResolution {
    val dependencies = checks.mapIndexed { index, check -> index + 1 to check.parents }.toMap()
    val requirements = mutableListOf<AttentionRequirement>()
    val applicable = observations.distinct().groupBy { it.claim }
    val evidence = mutableListOf<AttentionEvidence>()
    for ((index, check) in checks.withIndex()) {
        val facts = check.claims.values.flatMap { applicable[it].orEmpty() }.filter { it.fact.kind == check.evidenceKind }
        val byReceipt = facts.groupBy { it.fact.reference }
        for (claim in check.claims.values) {
            requirements += AttentionRequirement(index + 1, claim, claim.condition != AttentionCondition.NECESSARY,
                listOfNotNull(check.criterion), purpose = check.hypothesis.support)
        }
        for (observation in facts) {
            val fact = observation.fact
            val reused = byReceipt.getValue(fact.reference).any { it.claim != observation.claim }
            evidence += if (reused && fact.decision == CapabilityDecision.SUPPORTED)
                observation.copy(fact = fact.copy(decision = CapabilityDecision.UNRESOLVED)) else observation
        }
    }
    val evaluation = AttentionDependencyGraph(dependencies, requirements).evaluate(evidence)
    // A suspended consumer is not a new question when its own controls are already settled.
    val open = evaluation.project(dependencies.keys)
        .filter { operation -> operation.prerequisites.any { it.decision != AttentionDecision.RETAIN } }
        .map { checks[it.order - 1].hypothesis }
    return HypothesisResolution(evaluation, open)
}
