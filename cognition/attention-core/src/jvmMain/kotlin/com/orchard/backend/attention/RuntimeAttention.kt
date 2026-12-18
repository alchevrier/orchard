package com.orchard.backend.attention

import kotlinx.serialization.json.Json

data class RuntimeBinding(
    val revision: String,
    val artifactHash: String,
    val instance: String,
    val policyHash: String,
)

enum class RuntimeControl { ALLOW, DENY, FAILURE }

/** Only independent runtime observations belong here, never model output or build results. */
data class RuntimeObservation(
    val binding: RuntimeBinding,
    val obligation: OutcomeHypothesis,
    val environmentHash: String,
    val control: RuntimeControl,
    val evidenceHash: String,
    val conforms: Boolean,
)

private val digest = Regex("[0-9a-f]{64}")

fun compileRuntimeAttention(
    revision: String,
    obligations: List<OutcomeHypothesis>,
    binding: RuntimeBinding? = null,
    environments: Map<OutcomeHypothesis, String> = emptyMap(),
    observations: List<RuntimeObservation> = emptyList(),
): HypothesisResolution {
    require(obligations.isNotEmpty() && obligations.distinct() == obligations)
    val target = binding?.takeIf {
        revision.isNotBlank() && it.revision == revision && it.instance.isNotBlank() &&
            it.artifactHash.matches(digest) && it.policyHash.matches(digest)
    }
    val evidence = mutableListOf<AttentionEvidence>()
    val current = observations.filter { it.binding == target && it.evidenceHash.matches(digest) }
        .groupBy { it.obligation }
    val checks = obligations.map { obligation ->
        val environment = environments[obligation]?.takeIf { it.matches(digest) }
        val basis = attentionDigest(Json.encodeToString(listOf(revision, target?.artifactHash, target?.instance,
            target?.policyHash, environment)))
        val check = HypothesisCheck(obligation, basis, RuntimeControl.entries.map { "runtime-v1:${it.name}" },
            evidenceKind = AttentionEvidenceKind.VERIFIED_DISCOVERY)
        for (observation in current[obligation].orEmpty()) {
            if (environment == null || observation.environmentHash != environment) continue
            val result = if (observation.conforms) CapabilityDecision.SUPPORTED else CapabilityDecision.CONTRADICTED
            evidence += AttentionEvidence(check.claims.getValue("runtime-v1:${observation.control.name}"),
                AttentionFact(AttentionEvidenceKind.VERIFIED_DISCOVERY, observation.evidenceHash, result))
        }
        check
    }
    return resolveHypotheses(checks, evidence)
}
