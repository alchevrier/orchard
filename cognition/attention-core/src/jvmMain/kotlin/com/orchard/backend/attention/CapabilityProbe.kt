package com.orchard.backend.attention

import kotlinx.serialization.Serializable

data class CapabilityQuestion<T : Any>(
    val claimId: String,
    val operation: String,
    val scope: String,
    val expected: T,
    val target: CapabilityTarget? = null,
    val subject: String? = null,
)

data class ProbeProposal<T : Any>(
    val question: CapabilityQuestion<T>,
    val method: String,
    val environment: Map<String, String>,
) {
    val complete: Boolean get() = method.isNotBlank() && question.claimId.isNotBlank() &&
        question.operation.isNotBlank() && question.scope.isNotBlank() && question.subject?.isBlank() != true &&
        environment.none { it.key.isBlank() || it.value.isBlank() }
}

data class CapabilityObservation<T : Any>(
    val probe: ProbeProposal<T>,
    val source: String,
    val measured: T?,
)

@Serializable
data class PrerequisiteFinding(
    val path: String,
    val prerequisite: String,
    val decision: CapabilityDecision,
    val evidenceHash: String,
    val mandatory: Boolean,
    val alternative: String? = null,
    val alternativeDecision: CapabilityDecision? = null,
    val definitionHash: String,
    val criterionIndexes: List<Int>,
) {
    val nextObjective: String get() = when {
        decision == CapabilityDecision.SUPPORTED -> "Retain the verified prerequisite for $path."
        decision == CapabilityDecision.UNRESOLVED -> "Inspect unresolved prerequisite $prerequisite for $path."
        mandatory -> "Preserve required $prerequisite; request build-owner review for $path."
        alternativeDecision == CapabilityDecision.SUPPORTED ->
            "Review $alternative instead of $prerequisite for $path; verify API usage before coding."
        else -> "Find a supported alternative to $prerequisite for $path without changing the required outcome."
    }
}

/** Exact local checks only. An unavailable or inapplicable observation is not a negative result. */
fun <T : Any> ProbeProposal<T>.evaluate(observation: CapabilityObservation<T>?): CapabilityDecision =
    when {
        !complete || observation == null || observation.probe != this || observation.source.isBlank() || observation.measured == null ->
            CapabilityDecision.UNRESOLVED
        observation.measured == question.expected -> CapabilityDecision.SUPPORTED
        else -> CapabilityDecision.CONTRADICTED
    }
