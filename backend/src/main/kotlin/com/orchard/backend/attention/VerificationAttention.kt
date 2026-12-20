package com.orchard.backend.attention

import com.orchard.backend.agent.ResolvedToolchainPolicy
import com.orchard.backend.agent.VerificationKnowledge
import com.orchard.backend.analysis.PLAN_OPERATION_CREATE
import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.workspace.CRITERION_HUMAN
import com.orchard.backend.workspace.EvidenceRequirement
import com.orchard.backend.workspace.WorkflowRunView
import com.orchard.backend.workspace.admittedAcceptanceVerifications
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun EvidenceRequirement.admittedCommands(acceptance: List<String>): List<String> =
    verification?.takeIf(String::isNotBlank)?.let(::listOf)
        ?: if (kind == "ACCEPTANCE") admittedAcceptanceVerifications(acceptance) else emptyList()

internal val EvidenceRequirement.policyKind: String get() = if (kind == "REGRESSION_TEST") "TEST" else kind

@Serializable
internal data class VerificationInvestigation(
    val objective: String,
    val revision: String,
    val paths: List<String>,
    val question: String,
    val requiredEvidence: String,
    val knownMethods: List<String>,
    val sources: Map<String, String>,
    val authority: String = "Identify a procedure only. Do not execute commands, edit files or change acceptance.",
) {
    val diagnostic: String get() = "INVESTIGATE: $question Target: ${paths.take(4)} at $revision. " +
        "Pinned sources: $sources. Known methods: $knownMethods. Required: $requiredEvidence $authority"
}

internal data class VerificationAttention(
    val evaluation: AttentionEvaluation,
    val investigation: VerificationInvestigation?,
    val knowledge: VerificationKnowledge?,
)

/** These claims concern permission to verify, never the outcome of verification. */
internal fun compileVerificationAttention(
    run: WorkflowRunView,
    plan: RepositoryExecutionPlan?,
    policy: ResolvedToolchainPolicy?,
    methodSources: (String) -> List<String> = { emptyList() },
    pinnedSources: (String, List<String>) -> Map<String, String> = { _, _ -> emptyMap() },
): VerificationAttention {
    val manifest = requireNotNull(run.workDefinition)
    val definition = manifest.definition
    val revision = plan?.baseRevision ?: requireNotNull(run.context.workspaceReservation).baseRevision
    val acceptance = definition.acceptanceCriteria.map { it.verification }
    val checks = run.workflow.evidenceContract.requirements.filter {
        // Legacy runs without plans can collect partial candidate evidence before manual acceptance.
        val manualAcceptance = plan == null && it.kind == "ACCEPTANCE" &&
            it.admittedCommands(acceptance).isEmpty() && policy?.commands?.containsKey(it.kind) != true
        it.gate != CRITERION_HUMAN && it.kind != "SOURCE_DIFF" && !manualAcceptance
    }
    val inquiries = checks.map { check ->
        val scope = check.criterionId ?: check.kind
        val basis = stagedPlanHash("${manifest.hash}:$revision:${plan?.hash.orEmpty()}:${Json.encodeToString(check)}")
        HypothesisCheck(OutcomeHypothesis(scope, check.kind, check.description, "No applicable authorized procedure."),
            basis, listOf("authorized-verification-v1"), AttentionCondition.AVAILABLE)
    }
    val methods = mutableListOf<String>()
    val observations = inquiries.mapIndexedNotNull { index, inquiry ->
        val check = checks[index]
        val explicit = check.admittedCommands(acceptance)
        val reference = when {
            explicit.isNotEmpty() -> manifest.hash
            policy?.commands?.containsKey(check.policyKind) == true ->
                stagedPlanHash("${policy.packId}:${policy.profileId}:${Json.encodeToString(policy.commands.getValue(check.policyKind))}")
            else -> return@mapIndexedNotNull null
        }
        methods += check.kind
        AttentionEvidence(inquiry.claims.values.single(), AttentionFact(AttentionEvidenceKind.LOCAL, reference, CapabilityDecision.SUPPORTED))
    }
    val evaluation = resolveHypotheses(inquiries, observations).evaluation
    val gap = evaluation.nextObjective()?.requirement
    val investigation = gap?.let { missing ->
        val operations = plan?.content?.operations.orEmpty()
        val affected = operations.filter { missing.purpose in it.acceptanceCriteria }.ifEmpty { operations }
        val paths = affected.map { it.path }.distinct().ifEmpty {
            compileRepositoryAnalysisAttentionFrame("DELIVER_CHANGE", revision, manifest, emptySet())
                .correlations.flatMap { it.coordinatePaths }.distinct()
        }
        val citations = plan?.content?.evidence.orEmpty().filter { it.contentHash.isNotBlank() }.associate { it.path to it.contentHash }
        // A CREATE destination has no original blob. Use the admitted evidence for its scope instead.
        val anchorPaths = if (affected.isEmpty()) paths else affected.flatMap { operation ->
            if (operation.action != PLAN_OPERATION_CREATE) listOf(operation.path)
            else plan?.content?.scopeCoverage.orEmpty().filter { operation.order in it.operationOrders }
                .flatMap { it.evidencePaths }.filter { it in citations }
        }
        val anchors = anchorPaths.distinct().take(4)
        val sources = citations.filterKeys { it in anchors }
        val remaining = anchors - sources.keys
        val pinned = if (remaining.isEmpty()) sources else sources + pinnedSources(revision, remaining)
            .filter { (path, hash) -> path in remaining && hash.isNotBlank() }
        val candidates = if (policy != null && anchors.isNotEmpty() && pinned.keys.containsAll(anchors)) {
            methodSources(checks[missing.order - 1].policyKind)
        } else emptyList()
        VerificationInvestigation(definition.requestedOutcome, revision, paths,
            missing.verificationQuestion(definition.requestedOutcome, candidates, anchors, pinned.keys),
            "An admitted verification method for ${missing.purpose}", methods, pinned)
    }
    return VerificationAttention(evaluation, investigation,
        policy?.takeIf { investigation == null }?.let { VerificationKnowledge(it.policyHash, methods) })
}
