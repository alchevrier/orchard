package com.orchard.backend.analysis

import com.orchard.backend.agent.CodingContextFile
import com.orchard.backend.agent.CodingRepositoryContext
import com.orchard.backend.agent.CodingWorkerAttempt
import com.orchard.backend.agent.CodingWorkerAttemptStore
import com.orchard.backend.agent.CodingWorkerEvent
import com.orchard.backend.agent.CodingWorkerExecutionView
import com.orchard.backend.agent.CodingWorkerStore
import com.orchard.backend.engineering.RepositoryReader
import com.orchard.backend.agent.CODING_ATTEMPT_BLOCKED
import com.orchard.backend.agent.CODING_EXECUTION_COMPLETED
import com.orchard.backend.agent.CODING_EXECUTION_FAILED
import com.orchard.backend.engineering.LocalRepositoryReader
import com.orchard.backend.agent.codingWorkerExecutions
import com.orchard.backend.engineering.focusedContextExcerpt
import com.orchard.backend.engineering.contextFileExcerpt
import com.orchard.backend.engineering.repositoryContextAdequacyDiagnostic
import com.orchard.backend.reasoning.AnalysisReasoning
import com.orchard.backend.reasoning.RelationshipReview
import com.orchard.backend.reasoning.RelationshipStep
import com.orchard.backend.reasoning.RepositoryAnalysisTaskContext
import com.orchard.backend.reasoning.RepositoryForbiddenLiteralFact
import com.orchard.backend.workspace.admittedOutcomeDesign
import com.orchard.backend.workspace.matchesOutcomeAuthority
import com.orchard.backend.company.CompanyControlService
import com.orchard.backend.company.CompanyMutationStatus
import com.orchard.backend.company.RISK_HIGH
import com.orchard.backend.company.ROLE_ANALYST_DESIGNER
import com.orchard.backend.resource.MachineResourceController
import com.orchard.backend.resource.ModelWorkPriority
import com.orchard.backend.vector.DefaultModelExecutionProfiles
import com.orchard.backend.vector.ModelBindingProfile
import com.orchard.backend.vector.ModelTraceSink
import com.orchard.backend.vector.ModelBoundaryTraceException
import com.orchard.backend.vector.ModelBoundaryTraceStore
import com.orchard.backend.vector.ModelGeneration
import com.orchard.backend.vector.ModelProfileResolver
import com.orchard.backend.vector.ModelProfileSettingsStore
import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.ModelTokenAccounting
import com.orchard.backend.vector.MODEL_TOKEN_COUNT_BYTE_FALLBACK
import com.orchard.backend.vector.accountModelInput
import com.orchard.backend.vector.accountModelOutput
import com.orchard.backend.vector.TransientModelProfileSettingsStore
import com.orchard.backend.vector.effectiveModelExecutionProfile
import com.orchard.backend.vector.estimateModelTokens
import com.orchard.backend.vector.modelBindingFingerprint
import com.orchard.backend.workspace.MESSAGE_READY
import com.orchard.backend.workspace.ModelExecutionObservationDraft
import com.orchard.backend.workspace.RUN_STATE_CONTEXT_READY
import com.orchard.backend.workspace.RUN_STATE_EVIDENCE_BLOCKED
import com.orchard.backend.workspace.RUN_STATE_EVIDENCE_PENDING
import com.orchard.backend.workspace.WorkflowRunView
import com.orchard.backend.workspace.RepositoryEvidenceSelector
import com.orchard.backend.workspace.REPOSITORY_EVIDENCE_AFFINE_TEST
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspace.compileScopePathEvidenceSelectors
import com.orchard.backend.workspace.RepositoryCoordinateAdmissionStatus
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

enum class RepositoryAnalysisTickStatus {
    IDLE,
    BUSY,
    PLAN_CREATED,
    ARCHITECT_DECISION_REQUIRED,
    PLAN_STALE,
    CONTEXT_UNAVAILABLE,
    CONTEXT_BUDGET_EXCEEDED,
    NO_COMPATIBLE_MODEL,
    RESOURCE_BLOCKED,
    MODEL_FAILED,
    INVALID_ANALYSIS,
    STORAGE_UNAVAILABLE,
    INTELLIGENCE_UNAVAILABLE,
    ATTEMPT_BLOCKED,
    RETRY_AUTHORIZED,
    CANCELLED,
}

@Serializable
data class RepositoryAnalysisTickResult(
    val status: RepositoryAnalysisTickStatus,
    val runId: Long? = null,
    val plan: RepositoryExecutionPlan? = null,
    val diagnostic: String = "",
)

@Serializable
private data class RequiredRepositoryEvidence(
    val path: String,
    val contentHash: String,
)

@Serializable
private data class RequiredEvidencePathGroup(
    val id: String,
    val paths: List<String>,
)

@Serializable
internal data class RepositoryAnalysisCandidate(
    val disposition: String,
    val summary: String,
    val evidence: List<RepositoryEvidenceCitation>,
    val reuse: List<String>,
    val preservedInvariants: List<String>,
    val nonGoals: List<String>,
    val sourcePaths: List<String>,
    val unresolvedQuestions: List<String> = emptyList(),
)

internal fun normalizeRepositoryAnalysisCandidateJson(text: String, json: Json): String {
    val candidate = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        ?: text.indexOf('{').takeIf { it >= 0 }?.let { start ->
            text.lastIndexOf('}').takeIf { it > start }?.let { end ->
                runCatching { json.parseToJsonElement(text.substring(start, end + 1)).jsonObject }.getOrNull()
            }
        }
        ?: return text
    val root = candidate
    val normalized = root.toMutableMap()
    listOf("reuse", "preservedInvariants").forEach { field ->
        val scalar = (root[field] as? JsonPrimitive)?.contentOrNull ?: return@forEach
        normalized[field] = JsonArray(listOf(JsonPrimitive(scalar)))
    }
    return if (normalized == root) text else JsonObject(normalized).toString()
}

internal fun RepositoryAnalysisAttempt.completedBy(plan: RepositoryExecutionPlan): Boolean =
    state == ANALYSIS_ATTEMPT_RUNNING && runId == plan.runId && baseRevision == plan.baseRevision &&
        promptHash == plan.provenance.promptHash && executionProfileId == plan.provenance.executionProfileId &&
        providerFingerprint == plan.provenance.bindingFingerprint &&
        !Instant.parse(plan.acceptedAt).isBefore(Instant.parse(recordedAt))

class RepositoryAnalysisService(
    private val workspace: WorkspaceStore,
    private val modelProviders: List<ModelProvider>,
    private val planStore: RepositoryExecutionPlanStore = TransientRepositoryExecutionPlanStore(),
    private val workspaceGateway: RepositoryReader = LocalRepositoryReader(),
    private val resourceController: MachineResourceController = MachineResourceController.unrestricted(),
    private val json: Json = Json { encodeDefaults = true; ignoreUnknownKeys = false },
    private val systemPrompt: String = loadPrompt(),
    private val companyControl: CompanyControlService? = null,
    private val attemptStore: RepositoryAnalysisAttemptStore = TransientRepositoryAnalysisAttemptStore(),
    private val codingAttemptStore: CodingWorkerAttemptStore? = null,
    private val codingWorkerStore: CodingWorkerStore? = null,
    private val profileSettingsStore: ModelProfileSettingsStore = TransientModelProfileSettingsStore(),
    private val repositoryIntelligenceImporter: RepositoryIntelligenceImporter? = null,
    private val modelBoundaryTraces: ModelBoundaryTraceStore? = null,
) {
    private val runMutexes = ConcurrentHashMap<Long, Mutex>()

    init {
        planStore.load()
        attemptStore.load()
        bootstrapInterruptedRetryBlocks()
        bootstrapLegacyAttemptBlocks()
    }

    fun plans(): List<RepositoryExecutionPlan> = planStore.load()

    fun attempts(): List<RepositoryAnalysisAttempt> = attemptStore.load()

    private fun bootstrapInterruptedRetryBlocks() {
        val attempts = attemptStore.load()
        workspace.snapshot(MESSAGE_READY).workflowRuns.asSequence()
            .filter { it.state in ACTIONABLE_STATES && it.context.workspaceReservation != null }
            .forEach { run ->
                val baseRevision = workspaceGateway.currentRevision(requireNotNull(run.context.workspaceReservation).path)
                    ?: return@forEach
                val latest = attempts.lastOrNull { it.runId == run.runId && it.baseRevision == baseRevision }
                    ?: return@forEach
                if (latest.state == ANALYSIS_ATTEMPT_RUNNING) {
                    if (planStore.load().any(latest::completedBy)) return@forEach
                    attemptStore.appendNext { attemptId ->
                        RepositoryAnalysisAttempt(
                            attemptId = attemptId,
                            runId = run.runId,
                            baseRevision = baseRevision,
                            state = ANALYSIS_ATTEMPT_BLOCKED,
                            resultStatus = RepositoryAnalysisTickStatus.CANCELLED.name,
                            diagnostic = "Repository analysis execution was interrupted while the model call was running.",
                            promptHash = latest.promptHash,
                        )
                    }
                    attemptStore.appendNext { attemptId ->
                        RepositoryAnalysisAttempt(
                            attemptId = attemptId,
                            runId = run.runId,
                            baseRevision = baseRevision,
                            state = ANALYSIS_ATTEMPT_RETRY_AUTHORIZED,
                            resultStatus = RepositoryAnalysisTickStatus.RETRY_AUTHORIZED.name,
                            diagnostic = "Repository analysis resumes automatically after process interruption.",
                            promptHash = latest.promptHash,
                        )
                    }
                    return@forEach
                }
                val authorization = latest.takeIf { it.state == ANALYSIS_ATTEMPT_RETRY_AUTHORIZED }
                    ?: return@forEach
                val interrupted = workspace.modelExecutions(run.context.workItemId)
                    .filter {
                        it.workflowStepId == DefaultModelExecutionProfiles.broadRepositoryAnalysis.id &&
                            it.outputHash == null &&
                            Instant.parse(it.recordedAt).isAfter(Instant.parse(authorization.recordedAt))
                    }
                    .maxByOrNull { it.executionId }
                    ?: return@forEach
                attemptStore.appendNext { attemptId ->
                    RepositoryAnalysisAttempt(
                        attemptId = attemptId,
                        runId = run.runId,
                        baseRevision = baseRevision,
                        state = ANALYSIS_ATTEMPT_BLOCKED,
                        resultStatus = RepositoryAnalysisTickStatus.CANCELLED.name,
                        diagnostic = "Repository analysis execution was interrupted before producing an admissible plan.",
                        promptHash = interrupted.promptHash,
                    )
                }
            }
    }

    private fun bootstrapLegacyAttemptBlocks() {
        val plans = planStore.load()
        val attempts = attemptStore.load()
        workspace.snapshot(MESSAGE_READY).workflowRuns.asSequence()
            .filter { it.state in ACTIONABLE_STATES && it.context.workspaceReservation != null }
            .filter { run ->
                val baseRevision = workspaceGateway.currentRevision(requireNotNull(run.context.workspaceReservation).path)
                    ?: return@filter false
                plans.none { it.runId == run.runId && it.baseRevision == baseRevision } &&
                    attempts.none { it.runId == run.runId && it.baseRevision == baseRevision }
            }
            .forEach { run ->
                val baseRevision = workspaceGateway.currentRevision(requireNotNull(run.context.workspaceReservation).path)
                    ?: return@forEach
                val repeated = workspace.modelExecutions(run.context.workItemId)
                    .filter {
                        it.workflowStepId == DefaultModelExecutionProfiles.broadRepositoryAnalysis.id &&
                            it.outputHash != null
                    }
                    .groupBy { Triple(it.promptHash, it.outputHash, it.schemaValid) }
                    .values
                    .filter { it.size >= LEGACY_IDENTICAL_OUTCOME_BLOCK_THRESHOLD }
                    .maxByOrNull { executions -> executions.maxOf { it.executionId } }
                    ?: return@forEach
                attemptStore.appendNext { attemptId ->
                    RepositoryAnalysisAttempt(
                        attemptId = attemptId,
                        runId = run.runId,
                        baseRevision = baseRevision,
                        state = ANALYSIS_ATTEMPT_BLOCKED,
                        resultStatus = RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name,
                        diagnostic = "Automatic analysis blocked after repeated identical historical model outcomes produced no admissible execution plan.",
                        promptHash = repeated.maxBy { it.executionId }.promptHash,
                    )
                }
            }
    }

    fun currentPlan(runId: Long): RepositoryExecutionPlan? {
        val run = workspace.snapshot(MESSAGE_READY).workflowRuns.singleOrNull { it.runId == runId } ?: return null
        val codingWorkerEvents = codingWorkerStore?.loadEvents().orEmpty()
        val externalFailure = codingWorkerExecutions(codingWorkerEvents).asReversed().firstOrNull { execution ->
            execution.claim.runId == runId &&
                execution.result?.status == CODING_EXECUTION_FAILED &&
                externalVerificationModule(execution) != null
        }
        if (externalFailure != null) {
            val plans = planStore.load().filter { it.runId == runId }
            val failedPlan = plans.lastOrNull { plan ->
                plan.planId == externalFailure.claim.executionPlanId &&
                    plan.hash == externalFailure.claim.executionPlanHash
            }
            val newestPlan = plans.maxByOrNull { it.revision }
            if (failedPlan != null && newestPlan?.revision == failedPlan.revision) return failedPlan
        }
        val staticCandidates = planStore.load().filter {
            it.runId == runId &&
                it.coversAcceptedScope(run) &&
                !it.adoptsExternalVerificationFailure(currentRevision = null, codingWorkerEvents)
        }
        if (staticCandidates.isEmpty()) return null
        val workspacePath = run.context.workspaceReservation?.path ?: return null
        val currentRevision = workspaceGateway.currentRevision(workspacePath) ?: return null
        if (staticCandidates.any { it.baseRevision == currentRevision }) {
            return staticCandidates.asReversed().firstOrNull { it.baseRevision == currentRevision }
        }
        val selectors = effectiveRepositoryEvidenceSelectors(run)
        val context = runCatching { workspaceGateway.collectAnalysisContext(workspacePath, analysisQuery(run), selectors) }.getOrNull() ?: return null
        val complianceContext = runCatching { collectComplianceContext(workspacePath, run, selectors, context) }.getOrNull() ?: return null
        return staticCandidates.asReversed().firstOrNull {
            it.coversAcceptedScope(run, context, complianceContext) &&
                (it.baseRevision == currentRevision || planRevisionCompatible(workspacePath, it, currentRevision))
        }
    }

    private fun planRevisionCompatible(
        workspacePath: String,
        plan: RepositoryExecutionPlan,
        currentRevision: String,
    ): Boolean = workspaceGateway.revisionCompatible(
        workspacePath,
        plan.baseRevision,
        currentRevision,
        // The verification working directory "." is not a source dependency.
        (plan.content.operations.filterNot { it.action == PLAN_OPERATION_VERIFY && it.path == "." }.map { it.path } +
            plan.content.evidence.map { it.path } + plan.content.scopeCoverage.flatMap { it.evidencePaths } +
            plan.provenance.sourceRelationships.endpointPaths()).distinct(),
    )

    suspend fun tick(): RepositoryAnalysisTickResult {
        val runId = eligibleRunIds().firstOrNull() ?: return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.IDLE)
        return tick(runId)
    }

    fun eligibleRunIds(): List<Long> {
        val plans = planStore.load()
        val analysisAttempts = attemptStore.load()
        val codingAttempts = codingAttemptStore?.load().orEmpty()
        val codingWorkerEvents = codingWorkerStore?.loadEvents().orEmpty()
        return workspace.snapshot(MESSAGE_READY).workflowRuns.asSequence()
            .filter {
                it.state in ACTIONABLE_STATES &&
                    it.context.workspaceReservation != null
            }
            .sortedBy { it.runId }
            .filter { candidate ->
                val workspacePath = requireNotNull(candidate.context.workspaceReservation).path
                val currentRevision = workspaceGateway.currentRevision(workspacePath)
                if (currentRevision != null && failedCandidateExternalVerificationModule(currentRevision, codingWorkerEvents) != null) {
                    return@filter false
                }
                val selectors = effectiveRepositoryEvidenceSelectors(candidate)
                val context = runCatching {
                    workspaceGateway.collectAnalysisContext(
                        workspacePath,
                        analysisQuery(candidate),
                        selectors,
                    )
                }.getOrNull() ?: return@filter false
                val complianceContext = runCatching {
                    collectComplianceContext(workspacePath, candidate, selectors, context)
                }.getOrNull() ?: return@filter false
                if (repositoryEvidenceSelectionDiagnostic(selectors, context) != null) return@filter false
                val staticCandidates = plans.filter {
                    it.runId == candidate.runId &&
                        it.coversAcceptedScope(candidate) &&
                        !it.adoptsExternalVerificationFailure(currentRevision, codingWorkerEvents)
                }
                if (currentRevision != null && attemptStore.isBlocked(candidate.runId, currentRevision) &&
                    analysisAttempts.lastOrNull {
                        it.runId == candidate.runId && it.baseRevision == currentRevision
                    }?.state != ANALYSIS_ATTEMPT_RETRY_AUTHORIZED
                ) {
                    return@filter false
                }
                val latestCandidate = staticCandidates.maxByOrNull { it.revision }
                if (latestCandidate != null && (
                        failedCandidatePlanRequiresRevision(latestCandidate, codingWorkerEvents) ||
                            (currentRevision != null && failedCandidateVerificationDiagnostic(currentRevision, codingWorkerEvents) != null)
                    )
                ) {
                    return@filter true
                }
                if (analysisAttempts.lastOrNull {
                        it.runId == candidate.runId && it.baseRevision == currentRevision
                    }?.state == ANALYSIS_ATTEMPT_RETRY_AUTHORIZED
                ) {
                    return@filter true
                }
                val compatibleCandidate = currentRevision?.let { revision ->
                    latestCandidate?.takeIf {
                        it.baseRevision == revision || planRevisionCompatible(workspacePath, it, revision)
                    }
                }
                if (staticCandidates.isEmpty()) return@filter true
                val currentPlan = compatibleCandidate?.takeIf {
                    it.coversAcceptedScope(candidate, context, complianceContext)
                }
                currentPlan == null || repositoryPlanRequiresRevision(currentPlan, codingAttempts)
            }
            .map { it.runId }
            .toList()
    }

    suspend fun tick(runId: Long): RepositoryAnalysisTickResult {
        val mutex = runMutexes.computeIfAbsent(runId) { Mutex() }
        if (!mutex.tryLock()) return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.BUSY, runId)
        return try {
            withTimeout(ANALYSIS_TICK_TIMEOUT_MILLIS) { analyzeWithTrace(runId) }
        } finally {
            mutex.unlock()
        }
    }

    suspend fun reconcileDesign(
        runId: Long,
        admittedDesign: com.orchard.backend.workspace.DesignAuthorityReference,
    ): RepositoryAnalysisTickResult {
        val mutex = runMutexes.computeIfAbsent(runId) { Mutex() }
        if (!mutex.tryLock()) return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.BUSY, runId)
        return try {
            withTimeout(ANALYSIS_TICK_TIMEOUT_MILLIS) { analyzeWithTrace(runId, admittedDesign) }
        } finally {
            mutex.unlock()
        }
    }

    fun authorizeRetry(runId: Long): RepositoryAnalysisTickResult {
        val run = workspace.snapshot(MESSAGE_READY).workflowRuns.asSequence()
            .filter { it.state in ACTIONABLE_STATES && it.context.workspaceReservation != null }
            .singleOrNull { it.runId == runId }
            ?: return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.IDLE, runId)
        val workspacePath = requireNotNull(run.context.workspaceReservation).path
        val baseRevision = workspaceGateway.currentRevision(workspacePath)
            ?: return RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE,
                runId,
                diagnostic = "The reserved repository revision is unavailable.",
            )
        val blocked = attemptStore.blockedAttempt(runId, baseRevision)
            ?: return RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.IDLE,
                runId,
                diagnostic = "The repository analysis run has no blocked attempt to retry.",
            )
        return runCatching {
            attemptStore.appendNext { attemptId ->
                RepositoryAnalysisAttempt(
                    attemptId = attemptId,
                    runId = runId,
                    baseRevision = baseRevision,
                    state = ANALYSIS_ATTEMPT_RETRY_AUTHORIZED,
                    resultStatus = RepositoryAnalysisTickStatus.RETRY_AUTHORIZED.name,
                    diagnostic = "A human explicitly authorized one successor repository analysis attempt.",
                    promptHash = blocked.promptHash,
                )
            }
        }.fold(
            onSuccess = {
                RepositoryAnalysisTickResult(
                    RepositoryAnalysisTickStatus.RETRY_AUTHORIZED,
                    runId,
                    diagnostic = it.diagnostic,
                )
            },
            onFailure = {
                RepositoryAnalysisTickResult(
                    RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE,
                    runId,
                    diagnostic = it.message.orEmpty(),
                )
            },
        )
    }

    private suspend fun analyzeWithTrace(
        runId: Long,
        admittedDesign: com.orchard.backend.workspace.DesignAuthorityReference? = null,
    ): RepositoryAnalysisTickResult {
        val trace = modelBoundaryTraces?.newTrace(runId) ?: return analyze(runId, admittedDesign)
        var completed: RepositoryAnalysisTickResult? = null
        return try {
            withContext(trace) {
                analyze(runId, admittedDesign).also {
                    completed = it
                    trace.record("ANALYSIS_RESULT", json.encodeToString(it))
                }
            }
        } catch (error: ModelBoundaryTraceException) {
            val latest = attemptStore.load().lastOrNull { it.runId == runId }
            if (completed == null && latest?.state == ANALYSIS_ATTEMPT_RUNNING) {
                return blockAttempt(
                    runId, latest.baseRevision, null, RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE,
                    requireNotNull(error.message), contextSelection = latest.contextSelection,
                )
            }
            RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE, runId,
                plan = completed?.plan, diagnostic = requireNotNull(error.message),
            )
        }
    }

    private suspend fun analyze(
        runId: Long,
        admittedDesignOverride: com.orchard.backend.workspace.DesignAuthorityReference? = null,
    ): RepositoryAnalysisTickResult {
        val plans = planStore.load()
        val snapshot = workspace.snapshot(MESSAGE_READY)
        val run = snapshot.workflowRuns.asSequence()
            .filter { it.state in ACTIONABLE_STATES && it.context.workspaceReservation != null }
            .singleOrNull { it.runId == runId }
            ?: return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.IDLE, runId)
        val reservation = requireNotNull(run.context.workspaceReservation)
        val workspacePath = reservation.path
        val currentRevision = workspaceGateway.currentRevision(workspacePath)
            ?: return RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE,
                run.runId,
                diagnostic = "The reserved repository revision is unavailable.",
            )
        val pinnedRevision = reservation.baseRevision.takeIf { it.isNotBlank() }
        val baseRevision = if (repositoryIntelligenceImporter != null) pinnedRevision ?: currentRevision else currentRevision
        val intelligenceGraph = repositoryIntelligenceImporter?.compatible(run.context.projectId, baseRevision)
        if (repositoryIntelligenceImporter != null && intelligenceGraph == null) {
            return RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.INTELLIGENCE_UNAVAILABLE,
                run.runId,
                diagnostic = "No compatible repository intelligence is ready for the pinned workflow revision.",
            )
        }
        val coordinateAdmission = run.context.repositoryCoordinateAdmission
        if (intelligenceGraph != null && !coordinateAdmissionMatchesGraph(coordinateAdmission, intelligenceGraph)) {
            return RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE,
                run.runId,
                diagnostic = coordinateAdmission?.diagnostic
                    ?: "Repository coordinate admission evidence is unavailable or incompatible with the pinned manifest.",
            )
        }
        val coordinateResolutions = coordinateAdmission?.resolutions.orEmpty().map {
            RepositoryCoordinateResolution(it.coordinateId, it.path, it.nodeId, it.sourceHash)
        }
        val definition = run.workDefinition ?: return RepositoryAnalysisTickResult(
            RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE,
            run.runId,
            diagnostic = "Repository analysis has no admitted work-definition authority.",
        )
        val initial = definition.definition.greenfieldDelivery
        if (initial != null) {
            if (plans.any { it.runId == runId && it.matchesGreenfieldDelivery(definition) }) {
                return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.IDLE, runId)
            }
            fun blocked(diagnostic: String) = blockAttempt(
                runId, baseRevision, null, RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE, diagnostic,
            )
            attemptStore.blockedAttempt(runId, baseRevision)?.takeUnless {
                attemptStore.load().lastOrNull { it.runId == runId && it.baseRevision == baseRevision }?.state == ANALYSIS_ATTEMPT_RETRY_AUTHORIZED
            }?.let { return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.ATTEMPT_BLOCKED, runId, diagnostic = it.diagnostic) }
            val source = definition.sourceProposal ?: return blocked("The initial file plan is missing exact proposal authority.")
            val provenance = snapshot.definitionProposals.singleOrNull {
                it.proposal.proposalId == source.proposalId && it.proposal.hash == source.proposalHash
            }?.proposal?.provenance ?: return blocked("The initial file plan is missing its model proposal provenance.")
            val successor = initial.successor
            val dispatchMatches = if (successor == null) run.context.circuitDispatchId == initial.basis.dispatchId else {
                run.context.circuitDispatchId == null && run.context.workspaceReservation?.mode == "ISOLATED" &&
                    workspace.compileSuccessorContext(run.context.workItemId, successor)?.let { it.diagnostic(initial) == null } == true &&
                    snapshot.workflowRuns.any { it.runId == successor.sourceRunId &&
                        it.context.circuitDispatchId == initial.basis.dispatchId && it.workDefinition?.hash == successor.sourceDefinitionHash }
            }
            if (currentRevision != initial.basis.repositoryRevision || baseRevision != currentRevision ||
                !dispatchMatches ||
                intelligenceGraph == null || coordinateResolutions.isEmpty()
            ) return blocked("The initial file plan is missing exact dispatch, revision, or scaffold evidence.")
            if (admittedDesignOverride != null && admittedDesignOverride != run.context.acceptanceContract?.design) {
                return blocked("The design authority changed after the initial file plan was admitted.")
            }
            val sourcePaths = coordinateResolutions.map { it.path }
            val context = try {
                workspaceGateway.collectIntelligenceContext(workspacePath, baseRevision, sourcePaths)
            } catch (error: Exception) {
                return blocked("The pinned scaffold could not be read: ${error.message.orEmpty()}")
            }
            val files = context.files.associateBy { it.path }
            if (coordinateResolutions.any { files[it.path]?.contentHash != it.contentHash }) {
                return blocked("Pinned scaffold bytes do not match coordinate admission evidence.")
            }
            val criteria = definition.definition.acceptanceCriteria.map { it.description }.distinct()
            val checks = definition.definition.acceptanceCriteria.map { it.verification }.distinct()
            val operations = initial.files.mapIndexed { index, file ->
                ExecutionPlanOperation(index + 1, file.action.name, file.path, instruction = file.purpose, acceptanceCriteria = criteria)
            }
            val buildAnchors = sourcePaths.filterNot { path -> operations.any { it.path == path } }
            val content = RepositoryAnalysisPlanContent(
                disposition = DISPOSITION_SCAFFOLD_ONLY,
                summary = "Implement the first working outcome in the exact admitted initial file set.",
                evidence = coordinateResolutions.map {
                    RepositoryEvidenceCitation(it.path, observation = "Tracked scaffold at the pinned revision.", contentHash = it.contentHash)
                },
                reuse = emptyList(),
                preservedInvariants = definition.definition.constraints,
                nonGoals = definition.definition.nonGoals,
                coveredScope = definition.definition.scope,
                scopeCoverage = definition.definition.scope.map { scope ->
                    ExecutionPlanScopeCoverage(scope, (operations.map { it.path } + buildAnchors).distinct(),
                        operations.map { it.order }, compliantEvidencePaths = buildAnchors)
                },
                operations = operations,
                verificationCommands = checks,
            )
            repositoryOperationShapeDiagnostic(context, content)?.let { return blocked(it) }
            return runCatching {
                planStore.appendNext(runId) { planId, revision ->
                    newRepositoryExecutionPlan(
                        planId, runId, revision, run.context.projectId, baseRevision, content,
                        AnalysisExecutionProvenance(
                            provenance.executionProfileId, provenance.bindingFingerprint, provenance.promptHash,
                            provenance.contextHash, provenance.outputHash, provenance.executionId,
                            manifestKey = intelligenceGraph.effectiveManifestKey(),
                            graphContextTrace = RepositoryIntelligenceContextTrace(
                                graphQuery = "greenfield-scaffold-coordinates-v1",
                                acceptedScope = definition.definition.scope,
                                anchorPaths = sourcePaths,
                                selectedNodeIds = coordinateResolutions.map { it.nodeId }.distinct(),
                                selectedPaths = sourcePaths,
                            ),
                            coordinateResolutions = coordinateResolutions,
                            initialFilePlanSource = source,
                        ),
                        admittedDesign = run.context.acceptanceContract?.design,
                    )
                }
            }.fold(
                onSuccess = { RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.PLAN_CREATED, runId, it) },
                onFailure = { RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE, runId, diagnostic = it.message.orEmpty()) },
            )
        }
        val reasoning = AnalysisReasoning(
            DefaultModelExecutionProfiles.broadRepositoryAnalysis.id,
            baseRevision,
            definition,
            definition.definition.scope.indices.filter { requiresSourceOperation(definition.definition.scope[it]) }.toSet(),
        )
        val attentionRoots = reasoning.roots
        val graphTraceId = intelligenceGraph?.let {
            newRepositoryIntelligenceTraceId("graph-local-analysis", run.context.projectId, baseRevision, run.runId)
        }
        val graphSelectionStartedAt = System.nanoTime()
        val graphSelection = intelligenceGraph?.let {
            graphLocalRepositoryAnalysisSelection(
                it,
                run.workDefinition?.definition?.scope.orEmpty(),
                coordinatePaths = coordinateResolutions.map { it.path }.filter { it in attentionRoots },
            )
        }
        if (graphSelection != null && graphTraceId != null) {
            repositoryIntelligenceImporter?.emitTrace(
                traceId = graphTraceId,
                kind = RepositoryIntelligenceTraceSpanKind.GRAPH_QUERY,
                status = "SELECTED",
                projectId = run.context.projectId,
                repositoryRevision = baseRevision,
                runId = run.runId,
                manifestKey = requireNotNull(intelligenceGraph).effectiveManifestKey(),
                graphId = intelligenceGraph.graphId,
                graphQuery = REPOSITORY_INTELLIGENCE_GRAPH_LOCAL_QUERY,
                acceptedScopeCount = graphSelection.acceptedScope.size,
                anchorPathCount = graphSelection.anchorPaths.size,
                selectedNodeCount = graphSelection.selectedNodeIds.size,
                selectedPathCount = graphSelection.selectedPaths.size,
                omittedPathCount = graphSelection.omittedPaths.size,
                unresolvedBoundaryCount = graphSelection.unresolvedBoundaryIds.size,
                elapsedMillis = (System.nanoTime() - graphSelectionStartedAt) / 1_000_000L,
            )
        }
        if (intelligenceGraph != null && graphSelection?.selectedPaths.isNullOrEmpty()) {
            return RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE,
                run.runId,
                diagnostic = "Compatible repository intelligence contains no exact accepted scope anchors for this workflow run.",
            )
        }
        val analysisAttempts = attemptStore.load().filter {
            it.runId == run.runId && it.baseRevision == baseRevision
        }
        val retryAuthorized = analysisAttempts.lastOrNull()?.state == ANALYSIS_ATTEMPT_RETRY_AUTHORIZED
        attemptStore.blockedAttempt(run.runId, baseRevision)?.takeUnless { retryAuthorized }?.let { blocked ->
            return RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.ATTEMPT_BLOCKED,
                run.runId,
                diagnostic = blocked.diagnostic,
            )
        }
        val query = analysisQuery(run, reasoning.query)
        val configuredSelectors = effectiveRepositoryEvidenceSelectors(run)
        val graphPaths = graphSelection?.selectedPaths
        val selectors = graphPaths?.let { paths -> configuredSelectors.filter { selector ->
            selector.pathGlobs.any { it in paths && it.none { character -> character in "*?[]{}" } }
        } } ?: configuredSelectors
        val correctionPaths = analysisAttempts.lastOrNull {
            it.state == ANALYSIS_ATTEMPT_BLOCKED && it.rejectedPlan != null
        }
            ?.takeIf { retryAuthorized }
            ?.rejectedPlan
            ?.let(::focusedCorrectionContextPathsOrNull)
        val contextCompileStartedAt = System.nanoTime()
        fun unavailableContext(diagnostic: String, failedContext: CodingRepositoryContext = CodingRepositoryContext(emptyList(), 0)): RepositoryAnalysisTickResult {
            val failedAllowance = runCatching {
                val default = DefaultModelExecutionProfiles.broadRepositoryAnalysis
                effectiveModelExecutionProfile(default, profileSettingsStore.load().singleOrNull { it.profileId == default.id }).inputBudgetTokens * 70 / 100
            }.getOrElse { return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE, run.runId, diagnostic = it.message.orEmpty()) }
            val required = attentionRoots + graphPaths.orEmpty()
            val report = reasoning.failedReport(json, failedContext, required, failedAllowance)
                .let { it.copy(adequacy = com.orchard.backend.attention.ContextQualityStatus.FAIL, diagnostics = it.diagnostics + diagnostic) }
            return blockAttempt(run.runId, baseRevision, null, RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE, diagnostic,
                contextSelection = repositoryAnalysisContextSelection(failedContext, required, failedAllowance, emptySet()).copy(qualityReport = report))
        }
        val (collectedContext, pinnedContextRevision) = runCatching {
            if (correctionPaths == null && graphPaths != null) {
                graphLocalAnalysisContext(workspacePath, baseRevision, graphPaths, query, selectors) to baseRevision
            } else if (correctionPaths == null) {
                workspaceGateway.collectAnalysisContext(workspacePath, query, selectors) to null
            } else {
                workspaceGateway.collectPlanContext(
                    workspacePath,
                    baseRevision,
                    correctionPaths,
                    query,
                    FOCUSED_CORRECTION_CONTEXT_BYTES,
                ) to baseRevision
            }
        }.getOrElse {
            if (correctionPaths == null && graphPaths != null && graphTraceId != null) {
                repositoryIntelligenceImporter?.emitTrace(
                    traceId = graphTraceId,
                    kind = RepositoryIntelligenceTraceSpanKind.CONTEXT_COMPILE,
                    status = "FAILED",
                    projectId = run.context.projectId,
                    repositoryRevision = baseRevision,
                    runId = run.runId,
                    manifestKey = requireNotNull(intelligenceGraph).effectiveManifestKey(),
                    graphId = intelligenceGraph.graphId,
                    graphQuery = REPOSITORY_INTELLIGENCE_GRAPH_LOCAL_QUERY,
                    selectedPathCount = graphPaths.size,
                    elapsedMillis = (System.nanoTime() - contextCompileStartedAt) / 1_000_000L,
                    diagnosticCode = RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE.name,
                    diagnostic = it.message.orEmpty(),
                )
            }
            return unavailableContext(it.message.orEmpty())
        }
        val relatedPathsByScope = intelligenceGraph?.let { graph ->
            reasoning.relatedPaths { scope, paths ->
                graphLocalRepositoryAnalysisSelection(
                    graph,
                    listOf(scope),
                    coordinatePaths = paths.filter { path -> coordinateResolutions.any { it.path == path } },
                ).let { selection -> selection.selectedPaths + selection.omittedPaths }
            }
        }.orEmpty()
        val selectedPathsBySelector = requiredRepositoryPathsBySelector(selectors, collectedContext)
        val bound = reasoning.Bound(collectedContext, selectedPathsBySelector, relatedPathsByScope)
        val correlatedPaths = bound.evidenceByScope.values.flatten().toSet()
        val context = collectedContext.copy(
            files = collectedContext.files.filter { it.path in correlatedPaths },
            omittedFileCount = collectedContext.omittedFileCount + collectedContext.files.count { it.path !in correlatedPaths },
        )
        if (correctionPaths == null && graphPaths != null && graphTraceId != null) {
            repositoryIntelligenceImporter?.emitTrace(
                traceId = graphTraceId,
                kind = RepositoryIntelligenceTraceSpanKind.CONTEXT_COMPILE,
                status = "COMPILED",
                projectId = run.context.projectId,
                repositoryRevision = baseRevision,
                runId = run.runId,
                manifestKey = requireNotNull(intelligenceGraph).effectiveManifestKey(),
                graphId = intelligenceGraph.graphId,
                graphQuery = REPOSITORY_INTELLIGENCE_GRAPH_LOCAL_QUERY,
                selectedPathCount = graphPaths.size,
                contextFileCount = context.files.size,
                contextOmittedFileCount = context.omittedFileCount,
                contextBytes = context.files.sumOf { candidate -> candidate.content.toByteArray(Charsets.UTF_8).size.toLong() },
                elapsedMillis = (System.nanoTime() - contextCompileStartedAt) / 1_000_000L,
            )
        }
        if (context.files.isEmpty()) {
            return unavailableContext("No repository evidence was selected.", context)
        }
        val authorityContext = if (correctionPaths == null) context else runCatching {
            workspaceGateway.collectAnalysisContext(workspacePath, query, selectors)
        }.getOrElse {
            return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE, run.runId, diagnostic = it.message.orEmpty())
        }
        val complianceContext = runCatching {
            if (graphPaths != null) authorityContext else collectComplianceContext(workspacePath, run, selectors, authorityContext)
        }.getOrElse {
            return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE, run.runId, diagnostic = it.message.orEmpty())
        }
        repositoryEvidenceSelectionDiagnostic(
            selectors,
            authorityContext,
        )?.let { diagnostic ->
            return unavailableContext(diagnostic, authorityContext)
        }
        val codingWorkerEvents = codingWorkerStore?.loadEvents().orEmpty()
        val externalVerificationModule = failedCandidateExternalVerificationModule(baseRevision, codingWorkerEvents)
        val currentPlan = plans.asSequence()
            .filter {
                it.runId == run.runId &&
                    (it.baseRevision == baseRevision || planRevisionCompatible(workspacePath, it, baseRevision)) &&
                    it.coversAcceptedScope(run, authorityContext) &&
                    !it.adoptsExternalVerificationFailure(baseRevision, codingWorkerEvents) &&
                    (admittedDesignOverride == null || it.admittedDesign?.hash == admittedDesignOverride.hash)
            }
            .maxByOrNull { it.revision }
        val rejectedCodingPlanDiagnostic = listOfNotNull(
            currentPlan?.takeIf { externalVerificationModule == null }
                ?.let { repositoryPlanRevisionDiagnostic(it, codingAttemptStore?.load().orEmpty()) },
            failedCandidateVerificationDiagnostic(baseRevision, codingWorkerEvents),
            currentPlan?.takeIf { completedCandidateRequiresSuccessor(it, baseRevision, codingWorkerEvents) }
                ?.let { "The preceding one-operation candidate was committed at this revision. Analyze the remaining accepted scope and emit only its next independently verifiable source operation." },
        ).distinct().joinToString("\n").ifBlank { null }
        if (currentPlan != null && rejectedCodingPlanDiagnostic == null) {
            return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.IDLE, run.runId)
        }
        val acceptedScope = definition.definition.scope
        val initialPaths = correctionPaths?.toSet() ?: boundedRepositoryAnalysisPaths(acceptedScope, selectors, context)
        val anchors = if (correctionPaths == null) initialPaths + attentionRoots else initialPaths
        val relationships = deriveRepositoryRelationships(baseRevision, bound.evidenceByScope, context, anchors, intelligenceGraph)
        val analysisPaths = initialPaths + relationships.endpointPaths()
        val review = if (relationships.isEmpty()) null else when (val step = bound.nextRelationshipStep(
            relationships, context, pinnedContextRevision, analysisPaths, MAX_ANALYSIS_CONTEXT_PATHS,
        )) {
            is RelationshipStep.Clarify -> return unavailableContext(step.diagnostic, context)
            is RelationshipReview -> step
            is RelationshipStep.Inspect -> {
                val pinned = try {
                    workspaceGateway.collectIntelligenceContext(workspacePath, step.revision, step.paths)
                } catch (error: java.io.IOException) {
                    return unavailableContext("Cannot read pinned relationship evidence: ${error.message}", context)
                } catch (error: IllegalArgumentException) {
                    return unavailableContext("Invalid pinned relationship evidence: ${error.message}", context)
                } catch (error: IllegalStateException) {
                    return unavailableContext("Pinned relationship evidence unavailable: ${error.message}", context)
                }
                bound.reviewRelationships(relationships, context, pinned)
            }
        }
        review?.diagnostic(baseRevision)?.let { return unavailableContext(it, context) }
        val designReference = admittedDesignOverride ?: run.context.acceptanceContract?.design
        val design = designReference?.let {
            snapshot.admittedOutcomeDesign(it) ?: return RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.ARCHITECT_DECISION_REQUIRED, run.runId,
                diagnostic = "The pinned outcome design is no longer admitted.")
        }
        val genesis = snapshot.projectGenesis.singleOrNull { it.projectId == run.context.projectId }?.revision?.takeIf { it.admitted }
        val brief = bound.propose(anchors, genesis, design, review)
            ?: return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.ARCHITECT_DECISION_REQUIRED, run.runId,
                diagnostic = "No authorized analysis question remains in Attention.")
        val defaultProfile = DefaultModelExecutionProfiles.broadRepositoryAnalysis
        val profileOverride = runCatching { profileSettingsStore.load() }.getOrElse {
            return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE, run.runId)
        }.singleOrNull { it.profileId == defaultProfile.id }
        val profile = effectiveModelExecutionProfile(defaultProfile, profileOverride).let { resolved ->
            if (correctionPaths == null) resolved else resolved.copy(
                id = FOCUSED_CORRECTION_PROFILE_ID,
                inputBudgetTokens = FOCUSED_CORRECTION_INPUT_TOKENS,
                outputBudgetTokens = FOCUSED_CORRECTION_OUTPUT_TOKENS,
            )
        }
        val assignment = companyControl?.let { company ->
            if (company.assign(run.runId, ROLE_ANALYST_DESIGNER, RISK_HIGH).status != CompanyMutationStatus.RECORDED) return RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.NO_COMPATIBLE_MODEL,
                run.runId,
                diagnostic = "No analyst-designer could be assigned.",
            )
            company.assignment(run.runId, ROLE_ANALYST_DESIGNER)
        }
        val preferredProvider = profileOverride?.preferredBindingId?.let { preferredBindingId ->
            modelProviders.singleOrNull { it.bindingProfile().bindingId == preferredBindingId }
        }
        val focusedCorrectionProvider = modelProviders.singleOrNull {
            it.bindingProfile().bindingId == FOCUSED_CORRECTION_BINDING_ID
        }
        val provider = (if (correctionPaths != null) focusedCorrectionProvider else preferredProvider)
            ?: assignment?.let { companyControl?.provider(it) }
            ?: runCatching { ModelProfileResolver.resolve(profile, modelProviders) }.getOrNull()
            ?: return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.NO_COMPATIBLE_MODEL, run.runId)
        val binding = provider.bindingProfile()
        val requiredEvidenceAnchors = com.orchard.backend.engineering.repositoryEvidenceAnchors(context, analysisPaths)
        val contextTransformations = mutableListOf<com.orchard.backend.attention.ContextTransformation>()
        val inputAllowance = if (correctionPaths == null) profile.inputBudgetTokens * 70 / 100 else profile.inputBudgetTokens
        val budgetPolicy = if (correctionPaths == null) "analysis-input-allocation-v1:70-percent" else "focused-correction-input-v1:100-percent"
        fun envelopeFor(candidate: CodingRepositoryContext) = brief.encodeEnvelope(
            json,
            profile.id,
            taskContext(run),
            candidate,
            DISPOSITIONS,
            OUTPUT_SCHEMA,
            repositoryForbiddenLiteralFacts(
                run.workDefinition?.definition?.acceptanceCriteria?.map { it.description }.orEmpty(),
                complianceContext,
            ),
            attemptStore.retryDiagnostic(run.runId, baseRevision),
            rejectedCodingPlanDiagnostic,
            run.workDefinition?.definition?.acceptanceCriteria?.map { it.description }.orEmpty(),
            run.workDefinition?.definition?.acceptanceCriteria?.map { it.verification }.orEmpty(),
        )
        fun promptFor(candidate: CodingRepositoryContext): String =
            "$systemPrompt\n${analysisInstruction(brief.outputDomain(candidate))}\n\nAuthoritative repository analysis envelope:\n${envelopeFor(candidate)}"
        val minimumEnvelopeAccounting = accountModelInput(promptFor(context.copy(files = context.files.filter { it.path in analysisPaths }.map {
            it.copy(content = "", matchedDeclarations = emptyList())
        })), binding)
        fun selectionFor(candidate: CodingRepositoryContext, admitted: Boolean = false): RepositoryAnalysisContextSelection {
            val components = json.parseToJsonElement(envelopeFor(candidate)).jsonObject
                .mapValues { (_, value) -> accountModelOutput(value.toString(), binding) } +
                ("systemInstructions" to accountModelOutput(systemPrompt, binding))
            return repositoryAnalysisContextSelection(
                candidate,
                analysisPaths,
                inputAllowance,
                if (admitted) candidate.files.mapTo(hashSetOf()) { it.path } else emptySet(),
            ).copy(
                tokenAccounting = accountModelInput(promptFor(candidate), binding),
                componentAccounting = components,
                budgetPolicy = budgetPolicy,
                minimumEnvelopeAccounting = minimumEnvelopeAccounting,
                qualityPolicy = "complete-kotlin-declarations-v1",
                evidenceDiagnostics = listOfNotNull(repositoryContextAdequacyDiagnostic(candidate)),
                qualityReport = brief.qualityReport(
                    json, candidate, analysisPaths, accountModelInput(promptFor(candidate), binding), inputAllowance,
                    requiredEvidenceAnchors, contextTransformations.toList(),
                ),
            )
        }
        if (!accountModelInput(promptFor(context), binding).capacityEstablished) return blockAttempt(
            run.runId, baseRevision, null, RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE,
            "PROVIDER_FORMAT_UNAVAILABLE: automatic provider templates have no verified accounting; configure a raw input binding or a supported formatter.",
            contextSelection = selectionFor(context),
        )
        val missingPaths = analysisPaths - context.files.mapTo(hashSetOf()) { it.path }
        if (missingPaths.isNotEmpty()) return blockAttempt(
            run.runId, baseRevision, null, RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE,
            "Required repository evidence is unavailable: ${missingPaths.sorted().joinToString()}.",
            contextSelection = selectionFor(context),
        )
        repositoryContextAdequacyDiagnostic(context)?.let { diagnostic ->
            return blockAttempt(
                run.runId, baseRevision, null, RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE,
                diagnostic, contextSelection = selectionFor(context),
            )
        }
        val queryTokens = repositoryAnalysisTokens(query)
        val evidenceAnchors = com.orchard.backend.engineering.repositoryEvidenceAnchors(context, analysisPaths)
        val boundedContext = compactRepositoryContextToBudget(
            context,
            inputAllowance,
            analysisPaths,
            contentCompactor = { content, maxBytes -> focusedContextExcerpt(content, queryTokens, maxBytes) },
            fileContentCompactor = { file, maxBytes -> contextFileExcerpt(file, queryTokens, maxBytes) },
            contextAdequacy = { candidate ->
                repositoryContextAdequacyDiagnostic(candidate) == null &&
                    com.orchard.backend.engineering.repositoryEvidenceRetentionDiagnostic(evidenceAnchors, candidate) == null &&
                    brief.relationshipAssignment?.retainedBy(candidate) != false
            },
            tokenCounter = { accountModelInput(it, binding).totalTokens },
            onCandidate = { stage, candidate, fits, adequate -> contextTransformations += com.orchard.backend.attention.ContextTransformation(
                stage, candidate.files.sumOf { it.content.encodeToByteArray().size }, candidate.files.map { it.path }, fits, adequate,
                com.orchard.backend.engineering.repositoryEvidenceRetentionDiagnostic(requiredEvidenceAnchors, candidate),
            ) },
            promptFor = ::promptFor,
        ) ?: return blockAttempt(
            run.runId,
            baseRevision,
            null,
            if (minimumEnvelopeAccounting.totalTokens <= inputAllowance || minimumEnvelopeAccounting.method == MODEL_TOKEN_COUNT_BYTE_FALLBACK) {
                RepositoryAnalysisTickStatus.CONTEXT_UNAVAILABLE
            } else RepositoryAnalysisTickStatus.CONTEXT_BUDGET_EXCEEDED,
            if (minimumEnvelopeAccounting.totalTokens <= inputAllowance) {
                "SOURCE_EVIDENCE_INADEQUATE: metadata fits, but complete required source evidence cannot fit the analysis allowance."
            } else if (minimumEnvelopeAccounting.method == MODEL_TOKEN_COUNT_BYTE_FALLBACK) {
                "Input capacity could not be established under UTF-8 byte upper-bound fallback; the binding has no supported tokenizer."
            } else "The minimum repository evidence envelope exceeds the tokenizer-counted analysis allowance of $inputAllowance tokens, including provider overhead reserve.",
            contextSelection = selectionFor(context),
        )
        val envelopeJson = envelopeFor(boundedContext)
        val prompt = promptFor(boundedContext)
        val promptTokens = accountModelInput(prompt, binding).totalTokens
        if (workspaceGateway.currentRevision(workspacePath) != baseRevision ||
            !workspace.snapshot(MESSAGE_READY).matchesOutcomeAuthority(run.context.projectId, genesis, designReference)) {
            return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.PLAN_STALE, run.runId,
                diagnostic = "Repository or outcome authority changed before analysis; refresh pinned evidence.")
        }
        val admission = resourceController.acquire(
            provider.resourceDemand(profile, promptTokens),
            ModelWorkPriority.DELIVERY,
        )
        val lease = admission.lease ?: return RepositoryAnalysisTickResult(
            RepositoryAnalysisTickStatus.RESOURCE_BLOCKED,
            run.runId,
            diagnostic = admission.evidence.reason,
        )
        val runningAttempt = recordRunningAttempt(
            run.runId,
            baseRevision,
            prompt,
            profile.id,
            binding,
            promptTokens,
            selectionFor(boundedContext, admitted = true),
        ) ?: return RepositoryAnalysisTickResult(
            RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE,
            run.runId,
            diagnostic = "The repository analysis execution could not record its durable running attempt.",
        )
        val trace = currentCoroutineContext()[ModelTraceSink]
        val startedAt = System.nanoTime()
        val generation = try {
            lease.use {
                trace?.record("ANALYSIS_REQUEST", prompt, mapOf(
                    "attemptId" to runningAttempt.attemptId.toString(), "baseRevision" to baseRevision,
                    "executionProfileId" to profile.id, "bindingFingerprint" to modelBindingFingerprint(binding),
                    "promptHash" to sha256(prompt), "envelopeHash" to sha256(envelopeJson),
                ))
                provider.executeRepositoryAnalysis(
                    prompt,
                    minOf(profile.outputBudgetTokens, REPOSITORY_ANALYSIS_CANDIDATE_OUTPUT_TOKENS),
                    profile.inputBudgetTokens + profile.outputBudgetTokens,
                    brief.outputDomain(boundedContext),
                )
            }
        } catch (exception: CancellationException) {
            recordExecution(profile.id, profile, binding, run, envelopeJson, prompt, null, startedAt, false, admission.evidence, selectionFor(boundedContext, true).qualityReport)
            blockAttempt(
                run.runId,
                baseRevision,
                prompt,
                RepositoryAnalysisTickStatus.CANCELLED,
                "Repository analysis execution was cancelled before producing an admissible plan.",
            )
            throw exception
        } catch (error: Exception) {
            recordExecution(profile.id, profile, binding, run, envelopeJson, prompt, null, startedAt, false, admission.evidence, selectionFor(boundedContext, true).qualityReport)
                ?: return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE, run.runId)
            return blockAttempt(
                run.runId,
                baseRevision,
                prompt,
                if (error is ModelBoundaryTraceException) RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE else RepositoryAnalysisTickStatus.MODEL_FAILED,
                error.message.orEmpty().ifBlank { "The repository analysis model failed." },
            )
        }
        trace?.record("MODEL_GENERATION", generation.text, mapOf(
            "inputTokens" to generation.promptTokens.toString(), "outputTokens" to generation.completionTokens.toString(),
        ))
        val boundedGeneration = generation.takeIf {
            repositoryAnalysisGenerationWithinBudget(it, profile.inputBudgetTokens, profile.outputBudgetTokens)
        }
        val normalizedOutput = boundedGeneration?.let {
            normalizeRepositoryAnalysisCandidateJson(it.text, json).also { normalized ->
                trace?.record("NORMALIZED_CANDIDATE", normalized)
            }
        }
        val decodedOutput = normalizedOutput?.let {
            runCatching {
                json.decodeFromString<RepositoryAnalysisCandidate>(it)
            }
        }
        trace?.record(
            "ANALYSIS_DECODE",
            decodedOutput?.getOrNull()?.let { json.encodeToString(it) } ?: decodedOutput?.exceptionOrNull()?.message.orEmpty(),
            mapOf("status" to when {
                boundedGeneration == null -> "NOT_ATTEMPTED"
                decodedOutput?.isSuccess == true -> "PASS"
                else -> "FAIL"
            }),
        )
        val attentionDiagnostic = decodedOutput?.getOrNull()?.let {
            com.orchard.backend.vector.ModelOutputContract.REPOSITORY_ANALYSIS_CANDIDATE.diagnostic(
                json.encodeToJsonElement(RepositoryAnalysisCandidate.serializer(), it).jsonObject,
            ) ?: brief.diagnostic(boundedContext, it.sourcePaths, it.evidence.map { citation -> citation.path })
        }
        val output = decodedOutput?.getOrNull()?.takeIf { attentionDiagnostic == null }?.let {
            compileRepositoryAnalysisCandidate(
                it,
                authorityContext,
                run.workDefinition?.definition?.scope.orEmpty(),
                selectors,
                run.workDefinition?.definition?.acceptanceCriteria?.map { criterion -> criterion.description }.orEmpty(),
                run.workDefinition?.definition?.acceptanceCriteria?.map { criterion -> criterion.verification }.orEmpty(),
            )
        }
        val identityDiagnostic = output?.let { repositoryAnalysisIdentityDiagnostic(authorityContext, it) }
        trace?.record(
            "ANALYSIS_CANDIDATE_VALIDATION",
            output?.let { json.encodeToString(it) }.orEmpty(),
            mapOf(
                "status" to if (output != null && identityDiagnostic == null) "PASS" else "FAIL",
                "diagnostic" to (attentionDiagnostic ?: identityDiagnostic
                    ?: if (output == null) repositoryAnalysisDecodeDiagnostic(boundedGeneration, decodedOutput?.exceptionOrNull()) else ""),
            ),
        )
        val execution = recordExecution(
            profile.id, profile, binding, run, envelopeJson, prompt, generation, startedAt, output != null, admission.evidence, selectionFor(boundedContext, true).qualityReport,
            downstreamValid = output != null && identityDiagnostic == null,
        ) ?: return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE, run.runId)
        if (output == null) return blockAttempt(
            run.runId,
            baseRevision,
            prompt,
            RepositoryAnalysisTickStatus.INVALID_ANALYSIS,
            attentionDiagnostic ?: repositoryAnalysisDecodeDiagnostic(boundedGeneration, decodedOutput?.exceptionOrNull()),
        )
        identityDiagnostic?.let {
            val selection = selectionFor(boundedContext, admitted = true)
            return blockAttempt(
                run.runId, baseRevision, prompt, RepositoryAnalysisTickStatus.INVALID_ANALYSIS, it,
                contextSelection = selection.copy(
                    qualityReport = selection.qualityReport?.copy(downstream = com.orchard.backend.attention.ContextQualityStatus.FAIL),
                ),
            )
        }
        val createResolvedOutput = compileResolvedCreateQuestions(output)
        val retainedOutput = attemptStore.compileRetainedExactPathOperations(
            run.runId,
            baseRevision,
            createResolvedOutput.scopeCoverage.flatMap { it.evidencePaths }.filter(::isTestSourcePath).toSet(),
            createResolvedOutput,
        )
        val resolvedOutput = compileResolvedTestQuestions(compileResolvedCreateQuestions(retainedOutput))
        repositoryForbiddenLiteralComplianceDiagnostic(
            run.workDefinition?.definition?.acceptanceCriteria?.map { it.description }.orEmpty(),
            complianceContext,
            resolvedOutput,
        )?.let {
            return blockAttempt(run.runId, baseRevision, prompt, RepositoryAnalysisTickStatus.INVALID_ANALYSIS, it, output)
        }
        repositoryArchitectEscalationEvidenceDiagnostic(
            repositoryForbiddenLiteralFacts(
                run.workDefinition?.definition?.acceptanceCriteria?.map { it.description }.orEmpty(),
                complianceContext,
            ),
            complianceContext,
            resolvedOutput.scopeCoverage.flatMap { it.compliantEvidencePaths },
            resolvedOutput.unresolvedQuestions,
        )?.let {
            return blockAttempt(run.runId, baseRevision, prompt, RepositoryAnalysisTickStatus.INVALID_ANALYSIS, it, output)
        }
        repositoryMissingImplementationEscalationDiagnostic(resolvedOutput.unresolvedQuestions)?.let {
            return blockAttempt(run.runId, baseRevision, prompt, RepositoryAnalysisTickStatus.INVALID_ANALYSIS, it, resolvedOutput)
        }
        repositoryRequiredTestEscalationDiagnostic(
            run.workDefinition?.definition?.scope.orEmpty(),
            resolvedOutput.unresolvedQuestions,
        )?.let {
            return blockAttempt(run.runId, baseRevision, prompt, RepositoryAnalysisTickStatus.INVALID_ANALYSIS, it, resolvedOutput)
        }
        if (resolvedOutput.unresolvedQuestions.isNotEmpty() || resolvedOutput.disposition == DISPOSITION_CONFLICTING) {
            return blockAttempt(
                run.runId,
                baseRevision,
                prompt,
                RepositoryAnalysisTickStatus.ARCHITECT_DECISION_REQUIRED,
                resolvedOutput.unresolvedQuestions.joinToString(" ").ifBlank { "Conflicting implementations require an architect decision." },
                resolvedOutput,
            )
        }
        val ownerResolvedOutput = compileRepositoryImplementationOwners(authorityContext, resolvedOutput)
        val scopedOutput = compileRepositoryScopeAuthority(acceptedScope, selectors, authorityContext, ownerResolvedOutput)
        val reconciledOutput = attemptStore.compileRetainedExactPathOperations(
            run.runId,
            baseRevision,
            scopedOutput.scopeCoverage.flatMap { it.evidencePaths }.filter(::isTestSourcePath).toSet(),
            scopedOutput,
        )
        val compiledOutput = compileRepositoryVerificationAuthority(
            run.workDefinition?.definition?.acceptanceCriteria?.map { it.verification }.orEmpty(),
            compileRepositoryScopeAuthority(
                acceptedScope,
                selectors,
                authorityContext,
                compileRepositoryImplementationOwners(authorityContext, reconciledOutput),
            ),
        )
        val failedCandidatePaths = failedCandidateCorrectionPaths(
            baseRevision,
            codingWorkerEvents,
        )
        val invalid = validateOutput(
            run,
            authorityContext,
            complianceContext,
            compiledOutput,
            failedCandidatePaths,
            currentPlan?.content,
            rejectedCodingPlanDiagnostic,
        )
        if (invalid != null) return blockAttempt(
            run.runId,
            baseRevision,
            prompt,
            RepositoryAnalysisTickStatus.INVALID_ANALYSIS,
            invalid,
            compiledOutput,
        )
        if (workspaceGateway.currentRevision(workspacePath) != baseRevision) {
            return RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.PLAN_STALE, run.runId, diagnostic = "Repository changed during analysis.")
        }
        var plan: RepositoryExecutionPlan? = null
        return runCatching {
            plan = planStore.appendNext(run.runId) { planId, revision ->
                newRepositoryExecutionPlan(
                    planId = planId,
                    runId = run.runId,
                    revision = revision,
                    projectId = run.context.projectId,
                    baseRevision = baseRevision,
                    content = compiledOutput,
                    provenance = AnalysisExecutionProvenance(
                        executionProfileId = profile.id,
                        bindingFingerprint = modelBindingFingerprint(binding),
                        promptHash = sha256(prompt),
                        contextHash = sha256(envelopeJson),
                        outputHash = sha256(generation.text),
                        modelExecutionId = execution.executionId,
                        manifestKey = intelligenceGraph?.effectiveManifestKey(),
                        graphContextTrace = graphSelection?.takeIf { correctionPaths == null && graphPaths != null }?.toTrace(),
                        coordinateResolutions = coordinateResolutions,
                        sourceRelationships = relationships,
                    ),
                    admittedDesign = admittedDesignOverride ?: run.context.acceptanceContract?.design,
                )
            }
        }.fold(
            onSuccess = { RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.PLAN_CREATED, run.runId, plan) },
            onFailure = { RepositoryAnalysisTickResult(RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE, run.runId, diagnostic = it.message.orEmpty()) },
        )
    }

    private fun validateOutput(
        run: WorkflowRunView,
        context: CodingRepositoryContext,
        complianceContext: CodingRepositoryContext,
        output: RepositoryAnalysisPlanContent,
        failedCandidatePaths: Set<String>,
        rejectedPlan: RepositoryAnalysisPlanContent?,
        rejectedCodingPlanDiagnostic: String?,
    ): String? {
        repositoryImplementationOwnerDiagnostic(context, output)?.let { return it }
        val definition = run.workDefinition?.definition
        repositoryScopeAuthorityDiagnostic(
            definition?.scope.orEmpty(),
            compileScopePathEvidenceSelectors(
                definition?.scope.orEmpty(),
                definition?.repositoryEvidenceSelectors.orEmpty(),
            ),
            context,
            output,
        )?.let { return it }
        repositoryForbiddenLiteralComplianceDiagnostic(
            run.workDefinition?.definition?.acceptanceCriteria?.map { it.description }.orEmpty(),
            complianceContext,
            output,
        )?.let { return it }
        repositorySourceOperationBudgetDiagnostic(output)?.let { return it }
        if (output.operations.map { it.order } != (1..output.operations.size).toList()) return "Execution operations are not strictly ordered."
        repositoryAcceptanceCoverageDiagnostic(
            run.workDefinition?.definition?.acceptanceCriteria?.map { it.description }.orEmpty(),
            output,
        )?.let { return it }
        repositoryOperationShapeDiagnostic(context, output)?.let { return it }
        failedCandidateCorrectionDiagnostic(failedCandidatePaths, output)?.let { return it }
        val admittedCommands = run.workDefinition?.definition?.acceptanceCriteria?.map { it.verification }?.toSet().orEmpty()
        if (output.verificationCommands.toSet() != admittedCommands) return "Execution plan verification differs from admitted commands."
        return null
    }

    private fun recordExecution(
        workflowStepId: String,
        profile: com.orchard.backend.vector.ModelExecutionProfile,
        binding: ModelBindingProfile,
        run: WorkflowRunView,
        envelopeJson: String,
        prompt: String,
        generation: ModelGeneration?,
        startedAt: Long,
        schemaValid: Boolean,
        admission: com.orchard.backend.resource.ResourceAdmissionEvidence,
        qualityReport: com.orchard.backend.attention.ContextQualityReport? = null,
        downstreamValid: Boolean = schemaValid,
    ) = workspace.recordModelExecution(
        ModelExecutionObservationDraft(
            profile = profile,
            binding = binding,
            workflowStepId = workflowStepId,
            workItemId = run.context.workItemId,
            envelopeHash = sha256(envelopeJson),
            promptHash = sha256(prompt),
            outputHash = generation?.text?.let(::sha256),
            inputTokens = generation?.promptTokens ?: accountModelInput(prompt, binding).totalTokens,
            inputAccounting = accountModelInput(prompt, binding),
            qualityReport = qualityReport?.copy(downstream = when {
                generation == null -> com.orchard.backend.attention.ContextQualityStatus.NOT_ATTEMPTED
                downstreamValid -> com.orchard.backend.attention.ContextQualityStatus.PASS
                else -> com.orchard.backend.attention.ContextQualityStatus.FAIL
            }),
            outputTokens = generation?.completionTokens ?: 0,
            latencyMillis = (System.nanoTime() - startedAt) / 1_000_000,
            schemaValid = schemaValid,
            resourceAdmission = admission,
        )
    )

    private fun recordRunningAttempt(
        runId: Long,
        baseRevision: String,
        prompt: String,
        executionProfileId: String,
        binding: ModelBindingProfile,
        inputTokens: Int,
        contextSelection: RepositoryAnalysisContextSelection,
    ): RepositoryAnalysisAttempt? = runCatching {
        attemptStore.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId = attemptId,
                runId = runId,
                baseRevision = baseRevision,
                state = ANALYSIS_ATTEMPT_RUNNING,
                resultStatus = RepositoryAnalysisTickStatus.BUSY.name,
                diagnostic = "Repository analysis model execution is running.",
                promptHash = sha256(prompt),
                executionProfileId = executionProfileId,
                providerFingerprint = modelBindingFingerprint(binding),
                inputTokens = inputTokens,
                contextSelection = contextSelection,
            )
        }
    }.getOrNull()

    private fun blockAttempt(
        runId: Long,
        baseRevision: String,
        prompt: String?,
        status: RepositoryAnalysisTickStatus,
        diagnostic: String,
        rejectedPlan: RepositoryAnalysisPlanContent? = null,
        contextSelection: RepositoryAnalysisContextSelection? = null,
    ): RepositoryAnalysisTickResult = runCatching {
        attemptStore.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId = attemptId,
                runId = runId,
                baseRevision = baseRevision,
                state = ANALYSIS_ATTEMPT_BLOCKED,
                resultStatus = status.name,
                diagnostic = diagnostic,
                promptHash = prompt?.let(::sha256),
                rejectedPlan = rejectedPlan,
                contextSelection = contextSelection,
            )
        }
    }.fold(
        onSuccess = { RepositoryAnalysisTickResult(status, runId, diagnostic = diagnostic) },
        onFailure = {
            RepositoryAnalysisTickResult(
                RepositoryAnalysisTickStatus.STORAGE_UNAVAILABLE,
                runId,
                diagnostic = it.message.orEmpty(),
            )
        },
    )

    private fun recoverableAnalysisInterruption(attempt: RepositoryAnalysisAttempt): Boolean =
        attempt.resultStatus == RepositoryAnalysisTickStatus.CANCELLED.name ||
            attempt.resultStatus == RepositoryAnalysisTickStatus.MODEL_FAILED.name &&
            attempt.diagnostic.contains("stream ended without a terminal done frame")

    private fun automaticCorrectionCount(runId: Long, baseRevision: String): Int = attemptStore.load().count {
        it.runId == runId &&
            it.baseRevision == baseRevision &&
            it.state == ANALYSIS_ATTEMPT_RETRY_AUTHORIZED &&
            it.diagnostic == AUTOMATIC_ANALYSIS_CORRECTION_DIAGNOSTIC
    }

    private fun authorizeAutomaticCorrection(runId: Long, baseRevision: String, promptHash: String?) {
        attemptStore.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId = attemptId,
                runId = runId,
                baseRevision = baseRevision,
                state = ANALYSIS_ATTEMPT_RETRY_AUTHORIZED,
                resultStatus = RepositoryAnalysisTickStatus.RETRY_AUTHORIZED.name,
                diagnostic = AUTOMATIC_ANALYSIS_CORRECTION_DIAGNOSTIC,
                promptHash = promptHash,
            )
        }
    }

    private fun analysisQuery(run: WorkflowRunView, focus: List<String>? = null): String = buildString {
        if (focus == null) {
            appendLine(run.context.title)
            appendLine(run.context.content)
            appendLine(run.workDefinition?.definition?.scope.orEmpty().joinToString(" "))
            run.workDefinition?.definition?.acceptanceCriteria.orEmpty().forEach { appendLine(it.verification) }
            run.context.recalledEpisodes.forEach { appendLine("${it.problem} ${it.resolution} ${it.evidenceSummary}") }
        } else {
            focus.forEach { appendLine(it) }
        }
        run.workDefinition?.definition?.let {
            appendLine(it.currentBehavior)
            appendLine(it.requiredBehavior)
            appendLine(it.constraints.joinToString(" "))
            it.acceptanceCriteria.forEach { criterion ->
                appendLine(criterion.description)
            }
        }
    }

    private fun repositoryAnalysisContextSelection(
        context: CodingRepositoryContext,
        requiredPaths: Set<String>,
        modelInputBudgetTokens: Int,
        admittedPaths: Set<String> = emptySet(),
    ): RepositoryAnalysisContextSelection = RepositoryAnalysisContextSelection(
        modelInputBudgetTokens = modelInputBudgetTokens,
        collectedFileCount = context.files.size,
        omittedFileCount = context.omittedFileCount,
        requiredPathCount = requiredPaths.size,
        files = context.files.mapIndexed { index, file ->
            RepositoryAnalysisContextFileSelection(
                rank = index + 1,
                path = file.path,
                contentHash = file.contentHash,
                excerptBytes = file.content.encodeToByteArray().size,
                matchedSelectorIds = file.matchedEvidenceSelectorIds,
                requiredForModel = file.path in requiredPaths,
                admittedToModel = file.path in admittedPaths,
            )
        },
    )

    private fun effectiveRepositoryEvidenceSelectors(run: WorkflowRunView): List<RepositoryEvidenceSelector> {
        val definition = run.workDefinition?.definition
        return compileScopePathEvidenceSelectors(
            definition?.scope.orEmpty(),
            definition?.repositoryEvidenceSelectors.orEmpty(),
        )
    }

    private fun graphLocalAnalysisContext(
        workspacePath: String,
        repositoryRevision: String,
        paths: List<String>,
        query: String,
        selectors: List<RepositoryEvidenceSelector>,
    ): CodingRepositoryContext {
        val context = workspaceGateway.collectPlanContext(workspacePath, repositoryRevision, paths, query)
        return context.copy(files = context.files.map { file ->
            file.copy(matchedEvidenceSelectorIds = selectors.filter { selector ->
                file.path in selector.pathGlobs
            }.map { it.selectorId })
        })
    }

    private fun collectComplianceContext(
        workspacePath: String,
        run: WorkflowRunView,
        selectors: List<RepositoryEvidenceSelector>,
        fallback: CodingRepositoryContext,
    ): CodingRepositoryContext {
        val query = forbiddenComplianceLiterals(
            run.workDefinition?.definition?.acceptanceCriteria?.map { it.description }.orEmpty(),
        ).joinToString(" ")
        return if (query.isBlank()) fallback else workspaceGateway.collectAnalysisContext(workspacePath, query, selectors)
    }

    private fun taskContext(run: WorkflowRunView): RepositoryAnalysisTaskContext {
        val definition = run.workDefinition?.definition
        return RepositoryAnalysisTaskContext(
            runId = run.runId,
            title = run.context.title,
            content = run.context.content,
            requestedOutcome = definition?.requestedOutcome.orEmpty(),
            currentBehavior = definition?.currentBehavior.orEmpty(),
            requiredBehavior = definition?.requiredBehavior.orEmpty(),
            nonGoals = definition?.nonGoals.orEmpty(),
            constraints = definition?.constraints.orEmpty(),
            reproduction = definition?.reproduction.orEmpty(),
            regressionCriterion = definition?.regressionCriterion.orEmpty(),
            recalledEvidence = run.context.recalledEpisodes.map {
                "${it.problem} ${it.resolution} ${it.evidenceSummary}"
            },
        )
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }

    private companion object {
        const val REPOSITORY_ANALYSIS_CANDIDATE_OUTPUT_TOKENS = 4_000
        const val FOCUSED_CORRECTION_CONTEXT_BYTES = 96 * 1024
        const val FOCUSED_CORRECTION_PROFILE_ID = "focused-repository-correction-v1"
        const val FOCUSED_CORRECTION_INPUT_TOKENS = 20_000
        const val FOCUSED_CORRECTION_OUTPUT_TOKENS = 4_000
        const val FOCUSED_CORRECTION_BINDING_ID = "ollama:gpt-oss-120b:json:t0:s42"
        val ACTIONABLE_STATES = setOf(RUN_STATE_CONTEXT_READY, RUN_STATE_EVIDENCE_PENDING, RUN_STATE_EVIDENCE_BLOCKED)
        val DISPOSITIONS = listOf(
            DISPOSITION_ABSENT,
            DISPOSITION_SCAFFOLD_ONLY,
            DISPOSITION_PARTIALLY_IMPLEMENTED,
            DISPOSITION_IMPLEMENTED_DIFFERENT_FORM,
            DISPOSITION_IMPLEMENTED_NONCONFORMING,
            DISPOSITION_COMPLETE,
            DISPOSITION_CONFLICTING,
        )
        const val OUTPUT_SCHEMA = "RepositoryAnalysisCandidate(disposition, summary, evidence, reuse, preservedInvariants, nonGoals, sourcePaths, unresolvedQuestions)"
        const val LEGACY_IDENTICAL_OUTCOME_BLOCK_THRESHOLD = 2

        fun loadPrompt(): String = requireNotNull(
            RepositoryAnalysisService::class.java.classLoader.getResourceAsStream("default-system-prompts/repository_analysis_agent.md")
        ).bufferedReader().use { it.readText() }
    }
}

internal fun repositoryAcceptanceCoverageDiagnostic(
    acceptedCriteria: List<String>,
    output: RepositoryAnalysisPlanContent,
): String? {
    val required = acceptedCriteria.associateBy(::canonicalAuthorityText)
    if (required.isEmpty()) return "The workflow has no accepted criteria to compile."
    if (required.size != acceptedCriteria.size) return "The workflow has ambiguous accepted criteria."
    val actual = output.operations.flatMap { it.acceptanceCriteria }
    val actualKeys = actual.mapTo(hashSetOf(), ::canonicalAuthorityText)
    val missing = required.filterKeys { it !in actualKeys }.values
    val unexpected = actual.filter { canonicalAuthorityText(it) !in required }.distinct()
    if (missing.isEmpty() && unexpected.isEmpty()) return null
    return buildString {
        append("Execution operations must cover the exact acceptance criteria.")
        if (missing.isNotEmpty()) append(" Missing: ").append(missing.joinToString(" | "))
        if (unexpected.isNotEmpty()) append(" Unexpected: ").append(unexpected.joinToString(" | "))
    }
}

internal fun repositoryImplementationOwnerDiagnostic(
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): String? {
    val operations = output.operations.associateBy { it.order }
    val productionByName = context.files.asSequence()
        .filterNot { isTestSourcePath(it.path) }
        .associateBy { it.path.substringAfterLast('/').substringBeforeLast('.').lowercase() }
    output.scopeCoverage.forEachIndexed { index, coverage ->
        if (!requiresImplementationSource(coverage.scope)) return@forEachIndexed
        val linked = coverage.operationOrders.mapNotNull(operations::get)
        val owner = linked.asSequence()
            .filter { isTestSourcePath(it.path) }
            .map { it.path.substringAfterLast('/').substringBeforeLast('.').removeSuffix("Test").lowercase() }
            .mapNotNull(productionByName::get)
            .firstOrNull()
        if (owner != null && linked.none {
                it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) && it.path == owner.path
            }) {
            return "Scope coverage ${index + 1} requires a linked CREATE or MODIFY operation for available production owner ${owner.path}."
        }
    }
    return null
}

internal fun compileRepositoryImplementationOwners(
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): RepositoryAnalysisPlanContent {
    val productionByName = context.files.asSequence()
        .filterNot { isTestSourcePath(it.path) }
        .associateBy { it.path.substringAfterLast('/').substringBeforeLast('.').lowercase() }
    val operations = output.operations.toMutableList()
    val linkedOwners = mutableMapOf<Int, Int>()
    output.scopeCoverage.forEachIndexed { coverageIndex, coverage ->
        if (!requiresImplementationSource(coverage.scope)) return@forEachIndexed
        val linked = coverage.operationOrders.mapNotNull { order -> operations.find { it.order == order } }
        val testOperation = linked.firstOrNull {
            it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) && isTestSourcePath(it.path)
        } ?: return@forEachIndexed
        val owner = productionByName[
            testOperation.path.substringAfterLast('/').substringBeforeLast('.').removeSuffix("Test").lowercase()
        ] ?: return@forEachIndexed
        if (linked.any {
                it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) && it.path == owner.path
            }) return@forEachIndexed
        val ownerOrder = operations.firstOrNull { it.path == owner.path }?.order ?: (operations.size + 1).also { order ->
            operations += testOperation.copy(order = order, action = PLAN_OPERATION_MODIFY, path = owner.path, symbol = null)
        }
        linkedOwners[coverageIndex] = ownerOrder
    }
    if (linkedOwners.isEmpty()) return output
    return output.copy(
        operations = operations,
        scopeCoverage = output.scopeCoverage.mapIndexed { index, coverage ->
            val ownerOrder = linkedOwners[index] ?: return@mapIndexed coverage
            coverage.copy(operationOrders = (coverage.operationOrders + ownerOrder).distinct().sorted())
        },
    )
}

internal fun affineProductionOwnerPaths(
    context: CodingRepositoryContext,
    requiredPaths: Set<String>,
): Set<String> {
    val requiredOwnerNames = requiredPaths.asSequence()
        .filter(::isTestSourcePath)
        .map { it.substringAfterLast('/').substringBeforeLast('.').removeSuffix("Test").lowercase() }
        .toSet()
    return context.files.asSequence()
        .filterNot { isTestSourcePath(it.path) }
        .filter { it.path.substringAfterLast('/').substringBeforeLast('.').lowercase() in requiredOwnerNames }
        .mapTo(linkedSetOf()) { it.path }
}

internal fun repositoryAnalysisRequiredPaths(
    acceptedScope: List<String>,
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
): Set<String> {
    val pathsBySelector = requiredRepositoryPathsBySelector(selectors, context)
    val scopeGroups = requiredRepositoryScopeEvidencePathGroupIds(acceptedScope, selectors)
    val implementationPaths = acceptedScope.indices.asSequence()
        .filter { requiresSourceOperation(acceptedScope[it]) }
        .flatMap { scopeIndex ->
            scopeGroups[scopeIndex].asSequence()
                .flatMap { selectorId -> pathsBySelector[selectorId].orEmpty().asSequence() }
        }
        .toSet()
    return implementationPaths + affineProductionOwnerPaths(context, implementationPaths)
}

internal fun boundedRepositoryAnalysisPaths(
    acceptedScope: List<String>,
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
): Set<String> {
    val pathsBySelector = requiredRepositoryPathsBySelector(selectors, context)
    val scopeGroups = requiredRepositoryScopeEvidencePathGroupIds(acceptedScope, selectors)
    val scopedPaths = acceptedScope.indices.flatMap { index ->
        scopeGroups[index].flatMap { pathsBySelector[it].orEmpty() }
    }.distinct()
    val relatedTestPaths = acceptedScope.asSequence()
        .filter { requiresTestSource(it) &&
            (it.contains("implement", ignoreCase = true) || it.contains("update", ignoreCase = true)) }
        .flatMap { scope ->
            val backendScope = scope.contains("backend", ignoreCase = true)
            context.files.asSequence()
                .map { it.path }
                .filter(::isTestSourcePath)
                .filter { it.startsWith("backend/") == backendScope }
        }
        .distinct()
        .toList()
    val frontendTests = relatedTestPaths.filterNot { it.startsWith("backend/") }.take(3)
    val backendTests = relatedTestPaths.filter { it.startsWith("backend/") }.take(3)
    return (frontendTests + backendTests + scopedPaths.filterNot(::isTestSourcePath) + scopedPaths.filter(::isTestSourcePath))
        .take(MAX_ANALYSIS_CONTEXT_PATHS)
        .toSet()
}

internal fun compileRepositoryAnalysisCandidate(
    candidate: RepositoryAnalysisCandidate,
    context: CodingRepositoryContext,
    acceptedScope: List<String>,
    selectors: List<RepositoryEvidenceSelector>,
    acceptanceCriteria: List<String>,
    verificationCommands: List<String>,
): RepositoryAnalysisPlanContent {
    val observedPaths = context.files.mapTo(hashSetOf()) { it.path }
    val authorizedPaths = requiredRepositoryEvidencePaths(selectors, context).toSet().ifEmpty { observedPaths }
    val candidateSourcePaths = candidate.sourcePaths
        .filter { it in authorizedPaths }
        .distinct()
    val productionPaths = candidateSourcePaths.filterNot(::isTestSourcePath)
    val candidateTestPaths = candidateSourcePaths.filter(::isTestSourcePath)
    val requiredTestPath = candidateTestPaths.firstOrNull()
    val requiredTestOwner = requiredTestPath?.let { repositoryTestOwnerPath(it, context) }
    val sourcePaths = when {
        requiredTestPath != null && requiredTestOwner != null &&
            requiredTestOwner in authorizedPaths -> listOf(requiredTestOwner, requiredTestPath)
        productionPaths.isNotEmpty() && candidateTestPaths.isEmpty() -> productionPaths.take(1)
        else -> candidateSourcePaths.filterNot(::isTestSourcePath).take(1)
    }.take(MAX_SOURCE_OPERATIONS_PER_PLAN)
    val operations = sourcePaths.mapIndexed { index, path ->
        val file = context.files.firstOrNull { it.path == path }
        val action = if (path in observedPaths) PLAN_OPERATION_MODIFY else PLAN_OPERATION_CREATE
        ExecutionPlanOperation(
            order = index + 1,
            action = action,
            path = path,
            symbol = file?.matchedDeclarations?.firstOrNull() ?: path.substringAfterLast('/').substringBeforeLast('.'),
            instruction = if (action == PLAN_OPERATION_CREATE) {
                "Create the admitted implementation in the owning package."
            } else {
                "Extend the existing owning implementation with the admitted behavior."
            },
            acceptanceCriteria = acceptanceCriteria,
            dependsOnOrders = if (isTestSourcePath(path)) {
                listOfNotNull(sourcePaths.indexOf(requiredTestOwner).takeIf { it >= 0 }?.plus(1))
            } else emptyList(),
        )
    }.toMutableList()
    val verificationStart = operations.size + 1
    verificationCommands.forEachIndexed { index, command ->
        operations += ExecutionPlanOperation(
            order = verificationStart + index,
            action = PLAN_OPERATION_VERIFY,
            path = ".",
            symbol = ".",
            instruction = "Run the admitted verification command: $command",
            acceptanceCriteria = acceptanceCriteria,
        )
    }
    return RepositoryAnalysisPlanContent(
        disposition = candidate.disposition,
        summary = candidate.summary,
        evidence = candidate.evidence,
        reuse = candidate.reuse,
        preservedInvariants = candidate.preservedInvariants,
        nonGoals = candidate.nonGoals,
        scopeCoverage = acceptedScope.map { scope -> ExecutionPlanScopeCoverage(scope, sourcePaths) },
        operations = operations,
        verificationCommands = verificationCommands,
        unresolvedQuestions = candidate.unresolvedQuestions,
    )
}

private fun repositoryTestOwnerPath(testPath: String, context: CodingRepositoryContext): String? {
    val testName = testPath.substringAfterLast('/').substringBeforeLast('.')
        .removeSuffix("Test").lowercase()
    return context.files.firstOrNull { file ->
        !isTestSourcePath(file.path) &&
            file.path.substringAfterLast('/').substringBeforeLast('.').lowercase() == testName
    }?.path
}

internal fun repositoryAnalysisGenerationWithinBudget(
    generation: ModelGeneration,
    inputBudgetTokens: Int,
    outputBudgetTokens: Int,
): Boolean = generation.promptTokens <= inputBudgetTokens && generation.completionTokens <= outputBudgetTokens

internal fun repositoryAnalysisDecodeDiagnostic(generation: ModelGeneration?, error: Throwable?): String = when {
    generation == null -> "The analysis model output exceeded the admitted token budget."
    error == null -> "The analysis model did not return valid strict JSON."
    else -> "The analysis model did not return valid strict JSON: ${error.message.orEmpty().replace(Regex("\\s+"), " ").take(512)}"
}

internal fun repositoryAnalysisIdentityDiagnostic(
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): String? {
    if (output.disposition !in VALID_ANALYSIS_DISPOSITIONS || output.summary.isBlank() || output.evidence.isEmpty()) {
        return "Analysis identity is incomplete."
    }
    return repositoryEvidenceDiagnostic(context, output)
}

private fun RepositoryExecutionPlan.coversAcceptedScope(run: WorkflowRunView): Boolean {
    run.workDefinition?.takeIf { it.definition.greenfieldDelivery != null }?.let { return matchesGreenfieldDelivery(it) }
    return repositoryScopeCoverageDiagnostic(run.workDefinition?.definition?.scope.orEmpty(), content) == null
}

internal fun repositoryPlanRequiresRevision(
    currentPlan: RepositoryExecutionPlan,
    codingAttempts: List<CodingWorkerAttempt>,
): Boolean = repositoryPlanRevisionDiagnostic(currentPlan, codingAttempts)
    ?.let(::codingPlanRequiresAnalysisRevision)
    ?: false

private fun codingPlanRequiresAnalysisRevision(diagnostic: String): Boolean =
    !diagnostic.startsWith(CODING_ENVELOPE_BUDGET_DIAGNOSTIC)

internal fun completedCandidateRequiresSuccessor(
    currentPlan: RepositoryExecutionPlan,
    currentRevision: String,
    codingWorkerEvents: List<CodingWorkerEvent>,
): Boolean = codingWorkerExecutions(codingWorkerEvents).any { execution ->
    execution.claim.executionPlanId == currentPlan.planId &&
        execution.claim.executionPlanHash == currentPlan.hash &&
        execution.claim.workPackageId != null &&
        execution.result?.status == CODING_EXECUTION_COMPLETED &&
        execution.result?.revision == currentRevision
}

internal fun focusedCorrectionContextPaths(plan: RepositoryAnalysisPlanContent): List<String> {
    val uncoveredScopePaths = plan.scopeCoverage
        .filter { it.operationOrders.isEmpty() }
        .flatMap { it.evidencePaths }
        .distinct()
        .take(8)
    if (uncoveredScopePaths.isNotEmpty()) return uncoveredScopePaths
    return (
            plan.operations
                .filter { it.action != PLAN_OPERATION_VERIFY }
                .map { it.path } +
            plan.scopeCoverage.flatMap { it.evidencePaths }
        )
        .distinct()
        .take(8)
        .takeIf { it.isNotEmpty() }
        .orEmpty()
    }

internal fun focusedCorrectionContextPathsOrNull(plan: RepositoryAnalysisPlanContent): List<String>? =
    focusedCorrectionContextPaths(plan).takeIf { it.isNotEmpty() }

internal fun failedCandidateCorrectionPaths(
    baseRevision: String,
    codingWorkerEvents: List<CodingWorkerEvent>,
): Set<String> = failedCandidateExecution(baseRevision, codingWorkerEvents)?.result?.changedPaths.orEmpty().toSet()

internal fun failedCandidateVerificationDiagnostic(
    baseRevision: String,
    codingWorkerEvents: List<CodingWorkerEvent>,
): String? = failedCandidateExecution(baseRevision, codingWorkerEvents)
    ?.takeIf { failedCandidateExternalVerificationModule(baseRevision, codingWorkerEvents) == null }
    ?.result
    ?.diagnostic

internal fun failedCandidatePlanRequiresRevision(
    currentPlan: RepositoryExecutionPlan,
    codingWorkerEvents: List<CodingWorkerEvent>,
): Boolean = codingWorkerExecutions(codingWorkerEvents).any { execution ->
    execution.claim.executionPlanId == currentPlan.planId &&
        execution.claim.executionPlanHash == currentPlan.hash &&
        execution.failedRevision != null &&
        externalVerificationModule(execution) == null
}

private fun failedCandidateExecution(
    baseRevision: String,
    codingWorkerEvents: List<CodingWorkerEvent>,
) = codingWorkerExecutions(codingWorkerEvents).asReversed().firstOrNull { execution ->
    execution.failedRevision == baseRevision
}

private fun RepositoryExecutionPlan.adoptsExternalVerificationFailure(
    currentRevision: String?,
    codingWorkerEvents: List<CodingWorkerEvent>,
): Boolean {
    val failed = currentRevision?.let { failedCandidateExecution(it, codingWorkerEvents) }
        ?: codingWorkerExecutions(codingWorkerEvents).asReversed().firstOrNull {
            it.claim.runId == runId && it.result?.status == CODING_EXECUTION_FAILED
        }
        ?: return false
    val externalModule = externalVerificationModule(failed) ?: return false
    return content.operations.any { operation ->
        operation.action != PLAN_OPERATION_VERIFY && operation.path.substringBefore('/', missingDelimiterValue = "") == externalModule
    }
}

private fun failedCandidateExternalVerificationModule(
    baseRevision: String,
    codingWorkerEvents: List<CodingWorkerEvent>,
): String? = failedCandidateExecution(baseRevision, codingWorkerEvents)?.let(::externalVerificationModule)

private fun externalVerificationModule(execution: CodingWorkerExecutionView): String? {
    val candidateModules = execution.result?.changedPaths.orEmpty()
        .mapNotNull { it.substringBefore('/', missingDelimiterValue = "").takeIf(String::isNotBlank) }
        .toSet()
    return REPOSITORY_GRADLE_TASK_MODULE.findAll(execution.result?.diagnostic.orEmpty())
        .map { it.groupValues[1] }
        .firstOrNull { it !in candidateModules }
}

internal fun failedCandidateCorrectionDiagnostic(
    requiredPaths: Set<String>,
    output: RepositoryAnalysisPlanContent,
): String? {
    val sourceOperationPaths = output.operations.asSequence()
        .filter { it.action != PLAN_OPERATION_VERIFY }
        .mapTo(hashSetOf()) { it.path }
    val missingPaths = (requiredPaths - sourceOperationPaths).sorted()
    return missingPaths.takeIf { it.isNotEmpty() }?.let {
        "A verification-failed candidate requires corrective source operations for every changed path: ${it.joinToString(", ")}."
    }
}

private fun repositoryPlanRevisionDiagnostic(
    currentPlan: RepositoryExecutionPlan,
    codingAttempts: List<CodingWorkerAttempt>,
): String? = codingAttempts.lastOrNull {
    it.runId == currentPlan.runId &&
        it.executionPlanId == currentPlan.planId &&
        it.executionPlanHash == currentPlan.hash
}?.takeIf { it.state == CODING_ATTEMPT_BLOCKED }?.diagnostic

private fun RepositoryExecutionPlan.coversAcceptedScope(
    run: WorkflowRunView,
    context: CodingRepositoryContext,
    complianceContext: CodingRepositoryContext = context,
): Boolean {
    val definition = run.workDefinition?.definition
    if (definition?.greenfieldDelivery != null) return coversAcceptedScope(run)
    val scope = definition?.scope.orEmpty()
    return coversAcceptedScope(run) && repositoryUniversalScopeCoverageDiagnostic(
        scope,
        compileScopePathEvidenceSelectors(scope, definition?.repositoryEvidenceSelectors.orEmpty()),
        context,
        content,
    ) == null && repositoryImplementationOwnerDiagnostic(
        context,
        content,
    ) == null && repositoryForbiddenLiteralComplianceDiagnostic(
        definition?.acceptanceCriteria?.map { it.description }.orEmpty(),
        complianceContext,
        content,
    ) == null
}

internal fun repositoryScopeCoverageDiagnostic(
    acceptedScope: List<String>,
    output: RepositoryAnalysisPlanContent,
): String? {
    repositoryScopeIdentityDiagnostic(acceptedScope, output)?.let { return it }
    val evidencePaths = output.evidence.mapTo(hashSetOf()) { it.path }
    val operations = output.operations.associateBy { it.order }
    val sourceOperationPaths = output.operations.filter { it.action != PLAN_OPERATION_VERIFY }.mapTo(hashSetOf()) { it.path }
    output.scopeCoverage.forEachIndexed { index, coverage ->
        if (coverage.evidencePaths.isEmpty() || coverage.evidencePaths.any { it !in evidencePaths && it !in sourceOperationPaths }) {
            return "Scope coverage ${index + 1} does not cite pinned evidence or a concrete source operation."
        }
        if (coverage.operationOrders.any { it !in operations }) {
            return "Scope coverage ${index + 1} references an unavailable operation."
        }
        if (!requiresSourceOperation(coverage.scope) && coverage.compliantEvidencePaths.isNotEmpty()) {
            return "Scope coverage ${index + 1} uses compliant evidence classification for evidence-only scope."
        }
        if (requiresSourceOperation(coverage.scope)) {
            val linkedSourceOperations = coverage.operationOrders.asSequence()
                .mapNotNull(operations::get)
                .filter { it.action != PLAN_OPERATION_VERIFY }
                .toList()
            val linkedSourcePaths = linkedSourceOperations.asSequence()
                .mapTo(hashSetOf()) { it.path }
            if (requiresImplementationSource(coverage.scope) && linkedSourceOperations.none {
                    it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) && !isTestSourcePath(it.path)
                }) {
                return "Scope coverage ${index + 1} requires a linked CREATE or MODIFY operation for concrete non-test implementation source."
            }
            val unpinnedCompliantPaths = coverage.compliantEvidencePaths.filter { it !in evidencePaths }.distinct().sorted()
            if (unpinnedCompliantPaths.isNotEmpty()) {
                return "Scope coverage ${index + 1} marks paths compliant without pinned evidence: " +
                    "${unpinnedCompliantPaths.joinToString(", ")}."
            }
            val conflictingPaths = coverage.compliantEvidencePaths.filter { it in sourceOperationPaths }.distinct().sorted()
            if (conflictingPaths.isNotEmpty()) {
                return "Scope coverage ${index + 1} marks source-operation paths as already compliant: " +
                    "${conflictingPaths.joinToString(", ")}."
            }
            val requiredTestPaths = coverage.evidencePaths.filter(::isTestSourcePath).distinct().sorted()
            val changedTestPaths = linkedSourceOperations.asSequence()
                .filter { it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) && isTestSourcePath(it.path) }
                .mapTo(hashSetOf()) { it.path }
            val regressionSatisfied = if (requiredTestPaths.isEmpty()) changedTestPaths.isNotEmpty()
            else requiredTestPaths.any { it in changedTestPaths }
            if (requiresTestSource(coverage.scope) && !regressionSatisfied) {
                val availableTestOperations = output.operations.filter {
                    it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) && isTestSourcePath(it.path)
                }
                if (requiredTestPaths.isEmpty() && availableTestOperations.isNotEmpty()) {
                    return unlinkedTestSourceOperationDiagnostic(index, availableTestOperations)
                }
                return testSourceOperationDiagnostic(index, requiredTestPaths)
            }
            val unsatisfiedPaths = coverage.evidencePaths
                .filter { it !in linkedSourcePaths && it !in coverage.compliantEvidencePaths }
                .distinct()
                .sorted()
            if (unsatisfiedPaths.isNotEmpty()) {
                val linked = linkedSourcePaths.sorted().joinToString(", ").ifBlank { "<none>" }
                return "Scope coverage ${index + 1} cites paths without source operations or explicit compliant evidence: " +
                    "${unsatisfiedPaths.joinToString(", ")}. Linked source operation paths: $linked."
            }
        }
    }
    return null
}

internal fun repositoryForbiddenLiteralComplianceDiagnostic(
    acceptanceCriteria: List<String>,
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): String? {
    val forbiddenLiterals = forbiddenComplianceLiterals(acceptanceCriteria)
    if (forbiddenLiterals.isEmpty()) return null
    val files = context.files.associateBy { it.path }
    val mutationPaths = output.operations
        .filter { it.action != PLAN_OPERATION_VERIFY }
        .map { it.path }
        .toSet()
    val scopedPaths = output.scopeCoverage.flatMap { it.evidencePaths }.toSet()
    files.filterKeys { it in scopedPaths }.forEach { (path, file) ->
        forbiddenLiterals.forEach { literal ->
            val count = lexicalEvidenceCount(file.content, literal)
            if (count > 0 && path !in mutationPaths) {
                val selectedPaths = mutationPaths.sorted().joinToString(", ").ifBlank { "<none>" }
                return "Pinned evidence contains forbidden literal $literal $count time${if (count == 1) "" else "s"} in $path, " +
                    "so the execution plan must include a source mutation on that exact path. " +
                    "Currently selected source mutation paths: $selectedPaths. " +
                    "If the source-operation budget is full, replace a selected mutation rather than omitting $path."
            }
        }
    }
    output.scopeCoverage.forEach { coverage ->
        coverage.compliantEvidencePaths.forEach { path ->
            val content = files[path]?.content ?: return "Scope '${coverage.scope}' marks $path compliant, but pinned evidence is unavailable."
            forbiddenLiterals.forEach { literal ->
                val count = lexicalEvidenceCount(content, literal)
                if (count > 0) {
                    return "Scope '${coverage.scope}' marks $path compliant, but pinned evidence contains forbidden literal " +
                        "$literal $count time${if (count == 1) "" else "s"}."
                }
            }
        }
    }
    return null
}

private fun forbiddenComplianceLiterals(acceptanceCriteria: List<String>): List<String> = acceptanceCriteria.flatMap { criterion ->
    FORBIDDEN_CONTAINS_LITERAL.findAll(criterion).map { it.groupValues[1] }.toList()
}.distinct()

internal fun repositoryForbiddenLiteralFacts(
    acceptanceCriteria: List<String>,
    context: CodingRepositoryContext,
): List<RepositoryForbiddenLiteralFact> = context.files.flatMap { file ->
    forbiddenComplianceLiterals(acceptanceCriteria).map { literal ->
        RepositoryForbiddenLiteralFact(file.path, literal, lexicalEvidenceCount(file.content, literal))
    }
}

internal fun repositoryArchitectEscalationEvidenceDiagnostic(
    facts: List<RepositoryForbiddenLiteralFact>,
    context: CodingRepositoryContext,
    compliantEvidencePaths: List<String>,
    unresolvedQuestions: List<String>,
): String? {
    facts.firstNotNullOfOrNull { fact ->
        if (fact.count != 0) return@firstNotNullOfOrNull null
        val basename = fact.path.substringAfterLast('/')
        val unsupported = unresolvedQuestions.firstOrNull { question ->
            (question.contains(fact.path, ignoreCase = true) || question.contains(basename, ignoreCase = true)) &&
                question.contains(fact.literal, ignoreCase = true) &&
                question.contains(Regex("\\bcontains?\\b", RegexOption.IGNORE_CASE))
        } ?: return@firstNotNullOfOrNull null
        "Architect escalation contradicts pinned evidence: ${fact.path} contains ${fact.literal} 0 times, but unresolvedQuestions claims: $unsupported"
    }?.let { return it }
    facts.firstNotNullOfOrNull { fact ->
        if (fact.count != 0) return@firstNotNullOfOrNull null
        val basename = fact.path.substringAfterLast('/')
        val unsupported = unresolvedQuestions.firstOrNull { question ->
            (question.contains(fact.path, ignoreCase = true) || question.contains(basename, ignoreCase = true)) &&
                question.contains("FontFamily.Default", ignoreCase = true) &&
                question.contains(Regex("\\b(?:lacks?|missing|omits?)\\b", RegexOption.IGNORE_CASE)) &&
                question.contains(Regex("\\b(?:modify|mutation)\\b", RegexOption.IGNORE_CASE))
        } ?: return@firstNotNullOfOrNull null
        "Architect escalation contradicts inherited platform-default typography on ${fact.path}: pinned evidence contains ${fact.literal} 0 times, so an explicit FontFamily.Default declaration is not required. Claim: $unsupported"
    }?.let { return it }
    context.files.firstNotNullOfOrNull { file ->
        val basename = file.path.substringAfterLast('/')
        val unsupported = unresolvedQuestions.firstOrNull { question ->
            (question.contains(file.path, ignoreCase = true) || question.contains(basename, ignoreCase = true)) &&
                question.contains(Regex("\\b(?:lacks?|missing|omits?)\\b", RegexOption.IGNORE_CASE)) &&
                Regex("FontFamily\\.[A-Za-z]+", RegexOption.IGNORE_CASE).find(question)?.value?.let { literal ->
                    lexicalEvidenceCount(file.content, literal) > 0
                } == true
        } ?: return@firstNotNullOfOrNull null
        "Architect escalation contradicts pinned source evidence for ${file.path}: $unsupported"
    }?.let { return it }
    return compliantEvidencePaths.distinct().firstNotNullOfOrNull { path ->
        val basename = path.substringAfterLast('/')
        val unsupported = unresolvedQuestions.firstOrNull { question ->
            (question.contains(path, ignoreCase = true) || question.contains(basename, ignoreCase = true)) &&
                question.contains(Regex("\\b(?:modify|mutation)\\b", RegexOption.IGNORE_CASE)) &&
                question.contains(Regex("\\b(?:require|required|requires|needed)\\b", RegexOption.IGNORE_CASE))
        } ?: return@firstNotNullOfOrNull null
        "Architect escalation contradicts compliant pinned evidence for $path: $unsupported"
    }
}

internal fun repositoryMissingImplementationEscalationDiagnostic(unresolvedQuestions: List<String>): String? {
    val unsupported = unresolvedQuestions.firstOrNull { question ->
        question.contains(Regex("\\b(?:missing|absent|no)\\b", RegexOption.IGNORE_CASE)) &&
            question.contains(Regex("\\b(?:concrete\\s+)?(?:source\\s+)?files?\\b", RegexOption.IGNORE_CASE)) &&
            question.contains(Regex("\\bimplement(?:s|ed|ation|ing)?\\b", RegexOption.IGNORE_CASE))
    } ?: return null
    return "Architect escalation treats required new implementation as missing evidence; emit grounded CREATE operations instead: $unsupported"
}

internal fun compileResolvedCreateQuestions(output: RepositoryAnalysisPlanContent): RepositoryAnalysisPlanContent {
    val createAuthorities = output.operations.filter { it.action == PLAN_OPERATION_CREATE }.map { operation ->
        canonicalAuthorityText("${operation.path} ${operation.instruction}").lowercase()
    }
    if (createAuthorities.isEmpty()) return output
    val unresolved = output.unresolvedQuestions.filterNot { question ->
        repositoryMissingImplementationEscalationDiagnostic(listOf(question)) != null &&
            authorityTerms(question).any { term -> createAuthorities.any { term in it } }
    }
    return output.copy(unresolvedQuestions = unresolved)
}

internal fun compileResolvedTestQuestions(output: RepositoryAnalysisPlanContent): RepositoryAnalysisPlanContent {
    val mutatedTests = output.operations.asSequence()
        .filter { it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) && isTestSourcePath(it.path) }
        .map { it.path.substringAfterLast('/').substringBeforeLast('.') }
        .toSet()
    if (mutatedTests.isEmpty()) return output
    return output.copy(unresolvedQuestions = output.unresolvedQuestions.filterNot { question ->
        question.contains(Regex("\\b(?:need|needs|extension|extend|modify|modification)\\b", RegexOption.IGNORE_CASE)) &&
            mutatedTests.any { test -> question.contains(Regex("\\b${Regex.escape(test)}\\b")) }
    })
}

private fun authorityTerms(value: String): Set<String> = Regex("[A-Za-z][A-Za-z-]{7,}")
    .findAll(value)
    .map { canonicalAuthorityText(it.value).lowercase() }
    .filterNot { it in GENERIC_MISSING_IMPLEMENTATION_TERMS }
    .toSet()

private val GENERIC_MISSING_IMPLEMENTATION_TERMS = setOf(
    "concrete", "backend", "source", "implementing", "implementation", "missing", "created", "codebase",
)

internal fun repositoryRequiredTestEscalationDiagnostic(
    acceptedScope: List<String>,
    unresolvedQuestions: List<String>,
): String? {
    if (acceptedScope.none(::requiresTestSource)) return null
    val unsupported = unresolvedQuestions.firstOrNull { question ->
        (question.contains(Regex("\\b(?:test|tests|regression)\\b", RegexOption.IGNORE_CASE)) ||
            question.contains(Regex("Test\\.[A-Za-z0-9]+", RegexOption.IGNORE_CASE))) &&
            question.contains(Regex("\\b(?:sufficient|require(?:s|d)?|need(?:s|ed)?)\\b", RegexOption.IGNORE_CASE)) &&
            question.contains(Regex("\\bmodif(?:y|ied|ication)\\b", RegexOption.IGNORE_CASE))
    } ?: return null
    return "Architect escalation asks whether accepted regression scope requires a test mutation; emit the required linked CREATE or MODIFY operation instead: $unsupported"
}

internal fun repositorySourceOperationBudgetDiagnostic(output: RepositoryAnalysisPlanContent): String? {
    val sourceOperations = output.operations.count { it.action != PLAN_OPERATION_VERIFY }
    return if (sourceOperations > MAX_SOURCE_OPERATIONS_PER_PLAN) {
        "Execution plan has $sourceOperations source operations; at most $MAX_SOURCE_OPERATIONS_PER_PLAN are allowed for this bounded coding slice. " +
            "Classify unchanged pinned paths as compliant evidence and defer additional mutations to a successor plan."
    } else null
}

internal fun compileRepositoryVerificationAuthority(
    requiredCommands: List<String>,
    output: RepositoryAnalysisPlanContent,
): RepositoryAnalysisPlanContent = output.copy(verificationCommands = requiredCommands)

private fun lexicalEvidenceCount(content: String, literal: String): Int {
    val summary = content.substringBefore(']')
    val terminalToken = literal.lowercase().split(Regex("[^a-z0-9_]+")).last()
    val summarized = sequenceOf(literal, terminalToken).mapNotNull { token ->
        Regex("(?:^|[,: ]+)${Regex.escape(token)}=(\\d+)", RegexOption.IGNORE_CASE)
            .find(summary)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()
    }.firstOrNull()
    return summarized ?: Regex(Regex.escape(literal), RegexOption.IGNORE_CASE).findAll(content).count()
}

internal fun repositoryScopeAuthorityDiagnostic(
    acceptedScope: List<String>,
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): String? = repositoryScopeIdentityDiagnostic(acceptedScope, output)
    ?: repositoryRequiredScopeEvidencePathsDiagnostic(acceptedScope, selectors, context, output)
    ?: repositoryUniversalScopeCoverageDiagnostic(acceptedScope, selectors, context, output)
    ?: repositoryScopeCoverageDiagnostic(acceptedScope, output)

internal fun repositoryScopeIdentityDiagnostic(
    acceptedScope: List<String>,
    output: RepositoryAnalysisPlanContent,
): String? {
    val required = acceptedScope.associateBy(::canonicalAuthorityText)
    if (required.isEmpty()) return "The workflow has no accepted implementation scope to compile."
    if (required.size != acceptedScope.size) return "The workflow has ambiguous accepted implementation scope."
    val scopeCounts = output.scopeCoverage.groupingBy { canonicalAuthorityText(it.scope) }.eachCount()
    val missing = required.filterKeys { scopeCounts[it] == null }.values
    val duplicated = required.filterKeys { (scopeCounts[it] ?: 0) > 1 }.values
    val unexpected = output.scopeCoverage.map { it.scope }.filter { canonicalAuthorityText(it) !in required }
    if (missing.isNotEmpty() || duplicated.isNotEmpty() || unexpected.isNotEmpty()) {
        return buildString {
            append("Execution plan scope coverage must map every accepted scope clause exactly once.")
            if (missing.isNotEmpty()) append(" Missing: ").append(missing.joinToString(" | "))
            if (duplicated.isNotEmpty()) append(" Duplicated: ").append(duplicated.joinToString(" | "))
            if (unexpected.isNotEmpty()) append(" Unexpected: ").append(unexpected.joinToString(" | "))
        }
    }
    return null
}

internal fun repositoryUniversalScopeCoverageDiagnostic(
    acceptedScope: List<String>,
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): String? {
    val requiredPaths = requiredRepositoryEvidencePaths(selectors, context).toSortedSet()
    if (requiredPaths.isEmpty()) return null
    val citedPaths = output.evidence.mapTo(hashSetOf()) { it.path }
    val missingEvidence = requiredPaths - citedPaths
    val sourceOperationPaths = output.operations.asSequence()
        .filter { it.action != PLAN_OPERATION_VERIFY }
        .mapTo(hashSetOf()) { it.path }
    val changedTestPaths = output.operations.asSequence()
        .filter { it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) && isTestSourcePath(it.path) }
        .mapTo(hashSetOf()) { it.path }
    val compliantEvidencePaths = output.scopeCoverage.flatMapTo(hashSetOf()) { it.compliantEvidencePaths }
    val sourceScopedPaths = output.scopeCoverage.asSequence()
        .filter { requiresSourceOperation(it.scope) }
        .flatMap { it.evidencePaths.asSequence() }
        .toSet()
    val evidenceOnlyPaths = output.scopeCoverage.asSequence()
        .filterNot { requiresSourceOperation(it.scope) }
        .flatMap { it.evidencePaths.asSequence() }
        .filter { it in citedPaths && it !in sourceScopedPaths }
        .toSet()
    val unsatisfiedPaths = requiredPaths - sourceOperationPaths - compliantEvidencePaths - evidenceOnlyPaths
    acceptedScope.forEachIndexed { index, scope ->
        if (!requiresTestSource(scope)) return@forEachIndexed
        val coverage = output.scopeCoverage[index]
        val requiredTestPaths = requiredRepositoryScopeEvidencePathGroupIds(acceptedScope, selectors)[index]
            .flatMap { requiredRepositoryPathsBySelector(selectors, context)[it].orEmpty() }
            .filter(::isTestSourcePath)
            .distinct()
            .sorted()
        val linkedChangedTestPaths = output.operations.asSequence()
            .filter { it.order in coverage.operationOrders }
            .filter { it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) && isTestSourcePath(it.path) }
            .mapTo(hashSetOf()) { it.path }
        val regressionSatisfied = if (requiredTestPaths.isEmpty()) linkedChangedTestPaths.isNotEmpty()
        else requiredTestPaths.any { it in changedTestPaths }
        if (!regressionSatisfied) return testSourceOperationDiagnostic(index, requiredTestPaths)
    }
    val diagnostics = listOfNotNull(
        missingEvidence.takeIf { it.isNotEmpty() }?.let {
            "Required repository paths omit evidence: ${it.joinToString(", ")}."
        },
        unsatisfiedPaths.takeIf { it.isNotEmpty() }?.let {
            "Required repository paths omit source operations or explicit compliant evidence: ${it.joinToString(", ")}."
        },
    )
    return diagnostics.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

private fun testSourceOperationDiagnostic(scopeIndex: Int, requiredTestPaths: List<String>): String {
    if (requiredTestPaths.isEmpty()) {
        return "Scope coverage ${scopeIndex + 1} requires a linked CREATE or MODIFY operation for a concrete test source path. " +
            "Add the test operation order to this scope coverage row; VERIFY and compliant evidence cannot satisfy regression scope."
    }
    val paths = requiredTestPaths.joinToString(", ").ifBlank { "<none selected>" }
    return "Scope coverage ${scopeIndex + 1} requires a CREATE or MODIFY operation for its pinned test source path: $paths. " +
        "DELETE and compliant evidence cannot satisfy regression scope."
}

private fun unlinkedTestSourceOperationDiagnostic(
    scopeIndex: Int,
    operations: List<ExecutionPlanOperation>,
): String = "Scope coverage ${scopeIndex + 1} must link an existing test mutation by adding its path to evidencePaths and its order to operationOrders: " +
    operations.joinToString(", ") { "order ${it.order} (${it.path})" } + "."

internal fun requiredRepositoryEvidencePaths(
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
): List<String> = requiredRepositoryPathsBySelector(selectors, context).values.flatten().distinct().sorted()

private fun requiredRepositoryEvidencePathGroups(
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
): List<RequiredEvidencePathGroup> = requiredRepositoryPathsBySelector(selectors, context)
    .map { (id, paths) -> RequiredEvidencePathGroup(id, paths) }

private fun requiredRepositoryScopeEvidencePathGroupIds(
    acceptedScope: List<String>,
    selectors: List<RepositoryEvidenceSelector>,
): List<List<String>> = acceptedScope.indices.map { scopeIndex ->
    selectors.filter { scopeIndex in it.scopeIndexes }.map { it.selectorId }
}

private fun requiredRepositoryPathsBySelector(
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
): Map<String, List<String>> {
    val files = context.files.map { file -> file.path to file.matchedEvidenceSelectorIds.toSet() }
    val direct = selectors.associate { selector ->
        selector.selectorId to files.filter { (_, selectorIds) -> selector.selectorId in selectorIds }.map { (path, _) -> path }
    }
    return selectors.associate { selector ->
        val paths = if (selector.selection == REPOSITORY_EVIDENCE_AFFINE_TEST) {
            val owners = direct[selector.affinitySelectorId].orEmpty()
            listOfNotNull(direct[selector.selectorId].orEmpty().maxByOrNull { candidate ->
                owners.maxOfOrNull { owner -> commonPathPrefixLength(candidate, owner) } ?: 0
            })
        } else {
            direct[selector.selectorId].orEmpty()
        }
        selector.selectorId to paths.distinct().sorted()
    }
}

internal fun repositoryEvidenceSelectionDiagnostic(
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
): String? {
    val selected = requiredRepositoryPathsBySelector(selectors, context)
    val unmatched = selectors.filter { selected[it.selectorId].isNullOrEmpty() }.map { it.selectorId }
    return unmatched.takeIf { it.isNotEmpty() }?.let {
        "Repository evidence selectors matched no required paths: ${it.joinToString(", ")}."
    }
}

internal fun repositoryRequiredScopeEvidencePathsDiagnostic(
    acceptedScope: List<String>,
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): String? {
    val groups = requiredRepositoryEvidencePathGroups(selectors, context).associate { it.id to it.paths }
    val groupIds = requiredRepositoryScopeEvidencePathGroupIds(acceptedScope, selectors)
    if (selectors.isEmpty()) return null
    val actual = output.scopeCoverage.associateBy { canonicalAuthorityText(it.scope) }
    val mismatches = acceptedScope.mapIndexedNotNull { index, scope ->
        val coverage = actual[canonicalAuthorityText(scope)] ?: return@mapIndexedNotNull null
        val requiredPaths = groupIds[index].flatMap { groups[it].orEmpty() }.toSet()
        if (coverage.evidencePaths.toSet() != requiredPaths.toSet()) {
            val expected = requiredPaths.sorted().joinToString(", ").ifBlank { "<none>" }
            val supplied = coverage.evidencePaths.distinct().sorted().joinToString(", ").ifBlank { "<none>" }
            "Scope coverage ${index + 1} paths differ from deterministic scope authority. Expected: $expected. Actual: $supplied."
        } else null
    }
    return mismatches.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

internal fun compileRepositoryScopeAuthority(
    acceptedScope: List<String>,
    selectors: List<RepositoryEvidenceSelector>,
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): RepositoryAnalysisPlanContent {
    if (selectors.isEmpty() || acceptedScope.isEmpty()) return output
    val pathsBySelector = requiredRepositoryPathsBySelector(selectors, context)
    val selectorIdsByScope = requiredRepositoryScopeEvidencePathGroupIds(acceptedScope, selectors)
    val coverageByScope = output.scopeCoverage.associateBy { canonicalAuthorityText(it.scope) }
    val requiredPaths = requiredRepositoryEvidencePaths(selectors, context).toSet()
    fun scopeSelectedPaths(index: Int, scope: String): List<String> {
        val selected = selectorIdsByScope[index]
            .flatMap { pathsBySelector[it].orEmpty() }
            .distinct()
        val backendScope = scope.contains("backend", ignoreCase = true)
        val domainSelected = selected.filter { path -> path.startsWith("backend/") == backendScope }
        if (domainSelected.any(::isTestSourcePath) || !requiresTestSource(scope) ||
            (!scope.contains("implement", ignoreCase = true) && !scope.contains("update", ignoreCase = true))) {
            return selected
        }
        val authoritative = requiredPaths.filter { path ->
            isTestSourcePath(path) &&
                (path.startsWith("backend/") == backendScope)
        }
        val available = context.files.map { it.path }.filter { path ->
            isTestSourcePath(path) && (path.startsWith("backend/") == backendScope)
        }
        val scopeTerms = scope.lowercase().split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 5 }
        val recoveredTests = (authoritative.ifEmpty { available }).sortedWith(compareByDescending<String> { path ->
            scopeTerms.count { term -> path.lowercase().contains(term) }
        }.thenBy { it }).take(3)
        return (selected + recoveredTests).distinct()
    }
    val selectedTestPaths = acceptedScope.indices.asSequence()
        .filter { requiresTestSource(acceptedScope[it]) }
        .flatMap { scopeSelectedPaths(it, acceptedScope[it]).asSequence() }
        .filter(::isTestSourcePath)
        .toSet()
    val evidencePaths = output.evidence.mapTo(hashSetOf()) { it.path }
    val sourceOperations = output.operations.filter {
        it.action != PLAN_OPERATION_VERIFY && (it.path in requiredPaths || it.path in evidencePaths)
    }
    val operationTemplate = sourceOperations.firstOrNull() ?: output.operations.firstOrNull()
    val synthesizedTestOperations = selectedTestPaths
        .filter { path -> sourceOperations.none { it.path == path && it.action in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY) } }
        .sorted()
        .take((MAX_SOURCE_OPERATIONS_PER_PLAN - sourceOperations.size).coerceAtLeast(0))
        .map { path ->
            requireNotNull(operationTemplate).copy(
                order = 0,
                action = PLAN_OPERATION_MODIFY,
                path = path,
                symbol = path.substringAfterLast('/').substringBeforeLast('.'),
                instruction = "Update the existing regression test to cover the admitted behavior.",
            )
        }
    val synthesizedImplementationOperations = acceptedScope.indices.asSequence()
        .filter { requiresImplementationSource(acceptedScope[it]) }
        .mapNotNull { index ->
            scopeSelectedPaths(index, acceptedScope[index])
                .firstOrNull { !isTestSourcePath(it) && sourceOperations.none { operation -> operation.path == it } }
        }
        .distinct()
        .take((MAX_SOURCE_OPERATIONS_PER_PLAN - sourceOperations.size - synthesizedTestOperations.size).coerceAtLeast(0))
        .map { path ->
            requireNotNull(operationTemplate).copy(
                order = 0,
                action = PLAN_OPERATION_MODIFY,
                path = path,
                symbol = path.substringAfterLast('/').substringBeforeLast('.'),
                instruction = "Extend the existing implementation with the admitted behavior.",
            )
        }
    val evidenceByPath = output.evidence.associateBy { it.path }.toMutableMap()
    context.files
        .filter { it.path in requiredPaths && it.path !in evidenceByPath }
        .forEach { file ->
            evidenceByPath[file.path] = RepositoryEvidenceCitation(
                path = file.path,
                symbol = file.matchedDeclarations.firstOrNull(),
                observation = "Pinned repository context contains the selected source bytes.",
                contentHash = file.contentHash,
            )
        }
    val operationsToCompile = (
            sourceOperations +
            synthesizedTestOperations +
            synthesizedImplementationOperations +
            output.operations.filter { it.action == PLAN_OPERATION_VERIFY }
        )
    val orderMap = operationsToCompile.mapIndexed { index, operation -> operation.order to index + 1 }.toMap()
    val compiledOperations = operationsToCompile.mapIndexed { index, operation ->
        operation.copy(
            order = index + 1,
            dependsOnOrders = operation.dependsOnOrders.mapNotNull(orderMap::get).distinct().filter { it < index + 1 },
        )
    }
    val verificationOrderMap = output.operations.filter { it.action == PLAN_OPERATION_VERIFY }
        .zip(compiledOperations.filter { it.action == PLAN_OPERATION_VERIFY })
        .associate { (original, compiled) -> original.order to compiled.order }
    return output.copy(
        evidence = evidenceByPath.values.toList(),
        operations = compiledOperations,
        scopeCoverage = acceptedScope.mapIndexed { index, scope ->
            val coverage = coverageByScope[canonicalAuthorityText(scope)]
                ?: ExecutionPlanScopeCoverage(scope = scope, evidencePaths = emptyList())
            val selectedEvidencePaths = scopeSelectedPaths(index, scope)
                .ifEmpty { coverage.evidencePaths }
                .sorted()
            val evidencePaths = selectedEvidencePaths
            val sourceOperationOrders = compiledOperations.asSequence()
                .filter { operation ->
                    operation.action != PLAN_OPERATION_VERIFY &&
                        operation.path in selectedEvidencePaths
                }
                .map { it.order }
            val sourceOperationPaths = compiledOperations.asSequence()
                .filter { it.action != PLAN_OPERATION_VERIFY }
                .mapTo(hashSetOf()) { it.path }
            val verificationOperationOrders = if (!requiresSourceOperation(scope) || canonicalAuthorityText(scope) !in coverageByScope) {
                compiledOperations.asSequence()
                    .filter { it.action == PLAN_OPERATION_VERIFY }
                    .map { it.order }
            } else {
                coverage.operationOrders.asSequence()
                    .mapNotNull(verificationOrderMap::get)
            }
            coverage.copy(
                scope = scope,
                evidencePaths = evidencePaths,
                operationOrders = (sourceOperationOrders + verificationOperationOrders).distinct().sorted().toList(),
                compliantEvidencePaths = if (requiresSourceOperation(scope)) {
                    evidencePaths.filter { it !in sourceOperationPaths }
                } else {
                    emptyList()
                },
            )
        },
    )
}

private fun commonPathPrefixLength(first: String, second: String): Int = first
    .replace('\\', '/')
    .split('/')
    .zip(second.replace('\\', '/').split('/'))
    .takeWhile { (left, right) -> left == right }
    .size

private val REPOSITORY_GRADLE_TASK_MODULE = Regex("(?m):([A-Za-z][A-Za-z0-9_-]*):[A-Za-z][A-Za-z0-9_-]*")
private val FORBIDDEN_CONTAINS_LITERAL = Regex(
    "\\bnone\\b[^.]*?\\bcontains\\s+([A-Za-z_][A-Za-z0-9_.]*)",
    RegexOption.IGNORE_CASE,
)

internal val MAX_SOURCE_OPERATIONS_PER_PLAN = com.orchard.backend.vector.ModelOutputContract.REPOSITORY_ANALYSIS_CANDIDATE.arrayLimits.getValue("sourcePaths")
private const val MAX_ANALYSIS_CONTEXT_PATHS = 24
private const val ANALYSIS_TICK_TIMEOUT_MILLIS = 900_000L
private const val MAX_AUTOMATIC_ANALYSIS_CORRECTIONS = 3
private const val CODING_ENVELOPE_BUDGET_DIAGNOSTIC = "Coding envelope exceeds the model input budget."
private const val AUTOMATIC_ANALYSIS_CORRECTION_DIAGNOSTIC = "Repository analysis retries automatically after deterministic contract rejection."

private fun canonicalAuthorityText(value: String): String = value
    .replace(Regex("[\\u2010-\\u2015\\u2212]"), "-")
    .replace('\u00a0', ' ')
    .replace(",", "")
    .trim()
    .replace(Regex("\\s+"), " ")
    .removeSuffix(".")

private fun requiresSourceOperation(scope: String): Boolean = canonicalAuthorityText(scope)
    .substringBefore(' ')
    .lowercase() !in setOf("inspect", "analyze", "audit")

private fun requiresTestSource(scope: String): Boolean {
    val normalized = canonicalAuthorityText(scope).lowercase()
    return "test" in normalized || "regression" in normalized
}

private fun requiresImplementationSource(scope: String): Boolean {
    val normalized = canonicalAuthorityText(scope).lowercase()
    return normalized.startsWith("backend ") || "compose desktop" in normalized || "integration" in normalized
}

private fun isTestSourcePath(path: String): Boolean {
    val normalized = path.replace('\\', '/').lowercase()
    return "/test/" in normalized || normalized.substringAfterLast('/').contains("test.")
}


private val VALID_ANALYSIS_DISPOSITIONS = setOf(
    DISPOSITION_ABSENT,
    DISPOSITION_SCAFFOLD_ONLY,
    DISPOSITION_PARTIALLY_IMPLEMENTED,
    DISPOSITION_IMPLEMENTED_DIFFERENT_FORM,
    DISPOSITION_IMPLEMENTED_NONCONFORMING,
    DISPOSITION_COMPLETE,
    DISPOSITION_CONFLICTING,
)

internal fun repositoryEvidenceDiagnostic(
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): String? {
    val files = context.files.associateBy { it.path }
    output.evidence.forEachIndexed { index, citation ->
        val file = files[citation.path]
            ?: return "Repository evidence citation ${index + 1} uses unavailable path ${citation.path}."
        if (file.contentHash != citation.contentHash) {
            return "Repository evidence citation ${index + 1} has the wrong content hash for ${citation.path} " +
                "(expected ${file.contentHash}; received ${Json.encodeToString(citation.contentHash.take(128))})."
        }
        if (citation.observation.isBlank()) return "Repository evidence citation ${index + 1} has no observation."
    }
    return null
}

internal fun repositoryOperationShapeDiagnostic(
    context: CodingRepositoryContext,
    output: RepositoryAnalysisPlanContent,
): String? {
    val observedPaths = context.files.mapTo(hashSetOf()) { it.path }
    val createdPaths = hashSetOf<String>()
    output.operations.forEach { operation ->
        if (operation.action !in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY, PLAN_OPERATION_DELETE, PLAN_OPERATION_VERIFY)) {
            return "Execution operation ${operation.order} uses unsupported action ${operation.action}."
        }
        if (operation.instruction.isBlank()) return "Execution operation ${operation.order} has no instruction."
        if (operation.acceptanceCriteria.isEmpty()) return "Execution operation ${operation.order} has no acceptance criteria."
        if (operation.action == PLAN_OPERATION_CREATE) {
            if (operation.path in observedPaths || !createdPaths.add(operation.path)) {
                return "Execution operation ${operation.order} cannot CREATE existing path ${operation.path}."
            }
        }
        if (operation.action in setOf(PLAN_OPERATION_MODIFY, PLAN_OPERATION_DELETE) && operation.path !in observedPaths) {
            return "Execution operation ${operation.order} cannot ${operation.action} unobserved path ${operation.path}."
        }
        if (operation.action == PLAN_OPERATION_VERIFY && operation.path != "." && operation.path !in observedPaths && operation.path !in createdPaths) {
            return "Execution operation ${operation.order} cannot VERIFY unavailable path ${operation.path}."
        }
    }
    return null
}

internal fun compactRepositoryContextToBudget(
    context: CodingRepositoryContext,
    inputBudgetTokens: Int,
    requiredPaths: Set<String> = emptySet(),
    contentCompactor: ((String, Int) -> String)? = null,
    tokenCounter: (String) -> Int = ::estimateRepositoryAnalysisTokens,
    fileContentCompactor: ((CodingContextFile, Int) -> String)? = null,
    contextAdequacy: (CodingRepositoryContext) -> Boolean = { true },
    onCandidate: ((String, CodingRepositoryContext, Boolean, Boolean) -> Unit)? = null,
    promptFor: (CodingRepositoryContext) -> String,
): CodingRepositoryContext? {
    if (context.files.isEmpty()) return null
    val availablePaths = context.files.mapTo(hashSetOf()) { it.path }
    if (!availablePaths.containsAll(requiredPaths)) return null
    val optionalFiles = context.files.filter { it.path !in requiredPaths }
    var declarationLimit = context.files.maxOfOrNull { it.matchedDeclarations.size } ?: 0
    var contentByteLimit: Int? = null
    if (requiredPaths.isNotEmpty()) {
        val requiredWithNoDeclarations = compactRepositoryContext(
            context,
            requiredPaths,
            optionalFiles = emptyList(),
            declarationLimit = 0,
        )
        if (tokenCounter(promptFor(requiredWithNoDeclarations)) > inputBudgetTokens) {
            if (contentCompactor == null && fileContentCompactor == null) return null
            var lowerContentBytes = 1
            var upperContentBytes = context.files.filter { it.path in requiredPaths }
                .maxOf { it.content.encodeToByteArray().size }
            var fittedContentBytes: Int? = null
            while (lowerContentBytes <= upperContentBytes) {
                val candidateBytes = (lowerContentBytes + upperContentBytes) / 2
                val candidate = compactRepositoryContext(
                    context,
                    requiredPaths,
                    optionalFiles = emptyList(),
                    declarationLimit = 0,
                    contentByteLimit = candidateBytes,
                    contentCompactor = contentCompactor,
                    fileContentCompactor = fileContentCompactor,
                )
                val fits = tokenCounter(promptFor(candidate)) <= inputBudgetTokens
                val adequate = candidate.files.all { it.content.isNotEmpty() } && contextAdequacy(candidate)
                onCandidate?.invoke("required-source-compaction", candidate, fits, adequate)
                if (fits && adequate) {
                    fittedContentBytes = candidateBytes
                    lowerContentBytes = candidateBytes + 1
                } else if (fits) {
                    lowerContentBytes = candidateBytes + 1
                } else {
                    upperContentBytes = candidateBytes - 1
                }
            }
            contentByteLimit = fittedContentBytes ?: return null
        }
        var lowerDeclarations = 0
        var upperDeclarations = declarationLimit
        var fittedDeclarationLimit: Int? = null
        while (lowerDeclarations <= upperDeclarations) {
            val candidateLimit = (lowerDeclarations + upperDeclarations) / 2
            val candidate = compactRepositoryContext(
                context,
                requiredPaths,
                optionalFiles = emptyList(),
                declarationLimit = candidateLimit,
                contentByteLimit = contentByteLimit,
                contentCompactor = contentCompactor,
                fileContentCompactor = fileContentCompactor,
            )
            val fits = tokenCounter(promptFor(candidate)) <= inputBudgetTokens
            val adequate = contextAdequacy(candidate)
            onCandidate?.invoke("declaration-metadata-compaction", candidate, fits, adequate)
            if (fits && adequate) {
                fittedDeclarationLimit = candidateLimit
                lowerDeclarations = candidateLimit + 1
            } else {
                upperDeclarations = candidateLimit - 1
            }
        }
        declarationLimit = fittedDeclarationLimit ?: return null
    }
    var lower = if (requiredPaths.isEmpty()) 1 else 0
    var upper = optionalFiles.size
    var best: CodingRepositoryContext? = null
    while (lower <= upper) {
        val retainedOptional = (lower + upper) / 2
        val candidate = compactRepositoryContext(
            context,
            requiredPaths,
            optionalFiles.take(retainedOptional),
            declarationLimit,
            contentByteLimit,
            contentCompactor,
            fileContentCompactor,
        )
        val fits = tokenCounter(promptFor(candidate)) <= inputBudgetTokens
        val adequate = contextAdequacy(candidate)
        onCandidate?.invoke("optional-evidence-selection", candidate, fits, adequate)
        if (fits && adequate) {
            best = candidate
            lower = retainedOptional + 1
        } else {
            upper = retainedOptional - 1
        }
    }
    return best
}

private fun compactRepositoryContext(
    context: CodingRepositoryContext,
    requiredPaths: Set<String>,
    optionalFiles: List<CodingContextFile>,
    declarationLimit: Int,
    contentByteLimit: Int? = null,
    contentCompactor: ((String, Int) -> String)? = null,
    fileContentCompactor: ((CodingContextFile, Int) -> String)? = null,
): CodingRepositoryContext {
    val selectedPaths = requiredPaths + optionalFiles.map { it.path }
    return context.copy(
        files = context.files.filter { it.path in selectedPaths }.map { file ->
            file.copy(
                content = contentByteLimit?.let { bytes ->
                    fileContentCompactor?.invoke(file, bytes) ?: requireNotNull(contentCompactor)(file.content, bytes)
                } ?: file.content,
                matchedDeclarations = file.matchedDeclarations.take(declarationLimit),
            )
        },
        omittedFileCount = context.omittedFileCount + context.files.size - selectedPaths.size,
    )
}

private fun repositoryAnalysisTokens(value: String): Set<String> = value.lowercase()
    .split(Regex("[^a-z0-9_]+"))
    .filter { it.length >= 3 }
    .toSet()

internal fun estimateRepositoryAnalysisTokens(value: String): Int =
    estimateModelTokens(value)
