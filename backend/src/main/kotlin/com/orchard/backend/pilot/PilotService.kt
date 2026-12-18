package com.orchard.backend.pilot

import com.orchard.backend.agent.CODING_ATTEMPT_BLOCKED
import com.orchard.backend.agent.CODING_ATTEMPT_RETRY_AUTHORIZED
import com.orchard.backend.agent.CompileCapabilityReview
import com.orchard.backend.agent.CODING_ATTEMPT_RETRY_CONSUMED
import com.orchard.backend.agent.CODING_ATTEMPT_SCOPE_ACCEPTED
import com.orchard.backend.agent.CODING_EXECUTION_BLOCKED
import com.orchard.backend.agent.CODING_EXECUTION_CLAIMED
import com.orchard.backend.agent.CODING_EXECUTION_COMPLETED
import com.orchard.backend.agent.CODING_EXECUTION_DEFERRED
import com.orchard.backend.agent.CODING_EXECUTION_FAILED
import com.orchard.backend.agent.CODING_EXECUTION_INTERRUPTED
import com.orchard.backend.agent.CODING_PROVIDER_FORMAT_DIAGNOSTIC
import com.orchard.backend.agent.CodingWorkerAttempt
import com.orchard.backend.agent.CodingWorkerExecutionView
import com.orchard.backend.agent.CodingWorkerService
import com.orchard.backend.agent.LEGACY_CODING_SOURCE_EVIDENCE_DIAGNOSTIC
import com.orchard.backend.agent.PostRunGradleFeedback
import com.orchard.backend.analysis.ANALYSIS_ATTEMPT_BLOCKED
import com.orchard.backend.analysis.ANALYSIS_ATTEMPT_RETRY_AUTHORIZED
import com.orchard.backend.analysis.ANALYSIS_ATTEMPT_RUNNING
import com.orchard.backend.analysis.PLAN_OPERATION_CREATE
import com.orchard.backend.analysis.RepositoryAnalysisAttempt
import com.orchard.backend.analysis.RepositoryAnalysisService
import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.analysis.RepositoryIntelligenceImporter
import com.orchard.backend.attention.PERSISTENCE_ABANDONED
import com.orchard.backend.attention.CODING_UNTRACED_PATH_PREFIX
import com.orchard.backend.attention.CODING_MISSING_PATH_PREFIX
import com.orchard.backend.attention.PERSISTENCE_ARCHITECTURE_REQUIRED
import com.orchard.backend.attention.PERSISTENCE_BUDGET_EXHAUSTED
import com.orchard.backend.attention.PERSISTENCE_CONTINUE
import com.orchard.backend.attention.PERSISTENCE_DEADLINE_BLOCKED
import com.orchard.backend.attention.PERSISTENCE_HUMAN_DECISION_REQUIRED
import com.orchard.backend.attention.PERSISTENCE_MODEL_CAPABILITY_LIMIT
import com.orchard.backend.attention.PERSISTENCE_POLICY_BLOCKED
import com.orchard.backend.attention.PERSISTENCE_RECURRENT_FAILURE
import com.orchard.backend.attention.PERSISTENCE_RESOURCE_DEFERRED
import com.orchard.backend.attention.PERSISTENCE_SKILL_REQUIRED
import com.orchard.backend.attention.PURPOSE_CLAIM_ACCEPTED
import com.orchard.backend.attention.PURPOSE_CLAIM_DEFINED
import com.orchard.backend.attention.PURPOSE_CLAIM_EVIDENCE_FAILED
import com.orchard.backend.attention.PURPOSE_CLAIM_EVIDENCE_PASSED
import com.orchard.backend.attention.PURPOSE_CLAIM_IMPLEMENTED_UNVERIFIED
import com.orchard.backend.conversation.COMMAND_ADMITTED
import com.orchard.backend.conversation.COMMAND_CORRELATED
import com.orchard.backend.conversation.COMMAND_DISPATCHED
import com.orchard.backend.conversation.COMMAND_FAILED
import com.orchard.backend.conversation.COMMAND_PROPOSED
import com.orchard.backend.conversation.COMMAND_REJECTED
import com.orchard.backend.conversation.ConversationConductorService
import com.orchard.backend.conversation.ConversationObjectiveRevision
import com.orchard.backend.conversation.ProjectSetupStatus
import com.orchard.backend.conversation.ProjectSetupStep
import com.orchard.backend.conversation.OBJECTIVE_ACTIVE
import com.orchard.backend.conversation.OBJECTIVE_AWAITING_ADMISSION
import com.orchard.backend.conversation.OBJECTIVE_BLOCKED
import com.orchard.backend.conversation.OBJECTIVE_CANCELLED
import com.orchard.backend.conversation.OBJECTIVE_CANDIDATE
import com.orchard.backend.conversation.OBJECTIVE_COMPLETED
import com.orchard.backend.conversation.OBJECTIVE_PAUSED
import com.orchard.backend.conversation.OBJECTIVE_READY
import com.orchard.backend.conversation.OBJECTIVE_SUPERSEDED
import com.orchard.backend.config.OrchardOperationMode
import com.orchard.backend.analysis.completedBy
import com.orchard.backend.resource.MachineResourceConfiguration
import com.orchard.backend.resource.MachineResourceController
import com.orchard.backend.resource.ResourceAdmissionDecision
import com.orchard.backend.vector.ModelProviderAuditEvent
import com.orchard.backend.vector.ModelProviderAuditLog
import com.orchard.backend.vector.ModelProfileConfiguration
import com.orchard.backend.vector.PROVIDER_LOCALITY_LOCAL
import com.orchard.backend.vector.formatModelInput
import com.orchard.backend.vector.modelBindingFingerprint
import com.orchard.backend.vector.withGptOssFinalChannel
import com.orchard.backend.workspace.DEFINITION_NEEDS_CLARIFICATION
import com.orchard.backend.workspace.DEFINITION_NEEDS_INVESTIGATION
import com.orchard.backend.workspace.DEFINITION_NEEDS_SPLIT
import com.orchard.backend.workspace.DEFINITION_READY
import com.orchard.backend.workspace.GENESIS_ADMISSION
import com.orchard.backend.workspace.GENESIS_ARCHITECTURE
import com.orchard.backend.workspace.GENESIS_BLUEPRINT
import com.orchard.backend.workspace.GENESIS_CLASSIFICATION
import com.orchard.backend.workspace.GENESIS_EXPERIENCE
import com.orchard.backend.workspace.GENESIS_READY
import com.orchard.backend.workspace.GRADLE_SETTINGS_PATH
import com.orchard.backend.workspace.MESSAGE_READY
import com.orchard.backend.workspace.PLAN_NODE_BLOCKED_DEFINITION
import com.orchard.backend.workspace.PLAN_NODE_BLOCKED_DEPENDENCY
import com.orchard.backend.workspace.PLAN_NODE_CANCELLED
import com.orchard.backend.workspace.PLAN_NODE_DONE
import com.orchard.backend.workspace.PLAN_NODE_ELIGIBLE
import com.orchard.backend.workspace.PLAN_NODE_RUNNING
import com.orchard.backend.workspace.RUN_STATE_CANCELLED
import com.orchard.backend.workspace.RUN_STATE_CONTEXT_READY
import com.orchard.backend.workspace.RUN_STATE_DONE
import com.orchard.backend.workspace.RUN_STATE_EVIDENCE_BLOCKED
import com.orchard.backend.workspace.RUN_STATE_EVIDENCE_PENDING
import com.orchard.backend.workspace.WorkflowRunView
import com.orchard.backend.workspace.WorkspaceSnapshot
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspace.gradleModuleProjects
import com.orchard.backend.analysis.coordinateAdmissionMatchesGraph
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class PilotObjectiveStatus(
    val objectiveId: Long,
    val projectId: Int? = null,
    val title: String,
    val state: String,
    val priority: Int,
)

@Serializable
data class PilotRunStatus(
    val runId: Long,
    val projectId: Int,
    val workItemId: Int,
    val title: String,
    val state: String,
    val workflowId: String,
    val repositoryRevision: String,
)

@Serializable
data class PilotOperationStatus(
    val type: String,
    val state: String,
    val attemptId: Long? = null,
    val diagnostic: String,
    val elapsedMillis: Long? = null,
    val promptHash: String? = null,
)

@Serializable
data class PilotModelStatus(
    val profileId: String? = null,
    val providerFingerprint: String? = null,
    val endpointId: String? = null,
    val bindingId: String? = null,
    val model: String? = null,
    val promptTokens: Int? = null,
    val contextWindowTokens: Int? = null,
    val maxOutputTokens: Int? = null,
    val latestPhase: String? = null,
    val providerPhases: List<String> = emptyList(),
    val providerElapsedMillis: Long? = null,
    val streamFrames: Int? = null,
    val promptEvalCount: Int? = null,
    val evalCount: Int? = null,
)

@Serializable
data class PilotEvidenceStatus(
    val present: List<String>,
    val missing: List<String>,
)

@Serializable
data class PilotResourceStatus(
    val activeLeases: Int,
    val reservedMemoryBytes: Long,
    val reservedCpuUnits: Int,
    val queuedRequests: Int,
    val lastDecision: String? = null,
    val lastReason: String? = null,
)

@Serializable
data class PilotAction(
    val id: String,
    val method: String,
    val path: String,
    val costClass: String,
    val reason: String,
    val requestBody: JsonObject = JsonObject(emptyMap()),
    val requiredInputs: List<String> = emptyList(),
)

@Serializable
enum class PilotTraceLevel { COMPACT, DECISION, DIAGNOSTIC }

@Serializable
data class PilotCompileScorecard(
    val reference: String,
    val planning: String,
    val attention: String,
    val execution: String,
    val tests: String,
    val recovery: String,
)

@Serializable
data class PilotCompileTrace(
    val level: PilotTraceLevel,
    val expected: String,
    val observed: String,
    val nextObjective: String,
    val attempts: List<PilotCompileAttempt>,
)

@Serializable
data class PilotCompileAttempt(
    val executionId: Long,
    val evidenceId: Long,
    val proposalHash: String?,
    val modelExecutionId: Long?,
    val attentionHash: String? = null,
    val promptHash: String? = null,
    val outputHash: String? = null,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val latencyMillis: Long? = null,
    val schemaValid: Boolean? = null,
)

@Serializable
data class PilotStatus(
    val operationMode: OrchardOperationMode,
    val state: String,
    val activeObjective: PilotObjectiveStatus? = null,
    val currentRun: PilotRunStatus? = null,
    val currentOperation: PilotOperationStatus? = null,
    val model: PilotModelStatus? = null,
    val evidence: PilotEvidenceStatus = PilotEvidenceStatus(emptyList(), emptyList()),
    val resources: PilotResourceStatus? = null,
    val authorizedActions: List<PilotAction> = emptyList(),
    val disallowedActions: List<PilotAction> = emptyList(),
    val atlasDomains: List<String> = emptyList(),
    val observedAt: String,
    val postRunFeedback: PostRunGradleFeedback? = null,
    val projectScopeId: Int? = null,
    val conversationScopeId: Long? = null,
    val compileReview: CompileCapabilityReview? = null,
    val scorecard: PilotCompileScorecard? = null,
    val compileTrace: PilotCompileTrace? = null,
    val dependencyObjective: com.orchard.backend.attention.AttentionObjective? = null,
)

@Serializable
data class PilotTransition(
    val from: String? = null,
    val to: String,
    val trigger: String,
    val authority: String,
    val evidence: List<String> = emptyList(),
    val resourcePredicate: String? = null,
    val retryOrStop: String? = null,
    val projection: String,
    val operatorMeaning: String,
    val terminal: Boolean = false,
)

@Serializable
data class PilotStateDomain(
    val id: String,
    val states: List<String>,
    val transitions: List<PilotTransition>,
)

class PilotService(
    private val workspace: WorkspaceStore,
    private val repositoryAnalysis: RepositoryAnalysisService? = null,
    private val conversationConductor: ConversationConductorService? = null,
    private val resourceController: MachineResourceController? = null,
    private val repositoryIntelligenceImporter: RepositoryIntelligenceImporter? = null,
    private val operationMode: OrchardOperationMode = OrchardOperationMode.AUTONOMOUS,
    private val providerEvents: () -> List<ModelProviderAuditEvent> = { ModelProviderAuditLog.recent() },
    private val now: () -> Instant = Instant::now,
    private val codingWorker: CodingWorkerService? = null,
    private val codingProfile: () -> ModelProfileConfiguration? = { null },
) {
    fun status(projectId: Int? = null, trace: PilotTraceLevel = PilotTraceLevel.COMPACT): PilotStatus {
        val status = compilePilotStatus(
            snapshot = workspace.snapshot(MESSAGE_READY),
            analysisAttempts = repositoryAnalysis?.attempts().orEmpty(),
            analysisPlans = repositoryAnalysis?.plans().orEmpty(),
            providerEvents = providerEvents(),
            resources = runCatching { resourceController?.configuration() }.getOrNull(),
            objectives = activeObjectives(),
            operationMode = operationMode,
            intelligenceReady = { run ->
                val reservation = run.context.workspaceReservation
                repositoryIntelligenceImporter == null || (reservation != null &&
                    repositoryIntelligenceImporter.compatible(run.context.projectId, reservation.baseRevision) != null)
            },
            coordinatesReady = { run ->
                if (repositoryIntelligenceImporter == null) {
                    true
                } else {
                    val reservation = run.context.workspaceReservation
                    val graph = reservation?.let {
                        repositoryIntelligenceImporter.compatible(run.context.projectId, it.baseRevision)
                    }
                    graph != null && coordinateAdmissionMatchesGraph(run.context.repositoryCoordinateAdmission, graph)
                }
            },
            repairBasisCurrent = { proposal -> workspace.coordinateRepairBasisCurrent(proposal.proposal) },
            now = now(),
            codingAttempts = codingWorker?.attempts().orEmpty(),
            codingRunning = { runId -> codingWorker?.isExecuting(runId) == true },
            codingProfile = codingProfile,
            legacyCodingFraming = ::hasLegacyCodingFraming,
            latestCodingExecution = ::latestCodingExecution,
            codingFeedbackContinuation = { plan -> codingWorker?.availableFeedbackContinuation(plan) },
            codingPostRunFeedback = { run, plan, blocked -> codingWorker?.postRunGradleFeedback(run, plan, blocked) },
            compileReview = { run, plan, retry -> codingWorker?.compileCapabilityReview(run, plan, retry) },
            reviewedSuccessor = { run, plan -> codingWorker?.reviewedSuccessor(run, plan) },
            verificationBlocker = { run, plan -> codingWorker?.verificationBlocker(run, plan) },
            environmentBlocker = { run, plan -> codingWorker?.environmentBlocker(run, plan) },
            projectScopeId = projectId,
        )
        if (status.compileReview != null) return compileTrace(status, status.compileReview, trace)
        if (status.currentRun != null || status.state == "RUNNING") return status
        val objectiveId = status.activeObjective?.objectiveId ?: return status
        val setup = conversationConductor?.projectSetupState(objectiveId) ?: return status
        if (setup.status == ProjectSetupStatus.HANDED_OFF) return status
        val running = setup.status == ProjectSetupStatus.DISPATCHING || (status.resources?.activeLeases ?: 0) > 0
        val feedback = setup.buildFeedbackHash.takeIf { operationMode == OrchardOperationMode.PILOTED }
        val action = when {
            running -> null
            feedback != null -> PilotAction(
                if (setup.buildFeedbackApiRecovery) "propose-greenfield-build-api-recovery" else "propose-greenfield-build-feedback",
                "POST", "/api/conversation-objectives/$objectiveId/continue",
                "MODEL_GREENFIELD_BUILD",
                if (setup.buildFeedbackApiRecovery) "One-time approval verifies the pinned Gradle API in a disposable build and requests " +
                    "only the repair at ${setup.buildFeedbackScope}. It does not rerun or promote the failed project build."
                else "One-time approval requests only the Gradle repair at ${setup.buildFeedbackScope}. " +
                    "This does not reset attempts, run Gradle, or promote the result.",
                buildJsonObject {
                    put("actor", "HUMAN")
                    put("buildFeedbackHash", feedback)
                },
            )
            setup.status == ProjectSetupStatus.BLOCKED -> null
            setup.status == ProjectSetupStatus.AWAITING_ADMISSION -> PilotAction(
                "admit-project-setup", "POST", "/api/conversation-commands/${setup.commandId}/admission",
                "HUMAN_AUTHORITY", setup.diagnostic,
                buildJsonObject {
                    put("actor", "HUMAN")
                    put("commandHash", requireNotNull(setup.commandHash))
                },
            )
            else -> PilotAction(
                "continue-project-setup", "POST", "/api/conversation-objectives/$objectiveId/continue",
                when {
                    setup.step == ProjectSetupStep.PLAN_FIRST_SLICE -> "MODEL_GREENFIELD_FILE_PLAN"
                    setup.step == ProjectSetupStep.PREPARE_BUILD -> "MODEL_GREENFIELD_BUILD"
                    setup.step?.modelBacked == true -> "MODEL_GENESIS_PROPOSAL"
                    else -> "DETERMINISTIC"
                },
                "The setup FSM selected ${setup.step}. This proposes the next command without admitting it.",
                buildJsonObject { put("actor", "HUMAN") },
            )
        }
        return status.copy(
            state = when {
                running -> "RUNNING"
                setup.status == ProjectSetupStatus.BLOCKED && feedback == null -> "BLOCKED"
                else -> "ACTION_REQUIRED"
            },
            currentOperation = PilotOperationStatus(
                "PROJECT_SETUP", setup.status.name,
                diagnostic = setup.diagnostic.ifBlank { "Next setup transition: ${setup.step}." },
            ),
            authorizedActions = listOfNotNull(action) + listOfNotNull(when {
                running -> null
                setup.status == ProjectSetupStatus.AWAITING_ADMISSION -> PilotAction(
                    "reject-project-setup", "POST", "/api/conversation-commands/${setup.commandId}/rejection",
                    "HUMAN_AUTHORITY", "Reject this exact pending proposal without changing Genesis or creating a repository.",
                    buildJsonObject {
                        put("actor", "HUMAN")
                        put("commandHash", requireNotNull(setup.commandHash))
                    },
                )
                setup.status == ProjectSetupStatus.READY && setup.buildRepairBasisHash != null -> PilotAction(
                    "run-greenfield-build-repair", "POST", "/api/conversation-objectives/$objectiveId/continue",
                    "MODEL_GREENFIELD_BUILD",
                    "Explicit human approval runs up to ${setup.remainingBuildAttempts} isolated BUILD attempts on this basis. " +
                        "It also allows one scoped retry if the final failure reveals verified Gradle API evidence not yet used in this loop. " +
                        "A worktree is not a process sandbox. This action does not promote the result.",
                    buildJsonObject {
                        put("actor", "HUMAN")
                        put("buildRepairBasisHash", setup.buildRepairBasisHash)
                        put("allowVerifiedFeedbackRetry", true)
                    },
                )
                else -> null
            }),
        )
    }

    private fun compileTrace(status: PilotStatus, review: CompileCapabilityReview, level: PilotTraceLevel): PilotStatus {
        val run = requireNotNull(status.currentRun)
        val history = codingWorker?.executions().orEmpty().filter {
            it.claim.runId == run.runId && it.claim.executionPlanHash == review.executionPlanHash
        }.takeLast(2)
        val observations = workspace.modelExecutions(run.workItemId).associateBy { it.executionId }
        val attempts = review.failedChecks.mapNotNull { check ->
            val execution = history.singleOrNull { it.result?.revision == check.revision } ?: return@mapNotNull null
            val result = requireNotNull(execution.result)
            val model = observations[result.modelExecutionId]
            PilotCompileAttempt(execution.claim.executionId, check.evidenceId, result.proposalHash, result.modelExecutionId,
                model?.attentionFrameHash, model?.promptHash, model?.outputHash, model?.inputTokens, model?.outputTokens,
                model?.latencyMillis, model?.schemaValid)
        }
        val recovery = when {
            review.reconciliationBasis != null -> "DISCOVER"
            review.discoveryStop != null -> "OWNER_REVIEW"
            review.plannerRejection != null && review.successor == null -> "OWNER_REVIEW"
            review.inspectionBasis == null -> "OWNER_REVIEW"
            review.inspectionHash == null -> "INSPECT"
            review.dependencyDecision == com.orchard.backend.attention.AttentionDecision.OWNER_REVIEW -> "OWNER_REVIEW"
            review.dependencyDecision == com.orchard.backend.attention.AttentionDecision.INVESTIGATE -> "INVESTIGATE"
            review.packageDecision == "CONTRADICTED" || review.unwiredSources.isNotEmpty() -> "REPLAN"
            else -> "INVESTIGATE"
        }
        val score = PilotCompileScorecard(
            reference = com.orchard.backend.workspace.stagedPlanHash(kotlinx.serialization.json.Json.encodeToString(review)),
            planning = if (review.packageDecision == "CONTRADICTED" || review.unwiredSources.isNotEmpty()) "CONFLICT" else "UNRESOLVED",
            attention = if (attempts.size == 2 && attempts.all { it.attentionHash != null }) "HASH_RECORDED" else "UNKNOWN",
            execution = "REPEATED_COMPILE_FAILURE",
            tests = if ("TEST" in status.evidence.missing) "NOT_RUN_AFTER_BUILD_FAILURE" else "CHECK_RECEIPTS",
            recovery = recovery,
        )
        val detail = when (level) {
            PilotTraceLevel.COMPACT -> null
            PilotTraceLevel.DECISION, PilotTraceLevel.DIAGNOSTIC -> PilotCompileTrace(
                level, "Compile ${review.path} under the admitted plan.",
                "Both javac checks rejected ${review.missingPackage}. Scaffold package: ${review.packageDecision ?: "UNKNOWN"}.",
                status.authorizedActions.singleOrNull()?.reason ?: review.diagnostic,
                if (level == PilotTraceLevel.DIAGNOSTIC) attempts else attempts.map {
                    PilotCompileAttempt(it.executionId, it.evidenceId, it.proposalHash, it.modelExecutionId)
                },
            )
        }
        return status.copy(scorecard = score, compileTrace = detail)
    }

    fun atlas(): List<PilotStateDomain> = PilotStateAtlas.domains

    fun intakeStatus(conversationId: Long?): PilotStatus? {
        val conductor = conversationConductor ?: return null
        val conversation = conversationId?.let { conductor.projection(it) ?: return null }
        return compilePilotIntake(conversation, operationMode, resourceController?.configuration()?.toPilotStatus(), now())
    }

    private fun hasLegacyCodingFraming(plan: RepositoryExecutionPlan): Boolean {
        val settings = codingProfile() ?: return false
        val binding = settings.installedBindings.singleOrNull { it.bindingId == settings.override?.preferredBindingId } ?: return false
        if (binding == binding.withGptOssFinalChannel()) return false
        val execution = latestCodingExecution(plan) ?: return false
        return execution.result?.modelExecutionId != null && execution.claim.bindingFingerprint == modelBindingFingerprint(binding)
    }

    private fun latestCodingExecution(plan: RepositoryExecutionPlan): CodingWorkerExecutionView? =
        codingWorker?.executions()?.lastOrNull {
            it.claim.runId == plan.runId && it.claim.executionPlanId == plan.planId && it.claim.executionPlanHash == plan.hash
        }

    private fun activeObjectives(): List<ConversationObjectiveRevision> = conversationConductor?.list().orEmpty()
        .mapNotNull { conversationConductor?.projection(it.conversation.conversationId) }
        .flatMap { it.objectives }
}

internal fun compilePilotStatus(
    snapshot: WorkspaceSnapshot,
    analysisAttempts: List<RepositoryAnalysisAttempt>,
    analysisPlans: List<RepositoryExecutionPlan>,
    providerEvents: List<ModelProviderAuditEvent>,
    resources: MachineResourceConfiguration?,
    objectives: List<ConversationObjectiveRevision>,
    operationMode: OrchardOperationMode = OrchardOperationMode.AUTONOMOUS,
    intelligenceReady: (WorkflowRunView) -> Boolean = { true },
    coordinatesReady: (WorkflowRunView) -> Boolean = { true },
    repairBasisCurrent: (com.orchard.backend.workspace.DefinitionProposalView) -> Boolean = { true },
    now: Instant,
    codingAttempts: List<CodingWorkerAttempt> = emptyList(),
    codingRunning: (Long) -> Boolean = { false },
    codingProfile: () -> ModelProfileConfiguration? = { null },
    legacyCodingFraming: (RepositoryExecutionPlan) -> Boolean = { false },
    latestCodingExecution: (RepositoryExecutionPlan) -> CodingWorkerExecutionView? = { null },
    codingFeedbackContinuation: (RepositoryExecutionPlan) -> com.orchard.backend.agent.CodingFeedbackContinuation? = { null },
    codingPostRunFeedback: (WorkflowRunView, RepositoryExecutionPlan, CodingWorkerAttempt) -> PostRunGradleFeedback? = { _, _, _ -> null },
    compileReview: (WorkflowRunView, RepositoryExecutionPlan, CodingWorkerAttempt) -> CompileCapabilityReview? = { _, _, _ -> null },
    projectScopeId: Int? = null,
    reviewedSuccessor: (WorkflowRunView, RepositoryExecutionPlan) -> com.orchard.backend.workspace.CompileSuccessor? = { _, _ -> null },
    verificationBlocker: (WorkflowRunView, RepositoryExecutionPlan) -> String? = { _, _ -> null },
    environmentBlocker: (WorkflowRunView, RepositoryExecutionPlan) -> String? = { _, _ -> null },
): PilotStatus {
    val activeRuns = snapshot.workflowRuns.filter {
        it.state !in TERMINAL_RUN_STATES && (projectScopeId == null || it.context.projectId == projectScopeId)
    }
    val latestActiveAttempt = analysisAttempts.asReversed().firstOrNull { attempt ->
        activeRuns.any { it.runId == attempt.runId }
    }
    val selectedRun = latestActiveAttempt?.let { attempt -> activeRuns.singleOrNull { it.runId == attempt.runId } }
        ?: activeRuns.maxByOrNull { it.runId }
    val successorWorkItemIds = snapshot.definitionProposals.filter {
        it.proposal.content.successorOfRunId == selectedRun?.runId && it.acceptedDefinitionId != null
    }.map { it.proposal.workItemId }
    fun reviewAction(candidate: WorkflowRunView, planHash: String, capability: String): PilotAction? {
        val genesis = snapshot.projectGenesis.singleOrNull { it.projectId == candidate.context.projectId }?.revision
        if (genesis == null || !genesis.admitted ||
            genesis.hash != candidate.workDefinition?.definition?.greenfieldDelivery?.basis?.genesisHash) return null
        return candidate.pendingPurposeReview(planHash, capability)
    }
    // A completed delivery may still have an optional review. Never make it eligible for coding again.
    var revision: com.orchard.backend.workspace.CompileSuccessor? = null
    val run = activeRuns.lastOrNull { it.context.workItemId in successorWorkItemIds } ?: selectedRun ?:
        snapshot.workflowRuns.lastOrNull { it.context.projectId == projectScopeId }?.takeIf { completed ->
            if (completed.state != RUN_STATE_DONE || completed.purposeObservations.isEmpty()) return@takeIf false
            val prior = analysisPlans.lastOrNull { it.runId == completed.runId } ?: return@takeIf false
            val objective = completed.currentPurposeObjective(prior.hash) ?: return@takeIf false
            if (reviewAction(completed, prior.hash, objective.requirement.claim.capability) != null) return@takeIf true
            if (!codingRunning(completed.runId)) revision = reviewedSuccessor(completed, prior)
            revision != null
        }
    val plan = run?.let { selected -> analysisPlans.lastOrNull { it.runId == selected.runId } }
    val attempt = run?.let { selected -> analysisAttempts.lastOrNull { it.runId == selected.runId } }
        ?.takeUnless { plan != null && it.completedBy(plan) }
    val codingAttempt = plan?.let { accepted ->
        codingAttempts.lastOrNull {
            it.runId == accepted.runId && it.executionPlanId == accepted.planId && it.executionPlanHash == accepted.hash
        }
    }
    val codingInProgress = run?.let { codingRunning(it.runId) } == true
    val dependencyObjective = plan?.let { run.currentPurposeObjective(it.hash) }
    val purposeReview = if (dependencyObjective != null && !codingInProgress && attempt?.state != ANALYSIS_ATTEMPT_RUNNING)
        reviewAction(run, plan.hash, dependencyObjective.requirement.claim.capability) else null
    val review = if (dependencyObjective == null && !codingInProgress && attempt?.state != ANALYSIS_ATTEMPT_RUNNING &&
        run != null && plan != null && codingAttempt?.state == CODING_ATTEMPT_RETRY_AUTHORIZED
    ) compileReview(run, plan, codingAttempt) else null
    val codingBlocked = codingAttempt?.state in setOf(CODING_ATTEMPT_BLOCKED, CODING_ATTEMPT_RETRY_CONSUMED)
    val objective = selectObjective(objectives, run, projectScopeId)
    val providerCycle = if (projectScopeId == null || attempt?.promptHash != null) {
        currentProviderCycle(providerEvents, attempt?.promptHash)
    } else emptyList()
    val operation = when {
        codingInProgress -> PilotOperationStatus("CODING_ATTEMPT", CODING_EXECUTION_CLAIMED, diagnostic = "The coding worker owns this run.")
        purposeReview != null -> PilotOperationStatus("DEPENDENCY_REVIEW", "ACTION_REQUIRED", diagnostic = purposeReview.reason)
        revision != null -> PilotOperationStatus("DEPENDENCY_REVISION", "ACTION_REQUIRED",
            diagnostic = "Reviewed evidence supports a separately admitted simplification.")
        dependencyObjective != null -> PilotOperationStatus("DEPENDENCY_REVIEW", "BLOCKED",
            diagnostic = "${dependencyObjective.action}: ${dependencyObjective.requirement.claim.capability} requires updated Attention.")
        review != null -> PilotOperationStatus("CODING_ATTEMPT", CODING_ATTEMPT_BLOCKED, codingAttempt?.attemptId, review.diagnostic)
        codingAttempt != null -> PilotOperationStatus(
            "CODING_ATTEMPT", codingAttempt.state, attemptId = codingAttempt.attemptId, diagnostic = codingAttempt.diagnostic,
        )
        else -> compileOperation(run, attempt, plan, now)
    }
    val evidence = compileEvidence(run)
    val coordinateSuccessor = run?.let { selected -> snapshot.definitionProposals.lastOrNull { it.proposal.content.successorOfRunId == selected.runId } }
    val actions = if (dependencyObjective != null && revision == null) {
        listOfNotNull(purposeReview) to listOf(PilotAction("retry-coding-worker", "POST",
            "/api/coding-worker/runs/${run.runId}/tick", "MODEL_DELIVERY", "The current assignment is superseded."))
    } else if ((review != null || revision != null) && run != null) {
        val inspect = review?.inspectionBasis?.takeIf { review.inspectionHash == null }?.let { basis ->
            PilotAction("inspect-compile-classpath", "POST", "/api/coding-worker/runs/${run.runId}/compile-inspection",
                "DETERMINISTIC", "Inspect the promoted Gradle scaffold offline without spending the coding retry.",
                buildJsonObject { put("basis", basis) })
        }
        val successor = coordinateSuccessor?.takeIf {
            it.proposal.content.definition.greenfieldDelivery?.successor?.sourcePlanHash == plan?.hash
        }
        val sourceDesign = run.context.acceptanceContract?.design
        val original = snapshot.designRevisions.singleOrNull { it.design.hash == sourceDesign?.hash }?.design
        val correctionDesign = successor?.let { proposal ->
            snapshot.designRevisions.lastOrNull { it.design.workItemId == proposal.proposal.workItemId }
        }
        val preservedDesign = successor?.let {
            original?.content?.copy(workItemId = it.proposal.workItemId, baseHash = null, baseRevision = 0)
        }
        val next = when {
            inspect != null -> inspect
            coordinateSuccessor == null && revision != null -> PilotAction(
                "propose-dependency-successor", "POST", "/api/coding-worker/runs/${run.runId}/compile-successor",
                "MODEL_DEFINITION", "Propose removal of the reviewed dependency only. The original delivery stays complete.",
                buildJsonObject { put("basis", requireNotNull(revision).basisHash) },
            )
            coordinateSuccessor == null && review?.reconciliationBasis != null -> PilotAction(
                "discover-compile-alternatives", "POST", "/api/coding-worker/runs/${run.runId}/compile-successor",
                "MODEL_DEFINITION", "Discover candidate API checks and verify them offline before requesting a revised plan.",
                buildJsonObject { put("basis", review.reconciliationBasis) },
            )
            successor != null && successor.acceptedDefinitionId == null -> PilotAction(
                "accept-compile-successor", "POST", "/api/definition-proposals/${successor.proposal.proposalId}/accept",
                "HUMAN_AUTHORITY", "Review the replacement file instructions and test locations before admitting the exact successor.",
                buildJsonObject { put("proposalHash", successor.proposal.hash) },
            )
            successor != null && sourceDesign != null && preservedDesign == null -> null
            preservedDesign != null && correctionDesign == null -> PilotAction(
                "prepare-compile-design", "POST", "/api/designs", "HUMAN_AUTHORITY",
                "Review the original requirements and checks before carrying them to the isolated correction.",
                kotlinx.serialization.json.Json.encodeToJsonElement(com.orchard.backend.workspace.DesignSubmission.serializer(), preservedDesign) as JsonObject,
            )
            correctionDesign != null && correctionDesign.design.content != preservedDesign -> null
            correctionDesign != null && correctionDesign.decision == null -> PilotAction(
                "admit-compile-design", "POST", "/api/designs/${correctionDesign.design.designId}/admission", "HUMAN_AUTHORITY",
                "Admit the preserved acceptance design against current parent requirements.",
            )
            correctionDesign != null && correctionDesign.status != com.orchard.backend.workspace.DESIGN_STATUS_ADMITTED -> null
            successor != null -> PilotAction("start-compile-successor", "POST", "/api/work-items/${successor.proposal.workItemId}/runs",
                "DETERMINISTIC", "Start the separately admitted correction without rewriting the original run.")
            coordinateSuccessor == null && review?.successor != null -> PilotAction(
                "propose-compile-successor", "POST", "/api/coding-worker/runs/${run.runId}/compile-successor",
                "MODEL_DEFINITION", "Ask the definition planner to revise only contradicted operations under the verified scaffold.",
                buildJsonObject { put("basis", requireNotNull(review.proposalBasis)) },
            )
            else -> null
        }
        listOfNotNull(next) to listOf(
            PilotAction("retry-coding-worker", "POST", "/api/coding-worker/runs/${run.runId}/tick", "MODEL_DELIVERY",
                review?.diagnostic ?: "The original delivery is complete."),
        )
    } else compileActions(
        run,
        attempt,
        plan,
        run?.let(intelligenceReady) ?: true,
        run?.let(coordinatesReady) ?: true,
        coordinateSuccessor,
        coordinateSuccessor?.let(repairBasisCurrent) ?: true,
        codingAttempt,
        codingInProgress,
        codingBlocked,
        codingProfile,
        legacyCodingFraming,
        feedbackContinuation = {
            if (operationMode == OrchardOperationMode.PILOTED) plan?.let(codingFeedbackContinuation) else null
        },
        legacyGradleSettingsRejection = {
            if (run == null || plan?.provenance?.initialFilePlanSource == null) false else {
                val basis = run.workDefinition?.definition?.greenfieldDelivery?.basis
                val blueprint = snapshot.projectGenesis.singleOrNull { it.projectId == run.context.projectId }
                    ?.revision?.takeIf { it.admitted && it.hash == basis?.genesisHash }?.blueprint
                !blueprint?.gradleModuleProjects().isNullOrEmpty() &&
                    latestCodingExecution(plan)?.let { execution ->
                        execution.claim.requiredGradleProjects.isEmpty() &&
                            execution.result?.diagnostic == codingAttempt?.diagnostic
                    } == true
            }
        },
    )
    val codingAction = actions.first.singleOrNull { it.id == "run-coding-worker" || it.id == "retry-coding-worker" }
    val verification = if (codingAction != null && run != null && plan != null) verificationBlocker(run, plan) else null
    val blocker = verification ?: if (codingAction != null && run != null && plan != null) environmentBlocker(run, plan) else null
    val state = when {
        run == null -> "IDLE"
        codingInProgress || attempt?.state == ANALYSIS_ATTEMPT_RUNNING -> "RUNNING"
        blocker != null -> "BLOCKED"
        purposeReview != null -> "ACTION_REQUIRED"
        revision != null && actions.first.isNotEmpty() -> "ACTION_REQUIRED"
        dependencyObjective != null -> "BLOCKED"
        attempt?.state == ANALYSIS_ATTEMPT_BLOCKED -> "BLOCKED"
        review != null && actions.first.isNotEmpty() -> "ACTION_REQUIRED"
        codingBlocked || review != null -> "BLOCKED"
        codingAttempt?.state == CODING_ATTEMPT_RETRY_AUTHORIZED -> "ACTION_REQUIRED"
        attempt?.state == ANALYSIS_ATTEMPT_RETRY_AUTHORIZED -> "ACTION_REQUIRED"
        run.state == RUN_STATE_EVIDENCE_BLOCKED -> "BLOCKED"
        plan != null -> "READY"
        else -> "ACTION_REQUIRED"
    }
    return PilotStatus(
        operationMode = operationMode,
        state = state,
        activeObjective = objective?.let {
            PilotObjectiveStatus(it.objectiveId, it.projectId, it.title, it.state, it.priority)
        },
        currentRun = run?.let {
            val pinnedRevision = it.context.workspaceReservation?.baseRevision ?: it.context.repository.commitHash
            PilotRunStatus(
                it.runId,
                it.context.projectId,
                it.context.workItemId,
                it.context.title,
                it.state,
                it.workflow.id,
                pinnedRevision,
            )
        },
        currentOperation = if (blocker == null) operation else PilotOperationStatus(
            if (verification != null) "VERIFICATION_INVESTIGATION" else "ENVIRONMENT_INVESTIGATION", "BLOCKED",
            diagnostic = blocker),
        compileReview = review,
        dependencyObjective = dependencyObjective,
        model = compileModel(attempt, providerCycle),
        evidence = evidence,
        resources = resources?.toPilotStatus(),
        authorizedActions = if (blocker == null) actions.first else actions.first - requireNotNull(codingAction),
        disallowedActions = if (blocker == null) actions.second else actions.second + requireNotNull(codingAction).copy(reason = blocker),
        atlasDomains = PilotStateAtlas.domains.map { it.id },
        observedAt = now.toString(),
        postRunFeedback = if (state == "BLOCKED" && run != null && plan != null && codingAttempt?.state == CODING_ATTEMPT_BLOCKED) {
            codingPostRunFeedback(run, plan, codingAttempt)
        } else null,
        projectScopeId = projectScopeId,
    )
}

private fun MachineResourceConfiguration.toPilotStatus() = PilotResourceStatus(
    activeLeases = activeLeases,
    reservedMemoryBytes = reservedMemoryBytes,
    reservedCpuUnits = reservedCpuUnits,
    queuedRequests = queuedInteractiveRequests + queuedDeliveryRequests + queuedMaintenanceRequests,
    lastDecision = lastAdmission?.decision?.name,
    lastReason = lastAdmission?.reason,
)

private fun selectObjective(
    objectives: List<ConversationObjectiveRevision>,
    run: WorkflowRunView?,
    projectScopeId: Int?,
): ConversationObjectiveRevision? = objectives
    .filter { it.state in ACTIVE_OBJECTIVE_STATES }
    .filter { projectScopeId == null || it.projectId == projectScopeId }
    .filter { run == null || it.projectId == null || it.projectId == run.context.projectId }
    .sortedWith(compareByDescending<ConversationObjectiveRevision> { it.priority }.thenByDescending { it.objectiveId })
    .firstOrNull()

private fun compileOperation(
    run: WorkflowRunView?,
    attempt: RepositoryAnalysisAttempt?,
    plan: RepositoryExecutionPlan?,
    now: Instant,
): PilotOperationStatus? = when {
    run == null -> null
    attempt != null -> PilotOperationStatus(
        type = "REPOSITORY_ANALYSIS",
        state = attempt.state,
        attemptId = attempt.attemptId,
        diagnostic = attempt.diagnostic,
        elapsedMillis = runCatching { Duration.between(Instant.parse(attempt.recordedAt), now).toMillis().coerceAtLeast(0) }.getOrNull(),
        promptHash = attempt.promptHash,
    )
    plan != null -> PilotOperationStatus(
        type = "REPOSITORY_ANALYSIS",
        state = "PLAN_READY",
        diagnostic = "Execution plan ${plan.planId} revision ${plan.revision} is available.",
    )
    else -> PilotOperationStatus(
        type = "REPOSITORY_ANALYSIS",
        state = "READY",
        diagnostic = "The workflow run is ready for repository analysis.",
    )
}

private fun currentProviderCycle(
    events: List<ModelProviderAuditEvent>,
    promptHash: String?,
): List<ModelProviderAuditEvent> {
    val correlated = if (promptHash == null) events else events.filter { it.promptHash == promptHash }
    val start = correlated.indexOfLast { it.phase == "REQUEST_STARTED" }
    return if (start < 0) emptyList() else correlated.drop(start)
}

private fun compileModel(
    attempt: RepositoryAnalysisAttempt?,
    events: List<ModelProviderAuditEvent>,
): PilotModelStatus? {
    val latest = events.lastOrNull()
    if (attempt?.executionProfileId == null && latest == null) return null
    return PilotModelStatus(
        profileId = attempt?.executionProfileId,
        providerFingerprint = attempt?.providerFingerprint,
        endpointId = latest?.endpointId,
        bindingId = latest?.bindingId,
        model = latest?.model,
        promptTokens = attempt?.inputTokens ?: latest?.promptTokens,
        contextWindowTokens = latest?.contextWindowTokens,
        maxOutputTokens = latest?.maxOutputTokens,
        latestPhase = latest?.phase,
        providerPhases = events.map { it.phase }.distinct(),
        providerElapsedMillis = latest?.elapsedMillis,
        streamFrames = latest?.streamFrames,
        promptEvalCount = events.asReversed().firstNotNullOfOrNull { it.promptEvalCount },
        evalCount = events.asReversed().firstNotNullOfOrNull { it.evalCount },
    )
}

private fun WorkflowRunView.pendingPurposeReview(planHash: String, capability: String): PilotAction? {
    val revision = evidence.lastOrNull()?.revision ?: return null
    val records = evidence.filter { it.revision == revision }.associateBy { it.evidenceId }
    val current = purposeObservations.asReversed().filter { it.planHash == planHash && it.evidenceId in records }
        .distinctBy { it.contractHash to it.claimId }
    for (observation in current) {
        val pair = observation.pair ?: continue
        val absence = pair.absenceEvidenceId ?: continue
        if (observation.objective?.requirement?.claim?.capability != capability ||
            purposeReviews.any { it.pair == pair } || records[pair.evidenceId]?.passed != true ||
            records[absence]?.passed != true) continue
        return PilotAction("review-purpose-pair", "POST", "/api/workflow-runs/$runId/purpose-reviews",
            "HUMAN_AUTHORITY", "Review whether ${pair.claimId} passed without $capability. This does not authorize edits.",
            buildJsonObject {
                put("contractHash", pair.contractHash)
                put("claimId", pair.claimId)
                put("revision", revision)
                put("evidenceId", pair.evidenceId)
                put("absenceEvidenceId", absence)
            }, listOf("accepted", "authority"))
    }
    return null
}

private fun compileEvidence(run: WorkflowRunView?): PilotEvidenceStatus {
    if (run == null) return PilotEvidenceStatus(emptyList(), emptyList())
    val present = run.evidence.filter { it.passed }.map { it.kind }.distinct().sorted()
    val required = run.workflow.evidenceContract.requirements.map { it.kind }.distinct()
    return PilotEvidenceStatus(present, required.filterNot { it in present }.sorted())
}

private fun compileActions(
    run: WorkflowRunView?,
    attempt: RepositoryAnalysisAttempt?,
    plan: RepositoryExecutionPlan?,
    intelligenceReady: Boolean,
    coordinatesReady: Boolean,
    coordinateSuccessor: com.orchard.backend.workspace.DefinitionProposalView?,
    repairBasisCurrent: Boolean,
    codingAttempt: CodingWorkerAttempt?,
    codingInProgress: Boolean,
    codingBlocked: Boolean,
    codingProfile: () -> ModelProfileConfiguration?,
    legacyCodingFraming: (RepositoryExecutionPlan) -> Boolean,
    feedbackContinuation: () -> com.orchard.backend.agent.CodingFeedbackContinuation?,
    legacyGradleSettingsRejection: () -> Boolean,
): Pair<List<PilotAction>, List<PilotAction>> {
    if (run == null) return emptyList<PilotAction>() to emptyList()
    val authorized = when {
        codingInProgress || attempt?.state == ANALYSIS_ATTEMPT_RUNNING -> listOf(
            PilotAction("inspect-provider-progress", "GET", "/api/model-providers/audit-events?limit=20", "READ_ONLY", "A model call owns this run; inspect progress without starting another inference."),
        )
        !intelligenceReady && coordinateSuccessor == null &&
            run.context.repositoryCoordinateAdmission?.status == com.orchard.backend.workspace.RepositoryCoordinateAdmissionStatus.READY -> listOf(
            PilotAction("ensure-repository-intelligence", "POST", "/api/repository-intelligence/runs/${run.runId}/ensure", "DETERMINISTIC", "Refresh compatible repository intelligence before verifying the run's admitted coordinate evidence."),
        )
        !coordinatesReady -> listOf(
            if (coordinateSuccessor == null || (!repairBasisCurrent && coordinateSuccessor.acceptedDefinitionId == null)) {
                PilotAction("prepare-coordinate-successor", "POST", "/api/workflow-runs/${run.runId}/coordinate-successor", "DETERMINISTIC", "Resolve bounded pinned repository paths into a successor proposal without rewriting the source run or invoking a model.")
            } else if (coordinateSuccessor.proposal.content.coordinateRepairDiagnostic != null) {
                PilotAction("clarify-coordinate-successor", "POST", "/api/definition-proposals/${coordinateSuccessor.proposal.proposalId}/feedback", "HUMAN_AUTHORITY", requireNotNull(coordinateSuccessor.proposal.content.coordinateRepairDiagnostic))
            } else if (coordinateSuccessor.acceptedDefinitionId == null) {
                PilotAction("accept-coordinate-successor", "POST", "/api/definition-proposals/${coordinateSuccessor.proposal.proposalId}/accept", "HUMAN_AUTHORITY", "Review and accept the coordinate-pinned successor proposal before delivery admission.")
            } else {
                PilotAction("start-coordinate-successor", "POST", "/api/work-items/${coordinateSuccessor.proposal.workItemId}/runs", "DETERMINISTIC", "The accepted coordinate-pinned successor may pass its own delivery admission; do not retry the source run.")
            },
        )
        !intelligenceReady -> listOf(
            PilotAction("ensure-repository-intelligence", "POST", "/api/repository-intelligence/runs/${run.runId}/ensure", "DETERMINISTIC", "Build or reuse compatible repository intelligence before repository analysis."),
        )
        attempt?.state == ANALYSIS_ATTEMPT_RETRY_AUTHORIZED -> listOf(
            PilotAction("retry-repository-analysis", "POST", "/api/repository-analysis/runs/${run.runId}/tick", "MODEL_DELIVERY", attempt.diagnostic),
        )
        attempt?.state == ANALYSIS_ATTEMPT_BLOCKED -> listOf(
            PilotAction("authorize-repository-analysis-retry", "POST", "/api/repository-analysis/runs/${run.runId}/retry", "HUMAN_AUTHORITY", "The blocked attempt requires explicit retry authority or a different intervention."),
        )
        codingBlocked -> when {
            codingAttempt?.state != CODING_ATTEMPT_BLOCKED -> emptyList()
            codingAttempt.diagnostic == CODING_PROVIDER_FORMAT_DIAGNOSTIC ->
                codingProfile()?.let { providerFormatRecoveryActions(run.runId, it) }.orEmpty()
            codingAttempt.diagnostic == LEGACY_CODING_SOURCE_EVIDENCE_DIAGNOSTIC &&
                plan?.provenance?.initialFilePlanSource != null && plan.content.operations.any { it.action == PLAN_OPERATION_CREATE } &&
                run.context.workspaceReservation?.baseRevision == plan.baseRevision -> listOf(
                authorizeCodingRetry(run.runId, "Orchard now separates admitted creation destinations from pinned source evidence. Authorize one successor on the corrected context basis."),
            )
            codingAttempt.diagnostic.startsWith(CODING_UNTRACED_PATH_PREFIX) &&
                plan?.provenance?.initialFilePlanSource != null && legacyCodingFraming(plan) -> listOf(
                authorizeCodingRetry(run.runId, "The rejected output used legacy GPT-OSS framing. Authorize one successor with the verified final-channel format and unchanged path scope."),
            )
            codingAttempt.diagnostic.startsWith(CODING_MISSING_PATH_PREFIX) &&
                plan?.provenance?.initialFilePlanSource != null -> listOf(
                authorizeCodingRetry(run.runId, "The native greenfield schema now requires the complete admitted file count and exact paths. Authorize one successor on that changed basis."),
            )
            codingAttempt.diagnostic ==
                "The bounded coding tool batch could not be applied: WRITE $GRADLE_SETTINGS_PATH content matches the existing file; every required operation must change its target" &&
                legacyGradleSettingsRejection() -> listOf(
                authorizeCodingRetry(run.runId, "The greenfield prompt now specifies exact Gradle module registration, and the build gate requires a matching Gradle projects report. Authorize one successor on that changed basis."),
            )
            else -> feedbackContinuation()?.let {
                listOf(PilotAction(
                    "authorize-coding-feedback-continuation", "POST", "/api/coding-worker/runs/${run.runId}/feedback-continuation",
                    "HUMAN_AUTHORITY", "Authorize one bounded successor on the new Gradle proof basis. Prior usage and the stop remain recorded.",
                    buildJsonObject { put("stopHash", it.stopHash) },
                ))
            }.orEmpty()
        }
        codingAttempt?.state == CODING_ATTEMPT_RETRY_AUTHORIZED -> listOf(
            PilotAction("retry-coding-worker", "POST", "/api/coding-worker/runs/${run.runId}/tick", "MODEL_DELIVERY", codingAttempt.diagnostic),
        )
        plan != null -> listOf(
            PilotAction("run-coding-worker", "POST", "/api/coding-worker/runs/${run.runId}/tick", "MODEL_DELIVERY", "An admitted execution plan is ready for implementation."),
        )
        else -> listOf(
            PilotAction("run-repository-analysis", "POST", "/api/repository-analysis/runs/${run.runId}/tick",
                if (run.workDefinition?.definition?.greenfieldDelivery != null) "DETERMINISTIC" else "MODEL_DELIVERY",
                "The selected workflow has no repository execution plan; dispatch only its admitted analysis."),
        )
    }
    val disallowed = buildList {
        if (attempt?.state == ANALYSIS_ATTEMPT_RUNNING) add(
            PilotAction("repeat-repository-analysis", "POST", "/api/repository-analysis/tick", "MODEL_DELIVERY", "The current model call already owns the run and resource lease."),
        )
        if (attempt?.state == ANALYSIS_ATTEMPT_BLOCKED) add(
            PilotAction("retry-without-authority", "POST", "/api/repository-analysis/tick", "MODEL_DELIVERY", "The latest blocked attempt has no admitted successor basis."),
        )
        if (codingInProgress || codingBlocked) add(
            PilotAction("repeat-coding-worker", "POST", "/api/coding-worker/runs/${run.runId}/tick", "MODEL_DELIVERY",
                if (codingInProgress) "The coding worker already owns this run." else "The current plan has no unconsumed coding retry authority."),
        )
    }
    return authorized to disallowed
}

private fun providerFormatRecoveryActions(runId: Long, configuration: ModelProfileConfiguration): List<PilotAction> {
    val profile = configuration.effectiveProfile
    val candidates = configuration.installedBindings.filter {
        it.bindingId in configuration.compatibleBindingIds &&
            it.configuration["locality"] == PROVIDER_LOCALITY_LOCAL && formatModelInput("", it) != null
    }
    if (candidates.any { it.bindingId == configuration.override?.preferredBindingId }) {
        return listOf(authorizeCodingRetry(runId,
            "The selected coding binding has verified input accounting. Authorize one successor for the same execution plan.",
        ))
    }
    return candidates.map { binding ->
        PilotAction(
            "select-coding-binding", "PUT", "/api/model-profiles/${profile.id}", "HUMAN_AUTHORITY",
            "Select ${binding.bindingId}, which has verified input accounting, without changing the configured budgets.",
            buildJsonObject {
                put("profileId", profile.id)
                put("inputBudgetTokens", profile.inputBudgetTokens)
                put("outputBudgetTokens", profile.outputBudgetTokens)
                put("preferredBindingId", binding.bindingId)
            },
        )
    }
}

private fun authorizeCodingRetry(runId: Long, reason: String) =
    PilotAction("authorize-coding-retry", "POST", "/api/coding-worker/runs/$runId/retry", "HUMAN_AUTHORITY", reason)

object PilotStateAtlas {
    val domains: List<PilotStateDomain> = listOf(
        domain(
            "ORCHARD_OPERATION_MODE",
            OrchardOperationMode.entries.map { it.name },
            transition(null, OrchardOperationMode.AUTONOMOUS.name, "runtime.start", "PROCESS_CONFIGURATION", projection = "pilot operationMode", meaning = "Eligible background model work may dispatch under existing authority.", terminal = true),
            transition(null, OrchardOperationMode.PILOTED.name, "runtime.start", "PROCESS_CONFIGURATION", projection = "pilot operationMode", meaning = "Model-backed work waits for an explicit pilot action.", terminal = true),
        ),
        domain(
            "CONVERSATION_OBJECTIVE",
            listOf(OBJECTIVE_CANDIDATE, OBJECTIVE_AWAITING_ADMISSION, OBJECTIVE_READY, OBJECTIVE_ACTIVE, OBJECTIVE_PAUSED, OBJECTIVE_BLOCKED, OBJECTIVE_COMPLETED, OBJECTIVE_CANCELLED, OBJECTIVE_SUPERSEDED),
            transition(OBJECTIVE_CANDIDATE, OBJECTIVE_AWAITING_ADMISSION, "objective.propose", "MODEL_PROPOSAL", projection = "objective revision awaits admission", meaning = "Review the bounded objective before granting authority."),
            transition(OBJECTIVE_AWAITING_ADMISSION, OBJECTIVE_AWAITING_ADMISSION, "objective.refine", "HUMAN_FEEDBACK_AND_EXACT_OBJECTIVE_HASH",
                projection = "new unapproved revision of the same unbound objective",
                meaning = "Review the new revision. Approval for a superseded revision is stale."),
            transition(OBJECTIVE_AWAITING_ADMISSION, OBJECTIVE_READY, "objective.admit", "HUMAN", projection = "objective revision admitted", meaning = "The objective may now own admitted commands."),
            transition(OBJECTIVE_READY, OBJECTIVE_ACTIVE, "workflow.activity", "ORCHARD_PROJECTION", projection = "active workflow correlated", meaning = "Monitor the workflow and its evidence."),
            transition(OBJECTIVE_ACTIVE, OBJECTIVE_BLOCKED, "workflow.blocked", "ORCHARD_PROJECTION", projection = "objective blocked", meaning = "Inspect the blocker and admitted interventions."),
            transition(OBJECTIVE_BLOCKED, OBJECTIVE_READY, "objective.resume", "HUMAN", projection = "objective resumed", meaning = "Continue only after the blocking basis changes."),
            transition(OBJECTIVE_ACTIVE, OBJECTIVE_PAUSED, "objective.pause", "HUMAN", projection = "objective paused", meaning = "Do not dispatch new work until resumed."),
            transition(OBJECTIVE_PAUSED, OBJECTIVE_READY, "objective.resume", "HUMAN", projection = "objective ready", meaning = "Dispatch may continue."),
            transition(OBJECTIVE_ACTIVE, OBJECTIVE_COMPLETED, "promotion.completed", "ORCHARD_PROJECTION", projection = "objective completed", meaning = "No further action is required.", terminal = true),
            transition(null, OBJECTIVE_CANCELLED, "objective.cancel", "HUMAN", projection = "objective cancelled", meaning = "Stop dependent work.", terminal = true),
        ),
        domain(
            "CONVERSATION_COMMAND",
            listOf(COMMAND_PROPOSED, COMMAND_ADMITTED, COMMAND_DISPATCHED, COMMAND_CORRELATED, COMMAND_FAILED, COMMAND_REJECTED),
            transition(null, COMMAND_PROPOSED, "command.propose", "MODEL_OR_HUMAN", projection = "command proposal", meaning = "Inspect payload and authority."),
            transition(COMMAND_PROPOSED, COMMAND_ADMITTED, "command.admit", "HUMAN", projection = "command admission", meaning = "Execution is authorized."),
            transition(COMMAND_PROPOSED, COMMAND_REJECTED, "command.reject", "HUMAN", projection = "command rejected", meaning = "Do not execute this proposal.", terminal = true),
            transition(COMMAND_ADMITTED, COMMAND_DISPATCHED, "capability.execute", "ORCHARD", projection = "command dispatched", meaning = "Monitor downstream correlation."),
            transition(COMMAND_DISPATCHED, COMMAND_CORRELATED, "capability.correlate", "OWNING_SERVICE", projection = "downstream authority linked", meaning = "Continue from the downstream state.", terminal = true),
            transition(COMMAND_DISPATCHED, COMMAND_FAILED, "capability.fail", "OWNING_SERVICE", projection = "command failed", meaning = "Inspect the deterministic diagnostic.", terminal = true),
        ),
        domain(
            "PROJECT_GENESIS",
            listOf(GENESIS_CLASSIFICATION, GENESIS_EXPERIENCE, GENESIS_ARCHITECTURE, GENESIS_BLUEPRINT, GENESIS_ADMISSION, GENESIS_READY),
            transition(GENESIS_CLASSIFICATION, GENESIS_EXPERIENCE, "genesis.classify", "ADMITTED_COMMAND", projection = "classification recorded", meaning = "Define audience and product promise."),
            transition(GENESIS_EXPERIENCE, GENESIS_ARCHITECTURE, "genesis.define-experience", "ADMITTED_COMMAND", projection = "experience recorded", meaning = "Define components and decisions."),
            transition(GENESIS_ARCHITECTURE, GENESIS_ARCHITECTURE, "setup.create-first-outcome", "ADMITTED_COMMAND", projection = "first epic exists", meaning = "The setup FSM creates the missing first outcome before requesting architecture."),
            transition(GENESIS_ARCHITECTURE, GENESIS_BLUEPRINT, "genesis.define-architecture", "ADMITTED_COMMAND", projection = "architecture recorded", meaning = "Define repository blueprint."),
            transition(GENESIS_BLUEPRINT, GENESIS_ADMISSION, "genesis.define-blueprint", "ADMITTED_COMMAND", projection = "blueprint recorded", meaning = "Review genesis authority."),
            transition(GENESIS_ADMISSION, GENESIS_READY, "genesis.admit", "HUMAN_OR_ADMITTED_COMMAND", projection = "genesis admitted", meaning = "Implementation workflows may start.", terminal = true),
        ),
        domain(
            "PROJECT_SETUP",
            ProjectSetupStatus.entries.map { it.name },
            transition("READY", "AWAITING_ADMISSION", "setup.continue", "HUMAN_REQUEST",
                projection = "one exact command proposal", meaning = "Software chooses the transition; the Architect supplies only phase-specific content."),
            transition("AWAITING_ADMISSION", "DISPATCHING", "command.admit", "EXACT_COMMAND_HASH",
                projection = "existing command dispatch", meaning = "Execute through the owning service without bypassing admission."),
            transition("DISPATCHING", "READY", "command.correlate", "OWNING_SERVICE",
                projection = "persisted Genesis, first-outcome, or pending dispatch authority", meaning = "Recompute the next step from persisted state."),
            transition("READY", "AWAITING_ADMISSION", "setup.prepare-build", "PINNED_SCAFFOLD_AND_MODEL_LEASE",
                projection = "one build-only proposal; no application paths",
                meaning = "Admission runs the named BUILD check and records its result before application work can begin."),
            transition("READY", "DISPATCHING", "setup.run-greenfield-build-repair", "EXPLICIT_PINNED_REPAIR_APPROVAL",
                evidence = listOf("current build basis", "remaining build attempts"),
                retry = "Feed back each new failure; stop on a pass, stale authority, or exhausted attempts.",
                projection = "isolated candidate BUILD receipts",
                meaning = "Orchard verifies each changed candidate without applying it to the bound scaffold."),
            transition("DISPATCHING", "READY", "setup.build-repair-verified", "PASSING_BUILD_RECEIPT",
                projection = "PROMOTE_BUILD",
                meaning = "Propose exact promotion of the passing candidate before planning application files."),
            transition("BLOCKED", "AWAITING_ADMISSION", "setup.propose-greenfield-build-feedback", "EXPLICIT_PINNED_FEEDBACK_APPROVAL",
                evidence = listOf("exhausted build receipt", "verified failed candidate", "bounded Gradle script lines"),
                retry = "One scoped continuation per work item. Exact admission runs one isolated BUILD; promotion is separate.",
                projection = "one exact scoped build proposal",
                meaning = "The worker can replace only the receipted Gradle lines without resetting the original attempts."),
            transition("READY", "AWAITING_ADMISSION", "setup.plan-first-slice", "PINNED_SCAFFOLD_AND_MODEL_LEASE",
                projection = "one source-pinned file-plan proposal and exact acceptance command",
                meaning = "Plan absent destinations separately from tracked scaffold evidence; do not replay company startup."),
            transition("DISPATCHING", "HANDED_OFF", "definition.accept", "EXACT_FILE_PLAN_PROPOSAL",
                projection = "delivery workflow run exists", meaning = "The existing delivery workflow now owns implementation and evidence.", terminal = true),
            transition(null, "BLOCKED", "setup.blocked", "DETERMINISTIC_POLICY",
                projection = "explicit diagnostic", meaning = "Resolve the authority or failed command; do not loop model calls."),
        ),
        domain(
            "WORK_DEFINITION",
            listOf(DEFINITION_NEEDS_INVESTIGATION, DEFINITION_NEEDS_CLARIFICATION, DEFINITION_NEEDS_SPLIT, DEFINITION_READY),
            transition(null, DEFINITION_NEEDS_INVESTIGATION, "definition.assess", "DETERMINISTIC_POLICY", projection = "missing observable facts", meaning = "Investigate the listed missing fields."),
            transition(null, DEFINITION_NEEDS_CLARIFICATION, "definition.assess", "DETERMINISTIC_POLICY", projection = "unresolved questions", meaning = "Obtain bounded clarification."),
            transition(null, DEFINITION_NEEDS_SPLIT, "definition.assess", "DETERMINISTIC_POLICY", projection = "split required", meaning = "Create smaller work items."),
            transition(null, DEFINITION_READY, "definition.accept", "HUMAN", evidence = listOf("source-pinned proposal"), projection = "definition ready", meaning = "Delivery admission may proceed.", terminal = true),
        ),
        domain(
            "STAGED_DELIVERY_NODE",
            listOf(PLAN_NODE_BLOCKED_DEPENDENCY, PLAN_NODE_BLOCKED_DEFINITION, PLAN_NODE_ELIGIBLE, PLAN_NODE_RUNNING, PLAN_NODE_DONE, PLAN_NODE_CANCELLED),
            transition(PLAN_NODE_BLOCKED_DEFINITION, PLAN_NODE_ELIGIBLE, "definition.ready", "WORKSPACE", projection = "node eligible", meaning = "Dependencies and definition are satisfied."),
            transition(PLAN_NODE_BLOCKED_DEPENDENCY, PLAN_NODE_ELIGIBLE, "dependency.done", "WORKSPACE", evidence = listOf("required artifacts"), projection = "node eligible", meaning = "The node may dispatch."),
            transition(PLAN_NODE_ELIGIBLE, PLAN_NODE_RUNNING, "dispatch.start", "STAGED_PLAN", projection = "workflow run created", meaning = "Monitor the correlated run."),
            transition(PLAN_NODE_RUNNING, PLAN_NODE_DONE, "workflow.done", "EVIDENCE_CONTRACT", evidence = listOf("required workflow evidence"), projection = "node done", meaning = "Advance dependent nodes.", terminal = true),
            transition(null, PLAN_NODE_CANCELLED, "workflow.cancel", "HUMAN_OR_POLICY", projection = "node cancelled", meaning = "Do not dispatch this node.", terminal = true),
        ),
        domain(
            "WORKFLOW_RUN",
            listOf(RUN_STATE_CONTEXT_READY, RUN_STATE_EVIDENCE_PENDING, RUN_STATE_EVIDENCE_BLOCKED, RUN_STATE_DONE, RUN_STATE_CANCELLED),
            transition(null, RUN_STATE_CONTEXT_READY, "workflow.start", "ADMITTED_WORK_DEFINITION", evidence = listOf("clean repository revision"), projection = "run context pinned", meaning = "Compile and execute the delivery plan."),
            transition(RUN_STATE_CONTEXT_READY, RUN_STATE_EVIDENCE_PENDING, "evidence.accepted", "DETERMINISTIC_POLICY", evidence = listOf("partial evidence"), projection = "evidence pending", meaning = "Produce remaining evidence."),
            transition(RUN_STATE_EVIDENCE_PENDING, RUN_STATE_EVIDENCE_BLOCKED, "evidence.rejected", "DETERMINISTIC_POLICY", projection = "evidence blocked", meaning = "Repair the rejected evidence basis."),
            transition(RUN_STATE_EVIDENCE_PENDING, RUN_STATE_DONE, "completion.accepted", "EVIDENCE_CONTRACT", evidence = listOf("all required evidence"), projection = "run done", meaning = "Continue audit and promotion.", terminal = true),
            transition(null, RUN_STATE_CANCELLED, "workflow.cancel", "HUMAN_OR_POLICY", projection = "run cancelled", meaning = "Stop execution.", terminal = true),
        ),
        domain(
            "REPOSITORY_ANALYSIS_ATTEMPT",
            listOf(ANALYSIS_ATTEMPT_RUNNING, ANALYSIS_ATTEMPT_BLOCKED, ANALYSIS_ATTEMPT_RETRY_AUTHORIZED),
            transition(null, ANALYSIS_ATTEMPT_RUNNING, "repository-analysis.tick", "WORKFLOW_OR_RETRY_AUTHORITY", resource = "model lease admitted", projection = "provider REQUEST_STARTED", meaning = "Watch provider phases; do not start a duplicate call."),
            transition(ANALYSIS_ATTEMPT_RUNNING, ANALYSIS_ATTEMPT_BLOCKED, "analysis.rejected-or-failed", "DETERMINISTIC_VALIDATOR", evidence = listOf("prompt hash", "provider audit", "diagnostic"), retry = "retry requires a novel or explicitly authorized basis", projection = "blocked attempt", meaning = "Use the diagnostic to correct the next attempt."),
            transition(ANALYSIS_ATTEMPT_BLOCKED, ANALYSIS_ATTEMPT_RETRY_AUTHORIZED, "analysis.retry-authorized", "HUMAN_OR_POLICY", projection = "retry authority", meaning = "One successor attempt may run."),
            transition(ANALYSIS_ATTEMPT_RETRY_AUTHORIZED, ANALYSIS_ATTEMPT_RUNNING, "repository-analysis.tick", "RETRY_AUTHORITY", resource = "model lease admitted", projection = "provider REQUEST_STARTED", meaning = "Monitor the authorized correction."),
        ),
        domain(
            "CODING_EXECUTION",
            listOf(CODING_EXECUTION_CLAIMED, CODING_EXECUTION_DEFERRED, CODING_EXECUTION_BLOCKED, CODING_EXECUTION_COMPLETED, CODING_EXECUTION_FAILED, CODING_EXECUTION_INTERRUPTED),
            transition(null, CODING_EXECUTION_CLAIMED, "coding.tick", "EXECUTION_PLAN", projection = "coding claim", meaning = "The worker owns the plan slice."),
            transition(CODING_EXECUTION_CLAIMED, CODING_EXECUTION_DEFERRED, "resource.defer", "RESOURCE_POLICY", projection = "execution deferred", meaning = "Wait for capacity."),
            transition(CODING_EXECUTION_CLAIMED, CODING_EXECUTION_BLOCKED, "proposal.rejected", "DETERMINISTIC_VALIDATOR", projection = "execution blocked", meaning = "Inspect correction or stop authority."),
            transition(CODING_EXECUTION_CLAIMED, CODING_EXECUTION_COMPLETED, "candidate.verified", "EVIDENCE_CONTRACT", evidence = listOf("candidate revision", "verification evidence"), projection = "candidate completed", meaning = "Continue review and audit.", terminal = true),
            transition(CODING_EXECUTION_CLAIMED, CODING_EXECUTION_FAILED, "execution.failed", "TOOL_OR_MODEL", projection = "execution failed", meaning = "Classify failure before retrying.", terminal = true),
            transition(CODING_EXECUTION_CLAIMED, CODING_EXECUTION_INTERRUPTED, "process.interrupted", "RUNTIME", projection = "execution interrupted", meaning = "Recover or authorize a successor.", terminal = true),
        ),
        domain(
            "CODING_ATTEMPT",
            listOf(CODING_ATTEMPT_SCOPE_ACCEPTED, CODING_ATTEMPT_BLOCKED, CODING_ATTEMPT_RETRY_AUTHORIZED, CODING_ATTEMPT_RETRY_CONSUMED),
            transition(null, CODING_ATTEMPT_SCOPE_ACCEPTED, "scope.validate", "DETERMINISTIC_VALIDATOR", projection = "scope accepted", meaning = "The bounded implementation may proceed."),
            transition(null, CODING_ATTEMPT_BLOCKED, "attempt.reject", "DETERMINISTIC_VALIDATOR", projection = "attempt blocked", meaning = "Inspect the exact rejection."),
            transition(CODING_ATTEMPT_BLOCKED, CODING_ATTEMPT_BLOCKED, "model-profile.update", "HUMAN_AUTHORITY", evidence = listOf("compatible local binding with verified input accounting"), projection = "pilot coding binding selection", meaning = "Correct an unverified provider format without modifying the execution plan or consuming a retry."),
            transition(CODING_ATTEMPT_BLOCKED, CODING_ATTEMPT_RETRY_AUTHORIZED, "retry.authorize", "HUMAN_OR_POLICY", projection = "retry authorized", meaning = "One corrective successor may run."),
            transition(CODING_ATTEMPT_RETRY_AUTHORIZED, CODING_ATTEMPT_RETRY_CONSUMED, "coding.tick", "CODING_WORKER", projection = "retry consumed", meaning = "Do not reuse this authority.", terminal = true),
        ),
        domain(
            "MODEL_PROVIDER_EXECUTION",
            listOf("REQUEST_STARTED", "RESPONSE_HEADERS_RECEIVED", "STREAM_FRAME", "STREAM_TERMINAL_FRAME", "STREAM_RECONCILED", "STREAM_RECONCILE_FAILED", "REQUEST_FAILED"),
            transition(null, "REQUEST_STARTED", "provider.execute", "MODEL_LEASE", projection = "provider audit event", meaning = "The provider owns the admitted model call."),
            transition("REQUEST_STARTED", "RESPONSE_HEADERS_RECEIVED", "http.headers", "PROVIDER", projection = "provider audit event", meaning = "The provider accepted and began the response."),
            transition("RESPONSE_HEADERS_RECEIVED", "STREAM_FRAME", "stream.frame", "PROVIDER", projection = "provider audit event", meaning = "Generation is making observable progress."),
            transition("STREAM_FRAME", "STREAM_TERMINAL_FRAME", "stream.done", "PROVIDER", projection = "provider audit event", meaning = "The provider reported completion."),
            transition("STREAM_TERMINAL_FRAME", "STREAM_RECONCILED", "stream.validate", "PROVIDER_ADAPTER", projection = "provider audit event", meaning = "The output may enter deterministic validation.", terminal = true),
            transition("STREAM_FRAME", "STREAM_RECONCILE_FAILED", "stream.invalid", "PROVIDER_ADAPTER", projection = "provider audit event", meaning = "Retry only if fallback or retry authority permits it.", terminal = true),
            transition(null, "REQUEST_FAILED", "http.failure", "PROVIDER_ADAPTER", projection = "provider audit event", meaning = "Classify provider failure before retrying.", terminal = true),
        ),
        domain(
            "RESOURCE_ADMISSION",
            ResourceAdmissionDecision.entries.map { it.name },
            transition(null, ResourceAdmissionDecision.ADMITTED.name, "resource.acquire", "RESOURCE_POLICY", projection = "resource admission evidence", meaning = "Execution may consume the lease.", terminal = true),
            transition(null, ResourceAdmissionDecision.POLICY_CAPACITY_EXCEEDED.name, "resource.acquire", "RESOURCE_POLICY", projection = "resource rejection", meaning = "Reduce demand or change policy.", terminal = true),
            transition(null, ResourceAdmissionDecision.LIVE_CAPACITY_EXCEEDED.name, "resource.acquire", "LIVE_TELEMETRY", projection = "resource rejection", meaning = "Defer until capacity changes.", terminal = true),
            transition(null, ResourceAdmissionDecision.CONCURRENCY_EXCEEDED.name, "resource.acquire", "RESOURCE_POLICY", projection = "resource rejection", meaning = "Wait for the active lease; do not duplicate work.", terminal = true),
            transition(null, ResourceAdmissionDecision.TELEMETRY_UNAVAILABLE.name, "resource.acquire", "RESOURCE_POLICY", projection = "resource rejection", meaning = "Restore telemetry before model execution.", terminal = true),
        ),
        domain(
            "PURPOSE_CLAIM",
            listOf(PURPOSE_CLAIM_DEFINED, PURPOSE_CLAIM_IMPLEMENTED_UNVERIFIED, PURPOSE_CLAIM_EVIDENCE_FAILED, PURPOSE_CLAIM_EVIDENCE_PASSED, PURPOSE_CLAIM_ACCEPTED),
            transition(PURPOSE_CLAIM_DEFINED, PURPOSE_CLAIM_IMPLEMENTED_UNVERIFIED, "implementation.recorded", "WORKFLOW", projection = "claim implemented", meaning = "Produce claim-bound evidence."),
            transition(PURPOSE_CLAIM_IMPLEMENTED_UNVERIFIED, PURPOSE_CLAIM_EVIDENCE_FAILED, "evidence.failed", "VERIFICATION", projection = "claim evidence failed", meaning = "Repair implementation or evidence method."),
            transition(PURPOSE_CLAIM_IMPLEMENTED_UNVERIFIED, PURPOSE_CLAIM_EVIDENCE_PASSED, "evidence.passed", "VERIFICATION", projection = "claim evidence passed", meaning = "Obtain acceptance authority."),
            transition(PURPOSE_CLAIM_EVIDENCE_FAILED, PURPOSE_CLAIM_IMPLEMENTED_UNVERIFIED, "implementation.revised", "WORKFLOW", projection = "claim revised", meaning = "Re-run the admitted verification."),
            transition(PURPOSE_CLAIM_EVIDENCE_PASSED, PURPOSE_CLAIM_ACCEPTED, "claim.accept", "ACCEPTANCE_AUTHORITY", evidence = listOf("claim-bound passed evidence"), projection = "claim accepted", meaning = "The claim contributes to project completion.", terminal = true),
        ),
        domain(
            "PERSISTENCE_DECISION",
            listOf(PERSISTENCE_CONTINUE, PERSISTENCE_RESOURCE_DEFERRED, PERSISTENCE_DEADLINE_BLOCKED, PERSISTENCE_BUDGET_EXHAUSTED, PERSISTENCE_RECURRENT_FAILURE, PERSISTENCE_MODEL_CAPABILITY_LIMIT, PERSISTENCE_SKILL_REQUIRED, PERSISTENCE_ARCHITECTURE_REQUIRED, PERSISTENCE_HUMAN_DECISION_REQUIRED, PERSISTENCE_POLICY_BLOCKED, PERSISTENCE_ABANDONED),
            transition(null, PERSISTENCE_CONTINUE, "persistence.evaluate", "STOP_AUTHORITY", evidence = listOf("novel attempt basis", "remaining budget"), projection = "continuation authorized", meaning = "Run only the admitted bounded successor.", terminal = true),
            transition(null, PERSISTENCE_RESOURCE_DEFERRED, "persistence.evaluate", "STOP_AUTHORITY", projection = "resource deferred", meaning = "Wait without treating deferral as model failure.", terminal = true),
            transition(null, PERSISTENCE_DEADLINE_BLOCKED, "persistence.evaluate", "STOP_AUTHORITY", projection = "deadline blocked", meaning = "Escalate or revise the deadline.", terminal = true),
            transition(null, PERSISTENCE_BUDGET_EXHAUSTED, "persistence.evaluate", "STOP_AUTHORITY", projection = "budget exhausted", meaning = "Stop inference.", terminal = true),
            transition(null, PERSISTENCE_RECURRENT_FAILURE, "persistence.evaluate", "STOP_AUTHORITY", projection = "recurrent failure", meaning = "Do not repeat an equivalent attempt.", terminal = true),
            transition(null, PERSISTENCE_MODEL_CAPABILITY_LIMIT, "persistence.evaluate", "STOP_AUTHORITY", projection = "model capability limit", meaning = "Route only with evidence of a compatible model.", terminal = true),
            transition(null, PERSISTENCE_SKILL_REQUIRED, "persistence.evaluate", "STOP_AUTHORITY", projection = "skill required", meaning = "Acquire the named bounded skill.", terminal = true),
            transition(null, PERSISTENCE_ARCHITECTURE_REQUIRED, "persistence.evaluate", "STOP_AUTHORITY", projection = "architecture required", meaning = "Return to design authority.", terminal = true),
            transition(null, PERSISTENCE_HUMAN_DECISION_REQUIRED, "persistence.evaluate", "STOP_AUTHORITY", projection = "human decision required", meaning = "Request explicit judgment.", terminal = true),
            transition(null, PERSISTENCE_POLICY_BLOCKED, "persistence.evaluate", "STOP_AUTHORITY", projection = "policy blocked", meaning = "Do not continue while policy applies.", terminal = true),
            transition(null, PERSISTENCE_ABANDONED, "persistence.evaluate", "PROJECT_AUTHORITY", projection = "outcome abandoned", meaning = "End pursuit of the claim.", terminal = true),
        ),
        domain(
            "EXTERNAL_OPERATOR_ACTION",
            listOf(COMMAND_PROPOSED, COMMAND_ADMITTED, COMMAND_DISPATCHED, COMMAND_CORRELATED, COMMAND_FAILED, COMMAND_REJECTED),
            transition(null, COMMAND_PROPOSED, "operator.recommend", "EXTERNAL_OPERATOR", projection = "operator proposal", meaning = "Orchard must validate the recommendation."),
            transition(COMMAND_PROPOSED, COMMAND_ADMITTED, "operator-action.admit", "HUMAN_OR_POLICY", projection = "operator action admitted", meaning = "Execution may proceed through the owning service."),
            transition(COMMAND_ADMITTED, COMMAND_DISPATCHED, "operator-action.execute", "ORCHARD", projection = "operator action dispatched", meaning = "Monitor downstream evidence."),
            transition(COMMAND_DISPATCHED, COMMAND_CORRELATED, "operator-action.correlate", "OWNING_SERVICE", projection = "operator result correlated", meaning = "Continue from Orchard authority.", terminal = true),
            transition(COMMAND_DISPATCHED, COMMAND_FAILED, "operator-action.fail", "OWNING_SERVICE", projection = "operator action failed", meaning = "Inspect evidence before another proposal.", terminal = true),
            transition(COMMAND_PROPOSED, COMMAND_REJECTED, "operator-action.reject", "HUMAN_OR_POLICY", projection = "operator action rejected", meaning = "Do not execute it.", terminal = true),
        ),
    )

    private fun domain(id: String, states: List<String>, vararg transitions: PilotTransition) =
        PilotStateDomain(id, states.distinct(), transitions.toList())

    private fun transition(
        from: String?,
        to: String,
        trigger: String,
        authority: String,
        evidence: List<String> = emptyList(),
        resource: String? = null,
        retry: String? = null,
        projection: String,
        meaning: String,
        terminal: Boolean = false,
    ) = PilotTransition(from, to, trigger, authority, evidence, resource, retry, projection, meaning, terminal)
}

private val ACTIVE_OBJECTIVE_STATES = setOf(
    OBJECTIVE_AWAITING_ADMISSION,
    OBJECTIVE_READY,
    OBJECTIVE_ACTIVE,
    OBJECTIVE_PAUSED,
    OBJECTIVE_BLOCKED,
)

private val TERMINAL_RUN_STATES = setOf(RUN_STATE_DONE, RUN_STATE_CANCELLED)
