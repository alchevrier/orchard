package com.orchard.backend.attention

import java.time.LocalDate
import kotlinx.serialization.Serializable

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

@Serializable
enum class CapabilityDecision { SUPPORTED, CONTRADICTED, UNRESOLVED }

internal data class VersionedGuide<T : Any>(
    val observation: CapabilityObservation<T>,
    val coveredVersion: String,
    val published: LocalDate,
)

/** A guide's publication and stated coverage matter; indexing it later does not extend coverage. */
internal fun <T : Any> ProbeProposal<T>.selectEvidence(
    local: CapabilityObservation<T>?,
    guides: List<VersionedGuide<T>>,
    targetVersion: String,
    released: LocalDate?,
): CapabilityObservation<T>? {
    if (evaluate(local) != CapabilityDecision.UNRESOLVED) return local
    val applicable = guides.filter {
        targetVersion.isNotBlank() && it.coveredVersion == targetVersion &&
            (released == null || !it.published.isBefore(released)) &&
            evaluate(it.observation) != CapabilityDecision.UNRESOLVED
    }
    if (applicable.map { it.observation.measured }.distinct().size != 1) return null
    return applicable.maxByOrNull { it.published }?.observation
}

/** Interprets a captured inventory, never authorizes the collection of another one. */
internal interface CapabilityInventory {
    val method: String
    val environment: Map<String, String>
    val source: String
    fun measure(operation: String, scope: String): Boolean?

    fun observe(question: CapabilityQuestion<Boolean>): CapabilityObservation<Boolean> =
        CapabilityObservation(ProbeProposal(question, method, environment), source, measure(question.operation, question.scope))
}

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
internal fun <T : Any> ProbeProposal<T>.evaluate(observation: CapabilityObservation<T>?): CapabilityDecision =
    when {
        method.isBlank() || question.claimId.isBlank() || question.operation.isBlank() || question.scope.isBlank() ||
            environment.any { it.key.isBlank() || it.value.isBlank() } ||
            observation == null || observation.probe != this || observation.source.isBlank() || observation.measured == null ->
            CapabilityDecision.UNRESOLVED
        observation.measured == question.expected -> CapabilityDecision.SUPPORTED
        else -> CapabilityDecision.CONTRADICTED
    }
