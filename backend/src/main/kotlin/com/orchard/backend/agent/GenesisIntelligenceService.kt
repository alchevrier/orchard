package com.orchard.backend.agent

import com.orchard.backend.engineering.RepositoryReader
import com.orchard.backend.attention.ModelAssignment
import com.orchard.backend.analysis.RepositoryCapabilityClaim
import com.orchard.backend.analysis.RepositoryClaimEvidence
import com.orchard.backend.analysis.RepositoryObjectiveAssessment
import com.orchard.backend.analysis.RepositoryObjectiveAssessmentStore
import com.orchard.backend.analysis.TransientRepositoryObjectiveAssessmentStore
import com.orchard.backend.analysis.newRepositoryObjectiveAssessment
import com.orchard.backend.analysis.repositoryCapabilityClaimsError
import com.orchard.backend.resource.MachineResourceController
import com.orchard.backend.resource.ModelWorkPriority
import com.orchard.backend.resource.ResourceAdmissionDecision
import com.orchard.backend.vector.DefaultModelExecutionProfiles
import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.ModelTraceSink
import com.orchard.backend.vector.ModelBoundaryTraceException
import com.orchard.backend.vector.ModelBoundaryTraceStore
import com.orchard.backend.vector.ModelOutputContract
import com.orchard.backend.vector.GenesisProposalOutputDomain
import com.orchard.backend.vector.GenesisOutputMode
import com.orchard.backend.vector.MODEL_TOKEN_COUNT_BYTE_FALLBACK
import com.orchard.backend.vector.ModelBindingProfile
import com.orchard.backend.vector.ModelExecutionProfile
import com.orchard.backend.vector.ModelProfileOverride
import com.orchard.backend.vector.ModelProfileResolver
import com.orchard.backend.vector.ModelProfileSettingsStore
import com.orchard.backend.vector.TransientModelProfileSettingsStore
import com.orchard.backend.vector.accountModelInput
import com.orchard.backend.vector.effectiveModelExecutionProfile
import com.orchard.backend.vector.modelBindingFingerprint
import com.orchard.backend.vector.PROVIDER_PROTOCOL_OLLAMA_NATIVE
import com.orchard.backend.vector.usesFinalChannel
import com.orchard.backend.vector.withGptOssFinalChannel
import com.orchard.backend.workspace.GENESIS_ADMISSION
import com.orchard.backend.workspace.GENESIS_ARCHITECTURE
import com.orchard.backend.workspace.GENESIS_BLUEPRINT
import com.orchard.backend.workspace.GENESIS_CLASSIFICATION
import com.orchard.backend.workspace.GENESIS_READY
import com.orchard.backend.workspace.ArchitectureComponent
import com.orchard.backend.workspace.ArchitectureDecision
import com.orchard.backend.workspace.ENTITY_EPIC
import com.orchard.backend.workspace.ExperienceContract
import com.orchard.backend.workspace.ProjectGenesisSubmission
import com.orchard.backend.workspace.ProjectGenesisView
import com.orchard.backend.workspace.RepositoryBlueprint
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspace.GreenfieldToolchain
import com.orchard.backend.workspace.PROJECT_GREENFIELD_LOCAL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class GenesisProposalStatus {
    CREATED,
    PROJECT_NOT_FOUND,
    PHASE_NOT_PROPOSABLE,
    BUSY,
    MODEL_UNAVAILABLE,
    INVALID_OUTPUT,
    CONTEXT_BUDGET_EXCEEDED,
    RESOURCE_CAPACITY_UNAVAILABLE,
    RESOURCE_TELEMETRY_UNAVAILABLE,
    REPOSITORY_CONTEXT_UNAVAILABLE,
    REPOSITORY_CHANGED,
    STORAGE_UNAVAILABLE,
}

@Serializable
data class GenesisProposalRequest(
    val prompt: String,
    val outputMode: GenesisOutputMode = GenesisOutputMode.NATIVE_SCHEMA_FINAL,
    val recoverInvalidOutput: Boolean = false,
    @kotlinx.serialization.Transient val planningAssignment: ModelAssignment? = null,
)

@Serializable
data class GenesisProposal(
    val projectId: Int,
    val phase: String,
    val baseRevision: Int,
    val baseHash: String? = null,
    val submission: ProjectGenesisSubmission,
    val observations: List<String> = emptyList(),
    val unresolvedQuestions: List<String> = emptyList(),
    val repositoryRevision: String? = null,
    val repositoryEvidence: List<GenesisRepositoryEvidence> = emptyList(),
    val omittedRepositoryFileCount: Int = 0,
    val repositoryAssessment: RepositoryObjectiveAssessment? = null,
    val model: String,
)

@Serializable
data class GenesisRepositoryEvidence(val path: String, val contentHash: String)

data class GenesisRepositoryObservation(
    val revision: String,
    val context: CodingRepositoryContext,
)

interface GenesisRepositoryContextProvider {
    fun currentRevision(repositoryPath: String): String?
    fun observe(repositoryPath: String, query: String): GenesisRepositoryObservation
    fun isCurrent(repositoryPath: String, query: String, observation: GenesisRepositoryObservation): Boolean
}

class CodingGenesisRepositoryContextProvider(
    private val workspaceGateway: RepositoryReader,
) : GenesisRepositoryContextProvider {
    override fun currentRevision(repositoryPath: String): String? = workspaceGateway.currentRevision(repositoryPath)

    override fun observe(repositoryPath: String, query: String): GenesisRepositoryObservation {
        val before = requireNotNull(workspaceGateway.currentRevision(repositoryPath)) { "Repository revision is unavailable." }
        val context = workspaceGateway.collectGenesisContext(repositoryPath, query)
        val after = workspaceGateway.currentRevision(repositoryPath)
        require(before == after) { "Repository changed while its context was being collected." }
        return GenesisRepositoryObservation(before, context)
    }

    override fun isCurrent(
        repositoryPath: String,
        query: String,
        observation: GenesisRepositoryObservation,
    ): Boolean = runCatching { observe(repositoryPath, query) == observation }.getOrDefault(false)
}

data class GenesisProposalResult(
    val status: GenesisProposalStatus,
    val proposal: GenesisProposal? = null,
    val diagnostic: String = genesisProposalDiagnostic(status),
    val outputFailure: Boolean = false,
    val recoveryExhausted: Boolean = false,
)

internal fun genesisProposalDiagnostic(status: GenesisProposalStatus): String = when (status) {
    GenesisProposalStatus.CREATED -> ""
    GenesisProposalStatus.PROJECT_NOT_FOUND -> "The selected project no longer exists. Refresh the conversation and retry."
    GenesisProposalStatus.PHASE_NOT_PROPOSABLE -> "This project phase no longer accepts Architect proposals. Refresh to load its current state."
    GenesisProposalStatus.BUSY -> "The Architect is already forming another proposal. Wait for it to finish, then retry."
    GenesisProposalStatus.MODEL_UNAVAILABLE -> "The configured Architect model is unavailable. Check the model provider, then retry."
    GenesisProposalStatus.INVALID_OUTPUT -> "The Architect returned a candidate that did not match the required phase schema. Revise the description and retry."
    GenesisProposalStatus.CONTEXT_BUDGET_EXCEEDED -> "The project context exceeds the Architect model's input budget. Shorten the description or select a larger model profile."
    GenesisProposalStatus.RESOURCE_CAPACITY_UNAVAILABLE -> "The Architect cannot run within the current machine resource policy. Retry when capacity is available."
    GenesisProposalStatus.RESOURCE_TELEMETRY_UNAVAILABLE -> "Machine telemetry is unavailable, so Orchard cannot safely admit the Architect model. Restore telemetry and retry."
    GenesisProposalStatus.REPOSITORY_CONTEXT_UNAVAILABLE -> "The bound repository cannot provide clean, revision-correlated context. Restore a clean available worktree and retry."
    GenesisProposalStatus.REPOSITORY_CHANGED -> "The repository changed while the Architect was forming this proposal. Review the current code and retry."
    GenesisProposalStatus.STORAGE_UNAVAILABLE -> "The repository assessment could not be stored. Restore Orchard workspace storage and retry."
}

class GenesisIntelligenceService(
    private val workspace: WorkspaceStore,
    private val modelProviders: List<ModelProvider>,
    private val resourceController: MachineResourceController = MachineResourceController.unrestricted(),
    private val repositoryContextProvider: GenesisRepositoryContextProvider? = null,
    private val assessmentStore: RepositoryObjectiveAssessmentStore = TransientRepositoryObjectiveAssessmentStore(),
    private val json: Json = Json { encodeDefaults = true },
    private val systemPrompt: String = loadPrompt(),
    private val modelBoundaryTraces: ModelBoundaryTraceStore? = null,
    private val profileSettingsStore: ModelProfileSettingsStore = TransientModelProfileSettingsStore(),
) {
    private val mutex = Mutex()
    private val strictJson = Json { encodeDefaults = true }

    constructor(
        workspace: WorkspaceStore,
        modelProvider: ModelProvider,
        resourceController: MachineResourceController = MachineResourceController.unrestricted(),
        repositoryContextProvider: GenesisRepositoryContextProvider? = null,
        assessmentStore: RepositoryObjectiveAssessmentStore = TransientRepositoryObjectiveAssessmentStore(),
        json: Json = Json { encodeDefaults = true },
        systemPrompt: String = loadPrompt(),
        modelBoundaryTraces: ModelBoundaryTraceStore? = null,
        profileSettingsStore: ModelProfileSettingsStore = TransientModelProfileSettingsStore(),
    ) : this(workspace, listOf(modelProvider), resourceController, repositoryContextProvider,
        assessmentStore, json, systemPrompt, modelBoundaryTraces, profileSettingsStore)

    private fun profileOverride(): ModelProfileOverride? = profileSettingsStore.load()
        .singleOrNull { it.profileId == DefaultModelExecutionProfiles.boundedDefinitionReasoning.id }

    private fun execution(override: ModelProfileOverride?): GenesisExecution? {
        val profile = effectiveModelExecutionProfile(DefaultModelExecutionProfiles.boundedDefinitionReasoning, override)
        val eligible = override?.preferredBindingId?.let { preferred ->
            modelProviders.filter { it.bindingProfile().bindingId == preferred }
        } ?: modelProviders
        val provider = try {
            ModelProfileResolver.resolve(profile, eligible)
        } catch (_: IllegalStateException) {
            return null
        }
        return GenesisExecution(profile, provider)
    }

    fun bindingFingerprint(): String {
        val override = runCatching { profileOverride() }.getOrElse { return "genesis-profile-settings-unavailable" }
        val execution = execution(override) ?: return "genesis-compatible-binding-unavailable"
        val fingerprint = modelBindingFingerprint(execution.provider.bindingProfile())
        val profile = execution.profile
        return if (profile == DefaultModelExecutionProfiles.boundedDefinitionReasoning) fingerprint
        else "$fingerprint:${profile.inputBudgetTokens}:${profile.outputBudgetTokens}"
    }

    fun latestRepositoryAssessment(projectId: Int): RepositoryObjectiveAssessment? {
        val snapshot = workspace.snapshot(0)
        val genesis = snapshot.projectGenesis.singleOrNull { it.projectId == projectId } ?: return null
        val repository = snapshot.repositories[projectId]?.takeIf { it.available && !it.dirty } ?: return null
        val revision = repositoryContextProvider?.currentRevision(repository.path) ?: return null
        return runCatching { assessmentStore.load() }.getOrNull()?.lastOrNull {
            it.projectId == projectId &&
                it.repositoryRevision == revision &&
                it.phase == genesis.phase &&
                it.genesisRevision == (genesis.revision?.revision ?: 0)
        }
    }

    suspend fun propose(projectId: Int, request: GenesisProposalRequest): GenesisProposalResult {
        if (!mutex.tryLock()) return GenesisProposalResult(GenesisProposalStatus.BUSY)
        return try {
            generateWithTrace(projectId, request, assessmentOnly = false)
        } finally {
            mutex.unlock()
        }
    }

    suspend fun assessRepository(projectId: Int, request: GenesisProposalRequest): GenesisProposalResult {
        if (!mutex.tryLock()) return GenesisProposalResult(GenesisProposalStatus.BUSY)
        return try {
            generateWithTrace(projectId, request, assessmentOnly = true)
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun generateWithTrace(
        projectId: Int,
        request: GenesisProposalRequest,
        assessmentOnly: Boolean,
    ): GenesisProposalResult {
        val trace = modelBoundaryTraces?.newGenesisTrace(projectId)
            ?: return generateWithRecovery(projectId, request, assessmentOnly)
        var completed: GenesisProposalResult? = null
        return try {
            withContext(trace) {
                generateWithRecovery(projectId, request, assessmentOnly).also { result ->
                    completed = result
                    trace.record("GENESIS_RESULT", json.encodeToString(mapOf(
                        "status" to result.status.name,
                        "diagnostic" to result.diagnostic,
                        "assessmentId" to result.proposal?.repositoryAssessment?.assessmentId?.toString().orEmpty(),
                        "recoveryExhausted" to result.recoveryExhausted.toString(),
                    )))
                }
            }
        } catch (error: ModelBoundaryTraceException) {
            val stored = completed?.proposal?.repositoryAssessment?.assessmentId
            GenesisProposalResult(
                GenesisProposalStatus.STORAGE_UNAVAILABLE,
                diagnostic = "${error.message}" + if (stored != null) " Assessment $stored was already recorded; no genesis authority was admitted." else "",
            )
        }
    }

    private suspend fun generateWithRecovery(
        projectId: Int,
        request: GenesisProposalRequest,
        assessmentOnly: Boolean,
    ): GenesisProposalResult {
        val override = runCatching { profileOverride() }.getOrElse {
            return GenesisProposalResult(GenesisProposalStatus.STORAGE_UNAVAILABLE,
                diagnostic = "The Architect execution profile could not be read. Restore Orchard profile settings and retry.")
        }
        val execution = execution(override) ?: return GenesisProposalResult(GenesisProposalStatus.MODEL_UNAVAILABLE,
            diagnostic = "No installed binding satisfies the configured Architect execution profile.")
        val basis = workspace.snapshot(0).projectGenesis.singleOrNull { it.projectId == projectId }
        val first = generate(projectId, request, assessmentOnly, execution)
        if (assessmentOnly || !request.recoverInvalidOutput || request.outputMode != GenesisOutputMode.NATIVE_SCHEMA_FINAL ||
            !first.outputFailure) return first
        if (execution.provider.bindingProfile().configuration["protocol"] != PROVIDER_PROTOCOL_OLLAMA_NATIVE) {
            return first.copy(recoveryExhausted = true,
                diagnostic = "No alternate Genesis decoder is available for this provider. ${first.diagnostic} No equivalent automatic retry is authorized.")
        }
        if (workspace.snapshot(0).projectGenesis.singleOrNull { it.projectId == projectId } != basis) {
            return GenesisProposalResult(GenesisProposalStatus.INVALID_OUTPUT,
                diagnostic = "Genesis authority changed before output recovery; no further inference was attempted.")
        }
        currentCoroutineContext()[ModelTraceSink]?.record("GENESIS_RECOVERY", first.diagnostic,
            mapOf("attempt" to "2", "outputMode" to GenesisOutputMode.JSON_OBJECT_FINAL.name))
        val recovered = generate(projectId,
            request.copy(outputMode = GenesisOutputMode.JSON_OBJECT_FINAL, recoverInvalidOutput = false), assessmentOnly, execution)
        return if (recovered.status == GenesisProposalStatus.INVALID_OUTPUT) recovered.copy(
            recoveryExhausted = true,
            diagnostic = "Bounded output recovery exhausted: ${recovered.diagnostic} No further automatic retry is authorized on this basis.",
        ) else recovered
    }

    private suspend fun generate(
        projectId: Int,
        request: GenesisProposalRequest,
        assessmentOnly: Boolean,
        execution: GenesisExecution,
    ): GenesisProposalResult {
        if (request.prompt.isBlank() || request.prompt.encodeToByteArray().size > MAX_PROMPT_BYTES) {
            return GenesisProposalResult(GenesisProposalStatus.INVALID_OUTPUT)
        }
        val objective = if (request.planningAssignment == null) genesisObjectiveForContinuation(request.prompt)
            else request.prompt.replace(LEGACY_EVIDENCE_QUESTION_DIRECTIVE, " ").trim()
        if (objective.isBlank()) return GenesisProposalResult(GenesisProposalStatus.INVALID_OUTPUT)
        val snapshot = workspace.snapshot(0)
        val genesis = snapshot.projectGenesis.singleOrNull { it.projectId == projectId }
            ?: return GenesisProposalResult(GenesisProposalStatus.PROJECT_NOT_FOUND)
        if (!assessmentOnly && genesis.phase in setOf(GENESIS_ADMISSION, GENESIS_READY)) {
            return GenesisProposalResult(GenesisProposalStatus.PHASE_NOT_PROPOSABLE)
        }
        val availableFirstEpics = (0 until workspace.entityCount).map(workspace::entityAt)
            .filter { it.type == ENTITY_EPIC && it.parentId == projectId }
            .map { GenesisEpicOption(it.id, it.title) }
        if (!assessmentOnly && genesis.phase == GENESIS_ARCHITECTURE && availableFirstEpics.isEmpty()) {
            return GenesisProposalResult(
                GenesisProposalStatus.INVALID_OUTPUT,
                diagnostic = "Create and approve the first working outcome before forming an architecture proposal.",
            )
        }
        val repository = snapshot.repositories[projectId]
        val repositoryQuery = listOfNotNull(
            objective,
            genesis.revision?.productIntent,
            availableFirstEpics.firstOrNull()?.title,
        ).joinToString("\n")
        val contextProvider = repositoryContextProvider
        val repositoryObservation = if (repository != null && contextProvider != null) {
            if (!repository.available || repository.dirty) {
                return GenesisProposalResult(GenesisProposalStatus.REPOSITORY_CONTEXT_UNAVAILABLE)
            }
            runCatching { contextProvider.observe(repository.path, repositoryQuery) }.getOrElse {
                return GenesisProposalResult(GenesisProposalStatus.REPOSITORY_CONTEXT_UNAVAILABLE)
            }.takeIf { it.context.files.isNotEmpty() } ?: return GenesisProposalResult(
                GenesisProposalStatus.REPOSITORY_CONTEXT_UNAVAILABLE,
                diagnostic = "The bound repository did not yield any readable Git-tracked code context.",
            )
        } else null
        val priorAssessment = repositoryObservation?.let { observation ->
            runCatching {
                assessmentStore.load().lastOrNull {
                    it.projectId == projectId && it.repositoryRevision == observation.revision
                }
            }.getOrElse {
                return GenesisProposalResult(GenesisProposalStatus.STORAGE_UNAVAILABLE)
            }
        }
        val (profile, modelProvider) = execution
        val binding = modelProvider.bindingProfile().let {
            if (request.outputMode.usesFinalChannel) it.withGptOssFinalChannel() else it
        }
        val promptContext = fitPromptContext(
            genesis = genesis,
            userMessage = objective,
            planningAssignment = request.planningAssignment,
            availableFirstEpics = availableFirstEpics,
            repositoryObservation = repositoryObservation,
            priorAssessment = priorAssessment,
            inputBudgetTokens = profile.inputBudgetTokens,
            binding = binding,
            assessmentOnly = assessmentOnly,
        )
        if (promptContext.inputTokens > profile.inputBudgetTokens) {
            return GenesisProposalResult(GenesisProposalStatus.CONTEXT_BUDGET_EXCEEDED,
                diagnostic = "The ${genesis.phase.lowercase()} context requires ${promptContext.inputTokens} input units " +
                    "(${promptContext.accountingMethod}); the Architect profile allows ${profile.inputBudgetTokens}. " +
                    "No inference was attempted.")
        }
        val prompt = promptContext.prompt
        val suppliedRepositoryContext = promptContext.repositoryContext
        val trace = currentCoroutineContext()[ModelTraceSink]
        trace?.record("GENESIS_REQUEST", prompt, mapOf(
            "phase" to genesis.phase,
            "genesisRevision" to (genesis.revision?.revision ?: 0).toString(),
            "repositoryRevision" to repositoryObservation?.revision.orEmpty(),
            "assessmentOnly" to assessmentOnly.toString(),
            "contract" to ModelOutputContract.GENESIS_PROPOSAL.versionedId,
            "outputMode" to request.outputMode.name,
            "inputTokens" to promptContext.inputTokens.toString(),
            "inputAccounting" to promptContext.accountingMethod,
            "inputBudgetTokens" to profile.inputBudgetTokens.toString(),
        ))
        val admission = resourceController.acquire(modelProvider.resourceDemand(profile), ModelWorkPriority.INTERACTIVE)
        val lease = admission.lease ?: return GenesisProposalResult(
            if (admission.evidence.decision == ResourceAdmissionDecision.TELEMETRY_UNAVAILABLE) {
                GenesisProposalStatus.RESOURCE_TELEMETRY_UNAVAILABLE
            } else {
                GenesisProposalStatus.RESOURCE_CAPACITY_UNAVAILABLE
            }
        )
        val generation = try {
            lease.use {
                modelProvider.executeGenesisProposal(
                    prompt,
                    profile.outputBudgetTokens,
                    profile.inputBudgetTokens + profile.outputBudgetTokens,
                    GenesisProposalOutputDomain(
                        phase = genesis.phase,
                        assessmentOnly = assessmentOnly,
                        evidenceHashes = suppliedRepositoryContext?.files.orEmpty().associate { it.path to it.contentHash },
                        allowedGreenfieldToolchains = GreenfieldToolchain.supportedNames.takeIf {
                            genesis.revision?.classification == PROJECT_GREENFIELD_LOCAL
                        }.orEmpty(),
                        outputMode = request.outputMode,
                    ),
                )
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: ModelBoundaryTraceException) {
            throw exception
        } catch (_: Exception) {
            return GenesisProposalResult(GenesisProposalStatus.MODEL_UNAVAILABLE)
        }
        trace?.record("MODEL_GENERATION", generation.text, mapOf(
            "promptTokens" to generation.promptTokens.toString(),
            "completionTokens" to generation.completionTokens.toString(),
        ))
        if (
            generation.promptTokens > profile.inputBudgetTokens ||
            generation.completionTokens > profile.outputBudgetTokens
        ) return GenesisProposalResult(GenesisProposalStatus.INVALID_OUTPUT)
        val decoded = decodeProposalOutput(generation.text, trace, prompt)
        trace?.record("GENESIS_DECODE", decoded.output?.let { json.encodeToString(it) } ?: decoded.diagnostic,
            mapOf("status" to if (decoded.output == null) "FAIL" else "PASS"))
        val output = decoded.output
            ?: return GenesisProposalResult(
                GenesisProposalStatus.INVALID_OUTPUT,
                diagnostic = decoded.diagnostic,
                outputFailure = true,
            )
        val pinned = output.submission.copy(
            baseRevision = genesis.revision?.revision ?: 0,
            baseHash = genesis.revision?.hash,
        )
        if (!assessmentOnly && !matchesPhase(genesis.phase, pinned)) {
            return GenesisProposalResult(
                GenesisProposalStatus.INVALID_OUTPUT,
                diagnostic = "The Architect returned a submission missing required fields or containing fields outside the ${genesis.phase.lowercase()} phase. Revise the description and retry.",
            )
        }
        if (genesis.revision?.classification == PROJECT_GREENFIELD_LOCAL &&
            pinned.blueprint?.let { GreenfieldToolchain.from(it.toolchain) == null } == true) {
            return GenesisProposalResult(GenesisProposalStatus.INVALID_OUTPUT,
                diagnostic = "Unsupported greenfield blueprint toolchain. ${GreenfieldToolchain.constraint}")
        }
        val evidencePaths = suppliedRepositoryContext?.files.orEmpty().map { it.path }
        val uncorrelatedPaths = if (genesis.phase == GENESIS_ARCHITECTURE && evidencePaths.isNotEmpty()) {
            pinned.components.orEmpty().flatMap { it.repositoryPaths }.distinct().filterNot { path ->
                repositoryPathCorrelates(path, evidencePaths)
            }
        } else emptyList()
        if (uncorrelatedPaths.isNotEmpty()) {
            return GenesisProposalResult(
                GenesisProposalStatus.INVALID_OUTPUT,
                diagnostic = "The Architect proposed component paths that are not present in the supplied repository evidence. " +
                    "Refine the description or identify the existing implementation path.",
            )
        }
            val invalidClaims = suppliedRepositoryContext?.let { validateRepositoryClaims(it, output.repositoryClaims) }
            if (invalidClaims != null) {
                return GenesisProposalResult(GenesisProposalStatus.INVALID_OUTPUT, diagnostic = invalidClaims)
            }
        if (repository != null && repositoryObservation != null && contextProvider?.isCurrent(
                repository.path,
                repositoryQuery,
                repositoryObservation,
            ) != true) {
            return GenesisProposalResult(GenesisProposalStatus.REPOSITORY_CHANGED)
        }
        trace?.record("GENESIS_VALIDATION", json.encodeToString(output), mapOf("status" to "PASS"))
            val assessment = repositoryObservation?.let { observation ->
                runCatching {
                    assessmentStore.appendNext { assessmentId ->
                        newRepositoryObjectiveAssessment(
                            assessmentId = assessmentId,
                            projectId = projectId,
                            genesisRevision = pinned.baseRevision,
                            phase = genesis.phase,
                            objective = objective,
                            repositoryRevision = observation.revision,
                            claims = output.repositoryClaims,
                            unresolvedQuestions = output.unresolvedQuestions.take(MAX_LIST_ENTRIES),
                            omittedRepositoryFileCount = suppliedRepositoryContext?.omittedFileCount ?: 0,
                            model = binding.model,
                            promptHash = sha256Content(prompt),
                            outputHash = sha256Content(generation.text),
                        )
                    }
                }.getOrElse {
                    return GenesisProposalResult(GenesisProposalStatus.STORAGE_UNAVAILABLE)
                }
            }
        return GenesisProposalResult(
            GenesisProposalStatus.CREATED,
            GenesisProposal(
                projectId = projectId,
                phase = genesis.phase,
                baseRevision = pinned.baseRevision,
                baseHash = pinned.baseHash,
                submission = pinned,
                observations = output.observations.take(MAX_LIST_ENTRIES),
                unresolvedQuestions = output.unresolvedQuestions.take(MAX_LIST_ENTRIES),
                repositoryRevision = repositoryObservation?.revision,
                repositoryEvidence = suppliedRepositoryContext?.files.orEmpty().map {
                    GenesisRepositoryEvidence(it.path, it.contentHash)
                },
                omittedRepositoryFileCount = suppliedRepositoryContext?.omittedFileCount ?: 0,
                repositoryAssessment = assessment,
                model = binding.model,
            ),
        )
    }

    private fun fitPromptContext(
        genesis: ProjectGenesisView,
        userMessage: String,
        planningAssignment: ModelAssignment?,
        availableFirstEpics: List<GenesisEpicOption>,
        repositoryObservation: GenesisRepositoryObservation?,
        priorAssessment: RepositoryObjectiveAssessment?,
        inputBudgetTokens: Int,
        binding: ModelBindingProfile,
        assessmentOnly: Boolean,
    ): FittedGenesisPrompt {
        var files = repositoryObservation?.context?.files.orEmpty()
        var includePriorAssessment = priorAssessment != null
        val greenfield = genesis.revision?.classification == PROJECT_GREENFIELD_LOCAL
        while (true) {
            val omittedFileCount = repositoryObservation?.context?.let {
                it.omittedFileCount + (it.files.size - files.size)
            } ?: 0
            val repositoryContext = repositoryObservation?.let {
                CodingRepositoryContext(files, omittedFileCount)
            }
            val envelope = GenesisProposalEnvelope(
                allowedAction = if (assessmentOnly) "ASSESS_REPOSITORY_BASELINE" else "PROPOSE_CURRENT_GENESIS_TRANSITION",
                current = genesis,
                userMessage = userMessage,
                planningAssignment = planningAssignment,
                requiredSubmissionShape = if (assessmentOnly) {
                    "no Genesis transition; submission contains only the supplied baseRevision and baseHash"
                } else {
                    requiredShape(genesis.phase, greenfield)
                },
                requiredOutputExample = if (assessmentOnly) {
                    repositoryAssessmentOutputExample(genesis, files.firstOrNull())
                } else {
                    requiredOutputExample(genesis, availableFirstEpics.firstOrNull()?.epicId, files.firstOrNull())
                },
                availableFirstEpics = if (!assessmentOnly && genesis.phase == GENESIS_BLUEPRINT && greenfield) {
                    emptyList()
                } else availableFirstEpics,
                supportedGreenfieldToolchains = GreenfieldToolchain.supportedNames.takeIf { greenfield }.orEmpty(),
                greenfieldToolchainConstraint = GreenfieldToolchain.constraint.takeIf { greenfield },
                repositoryContext = repositoryObservation?.let {
                    GenesisRepositoryContext(it.revision, files, omittedFileCount)
                },
                priorRepositoryAssessment = priorAssessment?.takeIf { includePriorAssessment }?.let {
                    PriorRepositoryAssessment(
                        genesisObjectiveForContinuation(it.objective),
                        it.claims,
                        it.unresolvedQuestions,
                    )
                },
            )
            val prompt = "$systemPrompt\n${ModelOutputContract.GENESIS_PROPOSAL.instruction}\n\nAuthoritative genesis envelope:\n${json.encodeToString(envelope)}"
            val accounting = accountModelInput(prompt, binding)
            val tokens = if (accounting.capacityEstablished) accounting.totalTokens else accounting.contentBytes
            if (tokens <= inputBudgetTokens || (!includePriorAssessment && files.isEmpty())) {
                return FittedGenesisPrompt(prompt, repositoryContext, tokens,
                    if (accounting.capacityEstablished) accounting.method else MODEL_TOKEN_COUNT_BYTE_FALLBACK)
            }
            when {
                includePriorAssessment -> includePriorAssessment = false
                else -> files = files.dropLast(1)
            }
        }
    }

    internal fun genesisObjectiveForContinuation(value: String): String = value
        .replace(LEGACY_EVIDENCE_QUESTION_DIRECTIVE, " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun matchesPhase(phase: String, submission: ProjectGenesisSubmission): Boolean = when (phase) {
        GENESIS_CLASSIFICATION -> submission.classification != null && submission.productIntent != null &&
            submission.experience == null && submission.components == null && submission.decisions == null &&
            submission.firstEpicId == null && submission.blueprint == null
        "EXPERIENCE" -> submission.classification == null && submission.experience != null &&
            submission.components == null && submission.decisions == null && submission.firstEpicId == null &&
            submission.blueprint == null
        "ARCHITECTURE" -> submission.classification == null && submission.productIntent == null &&
            submission.experience == null && submission.components != null && submission.decisions != null &&
            submission.firstEpicId != null && submission.blueprint == null
        GENESIS_BLUEPRINT -> submission.classification == null && submission.productIntent == null &&
            submission.experience == null && submission.components == null && submission.decisions == null &&
            submission.firstEpicId == null && submission.blueprint != null
        else -> false
    }

    private fun repositoryPathCorrelates(path: String, evidencePaths: List<String>): Boolean {
        val normalized = path.trim().trimEnd('/')
        if (normalized.isEmpty() || normalized.startsWith('/') || normalized.split('/').any { it == ".." }) return false
        return evidencePaths.any { evidencePath -> evidencePath == normalized || evidencePath.startsWith("$normalized/") }
    }

    private fun validateRepositoryClaims(
        context: CodingRepositoryContext,
        claims: List<RepositoryCapabilityClaim>,
    ): String? {
        repositoryCapabilityClaimsError(claims)?.let {
            return "The Architect's generated repository assessment could not be validated because $it. " +
                "This is a model-output or evidence-citation error, not a judgment about your answers."
        }
        val files = context.files.associateBy { it.path }
        if (claims.flatMap { it.support + it.defeaters }.any { citation ->
                files[citation.path]?.contentHash != citation.contentHash || citation.observation.isBlank()
            }) {
            return "The Architect cited claim evidence that was not present in the pinned repository context."
        }
        if (claims.flatMap { it.support + it.defeaters }.any { citation ->
                MODEL_PROTOCOL_TOKEN.findAll(citation.observation).any { token ->
                    token.value !in files.getValue(citation.path).content
                }
            }) {
            return "The Architect generated model-protocol text absent from the cited source. The repository assessment was not stored."
        }
        return null
    }

    private fun decodeProposalOutput(text: String, trace: ModelTraceSink?, suppliedText: String): ProposalDecodeResult {
        val candidate = JSON_CODE_FENCE.matchEntire(text)?.groupValues?.get(1) ?: text
        trace?.record("GENESIS_NORMALIZED_CANDIDATE", candidate)
        val element = runCatching { strictJson.parseToJsonElement(candidate) }.getOrNull()
            ?: return ProposalDecodeResult(
                diagnostic = "The Architect returned malformed JSON. Revise the description and retry.",
            )
        generatedTextDiagnostic(element, suppliedText)?.let {
            return ProposalDecodeResult(diagnostic = it)
        }
        val canonical = canonicalizeProposalRoot(element)
        trace?.record("GENESIS_CANONICAL_CANDIDATE", canonical.toString())
        val output = runCatching {
            strictJson.decodeFromJsonElement(GenesisProposalOutput.serializer(), canonical)
        }.getOrNull()
        return ProposalDecodeResult(
            output = output,
            diagnostic = if (output == null) {
                "The Architect returned JSON that did not match the required schema (${schemaFingerprint(element)}). " +
                    "Revise the description and retry."
            } else {
                ""
            },
        )
    }

    private fun generatedTextDiagnostic(element: JsonElement, suppliedText: String): String? = when (element) {
        is JsonObject -> element.entries.firstNotNullOfOrNull { (key, value) ->
            textDiagnostic(key, suppliedText) ?: generatedTextDiagnostic(value, suppliedText)
        }
        is JsonArray -> element.firstNotNullOfOrNull { generatedTextDiagnostic(it, suppliedText) }
        is JsonPrimitive -> if (element.isString) textDiagnostic(element.content, suppliedText) else null
    }

    private fun textDiagnostic(text: String, suppliedText: String): String? = when {
        MODEL_PROTOCOL_TOKEN.findAll(text).any { it.value !in suppliedText } ->
            "The Architect generated unexpected model-protocol text; the candidate was rejected."
        INVISIBLE_RUN.findAll(text).any { it.value !in suppliedText } ->
            "The Architect generated repeated invisible characters; the candidate was rejected."
        text.codePoints().anyMatch { code ->
            (Character.getType(code) == Character.PRIVATE_USE.toInt() || Character.isISOControl(code) && code !in setOf(9, 10, 13)) &&
                String(Character.toChars(code)) !in suppliedText
        } -> "The Architect generated unsupported non-text characters; the candidate was rejected."
        else -> null
    }

    private fun canonicalizeProposalRoot(element: JsonElement): JsonElement {
        val root = element as? JsonObject ?: return element
        val submission = root["submission"] as? JsonObject ?: return element
        if (root.keys.any { it !in PROPOSAL_FIELDS && it !in SUBMISSION_FIELDS }) return element
        val canonicalSubmission = canonicalizeArchitectureCollections(submission).toMutableMap().apply {
            listOf("baseRevision", "baseHash").forEach { field ->
                if (field !in this && root[field] != null) this[field] = requireNotNull(root[field])
            }
        }
        val canonicalRoot = root.filterKeys { it !in SUBMISSION_FIELDS }.toMutableMap().apply {
            listOf("observations", "unresolvedQuestions", "repositoryClaims").forEach { field ->
                if (this[field] is JsonNull) this[field] = JsonArray(emptyList())
            }
            this["repositoryClaims"]?.let { claims ->
                this["repositoryClaims"] = canonicalizeObjectArray(claims, setOf("support", "defeaters"))
            }
        }
        return JsonObject(
            canonicalRoot + ("submission" to JsonObject(canonicalSubmission))
        )
    }

    private fun canonicalizeArchitectureCollections(submission: JsonObject): JsonObject {
        val canonical = submission.toMutableMap()
        canonical["components"] = canonicalizeObjectArray(
            submission["components"],
            setOf("dependsOn", "requirementIds", "repositoryPaths"),
        )
        canonical["decisions"] = canonicalizeObjectArray(
            submission["decisions"],
            setOf("consequences", "componentIds", "requirementIds"),
        )
        return JsonObject(canonical)
    }

    private fun canonicalizeObjectArray(element: JsonElement?, collectionFields: Set<String>): JsonElement {
        val values = element as? JsonArray ?: return element ?: JsonNull
        return JsonArray(values.map { value ->
            val objectValue = value as? JsonObject ?: return@map value
            JsonObject(objectValue.mapValues { (field, fieldValue) ->
                if (field in collectionFields && fieldValue is JsonNull) JsonArray(emptyList()) else fieldValue
            })
        })
    }

    private fun schemaFingerprint(element: JsonElement): String {
        val root = element as? JsonObject ?: return "root:${jsonType(element)}"
        val parts = mutableListOf("root:${objectFingerprint(root)}")
        val submission = root["submission"] as? JsonObject
        if (submission != null) {
            parts += "submission:${objectFingerprint(submission)}"
            listOf("experience", "blueprint").forEach { field ->
                (submission[field] as? JsonObject)?.let { parts += "$field:${objectFingerprint(it)}" }
            }
            listOf("components", "decisions").forEach { field ->
                (submission[field] as? JsonArray).orEmpty().take(MAX_LIST_ENTRIES).forEachIndexed { index, element ->
                    parts += "$field[$index]:${elementFingerprint(element)}"
                }
            }
        }
        listOf("observations", "unresolvedQuestions").forEach { field ->
            (root[field] as? JsonArray).orEmpty().take(MAX_LIST_ENTRIES).forEachIndexed { index, element ->
                parts += "$field[$index]:${elementFingerprint(element)}"
            }
        }
        (root["repositoryClaims"] as? JsonArray).orEmpty().take(MAX_LIST_ENTRIES).forEachIndexed { index, element ->
            val claim = element as? JsonObject
            if (claim == null) {
                parts += "repositoryClaim[$index]:${jsonType(element)}"
            } else {
                parts += "repositoryClaim[$index]:${objectFingerprint(claim)}"
                val support = (claim["support"] as? JsonArray)?.firstOrNull()
                if (support != null) parts += "claimSupport[$index]:${supportObjectFingerprint(support)}"
                val defeater = (claim["defeaters"] as? JsonArray)?.firstOrNull()
                if (defeater != null) parts += "claimDefeater[$index]:${supportObjectFingerprint(defeater)}"
            }
        }
        return parts.joinToString("; ").take(MAX_SCHEMA_DIAGNOSTIC_CHARS)
    }

    private fun supportObjectFingerprint(element: JsonElement): String =
        (element as? JsonObject)?.let(::objectFingerprint) ?: jsonType(element)

    private fun elementFingerprint(element: JsonElement): String =
        (element as? JsonObject)?.let(::objectFingerprint) ?: jsonType(element)

    private fun objectFingerprint(value: JsonObject): String = value.entries
        .sortedBy { it.key }
        .joinToString(prefix = "{", postfix = "}") { (key, element) ->
            "${key.takeIf { it.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,63}")) } ?: "<invalid-field>"}:${jsonType(element)}"
        }

    private fun jsonType(element: JsonElement): String = when (element) {
        is JsonObject -> "object"
        is JsonArray -> "array"
        is JsonNull -> "null"
        is JsonPrimitive -> when {
            element.isString -> "string"
            element.booleanOrNull != null -> "boolean"
            else -> "number"
        }
    }

    private fun requiredShape(phase: String, greenfield: Boolean): String = when (phase) {
        GENESIS_CLASSIFICATION -> "classification and productIntent only"
        "EXPERIENCE" -> "experience only; include audience, promise, journey, principles, qualities, exclusions, accessibility"
        GENESIS_ARCHITECTURE -> "components, decisions, and firstEpicId only; IDs must correlate." +
            if (greenfield) " Default to one build target at the repository root. Add separate targets only for an explicit requirement or a concrete architectural need." else ""
        GENESIS_BLUEPRINT -> "blueprint only; include root name, toolchain, modules, verification commands, policy pack IDs." +
            " Only if a distinct check independently verifies a capability is absent, identify it in optional absenceChecks" +
            " [{\"capability\":\"exact identifier\",\"verification\":\"exact listed command\"}]." +
            " Keep outcome commands separate. Never infer absence from ordinary build or test success." +
            if (greenfield) " Preserve the requirements in current.revision.productIntent. Use an empty modules array for a single root build target. List modules only when requested or required by admitted architecture; source and test directories are not modules." else ""
        else -> "no proposal"
    }

    private fun requiredOutputExample(
        genesis: ProjectGenesisView,
        firstEpicId: Int?,
        repositoryFile: CodingContextFile?,
    ): JsonElement {
        val baseRevision = genesis.revision?.revision ?: 0
        val baseHash = genesis.revision?.hash
        val submission = when (genesis.phase) {
            GENESIS_CLASSIFICATION -> ProjectGenesisSubmission(
                classification = "EXISTING_LOCAL",
                productIntent = "The concrete outcome this project should create.",
                baseRevision = baseRevision,
                baseHash = baseHash,
            )
            "EXPERIENCE" -> ProjectGenesisSubmission(
                experience = ExperienceContract(
                    audience = "The people who use this product.",
                    productPromise = "The outcome they can reliably achieve.",
                    primaryJourney = listOf("First meaningful step", "Successful outcome"),
                    interactionPrinciples = listOf("One concrete interaction principle"),
                    emotionalQualities = listOf("Calm"),
                    mustNotFeelLike = listOf("Confusing"),
                    accessibility = listOf("Keyboard accessible"),
                ),
                baseRevision = baseRevision,
                baseHash = baseHash,
            )
            GENESIS_ARCHITECTURE -> ProjectGenesisSubmission(
                components = listOf(ArchitectureComponent(
                    componentId = "core",
                    name = "Core component",
                    responsibility = "Deliver the first working outcome.",
                    repositoryPaths = listOf("src"),
                )),
                decisions = listOf(ArchitectureDecision(
                    decisionId = "ADR-GENESIS-1",
                    title = "Founding decision",
                    context = "The constraint that requires this decision.",
                    decision = "The concrete architectural choice.",
                    consequences = listOf("One resulting tradeoff."),
                    componentIds = listOf("core"),
                )),
                firstEpicId = requireNotNull(firstEpicId),
                baseRevision = baseRevision,
                baseHash = baseHash,
            )
            GENESIS_BLUEPRINT -> ProjectGenesisSubmission(
                blueprint = RepositoryBlueprint(
                    rootName = "project",
                    toolchain = if (genesis.revision?.classification == PROJECT_GREENFIELD_LOCAL) "gradle" else "Detected project toolchain",
                    modules = if (genesis.revision?.classification == PROJECT_GREENFIELD_LOCAL) emptyList() else listOf("app"),
                    verificationCommands = listOf("project test command"),
                ),
                baseRevision = baseRevision,
                baseHash = baseHash,
            )
            else -> ProjectGenesisSubmission(baseRevision = baseRevision, baseHash = baseHash)
        }
        return json.encodeToJsonElement(
            GenesisProposalOutput.serializer(),
            GenesisProposalOutput(
                submission = submission,
                observations = listOf("One observation grounded in the supplied context."),
                unresolvedQuestions = emptyList(),
                repositoryClaims = repositoryFile?.let { file ->
                    listOf(RepositoryCapabilityClaim(
                        claimId = "supplied-implementation-file",
                        statement = "A tracked implementation file relevant to the objective is present in bounded context.",
                        status = "SUPPORTED",
                        support = listOf(RepositoryClaimEvidence(
                            path = file.path,
                            contentHash = file.contentHash,
                            observation = "The supplied context includes this tracked implementation file.",
                        )),
                    ))
                }.orEmpty(),
            ),
        )
    }

    private fun repositoryAssessmentOutputExample(
        genesis: ProjectGenesisView,
        repositoryFile: CodingContextFile?,
    ): JsonElement = json.encodeToJsonElement(
        GenesisProposalOutput.serializer(),
        GenesisProposalOutput(
            submission = ProjectGenesisSubmission(
                baseRevision = genesis.revision?.revision ?: 0,
                baseHash = genesis.revision?.hash,
            ),
            observations = listOf("One observation grounded in the supplied context."),
            unresolvedQuestions = emptyList(),
            repositoryClaims = repositoryFile?.let { file ->
                listOf(RepositoryCapabilityClaim(
                    claimId = "supplied-implementation-file",
                    statement = "A tracked implementation file relevant to the baseline is present in bounded context.",
                    status = "SUPPORTED",
                    support = listOf(RepositoryClaimEvidence(
                        path = file.path,
                        contentHash = file.contentHash,
                        observation = "The supplied context includes this tracked implementation file.",
                    )),
                ))
            }.orEmpty(),
        ),
    )

    private companion object {
        const val MAX_PROMPT_BYTES = 16_384
        const val MAX_LIST_ENTRIES = 16
        const val MAX_SCHEMA_DIAGNOSTIC_CHARS = 2_048
        val JSON_CODE_FENCE = Regex("""\s*```(?:json)?\s*(\{.*})\s*```\s*""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val MODEL_PROTOCOL_TOKEN = Regex("""<\|(?:start|end|channel|message)\|>""")
        val INVISIBLE_RUN = Regex("[\u200B\u200C\u200D\u2060\uFEFF]{3,}")
        val PROPOSAL_FIELDS = setOf("submission", "observations", "unresolvedQuestions", "repositoryClaims")
        val SUBMISSION_FIELDS = setOf(
            "classification",
            "productIntent",
            "experience",
            "components",
            "decisions",
            "firstEpicId",
            "blueprint",
            "baseRevision",
            "baseHash",
        )
        val LEGACY_EVIDENCE_QUESTION_DIRECTIVE = Regex(
            "Ask explicit questions wherever the implementation cannot be established from repository evidence\\.?",
            RegexOption.IGNORE_CASE,
        )

        fun loadPrompt(): String {
            val stream = requireNotNull(
                GenesisIntelligenceService::class.java.getResourceAsStream(
                    "/default-system-prompts/genesis_architect_agent.md"
                )
            ) { "Missing genesis architect agent prompt" }
            return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
    }
}

private data class ProposalDecodeResult(
    val output: GenesisProposalOutput? = null,
    val diagnostic: String,
)

private data class FittedGenesisPrompt(
    val prompt: String,
    val repositoryContext: CodingRepositoryContext?,
    val inputTokens: Int,
    val accountingMethod: String,
)

private data class GenesisExecution(val profile: ModelExecutionProfile, val provider: ModelProvider)

@Serializable
private data class GenesisProposalEnvelope(
    val envelopeVersion: Int = 1,
    val allowedAction: String = "PROPOSE_CURRENT_GENESIS_TRANSITION",
    val forbiddenActions: List<String> = listOf(
        "ADMIT_GENESIS",
        "START_IMPLEMENTATION",
        "CREATE_REPOSITORY",
        "CHANGE_PRIOR_AUTHORITY",
    ),
    val current: ProjectGenesisView,
    val userMessage: String,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val planningAssignment: ModelAssignment? = null,
    val requiredSubmissionShape: String,
    val requiredOutputExample: JsonElement,
    val availableFirstEpics: List<GenesisEpicOption>,
    val supportedGreenfieldToolchains: Set<String> = emptySet(),
    val greenfieldToolchainConstraint: String? = null,
    val repositoryContext: GenesisRepositoryContext? = null,
    val priorRepositoryAssessment: PriorRepositoryAssessment? = null,
)

@Serializable
private data class GenesisRepositoryContext(
    val revision: String,
    val files: List<CodingContextFile>,
    val omittedFileCount: Int,
)

@Serializable
private data class PriorRepositoryAssessment(
    val objective: String,
    val claims: List<RepositoryCapabilityClaim>,
    val unresolvedQuestions: List<String>,
)

@Serializable
private data class GenesisEpicOption(val epicId: Int, val title: String)

@Serializable
internal data class GenesisProposalOutput(
    val submission: ProjectGenesisSubmission,
    val observations: List<String> = emptyList(),
    val unresolvedQuestions: List<String> = emptyList(),
    val repositoryClaims: List<RepositoryCapabilityClaim> = emptyList(),
)