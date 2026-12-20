package com.orchard.backend.attention

import com.orchard.backend.analysis.ExecutionPlanOperation
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.serialization.json.Json

data class WorkerAccess(
    val fingerprint: String?,
    val blocker: String? = null,
)

internal fun hostKnowledge() = EnvironmentKnowledge(
    hostPlatform = listOf("os.name", "os.version", "os.arch").joinToString("/") { System.getProperty(it, "unknown") },
    workerAccess = "UNVERIFIED",
    workerAccessHash = null,
    deliveredRuntime = "UNVERIFIED: require artifact-linked identity, permissions and allow/deny observations at deployment.",
)

internal class EnvironmentAttention(
    val evaluation: AttentionEvaluation,
    val knowledge: EnvironmentKnowledge,
    val diagnostic: String?,
)

internal fun compileEnvironmentAttention(
    revision: String,
    operations: List<ExecutionPlanOperation>,
    observe: (ExecutionPlanOperation) -> WorkerAccess,
): EnvironmentAttention {
    val host = hostKnowledge()
    val basis = stagedPlanHash(Json.encodeToString(listOf(host.hostPlatform, revision)))
    val requirements = operations.map { operation ->
        val claim = AttentionClaim(operation.action, AttentionCondition.AVAILABLE, operation.path,
            "worker-filesystem-v1", basis)
        AttentionRequirement(operation.order, claim, true, emptyList())
    }
    val access = operations.associate { it.order to observe(it) }
    val observations = requirements.mapNotNull { requirement ->
        val fact = access.getValue(requirement.order)
        val reference = fact.fingerprint?.takeIf { fact.blocker == null } ?: return@mapNotNull null
        AttentionEvidence(requirement.claim, AttentionFact(AttentionEvidenceKind.LOCAL, reference, CapabilityDecision.SUPPORTED))
    }
    val graph = AttentionDependencyGraph(operations.associate { it.order to it.dependsOnOrders.filter(access::containsKey) }, requirements)
    val evaluation = graph.evaluate(observations)
    val missing = evaluation.nextObjective()
    val diagnostic = missing?.let { objective ->
        val requirement = objective.requirement
        val reason = access.getValue(requirement.order).blocker ?: "worker access is unobserved"
        "INVESTIGATE: ${requirement.claim.capability} ${requirement.claim.scope} at $revision: $reason. " +
            "Recheck the reserved worker environment. Affected operations: ${objective.suspendedOrders.joinToString()}."
    }
    val hash = if (missing == null && operations.isNotEmpty()) stagedPlanHash(Json.encodeToString(evaluation.project(access.keys))) else null
    val knowledge = if (hash == null) host else host.copy(
        workerAccess = "Filesystem prerequisites observed for active edits only; no additional authority.",
        workerAccessHash = hash,
    )
    return EnvironmentAttention(evaluation, knowledge, diagnostic)
}
