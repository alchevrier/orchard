package com.orchard.backend.attention

internal data class CapabilityQuestion<T : Any>(
    val claimId: String,
    val operation: String,
    val scope: String,
    val expected: T,
)

internal data class ProbeProposal<T : Any>(
    val question: CapabilityQuestion<T>,
    val method: String,
    val environment: Map<String, String>,
)

internal data class CapabilityObservation<T : Any>(
    val probe: ProbeProposal<T>,
    val source: String,
    val measured: T?,
)

internal enum class CapabilityDecision { SUPPORTED, CONTRADICTED, UNRESOLVED }

/** Exact local checks only. An unavailable or inapplicable observation is not a negative result. */
internal fun <T : Any> ProbeProposal<T>.evaluate(observation: CapabilityObservation<T>?): CapabilityDecision =
    when {
        observation == null || observation.probe != this || observation.source.isBlank() || observation.measured == null ->
            CapabilityDecision.UNRESOLVED
        observation.measured == question.expected -> CapabilityDecision.SUPPORTED
        else -> CapabilityDecision.CONTRADICTED
    }
