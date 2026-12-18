package com.orchard.backend.attention

import com.orchard.backend.agent.ResolvedToolchainPolicy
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

@Serializable
internal data class VerificationKnowledge(
    val policyHash: String,
    val knownMethods: List<String>,
    val assignment: String = "Resolve only the active implementation gap. Orchard runs these checks; no result is implied.",
)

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
        val paths = operations.filter { missing.purpose in it.acceptanceCriteria }.ifEmpty { operations }
            .map { it.path }.distinct().ifEmpty {
                compileRepositoryAnalysisAttentionFrame("DELIVER_CHANGE", revision, manifest, emptySet())
                    .correlations.flatMap { it.coordinatePaths }.distinct()
            }
        val anchors = paths.take(4)
        val sources = plan?.content?.evidence.orEmpty().filter { it.path in anchors }.associate { it.path to it.contentHash }
        val remaining = anchors - sources.keys
        VerificationInvestigation(definition.requestedOutcome, revision, paths,
            "Which authorized procedure can establish ${missing.claim.capability} for ${definition.requestedOutcome}?",
            "An admitted verification method for ${missing.purpose}", methods,
            if (remaining.isEmpty()) sources else sources + pinnedSources(revision, remaining).filterKeys { it in remaining })
    }
    return VerificationAttention(evaluation, investigation,
        policy?.takeIf { investigation == null }?.let { VerificationKnowledge(it.policyHash, methods) })
}
