package com.orchard.backend.attention

import com.orchard.backend.agent.ResolvedToolchainPolicy
import com.orchard.backend.agent.VerificationCommand
import com.orchard.backend.agent.VerificationKnowledge
import com.orchard.backend.analysis.PLAN_OPERATION_CREATE
import com.orchard.backend.analysis.PLAN_OPERATION_VERIFY
import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.workspace.CRITERION_HUMAN
import com.orchard.backend.workspace.EvidenceRecord
import com.orchard.backend.workspace.EvidenceRequirement
import com.orchard.backend.workspace.WorkflowRunView
import com.orchard.backend.workspace.admittedAcceptanceVerifications
import com.orchard.backend.workspace.methodRequirementHash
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

internal const val OBSERVED_VERIFICATION = "observed-verification-v1"
internal data class VerificationMethod(val command: String, val source: String? = null)

internal class VerificationAttention(
    val evaluation: AttentionEvaluation,
    val investigation: VerificationInvestigation?,
    val knowledge: VerificationKnowledge?,
    private val inquiries: List<HypothesisCheck>,
    private val observations: List<AttentionEvidence>,
    private val commands: Map<String, VerificationMethod>,
    private val runtimes: Map<String, String>,
) {
    // Authorization is a prerequisite of observing a check, not evidence that it passed.
    fun feedback(revision: String, evidence: List<EvidenceRecord>): VerificationFeedback {
        val facts = observations.toMutableList()
        val results = inquiries.mapIndexed { index, inquiry ->
            val method = inquiry.claims.values.single()
            val reference = observations.singleOrNull {
                it.claim == method && it.fact.decision == CapabilityDecision.SUPPORTED
            }?.fact?.reference
            val runtime = runtimes[method.capability]
            val controls = listOfNotNull(OBSERVED_VERIFICATION, runtime?.let { INPUT_OMISSION_CONTROL })
            val check = HypothesisCheck(
                OutcomeHypothesis(method.scope, method.capability, "A passing check at $revision.", "The check failed."),
                "${method.environment}:$reference:$revision", controls, parents = listOf(index + 1),
            )
            val claim = check.claims.getValue(OBSERVED_VERIFICATION)
            val receipt = evidence.lastOrNull { it.kind == method.capability && it.revision == revision }
            if (reference != null && receipt != null && receipt.verificationBasis == claim.environment &&
                VerificationMethod(receipt.command, receipt.verificationSource) == commands[method.capability]) {
                facts += AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL,
                    "evidence:${receipt.evidenceId}#${receipt.outputHash}",
                    if (receipt.passed) CapabilityDecision.SUPPORTED else CapabilityDecision.CONTRADICTED))
                receipt.inputTrial?.takeIf { it.runtimeHash == runtime }?.let { trial ->
                    facts += AttentionEvidence(check.claims.getValue(INPUT_OMISSION_CONTROL),
                        AttentionFact(AttentionEvidenceKind.LOCAL,
                            "trial:${receipt.evidenceId}#${stagedPlanHash(Json.encodeToString(trial))}", trial.decision))
                }
            }
            check
        }
        return VerificationFeedback(resolveHypotheses(inquiries + results, facts).evaluation, results, runtimes)
    }
}

internal class VerificationFeedback(
    val evaluation: AttentionEvaluation,
    private val results: List<HypothesisCheck>,
    val runtimes: Map<String, String>,
) {
    fun result(kind: String): AttentionOperation? {
        val index = results.indexOfFirst { it.hypothesis.prediction == kind }
        if (index == -1) return null
        return evaluation.project(listOf(results.size + index + 1)).last()
    }
}

/** These claims concern permission to verify, never the outcome of verification. */
internal fun compileVerificationAttention(
    run: WorkflowRunView,
    plan: RepositoryExecutionPlan?,
    policy: ResolvedToolchainPolicy?,
    priorMethod: (String, Map<String, String>) -> String? = { _, _ -> null },
    methodSources: (String) -> List<String> = { emptyList() },
    repositorySources: (String, String, List<String>) -> List<String> = { _, _, _ -> emptyList() },
    matchesProcedure: (String, VerificationCommand) -> Boolean = { _, _ -> false },
    runtimeHash: (VerificationCommand) -> String = { error("Verification runtime evidence unavailable.") },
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
        val requirement = run.workflow.evidenceContract.methodRequirementHash(check, null)
        val basis = stagedPlanHash("${manifest.hash}:$revision:${plan?.hash.orEmpty()}:$requirement")
        HypothesisCheck(OutcomeHypothesis(scope, check.kind, check.description, "No applicable authorized procedure."),
            basis, listOf("authorized-verification-v1"), AttentionCondition.AVAILABLE)
    }
    val methods = mutableListOf<String>()
    val commands = mutableMapOf<String, VerificationMethod>()
    val runtimes = mutableMapOf<String, String>()
    val stale = mutableMapOf<Int, String>()
    val observations = inquiries.mapIndexedNotNull { index, inquiry ->
        val check = checks[index]
        val explicit = check.admittedCommands(acceptance)
        val reference = when {
            explicit.isNotEmpty() -> manifest.hash
            policy?.commands?.containsKey(check.policyKind) == true -> {
                val command = policy.commands.getValue(check.policyKind)
                val identity = stagedPlanHash("${policy.packId}:${policy.packVersion}:${policy.profileId}:${Json.encodeToString(command)}")
                val source = command.repositorySource
                if (source == null) identity else {
                    if (!matchesProcedure(revision, command)) {
                        stale[index + 1] = source
                        return@mapIndexedNotNull null
                    }
                    val runtime = if (command.inputOmissionTrial != null) runtimeHash(command).also {
                        runtimes[check.kind] = it
                    } else null
                    listOfNotNull("$source@$identity", hostKnowledge().hostPlatform, runtime).joinToString(":")
                }
            }
            else -> return@mapIndexedNotNull null
        }
        methods += check.kind
        if (explicit.size <= 1) commands[check.kind] = explicit.singleOrNull()?.let { VerificationMethod(it) }
            ?: requireNotNull(policy).commands.getValue(check.policyKind).let { VerificationMethod(it.canonical(), it.repositorySource) }
        AttentionEvidence(inquiry.claims.values.single(), AttentionFact(AttentionEvidenceKind.LOCAL, reference, CapabilityDecision.SUPPORTED))
    }.toMutableList()
    var evaluation = resolveHypotheses(inquiries, observations).evaluation
    val investigation = evaluation.nextObjective()?.let { objective ->
        val missing = objective.requirement
        val operations = plan?.content?.operations.orEmpty().filterNot { it.action == PLAN_OPERATION_VERIFY }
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
        val check = checks[missing.order - 1]
        val mismatch = stale[missing.order]
        val lookup = if (mismatch == null) objective.verificationLookup(anchors, pinned.keys) else null
        val candidates = if (lookup != null && policy != null) {
            methodSources(check.policyKind)
        } else emptyList()
        val prior = if (candidates.isEmpty()) null else priorMethod(revision, candidates.associateBy {
            run.workflow.evidenceContract.methodRequirementHash(check, it)
        })
        val sourcesForReview = if (lookup != null && candidates.isEmpty()) {
            repositorySources(revision, check.policyKind, lookup)
        } else candidates
        val leads = pinned.map { (path, hash) -> "anchor:$path#$hash" } + sourcesForReview + listOfNotNull(prior, mismatch)
        observations += leads.map { reference ->
            AttentionEvidence(missing.claim, AttentionFact(AttentionEvidenceKind.LOCAL, reference, CapabilityDecision.UNRESOLVED))
        }
        evaluation = resolveHypotheses(inquiries, observations).evaluation
        val dependency = requireNotNull(evaluation.nextObjective())
        VerificationInvestigation(definition.requestedOutcome, revision, paths,
            dependency.verificationQuestion(definition.requestedOutcome, anchors, pinned.keys, prior, mismatch),
            "An admitted verification method for ${missing.purpose}", methods, pinned)
    }
    return VerificationAttention(evaluation, investigation,
        policy?.takeIf { investigation == null }?.let { VerificationKnowledge(it.policyHash, methods) },
        inquiries, observations, commands, runtimes)
}
