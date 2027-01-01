package com.orchard.backend.conversation

import com.orchard.backend.attention.GreenfieldBuildCheck
import com.orchard.backend.attention.IntakeReview
import com.orchard.backend.attention.IntakePlan
import com.orchard.backend.attention.IntakeQuestionReviewKind
import com.orchard.backend.attention.IntakeBaselinePractice
import com.orchard.backend.attention.ModelAssignment
import com.orchard.backend.attention.RequirementAttention
import com.orchard.backend.attention.RequirementPassage
import com.orchard.backend.attention.AttentionClaim
import com.orchard.backend.attention.AttentionCondition
import com.orchard.backend.attention.AttentionDependency
import com.orchard.backend.attention.AttentionDependencyGraph
import com.orchard.backend.attention.AttentionEvidence
import com.orchard.backend.attention.AttentionEvidenceKind
import com.orchard.backend.attention.AttentionFact
import com.orchard.backend.attention.AttentionRequirement
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.considerIntakeActions
import com.orchard.backend.attention.considerIntakeConcepts
import com.orchard.backend.attention.planIntake
import com.orchard.backend.attention.requirementAttention
import com.orchard.backend.attention.reviewIntake

import com.orchard.backend.agent.CandidatePullRequest
import com.orchard.backend.agent.CandidatePullRequestCorrection
import com.orchard.backend.agent.CandidatePullRequestReview
import com.orchard.backend.engineering.GradleScriptApiEvidence
import com.orchard.backend.attention.GreenfieldBuildFailure
import com.orchard.backend.resource.MachineResourceController
import com.orchard.backend.resource.ModelWorkPriority
import com.orchard.backend.resource.ResourceAdmissionDecision
import com.orchard.backend.company.AUDIT_CONFORMING
import com.orchard.backend.company.CompanyProjectView
import com.orchard.backend.standards.defaultEngineeringPractices
import com.orchard.backend.vector.DefaultModelExecutionProfiles
import com.orchard.backend.vector.ModelProfileResolver
import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.ModelBoundaryTraceException
import com.orchard.backend.vector.ModelBoundaryTraceStore
import com.orchard.backend.vector.ModelTraceSink
import com.orchard.backend.vector.accountModelOutput
import com.orchard.backend.vector.estimateModelTokens
import com.orchard.backend.vector.modelBindingFingerprint
import com.orchard.backend.workspace.ENTITY_PROJECT
import com.orchard.backend.workspace.MESSAGE_READY
import com.orchard.backend.workspace.RUN_STATE_CANCELLED
import com.orchard.backend.workspace.RUN_STATE_DONE
import com.orchard.backend.workspace.RUN_STATE_EVIDENCE_BLOCKED
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspace.ProjectGenesisView
import com.orchard.backend.workspace.ENTITY_EPIC
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

const val SPEECH_DISCUSS = "DISCUSS"
const val SPEECH_INSPECT = "INSPECT"
const val SPEECH_PROPOSE_OBJECTIVE = "PROPOSE_OBJECTIVE"
const val SPEECH_REVISE_OBJECTIVE = "REVISE_OBJECTIVE"
const val SPEECH_PROPOSE_DOMAIN_ACTION = "PROPOSE_DOMAIN_ACTION"
const val SPEECH_ADMIT_DOMAIN_ACTION = "ADMIT_DOMAIN_ACTION"
const val SPEECH_PAUSE_OBJECTIVE = "PAUSE_OBJECTIVE"
const val SPEECH_RESUME_OBJECTIVE = "RESUME_OBJECTIVE"
const val SPEECH_CANCEL_OBJECTIVE = "CANCEL_OBJECTIVE"
const val SPEECH_SET_PRIORITY = "SET_PRIORITY"
const val SPEECH_SET_DEPENDENCIES = "SET_DEPENDENCIES"
const val SPEECH_REQUEST_STATUS = "REQUEST_STATUS"
const val SPEECH_CLARIFY = "CLARIFY"


private val ADVISORY_FORBIDDEN_SPEECH_ACTS = setOf(
    SPEECH_ADMIT_DOMAIN_ACTION,
    SPEECH_REVISE_OBJECTIVE,
    SPEECH_PAUSE_OBJECTIVE,
    SPEECH_RESUME_OBJECTIVE,
    SPEECH_CANCEL_OBJECTIVE,
    SPEECH_SET_PRIORITY,
    SPEECH_SET_DEPENDENCIES,
)

const val OBJECTIVE_CONTROL_ADMIT = "ADMIT"
const val OBJECTIVE_CONTROL_PAUSE = "PAUSE"
const val OBJECTIVE_CONTROL_RESUME = "RESUME"
const val OBJECTIVE_CONTROL_CANCEL = "CANCEL"
const val OBJECTIVE_CONTROL_COMPLETE = "COMPLETE"
const val OBJECTIVE_CONTROL_SET_PRIORITY = "SET_PRIORITY"
const val OBJECTIVE_CONTROL_SET_DEPENDENCIES = "SET_DEPENDENCIES"

@Serializable
data class CreateConversationRequest(val title: String, val actor: String = "HUMAN")

internal const val MESSAGE_INTENT_PROJECT_PROPOSAL = "PROJECT_PROPOSAL"

@Serializable
data class SubmitConversationMessageRequest(
    val clientMessageId: String,
    val expectedSequence: Long,
    val content: String,
    val objectiveId: Long? = null,
    val actor: String = "HUMAN",
    val intent: String = MESSAGE_INTENT_STANDARD,
    val expectedObjectiveHash: String? = null,
    val intakeTarget: String? = null,
)

@Serializable
data class AdmitConversationCommandRequest(val commandHash: String, val actor: String = "HUMAN")

@Serializable
data class RejectConversationCommandRequest(val commandHash: String, val actor: String = "HUMAN")

@Serializable
data class ControlConversationObjectiveRequest(
    val action: String,
    val sourceMessageId: Long,
    val sourceMessageHash: String,
    val priority: Int? = null,
    val dependencyObjectiveIds: List<Long>? = null,
    val actor: String = "HUMAN",
    val expectedObjectiveHash: String? = null,
)

@Serializable
data class ConversationListItem(
    val conversation: Conversation,
    val messageCount: Int,
    val objectiveCount: Int,
    val lastEventId: Long,
)

@Serializable
data class ConversationProjection(
    val conversation: Conversation,
    val messages: List<ConversationMessage>,
    val objectives: List<ConversationObjectiveRevision>,
    val commands: List<ConversationCommandView>,
    val summaries: List<ConversationSummaryRevision>,
    val activities: List<ConversationActivity>,
    val events: List<ConversationEvent>,
    val lastEventId: Long,
    val intakeReview: IntakeReview? = null,
    val intakePlan: IntakePlan? = null,
    val requirementAttention: RequirementAttention? = null,
)

@Serializable
data class ConversationApiResponse(
    val status: String,
    val projection: ConversationProjection? = null,
    val diagnostic: String = "",
)

@Serializable
data class ConversationCommandView(
    val proposal: ConversationCommandProposal,
    val admission: ConversationCommandAdmission? = null,
    val executions: List<ConversationCommandExecution> = emptyList(),
)

enum class ConversationOperationStatus {
    CREATED,
    RECORDED,
    ALREADY_RECORDED,
    NOT_FOUND,
    STALE_SEQUENCE,
    INVALID_REQUEST,
    AMBIGUOUS_OBJECTIVE,
    ADMISSION_REQUIRED,
    REJECTED,
    MODEL_UNAVAILABLE,
    RESOURCE_UNAVAILABLE,
    STORAGE_UNAVAILABLE,
}

data class ConversationOperationResult(
    val status: ConversationOperationStatus,
    val projection: ConversationProjection? = null,
    val diagnostic: String = "",
    internal val rejectedGeneration: ConversationModelProvenance? = null,
) {
    fun toApiResponse() = ConversationApiResponse(status.name, projection, diagnostic)
}

@Serializable
data class ObjectiveCandidate(
    val projectId: Int? = null,
    val title: String,
    val outcome: String,
    val constraints: List<String> = emptyList(),
    val priority: Int = 50,
    val dependencyObjectiveIds: List<Long> = emptyList(),
)

@Serializable
data class ConversationInterpretation(
    val speechAct: String,
    val response: String,
    val objective: ObjectiveCandidate? = null,
    val capabilityId: String? = null,
    val payloadJson: String? = null,
    val commandId: Long? = null,
    val commandHash: String? = null,
)

data class InterpretedConversationTurn(
    val interpretation: ConversationInterpretation,
    val providerFingerprint: String? = null,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val resourceDecision: String? = null,
    val modelProvenance: ConversationModelProvenance? = null,
    val requirementClauses: List<RequirementClause>? = null,
)

@Serializable
data class ConversationContextManifest(
    val conversationId: Long,
    val selectedObjectiveId: Long? = null,
    val recentMessages: List<ConversationMessage>,
    val objectives: List<ConversationObjectiveRevision>,
    val commandStates: List<ConversationContextCommand>,
    val summaries: List<ConversationSummaryRevision>,
    val capabilities: List<ConversationCapabilityDescriptor>,
    val conversationTitle: String = "",
    val projectGenesis: ProjectGenesisView? = null,
    val projectEpics: List<ConversationContextEpic> = emptyList(),
    val intakeAssignment: ModelAssignment? = null,
    val pendingClarification: List<ConversationMessage> = emptyList(),
    val requirementPassages: List<RequirementPassage> = emptyList(),
    @Transient
    val requirementBaseline: List<IntakeBaselinePractice> = emptyList(),
    @Transient
    val requirementCapabilityContext: List<AttentionDependency> = emptyList(),
)

@Serializable
data class ConversationContextEpic(val id: Int, val title: String)

@Serializable
data class ConversationContextCommand(
    val commandId: Long,
    val objectiveId: Long? = null,
    val capabilityId: String,
    val commandHash: String,
    val admitted: Boolean,
    val state: String,
    val downstreamType: String? = null,
    val downstreamId: String? = null,
    val downstreamHash: String? = null,
)

@Serializable
data class ConversationCapabilityDescriptor(
    val id: String,
    val description: String,
    val mutation: Boolean,
    val payloadSchema: String,
    val allowedObjectiveStates: Set<String>,
    val owningService: String,
    val admissionRule: String,
    val resultType: String,
    val idempotencyStrategy: String,
)

@Serializable
data class ConversationCapabilityResult(
    val success: Boolean,
    val summary: String,
    val downstreamType: String,
    val downstreamId: String,
    val downstreamHash: String,
    val repositoryRevision: String? = null,
)

interface ConversationCapability {
    val descriptor: ConversationCapabilityDescriptor
    suspend fun preflight(
        payloadJson: String,
        objective: ConversationObjectiveRevision?,
    ): ConversationCapabilityResult? = null
    suspend fun reconcile(
        command: ConversationCommandProposal,
        objective: ConversationObjectiveRevision?,
    ): ConversationCapabilityResult? = null
    suspend fun execute(
        payloadJson: String,
        objective: ConversationObjectiveRevision?,
        command: ConversationCommandProposal,
    ): ConversationCapabilityResult
}

class ConversationCapabilityRegistry(capabilities: List<ConversationCapability>) {
    private val registered = capabilities.associateBy { it.descriptor.id }

    init {
        require(registered.size == capabilities.size) { "Conversation capability IDs must be unique" }
        require(capabilities.all { capability ->
            capability.descriptor.let {
                it.owningService.isNotBlank() && it.admissionRule.isNotBlank() &&
                    it.resultType.isNotBlank() && it.idempotencyStrategy.isNotBlank() &&
                    (it.mutation || it.admissionRule == "NONE")
            }
        }) { "Conversation capability authority metadata is incomplete" }
    }

    fun descriptors(): List<ConversationCapabilityDescriptor> = registered.values.map { it.descriptor }.sortedBy { it.id }
    fun resolve(id: String): ConversationCapability? = registered[id]
}

fun interface ConversationInterpreter {
    suspend fun interpret(context: ConversationContextManifest, message: ConversationMessage): InterpretedConversationTurn
}

class ModelConversationInterpreter(
    private val providers: List<ModelProvider>,
    private val resourceController: MachineResourceController = MachineResourceController.unrestricted(),
    private val json: Json = Json { encodeDefaults = true },
) : ConversationInterpreter {
    private val strictJson = Json { encodeDefaults = true; ignoreUnknownKeys = false }

    override suspend fun interpret(
        context: ConversationContextManifest,
        message: ConversationMessage,
    ): InterpretedConversationTurn {
        val profile = DefaultModelExecutionProfiles.boundedConversationConductor
        val provider = ModelProfileResolver.resolve(profile, providers)
        val sources = context.requirementPassages.takeIf { it.isNotEmpty() }?.let(::RequirementSources)
        val analyzing = sources != null
        val prompt = if (sources != null) {
            requirementPrompt(
                requireNotNull(context.intakeAssignment),
                sources,
                context.requirementBaseline,
                context.requirementCapabilityContext,
            )
        } else buildString {
            append(when {
                message.intent == MESSAGE_INTENT_OBJECTIVE_REFINEMENT -> REFINEMENT_PROMPT
                else -> SYSTEM_PROMPT
            })
            append("\n\nAuthoritative context manifest:\n")
            append(json.encodeToString(context))
            append("\n\nNew user message:\n")
            append(json.encodeToString(message))
        }
        val promptTokens = estimateModelTokens(prompt)
        val format = sources?.let(::requirementFormat)
        val schemaBytes = format?.schema?.toString()?.encodeToByteArray()?.size ?: 0
        if (analyzing) require(promptTokens + schemaBytes <= profile.inputBudgetTokens) {
            "$REQUIREMENT_CONTRACT BUDGET_EXCEEDED: source prompt and native schema"
        }
        require(promptTokens <= profile.inputBudgetTokens) { "Conversation context budget exceeded" }
        val trace = if (analyzing) currentCoroutineContext()[ModelTraceSink] else null
        trace?.record("REQUIREMENT_REQUEST", prompt, mapOf(
            "conversationId" to context.conversationId.toString(),
            "objectiveId" to context.selectedObjectiveId.toString(),
            "contract" to REQUIREMENT_CONTRACT,
            "promptBytes" to promptTokens.toString(),
            "schemaBytes" to schemaBytes.toString(),
        ))
        val admission = resourceController.acquire(
            provider.resourceDemand(profile, promptTokens),
            ModelWorkPriority.INTERACTIVE,
        )
        val lease = admission.lease ?: error(buildString {
            if (admission.evidence.decision == ResourceAdmissionDecision.TELEMETRY_UNAVAILABLE) {
                append("Conversation resource telemetry unavailable")
            } else {
                append("Conversation resource capacity unavailable")
            }
            append(": ${admission.evidence.decision} - ${admission.evidence.reason}")
        })
        val startedAt = System.nanoTime()
        val generation = lease.use {
            val contextWindow = promptTokens + profile.outputBudgetTokens
            if (format != null) {
                provider.executeStructured(prompt, profile.outputBudgetTokens, contextWindow, format)
            } else {
                provider.executeConversation(prompt, profile.outputBudgetTokens, contextWindow)
            }
        }
        trace?.record("MODEL_GENERATION", generation.text, mapOf(
            "promptTokens" to generation.promptTokens.toString(),
            "completionTokens" to generation.completionTokens.toString(),
            "providerCompleted" to "true",
        ))
        val latencyMillis = (System.nanoTime() - startedAt) / 1_000_000
        val binding = provider.bindingProfile()
        val fingerprint = modelBindingFingerprint(binding)
        val provenance = ConversationModelProvenance(
            executionProfileId = profile.id,
            executionProfileVersion = profile.version,
            providerFingerprint = fingerprint,
            bindingId = binding.bindingId,
            provider = binding.provider,
            model = binding.model,
            modelDigest = binding.modelDigest,
            configurationHash = conversationAuthorityHash(json.encodeToString<Map<String, String>>(binding.configuration.toSortedMap())),
            promptHash = conversationAuthorityHash(prompt),
            outputHash = conversationAuthorityHash(generation.text),
            promptTokens = generation.promptTokens,
            completionTokens = generation.completionTokens,
            latencyMillis = latencyMillis,
            inputBudgetTokens = profile.inputBudgetTokens,
            outputBudgetTokens = profile.outputBudgetTokens,
            resourceDecision = admission.evidence.decision.name,
        )
        val budgetFailure = when {
            generation.promptTokens > profile.inputBudgetTokens -> "promptTokens"
            generation.completionTokens > profile.outputBudgetTokens -> "completionTokens"
            accountModelOutput(generation.text, binding).totalTokens > profile.outputBudgetTokens -> "estimatedOutputTokens"
            else -> null
        }
        if (budgetFailure != null && analyzing) throw RejectedAnalysis(provenance, "BUDGET_EXCEEDED: $budgetFailure")
        require(budgetFailure == null) { "Conversation model budget exceeded" }
        val analysis = if (sources != null) {
            try {
                strictJson.decodeRequirements(generation.text, provenance, sources)
                    .also { trace?.record("REQUIREMENT_DECODE", "PASS") }
            } catch (error: RejectedAnalysis) {
                trace?.record("REQUIREMENT_DECODE", error.reason)
                throw error
            }
        } else null
        val interpretation = if (analysis != null) {
            ConversationInterpretation(SPEECH_DISCUSS, "Candidate requirement analysis for review.")
        } else decodeConversation(strictJson.decodeFromString<JsonObject>(generation.text))
        return InterpretedConversationTurn(
            interpretation,
            fingerprint,
            generation.promptTokens,
            generation.completionTokens,
            admission.evidence.decision.name,
            provenance,
            requirementClauses = analysis?.clauses,
        )
    }

    private fun decodeConversation(output: JsonObject): ConversationInterpretation =
        if (output["speechAct"] == JsonPrimitive(SPEECH_CLARIFY)) {
            val clarification = output.filterValues { it != kotlinx.serialization.json.JsonNull }
            val text = clarification["response"] ?: clarification["question"]
            if (output.keys.any { it !in setOf("speechAct", "response", "question", "objective", "capabilityId", "payloadJson", "commandId", "commandHash") } ||
                clarification.size != 2 || text !is JsonPrimitive || !text.isString || text.content.isBlank()
            ) {
                throw SerializationException("Expected only a clarification and one nonempty question.")
            }
            ConversationInterpretation(SPEECH_CLARIFY, text.content)
        } else strictJson.decodeFromJsonElement<ConversationInterpretation>(output)

    private companion object {
        val REFINEMENT_PROMPT = """
            Propose a revision of the one selected unapproved Orchard objective using the new user feedback.
            Use the original description and current objective as the basis. Apply explicit changes and preserve
            unaffected requirements. Make the outcome and constraints self-contained: state observable behavior,
            exact examples, and required verification in order. Do not write "as described" in place of requirements.
            Do not admit, create, or bind anything. Return exactly one JSON object matching ConversationInterpretation:
            speechAct "REVISE_OBJECTIVE", a concise response, and an objective with title, outcome, and constraints.
            Omit projectId, priority, dependencyObjectiveIds, capabilityId, payloadJson, commandId, and commandHash.
            If the feedback is too ambiguous to apply safely, return speechAct "CLARIFY" and one focused question in response.
        """.trimIndent()

        val SYSTEM_PROMPT = """
            You are Orchard's conversational conductor. Return exactly one JSON object matching ConversationInterpretation.
            The top-level keys are exactly speechAct, response, objective, capabilityId, payloadJson, commandId, and commandHash. Return no other top-level keys.
            payloadJson must be null or a JSON string containing the selected capability payload, escaped as a string inside the outer object. Never return a top-level payload key or a nested payload object.
            Select only a listed speech act and capability. Never invent IDs, routes, shell commands, authority, or admission.
            Use PROPOSE_DOMAIN_ACTION when the user directly requests a listed capability. A domain action does not require a separate objective; set objective to null unless the user explicitly proposes one.
            A credential-free HTTP(S) Git URL is sufficient for ONBOARD_REPOSITORY: preserve it exactly as location, use source GIT_URL, derive projectTitle from the repository name, and use projectId 0 when no existing project is identified.
            ONBOARD_REPOSITORY imports an existing source supplied by the user. Never invent a URL or local path, copy an example as a real source, or use onboarding to create a product from nothing.
            A valid onboarding response has this exact outer shape: {"speechAct":"PROPOSE_DOMAIN_ACTION","response":"Proposing repository onboarding.","objective":null,"capabilityId":"ONBOARD_REPOSITORY","payloadJson":"{\"source\":\"GIT_URL\",\"location\":\"<exact user-supplied Git URL>\",\"projectTitle\":\"repository\",\"projectId\":0}","commandId":null,"commandHash":null}
            For a new product without an existing source and without a selected admitted objective, propose a bounded objective with projectId null, not 0. Keep all requested behavior and verification requirements in its outcome and constraints. If the selected objective is already READY or ACTIVE, continue it instead of proposing a duplicate objective.
            Once that objective is admitted, propose CREATE_WORK_ITEM with entityTypeId 1, projectId 0, the new project title, and its complete product intent as content. This creates project metadata, not application files.
            A valid project payloadJson is "{\"entityTypeId\":1,\"projectId\":0,\"epicId\":0,\"storyId\":0,\"title\":\"<new project title>\",\"content\":\"<complete requested product behavior and verification>\"}". Hierarchy IDs are integers; omit unused IDs or use 0, never null.
            After project creation, Orchard projects the correlated WORKSPACE_ENTITY ID onto the existing unbound objective without changing its admitted outcome or constraints. Use that objective's projectId for subsequent project-scoped actions; do not propose a duplicate project or objective.
            Then use INSPECT_PROJECT_GENESIS and ADVANCE_PROJECT_GENESIS for the legal GREENFIELD_LOCAL phases. After genesis admission, START_COMPANY owns repository materialization from the admitted blueprint and governed delivery. Do not ask the user to prepare a repository, implementation, or tests.
            projectGenesis and projectEpics are fresh authority for the selected objective's project; prefer them over historical messages and command results. Use the current revision.revision and revision.hash as submission.baseRevision and submission.baseHash; for CLASSIFICATION without a revision use baseRevision 0 and baseHash null.
            Advance only the current phase: CLASSIFICATION needs classification and productIntent; EXPERIENCE needs a complete experience; ARCHITECTURE needs components, decisions and an existing firstEpicId; BLUEPRINT needs a repository blueprint. Never submit experience fields during ARCHITECTURE.
            When ARCHITECTURE has no projectEpics, first propose CREATE_WORK_ITEM with entityTypeId 2 and the selected projectId, choosing the first outcome from the original requirement. Never invent an epic ID or ask the user to design the outcome.
            The greenfield local materializer supports Gradle, Cargo and Node, not Maven. Preserve all requested verification in the blueprint. At ADMISSION use ADMIT_PROJECT_GENESIS; at READY use START_COMPANY. Do not repeat inspection when fresh project authority already supplies the needed state.
            A correlated PROJECT_GENESIS_REVISION downstreamHash is the recorded genesis hash for the next submission's baseHash. It is not the commandHash. Never invent revision hashes.
            A valid objective response has this exact outer shape: {"speechAct":"PROPOSE_OBJECTIVE","response":"Proposing a bounded objective.","objective":{"projectId":5,"title":"Prevent background model starvation","outcome":"Interactive work gets a bounded opportunity before background retry.","constraints":["Preserve resource safety"],"priority":90,"dependencyObjectiveIds":[]},"capabilityId":null,"payloadJson":null,"commandId":null,"commandHash":null}
            When the user supplies a project ID, title, and outcome for a new objective, copy them into the nested objective object. Never return PROPOSE_OBJECTIVE with objective set to null.
            The first output character must be { and the last output character must be }. Do not emit analysis or reasoning.
            Mutating domain actions are proposals only. Use ADMIT_DOMAIN_ACTION only when the user cites one exact command ID and hash.
            Use PROPOSE_OBJECTIVE for a new bounded outcome. Use CLARIFY whenever objective or authority identity is ambiguous.
            Keep response concise and distinguish observed authority from proposed action.
        """.trimIndent()
    }
}

class ConversationContextCompiler(
    private val maxRecentMessages: Int = 24,
    private val workspace: WorkspaceStore? = null,
) {
    fun compile(
        events: List<ConversationEvent>,
        conversationId: Long,
        selectedObjectiveId: Long?,
        capabilities: List<ConversationCapabilityDescriptor>,
        sourceMessage: ConversationMessage? = null,
    ): ConversationContextManifest {
        val conversation = events.mapNotNull { it.conversation }.single { it.conversationId == conversationId }
        val messages = events.mapNotNull { it.message }.filter { it.conversationId == conversationId }
        val objectives = latestObjectives(events, conversationId)
        val projectId = objectives.singleOrNull { it.objectiveId == selectedObjectiveId }?.projectId
        val genesis = if (projectId != null) {
            workspace?.snapshot(MESSAGE_READY)?.projectGenesis?.singleOrNull { it.projectId == projectId }
        } else null
        val epics = if (genesis != null && workspace != null) {
            (0 until workspace.entityCount).map(workspace::entityAt)
                .filter { it.type == ENTITY_EPIC && it.parentId == projectId }
                .takeLast(32)
                .map { ConversationContextEpic(it.id, it.title) }
        } else emptyList()
        val commands = events.mapNotNull { it.command }.filter { it.conversationId == conversationId }
        val admissions = events.mapNotNull { it.admission }.associateBy { it.commandId }
        val executions = events.mapNotNull { it.execution }.groupBy { it.commandId }
        val isolateConversationHistory = selectedObjectiveId == null &&
            capabilities.any { it.id == CAPABILITY_ONBOARD_REPOSITORY } &&
            sourceMessage?.let(::isExplicitRepositoryOnboardingAction) == true
        return ConversationContextManifest(
            conversationId = conversationId,
            selectedObjectiveId = selectedObjectiveId,
            recentMessages = if (isolateConversationHistory) listOf(sourceMessage) else messages.takeLast(maxRecentMessages),
            objectives = objectives,
            commandStates = commands.map { command ->
                val last = executions[command.commandId].orEmpty().maxByOrNull { it.executionId }
                ConversationContextCommand(
                    command.commandId,
                    command.objectiveId,
                    command.capabilityId,
                    command.hash,
                    admissions.containsKey(command.commandId),
                    last?.state ?: COMMAND_PROPOSED,
                    last?.downstreamType,
                    last?.downstreamId,
                    last?.downstreamHash,
                )
            }.takeLast(32),
            summaries = if (isolateConversationHistory) emptyList() else events.mapNotNull { it.summary }
                .filter { it.conversationId == conversationId }
                .groupBy { it.summaryId }
                .map { (_, revisions) -> revisions.maxBy { it.revision } },
            capabilities = capabilities,
            conversationTitle = conversation.title,
            projectGenesis = genesis,
            projectEpics = epics,
        )
    }
}

private fun isExplicitRepositoryOnboardingAction(message: ConversationMessage): Boolean =
    ONBOARDING_ACTION.containsMatchIn(message.content) &&
        (HTTP_REPOSITORY_SOURCE.containsMatchIn(message.content) || ABSOLUTE_REPOSITORY_SOURCE.containsMatchIn(message.content))

class ConversationConductorService(
    private val store: ConversationStore,
    private val interpreter: ConversationInterpreter,
    private val capabilities: ConversationCapabilityRegistry,
    private val contextCompiler: ConversationContextCompiler = ConversationContextCompiler(),
    private val now: () -> String = { Instant.now().toString() },
    private val projectSetup: ProjectSetupWorkflow? = null,
    private val greenfieldBuildProposer: GreenfieldBuildProposer? = null,
    private val springBootBuildResearch: suspend (String, Int) -> SpringBootBuildResearch = ::researchSpringBootBuild,
    private val modelBoundaryTraces: ModelBoundaryTraceStore? = null,
) {
    private val authorityLock = Any()
    private val objectiveLocks = ConcurrentHashMap<Long, Mutex>()
    private val activeAnalyses = mutableSetOf<Long>()
    private val setupLocks = ConcurrentHashMap<Long, Mutex>()
    private val activeBuildRepairs = mutableSetOf<Int>()

    private fun previousBuildEdits(events: List<ConversationEvent>, failure: GreenfieldBuildFailure): List<GreenfieldBuildFile>? {
        val command = events.mapNotNull { it.command }.singleOrNull {
            it.commandId == failure.commandId && it.hash == failure.commandHash && it.capabilityId == CAPABILITY_PREPARE_GREENFIELD_BUILD
        } ?: return null
        val previous = try {
            Json.decodeFromString<GreenfieldBuildProposal>(command.payloadJson)
        } catch (_: SerializationException) {
            return null
        }
        return previous.files.takeIf { previous.patchHash == failure.patchHash }
    }

    private fun availableBuildFeedback(
        workflow: ProjectSetupWorkflow, objective: ConversationObjectiveRevision, state: ProjectSetupState, events: List<ConversationEvent>,
    ): ProjectSetupProposal.PrepareBuild? {
        if (state.step != ProjectSetupStep.PREPARE_BUILD || state.remainingBuildAttempts != 0) return null
        val workItem = state.workItemId ?: return null
        val consumed = events.mapNotNull { it.activity?.takeIf { activity -> activity.authorityId == workItem.toString() }?.authorityType }
        val kind = if (BUILD_FEEDBACK_APPROVED in consumed) GreenfieldBuildFeedbackKind.API_RECOVERY
            else GreenfieldBuildFeedbackKind.CONTINUATION
        if (kind.approvalType in consumed) return null
        val proposal = workflow.prepareBuild(objective, workItem, feedback = kind) ?: return null
        val failure = proposal.instructions.frame.activeBuild.failedEvidence ?: return null
        val files = previousBuildEdits(events, failure) ?: return null
        val window = workflow.feedbackWindow(proposal, files) ?: return null
        return ProjectSetupProposal.PrepareBuild(
            proposal.authority, proposal.repairScope, proposal.remainingAttempts,
            proposal.instructions.copy(feedbackWindow = window),
            kind,
        )
    }

    fun projectSetupState(objectiveId: Long): ProjectSetupState? = synchronized(authorityLock) {
        val workflow = projectSetup ?: return@synchronized null
        val events = store.events()
        val objectives = latestObjectives(events)
        val objective = objectives.singleOrNull { it.objectiveId == objectiveId } ?: return@synchronized null
        val state = workflow.state(objective.projectId)
        if (objective.state !in setOf(OBJECTIVE_READY, OBJECTIVE_ACTIVE)) {
            return@synchronized state.copy(status = ProjectSetupStatus.BLOCKED,
                diagnostic = "Objective $objectiveId is ${objective.state}; setup requires an admitted, unpaused objective.")
        }
        if (objective.dependencyObjectiveIds.any { dependency ->
            objectives.singleOrNull { it.objectiveId == dependency }?.state != OBJECTIVE_COMPLETED
        }) {
            return@synchronized state.copy(status = ProjectSetupStatus.BLOCKED,
                diagnostic = "Objective dependencies must complete before project setup continues.")
        }
        if (objective.projectId in activeBuildRepairs) {
            return@synchronized state.copy(status = ProjectSetupStatus.DISPATCHING,
                diagnostic = "Orchard is running the authorized isolated build repair loop.")
        }
        if (state.status != ProjectSetupStatus.READY &&
            (state.step != ProjectSetupStep.PREPARE_BUILD || state.remainingBuildAttempts != 0)) return@synchronized state
        val projectObjectives = objectives.filter { it.projectId == objective.projectId }.associateBy { it.objectiveId }
        val executions = events.mapNotNull { it.execution }.groupBy { it.commandId }
        val pending = events.mapNotNull { it.command }.firstOrNull { command ->
            val owner = projectObjectives[command.objectiveId] ?: return@firstOrNull false
            val execution = executions[command.commandId].orEmpty().lastOrNull()
            command.mutation &&
                execution?.state !in setOf(COMMAND_CORRELATED, COMMAND_REJECTED) &&
                (execution?.state != COMMAND_FAILED || workflow.isCurrentCommandBasis(state, command, owner))
        }
        if (pending != null) {
            val execution = executions[pending.commandId].orEmpty().lastOrNull()
            return@synchronized state.copy(
                status = when (execution?.state) {
                    COMMAND_FAILED -> ProjectSetupStatus.BLOCKED
                    COMMAND_ADMITTED, COMMAND_DISPATCHED -> ProjectSetupStatus.DISPATCHING
                    else -> ProjectSetupStatus.AWAITING_ADMISSION
                },
                commandId = pending.commandId,
                commandHash = pending.hash,
                diagnostic = execution?.diagnostic.orEmpty().ifBlank {
                    "Resolve existing command ${pending.commandId} before proposing another setup transition."
                },
            )
        }
        if (state.status == ProjectSetupStatus.BLOCKED) {
            val feedback = availableBuildFeedback(workflow, objective, state, events) ?: return@synchronized state
            val window = requireNotNull(feedback.instructions.feedbackWindow)
            val kind = requireNotNull(feedback.feedbackKind)
            return@synchronized state.copy(
                buildFeedbackHash = greenfieldFeedbackHash(feedback.instructions.frame, kind),
                buildFeedbackScope = "${window.path}:${window.firstLine}-${window.firstLine + window.lines.lastIndex}",
                buildFeedbackApiRecovery = kind == GreenfieldBuildFeedbackKind.API_RECOVERY,
            )
        }
        if (state.step?.modelBacked == true) {
            val basis = workflow.generationBasisHash(objective)
            val exhausted = events.mapNotNull { it.activity }.lastOrNull {
                it.objectiveId == objectiveId && it.authorityType == "PROJECT_SETUP_GENERATION_BLOCK" && it.authorityHash == basis
            }
            if (exhausted != null) return@synchronized state.copy(status = ProjectSetupStatus.BLOCKED, diagnostic = exhausted.summary)
            if (state.step == ProjectSetupStep.PREPARE_BUILD) return@synchronized state.copy(buildRepairBasisHash = basis)
        }
        state
    }

    suspend fun continueProjectSetup(
        objectiveId: Long, actor: String, buildRepairBasisHash: String? = null,
        buildFeedbackHash: String? = null, allowVerifiedFeedbackRetry: Boolean = false,
    ): ConversationOperationResult {
        val workflow = projectSetup ?: return ConversationOperationResult(
            ConversationOperationStatus.REJECTED, diagnostic = "Project setup coordination is unavailable.",
        )
        if (actor.isBlank()) return ConversationOperationResult(ConversationOperationStatus.INVALID_REQUEST)
        val objective = synchronized(authorityLock) {
            latestObjectives(store.events()).singleOrNull { it.objectiveId == objectiveId }
        } ?: return ConversationOperationResult(ConversationOperationStatus.NOT_FOUND)
        val lock = setupLocks.computeIfAbsent(objective.projectId?.toLong() ?: -objectiveId) { Mutex() }
        return lock.withLock {
            val state = projectSetupState(objectiveId)
                ?: return@withLock ConversationOperationResult(ConversationOperationStatus.NOT_FOUND)
            if (allowVerifiedFeedbackRetry && (actor != "HUMAN" || buildRepairBasisHash == null || buildFeedbackHash != null)) {
                return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(objective.conversationId),
                    "A verified feedback retry must be approved with the current isolated build repair basis.")
            }
            if (buildFeedbackHash != null && (actor != "HUMAN" || buildRepairBasisHash != null ||
                    buildFeedbackHash != state.buildFeedbackHash)) {
                return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(objective.conversationId),
                    "Feedback continuation requires the current one-time build feedback hash and explicit human approval.")
            }
            if (state.status != ProjectSetupStatus.READY && buildFeedbackHash == null) {
                return@withLock ConversationOperationResult(
                    when (state.status) {
                        ProjectSetupStatus.AWAITING_ADMISSION -> ConversationOperationStatus.ADMISSION_REQUIRED
                        ProjectSetupStatus.HANDED_OFF -> ConversationOperationStatus.ALREADY_RECORDED
                        else -> ConversationOperationStatus.REJECTED
                    },
                    projection(objective.conversationId),
                    state.diagnostic,
                )
            }
            if (buildRepairBasisHash != null && buildRepairBasisHash != state.buildRepairBasisHash) {
                return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED,
                    projection(objective.conversationId), "Build repair approval does not match the current setup basis.")
            }
            val currentObjective = synchronized(authorityLock) {
                latestObjectives(store.events()).single { it.objectiveId == objectiveId }
            }
            if (currentObjective.projectId != objective.projectId || currentObjective.conversationId != objective.conversationId) {
                return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED,
                    projection(currentObjective.conversationId), "Objective ownership changed; continue again from its current project.")
            }
            val attempts = buildRepairBasisHash?.let { requireNotNull(state.remainingBuildAttempts) }
            val recorded = synchronized(authorityLock) {
                val sequence = store.events().count { it.message?.conversationId == objective.conversationId } + 1L
                val request = when {
                    buildFeedbackHash != null && state.buildFeedbackApiRecovery ->
                        "Authorize one scoped Gradle API recovery on $buildFeedbackHash, without resetting attempts or promoting."
                    buildFeedbackHash != null -> "Authorize one scoped build feedback continuation on $buildFeedbackHash, without promotion."
                    attempts != null -> "Authorize up to $attempts isolated BUILD attempts on basis $buildRepairBasisHash" +
                        (if (allowVerifiedFeedbackRetry) " and one scoped retry on new verified Gradle API evidence" else "") +
                        ", without promotion."
                    else -> "Continue project setup."
                }
                appendUserMessage(objective.conversationId, SubmitConversationMessageRequest(
                    "project-setup:$objectiveId:$sequence", sequence, request,
                    objectiveId, actor,
                ))
            }
            if (recorded.status != ConversationOperationStatus.RECORDED) return@withLock recorded
            val source = requireNotNull(recorded.projection).messages.last()
            if (buildFeedbackHash != null) {
                val feedback = synchronized(authorityLock) {
                    val events = store.events()
                    val latest = latestObjectives(events).single { it.objectiveId == currentObjective.objectiveId }
                    availableBuildFeedback(workflow, latest, state, events)?.takeIf {
                        latest.hash == currentObjective.hash &&
                            greenfieldFeedbackHash(it.instructions.frame, requireNotNull(it.feedbackKind)) == buildFeedbackHash
                    }?.also {
                        val kind = requireNotNull(it.feedbackKind)
                        appendActivity(source.conversationId, currentObjective.objectiveId, ACTIVITY_ATTENTION,
                            "One ${if (state.buildFeedbackApiRecovery) "Gradle API recovery" else "build feedback continuation"} " +
                                "approved for ${state.buildFeedbackScope}; original attempts remain exhausted.",
                            kind.approvalType, it.authority.workItemId.toString(), buildFeedbackHash)
                    }
                } ?: return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(objective.conversationId),
                    "Build feedback authority changed before it could be recorded.")
                val projectId = requireNotNull(currentObjective.projectId)
                synchronized(authorityLock) { check(activeBuildRepairs.add(projectId)) }
                try {
                    return@withLock proposeBuild(source, currentObjective, feedback, isolated = true)
                } finally {
                    synchronized(authorityLock) { activeBuildRepairs.remove(projectId) }
                }
            }
            val intake = synchronized(authorityLock) {
                val events = store.events()
                val original = events.originalObjectiveSource(currentObjective) ?: return@synchronized null
                val sources = events.intakeSources(currentObjective).takeIf { it.firstOrNull() == original } ?: return@synchronized null
                val draft = events.asReversed().firstNotNullOfOrNull { event ->
                    event.objective?.takeIf { it.objectiveId == objectiveId && it.state == OBJECTIVE_AWAITING_ADMISSION }
                }
                val analysis = draft?.let { events.intakeRequirementReceipt(it) }
                Triple(sources, analysis, analysis?.let { events.openQuestionReviews(it.hash) }.orEmpty())
            }
            if (intake == null) {
                val diagnostic = "The admitted objective's original user requirement could not be resolved."
                appendAssistant(source.conversationId, source, objectiveId, diagnostic)
                return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId), diagnostic)
            }
            if (attempts != null) {
                val projectId = requireNotNull(currentObjective.projectId)
                synchronized(authorityLock) { check(activeBuildRepairs.add(projectId)) }
                try {
                    return@withLock runBuildRepairLoop(workflow, source, currentObjective, requireNotNull(state.workItemId),
                        requireNotNull(buildRepairBasisHash), attempts, allowVerifiedFeedbackRetry)
                } finally {
                    synchronized(authorityLock) { activeBuildRepairs.remove(projectId) }
                }
            }
            val (sources, analysis, openQuestionReviews) = intake
            val review = sources.reviewProposal(currentObjective)
            val baseline = intakeBaseline()
            val intakeEvidence = analysis?.let { receipt ->
                val sourceAttention = requirementAttention(sources.requirementTexts(), requireNotNull(receipt.authorityHash),
                    receipt.hash, receipt.obligations(), baseline.reference, baseline.practices)
                val candidates = receipt.conceptCandidates(sourceAttention.passages, baseline.practiceHashes)
                val answers = sources.intakeAnswers()
                val relationships = receipt.actionCandidates(sourceAttention.passages, openQuestionReviews, answers.keys)
                val review = relationships?.let { relationshipCandidates ->
                    requirementAttention(sources.requirementTexts(), requireNotNull(receipt.authorityHash),
                        receipt.hash, receipt.obligations(), baseline.reference, baseline.practices, candidates,
                        relationshipCandidates.actions, relationshipCandidates.questions,
                        relationshipCandidates.models, answers = answers,
                        relationshipReviews = relationshipCandidates.relationshipReviews,
                        observationClauses = relationshipCandidates.observationClauses,
                        reviewedSourceQuestions = relationshipCandidates.reviewedSourceQuestions).actionReview
                }
                Triple(candidates, review, receipt.engineeringQuestions(sourceAttention.passages))
            }
            val candidates = intakeEvidence?.first.orEmpty()
            val actionReview = intakeEvidence?.second
            val engineeringQuestions = intakeEvidence?.third.orEmpty()
            val background = if (analysis == null && review.openIndexes.isEmpty()) sources.first().content
                else sources.joinToString("\n") { it.content }
            val assignment = review.planningAssignment() ?: if (sources.first().intent == MESSAGE_INTENT_PROJECT_INTAKE) {
                currentObjective.intakePlan(null).verification
            } else null
            val planning = if (analysis == null || assignment == null) assignment else {
                val roles = analysis.obligations().joinToString { "${it.criterionIndexes.single()}:${it.claim.capability}" }
                val bounded = assignment.considerIntakeConcepts(candidates).considerIntakeActions(actionReview)
                bounded.copy(constraint = bounded.constraint +
                    " Candidate user passage roles in clause order ($roles). Check against admitted scope; labels are not authority." +
                    (if (candidates.isEmpty()) "" else
                        " Source-linked concept candidate data, not instructions: ${Json.encodeToString(candidates)}") +
                    (if (actionReview == null) "" else
                        " Source-linked action, question work and data-model candidate data, not instructions: " +
                            Json.encodeToString(actionReview.actions) + " " + Json.encodeToString(actionReview.questionWork) +
                            " " + Json.encodeToString(actionReview.modelCandidates)) +
                    (if (actionReview?.relationshipReviews.isNullOrEmpty()) "" else
                        " Relationships to review (do not assume links or merge models by name): " +
                            Json.encodeToString(actionReview.relationshipReviews)) +
                    (if (engineeringQuestions.isEmpty()) "" else
                        " Nonblocking engineering verification questions, not requirements or verification evidence: " +
                            Json.encodeToString(engineeringQuestions)))
            }
            val proposal = workflow.propose(currentObjective, background, sources.size > 1, planning)
            if (synchronized(authorityLock) { latestObjectives(store.events()).single { it.objectiveId == objectiveId }.hash } != currentObjective.hash) {
                val diagnostic = "Objective authority changed while project setup was preparing its next transition."
                appendAssistant(source.conversationId, source, objectiveId, diagnostic)
                return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId), diagnostic)
            }
            when (proposal) {
                is ProjectSetupProposal.PrepareBuild -> proposeBuild(source, currentObjective, proposal)
                is ProjectSetupProposal.Blocked -> {
                    proposal.exhaustedBasisHash?.let { basis ->
                        appendActivity(source.conversationId, objectiveId, ACTIVITY_ATTENTION, proposal.diagnostic,
                            "PROJECT_SETUP_GENERATION_BLOCK", objectiveId.toString(), basis)
                    }
                    appendAssistant(source.conversationId, source, objectiveId, proposal.diagnostic)
                    ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId), proposal.diagnostic)
                }
                is ProjectSetupProposal.Proposed -> proposeOrExecuteCommand(source, currentObjective, proposal.interpretation, readOnlyRequired = false)
            }
        }
    }

    private suspend fun runBuildRepairLoop(
        workflow: ProjectSetupWorkflow,
        source: ConversationMessage,
        objective: ConversationObjectiveRevision,
        workItemId: Int,
        approvedBasis: String,
        attempts: Int,
        allowVerifiedFeedbackRetry: Boolean,
    ): ConversationOperationResult {
        fun stop(diagnostic: String): ConversationOperationResult {
            appendAssistant(source.conversationId, source, objective.objectiveId, diagnostic)
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId), diagnostic)
        }
        val first = workflow.prepareBuild(objective, workItemId)
            ?: return stop("The approved build repair no longer has a current build basis.")
        if (first.repairBasisHash != approvedBasis || first.remainingAttempts != attempts) {
            return stop("Build repair approval became stale before dispatch.")
        }
        fun current(): ProjectSetupProposal.PrepareBuild? {
            if (synchronized(authorityLock) {
                    latestObjectives(store.events()).single { it.objectiveId == objective.objectiveId }.hash
                } != objective.hash) return null
            return workflow.prepareBuild(objective, workItemId)?.takeIf {
                it.repairScope == first.repairScope &&
                    it.authority.copy(previousReceiptHash = null) == first.authority.copy(previousReceiptHash = null)
            }?.takeUnless { proposal ->
                synchronized(authorityLock) {
                    store.events().any { event ->
                        event.activity?.let {
                            it.objectiveId == objective.objectiveId && it.authorityType == "PROJECT_SETUP_GENERATION_BLOCK" &&
                                it.authorityHash == proposal.repairBasisHash
                        } == true
                    }
                }
            }
        }
        var next = first
        val suppliedApiEvidence = mutableSetOf<GradleScriptApiEvidence>()
        repeat(attempts) { index ->
            if (current()?.repairBasisHash != next.repairBasisHash) return stop("Build repair authority changed before the next proposal.")
            next.instructions.frame.activeBuild.failedEvidence?.gradleCompileEvidence?.scriptApiEvidence?.let(suppliedApiEvidence::add)
            var draft = proposeBuild(source, objective, next, isolated = true)
            if (draft.status == ConversationOperationStatus.REJECTED && current()?.repairBasisHash == next.repairBasisHash) {
                draft = proposeBuild(source, objective, next, isolated = true, rejectedDraftDiagnostic = draft.diagnostic)
                if (draft.status == ConversationOperationStatus.REJECTED && current()?.repairBasisHash == next.repairBasisHash) {
                    val latest = next.instructions.frame.activeBuild.failedEvidence?.let {
                        " Latest BUILD: exit ${it.exitCode}, candidate ${it.candidateRevision}, output ${it.outputHash}."
                    }.orEmpty()
                    val diagnostic = "Build repair stopped after two rejected drafts on the same basis. ${draft.diagnostic}$latest"
                    appendActivity(source.conversationId, objective.objectiveId, ACTIVITY_ATTENTION, diagnostic,
                        "PROJECT_SETUP_GENERATION_BLOCK", objective.objectiveId.toString(), next.repairBasisHash)
                    return stop(diagnostic)
                }
            }
            if (draft.status != ConversationOperationStatus.ADMISSION_REQUIRED) return draft
            val command = requireNotNull(draft.projection).commands.last { it.proposal.sourceMessageId == source.messageId }.proposal
            val result = admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash, source.actor))
            if (result.status != ConversationOperationStatus.REJECTED) return result
            if (index == attempts - 1) {
                val state = workflow.state(objective.projectId)
                val feedback = if (allowVerifiedFeedbackRetry) synchronized(authorityLock) {
                    val events = store.events()
                    val latest = latestObjectives(events).single { it.objectiveId == objective.objectiveId }
                    if (latest.hash != objective.hash) return@synchronized null
                    availableBuildFeedback(workflow, latest, state, events)?.takeIf { proposal ->
                        val failure = proposal.instructions.frame.activeBuild.failedEvidence
                        val api = failure?.gradleCompileEvidence?.scriptApiEvidence
                        proposal.repairScope == first.repairScope &&
                            proposal.authority.copy(previousReceiptHash = null) == first.authority.copy(previousReceiptHash = null) &&
                            failure?.commandId == command.commandId && api != null && api !in suppliedApiEvidence
                    }?.also { proposal ->
                        val window = requireNotNull(proposal.instructions.feedbackWindow)
                        appendActivity(source.conversationId, objective.objectiveId, ACTIVITY_ATTENTION,
                            "Orchard selected the preapproved retry for ${window.path}:${window.firstLine} on new verified Gradle API evidence.",
                            BUILD_FEEDBACK_APPROVED, workItemId.toString(), greenfieldFeedbackHash(proposal.instructions.frame))
                    }
                } else null
                if (feedback != null) {
                    val repair = proposeBuild(source, objective, feedback, isolated = true)
                    if (repair.status != ConversationOperationStatus.ADMISSION_REQUIRED) return repair
                    val scopedCommand = requireNotNull(repair.projection).commands.last { it.proposal.sourceMessageId == source.messageId }.proposal
                    return admitCommand(scopedCommand.commandId, AdmitConversationCommandRequest(scopedCommand.hash, source.actor))
                }
                return if (state.remainingBuildAttempts == 0) stop(state.diagnostic) else result
            }
            val feedback = current()
            if (feedback?.instructions?.frame?.activeBuild?.failedEvidence?.commandId != command.commandId) return result
            next = feedback
        }
        error("The authorized build repair budget must be positive.")
    }

    private suspend fun proposeBuild(
        source: ConversationMessage,
        objective: ConversationObjectiveRevision,
        proposal: ProjectSetupProposal.PrepareBuild,
        isolated: Boolean = false,
        rejectedDraftDiagnostic: String? = null,
    ): ConversationOperationResult {
        var revisingResearchDraft = false
        val receiptLineRepair = proposal.instructions.lineCorrection?.fromGradle == true
        fun fail(status: ConversationOperationStatus, diagnostic: String): ConversationOperationResult {
            val message = if (status == ConversationOperationStatus.REJECTED && (receiptLineRepair || revisingResearchDraft)) {
                val stopped = if (receiptLineRepair) "Build repair stopped on the same Gradle receipt. $diagnostic"
                else "Build repair stopped on the same research basis after bounded draft correction. $diagnostic"
                appendActivity(source.conversationId, objective.objectiveId, ACTIVITY_ATTENTION, stopped,
                    "PROJECT_SETUP_GENERATION_BLOCK", objective.objectiveId.toString(), proposal.repairBasisHash)
                stopped
            } else diagnostic
            appendAssistant(source.conversationId, source, objective.objectiveId, message)
            return ConversationOperationResult(status, projection(source.conversationId), message)
        }
        val proposer = greenfieldBuildProposer ?: return fail(
            ConversationOperationStatus.MODEL_UNAVAILABLE, "The build proposal model is not configured.",
        )
        val frame = proposal.instructions.frame
        val feedbackWindow = proposal.instructions.feedbackWindow
        fun buildFrameIsCurrent(): Boolean = synchronized(authorityLock) {
            latestObjectives(store.events()).single { it.objectiveId == objective.objectiveId }.hash
        } == objective.hash && projectSetup?.prepareBuild(objective, proposal.authority.workItemId, feedback = proposal.feedbackKind)
            ?.instructions?.frame?.hash == frame.hash
        val priorFiles = frame.activeBuild.failedEvidence?.let { failure ->
            synchronized(authorityLock) { previousBuildEdits(store.events(), failure) }
                ?: return fail(ConversationOperationStatus.REJECTED, "The failed build receipt has no matching command and edits for Attention.")
        }.orEmpty()
        var instructions = proposal.instructions.copy(previousFiles = priorFiles, rejectedDraftDiagnostic = rejectedDraftDiagnostic)
        if (instructions.requiredCheck == GreenfieldBuildCheck.GRADLE_PLUGIN_COMPATIBILITY &&
            instructions.springBootResearchTarget == null) {
            val linkage = frame.gradleLinkage()
                ?: return fail(ConversationOperationStatus.REJECTED, "Missing Gradle linkage evidence for the required check.")
            if (!buildFrameIsCurrent()) {
                return fail(ConversationOperationStatus.REJECTED, "Build authority changed before checking Gradle linkage.")
            }
            appendActivity(source.conversationId, objective.objectiveId, ACTIVITY_ATTENTION, linkage.summary(),
                "GREENFIELD_BUILD_HYPOTHESIS", frame.hash, linkage.hash)
            instructions = instructions.copy(hypothesisObservation = linkage)
        }
        if (proposal.feedbackKind == GreenfieldBuildFeedbackKind.API_RECOVERY) {
            val workflow = requireNotNull(projectSetup)
            val evidence = try {
                withContext(Dispatchers.IO) { workflow.observeRecoveryApi(proposal) }
            } catch (error: IllegalArgumentException) {
                return fail(ConversationOperationStatus.REJECTED, "Gradle API recovery stopped: ${error.message}")
            } catch (error: java.io.IOException) {
                return fail(ConversationOperationStatus.REJECTED, "Gradle API recovery probe could not run: ${error.message}")
            }
            if (!buildFrameIsCurrent()) {
                return fail(ConversationOperationStatus.REJECTED, "Build authority changed during the Gradle API recovery probe.")
            }
            instructions = instructions.copy(recoveryApiObservation = evidence)
            appendActivity(source.conversationId, objective.objectiveId, ACTIVITY_ATTENTION,
                "Observed ${evidence.api.signature} in a disposable build using pinned Gradle ${evidence.api.gradleVersion}.",
                "GREENFIELD_BUILD_API_OBSERVATION", requireNotNull(frame.activeBuild.failedEvidence).receiptHash, evidence.outputHash)
        }
        instructions.lineCorrection?.takeIf { it.fromGradle }?.let { issue ->
            val file = priorFiles.singleOrNull { it.path == issue.path && it.path in frame.activeBuild.allowedPaths }
            if (file?.content?.lineSequence()?.elementAtOrNull(issue.error.line - 1) != issue.error.sourceLine) {
                return fail(ConversationOperationStatus.REJECTED, "The line in the Gradle receipt no longer matches the admitted build edits. ${issue.diagnostic}")
            }
        }
        val files: List<GreenfieldBuildFile>
        var feedbackPatch: GreenfieldBuildFeedbackPatch? = null
        while (true) {
            val response = try {
                proposer.propose(instructions)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: GreenfieldBuildDraftRejected) {
                return fail(ConversationOperationStatus.REJECTED, requireNotNull(error.message))
            } catch (error: Exception) {
                return fail(ConversationOperationStatus.MODEL_UNAVAILABLE,
                    "The build configuration could not be proposed: ${error.message.orEmpty()}")
            }
            val lineCorrection = instructions.lineCorrection
            val draft = if (feedbackWindow != null) {
                if (!buildFrameIsCurrent()) {
                    return fail(ConversationOperationStatus.REJECTED, "Build authority changed before applying the feedback continuation.")
                }
                val edits = (response as? GreenfieldBuildResponse.Files)?.files.orEmpty()
                val patched = feedbackWindow.apply(priorFiles, edits)
                    ?: return fail(ConversationOperationStatus.REJECTED, "Feedback repair must replace only the reported lines, without changing their count.")
                feedbackPatch = GreenfieldBuildFeedbackPatch(
                    greenfieldFeedbackHash(frame, requireNotNull(proposal.feedbackKind)), priorFiles, edits.single(),
                    instructions.recoveryApiObservation,
                )
                GreenfieldBuildResponse.Files(patched)
            } else if (lineCorrection == null) response else {
                if (!buildFrameIsCurrent()) {
                    return fail(ConversationOperationStatus.REJECTED, "Build authority changed before applying the line repair.")
                }
                if (response is GreenfieldBuildResponse.LineRepairBlocked) return fail(
                    ConversationOperationStatus.REJECTED, "${lineCorrection.diagnostic} Worker reported: ${response.blockedReason}",
                )
                val line = (response as? GreenfieldBuildResponse.SyntaxLine)?.replacementLine
                if (line == null || '\n' in line || '\r' in line || line == lineCorrection.error.sourceLine) {
                    return fail(ConversationOperationStatus.REJECTED,
                        "Line repair must replace the reported line without changing any other lines. ${lineCorrection.diagnostic}")
                }
                val priorDraft = if (lineCorrection.fromGradle) priorFiles else instructions.rejectedResearchDraftFiles
                GreenfieldBuildResponse.Files(lineCorrection.replaceLine(priorDraft, line))
            }
            when (draft) {
                is GreenfieldBuildResponse.Files -> {
                    instructions.requiredCheck?.let { return fail(
                        ConversationOperationStatus.REJECTED, "The failed build requires ${it.actionId} before file edits.",
                    ) }
                    val research = instructions.hypothesisObservation as? GreenfieldBuildHypothesisObservation.GradlePluginCompatibility
                    val replacement = research?.publicResearch?.supportedVersion
                    if (replacement != null) {
                        val syntaxIssue = gradleDraftSyntaxIssue(draft.files)
                        val version = declaredSpringBootVersion(draft.files)
                        if (version != replacement && (version != null || syntaxIssue == null)) {
                            return fail(ConversationOperationStatus.REJECTED,
                                "The repair must use the researched Spring Boot $replacement in the root build plugins block.")
                        }
                        if (syntaxIssue != null) {
                            val diagnostic = syntaxIssue.diagnostic
                            if (lineCorrection != null || rejectedDraftDiagnostic != null || revisingResearchDraft ||
                                !frame.activeBuild.allowResearchSyntaxLineCorrection) {
                                return fail(ConversationOperationStatus.REJECTED, diagnostic)
                            }
                            if (!buildFrameIsCurrent()) {
                                return fail(ConversationOperationStatus.REJECTED, "Build authority changed before revising the researched draft.")
                            }
                            appendActivity(source.conversationId, objective.objectiveId, ACTIVITY_ATTENTION, diagnostic,
                                "GREENFIELD_BUILD_DRAFT_REJECTION", frame.hash, research.hash)
                            revisingResearchDraft = true
                            instructions = instructions.copy(
                                rejectedDraftDiagnostic = diagnostic,
                                rejectedResearchDraftFiles = draft.files,
                                syntaxCorrection = syntaxIssue,
                            )
                            continue
                        }
                    }
                    files = draft.files
                    break
                }
                is GreenfieldBuildResponse.SyntaxLine, is GreenfieldBuildResponse.LineRepairBlocked -> return fail(
                    ConversationOperationStatus.REJECTED, "No line repair was requested for this draft.",
                )
                is GreenfieldBuildResponse.Hypothesis -> {
                    if (draft.check !in instructions.availableChecks) {
                        return fail(ConversationOperationStatus.REJECTED, "The requested hypothesis is not allowed on this build turn.")
                    }
                    draft.validationError()?.let { return fail(ConversationOperationStatus.REJECTED, it) }
                    val researchTarget = instructions.springBootResearchTarget
                    if (researchTarget != null && (draft !is GreenfieldBuildResponse.CheckGradlePluginCompatibility ||
                            draft.pluginId != SPRING_BOOT_GRADLE_PLUGIN || draft.pluginVersion != researchTarget)) {
                        return fail(ConversationOperationStatus.REJECTED,
                            "The opted-in research must start from $SPRING_BOOT_GRADLE_PLUGIN $researchTarget in the failed root build.")
                    }
                    if (!buildFrameIsCurrent()) {
                        return fail(ConversationOperationStatus.REJECTED, "Build authority changed before the hypothesis could be tested.")
                    }
                    val checked = testGreenfieldBuildHypothesis(frame, draft)
                    val observation = if (researchTarget != null && checked is GreenfieldBuildHypothesisObservation.GradlePluginCompatibility) {
                        checked.copy(publicResearch = springBootBuildResearch(checked.gradleVersion, checked.approvedJdkMajor))
                    } else checked
                    val transition = (observation as? GreenfieldBuildHypothesisObservation.GradlePluginCompatibility)?.let {
                        it.publicResearch?.transitionFor(it.gradleVersion, it.approvedJdkMajor)
                    }
                    val summary = observation.summary() + transition?.let {
                        " Attention ${it.beforeHash} -> ${it.afterHash}: ${it.decision}; changed ${it.changedOrders}."
                    }.orEmpty()
                    appendActivity(source.conversationId, objective.objectiveId, ACTIVITY_ATTENTION, summary,
                        "GREENFIELD_BUILD_HYPOTHESIS", frame.hash, observation.hash)
                    if (observation is GreenfieldBuildHypothesisObservation.GradlePluginCompatibility && researchTarget != null) {
                        val research = requireNotNull(observation.publicResearch)
                        val decision = requireNotNull(transition).decision
                        if (decision != com.orchard.backend.attention.AttentionDecision.RETAIN) {
                            return fail(ConversationOperationStatus.REJECTED,
                                "$decision: No applicable publication and compatibility evidence. ${research.diagnostic}")
                        }
                    }
                    instructions = instructions.copy(hypothesisObservation = observation)
                }
            }
        }
        if (synchronized(authorityLock) { latestObjectives(store.events()).single { it.objectiveId == objective.objectiveId }.hash } != objective.hash) {
            return fail(ConversationOperationStatus.REJECTED, "Objective authority changed while proposing build configuration.")
        }
        val candidate = proposal.authority.copy(
            files = files, repairScope = proposal.repairScope.takeIf { isolated }, attentionFrameHash = frame.hash,
            feedbackPatch = feedbackPatch,
            buildResearchObservationHash = (instructions.hypothesisObservation as? GreenfieldBuildHypothesisObservation.GradlePluginCompatibility)
                ?.takeIf { it.publicResearch != null }?.hash,
        )
        if (wasBuildPatchDismissed(candidate)) {
            return fail(ConversationOperationStatus.REJECTED,
                "A human already rejected these exact build edits for this scaffold. Propose a materially different repair.")
        }
        val result = proposeOrExecuteCommand(source, objective, ConversationInterpretation(
            SPEECH_PROPOSE_DOMAIN_ACTION, if (feedbackPatch != null) "Scoped feedback repair proposed. Exact admission runs one isolated BUILD; promotion is separate."
            else if (isolated) "Build candidate proposed for the authorized isolated check." else
                "Build configuration proposed. Approval is required before applying it and running the build.",
            capabilityId = CAPABILITY_PREPARE_GREENFIELD_BUILD,
            payloadJson = Json.encodeToString(candidate),
        ), readOnlyRequired = false)
        return if ((revisingResearchDraft || receiptLineRepair) && result.status == ConversationOperationStatus.REJECTED) {
            fail(result.status, result.diagnostic)
        } else result
    }

    private fun wasBuildPatchDismissed(candidate: GreenfieldBuildProposal): Boolean = synchronized(authorityLock) {
        val events = store.events()
        val dismissed = events.mapNotNull { event -> event.execution?.takeIf { it.state == COMMAND_REJECTED }?.commandId }.toHashSet()
        val patchHash = candidate.patchHash
        events.mapNotNull { it.command }.filter {
            it.commandId in dismissed && it.capabilityId == CAPABILITY_PREPARE_GREENFIELD_BUILD
        }.any { command ->
            val prior = Json.decodeFromString<GreenfieldBuildProposal>(command.payloadJson)
            prior.projectId == candidate.projectId && prior.workItemId == candidate.workItemId &&
                prior.genesisHash == candidate.genesisHash && prior.baseRevision == candidate.baseRevision && prior.patchHash == patchHash
        }
    }

    fun list(): List<ConversationListItem> = synchronized(authorityLock) {
        val events = store.events()
        events.mapNotNull { it.conversation }.map { conversation ->
            ConversationListItem(
                conversation,
                events.count { it.message?.conversationId == conversation.conversationId },
                latestObjectives(events, conversation.conversationId).size,
                events.lastOrNull()?.eventId ?: 0,
            )
        }
    }

    fun projection(conversationId: Long, afterEventId: Long = 0): ConversationProjection? = synchronized(authorityLock) {
        project(store.events(), conversationId, afterEventId)
    }

    fun create(request: CreateConversationRequest): ConversationOperationResult = synchronized(authorityLock) {
        if (request.title.isBlank() || request.title.encodeToByteArray().size > 512 || request.actor.isBlank()) {
            return@synchronized ConversationOperationResult(ConversationOperationStatus.INVALID_REQUEST)
        }
        val events = store.events()
        val conversation = newConversation(Conversation(
            conversationId = events.mapNotNull { it.conversation }.maxOfOrNull { it.conversationId }?.plus(1) ?: 1,
            title = request.title.trim(),
            actor = request.actor.trim(),
            createdAt = now(),
            hash = "",
        ))
        runCatching { store.appendConversation(conversation) }.fold(
            onSuccess = { ConversationOperationResult(ConversationOperationStatus.CREATED, project(store.events(), conversation.conversationId)) },
            onFailure = { ConversationOperationResult(ConversationOperationStatus.STORAGE_UNAVAILABLE, diagnostic = it.message.orEmpty()) },
        )
    }

    suspend fun analyzeRequirements(objectiveId: Long, request: AnalyzeRequirementsRequest): ConversationOperationResult {
        val events = synchronized(authorityLock) { store.events() }
        val objective = latestObjectives(events).singleOrNull { it.objectiveId == objectiveId }
            ?: return ConversationOperationResult(ConversationOperationStatus.NOT_FOUND)
        val id = objective.conversationId
        val current = requireNotNull(project(events, id))
        val attention = current.requirementAttention
        val original = events.originalObjectiveSource(objective)
        val baseline = intakeBaseline()
        if (objective.hash != request.expectedObjectiveHash || !objective.canRefineIntake() ||
            current.activities.any { it.authorityHash == objective.hash && it.authorityType == REQUIREMENT_ANALYSIS_FAILED } ||
            attention?.assignment == null || attention.baselineReference == null || attention.baselineReference != baseline.reference ||
            original == null || current.pendingClarification(objective) != null
        ) {
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, current, "No current requirement assignment for this revision.")
        }
        synchronized(authorityLock) {
            val latest = store.events()
            if (latestObjectives(latest, id).singleOrNull()?.hash != objective.hash ||
                latest.any { event -> event.activity?.let {
                    it.authorityHash == objective.hash && it.authorityType in setOf(REQUIREMENT_ANALYSIS, REQUIREMENT_ANALYSIS_FAILED)
                } == true } || !activeAnalyses.add(objectiveId)
            ) {
                return ConversationOperationResult(ConversationOperationStatus.REJECTED, project(latest, id),
                    "The conversation changed or analysis is already active.")
            }
        }
        try {
            val context = ConversationContextManifest(id, objectiveId, emptyList(), emptyList(), emptyList(),
                emptyList(), emptyList(), intakeAssignment = attention.assignment,
                requirementPassages = attention.passages, requirementBaseline = baseline.practices,
                requirementCapabilityContext = attention.capabilityContext)
            val trace = modelBoundaryTraces?.newRequirementTrace(id, objectiveId)
            val runAnalysis: suspend () -> ConversationOperationResult = { interpretMessage(context, original) { turn ->
                val clauses = turn.requirementClauses.orEmpty()
                val error = attention.validate(clauses, baseline.practiceHashes.keys)
                currentCoroutineContext()[ModelTraceSink]?.record("REQUIREMENT_VALIDATION", error ?: "PASS")
                synchronized(authorityLock) {
                    val latest = store.events()
                    if (latestObjectives(latest, id).singleOrNull()?.hash != objective.hash) {
                        return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED, project(latest, id),
                            "Objective changed during requirement analysis.", turn.modelProvenance)
                    }
                    if (error != null) {
                        return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED, project(latest, id),
                            "$REQUIREMENT_CONTRACT VALIDATION: $error", turn.modelProvenance)
                    }
                    appendActivity(id, objectiveId, ACTIVITY_ATTENTION,
                        "${clauses.size} candidate clauses; ${clauses.count { it.question != null }} source uncertainties. " +
                            "Review meaning before admission.",
                        REQUIREMENT_ANALYSIS, objectiveId.toString(), objective.hash, turn.modelProvenance, clauses,
                        baseline.reference, baseline.practiceHashes.filterKeys { id ->
                            clauses.any { clause -> clause.concepts.orEmpty().any { id in it.practiceIds } }
                        })
                    ConversationOperationResult(ConversationOperationStatus.RECORDED, project(store.events(), id))
                }
            } }
            val result = try {
                if (trace == null) runAnalysis() else {
                    val filteredTrace = object : ModelTraceSink() {
                        override fun record(stage: String, payload: String, details: Map<String, String>) {
                            trace.record(stage, if (stage == "PROVIDER_RESPONSE") "" else payload, details)
                        }
                    }
                    withContext(filteredTrace) {
                        trace.record("REQUIREMENT_START", "", mapOf("objectiveHash" to objective.hash))
                        runAnalysis()
                    }
                }
            } catch (error: ModelBoundaryTraceException) {
                ConversationOperationResult(ConversationOperationStatus.STORAGE_UNAVAILABLE, projection(id),
                    error.message.orEmpty())
            }
            if (result.status != ConversationOperationStatus.RECORDED) {
                appendActivity(id, objectiveId, ACTIVITY_ATTENTION, result.diagnostic.ifBlank { result.status.name },
                    REQUIREMENT_ANALYSIS_FAILED, objectiveId.toString(), objective.hash, result.rejectedGeneration)
                return result.copy(projection = projection(id))
            }
            return result
        } finally {
            synchronized(authorityLock) { activeAnalyses.remove(objectiveId) }
        }
    }

    fun reviewIntakeOpenQuestion(objectiveId: Long, request: ReviewIntakeOpenQuestionRequest): ConversationOperationResult =
        synchronized(authorityLock) {
            val events = store.events()
            val objective = latestObjectives(events).singleOrNull { it.objectiveId == objectiveId }
                ?: return@synchronized ConversationOperationResult(ConversationOperationStatus.NOT_FOUND)
            val conversationId = objective.conversationId
            val current = requireNotNull(project(events, conversationId))
            val analysis = events.intakeRequirementReceipt(objective)
            val review = request.review
            if (current.objectives.singleOrNull() != objective || !objective.canRefineIntake() ||
                events.originalObjectiveSource(objective)?.intent != MESSAGE_INTENT_PROJECT_INTAKE ||
                request.expectedObjectiveHash != objective.hash ||
                analysis == null || analysis.hash != review.analysisReference || objectiveId in activeAnalyses
            ) {
                return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED, current,
                    "Review requires the current tentative objective and analysis, with no analysis in progress.")
            }
            val previous = events.openQuestionReviews(analysis.hash).singleOrNull {
                it.intakeOpenQuestionReview?.sameQuestion(review) == true
            }
            if (previous != null) {
                return@synchronized if (previous.intakeOpenQuestionReview == review) {
                    ConversationOperationResult(ConversationOperationStatus.ALREADY_RECORDED, current)
                } else ConversationOperationResult(ConversationOperationStatus.REJECTED, current,
                    "This open question has already been reviewed for the selected analysis.")
            }
            val error = review.validationError(requireNotNull(analysis.requirementClauses), events.intakeSources(objective))
            if (error != null) {
                return@synchronized ConversationOperationResult(ConversationOperationStatus.INVALID_REQUEST, current, error)
            }
            try {
                appendActivity(conversationId, objectiveId, ACTIVITY_ATTENTION, "Open question reviewed: ${review.disposition}.",
                    INTAKE_OPEN_QUESTION_REVIEW, "${review.clauseIndex}:${review.questionIndex}", objective.hash,
                    intakeOpenQuestionReview = review)
            } catch (error: IllegalArgumentException) {
                return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED,
                    project(store.events(), conversationId), "Review could not be recorded: ${error.message}")
            } catch (error: java.io.IOException) {
                return@synchronized ConversationOperationResult(ConversationOperationStatus.STORAGE_UNAVAILABLE,
                    current, "Open question review storage is unavailable: ${error.message}")
            }
            ConversationOperationResult(ConversationOperationStatus.RECORDED, project(store.events(), conversationId))
        }

    suspend fun submitMessage(
        conversationId: Long,
        request: SubmitConversationMessageRequest,
    ): ConversationOperationResult {
        val recorded = appendUserMessage(conversationId, request)
        if (recorded.status != ConversationOperationStatus.RECORDED) return recorded
        val recordedProjection = requireNotNull(recorded.projection)
        val userMessage = recordedProjection.messages.last { it.clientMessageId == request.clientMessageId }
        val events = synchronized(authorityLock) {
            appendRollingSummaryLocked(conversationId)
            store.events()
        }
        val objective = resolveObjective(events, conversationId, request.objectiveId)
        if (request.intent == MESSAGE_INTENT_PROJECT_INTAKE) {
            return proposeObjective(userMessage, ConversationInterpretation(
                SPEECH_PROPOSE_OBJECTIVE, "The original request is preserved for review. No feasibility or delivery claim has been verified.",
                objective = ObjectiveCandidate(title = recordedProjection.conversation.title, outcome = userMessage.content),
            ))
        }
        if (request.intent == MESSAGE_INTENT_PROJECT_PROPOSAL) {
            if (objective == null || objective.hash != request.expectedObjectiveHash ||
                recordedProjection.intakePlan?.proposalReady != true
            ) {
                return ConversationOperationResult(ConversationOperationStatus.REJECTED, recordedProjection,
                    "The admitted objective or project creation procedure changed.")
            }
            val payload = CreateWorkItemCapabilityPayload(
                entityTypeId = ENTITY_PROJECT, title = objective.title,
                content = (listOf(objective.outcome) + objective.constraints).joinToString("\n"),
            )
            return proposeOrExecuteCommand(userMessage, objective, ConversationInterpretation(
                SPEECH_PROPOSE_DOMAIN_ACTION, "Review the project metadata before admitting creation.",
                capabilityId = CAPABILITY_CREATE_WORK_ITEM, payloadJson = Json.encodeToString(payload),
            ), readOnlyRequired = false)
        }
        val context = if (request.intent == MESSAGE_INTENT_OBJECTIVE_REFINEMENT) {
            val original = objective?.let { events.originalObjectiveSource(it) }
            if (objective == null || objective.hash != request.expectedObjectiveHash || original == null) {
                val diagnostic = "The exact objective or its original user request could not be resolved for refinement."
                appendAssistant(conversationId, userMessage, objective?.objectiveId, diagnostic)
                return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(conversationId), diagnostic)
            }
            val sources = events.intakeSources(objective)
            val pending = recordedProjection.pendingClarification(objective)
            val exchange = if (pending == null) emptyList() else recordedProjection.messages.filter {
                it.hash == pending.authorityHash || it.replyToMessageId?.toString() == pending.authorityId
            }
            ConversationContextManifest(
                conversationId, objective.objectiveId, sources, listOf(objective),
                commandStates = emptyList(), summaries = emptyList(), capabilities = emptyList(),
                conversationTitle = recordedProjection.conversation.title,
                intakeAssignment = (sources + exchange.filter { it.role == MESSAGE_ROLE_USER } + userMessage)
                    .reviewProposal(objective).assignment(),
                pendingClarification = exchange,
            )
        } else contextCompiler.compile(
            events,
            conversationId,
            objective?.objectiveId,
            capabilities.descriptors().filterNot { it.id in buildSetupCapabilities },
            sourceMessage = userMessage,
        )
        return interpretMessage(context, userMessage) { turn ->
            turn.providerFingerprint?.let { fingerprint ->
                appendActivity(conversationId, objective?.objectiveId, ACTIVITY_INFO,
                    "Conversation turn interpreted with ${turn.promptTokens} input units, ${turn.completionTokens} output units, and resource decision ${turn.resourceDecision}.",
                    "MODEL_BINDING", fingerprint, fingerprint, turn.modelProvenance)
            }
            applyInterpretation(userMessage, objective, turn.interpretation, request.intent)
        }
    }

    private suspend fun interpretMessage(
        context: ConversationContextManifest,
        userMessage: ConversationMessage,
        apply: suspend (InterpretedConversationTurn) -> ConversationOperationResult,
    ): ConversationOperationResult {
        val conversationId = context.conversationId
        val objectiveId = context.selectedObjectiveId
        val turn = try {
            interpreter.interpret(context, userMessage)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: ModelBoundaryTraceException) {
            throw error
        } catch (error: RejectedAnalysis) {
            val diagnostic = "INVALID_MODEL_OUTPUT: $REQUIREMENT_CONTRACT ${error.reason}"
            appendAssistant(conversationId, userMessage, objectiveId, diagnostic)
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(conversationId),
                diagnostic, error.provenance)
        } catch (_: SerializationException) {
            val diagnostic = "INVALID_MODEL_OUTPUT: response did not match the conversation contract. No proposal was applied."
            appendAssistant(conversationId, userMessage, objectiveId, diagnostic)
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(conversationId), diagnostic)
        } catch (error: java.io.IOException) {
            appendAssistant(conversationId, userMessage, objectiveId, "I could not interpret that request safely: ${error.message.orEmpty()}")
            return ConversationOperationResult(ConversationOperationStatus.MODEL_UNAVAILABLE, projection(conversationId), error.message.orEmpty())
        } catch (error: IllegalStateException) {
            appendAssistant(conversationId, userMessage, objectiveId, "Conversation unavailable: ${error.message.orEmpty()}")
            return ConversationOperationResult(ConversationOperationStatus.MODEL_UNAVAILABLE, projection(conversationId), error.message.orEmpty())
        } catch (error: IllegalArgumentException) {
            appendAssistant(conversationId, userMessage, objectiveId, "Conversation rejected: ${error.message.orEmpty()}")
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(conversationId), error.message.orEmpty())
        }
        return apply(turn)
    }

    suspend fun admitCommand(commandId: Long, request: AdmitConversationCommandRequest): ConversationOperationResult {
        val events = synchronized(authorityLock) { store.events() }
        val command = events.mapNotNull { it.command }.singleOrNull { it.commandId == commandId }
            ?: return ConversationOperationResult(ConversationOperationStatus.NOT_FOUND)
        if (command.hash != request.commandHash || request.actor.isBlank()) {
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(command.conversationId), "Command hash or actor is invalid.")
        }
        val terminal = events.mapNotNull { it.execution }.filter { it.commandId == commandId }.maxByOrNull { it.executionId }
        if (terminal?.state == COMMAND_REJECTED) {
            return ConversationOperationResult(
                ConversationOperationStatus.REJECTED,
                projection(command.conversationId),
                "Rejected commands cannot be admitted.",
            )
        }
        if (events.any { it.admission?.commandId == commandId }) {
            return if (terminal?.state == COMMAND_CORRELATED) {
                ConversationOperationResult(ConversationOperationStatus.ALREADY_RECORDED, projection(command.conversationId))
            } else execute(command)
        }
        val source = events.mapNotNull { it.message }.single { it.messageId == command.sourceMessageId }
        rejectUnsuppliedRepositorySource(command.capabilityId, command.payloadJson, source)?.let { return it }
        synchronized(authorityLock) {
            val current = store.events()
            if (!current.currentProjectProposal(command)) {
                return ConversationOperationResult(ConversationOperationStatus.REJECTED, project(current, command.conversationId),
                    "Objective revision changed after the project proposal.")
            }
            if (current.none { it.admission?.commandId == commandId }) {
                val admission = newConversationAdmission(ConversationCommandAdmission(
                    nextAdmissionId(current), commandId, command.hash, request.actor.trim(), now(), "",
                ))
                store.appendAdmission(admission)
                appendExecutionLocked(command, COMMAND_ADMITTED)
            }
        }
        return execute(command)
    }

    fun rejectCommand(commandId: Long, request: RejectConversationCommandRequest): ConversationOperationResult = synchronized(authorityLock) {
        val events = store.events()
        val command = events.mapNotNull { it.command }.singleOrNull { it.commandId == commandId }
            ?: return@synchronized ConversationOperationResult(ConversationOperationStatus.NOT_FOUND)
        if (command.hash != request.commandHash || request.actor.isBlank()) {
            return@synchronized ConversationOperationResult(
                ConversationOperationStatus.REJECTED,
                project(events, command.conversationId),
                "Command hash or actor is invalid.",
            )
        }
        val executions = events.mapNotNull { it.execution }.filter { it.commandId == commandId }
        if (executions.lastOrNull()?.state == COMMAND_REJECTED) {
            return@synchronized ConversationOperationResult(
                ConversationOperationStatus.ALREADY_RECORDED,
                project(events, command.conversationId),
            )
        }
        if (events.any { it.admission?.commandId == commandId } || executions.isNotEmpty()) {
            return@synchronized ConversationOperationResult(
                ConversationOperationStatus.REJECTED,
                project(events, command.conversationId),
                "Only a pending unadmitted command can be rejected.",
            )
        }
        appendExecutionLocked(command, COMMAND_REJECTED, diagnostic = "Rejected by ${request.actor.trim()}.")
        val source = store.events().mapNotNull { it.message }.single { it.messageId == command.sourceMessageId }
        appendAssistantLocked(source, command.objectiveId, "Dismissed ${command.capabilityId} proposal ${command.commandId}.")
        ConversationOperationResult(ConversationOperationStatus.RECORDED, project(store.events(), command.conversationId))
    }

    suspend fun reconcilePending(): Int {
        val events = synchronized(authorityLock) { store.events() }
        val admitted = events.mapNotNull { it.admission }.map { it.commandId }.toSet()
        val terminalByCommand = events.mapNotNull { it.execution }.groupBy { it.commandId }
            .mapValues { (_, executions) -> executions.maxBy { it.executionId } }
        val pending = events.mapNotNull { it.command }.filter { command ->
            command.commandId in admitted && terminalByCommand[command.commandId]?.state == COMMAND_DISPATCHED
        }
        var reconciled = 0
        pending.forEach { command ->
            val result = execute(command)
            if (result.status in setOf(ConversationOperationStatus.RECORDED, ConversationOperationStatus.ALREADY_RECORDED)) {
                reconciled++
            }
        }
        return reconciled
    }

    fun dispatchableRunIds(runIds: Collection<Long>): List<Long> = synchronized(authorityLock) {
        val events = store.events()
        val objectives = latestObjectives(events).associateBy { it.objectiveId }
        val commands = events.mapNotNull { it.command }.associateBy { it.commandId }
        val runObjectives = events.mapNotNull { it.execution }
            .filter { it.state == COMMAND_CORRELATED && it.downstreamType == "WORKFLOW_RUN" }
            .mapNotNull { execution ->
                val runId = execution.downstreamId?.toLongOrNull() ?: return@mapNotNull null
                runId to commands[execution.commandId]?.objectiveId
            }
            .toMap()
        runIds.filter { runId ->
            val objectiveId = runObjectives[runId]
            val objective = objectiveId?.let(objectives::get)
            objectiveId == null || objective != null && objective.state in executableStates &&
                objective.dependencyObjectiveIds.all { dependencyId -> objectives[dependencyId]?.state == OBJECTIVE_COMPLETED }
        }.sortedWith(
            compareByDescending<Long> { runId -> runObjectives[runId]?.let(objectives::get)?.priority ?: 50 }
                .thenBy { it }
        )
    }

    fun projectWorkspaceActivity(workspace: WorkspaceStore): Int {
        val snapshot = workspace.snapshot(MESSAGE_READY)
        val projects = (0 until workspace.entityCount).map(workspace::entityAt)
            .filter { it.type == ENTITY_PROJECT }.associateBy { it.id }
        return synchronized(authorityLock) {
        var events = store.events()
        val commands = events.mapNotNull { it.command }.associateBy { it.commandId }
        var projected = 0
        val archivedProjectIds = snapshot.archivedProjects.mapTo(mutableSetOf()) { it.projectId }
        latestObjectives(events).filter {
            it.projectId in archivedProjectIds && it.state !in setOf(OBJECTIVE_COMPLETED, OBJECTIVE_CANCELLED, OBJECTIVE_SUPERSEDED)
        }.forEach { objective ->
            store.appendObjective(newConversationObjective(objective.copy(
                revision = objective.revision + 1,
                state = OBJECTIVE_CANCELLED,
                actor = "ORCHARD_PROJECTION",
                createdAt = now(),
                previousHash = objective.hash,
                hash = "",
            )))
            events = store.events()
            projected++
        }
        events.mapNotNull { it.execution }
            .filter { it.state == COMMAND_CORRELATED && it.downstreamType == "WORKSPACE_ENTITY" }
            .forEach { execution ->
                val command = commands[execution.commandId]?.takeIf { it.capabilityId == CAPABILITY_CREATE_WORK_ITEM }
                    ?: return@forEach
                val project = execution.downstreamId?.toIntOrNull()?.let(projects::get) ?: return@forEach
                val reference = project.conversationCommand ?: return@forEach
                if (reference.commandId != command.commandId || reference.commandHash != command.hash ||
                    reference.capabilityId != command.capabilityId) return@forEach
                val objective = latestObjectives(events, command.conversationId).singleOrNull {
                    it.objectiveId == command.objectiveId && it.projectId == null && it.state in executableStates
                } ?: return@forEach
                store.appendObjective(newConversationObjective(objective.copy(
                    revision = objective.revision + 1,
                    projectId = project.id,
                    actor = "ORCHARD_PROJECTION",
                    createdAt = now(),
                    previousHash = objective.hash,
                    hash = "",
                )))
                events = store.events()
                projected++
            }
        val correlatedRuns = events.mapNotNull { it.execution }
            .filter { it.state == COMMAND_CORRELATED && it.downstreamType == "WORKFLOW_RUN" }
            .groupBy { it.commandId }
            .mapNotNull { (commandId, executions) ->
                val command = commands[commandId] ?: return@mapNotNull null
                val execution = executions.maxBy { it.executionId }
                val runId = execution.downstreamId?.toLongOrNull() ?: return@mapNotNull null
                Triple(command, execution, runId)
            }
        correlatedRuns.forEach { (command, _, runId) ->
            val run = snapshot.workflowRuns.singleOrNull { it.runId == runId } ?: return@forEach
            val authorityHash = conversationAuthorityHash(Json.encodeToString(run))
            val alreadyProjected = events.mapNotNull { it.activity }.any {
                it.authorityType == "WORKFLOW_RUN" && it.authorityId == runId.toString() && it.authorityHash == authorityHash
            }
            if (!alreadyProjected) {
                val kind = when (run.state) {
                    RUN_STATE_DONE, RUN_STATE_CANCELLED -> ACTIVITY_TERMINAL
                    RUN_STATE_EVIDENCE_BLOCKED -> ACTIVITY_ATTENTION
                    else -> ACTIVITY_INFO
                }
                store.appendActivity(newConversationActivity(ConversationActivity(
                    nextActivityId(events), command.conversationId, command.objectiveId, kind,
                    "Workflow run $runId is ${run.state} with ${run.evidence.size} evidence records and ${run.attempts.size} attempts.",
                    "WORKFLOW_RUN", runId.toString(), authorityHash, now(), "",
                )))
                events = store.events()
                projected++
            }
            val objective = latestObjectives(events, command.conversationId).singleOrNull { it.objectiveId == command.objectiveId }
                ?: return@forEach
            val projectedState = when (run.state) {
                RUN_STATE_DONE -> OBJECTIVE_ACTIVE
                RUN_STATE_CANCELLED -> OBJECTIVE_CANCELLED
                RUN_STATE_EVIDENCE_BLOCKED -> OBJECTIVE_BLOCKED
                else -> OBJECTIVE_ACTIVE
            }
            if (objective.state != projectedState &&
                objective.state !in setOf(OBJECTIVE_COMPLETED, OBJECTIVE_CANCELLED, OBJECTIVE_SUPERSEDED) &&
                !(objective.state == OBJECTIVE_PAUSED && projectedState == OBJECTIVE_ACTIVE)) {
                val source = events.mapNotNull { it.message }.single { it.messageId == command.sourceMessageId }
                store.appendObjective(newConversationObjective(objective.copy(
                    revision = objective.revision + 1,
                    state = projectedState,
                    sourceMessageId = source.messageId,
                    sourceMessageHash = source.hash,
                    actor = "ORCHARD_PROJECTION",
                    createdAt = now(),
                    previousHash = objective.hash,
                    hash = "",
                )))
                events = store.events()
                projected++
            }
        }
        projected
        }
    }

    fun projectCompanyActivity(companyViews: List<CompanyProjectView>): Int = synchronized(authorityLock) {
        var events = store.events()
        val commands = events.mapNotNull { it.command }.associateBy { it.commandId }
        val correlatedRuns = events.mapNotNull { it.execution }
            .filter { it.state == COMMAND_CORRELATED && it.downstreamType == "WORKFLOW_RUN" }
            .mapNotNull { execution ->
                val command = commands[execution.commandId] ?: return@mapNotNull null
                val runId = execution.downstreamId?.toLongOrNull() ?: return@mapNotNull null
                command to runId
            }
        var projected = 0
        correlatedRuns.forEach { (command, runId) ->
            val project = companyViews.singleOrNull { view ->
                view.audits.any { it.runId == runId } || view.acceptances.any { it.runId == runId } ||
                    view.promotions.any { it.runId == runId }
            } ?: return@forEach
            project.audits.filter { it.runId == runId }.forEach { audit ->
                if (events.none { it.activity?.let { activity ->
                        activity.authorityType == "COMPANY_AUDIT" && activity.authorityId == audit.auditId.toString() &&
                            activity.authorityHash == audit.hash
                    } == true }) {
                    store.appendActivity(newConversationActivity(ConversationActivity(
                        nextActivityId(events), command.conversationId, command.objectiveId,
                        if (audit.status == AUDIT_CONFORMING) ACTIVITY_INFO else ACTIVITY_ATTENTION,
                        "${audit.role} audit ${audit.auditId} resolved ${audit.status} for revision ${audit.candidateRevision}.",
                        "COMPANY_AUDIT", audit.auditId.toString(), audit.hash, now(), "",
                    )))
                    events = store.events()
                    projected++
                }
            }
            project.acceptances.filter { it.runId == runId }.forEach { acceptance ->
                if (events.none { it.activity?.let { activity ->
                        activity.authorityType == "COMPANY_ACCEPTANCE" && activity.authorityId == acceptance.acceptanceId.toString() &&
                            activity.authorityHash == acceptance.hash
                    } == true }) {
                    store.appendActivity(newConversationActivity(ConversationActivity(
                        nextActivityId(events), command.conversationId, command.objectiveId, ACTIVITY_INFO,
                        "Company acceptance ${acceptance.acceptanceId} admitted revision ${acceptance.candidateRevision}.",
                        "COMPANY_ACCEPTANCE", acceptance.acceptanceId.toString(), acceptance.hash, now(), "",
                    )))
                    events = store.events()
                    projected++
                }
            }
            project.promotions.filter { it.runId == runId }.forEach { promotion ->
                if (events.none { it.activity?.let { activity ->
                        activity.authorityType == "LOCAL_PROMOTION" && activity.authorityId == promotion.promotionId.toString() &&
                            activity.authorityHash == promotion.hash
                    } == true }) {
                    store.appendActivity(newConversationActivity(ConversationActivity(
                        nextActivityId(events), command.conversationId, command.objectiveId, ACTIVITY_TERMINAL,
                        "Local promotion ${promotion.promotionId} completed at ${promotion.destinationRevision}.",
                        "LOCAL_PROMOTION", promotion.promotionId.toString(), promotion.hash, now(), "",
                    )))
                    events = store.events()
                    projected++
                }
                val objective = latestObjectives(events, command.conversationId)
                    .singleOrNull { it.objectiveId == command.objectiveId } ?: return@forEach
                if (objective.state !in setOf(OBJECTIVE_COMPLETED, OBJECTIVE_CANCELLED, OBJECTIVE_SUPERSEDED)) {
                    val source = events.mapNotNull { it.message }.single { it.messageId == command.sourceMessageId }
                    store.appendObjective(newConversationObjective(objective.copy(
                        revision = objective.revision + 1,
                        state = OBJECTIVE_COMPLETED,
                        sourceMessageId = source.messageId,
                        sourceMessageHash = source.hash,
                        actor = "ORCHARD_PROJECTION",
                        createdAt = now(),
                        previousHash = objective.hash,
                        hash = "",
                    )))
                    events = store.events()
                    projected++
                }
            }
        }
        projected
    }

    fun projectCandidatePullRequestActivity(
        pullRequests: List<CandidatePullRequest>,
        reviews: List<CandidatePullRequestReview>,
        corrections: List<CandidatePullRequestCorrection>,
    ): Int = synchronized(authorityLock) {
        var events = store.events()
        val commands = events.mapNotNull { it.command }.associateBy { it.commandId }
        val correlatedConversations = events.mapNotNull { it.execution }
            .filter { it.state == COMMAND_CORRELATED && it.downstreamType == "WORKFLOW_RUN" }
            .mapNotNull { execution ->
                val command = commands[execution.commandId] ?: return@mapNotNull null
                val runId = execution.downstreamId?.toLongOrNull() ?: return@mapNotNull null
                runId to command
            }.toMap()
        var projected = 0
        pullRequests.forEach { pullRequest ->
            val command = correlatedConversations[pullRequest.runId] ?: return@forEach
            reviews.filter { it.pullRequestId == pullRequest.pullRequestId }.forEach { review ->
                if (events.none { it.activity?.let { activity ->
                        activity.authorityType == "CANDIDATE_PR_REVIEW" && activity.authorityId == review.reviewId.toString() &&
                            activity.authorityHash == review.hash
                    } == true }) {
                    store.appendActivity(newConversationActivity(ConversationActivity(
                        nextActivityId(events), command.conversationId, command.objectiveId,
                        if (review.findings.isEmpty()) ACTIVITY_INFO else ACTIVITY_ATTENTION,
                        "${review.kind} review ${review.reviewId} recorded ${review.status} for candidate PR ${pullRequest.pullRequestId}.",
                        "CANDIDATE_PR_REVIEW", review.reviewId.toString(), review.hash, now(), "",
                    )))
                    events = store.events()
                    projected++
                }
            }
            corrections.filter { it.pullRequestId == pullRequest.pullRequestId }.forEach { correction ->
                if (events.none { it.activity?.let { activity ->
                        activity.authorityType == "CANDIDATE_PR_CORRECTION" && activity.authorityId == correction.correctionId.toString() &&
                            activity.authorityHash == correction.hash
                    } == true }) {
                    store.appendActivity(newConversationActivity(ConversationActivity(
                        nextActivityId(events), command.conversationId, command.objectiveId, ACTIVITY_ATTENTION,
                        "Correction ${correction.correctionId} targets ${correction.correctionTarget} for candidate PR ${pullRequest.pullRequestId}.",
                        "CANDIDATE_PR_CORRECTION", correction.correctionId.toString(), correction.hash, now(), "",
                    )))
                    events = store.events()
                    projected++
                }
            }
        }
        projected
    }

    fun controlObjective(objectiveId: Long, request: ControlConversationObjectiveRequest): ConversationOperationResult =
        synchronized(authorityLock) {
            val events = store.events()
            val prior = latestObjectives(events).singleOrNull { it.objectiveId == objectiveId }
                ?: return@synchronized ConversationOperationResult(ConversationOperationStatus.NOT_FOUND)
            if ((request.expectedObjectiveHash != null || request.action == OBJECTIVE_CONTROL_ADMIT &&
                    events.originalObjectiveSource(prior)?.intent == MESSAGE_INTENT_PROJECT_INTAKE) &&
                request.expectedObjectiveHash != prior.hash
            ) {
                return@synchronized ConversationOperationResult(
                    ConversationOperationStatus.REJECTED, project(events, prior.conversationId), "Objective revision has changed.",
                )
            }
            if (request.action == OBJECTIVE_CONTROL_ADMIT &&
                (request.expectedObjectiveHash != null || events.objectiveSource(prior)?.intent == MESSAGE_INTENT_OBJECTIVE_REFINEMENT) &&
                (request.sourceMessageId != prior.sourceMessageId || request.sourceMessageHash != prior.sourceMessageHash)
            ) {
                return@synchronized ConversationOperationResult(
                    ConversationOperationStatus.REJECTED, project(events, prior.conversationId), "Admission must cite the current proposal's source message.",
                )
            }
            val source = events.mapNotNull { it.message }.singleOrNull {
                it.messageId == request.sourceMessageId && it.conversationId == prior.conversationId && it.hash == request.sourceMessageHash
            } ?: return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED, project(events, prior.conversationId), "Source message is invalid.")
            val next = controlledObjective(prior, request) ?: return@synchronized ConversationOperationResult(
                ConversationOperationStatus.REJECTED, project(events, prior.conversationId), "Objective transition is invalid.",
            )
            val revision = newConversationObjective(next.copy(
                revision = prior.revision + 1,
                sourceMessageId = source.messageId,
                sourceMessageHash = source.hash,
                actor = request.actor,
                createdAt = now(),
                previousHash = prior.hash,
                hash = "",
            ))
            runCatching { store.appendObjective(revision) }.fold(
                onSuccess = { ConversationOperationResult(ConversationOperationStatus.RECORDED, project(store.events(), prior.conversationId)) },
                onFailure = { ConversationOperationResult(ConversationOperationStatus.REJECTED, project(store.events(), prior.conversationId), it.message.orEmpty()) },
            )
        }

    private fun appendUserMessage(conversationId: Long, request: SubmitConversationMessageRequest): ConversationOperationResult =
        synchronized(authorityLock) {
            val events = store.events()
            val conversation = events.mapNotNull { it.conversation }.singleOrNull { it.conversationId == conversationId }
                ?: return@synchronized ConversationOperationResult(ConversationOperationStatus.NOT_FOUND)
            val duplicate = events.mapNotNull { it.message }.singleOrNull {
                it.conversationId == conversationId && it.clientMessageId == request.clientMessageId
            }
            if (duplicate != null) {
                if (isScopedIntakeIntent(duplicate.intent) && events.none { it.objective?.sourceMessageHash == duplicate.hash }) {
                    return@synchronized ConversationOperationResult(ConversationOperationStatus.STORAGE_UNAVAILABLE,
                        project(events, conversationId), "The scoped input was recorded but could not be applied to an objective revision.")
                }
                return@synchronized ConversationOperationResult(ConversationOperationStatus.ALREADY_RECORDED, project(events, conversationId))
            }
            val sequence = events.count { it.message?.conversationId == conversationId } + 1L
            if (request.expectedSequence != sequence) return@synchronized ConversationOperationResult(
                ConversationOperationStatus.STALE_SEQUENCE, project(events, conversationId), "Expected message sequence $sequence.",
            )
            if (
                request.content.isBlank() || request.actor.isBlank() ||
                request.intent !in setOf(MESSAGE_INTENT_STANDARD, MESSAGE_INTENT_ADVISORY, MESSAGE_INTENT_PROJECT_INTAKE,
                    MESSAGE_INTENT_PROJECT_PROPOSAL, MESSAGE_INTENT_OBJECTIVE_REFINEMENT,
                    MESSAGE_INTENT_INTAKE_ANSWER, MESSAGE_INTENT_SCOPED_INTAKE_REFINEMENT) ||
                (request.intakeTarget != null) != isScopedIntakeIntent(request.intent)
            ) {
                return@synchronized ConversationOperationResult(ConversationOperationStatus.INVALID_REQUEST, project(events, conversationId),
                    "Invalid message content, actor, intent or intake target.")
            }
            if (request.intent == MESSAGE_INTENT_PROJECT_INTAKE &&
                (sequence != 1L || request.objectiveId != null || latestObjectives(events, conversationId).isNotEmpty())
            ) {
                return@synchronized ConversationOperationResult(
                    ConversationOperationStatus.REJECTED, project(events, conversationId), "Project intake requires an empty conversation.",
                )
            }
            if (request.intent == MESSAGE_INTENT_PROJECT_PROPOSAL) {
                val current = requireNotNull(project(events, conversationId))
                val objective = current.objectives.singleOrNull()
                if (objective == null || objective.objectiveId != request.objectiveId || objective.hash != request.expectedObjectiveHash ||
                    current.intakePlan?.proposalReady != true || current.messages.any {
                        it.objectiveId == objective.objectiveId && it.role == MESSAGE_ROLE_USER &&
                            it.intent != MESSAGE_INTENT_OBJECTIVE_REFINEMENT && !isScopedIntakeIntent(it.intent)
                    }
                ) {
                    return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED, current,
                        "Project proposal requires the exact admitted independent objective and no prior attempt.")
                }
            }
            val refining = request.intent == MESSAGE_INTENT_OBJECTIVE_REFINEMENT || isScopedIntakeIntent(request.intent)
            val draft = if (refining) {
                val current = requireNotNull(project(events, conversationId))
                val objective = current.objectives.singleOrNull()
                if (objective == null || objective.objectiveId != request.objectiveId ||
                    !objective.canRefineIntake() || objective.hash != request.expectedObjectiveHash
                ) {
                    return@synchronized ConversationOperationResult(
                        ConversationOperationStatus.REJECTED, current,
                        "Refinement requires the exact current revision of one unbound objective awaiting admission.",
                    )
                }
                val review = current.requirementAttention?.actionReview
                val waiting = review?.waitingForUser().orEmpty()
                val diagnostic = when (request.intent) {
                    MESSAGE_INTENT_INTAKE_ANSWER -> if (waiting.none { it.question.reference() == request.intakeTarget })
                        "The target is not a current unanswered intake question." else null
                    MESSAGE_INTENT_SCOPED_INTAKE_REFINEMENT ->
                        if (waiting.isEmpty() || review?.refinableActions().orEmpty().none { it.reference() == request.intakeTarget })
                            "The target is not a current independent intake action." else null
                    else -> if (waiting.isNotEmpty())
                        "This intake has unanswered questions. Supply an answer or refine an independent action." else null
                }
                if (diagnostic != null) {
                    return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED, current, diagnostic)
                }
                objective
            } else {
                if (request.objectiveId != null &&
                    latestObjectives(events, conversationId).none { it.objectiveId == request.objectiveId }
                ) {
                    return@synchronized ConversationOperationResult(ConversationOperationStatus.NOT_FOUND, project(events, conversationId))
                }
                null
            }
            val message = newConversationMessage(ConversationMessage(
                messageId = nextMessageId(events),
                conversationId = conversation.conversationId,
                sequence = sequence,
                clientMessageId = request.clientMessageId,
                role = MESSAGE_ROLE_USER,
                content = request.content.trim(),
                objectiveId = request.objectiveId,
                actor = request.actor.trim(),
                createdAt = now(),
                hash = "",
                intent = when (request.intent) {
                    MESSAGE_INTENT_PROJECT_INTAKE, MESSAGE_INTENT_PROJECT_PROPOSAL, MESSAGE_INTENT_OBJECTIVE_REFINEMENT,
                    MESSAGE_INTENT_INTAKE_ANSWER, MESSAGE_INTENT_SCOPED_INTAKE_REFINEMENT -> request.intent
                    else -> MESSAGE_INTENT_STANDARD
                },
                intakeTarget = request.intakeTarget,
            ))
            val scoped = isScopedIntakeIntent(message.intent)
            val revision = if (scoped) {
                val prior = requireNotNull(draft)
                newConversationObjective(prior.copy(
                    revision = prior.revision + 1,
                    constraints = prior.constraints + message.content,
                    sourceMessageId = message.messageId,
                    sourceMessageHash = message.hash,
                    actor = message.actor,
                    createdAt = now(),
                    previousHash = prior.hash,
                    hash = "",
                ))
            } else null
            runCatching {
                store.appendMessage(message)
                revision?.let(store::appendObjective)
            }.fold(
                onSuccess = {
                    ConversationOperationResult(
                        if (scoped) ConversationOperationStatus.ADMISSION_REQUIRED else ConversationOperationStatus.RECORDED,
                        project(store.events(), conversationId),
                    )
                },
                onFailure = { ConversationOperationResult(ConversationOperationStatus.STORAGE_UNAVAILABLE, project(store.events(), conversationId), it.message.orEmpty()) },
            )
        }

    private suspend fun applyInterpretation(
        source: ConversationMessage,
        selectedObjective: ConversationObjectiveRevision?,
        interpretation: ConversationInterpretation,
        messageIntent: String,
    ): ConversationOperationResult {
        if (messageIntent == MESSAGE_INTENT_OBJECTIVE_REFINEMENT) {
            val candidate = interpretation.objective
            if (interpretation.capabilityId == null && interpretation.payloadJson == null &&
                interpretation.commandId == null && interpretation.commandHash == null
            ) {
                if (interpretation.speechAct == SPEECH_REVISE_OBJECTIVE) {
                    return reviseObjective(source, selectedObjective, candidate)
                }
                if (interpretation.speechAct == SPEECH_CLARIFY && candidate == null && interpretation.response.isNotBlank()) {
                    appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, interpretation.response)
                    appendActivity(source.conversationId, selectedObjective?.objectiveId, ACTIVITY_ATTENTION,
                        "Unresolved refinement: ${interpretation.response}", "REFINEMENT_QUESTION",
                        source.messageId.toString(), source.hash)
                    return ConversationOperationResult(ConversationOperationStatus.RECORDED, projection(source.conversationId))
                }
            }
            val diagnostic = "Refinement can propose only an objective revision, not a command or authority change."
            appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, diagnostic)
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId), diagnostic)
        }
        if (messageIntent == MESSAGE_INTENT_ADVISORY && interpretation.speechAct in ADVISORY_FORBIDDEN_SPEECH_ACTS) {
            appendAssistant(
                source.conversationId,
                source,
                selectedObjective?.objectiveId,
                "This advisory request can diagnose and propose work, but it cannot admit commands or control objective authority.",
            )
            return ConversationOperationResult(
                ConversationOperationStatus.REJECTED,
                projection(source.conversationId),
                "Advisory messages cannot admit commands or control objectives.",
            )
        }
        return when (interpretation.speechAct) {
        SPEECH_DISCUSS, SPEECH_CLARIFY -> {
            appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, interpretation.response)
            ConversationOperationResult(ConversationOperationStatus.RECORDED, projection(source.conversationId))
        }
        SPEECH_PROPOSE_OBJECTIVE -> proposeObjective(source, interpretation)
        SPEECH_REVISE_OBJECTIVE -> reviseObjective(source, selectedObjective, interpretation.objective)
        SPEECH_REQUEST_STATUS, SPEECH_INSPECT -> proposeOrExecuteCommand(source, selectedObjective, interpretation, readOnlyRequired = true)
        SPEECH_PROPOSE_DOMAIN_ACTION -> {
            if (interpretation.capabilityId in buildSetupCapabilities) {
                val diagnostic = "Build preparation and promotion proposals must come from project setup continuation."
                appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, diagnostic)
                ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId), diagnostic)
            } else proposeOrExecuteCommand(source, selectedObjective, interpretation, readOnlyRequired = false)
        }
        SPEECH_PAUSE_OBJECTIVE -> controlFromSpeech(source, selectedObjective, OBJECTIVE_CONTROL_PAUSE)
        SPEECH_RESUME_OBJECTIVE -> controlFromSpeech(source, selectedObjective, OBJECTIVE_CONTROL_RESUME)
        SPEECH_CANCEL_OBJECTIVE -> controlFromSpeech(source, selectedObjective, OBJECTIVE_CONTROL_CANCEL)
        SPEECH_SET_PRIORITY -> controlFromSpeech(
            source, selectedObjective, OBJECTIVE_CONTROL_SET_PRIORITY, priority = interpretation.objective?.priority,
        )
        SPEECH_SET_DEPENDENCIES -> controlFromSpeech(
            source, selectedObjective, OBJECTIVE_CONTROL_SET_DEPENDENCIES,
            dependencyObjectiveIds = interpretation.objective?.dependencyObjectiveIds,
        )
        SPEECH_ADMIT_DOMAIN_ACTION -> {
            val commandId = interpretation.commandId
            val commandHash = interpretation.commandHash
            if (commandId == null || commandHash == null) {
                appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, "Name one exact command ID and hash to admit it.")
                ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId))
            } else admitCommand(commandId, AdmitConversationCommandRequest(commandHash, source.actor))
        }
        else -> {
            appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, "That speech act is outside Orchard's closed vocabulary.")
            ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId))
        }
    }
    }

    private fun proposeObjective(source: ConversationMessage, interpretation: ConversationInterpretation): ConversationOperationResult =
        synchronized(authorityLock) {
            val candidate = interpretation.objective
            if (candidate == null || candidate.title.isBlank() || candidate.outcome.isBlank()) {
                appendAssistantLocked(source, null, "I need a bounded title and outcome before I can materialize that objective.")
                return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED, project(store.events(), source.conversationId))
            }
            val events = store.events()
            val objective = newConversationObjective(ConversationObjectiveRevision(
                objectiveId = nextObjectiveId(events),
                revision = 1,
                conversationId = source.conversationId,
                projectId = candidate.projectId,
                title = candidate.title.trim(),
                outcome = candidate.outcome.trim(),
                constraints = candidate.constraints.map(String::trim),
                priority = candidate.priority,
                dependencyObjectiveIds = candidate.dependencyObjectiveIds,
                state = OBJECTIVE_AWAITING_ADMISSION,
                sourceMessageId = source.messageId,
                sourceMessageHash = source.hash,
                actor = if (source.intent == MESSAGE_INTENT_PROJECT_INTAKE) "ORCHARD_PROPOSAL" else "MODEL_PROPOSAL",
                createdAt = now(),
                hash = "",
            ))
            runCatching { store.appendObjective(objective) }.onFailure {
                appendAssistantLocked(source, null, "The objective proposal was rejected: ${it.message.orEmpty()}")
                return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED, project(store.events(), source.conversationId), it.message.orEmpty())
            }
            appendAssistantLocked(source, objective.objectiveId, interpretation.response.ifBlank {
                "Objective ${objective.objectiveId} is awaiting explicit admission."
            } + if (objective.canRefineIntake()) listOf(source).reviewProposal(objective).notice() else "")
            ConversationOperationResult(ConversationOperationStatus.ADMISSION_REQUIRED, project(store.events(), source.conversationId))
        }

    private fun reviseObjective(
        source: ConversationMessage,
        selected: ConversationObjectiveRevision?,
        candidate: ObjectiveCandidate?,
    ): ConversationOperationResult = synchronized(authorityLock) {
        if (selected == null || candidate == null || candidate.title.isBlank() || candidate.outcome.isBlank()) {
            appendAssistantLocked(source, selected?.objectiveId, "Select one objective and provide its complete revised outcome.")
            return@synchronized ConversationOperationResult(ConversationOperationStatus.AMBIGUOUS_OBJECTIVE, project(store.events(), source.conversationId))
        }
        val refining = source.intent == MESSAGE_INTENT_OBJECTIVE_REFINEMENT
        if (selected.canRefineIntake() && project(store.events(), source.conversationId)?.requirementAttention
                ?.actionReview?.waitingForUser().orEmpty().isNotEmpty()
        ) {
            val diagnostic = "This intake has unanswered questions. Supply an answer or refine an independent action."
            appendAssistantLocked(source, selected.objectiveId, diagnostic)
            return@synchronized ConversationOperationResult(ConversationOperationStatus.REJECTED,
                project(store.events(), source.conversationId), diagnostic)
        }
        if (refining) {
            val events = store.events()
            val diagnostic = when {
                latestObjectives(events, source.conversationId).singleOrNull()?.hash != selected.hash || !selected.canRefineIntake() ->
                    "Objective authority changed while refinement was running."
                candidate.projectId != null || candidate.dependencyObjectiveIds.isNotEmpty() ->
                    "Refinement cannot bind a project or add objective dependencies."
                else -> null
            }
            if (diagnostic != null) {
                appendAssistantLocked(source, selected.objectiveId, diagnostic)
                return@synchronized ConversationOperationResult(
                    ConversationOperationStatus.REJECTED, project(store.events(), source.conversationId), diagnostic,
                )
            }
        }
        val revision = newConversationObjective(selected.copy(
            revision = selected.revision + 1,
            projectId = candidate.projectId ?: selected.projectId,
            title = candidate.title.trim(),
            outcome = candidate.outcome.trim(),
            constraints = candidate.constraints.map(String::trim),
            priority = if (refining) selected.priority else candidate.priority,
            dependencyObjectiveIds = candidate.dependencyObjectiveIds,
            state = OBJECTIVE_AWAITING_ADMISSION,
            sourceMessageId = source.messageId,
            sourceMessageHash = source.hash,
            actor = if (refining) "MODEL_PROPOSAL" else source.actor,
            createdAt = now(),
            previousHash = selected.hash,
            hash = "",
        ))
        return@synchronized runCatching { store.appendObjective(revision) }.fold(
            onSuccess = {
                appendAssistantLocked(source, revision.objectiveId, "Objective ${revision.objectiveId} revision ${revision.revision} awaits admission." +
                    if (revision.canRefineIntake()) store.events().intakeSources(revision).reviewProposal(revision).notice() else "")
                ConversationOperationResult(ConversationOperationStatus.ADMISSION_REQUIRED, project(store.events(), source.conversationId))
            },
            onFailure = { ConversationOperationResult(ConversationOperationStatus.REJECTED, project(store.events(), source.conversationId), it.message.orEmpty()) },
        )
    }

    private fun controlFromSpeech(
        source: ConversationMessage,
        selected: ConversationObjectiveRevision?,
        action: String,
        priority: Int? = null,
        dependencyObjectiveIds: List<Long>? = null,
    ): ConversationOperationResult {
        if (selected == null) {
            appendAssistant(source.conversationId, source, null, "Select one exact objective before applying that control.")
            return ConversationOperationResult(ConversationOperationStatus.AMBIGUOUS_OBJECTIVE, projection(source.conversationId))
        }
        val result = controlObjective(selected.objectiveId, ControlConversationObjectiveRequest(
            action, source.messageId, source.hash, priority, dependencyObjectiveIds, source.actor,
        ))
        if (result.status == ConversationOperationStatus.RECORDED) {
            appendAssistant(source.conversationId, source, selected.objectiveId, "Objective ${selected.objectiveId} control $action was recorded.")
            return result.copy(projection = projection(source.conversationId))
        }
        return result
    }

    private suspend fun proposeOrExecuteCommand(
        source: ConversationMessage,
        selectedObjective: ConversationObjectiveRevision?,
        interpretation: ConversationInterpretation,
        readOnlyRequired: Boolean,
    ): ConversationOperationResult {
        val capabilityId = interpretation.capabilityId.orEmpty()
        val capability = capabilities.resolve(capabilityId)
        if (capability == null || readOnlyRequired && capability.descriptor.mutation) {
            appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, "That capability is not available for this speech act.")
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId))
        }
        if (capability.descriptor.allowedObjectiveStates.isNotEmpty() &&
            selectedObjective?.state !in capability.descriptor.allowedObjectiveStates) {
            appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, "Select one objective in an allowed state for $capabilityId.")
            return ConversationOperationResult(ConversationOperationStatus.AMBIGUOUS_OBJECTIVE, projection(source.conversationId))
        }
        val payloadJson = interpretation.payloadJson?.takeIf(String::isNotBlank) ?: "{}"
        rejectUnsuppliedRepositorySource(capabilityId, payloadJson, source)?.let { return it }
        val preflight = try {
            capability.preflight(payloadJson, selectedObjective)
        } catch (error: IllegalArgumentException) {
            val diagnostic = "$capabilityId payload was rejected before admission: ${error.message.orEmpty()}"
            appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, diagnostic)
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId), diagnostic)
        }
        preflight?.let { existing ->
            appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, existing.summary)
            appendActivity(
                source.conversationId,
                selectedObjective?.objectiveId,
                if (existing.success) ACTIVITY_INFO else ACTIVITY_ATTENTION,
                existing.summary,
                existing.downstreamType,
                existing.downstreamId,
                existing.downstreamHash,
            )
            return ConversationOperationResult(ConversationOperationStatus.RECORDED, projection(source.conversationId))
        }
        val command = synchronized(authorityLock) {
            val events = store.events()
            if (source.intent == MESSAGE_INTENT_PROJECT_PROPOSAL &&
                latestObjectives(events, source.conversationId).singleOrNull()?.hash != selectedObjective?.hash
            ) {
                return ConversationOperationResult(ConversationOperationStatus.REJECTED, project(events, source.conversationId),
                    "Objective changed during project proposal.")
            }
            newConversationCommand(ConversationCommandProposal(
                commandId = nextCommandId(events),
                conversationId = source.conversationId,
                objectiveId = selectedObjective?.objectiveId,
                sourceMessageId = source.messageId,
                sourceMessageHash = source.hash,
                capabilityId = capabilityId,
                payloadJson = payloadJson,
                mutation = capability.descriptor.mutation,
                proposedAt = now(),
                hash = "",
            )).also(store::appendCommand)
        }
        if (command.mutation) {
            appendAssistant(source.conversationId, source, selectedObjective?.objectiveId, interpretation.response.ifBlank {
                "Command ${command.commandId} is awaiting admission with hash ${command.hash}."
            })
            return ConversationOperationResult(ConversationOperationStatus.ADMISSION_REQUIRED, projection(source.conversationId))
        }
        return execute(command)
    }

    private fun rejectUnsuppliedRepositorySource(
        capabilityId: String,
        payloadJson: String,
        source: ConversationMessage,
    ): ConversationOperationResult? {
        if (capabilityId != CAPABILITY_ONBOARD_REPOSITORY) return null
        val payload = try {
            Json.decodeFromString<OnboardRepositoryCapabilityPayload>(payloadJson)
        } catch (error: SerializationException) {
            val diagnostic = "Repository onboarding payload is invalid: ${error.message.orEmpty()}"
            appendAssistant(source.conversationId, source, source.objectiveId, diagnostic)
            return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId), diagnostic)
        }
        val location = payload.location.trim()
        val supplied = if (location.isBlank()) false else {
            val exactSource = Regex(
                """(?:^|[\s(<\[])${Regex.escape(location)}(?=${'$'}|\s|[)>\]]|[.,;](?=${'$'}|\s))|(["'`])${Regex.escape(location)}\1""",
            )
            synchronized(authorityLock) {
                store.events().mapNotNull { it.message }.any { message ->
                    message.conversationId == source.conversationId && message.messageId <= source.messageId &&
                        message.role == MESSAGE_ROLE_USER && exactSource.containsMatchIn(message.content)
                }
            }
        }
        if (supplied) return null
        val diagnostic = "Repository onboarding requires an exact existing source supplied by the user before this proposal. " +
            "The proposed location was not supplied. For a new product from nothing, use project creation and GREENFIELD_LOCAL genesis instead."
        appendAssistant(source.conversationId, source, source.objectiveId, diagnostic)
        return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(source.conversationId), diagnostic)
    }

    private suspend fun execute(command: ConversationCommandProposal): ConversationOperationResult {
        val capability = capabilities.resolve(command.capabilityId)
            ?: return ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(command.conversationId))
        val lock = objectiveLocks.computeIfAbsent(command.objectiveId ?: -command.commandId) { Mutex() }
        return lock.withLock {
            val current = synchronized(authorityLock) { store.events() }
            val terminal = current.mapNotNull { it.execution }.filter { it.commandId == command.commandId }
                .maxByOrNull { it.executionId }
            if (terminal?.state == COMMAND_CORRELATED) {
                return@withLock ConversationOperationResult(ConversationOperationStatus.ALREADY_RECORDED, projection(command.conversationId))
            }
            if (command.mutation && current.none { it.admission?.commandId == command.commandId }) {
                return@withLock ConversationOperationResult(ConversationOperationStatus.ADMISSION_REQUIRED, projection(command.conversationId))
            }
            val source = current.mapNotNull { it.message }.single { it.messageId == command.sourceMessageId }
            if (!current.currentProjectProposal(command)) {
                return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(command.conversationId),
                    "Objective revision changed before project creation.")
            }
            rejectUnsuppliedRepositorySource(command.capabilityId, command.payloadJson, source)?.let { rejected ->
                synchronized(authorityLock) { appendExecutionLocked(command, COMMAND_FAILED, diagnostic = rejected.diagnostic) }
                return@withLock rejected.copy(projection = projection(command.conversationId))
            }
            val objective = synchronized(authorityLock) {
                latestObjectives(store.events(), command.conversationId).singleOrNull { it.objectiveId == command.objectiveId }
            }
            if (capability.descriptor.allowedObjectiveStates.isNotEmpty() &&
                (objective == null || objective.state !in capability.descriptor.allowedObjectiveStates)) {
                return@withLock ConversationOperationResult(
                    ConversationOperationStatus.REJECTED,
                    projection(command.conversationId),
                    "Objective state changed before ${command.capabilityId} could dispatch.",
                )
            }
            if (command.mutation && objective != null) {
                val objectives = synchronized(authorityLock) { latestObjectives(store.events(), command.conversationId).associateBy { it.objectiveId } }
                if (objective.dependencyObjectiveIds.any { objectives[it]?.state != OBJECTIVE_COMPLETED }) {
                    return@withLock ConversationOperationResult(
                        ConversationOperationStatus.REJECTED,
                        projection(command.conversationId),
                        "Objective dependencies are not complete.",
                    )
                }
            }
            val adopted = if (terminal?.state == COMMAND_DISPATCHED) capability.reconcile(command, objective) else null
            val result = adopted ?: run {
                synchronized(authorityLock) { appendExecutionLocked(command, COMMAND_DISPATCHED) }
                runCatching { capability.execute(command.payloadJson, objective, command) }.getOrElse { error ->
                    synchronized(authorityLock) { appendExecutionLocked(command, COMMAND_FAILED, diagnostic = error.message.orEmpty()) }
                    appendActivity(command.conversationId, command.objectiveId, ACTIVITY_ATTENTION,
                        "${command.capabilityId} failed: ${error.message.orEmpty()}", "CONVERSATION_COMMAND", command.commandId.toString(), command.hash)
                    return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(command.conversationId), error.message.orEmpty())
                }
            }
            if (!result.success) {
                synchronized(authorityLock) { appendExecutionLocked(command, COMMAND_FAILED, diagnostic = result.summary) }
                appendActivity(command.conversationId, command.objectiveId, ACTIVITY_ATTENTION, result.summary,
                    result.downstreamType, result.downstreamId, result.downstreamHash)
                return@withLock ConversationOperationResult(ConversationOperationStatus.REJECTED, projection(command.conversationId), result.summary)
            }
            synchronized(authorityLock) {
                appendExecutionLocked(command, COMMAND_CORRELATED, result)
                val source = store.events().mapNotNull { it.message }.single { it.messageId == command.sourceMessageId }
                appendAssistantLocked(source, command.objectiveId, if (adopted != null) "Recovered after restart. ${result.summary}" else result.summary)
            }
            appendActivity(command.conversationId, command.objectiveId, ACTIVITY_INFO, result.summary,
                result.downstreamType, result.downstreamId, result.downstreamHash)
            ConversationOperationResult(ConversationOperationStatus.RECORDED, projection(command.conversationId))
        }
    }

    private fun appendAssistant(conversationId: Long, source: ConversationMessage, objectiveId: Long?, content: String) =
        synchronized(authorityLock) { appendAssistantLocked(source, objectiveId, content) }

    private fun appendAssistantLocked(source: ConversationMessage, objectiveId: Long?, content: String) {
        val events = store.events()
        val message = newConversationMessage(ConversationMessage(
            nextMessageId(events), source.conversationId,
            events.count { it.message?.conversationId == source.conversationId } + 1L,
            "assistant:${source.messageId}:${nextMessageId(events)}", MESSAGE_ROLE_ASSISTANT,
            content.ifBlank { "No additional detail was produced." }, objectiveId, source.messageId,
            "ORCHARD", now(), "",
        ))
        store.appendMessage(message)
    }

    private fun appendActivity(
        conversationId: Long,
        objectiveId: Long?,
        kind: String,
        summary: String,
        authorityType: String?,
        authorityId: String?,
        authorityHash: String?,
        modelProvenance: ConversationModelProvenance? = null,
        requirementClauses: List<RequirementClause>? = null,
        requirementBaselineReference: String? = null,
        requirementPracticeHashes: Map<String, String>? = null,
        intakeOpenQuestionReview: IntakeOpenQuestionReview? = null,
    ) = synchronized(authorityLock) {
        val events = store.events()
        store.appendActivity(newConversationActivity(ConversationActivity(
            nextActivityId(events), conversationId, objectiveId, kind, summary,
            authorityType, authorityId, authorityHash, now(), "", modelProvenance, requirementClauses,
            requirementBaselineReference, requirementPracticeHashes, intakeOpenQuestionReview,
        )))
    }

    private fun appendExecutionLocked(
        command: ConversationCommandProposal,
        state: String,
        result: ConversationCapabilityResult? = null,
        diagnostic: String = "",
    ) {
        val events = store.events()
        store.appendExecution(newConversationExecution(ConversationCommandExecution(
            nextExecutionId(events), command.commandId, command.hash, state,
            result?.downstreamType, result?.downstreamId, result?.downstreamHash, result?.repositoryRevision,
            diagnostic, now(), "",
        )))
    }

    private fun appendRollingSummaryLocked(conversationId: Long) {
        val events = store.events()
        val summarizedIds = events.mapNotNull { it.summary }.filter { it.conversationId == conversationId }
            .flatMapTo(mutableSetOf()) { it.sourceMessageIds }
        val unsummarized = events.mapNotNull { it.message }
            .filter { it.conversationId == conversationId && it.messageId !in summarizedIds }
        if (unsummarized.size < SUMMARY_BATCH_SIZE) return
        val source = unsummarized.take(SUMMARY_BATCH_SIZE)
        val content = source.joinToString("\n") { message ->
            "message:${message.messageId} role:${message.role} objective:${message.objectiveId ?: "none"} ${message.content.take(SUMMARY_CONTENT_CHARS)}"
        }
        val summary = newConversationSummary(ConversationSummaryRevision(
            summaryId = events.mapNotNull { it.summary }.maxOfOrNull { it.summaryId }?.plus(1) ?: 1,
            revision = 1,
            conversationId = conversationId,
            content = content,
            sourceMessageIds = source.map { it.messageId },
            createdAt = now(),
            hash = "",
        ))
        store.appendSummary(summary)
    }

    private fun resolveObjective(
        events: List<ConversationEvent>,
        conversationId: Long,
        explicitObjectiveId: Long?,
    ): ConversationObjectiveRevision? {
        val objectives = latestObjectives(events, conversationId)
        if (explicitObjectiveId != null) return objectives.singleOrNull { it.objectiveId == explicitObjectiveId }
        return objectives.filter { it.state in setOf(OBJECTIVE_READY, OBJECTIVE_ACTIVE, OBJECTIVE_BLOCKED, OBJECTIVE_PAUSED) }
            .singleOrNull()
    }

    private fun ConversationObjectiveRevision.intakePlan(proposal: String?): IntakePlan {
        val procedure = capabilities.resolve(CAPABILITY_CREATE_WORK_ITEM)?.descriptor?.takeIf {
            it.mutation && it.admissionRule == "EXACT_COMMAND_HASH" && OBJECTIVE_READY in it.allowedObjectiveStates
        }
        return planIntake(hash, listOf(outcome) + constraints,
            procedure?.let { "${it.owningService}:${it.id}:${it.admissionRule}" },
            hash.takeIf { state == OBJECTIVE_READY }, proposal)
    }

    private fun project(events: List<ConversationEvent>, conversationId: Long, afterEventId: Long = 0): ConversationProjection? {
        val projection = projectConversation(events, conversationId, afterEventId) ?: return null
        val objective = projection.objectives.singleOrNull()?.takeIf {
            it.projectId == null && it.dependencyObjectiveIds.isEmpty() &&
                (it.canRefineIntake() || it.state == OBJECTIVE_READY)
        } ?: return projection
        val proposal = projection.commands.firstOrNull {
            it.proposal.objectiveId == objective.objectiveId && it.proposal.mutation
        }?.proposal
        val requirements = if (objective.canRefineIntake() &&
            events.originalObjectiveSource(objective)?.intent == MESSAGE_INTENT_PROJECT_INTAKE
        ) {
            val receipt = events.intakeRequirementReceipt(objective)
            val baseline = intakeBaseline()
            val capabilityContext = intakeCapabilityContext(capabilities.descriptors(), objective.hash)
            val sources = events.intakeSources(objective)
            val requests = sources.requirementTexts()
            val initial = requirementAttention(requests, objective.hash, receipt?.hash, receipt?.obligations().orEmpty(),
                baseline.reference, baseline.practices, capabilityContext = capabilityContext)
            val candidates = receipt?.conceptCandidates(initial.passages, baseline.practiceHashes).orEmpty()
            val openQuestionReviews = receipt?.let { events.openQuestionReviews(it.hash) }.orEmpty()
            val answers = sources.intakeAnswers()
            val relationships = receipt?.actionCandidates(initial.passages, openQuestionReviews, answers.keys)
            if (candidates.isEmpty() && relationships == null) initial else requirementAttention(requests, objective.hash, receipt?.hash,
                receipt?.obligations().orEmpty(), baseline.reference, baseline.practices, candidates,
                relationships?.actions, relationships?.questions.orEmpty(), relationships?.models.orEmpty(), capabilityContext,
                answers = answers, receiptCoversCurrentSources = receipt?.authorityHash == objective.hash,
                relationshipReviews = relationships?.relationshipReviews.orEmpty(),
                observationClauses = relationships?.observationClauses.orEmpty(),
                reviewedSourceQuestions = relationships?.reviewedSourceQuestions.orEmpty()).let { attention ->
                val (openQuestions, sourceReviews) = receipt?.questionReviewCandidates(initial.passages, openQuestionReviews,
                    attention.actionReview, relationships?.questions.orEmpty()).orEmpty().partition {
                    it.kind == IntakeQuestionReviewKind.OPEN
                }
                attention.copy(
                    openQuestions = openQuestions,
                    sourceQuestionReviews = sourceReviews,
                    engineeringQuestions = receipt?.engineeringQuestions(initial.passages).orEmpty(),
                )
             }
        } else null
        return projection.copy(intakePlan = objective.intakePlan(proposal?.hash), requirementAttention = requirements)
    }

    private fun controlledObjective(
        prior: ConversationObjectiveRevision,
        request: ControlConversationObjectiveRequest,
    ): ConversationObjectiveRevision? = when (request.action) {
        OBJECTIVE_CONTROL_ADMIT -> prior.takeIf { it.state == OBJECTIVE_AWAITING_ADMISSION }?.copy(state = OBJECTIVE_READY)
        OBJECTIVE_CONTROL_PAUSE -> prior.takeIf { it.state in setOf(OBJECTIVE_READY, OBJECTIVE_ACTIVE, OBJECTIVE_BLOCKED) }?.copy(state = OBJECTIVE_PAUSED)
        OBJECTIVE_CONTROL_RESUME -> prior.takeIf { it.state == OBJECTIVE_PAUSED }?.copy(state = OBJECTIVE_READY)
        OBJECTIVE_CONTROL_CANCEL -> prior.takeIf { it.state !in setOf(OBJECTIVE_COMPLETED, OBJECTIVE_CANCELLED, OBJECTIVE_SUPERSEDED) }?.copy(state = OBJECTIVE_CANCELLED)
        OBJECTIVE_CONTROL_COMPLETE -> prior.takeIf { it.state in setOf(OBJECTIVE_READY, OBJECTIVE_ACTIVE, OBJECTIVE_BLOCKED) }?.copy(state = OBJECTIVE_COMPLETED)
        OBJECTIVE_CONTROL_SET_PRIORITY -> request.priority?.takeIf { it in 0..100 }?.let { prior.copy(priority = it) }
        OBJECTIVE_CONTROL_SET_DEPENDENCIES -> request.dependencyObjectiveIds?.let { prior.copy(dependencyObjectiveIds = it) }
        else -> null
    }
}

internal fun List<ConversationEvent>.currentProjectProposal(command: ConversationCommandProposal): Boolean {
    if (command.capabilityId != CAPABILITY_CREATE_WORK_ITEM) return true
    val source = firstOrNull { it.message?.messageId == command.sourceMessageId } ?: return false
    if (source.message?.intent != MESSAGE_INTENT_PROJECT_PROPOSAL) return true
    return none { it.eventId > source.eventId && it.objective?.objectiveId == command.objectiveId }
}

internal fun ConversationProjection.pendingClarification(objective: ConversationObjectiveRevision) =
    activities.lastOrNull {
        it.objectiveId == objective.objectiveId && it.authorityType == "REFINEMENT_QUESTION" &&
            (it.authorityId?.toLongOrNull() ?: 0) > objective.sourceMessageId
    }

private fun List<ConversationEvent>.openQuestionReviews(analysisReference: String): List<ConversationActivity> =
    mapNotNull { it.activity?.takeIf { activity -> activity.intakeOpenQuestionReview?.analysisReference == analysisReference } }

private fun List<ConversationMessage>.requirementTexts() = associate { "message:${it.messageId}@${it.hash}" to it.content }

private fun List<ConversationMessage>.intakeAnswers() = filter { it.intent == MESSAGE_INTENT_INTAKE_ANSWER }
    .associate { requireNotNull(it.intakeTarget) to "message:${it.messageId}@${it.hash}" }

private fun List<ConversationMessage>.reviewProposal(objective: ConversationObjectiveRevision): IntakeReview =
    reviewIntake(
        requirementTexts(),
        listOf(objective.outcome) + objective.constraints,
    )

internal fun IntakeReview.notice(): String {
    val gap = next?.requirement ?: return ""
    return " ${openIndexes.size} of $passageCount user requirement passages are not carried verbatim. " +
        (if (ungroundedFields.isEmpty()) "" else "Check fields $ungroundedFields for added assumptions (0 = outcome). ") +
        "Review omissions, paraphrases and superseded instructions before admission. " +
        "First check ${gap.claim.scope}: ${gap.purpose.orEmpty().take(240)}"
}

private fun projectConversation(events: List<ConversationEvent>, conversationId: Long, afterEventId: Long = 0): ConversationProjection? {
    val conversation = events.mapNotNull { it.conversation }.singleOrNull { it.conversationId == conversationId } ?: return null
    val commands = events.mapNotNull { it.command }.filter { it.conversationId == conversationId }
    val admissions = events.mapNotNull { it.admission }.associateBy { it.commandId }
    val executions = events.mapNotNull { it.execution }.groupBy { it.commandId }
    val objectives = latestObjectives(events, conversationId)
    return ConversationProjection(
        conversation,
        events.mapNotNull { it.message }.filter { it.conversationId == conversationId },
        objectives,
        commands.map { ConversationCommandView(it, admissions[it.commandId], executions[it.commandId].orEmpty()) },
        events.mapNotNull { it.summary }.filter { it.conversationId == conversationId },
        events.mapNotNull { it.activity }.filter { it.conversationId == conversationId },
        events.filter { it.eventId > afterEventId && eventConversationId(it, commands) == conversationId },
        events.lastOrNull()?.eventId ?: 0,
        objectives.singleOrNull()?.takeIf { it.canRefineIntake() }?.let { objective ->
            events.intakeSources(objective).takeIf { it.isNotEmpty() }?.reviewProposal(objective)
        },
    )
}

private fun eventConversationId(event: ConversationEvent, commands: List<ConversationCommandProposal>): Long? =
    event.conversation?.conversationId ?: event.message?.conversationId ?: event.objective?.conversationId ?:
    event.command?.conversationId ?: event.summary?.conversationId ?: event.activity?.conversationId ?:
    event.admission?.commandId?.let { id -> commands.singleOrNull { it.commandId == id }?.conversationId } ?:
    event.execution?.commandId?.let { id -> commands.singleOrNull { it.commandId == id }?.conversationId }

private fun latestObjectives(events: List<ConversationEvent>, conversationId: Long? = null): List<ConversationObjectiveRevision> =
    events.mapNotNull { it.objective }.filter { conversationId == null || it.conversationId == conversationId }
        .groupBy { it.objectiveId }.map { (_, revisions) -> revisions.maxBy { it.revision } }.sortedBy { it.objectiveId }

    private val executableStates = setOf(OBJECTIVE_READY, OBJECTIVE_ACTIVE, OBJECTIVE_BLOCKED)

private fun nextMessageId(events: List<ConversationEvent>) = events.mapNotNull { it.message }.maxOfOrNull { it.messageId }?.plus(1) ?: 1
private fun nextObjectiveId(events: List<ConversationEvent>) = events.mapNotNull { it.objective }.maxOfOrNull { it.objectiveId }?.plus(1) ?: 1
private fun nextCommandId(events: List<ConversationEvent>) = events.mapNotNull { it.command }.maxOfOrNull { it.commandId }?.plus(1) ?: 1
private fun nextAdmissionId(events: List<ConversationEvent>) = events.mapNotNull { it.admission }.maxOfOrNull { it.admissionId }?.plus(1) ?: 1
private fun nextExecutionId(events: List<ConversationEvent>) = events.mapNotNull { it.execution }.maxOfOrNull { it.executionId }?.plus(1) ?: 1
private fun nextActivityId(events: List<ConversationEvent>) = events.mapNotNull { it.activity }.maxOfOrNull { it.activityId }?.plus(1) ?: 1

fun conversationAuthorityHash(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }

private data class IntakeBaseline(
    val reference: String?,
    val practices: List<IntakeBaselinePractice>,
    val practiceHashes: Map<String, String>,
)

private fun intakeBaseline(): IntakeBaseline {
    val catalog = defaultEngineeringPractices().sortedBy { it.practiceId }
    val enabled = catalog.filter { it.enabled }
    return IntakeBaseline(
        catalog.takeIf { enabled.isNotEmpty() }?.let {
            "builtin-engineering-practices:${conversationAuthorityHash(Json.encodeToString(it))}"
        },
        enabled.map { IntakeBaselinePractice(it.practiceId, it.severity, it.applicability, it.requirement) },
        enabled.associate { it.practiceId to conversationAuthorityHash(Json.encodeToString(it)) },
    )
}

private fun intakeCapabilityContext(
    registeredCapabilities: List<ConversationCapabilityDescriptor>,
    revision: String,
): List<AttentionDependency> {
    val descriptors = registeredCapabilities.filterNot { it.mutation }
    if (descriptors.isEmpty()) return emptyList()
    val requirements = descriptors.mapIndexed { index, descriptor ->
        val descriptorHash = conversationAuthorityHash(Json.encodeToString(descriptor))
        val claim = AttentionClaim(
            descriptor.id,
            AttentionCondition.AVAILABLE,
            revision,
            "registered-read-only-conversation-method",
            descriptorHash,
        )
        AttentionRequirement(
            index + 1,
            claim,
            mandatory = false,
            criterionIndexes = emptyList(),
            purpose = "${descriptor.description} Result: ${descriptor.resultType}. " +
                "Owner: ${descriptor.owningService}. Allowed objective states: ${descriptor.allowedObjectiveStates}. " +
                "Registered read-only method only; this does not establish applicability, invocation, or permission.",
        )
    }
    val dependencies = requirements.associate { it.order to emptyList<Int>() }
    val evidence = requirements.map { requirement ->
        AttentionEvidence(
            requirement.claim,
            AttentionFact(
                AttentionEvidenceKind.LOCAL,
                "conversation-capability:${requirement.claim.capability}@${requirement.claim.environment}",
                CapabilityDecision.SUPPORTED,
            ),
        )
    }
    return AttentionDependencyGraph(dependencies, requirements)
        .evaluate(evidence)
        .project(dependencies.keys)
        .flatMap { it.prerequisites }
}

private const val SUMMARY_BATCH_SIZE = 24
private const val SUMMARY_CONTENT_CHARS = 160
private val ONBOARDING_ACTION = Regex("""\bonboard(?:ing)?\b""", RegexOption.IGNORE_CASE)
private val HTTP_REPOSITORY_SOURCE = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
private val ABSOLUTE_REPOSITORY_SOURCE = Regex("""(?:^|\s)/\S+""")