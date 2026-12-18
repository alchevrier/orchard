package com.orchard.backend.attention

import com.orchard.backend.analysis.ExecutableWorkPackage
import com.orchard.backend.analysis.PLAN_OPERATION_CREATE
import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.analysis.allowedWorkPackageActions
import com.orchard.backend.workspace.DesignRevision
import com.orchard.backend.workspace.ProjectGenesisRevision
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.serialization.json.Json

internal fun protectedPaths(plan: RepositoryExecutionPlan, work: ExecutableWorkPackage): Set<String> =
    plan.content.scopeCoverage.flatMap { it.compliantEvidencePaths }.toSet() +
        work.evidence.citations.filter { it.compliantReadOnly }.map { it.path }

class ProtectedFiles internal constructor(
    val baseRevision: String,
    val revision: String,
    val paths: Set<String>,
    original: Map<String, String>,
    observed: Map<String, String>,
    error: String? = null,
) {
    val diagnostic: String?
    internal val fact: AttentionFact

    init {
        require(paths.isNotEmpty())
        val missing = paths.filter { original[it].isNullOrBlank() || observed[it].isNullOrBlank() }
        val changed = (paths - missing).filter { original[it] != observed[it] }
        diagnostic = when {
            changed.isNotEmpty() -> "OWNER_REVIEW: protected files changed at $revision: ${changed.sorted()}."
            missing.isNotEmpty() -> "INVESTIGATE: missing protected file identities at $revision: ${missing.sorted()}. ${error.orEmpty()}".trimEnd()
            else -> null
        }
        val reference = stagedPlanHash(Json.encodeToString(listOf(baseRevision, revision) +
            paths.sorted().flatMap { listOf(it, original[it], observed[it]) }))
        fact = AttentionFact(AttentionEvidenceKind.LOCAL, reference, when {
            changed.isNotEmpty() -> CapabilityDecision.CONTRADICTED
            missing.isNotEmpty() -> CapabilityDecision.UNRESOLVED
            else -> CapabilityDecision.SUPPORTED
        })
    }
}

internal fun codingOutcomeAttention(
    plan: RepositoryExecutionPlan,
    work: ExecutableWorkPackage,
    genesis: ProjectGenesisRevision?,
    design: DesignRevision?,
    environment: EnvironmentKnowledge?,
    protection: ProtectedFiles?,
): OutcomeAttention {
    val orders = work.operations.operations.map { it.order }.toSet()
    val operations = plan.content.operations.filter { it.order in orders }
    val expected = allowedWorkPackageActions(operations.map { it.action })
    val actual = work.ownership.allowedActions.distinct().sorted()
    val protectedPaths = protectedPaths(plan, work)
    require(protection == null || protection.baseRevision == plan.baseRevision && protection.paths == protectedPaths) {
        "Protected file evidence does not match the admitted scope."
    }
    val authorityMismatch = when {
        work.design.admittedDesign != plan.admittedDesign || plan.admittedDesign?.hash != design?.hash ->
            "The outcome design differs from the admitted plan."
        operations.any { it.path in protectedPaths } -> "Active mutation overlaps read-only evidence."
        operations.size != orders.size || work.operations.operations.any { operation ->
            operations.none { it.order == operation.order && it.action == operation.action && it.path == operation.path }
        } -> "Active operations differ from the admitted plan."
        operations.map { it.path }.toSet() != work.ownership.paths.toSet() ||
            operations.filter { it.action == PLAN_OPERATION_CREATE }.map { it.path }.toSet() != work.ownership.createPaths.toSet() ->
            "File authority differs from the active operations."
        actual != expected -> "Action authority differs from need: excess=${actual - expected}, missing=${expected - actual}."
        else -> null
    }
    return compileOutcomeAttention(work.intent.definitionHash, work.repositoryRevision,
        operations.flatMap { it.acceptanceCriteria }.distinct(), operations.map { it.path }.toSet(),
        genesis, design, work.hash, authorityMismatch, protectedPaths, environment ?: hostKnowledge(), protection)
}

internal fun compileOutcomeAttention(
    definitionHash: String,
    revision: String,
    criteria: List<String>,
    paths: Set<String>,
    genesis: ProjectGenesisRevision?,
    design: DesignRevision?,
    packageHash: String? = null,
    authorityMismatch: String? = null,
    protectedPaths: Set<String> = emptySet(),
    environment: EnvironmentKnowledge = hostKnowledge(),
    protection: ProtectedFiles? = null,
): OutcomeAttention {
    require(genesis == null || genesis.admitted) { "Outcome reasoning requires admitted Genesis." }
    val checks = mutableListOf<HypothesisCheck>()
    val runtime = mutableSetOf<OutcomeHypothesis>()
    val basis = stagedPlanHash(Json.encodeToString(listOf(definitionHash, revision, genesis?.hash, design?.hash) + paths.sorted()))
    fun add(subject: String, prediction: String, support: String, refutation: String,
            condition: AttentionCondition = AttentionCondition.APPLICABLE, criterion: Int? = null, operational: Boolean = false,
            method: String = "outcome-v1", parents: List<Int> = emptyList()) {
        val hypothesis = OutcomeHypothesis(subject, prediction, support, refutation)
        if (operational) runtime += hypothesis
        checks += HypothesisCheck(hypothesis, basis, listOf(method), condition, criterion, parents)
    }
    val observations = mutableListOf<AttentionEvidence>()
    if (packageHash != null) {
        add("work package", "Only active operations have mutation authority.",
            "Exact match of actions and paths to the admitted plan.", "Missing or surplus authority.", method = "package-authority-v1")
        val result = if (authorityMismatch == null) CapabilityDecision.SUPPORTED else CapabilityDecision.CONTRADICTED
        observations += AttentionEvidence(checks.single().claims.values.single(), AttentionFact(AttentionEvidenceKind.LOCAL, packageHash, result))
    }
    val components = genesis?.components.orEmpty()
    val owners = components.filter { component ->
        component.repositoryPaths.any { root ->
            val prefix = root.trimEnd('/')
            paths.any { it == prefix || it.startsWith("$prefix/") }
        }
    }
    val boundary = owners.joinToString { it.componentId }.ifBlank { "active scope" }
    val audience = genesis?.experience?.audience?.ifBlank { null }
    if (protectedPaths.isNotEmpty()) {
        add("read-only evidence", "Existing compliant assets remain unchanged.",
            "Compare each protected file hash with its pinned original.", "Any missing or changed protected file.", method = "git-entry-v1")
        if (protection != null) observations += AttentionEvidence(checks.last().claims.values.single(), protection.fact)
    }
    add(boundary, "Only authorized effects cross the trust boundary. Audience does not grant permission.",
        "Observe effective identity, process isolation and permitted connections; compare allowed and denied access to each affected resource.",
        "Unauthorized disclosure or change.", operational = true)
    add(boundary, "Failure preserves protected state.",
        "Compare protected storage before and after failure, restart or resource exhaustion where applicable.",
        "Partial writes or sensitive error output.", operational = true)
    add(boundary, "Each proposed privilege and dependency is necessary.",
        "Omit one at a time: identify the lost obligation against a passing baseline.",
        "All obligations still hold without it.", AttentionCondition.NECESSARY)

    val byId = components.associateBy { it.componentId }
    for (owner in owners) {
        for (id in owner.dependsOn) {
            val dependency = byId.getValue(id)
            val crossing = "${owner.componentId} -> $id"
            add(crossing, "Inputs from ${owner.componentId} cannot extend authority over ${dependency.responsibility}",
                "Compare allowed and denied effects under the effective identity at $id.",
                "An out-of-scope effect or disclosure at $id.", operational = true)
            add(crossing, "${owner.responsibility} requires ${dependency.responsibility}",
                "A passing baseline loses a named obligation when $id is omitted.",
                "All obligations hold independently of $id.", AttentionCondition.NECESSARY)
        }
        // Sharing a requirement suggests impact even without an import or declared dependency.
        for (peer in components) {
            if (peer == owner) continue
            val shared = owner.requirementIds.intersect(peer.requirementIds.toSet())
            if (shared.isEmpty() && owner.componentId !in peer.dependsOn) continue
            val reason = if (shared.isEmpty()) "declared consumer" else "shared ${shared.sorted().joinToString()}"
            add("${owner.componentId} and ${peer.componentId} ($reason)", "The change affects ${peer.responsibility}",
                "Observed difference with and without the change under identical inputs.",
                "Equivalent observed behavior across the affected criteria.")
        }
    }
    design?.content?.let { admitted ->
        add("design security: ${admitted.securityImpact}", "The design respects the intended access boundary.",
            "Check against effective permissions and observed effects.",
            "Observed access exceeds the admitted boundary.", operational = true)
        admitted.failureModes.forEach { mode ->
            add("failure: $mode", "The admitted invariants survive this failure.",
                "Compare protected state before and after this failure.", "An invariant is lost.", operational = true)
        }
        admitted.assumptions.forEach { assumption ->
            add("design assumption", assumption, "Independent observation in the target environment.",
                "A reproducible counterexample in that environment.")
        }
    }
    val controls = (1..checks.size).toList()
    criteria.forEachIndexed { index, criterion ->
        add("criterion ${index + 1}", criterion, "Independent behavioral check on this revision.",
            "A result inconsistent with the criterion.", criterion = index, parents = controls)
    }
    val open = resolveHypotheses(checks, observations).outstanding
    val blocker = authorityMismatch ?: protection?.diagnostic
    return OutcomeAttention(genesis?.hash, design?.hash, audience, open, blocker, environment,
        open.indices.filter { open[it] in runtime }, protection?.fact?.reference)
}
