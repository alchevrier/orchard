package com.orchard.backend.conversation

import com.orchard.backend.company.AUDIT_CONFORMING
import com.orchard.backend.company.AuditJudgment
import com.orchard.backend.company.CompanyAcceptance
import com.orchard.backend.company.CompanyProjectView
import com.orchard.backend.company.LocalPromotion
import com.orchard.backend.company.ROLE_ARCHITECTURE_AUDITOR
import com.orchard.backend.agent.CandidatePullRequest
import com.orchard.backend.agent.CandidatePullRequestCorrection
import com.orchard.backend.agent.CandidatePullRequestEvidence
import com.orchard.backend.agent.CandidatePullRequestReviewFinding
import com.orchard.backend.agent.CANDIDATE_REVIEW_INTENT
import com.orchard.backend.agent.REVIEW_CORRECTION_CANDIDATE_REPAIR
import com.orchard.backend.agent.candidatePullRequestHash
import com.orchard.backend.agent.newCandidatePullRequestCorrection
import com.orchard.backend.agent.newCandidatePullRequestReview
import com.orchard.backend.resource.MachineCapacityMonitor
import com.orchard.backend.resource.MachineCapacitySnapshot
import com.orchard.backend.resource.MachineResourceController
import com.orchard.backend.resource.MachineUsagePolicy
import com.orchard.backend.resource.ModelResourceDemand
import com.orchard.backend.resource.TransientMachineUsagePolicyStore
import com.orchard.backend.vector.MODEL_CAPABILITY_STRICT_JSON
import com.orchard.backend.vector.ModelBindingProfile
import com.orchard.backend.vector.ModelExecutionProfile
import com.orchard.backend.vector.ModelGeneration
import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.ModelResponseFormat
import com.orchard.backend.vector.CatalogModelProvider
import com.orchard.backend.vector.defaultLocalModelProviderCatalog
import com.orchard.backend.vector.accountModelOutput
import com.orchard.backend.standards.defaultEngineeringPractices
import com.orchard.backend.attention.AttentionDecision
import com.orchard.backend.vector.DefaultModelExecutionProfiles
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.IntakeOpenQuestionDisposition
import com.orchard.backend.attention.IntakeQuestionActionTargetCandidate
import com.orchard.backend.config.OrchardOperationMode
import com.orchard.backend.knowledge.engineeringFoundations
import com.orchard.backend.pilot.compilePilotIntake
import com.orchard.backend.vector.ModelBoundaryTraceEvent
import com.orchard.backend.vector.ModelBoundaryTraceStore
import com.orchard.backend.workspaceApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.server.testing.testApplication
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.api.DocumentIntent
import com.orchard.backend.workspace.ACTION_CREATE
import com.orchard.backend.workspace.DEFAULT_DELIVERY_WORKFLOW_ID
import com.orchard.backend.workspace.ENTITY_EPIC
import com.orchard.backend.workspace.ENTITY_PROJECT
import com.orchard.backend.workspace.ExperienceContract
import com.orchard.backend.workspace.MESSAGE_READY
import com.orchard.backend.workspace.PROJECT_GREENFIELD_LOCAL
import com.orchard.backend.workspace.ProjectGenesisStatus
import com.orchard.backend.workspace.ProjectGenesisSubmission
import java.util.concurrent.atomic.AtomicInteger
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ConversationConductorTest {
    @Test
    fun `Genesis context is current and scoped and invalid submissions never reach admission`() = runBlocking {
        val workspace = WorkspaceStore()
        workspace.beginBatch()
        for (title in listOf("Selected", "Unrelated")) {
            assertTrue(workspace.applyIntent(DocumentIntent(
                ACTION_CREATE, ENTITY_PROJECT, DEFAULT_DELIVERY_WORKFLOW_ID, title = title,
            )))
        }
        for (projectId in 1..2) {
            assertTrue(workspace.applyIntent(DocumentIntent(
                ACTION_CREATE, ENTITY_EPIC, DEFAULT_DELIVERY_WORKFLOW_ID, projectId = projectId, title = "Outcome $projectId",
            )))
        }
        workspace.commitBatch()
        assertEquals(ProjectGenesisStatus.RECORDED, workspace.advanceProjectGenesis(1, ProjectGenesisSubmission(
            classification = PROJECT_GREENFIELD_LOCAL, productIntent = "Deliver the content service and its tests.", baseRevision = 0,
        )).status)
        val revision = requireNotNull(workspace.snapshot(MESSAGE_READY).projectGenesis.first { it.projectId == 1 }.revision)
        val submission = ProjectGenesisSubmission(
            experience = ExperienceContract(
                audience = "Developers", productPromise = "Look up persisted content.",
                primaryJourney = listOf("Start the service", "Fetch content"),
                interactionPrinciples = listOf("Predictable HTTP"), emotionalQualities = listOf("Confident"),
                mustNotFeelLike = listOf("An untested stub"),
            ),
            baseRevision = revision.revision,
            baseHash = revision.hash,
        )
        val objectiveTurn = objectiveTurn("Deliver content lookup").let { turn ->
            turn.copy(objective = requireNotNull(turn.objective).copy(projectId = 1))
        }
        val interpreter = QueueInterpreter(
            objectiveTurn,
            commandTurn(CAPABILITY_ADVANCE_PROJECT_GENESIS).copy(
                payloadJson = """{"projectId":1,"submission":{"experience":{"primaryJourney":["Wrong phase payload"]}}}""",
            ),
            commandTurn(CAPABILITY_ADVANCE_PROJECT_GENESIS).copy(payloadJson = Json.encodeToString(
                AdvanceProjectGenesisCapabilityPayload(1, submission.copy(
                    experience = null, classification = PROJECT_GREENFIELD_LOCAL,
                )),
            )),
            commandTurn(CAPABILITY_ADVANCE_PROJECT_GENESIS).copy(payloadJson = Json.encodeToString(
                AdvanceProjectGenesisCapabilityPayload(1, submission.copy(baseRevision = 0, baseHash = null)),
            )),
            commandTurn(CAPABILITY_ADVANCE_PROJECT_GENESIS).copy(
                payloadJson = Json.encodeToString(AdvanceProjectGenesisCapabilityPayload(1, submission)),
            ),
        )
        val store = TransientConversationStore()
        val registry = defaultConversationCapabilities(workspace)
        val compiler = ConversationContextCompiler(workspace = workspace)
        val service = ConversationConductorService(store, interpreter, registry, compiler, now = { NOW })
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Genesis")).projection).conversation.conversationId
        val initialResult = service.submitMessage(conversationId, SubmitConversationMessageRequest(
            "initial-goal", 1, "Deliver the content service and its tests.",
        ))
        assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, initialResult.status, initialResult.diagnostic)
        val initial = requireNotNull(initialResult.projection)
        val objective = initial.objectives.single()
        val source = initial.messages.first()
        service.controlObjective(objective.objectiveId, ControlConversationObjectiveRequest(
            OBJECTIVE_CONTROL_ADMIT, source.messageId, source.hash,
        ))
        for ((index, diagnostic) in listOf("baseRevision", "INVALID_TRANSITION", "STALE_REVISION").withIndex()) {
            val result = service.submitMessage(conversationId, SubmitConversationMessageRequest(
                "invalid-$index", requireNotNull(service.projection(conversationId)).messages.size + 1L,
                "Continue the original requirement.", objective.objectiveId,
            ))
            assertEquals(ConversationOperationStatus.REJECTED, result.status)
            assertTrue(result.diagnostic.contains(diagnostic), result.diagnostic)
            assertTrue(requireNotNull(result.projection).commands.isEmpty())
            assertEquals(revision, workspace.snapshot(MESSAGE_READY).projectGenesis.first { it.projectId == 1 }.revision)
        }
        val proposed = service.submitMessage(conversationId, SubmitConversationMessageRequest(
            "valid-submission", requireNotNull(service.projection(conversationId)).messages.size + 1L,
            "Continue the original requirement.", objective.objectiveId,
        ))
        assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposed.status)
        assertEquals(revision, interpreter.contexts.last().projectGenesis?.revision)
        assertEquals(listOf(ConversationContextEpic(3, "Outcome 1")), interpreter.contexts.last().projectEpics)
        assertEquals(revision, workspace.snapshot(MESSAGE_READY).projectGenesis.first { it.projectId == 1 }.revision)
        val command = requireNotNull(proposed.projection).commands.single().proposal
        assertEquals(ConversationOperationStatus.RECORDED,
            service.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash)).status)
        val refreshed = compiler.compile(store.events(), conversationId, objective.objectiveId, registry.descriptors())
        assertEquals("ARCHITECTURE", refreshed.projectGenesis?.phase)
        assertEquals(revision.revision + 1, refreshed.projectGenesis?.revision?.revision)
        assertTrue(refreshed.projectGenesis?.revision?.hash != revision.hash)
        assertNull(compiler.compile(store.events(), conversationId, null, registry.descriptors()).projectGenesis)
    }

    @Test
    fun `requirement output budget uses the model tokenizer instead of rejecting by UTF-8 byte length`() = runBlocking {
        val source = "A".repeat(2_200)
        val concepts = (1..8).joinToString(",") { """{"name":"Concern $it","rationale":"${"A".repeat(500)}","practiceIds":[]}""" }
        val output = """{"models":[],"passages":[{"sourceId":"R0","clauses":[{"span":"all","role":"BEHAVIOR","concepts":[$concepts],
            "actions":[{"id":"A1","span":"all","qualifiers":[],"modelTargets":[]}]}]}]}"""
        val binding = ModelBindingProfile("local-model", "ollama-local", "gpt-oss:120b",
            131_072, setOf(MODEL_CAPABILITY_STRICT_JSON))
        val accounting = accountModelOutput(output, binding)
        assertTrue(output.encodeToByteArray().size > 4_000)
        assertTrue(accounting.totalTokens < 4_000, accounting.toString())
        val prompts = mutableListOf<String>()
        val interpreter = localInterpreter(prompts, ArrayDeque(listOf(output)), accounting.totalTokens, binding, wireOutput = true)
        val conductor = service(TransientConversationStore(), interpreter)
        val id = assertNotNull(conductor.create(CreateConversationRequest("Long exact requirement")).projection)
            .conversation.conversationId
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest(
            "long-requirement", 1, source, intent = MESSAGE_INTENT_PROJECT_INTAKE,
        )).projection).objectives.single()

        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))

        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        assertEquals(1, assertNotNull(result.projection?.requirementAttention?.actionReview).actions.size)
    }

    @Test
    fun `oversized source registry stops before provider dispatch`() = runBlocking {
        val prompts = mutableListOf<String>()
        val conductor = service(TransientConversationStore(), localInterpreter(prompts, ArrayDeque()))
        val id = assertNotNull(conductor.create(CreateConversationRequest("Large request")).projection).conversation.conversationId
        val source = "X ".repeat(4_000).trimEnd()
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest(
            "large-registry", 1, source, intent = MESSAGE_INTENT_PROJECT_INTAKE,
        )).projection).objectives.single()
        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
        assertTrue("$REQUIREMENT_CONTRACT BUDGET_EXCEEDED: source prompt and native schema" in result.diagnostic, result.diagnostic)
        assertTrue(prompts.isEmpty())
        assertEquals(draft, result.projection?.objectives?.single())
    }

    @Test
    fun `small onboarding turn admits actual context demand instead of full aperture`() = runBlocking {
        var admittedInputTokens = 0
        var executionContextTokens = 0
        var executionPrompt = ""
        val provider = object : ModelProvider {
            override suspend fun triage(prompt: String): String = error("unused")
            override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspaceText: String): String = error("unused")
            override fun bindingProfile() = ModelBindingProfile(
                "local-model",
                "ollama-local",
                "qwen3-coder:30b",
                131_072,
                setOf(MODEL_CAPABILITY_STRICT_JSON),
            )
            override fun resourceDemand(profile: ModelExecutionProfile) = ModelResourceDemand(52_000, 1)
            override fun resourceDemand(profile: ModelExecutionProfile, inputTokens: Int): ModelResourceDemand {
                admittedInputTokens = inputTokens
                return ModelResourceDemand(inputTokens.toLong() + profile.outputBudgetTokens, 1)
            }
            override suspend fun executeConversation(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration {
                executionPrompt = prompt
                executionContextTokens = contextWindowTokens
                return ModelGeneration("{\"speechAct\":\"INFORMATION\",\"response\":\"Ready.\"}", admittedInputTokens, 8)
            }
        }
        val resources = MachineResourceController(
            TransientMachineUsagePolicyStore(MachineUsagePolicy(100, 0, 1)),
            object : MachineCapacityMonitor {
                override fun snapshot() = MachineCapacitySnapshot(30_000, 30_000, 8, 0.0)
            },
        )
        val interpreter = ModelConversationInterpreter(listOf(provider), resources)
        val context = ConversationContextManifest(1, recentMessages = emptyList(), objectives = emptyList(), commandStates = emptyList(), summaries = emptyList(), capabilities = emptyList())
        val message = ConversationMessage(1, 1, 1, "client-onboarding-0001", MESSAGE_ROLE_USER, "Onboard https://example.com/acme/repository.git", actor = "HUMAN", createdAt = NOW, hash = HASH)

        val result = interpreter.interpret(context, message)

        assertEquals("Ready.", result.interpretation.response)
        assertTrue(admittedInputTokens in 1 until 26_000)
        assertEquals(admittedInputTokens + 4_000, executionContextTokens)
        assertEquals("ADMITTED", result.resourceDecision)
        assertTrue(executionPrompt.contains("The top-level keys are exactly speechAct, response, objective, capabilityId, payloadJson, commandId, and commandHash."))
        assertTrue(executionPrompt.contains("Never return a top-level payload key or a nested payload object."))
        assertTrue(executionPrompt.contains("A credential-free HTTP(S) Git URL is sufficient for ONBOARD_REPOSITORY"))
        assertTrue(executionPrompt.contains("A domain action does not require a separate objective"))
        assertTrue(executionPrompt.contains("A valid objective response has this exact outer shape"))
        assertTrue(executionPrompt.contains("\"objective\":{\"projectId\":5,\"title\":\"Prevent background model starvation\""))
        assertTrue(executionPrompt.contains("Never return PROPOSE_OBJECTIVE with objective set to null."))
        assertTrue(executionPrompt.contains("The first output character must be { and the last output character must be }."))
        assertTrue(executionPrompt.contains("\"payloadJson\":\"{\\\"source\\\":\\\"GIT_URL\\\""))
    }

    @Test
    fun `default registry exposes typed project setup authority`() {
        val descriptors = defaultConversationCapabilities(WorkspaceStore()).descriptors().associateBy { it.id }
        val setupCapabilities = setOf(
            CAPABILITY_CREATE_WORK_ITEM,
            CAPABILITY_BIND_REPOSITORY,
            CAPABILITY_INSPECT_PROJECT_GENESIS,
            CAPABILITY_ADVANCE_PROJECT_GENESIS,
            CAPABILITY_ADMIT_PROJECT_GENESIS,
        )

        assertTrue(descriptors.keys.containsAll(setupCapabilities))
        assertTrue(setupCapabilities.map(descriptors::getValue).all {
            it.owningService.isNotBlank() && it.resultType.isNotBlank() && it.idempotencyStrategy.isNotBlank()
        })
        assertEquals("NONE", descriptors.getValue(CAPABILITY_INSPECT_PROJECT_GENESIS).admissionRule)
        assertEquals("EXACT_COMMAND_HASH", descriptors.getValue(CAPABILITY_ADMIT_PROJECT_GENESIS).admissionRule)
    }

    @Test
    fun `configured registry exposes admitted onboarding and model authority`() {
        val workspace = WorkspaceStore()
        val modelRegistry = com.orchard.backend.vector.ModelProviderRegistry(
            com.orchard.backend.vector.TransientModelProviderCatalogStore(),
        )
        val descriptors = defaultConversationCapabilities(
            workspace = workspace,
            definitionIntelligence = com.orchard.backend.agent.DefinitionIntelligenceService(
                workspace,
                modelRegistry.providers(),
                com.orchard.backend.vector.TransientModelProfileSettingsStore(),
            ),
            repositoryOnboarding = com.orchard.backend.workspace.RepositoryOnboardingService(
                workspace,
                kotlin.io.path.createTempDirectory("orchard-capability-onboarding-"),
            ),
            modelProviderRegistry = modelRegistry,
        ).descriptors().associateBy { it.id }

        assertEquals("EXACT_COMMAND_HASH", descriptors.getValue(CAPABILITY_ONBOARD_REPOSITORY).admissionRule)
        assertTrue(descriptors.getValue(CAPABILITY_ONBOARD_REPOSITORY).allowedObjectiveStates.isEmpty())
        assertEquals("NONE", descriptors.getValue(CAPABILITY_INSPECT_MODEL_CONFIGURATION).admissionRule)
        assertEquals("EXACT_COMMAND_HASH", descriptors.getValue(CAPABILITY_REGISTER_MODEL).admissionRule)
        assertTrue(descriptors.getValue(CAPABILITY_ASSIGN_MODEL_PROFILE).allowedObjectiveStates.isEmpty())
        modelRegistry.close()
    }

    @Test
    fun `project intake preserves intent without inference and identifies a missing creation procedure`() = runBlocking {
        val interpreter = QueueInterpreter(commandTurn("MUTATE_TEST"))
        val service = service(TransientConversationStore(), interpreter, testCapability("MUTATE_TEST", mutation = true) {
            error("Intake must not dispatch commands")
        })
        val id = requireNotNull(service.create(CreateConversationRequest("New project")).projection).conversation.conversationId
        val result = service.submitMessage(id, SubmitConversationMessageRequest(
            "client-intake-0001", 1, "Create a local service.", intent = MESSAGE_INTENT_PROJECT_INTAKE,
        ))
        assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, result.status)
        assertEquals(0, interpreter.calls.get())
        val projection = assertNotNull(result.projection)
        assertTrue(projection.commands.isEmpty())
        val objective = projection.objectives.single()
        assertEquals("Create a local service.", objective.outcome)
        assertEquals(1, projection.intakePlan?.next?.requirement?.order)
        assertEquals(ConversationOperationStatus.REJECTED, service.controlObjective(objective.objectiveId,
            ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_ADMIT, objective.sourceMessageId, objective.sourceMessageHash)).status)
    }

    @Test
    fun `a changed intake objective cannot authorize a stale project proposal`() = runBlocking {
        val workspace = WorkspaceStore()
        val conductor = ConversationConductorService(TransientConversationStore(),
            ModelConversationInterpreter(emptyList()), defaultConversationCapabilities(workspace))
        val id = assertNotNull(conductor.create(CreateConversationRequest("Export")).projection).conversation.conversationId
        val proposal = conductor.submitMessage(id, SubmitConversationMessageRequest(
            "project-description", 1, "Export local records.", intent = MESSAGE_INTENT_PROJECT_INTAKE,
        ))
        val draft = assertNotNull(proposal.projection).objectives.single()
        val admission = conductor.controlObjective(draft.objectiveId, ControlConversationObjectiveRequest(
            OBJECTIVE_CONTROL_ADMIT, draft.sourceMessageId, draft.sourceMessageHash, expectedObjectiveHash = draft.hash,
        ))
        val ready = assertNotNull(admission.projection).objectives.single()
        val prepared = conductor.submitMessage(id, SubmitConversationMessageRequest(
            "project-proposal", 3, "Propose creation.", ready.objectiveId,
            intent = MESSAGE_INTENT_PROJECT_PROPOSAL, expectedObjectiveHash = ready.hash,
        ))
        val command = assertNotNull(prepared.projection).commands.single().proposal
        val changed = conductor.controlObjective(ready.objectiveId, ControlConversationObjectiveRequest(
            OBJECTIVE_CONTROL_SET_PRIORITY, ready.sourceMessageId, ready.sourceMessageHash, priority = 75,
            expectedObjectiveHash = ready.hash,
        ))
        assertEquals(ConversationOperationStatus.RECORDED, changed.status)
        val rejected = conductor.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
        assertEquals(ConversationOperationStatus.REJECTED, rejected.status)
        assertNull(assertNotNull(rejected.projection).commands.single().admission)
        assertEquals(0, workspace.entityCount)
    }

    private fun promptSources(prompt: String): Map<String, JsonObject> =
        Json.parseToJsonElement(prompt.substringAfterLast("\nUser sources (only these source and token IDs are valid):\n"))
            .jsonObject.mapValues { it.value.jsonObject }

    // Keep behavior fixtures readable; dedicated contract tests send the actual wire form.
    private fun encodeIntakeFixture(prompt: String, fixture: String): String {
        val sources = promptSources(prompt).values.toList()
        val root = Json.parseToJsonElement(fixture).jsonObject
        fun encode(item: JsonObject, source: JsonObject, from: Int = 0): JsonObject {
            val text = source.getValue("text").jsonPrimitive.content
            val quote = item.getValue("quote").jsonPrimitive.content
            val start = text.indexOf(quote, from)
            var cursor = 0
            val offsets = source.getValue("tokens").jsonObject.mapValues { (_, value) ->
                val token = value.jsonPrimitive.content
                val offset = text.indexOf(token, cursor)
                require(offset >= cursor && text.substring(cursor, offset).isBlank())
                cursor = offset + token.length
                offset until cursor
            }
            val range = if (text == quote) "all" else {
                val first = offsets.entries.single { it.value.first == start }.key
                val last = offsets.entries.single { it.value.last + 1 == start + quote.length }.key
                if (first == last) first else "$first:$last"
            }
            return JsonObject(item - "quote" + ("span" to JsonPrimitive(range)))
        }
        val groups = root.getValue("passages").jsonArray.mapIndexed { index, slot ->
            val source = sources[index]
            val text = source.getValue("text").jsonPrimitive.content
            var cursor = 0
            val clauses = slot.jsonArray.map { element ->
                val clause = element.jsonObject
                val quote = clause.getValue("quote").jsonPrimitive.content
                val start = text.indexOf(quote, cursor)
                val mapped = encode(clause, source, cursor)
                cursor = start + quote.length
                JsonObject(mapped + ("actions" to JsonArray(clause.getValue("actions").jsonArray.map { entry ->
                    val action = entry.jsonObject
                    JsonObject(encode(action, source, start) + ("qualifiers" to JsonArray(
                        action.getValue("qualifiers").jsonArray.map { encode(it.jsonObject, source, start) },
                    )))
                })))
            }
            JsonObject(mapOf("sourceId" to JsonPrimitive("R$index"), "clauses" to JsonArray(clauses)))
        }
        val models = root.getValue("models").jsonArray.map { entry ->
            val model = entry.jsonObject
            val passage = model.getValue("passage").jsonPrimitive.content.toInt()
            val source = sources[passage]
            JsonObject(encode(model, source) - "passage" + mapOf(
                "sourceId" to JsonPrimitive("R$passage"),
                "attributes" to JsonArray(model.getValue("attributes").jsonArray.map { encode(it.jsonObject, source) }),
            ))
        }
        return JsonObject(mapOf("models" to JsonArray(models), "passages" to JsonArray(groups))).toString()
    }

    private fun localInterpreter(
        prompts: MutableList<String>,
        outputs: ArrayDeque<String>,
        tokens: Int = 60,
        binding: ModelBindingProfile = ModelBindingProfile("local-model", "ollama-local", "qwen3-coder:30b",
            131_072, setOf(MODEL_CAPABILITY_STRICT_JSON)),
        wireOutput: Boolean = false,
    ): ModelConversationInterpreter {
        val provider = object : ModelProvider {
            override suspend fun triage(prompt: String): String = error("unused")
            override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspaceText: String): String = error("unused")
            override fun bindingProfile() = binding
            override suspend fun executeStructured(
                prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, format: ModelResponseFormat,
            ): ModelGeneration {
                assertEquals(REQUIREMENT_CONTRACT, format.versionedId)
                prompts += prompt
                val output = outputs.removeFirstOrNull() ?: throw java.io.IOException("Provider offline")
                return ModelGeneration(if (wireOutput) output else encodeIntakeFixture(prompt, output), 100, tokens)
            }
            override suspend fun executeConversation(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration {
                prompts += prompt
                val output = outputs.removeFirstOrNull() ?: throw java.io.IOException("Provider offline")
                return ModelGeneration(output, 100, tokens)
            }
        }
        return ModelConversationInterpreter(listOf(provider))
    }

    @Test
    fun `greenfield attention derives tentative obligations only from user requirements and survives restart`() = runBlocking {
        val directory = kotlin.io.path.createTempDirectory("orchard-requirements-")
        try {
            val prompts = mutableListOf<String>()
            val interpreter = localInterpreter(prompts, ArrayDeque(listOf(
                """{"models":[],"passages":[[{"quote":"Export records; never send them online.","role":"BEHAVIOR",
                    "actions":[{"id":"A1","quote":"Export records","qualifiers":[],"modelTargets":[]},{"id":"A2","quote":"send them online",
                    "qualifiers":[{"quote":"never","relationship":"prohibits sending"}],"modelTargets":[]}],"concepts":[
                        {"name":"Data locality","rationale":"The request limits transfer.","practiceIds":["AUTHORITY_INTEGRITY","SECRET_EXTERNAL_AUTHORITY"]}]}],
                    [{"quote":"Choose a format.","role":"UNSPECIFIED","question":"Which format meets the constraints?",
                        "actions":[{"id":"A3","quote":"Choose a format","qualifiers":[],"modelTargets":[]}],
                        "questionTargets":["A1","A3"],"concepts":[]}],
                    [{"quote":"Choose retention.","role":"UNSPECIFIED","question":"How long should records be retained?",
                        "actions":[{"id":"A4","quote":"Choose retention","qualifiers":[],"modelTargets":[]}],
                        "questionTargets":["A4"],"concepts":[]}]]}""",
                """{"models":[],"passages":[[{"quote":"Export records; never send them online.","role":"BEHAVIOR","concepts":[],
                    "actions":[{"id":"A1","quote":"Export records","qualifiers":[],"modelTargets":[]},
                    {"id":"A2","quote":"send them online","qualifiers":[{"quote":"never","relationship":"prohibits sending"}],"modelTargets":[]}]}],
                    [{"quote":"Choose a format.","role":"BEHAVIOR","concepts":[],
                    "actions":[{"id":"A3","quote":"Choose a format","qualifiers":[],"modelTargets":[]}]}],
                    [{"quote":"Choose retention.","role":"BEHAVIOR","concepts":[],
                    "actions":[{"id":"A4","quote":"Choose retention","qualifiers":[],"modelTargets":[]}]}],
                    [{"quote":"Never send records online even on retry.","role":"PROHIBITION","concepts":[],"actions":[]}],
                    [{"quote":"Use CSV.","role":"DECISION","concepts":[],"actions":[],
                    "actionLinks":[{"target":"A3","relationship":"selects the format"}]}],
                    [{"quote":"Retain for 30 days.","role":"DECISION","concepts":[],"actions":[],
                    "actionLinks":[{"target":"A4","relationship":"selects the retention period"}]}]]}""",
            )))
            fun reopen() = service(FileConversationStore(directory), interpreter)
            val id = assertNotNull(reopen().create(CreateConversationRequest("Unrelated title")).projection).conversation.conversationId
            val result = reopen().submitMessage(id, SubmitConversationMessageRequest("initial-request", 1,
                "Export records; never send them online.\nChoose a format.\nChoose retention.", intent = MESSAGE_INTENT_PROJECT_INTAKE))
            val draft = assertNotNull(result.projection).objectives.single()
            val initialAttention = assertNotNull(result.projection?.requirementAttention)
            val practices = defaultEngineeringPractices().sortedBy { it.practiceId }
            assertEquals("builtin-engineering-practices:${conversationAuthorityHash(Json.encodeToString(practices))}",
                initialAttention.baselineReference)
            assertEquals(practices.filter { it.enabled }.map { it.practiceId },
                initialAttention.baselineQuestions.map { it.practice.id })
            assertTrue(initialAttention.baselineQuestions.all {
                it.dependency.decision == AttentionDecision.INVESTIGATE &&
                    it.dependency.evidence.isEmpty() && it.dependency.requirement.criterionIndexes.isEmpty()
            })
            val request = AnalyzeRequirementsRequest(draft.hash)
            val analyzed = reopen().analyzeRequirements(draft.objectiveId, request)
            assertEquals(ConversationOperationStatus.RECORDED, analyzed.status, analyzed.diagnostic)
            val projection = assertNotNull(reopen().projection(id))
            val attention = assertNotNull(projection.requirementAttention)
            assertEquals(initialAttention.baselineReference, attention.baselineReference)
            assertEquals(initialAttention.baselineQuestions.map { it.dependency }, attention.baselineQuestions.map { it.dependency })
            assertNull(attention.assignment)
            assertEquals(listOf("BEHAVIOR", "UNSPECIFIED", "UNSPECIFIED"), attention.obligations.map { it.claim.capability })
            assertEquals("Export records; never send them online.", attention.obligations[0].purpose)
            assertTrue(attention.passages.all { draft.sourceMessageHash in it.messageReference })
            assertTrue("Unrelated title" !in prompts.single())
            assertTrue(promptSources(prompts.single()).values.any {
                "never send them online." in it.getValue("text").jsonPrimitive.content
            })
            assertTrue("SECRET_EXTERNAL_AUTHORITY" in prompts.single())
            val candidate = attention.conceptCandidates.single()
            val receipt = projection.activities.single { it.authorityType == REQUIREMENT_ANALYSIS }
            assertEquals("Export records; never send them online.", candidate.quote)
            assertEquals(attention.passages[0].messageReference, candidate.messageReference)
            assertEquals(receipt.hash, candidate.analysisReference)
            val review = assertNotNull(attention.actionReview)
            assertEquals(listOf("Export records", "send them online", "Choose a format", "Choose retention"), review.actions.map { it.quote })
            assertEquals("Export records; never send them online.", review.actions[1].clauseQuote)
            assertEquals(listOf(review.questions.first()), review.actions[0].questions)
            assertTrue(review.actions[1].questions.isEmpty())
            assertEquals("never", review.actions[1].qualifiers.single().quote)
            assertEquals("prohibits sending", review.actions[1].qualifiers.single().relationship)
            assertEquals(attention.passages[0].messageReference, review.actions[0].messageReference)
            assertEquals(attention.passages[1].messageReference, review.questions.first().messageReference)
            assertEquals(receipt.hash, review.actions[0].analysisReference)
            assertTrue(review.dependencies[2].dependsOn.isEmpty())
            assertTrue(review.dependencies[3].dependsOn.isEmpty())
            assertEquals("Which format meets the constraints?", review.next?.requirement?.purpose)
            assertTrue(review.dependencies.all { it.decision == AttentionDecision.INVESTIGATE &&
                it.prerequisites.all { dependency -> dependency.evidence.isEmpty() } })
            assertEquals(initialAttention.baselineReference, candidate.baselineReference)
            assertTrue(attention.baselineQuestions.filter { it.practice.id in candidate.practiceIds }.all {
                it.candidateConcepts == listOf(candidate) && it.dependency.decision == AttentionDecision.INVESTIGATE &&
                    it.dependency.evidence.isEmpty()
            })
            val hashes = requireNotNull(receipt.requirementPracticeHashes)
            val invalidated = receipt.conceptCandidates(attention.passages,
                hashes + ("AUTHORITY_INTEGRITY" to "e".repeat(64))).single()
            assertEquals(listOf("SECRET_EXTERNAL_AUTHORITY"), invalidated.practiceIds)
            assertEquals(listOf("AUTHORITY_INTEGRITY"), invalidated.stalePracticeIds)
            assertEquals(candidate.name, invalidated.name)
            assertEquals(invalidated, receipt.conceptCandidates(attention.passages, hashes - "AUTHORITY_INTEGRITY").single())
            assertEquals(draft, projection.objectives.single())
            assertTrue(projection.commands.isEmpty())
            assertEquals(ConversationOperationStatus.REJECTED, reopen().analyzeRequirements(draft.objectiveId, request).status)
            fun actions(current: ConversationProjection) = compilePilotIntake(current, OrchardOperationMode.PILOTED, null,
                Instant.parse("2026-12-24T00:00:00Z")).authorizedActions
            fun feedback(current: ConversationProjection, actionId: String, text: String): SubmitConversationMessageRequest {
                val action = actions(current).single { it.id == actionId }
                assertEquals("HUMAN_AUTHORITY", action.costClass)
                return Json.decodeFromString(JsonObject(action.requestBody + ("content" to JsonPrimitive(text))).toString())
            }
            val amend = feedback(projection, "refine-intake-action-1", "Never send records online even on retry.")
            assertEquals(review.actions[0].reference(), amend.intakeTarget)
            assertTrue(actions(projection).none { it.id == "refine-intake-objective" })
            val blocked = reopen().submitMessage(id, amend.copy(intakeTarget = review.actions[1].reference()))
            assertEquals(ConversationOperationStatus.REJECTED, blocked.status)
            assertEquals(projection, blocked.projection)
            val broad = reopen().submitMessage(id, amend.copy(intakeTarget = null, intent = MESSAGE_INTENT_OBJECTIVE_REFINEMENT))
            assertEquals(ConversationOperationStatus.REJECTED, broad.status)
            assertEquals(projection, broad.projection)
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, reopen().submitMessage(id, amend).status)
            val amended = assertNotNull(reopen().projection(id))
            val amendedDraft = amended.objectives.single()
            assertEquals(draft.outcome, amendedDraft.outcome)
            assertEquals(listOf(amend.content), amendedDraft.constraints)
            val changed = assertNotNull(amended.requirementAttention)
            assertEquals(initialAttention.baselineReference, changed.baselineReference)
            assertTrue(changed.baselineQuestions.all {
                it.dependency.requirement.claim.scope != initialAttention.baselineQuestions.first().dependency.requirement.claim.scope
            })
            assertEquals(review, changed.actionReview)
            assertNull(changed.assignment)
            val stale = feedback(amended, "answer-intake-question-1", "Use CSV.").copy(expectedObjectiveHash = draft.hash)
            assertEquals(ConversationOperationStatus.REJECTED, reopen().submitMessage(id, stale).status)
            val answer = feedback(amended, "answer-intake-question-1", "Use CSV.")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, reopen().submitMessage(id, answer).status)
            assertEquals(ConversationOperationStatus.ALREADY_RECORDED, reopen().submitMessage(id, answer).status)
            val partiallyAnswered = assertNotNull(reopen().projection(id))
            val partiallyAnsweredDraft = partiallyAnswered.objectives.single()
            val partial = assertNotNull(partiallyAnswered.requirementAttention?.actionReview)
            assertEquals(listOf(review.questionWork.last()), partial.waitingForUser())
            val source = partiallyAnswered.messages.single { it.messageId == partiallyAnsweredDraft.sourceMessageId }
            assertEquals("message:${source.messageId}@${source.hash}", partial.questionWork.first().answerReference)
            assertEquals(listOf("Export records", "Choose a format", "Choose retention"), partial.refinableActions().map { it.quote })
            assertEquals(ConversationOperationStatus.REJECTED, reopen().analyzeRequirements(draft.objectiveId,
                AnalyzeRequirementsRequest(partiallyAnsweredDraft.hash)).status)
            assertEquals(1, prompts.size)
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, reopen().submitMessage(id,
                feedback(partiallyAnswered, "answer-intake-question-1", "Retain for 30 days.")).status)
            val answered = assertNotNull(reopen().projection(id))
            assertTrue(assertNotNull(answered.requirementAttention?.actionReview).waitingForUser().isEmpty())
            assertTrue("analyze-intake-requirements" in actions(answered).map { it.id })
            val revisedObjective = answered.objectives.single()
            val reanalyzed = reopen().analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(revisedObjective.hash))
            assertEquals(ConversationOperationStatus.RECORDED, reanalyzed.status, reanalyzed.diagnostic)
            val refreshedReview = assertNotNull(reanalyzed.projection?.requirementAttention?.actionReview)
            assertTrue(refreshedReview.questions.isEmpty())
            assertEquals(listOf("Export records", "send them online", "Choose a format", "Choose retention"),
                refreshedReview.actions.map { it.quote })
            val refreshedStatus = compilePilotIntake(assertNotNull(reanalyzed.projection), OrchardOperationMode.PILOTED, null,
                Instant.parse("2026-12-24T00:00:00Z"))
            assertTrue(assertNotNull(refreshedStatus.currentOperation).diagnostic
                .contains("No additional source-grounded intake question is currently identified."))
            assertEquals(2, prompts.size)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `decisions and actions link to their actual declarations in later passages`() = runBlocking {
        val response = """{"models":[{"id":"M1","passage":2,"clause":1,"name":"Loan","quote":"loan",
            "rationale":"The request defines the recorded entity.","attributeState":"UNSPECIFIED","attributes":[]}],"passages":[
            [{"quote":"Use SQLite for persistence.","role":"DECISION","concepts":[],"actions":[],
                "actionLinks":[{"target":"A1","relationship":"selects local durable storage"}]}],
            [{"quote":"Record each loan.","role":"BEHAVIOR","concepts":[],
                "actions":[{"id":"A1","quote":"Record each loan","qualifiers":[],"modelTargets":[
                    {"target":"M1","relationship":"records an instance of"}]}]}],
            [{"quote":"Keep the data local;","role":"CONSTRAINT","concepts":[],"actions":[]},
             {"quote":"a loan is a temporary transfer.","role":"CONSTRAINT","concepts":[],"actions":[]}]]}"""
        val conductor = service(TransientConversationStore(), localInterpreter(mutableListOf(), ArrayDeque(listOf(response))))
        val id = assertNotNull(conductor.create(CreateConversationRequest("Loan records")).projection)
            .conversation.conversationId
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest("loan-request", 1,
            "Use SQLite for persistence.\nRecord each loan.\nKeep the data local; a loan is a temporary transfer.",
            intent = MESSAGE_INTENT_PROJECT_INTAKE)).projection)
            .objectives.single()
        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        val attention = assertNotNull(result.projection?.requirementAttention)
        val review = assertNotNull(attention.actionReview)
        val action = review.actions.single()
        val decision = action.decisions.single()
        assertEquals("Use SQLite for persistence.", decision.quote)
        assertEquals("selects local durable storage", decision.relationship)
        assertEquals(attention.passages[0].messageReference, decision.messageReference)
        assertEquals(attention.passages[1].messageReference, action.messageReference)
        val modelLink = action.models.single()
        val model = review.modelCandidates.single()
        assertEquals("Loan", model.name)
        assertEquals("loan", model.quote)
        assertTrue(model.attributes.isEmpty())
        assertEquals("UNSPECIFIED", model.attributeState.name)
        assertEquals(attention.passages[2].messageReference, model.messageReference)
        val receipt = assertNotNull(result.projection).activities.single { it.authorityType == REQUIREMENT_ANALYSIS }
        assertEquals(receipt.hash, model.analysisReference)
        val clauses = assertNotNull(receipt.requirementClauses)
        assertEquals(listOf(RequirementActionLink(1, "Record each loan", "selects local durable storage")), clauses[0].actionLinks)
        assertEquals(listOf(RequirementActionModelTarget(2, "loan", "records an instance of")),
            clauses[1].actions?.single()?.modelTargets)
        assertTrue(clauses[2].models.orEmpty().isEmpty())
        assertEquals("loan", clauses[3].models?.single()?.quote)
        assertTrue(review.relationshipReviews.isEmpty())
        assertEquals("records an instance of", modelLink.relationship)
        assertEquals("loan", modelLink.modelQuote)
        val question = review.questions.single()
        assertEquals("Which attributes define a Loan?", question.question)
        assertEquals("loan", question.modelTargets.single().modelQuote)
        assertEquals(listOf(emptyList(), emptyList(), listOf(1), listOf(3), listOf(2, 4)),
            review.dependencies.map { it.dependsOn })
        val pilotStatus = compilePilotIntake(assertNotNull(result.projection), OrchardOperationMode.PILOTED, null,
            Instant.parse("2026-12-24T00:00:00Z"))
        assertTrue(assertNotNull(pilotStatus.currentOperation).diagnostic.contains(question.question))
        assertEquals(question.question, pilotStatus.authorizedActions.single { it.id == "answer-intake-question-1" }.reason)
        assertTrue(review.dependencies.all { dependency ->
            dependency.decision == AttentionDecision.INVESTIGATE &&
                dependency.prerequisites.all { it.evidence.isEmpty() && !it.requirement.mandatory }
        })
        assertTrue(result.projection?.commands?.isEmpty() == true)
    }

    @Test
    fun `explicit data model attributes remain source linked candidates`() = runBlocking {
        val response = """{"models":[{"id":"M1","passage":0,"clause":0,"name":"Loan","quote":"loan","rationale":"The request names the recorded entity.",
            "attributeState":"STATED",
            "attributes":[{"name":"Due date","quote":"due date","rationale":"The request explicitly names this detail."}]}],
            "passages":[[{"quote":"Record each loan with its due date.","role":"BEHAVIOR","concepts":[],
            "actions":[{"id":"A1","quote":"Record each loan","qualifiers":[{"quote":"with its due date","relationship":"adds a stated detail"}],
            "modelTargets":[{"target":"M1","relationship":"records an instance"}]}]}]]}"""
        val conductor = service(TransientConversationStore(), localInterpreter(mutableListOf(), ArrayDeque(listOf(response))))
        val id = assertNotNull(conductor.create(CreateConversationRequest("Loan records")).projection)
            .conversation.conversationId
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest("loan-model-request", 1,
            "Record each loan with its due date.", intent = MESSAGE_INTENT_PROJECT_INTAKE)).projection)
            .objectives.single()
        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        val review = assertNotNull(result.projection?.requirementAttention?.actionReview)
        val model = review.modelCandidates.single()
        assertEquals("loan", model.quote)
        assertEquals(listOf("due date"), model.attributes.map { it.quote })
        assertEquals("STATED", model.attributeState.name)
        assertEquals(listOf("loan"), review.actions.single().models.map { it.modelQuote })
        assertEquals(listOf(emptyList(), listOf(1), listOf(2)), review.dependencies.map { it.dependsOn })
    }

    @Test
    fun `intake gives read only capability evidence to attention and reviews an unmodeled action object`() = runBlocking {
        val response = """{"models":[],"passages":[
            [{"quote":"Record each loan.","role":"BEHAVIOR","concepts":[],
             "actions":[{"id":"A1","quote":"Record each loan",
             "qualifiers":[{"quote":"each loan","relationship":"object of action"}],"modelTargets":[]}]}],
            [{"quote":"Who can access loan records?","role":"AMBIGUITY",
             "question":"Which users or roles may access loan records?","questionTargets":["A1"],"concepts":[],"actions":[]}]]}"""
        val prompts = mutableListOf<String>()
        val model = localInterpreter(prompts, ArrayDeque(listOf(response)))
        var analyzedContext: ConversationContextManifest? = null
        val interpreter = ConversationInterpreter { context, message ->
            analyzedContext = context
            model.interpret(context, message)
        }
        val registeredCapability = testCapability(CAPABILITY_INSPECT_REPOSITORY, mutation = false) {
            error("Requirement analysis must not invoke capabilities.")
        }
        val metadataCapability = object : ConversationCapability by registeredCapability {
            override val descriptor = registeredCapability.descriptor.copy(
                description = "Inspect one bound repository's current metadata.",
            )
        }
        val conductor = service(TransientConversationStore(), interpreter, metadataCapability)
        val id = assertNotNull(conductor.create(CreateConversationRequest("Loan records")).projection)
            .conversation.conversationId
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest(
            "unmodeled-loan-request", 1, "Record each loan.\nWho can access loan records?",
            intent = MESSAGE_INTENT_PROJECT_INTAKE,
        )).projection).objectives.single()

        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))

        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        val attention = assertNotNull(result.projection?.requirementAttention)
        val capability = attention.capabilityContext.single()
        assertEquals(CAPABILITY_INSPECT_REPOSITORY, capability.requirement.claim.capability)
        assertEquals(CapabilityDecision.SUPPORTED, capability.evidence.single().decision)
        assertTrue(requireNotNull(capability.requirement.purpose).contains("current metadata"))
        assertTrue(requireNotNull(capability.requirement.purpose).contains("does not establish applicability"))
        assertEquals(attention.capabilityContext, analyzedContext?.requirementCapabilityContext)
        assertTrue(prompts.single().contains("Registered read-only conversation methods"))
        assertTrue(prompts.single().contains(CAPABILITY_INSPECT_REPOSITORY))
        assertTrue(prompts.single().contains("Use relationship \"object of action\""))
        val review = assertNotNull(attention.actionReview)
        assertTrue(review.modelCandidates.isEmpty())
        assertEquals(listOf(IntakeQuestionActionTargetCandidate(0, "Record each loan")), review.relationshipReviews.single().actionTargets)
        assertEquals(2, review.questions.size)
        val accessQuestion = review.questions.single { it.quote == "Who can access loan records?" }
        assertEquals(listOf(IntakeQuestionActionTargetCandidate(0, "Record each loan")), accessQuestion.actionTargets)
        val modelQuestion = review.questions.single { it.quote == "Record each loan." }
        assertTrue(modelQuestion.question.contains("each loan"))
        assertEquals(review.questions, review.actions.single().questions)
        assertEquals(accessQuestion, review.waitingForUser().single().question)
        assertEquals(review.actions, review.refinableActions())
        val status = compilePilotIntake(assertNotNull(result.projection), OrchardOperationMode.PILOTED, null,
            Instant.parse("2026-12-24T00:00:00Z"))
        assertTrue(assertNotNull(status.currentOperation).diagnostic.contains(accessQuestion.question))
        assertTrue(result.projection?.commands?.isEmpty() == true)
    }

    @Test
    fun `engineering knowledge informs one pass without making protected or expected values required models`() = runBlocking {
        val source = "Save each draft to a file.\nNever expose the author address.\n" +
            "After reopening, display the original title.\nThe title format is undecided."
        val response = """{"models":[],"passages":[
            [{"quote":"Save each draft to a file.","role":"BEHAVIOR","concepts":[
                {"name":"Persistence","rationale":"The draft must survive closing the editor.","practiceIds":[]},
                {"name":"Filesystem","rationale":"The user specifies a file.","practiceIds":[]}],
              "actions":[{"id":"A1","quote":"Save","qualifiers":[],"modelTargets":[]}],
              "openQuestions":["What should happen if another writer changes the draft?"]}],
            [{"quote":"Never expose the author address.","role":"PROHIBITION","concepts":[
                {"name":"Privacy","rationale":"The address must not be disclosed.","practiceIds":[]},
                {"name":"Security logging","rationale":"Failure reports could expose the address.","practiceIds":[]}],
              "openQuestions":["Where, if anywhere, are draft save failures logged?"],
              "actions":[{"id":"A2","quote":"expose","modelTargets":[],
                "qualifiers":[{"quote":"author address","relationship":"object of action"}]}]}],
            [{"quote":"After reopening, display the original title.","role":"ACCEPTANCE","concepts":[
                {"name":"Verification","rationale":"Reopening checks the saved title.","practiceIds":[]}],
              "actions":[{"id":"A3","quote":"display","modelTargets":[],
                "qualifiers":[{"quote":"original title","relationship":"object of action"}]}]}],
            [{"quote":"The title format is undecided.","role":"UNSPECIFIED","concepts":[],"actions":[],
              "question":"Which title format should be displayed?","questionTargets":["A3"]}]]}"""
        val prompts = mutableListOf<String>()
        val conductor = service(TransientConversationStore(), localInterpreter(prompts, ArrayDeque(listOf(response))))
        val id = assertNotNull(conductor.create(CreateConversationRequest("Draft editor")).projection).conversation.conversationId
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest(
            "draft-editor-request", 1, source, intent = MESSAGE_INTENT_PROJECT_INTAKE,
        )).projection).objectives.single()
        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        val foundations = engineeringFoundations()
        assertTrue(Json.encodeToString(foundations) in prompts.single())
        val projection = assertNotNull(result.projection)
        val attention = assertNotNull(projection.requirementAttention)
        assertEquals(listOf("Persistence", "Filesystem"), attention.conceptCandidates.filter { it.passage == 0 }.map { it.name })
        assertTrue(attention.conceptCandidates.all { it.practiceIds.isEmpty() })
        assertTrue(attention.baselineQuestions.all { it.candidateConcepts.isEmpty() })
        val securityConcept = attention.conceptCandidates.single { it.name == "Security logging" }
        assertTrue(securityConcept.name in foundations)
        assertEquals(listOf("Save each draft to a file.", "Never expose the author address."),
            attention.openQuestions.map { it.quote })
        assertEquals(securityConcept.passage, attention.openQuestions.last().passage)
        val review = assertNotNull(attention.actionReview)
        assertEquals("Which title format should be displayed?", review.waitingForUser().single().question.question)
        assertEquals(listOf("Save"), review.refinableActions().map { it.quote })
        assertEquals(listOf("Integrity", "Privacy", "Persistence"), attention.engineeringQuestions.map { it.concern })
        assertTrue(review.waitingForUser().single().actionBlocks.isEmpty())
        val advisory = review.questionWork.filterNot { it.requiresUserInput }
        assertEquals(2, advisory.size)
        assertTrue(advisory.all { it.suspendedOrders.size == 1 })
        assertTrue(attention.obligations.any { it.mandatory && it.claim.capability == "PROHIBITION" })
        val pilot = compilePilotIntake(projection, OrchardOperationMode.PILOTED, null, Instant.parse("2026-12-25T00:00:00Z"))
        assertTrue(pilot.authorizedActions.none {
            it.id.startsWith("refine-intake-action-") && "Never expose the author address." in it.reason
        })
        assertEquals(1, pilot.authorizedActions.count { it.id.startsWith("answer-intake-question-") })
        assertTrue(pilot.authorizedActions.any {
            it.id.startsWith("review-intake-open-question-") && "draft save failures" in it.reason
        })
        assertEquals(draft, projection.objectives.single())
        assertTrue(projection.commands.isEmpty())
    }

    @Test
    fun `engineering reviews follow stated boundaries independently of model concepts`() = runBlocking {
        val source = listOf(
            "Load a file selected by the operator.",
            "Write the result to a file.",
            "After reopening, the result stays unchanged.",
            "Never include draft titles in crash reports.",
            "Keep account names out of diagnostic logs when loading fails.",
            "Keep diagnostic logs out of the user interface.",
            "Keep copies of diagnostic logs.",
        )
        val roles = listOf("BEHAVIOR", "BEHAVIOR", "ACCEPTANCE", "PROHIBITION", "CONSTRAINT", "CONSTRAINT", "BEHAVIOR")
        val clauses = source.zip(roles).joinToString(",") { (quote, role) ->
            """[{"quote":"$quote","role":"$role","actions":[],"concepts":[]}]"""
        }
        val output = """{"models":[],"passages":[$clauses]}"""
        val conductor = service(TransientConversationStore(), localInterpreter(mutableListOf(), ArrayDeque(listOf(output))))
        val id = assertNotNull(conductor.create(CreateConversationRequest("Diagnostic review")).projection).conversation.conversationId
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest("engineering-review", 1, source.joinToString("\n"),
            intent = MESSAGE_INTENT_PROJECT_INTAKE)).projection).objectives.single()
        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        val attention = assertNotNull(result.projection?.requirementAttention)
        assertEquals(listOf("Input validation", "Permissions", "Integrity", "Persistence", "Security logging", "Security logging"),
            attention.engineeringQuestions.map { it.concern })
        assertEquals(listOf(0, 0, 1, 2, 3, 4), attention.engineeringQuestions.map { it.passage })
        assertTrue(attention.engineeringQuestions.all {
            it.quote == source[it.passage] && it.messageReference == attention.passages[it.passage].messageReference && it.basis.isNotBlank()
        })
        assertTrue(attention.actionReview?.waitingForUser().orEmpty().isEmpty())
        assertTrue(attention.openQuestions.isEmpty())
        assertTrue(attention.obligations.single { it.claim.capability == "PROHIBITION" }.mandatory)
        assertTrue(attention.obligations.single { it.criterionIndexes == listOf(4) }.mandatory)
    }

    @Test
    fun `source evidence recovers a mislabeled choice and restart check without rewriting the receipt`() = runBlocking {
        val directory = kotlin.io.path.createTempDirectory("orchard-source-choices-")
        try {
            val source = listOf(
                "Score each attempt.",
                "Show the totals.",
                "Read scores from a file.",
                "The scoring rule for scoring attempts remains unresolved: first result or best result.",
                "The user hasn't yet chosen whether showing should run on demand or on a timer.",
                "After reopening the tool, the saved totals must remain unchanged.",
                "Crash reports shall not include draft notes.",
                "Diagnostic logs must include error codes.",
                "After reopening, refresh the totals if the table stays unchanged.",
                "Print score slips.",
                "Print a summary page.",
                "When an operator prints again, should the tool use the latest values or reproduce the first copy?",
            )
            fun clause(index: Int, role: String, verb: String? = null, extra: String = ""): String {
                val action = verb?.let { """{"id":"A${index + 1}","quote":"$it","qualifiers":[],"modelTargets":[]}""" }.orEmpty()
                return """[{"quote":"${source[index]}","role":"$role","concepts":[],"actions":[$action]$extra}]"""
            }
            val clauses = listOf(
                clause(0, "BEHAVIOR", "Score"), clause(1, "BEHAVIOR", "Show"), clause(2, "BEHAVIOR", "Read"),
                clause(3, "UNSPECIFIED", extra = ""","question":"First or best result?","questionTargets":[]"""),
                clause(4, "DECISION", extra = ""","openQuestions":["When should totals appear?"],
                    "actionLinks":[{"target":"A2","relationship":"sets display timing"}]"""),
                clause(5, "QUALITY", "reopening"), clause(6, "CONSTRAINT"), clause(7, "QUALITY"),
                clause(8, "QUALITY", "refresh"), clause(9, "BEHAVIOR", "Print"), clause(10, "BEHAVIOR", "Print"),
                clause(11, "UNSPECIFIED", extra = ""","question":"Latest or first copy?","questionTargets":[]"""),
            )
            val prompts = mutableListOf<String>()
            val interpreter = localInterpreter(prompts, ArrayDeque(listOf("""{"models":[],"passages":[${clauses.joinToString(",")}]}""")))
            fun reopen() = service(FileConversationStore(directory), interpreter)
            val id = assertNotNull(reopen().create(CreateConversationRequest("Attempt scoring")).projection).conversation.conversationId
            val draft = assertNotNull(reopen().submitMessage(id, SubmitConversationMessageRequest(
                "attempts", 1, source.joinToString("\n"), intent = MESSAGE_INTENT_PROJECT_INTAKE,
            )).projection).objectives.single()
            val result = reopen().analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
            assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
            val before = assertNotNull(reopen().projection(id))
            val receipt = before.activities.single { it.authorityType == REQUIREMENT_ANALYSIS }
            val rawClauses = assertNotNull(receipt.requirementClauses)
            assertEquals(source, rawClauses.map { it.quote })
            assertEquals(listOf("DECISION", "QUALITY"), rawClauses.subList(4, 6).map { it.role.name })
            assertTrue(rawClauses[4].actionLinks.orEmpty().isNotEmpty())
            val attention = assertNotNull(before.requirementAttention)
            assertEquals(listOf("UNSPECIFIED", "ACCEPTANCE", "QUALITY"), listOf(4, 5, 8).map { attention.obligations[it].claim.capability })
            assertEquals(listOf(6), attention.engineeringQuestions.filter { it.concern == "Security logging" }.map { it.passage })
            val review = assertNotNull(attention.actionReview)
            assertTrue(review.actions.single { it.quote == "Show" }.decisions.isEmpty())
            assertEquals(listOf("Read", "refresh", "Print", "Print"), review.refinableActions().map { it.quote })
            assertEquals(listOf("Score", "Show"), review.waitingForUser().flatMap { it.actionBlocks }.map { it.target.actionQuote })
            assertEquals(listOf(9, 10), review.relationshipReviews.single { it.passage == 11 }.actionTargets.map { it.passage })
            val recovered = review.waitingForUser().single { it.question.passage == 4 }.question
            assertEquals(source[4], recovered.quote)
            val advertised = compilePilotIntake(before, OrchardOperationMode.PILOTED, null, Instant.parse("2027-01-01T00:00:00Z"))
                .authorizedActions.single { it.id.startsWith("answer-intake-question-") && it.reason == recovered.question }
            val answer = Json.decodeFromString<SubmitConversationMessageRequest>(JsonObject(
                advertised.requestBody + ("content" to JsonPrimitive("Show the totals on demand.")),
            ).toString())
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, reopen().submitMessage(id, answer).status)
            val after = assertNotNull(reopen().projection(id))
            val updated = assertNotNull(after.requirementAttention?.actionReview)
            assertEquals(listOf("Show", "Read", "refresh", "Print", "Print"), updated.refinableActions().map { it.quote })
            assertEquals(listOf("Score"), updated.waitingForUser().flatMap { it.actionBlocks }.map { it.target.actionQuote })
            assertEquals(receipt, after.activities.single { it.authorityType == REQUIREMENT_ANALYSIS })
            assertEquals(1, prompts.size)
            assertTrue(after.commands.isEmpty())
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `empty lists with declared targets surface review without inventing links or asking for a declared object`() = runBlocking {
        val directory = kotlin.io.path.createTempDirectory("orchard-link-review-")
        try {
            val source = "Archive each entry.\nUse local storage.\nEntry retention is undecided.\n" +
                "Show entries first.\nFirst could mean oldest or highest priority."
            val response = """{"models":[{"id":"M1","passage":0,"clause":0,"name":"Entry","quote":"entry",
                "rationale":"The entity being archived.","attributeState":"UNSPECIFIED","attributes":[]}],"passages":[
                [{"quote":"Archive each entry.","role":"BEHAVIOR","concepts":[],
                 "actions":[{"id":"A1","quote":"Archive","qualifiers":[{"quote":"each entry","relationship":"object of action"}],
                     "modelTargets":[]}]}],
                [{"quote":"Use local storage.","role":"DECISION","concepts":[],"actions":[],"actionLinks":[]}],
                [{"quote":"Entry retention is undecided.","role":"UNSPECIFIED","question":"How long should entries be kept?",
                 "concepts":[],"actions":[],"questionTargets":[]}],
                [{"quote":"Show entries first.","role":"BEHAVIOR","concepts":[],
                 "actions":[{"id":"A2","quote":"Show","qualifiers":[],"modelTargets":[{"target":"M1","relationship":"displays"}]}]}],
                [{"quote":"First could mean oldest or highest priority.","role":"AMBIGUITY",
                 "question":"What ordering should apply?","concepts":[],"actions":[],"questionTargets":["A2"]}]]}"""
            val prompts = mutableListOf<String>()
            val interpreter = localInterpreter(prompts, ArrayDeque(listOf(response)))
            fun reopen() = service(FileConversationStore(directory), interpreter)
            val id = assertNotNull(reopen().create(CreateConversationRequest("Archive entries")).projection)
                .conversation.conversationId
            val draft = assertNotNull(reopen().submitMessage(id, SubmitConversationMessageRequest(
                "archive-request", 1, source, intent = MESSAGE_INTENT_PROJECT_INTAKE,
            )).projection).objectives.single()
            val recorded = reopen().analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
            assertEquals(ConversationOperationStatus.RECORDED, recorded.status, recorded.diagnostic)
            val projection = assertNotNull(reopen().projection(id))
            assertEquals(recorded.projection, projection)
            val receipt = projection.activities.single { it.authorityType == REQUIREMENT_ANALYSIS }
            val review = assertNotNull(projection.requirementAttention?.actionReview)
            assertEquals(listOf(
                Triple("ACTION_MODEL", 0, "Archive"),
                Triple("DECISION_ACTION", 1, "Use local storage."),
                Triple("QUESTION_TARGET", 2, "Entry retention is undecided."),
                Triple("QUESTION_TARGET", 4, "First could mean oldest or highest priority."),
            ), review.relationshipReviews.map { Triple(it.kind.name, it.passage, it.quote) })
            assertTrue(review.relationshipReviews.all { it.analysisReference == receipt.hash })
            assertTrue(review.actions.first().models.isEmpty())
            assertTrue(review.actions.all { it.decisions.isEmpty() })
            val retention = review.questions.single { it.passage == 2 }
            assertTrue(retention.actionTargets.isEmpty() && retention.modelTargets.isEmpty())
            val linkReview = review.questionWork.single { !it.requiresUserInput }
            assertEquals(review.actions.first().questions.single(), linkReview.question)
            assertTrue(review.waitingForUser().any { it.question.modelTargets.singleOrNull()?.modelQuote == "entry" })
            assertTrue(review.waitingForUser().any { it.question.passage == 4 })
            val pilot = compilePilotIntake(projection, OrchardOperationMode.PILOTED, null,
                Instant.parse("2026-12-25T00:00:00Z"))
            assertTrue(assertNotNull(pilot.currentOperation).diagnostic.contains("ACTION_MODEL: 1, DECISION_ACTION: 1, QUESTION_TARGET: 2"))
            assertTrue(pilot.authorizedActions.none { it.reason == linkReview.question.question })
            assertEquals(3, pilot.authorizedActions.count { it.id.startsWith("answer-intake-question-") })
            assertEquals(draft, projection.objectives.single())
            assertTrue(projection.commands.isEmpty())
            assertEquals(1, prompts.size)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `intake separates premise scope entity identity and storage relevance from action prerequisites`() = runBlocking {
        val source = "Store each parcel; list urgent parcels first.\nUse a local database.\n" +
            "After restart parcel P4 is present.\nAssume parcel codes are unique.\n" +
            "Retention is undecided.\nUrgent could mean late or expedited.\nChange the theme."
        val response = """{"models":[
            {"id":"M1","passage":0,"clause":0,"name":"ParcelRecord","quote":"each parcel",
             "rationale":"The stored object.","attributeState":"UNSPECIFIED","attributes":[]},
            {"id":"M2","passage":2,"clause":0,"name":"StoredParcel","quote":"parcel P4",
             "rationale":"The restored instance.","attributeState":"UNSPECIFIED","attributes":[]}],"passages":[
            [{"quote":"Store each parcel; list urgent parcels first.","role":"BEHAVIOR",
              "concepts":[{"name":"Retrieval and ordering","rationale":"The list is ordered.","practiceIds":[]}],
              "actions":[{"id":"A1","quote":"Store","qualifiers":[],"modelTargets":[{"target":"M1","relationship":"stores"},
                {"target":"M2","relationship":"preserves the referenced example"}]},
                {"id":"A2","quote":"list","qualifiers":[{"quote":"urgent parcels first","relationship":"object of action"}],"modelTargets":[]}]}],
            [{"quote":"Use a local database.","role":"DECISION","actions":[],"actionLinks":[],
              "concepts":[{"name":"Persistence","rationale":"The chosen storage.","practiceIds":[]}]}],
            [{"quote":"After restart parcel P4 is present.","role":"ACCEPTANCE","actions":[],"concepts":[]}],
            [{"quote":"Assume parcel codes are unique.","role":"ASSUMPTION","actions":[],"concepts":[],
              "question":"Are codes unique worldwide forever?","questionTargets":[]}],
            [{"quote":"Retention is undecided.","role":"UNSPECIFIED","actions":[],
              "concepts":[{"name":"Data lifecycle","rationale":"Retention is unresolved.","practiceIds":[]}],
              "question":"How long should parcels be retained?","questionTargets":["M1","A1"]}],
            [{"quote":"Urgent could mean late or expedited.","role":"AMBIGUITY","actions":[],"concepts":[],
              "question":"Which meaning of urgent determines order?","questionTargets":["A2"]}],
            [{"quote":"Change the theme.","role":"BEHAVIOR","concepts":[],
              "actions":[{"id":"A3","quote":"Change","qualifiers":[],"modelTargets":[]}]}]]}"""
        val conductor = service(TransientConversationStore(), localInterpreter(mutableListOf(), ArrayDeque(listOf(response))))
        val id = assertNotNull(conductor.create(CreateConversationRequest("Parcels")).projection).conversation.conversationId
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest(
            "parcel-request", 1, source, intent = MESSAGE_INTENT_PROJECT_INTAKE,
        )).projection).objectives.single()
        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        val projection = assertNotNull(result.projection)
        val receipt = projection.activities.single { it.authorityType == REQUIREMENT_ANALYSIS }
        val original = assertNotNull(receipt.requirementClauses)[3].question
        assertEquals("Are codes unique worldwide forever?", original)
        val attention = assertNotNull(projection.requirementAttention)
        val review = assertNotNull(attention.actionReview)
        val confirmation = review.waitingForUser().first().question
        assertEquals("Does this assumption hold as stated? \"Assume parcel codes are unique.\"", confirmation.question)
        val historical = confirmation.copy(question = assertNotNull(original))
        assertEquals(historical, assertNotNull(receipt.actionCandidates(attention.passages,
            answeredQuestions = setOf(historical.reference()))).questions.first())
        assertEquals(listOf(3, 4, 5), review.waitingForUser().map { it.question.passage })
        assertEquals(listOf("Store", "list", "Change"), review.refinableActions().map { it.quote })
        assertEquals(listOf("each parcel", "parcel P4"), review.relationshipReviews.single {
            it.kind.name == "MODEL_IDENTITY"
        }.modelTargets.map { it.modelQuote })
        assertEquals(2, review.modelCandidates.single { it.name == "StoredParcel" }.passage)
        assertEquals(2, review.actions.first().models.single { it.modelQuote == "parcel P4" }.passage)
        assertEquals(listOf("Store"), review.relationshipReviews.single {
            it.kind.name == "QUESTION_TARGET" && it.passage == 4
        }.actionTargets.map { it.actionQuote })
        assertEquals(listOf("Store", "list"), review.relationshipReviews.single {
            it.kind.name == "DECISION_ACTION"
        }.actionTargets.map { it.actionQuote })
        assertTrue(review.actions.all { it.decisions.isEmpty() })
        val pilot = compilePilotIntake(projection, OrchardOperationMode.PILOTED, null, Instant.parse("2026-12-25T00:00:00Z"))
        assertTrue(pilot.authorizedActions.none { "worldwide" in it.reason })
        assertTrue(pilot.authorizedActions.any { it.id.startsWith("refine-intake-action-") && "'Store'" in it.reason })
    }

    @Test
    fun `empty lists without declarations of a compatible kind do not need link review`() = runBlocking {
        val response = """{"models":[],"passages":[
            [{"quote":"Use ISO weeks.","role":"DECISION","concepts":[],"actions":[],"actionLinks":[]}],
            [{"quote":"The fiscal year start is undecided.","role":"UNSPECIFIED","question":"When does the fiscal year start?",
             "concepts":[],"actions":[],"questionTargets":[]}]]}"""
        val conductor = service(TransientConversationStore(), localInterpreter(mutableListOf(), ArrayDeque(listOf(response))))
        val id = assertNotNull(conductor.create(CreateConversationRequest("Fiscal calendar")).projection).conversation.conversationId
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest(
            "calendar-request", 1, "Use ISO weeks.\nThe fiscal year start is undecided.", intent = MESSAGE_INTENT_PROJECT_INTAKE,
        )).projection).objectives.single()
        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        val review = assertNotNull(result.projection?.requirementAttention?.actionReview)
        assertTrue(review.relationshipReviews.isEmpty())
        assertEquals("When does the fiscal year start?", review.waitingForUser().single().question.question)
    }

    @Test
    fun `review checks source answers and suspends only confirmed gap dependents across replay`() = testApplication {
        val directory = kotlin.io.path.createTempDirectory("orchard-open-intake-questions-")
        try {
            val source = "Show pending orders first.\nPending could mean unpaid or unshipped.\nPrint receipts.\n" +
                "Keep a daily tally.\nDo not send alerts."
            val response = """{"models":[],"passages":[
                [{"quote":"Show pending orders first.","role":"BEHAVIOR","concepts":[],
                 "actions":[{"id":"A1","quote":"Show","qualifiers":[],"modelTargets":[]}],
                 "openQuestions":["Should staff receive alerts about pending orders?"]}],
                [{"quote":"Pending could mean unpaid or unshipped.","role":"AMBIGUITY",
                 "question":"Does pending mean unpaid or unshipped?","questionTargets":["A1"],
                 "concepts":[],"actions":[]}],
                [{"quote":"Print receipts.","role":"BEHAVIOR","concepts":[],
                 "actions":[{"id":"A2","quote":"Print receipts","qualifiers":[],"modelTargets":[]}],
                 "openQuestions":["Which printer can staff use?"]}],
                [{"quote":"Keep a daily tally.","role":"BEHAVIOR","concepts":[],
                 "actions":[{"id":"A3","quote":"Keep a daily tally","qualifiers":[],"modelTargets":[]}],
                 "openQuestions":["Should staff receive an end-of-day digest?"]}],
                [{"quote":"Do not send alerts.","role":"PROHIBITION","concepts":[],"actions":[]}]]}"""
            val prompts = mutableListOf<String>()
            val interpreter = localInterpreter(prompts, ArrayDeque(listOf(response)))
            fun reopen() = service(FileConversationStore(directory), interpreter)
            application { workspaceApi(WorkspaceStore(), conversationConductor = reopen()) }
            val id = assertNotNull(reopen().create(CreateConversationRequest("Order desk")).projection).conversation.conversationId
            val draft = assertNotNull(reopen().submitMessage(id, SubmitConversationMessageRequest(
                "orders-request", 1, source, intent = MESSAGE_INTENT_PROJECT_INTAKE,
            )).projection).objectives.single()
            val result = reopen().analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
            assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
            val projection = assertNotNull(reopen().projection(id))
            assertEquals(result.projection, projection)
            val receipt = projection.activities.single { it.authorityType == REQUIREMENT_ANALYSIS }
            val attention = assertNotNull(projection.requirementAttention)
            assertEquals(listOf(
                "Should staff receive alerts about pending orders?",
                "Which printer can staff use?",
                "Should staff receive an end-of-day digest?",
            ), attention.openQuestions.map { it.question })
            assertEquals(listOf("Show pending orders first.", "Print receipts.", "Keep a daily tally."), attention.openQuestions.map { it.quote })
            assertEquals("Pending could mean unpaid or unshipped.", attention.sourceQuestionReviews.single().quote)
            assertTrue(attention.openQuestions.all {
                it.analysisReference == receipt.hash && it.messageReference == attention.passages[it.passage].messageReference
            })
            val review = assertNotNull(attention.actionReview)
            assertEquals("Does pending mean unpaid or unshipped?", review.waitingForUser().single().question.question)
            assertEquals(listOf("Show", "Print receipts", "Keep a daily tally"), review.refinableActions().map { it.quote })
            fun pilot(current: ConversationProjection) = compilePilotIntake(current, OrchardOperationMode.PILOTED, null,
                Instant.parse("2026-12-25T00:00:00Z"))
            fun scopedRequest(body: JsonObject, content: String): SubmitConversationMessageRequest =
                Json.decodeFromString(JsonObject(body + ("content" to JsonPrimitive(content))).toString())
            val initialStatus = pilot(projection)
            assertTrue(assertNotNull(initialStatus.currentOperation).diagnostic.contains("Questions awaiting review: 4."))
            assertEquals(review.waitingForUser().single().question.question,
                initialStatus.authorizedActions.single { it.id.startsWith("answer-intake-question-") }.reason)
            val advertised = initialStatus.authorizedActions.filter {
                it.id.startsWith("review-intake-open-question-") || it.id.startsWith("review-intake-source-question-")
            }
            assertEquals(4, advertised.size)
            val formerlyIndependent = initialStatus.authorizedActions.single {
                it.id.startsWith("refine-intake-action-") && it.reason.contains("Print receipts")
            }
            fun reviewRequest(
                index: Int,
                disposition: IntakeOpenQuestionDisposition,
                rationale: String,
                targets: List<IntakeQuestionActionTargetCandidate> = emptyList(),
                sourceAnswer: IntakeQuestionSourceAnswer? = null,
            ): ReviewIntakeOpenQuestionRequest {
                val action = advertised[index]
                assertEquals("POST", action.method)
                assertEquals("/api/conversation-objectives/${draft.objectiveId}/open-question-review", action.path)
                val pinned = action.requestBody.getValue("review").jsonObject
                val reviewBody = JsonObject(pinned + mapOf(
                    "disposition" to JsonPrimitive(disposition.name),
                    "rationale" to JsonPrimitive(rationale),
                    "affectedActions" to Json.parseToJsonElement(Json.encodeToString(targets)),
                    "sourceAnswer" to Json.parseToJsonElement(Json.encodeToString(sourceAnswer)),
                ))
                return Json.decodeFromString(JsonObject(action.requestBody + ("review" to reviewBody)).toString())
            }
            val sourceMessage = projection.messages.single { it.messageId == draft.sourceMessageId }
            val sourceAnswer = IntakeQuestionSourceAnswer(sourceMessage.messageId, sourceMessage.hash, "Do not send alerts.")
            val answered = reviewRequest(0, IntakeOpenQuestionDisposition.ANSWERED_FROM_SOURCE, "The request explicitly prohibits alerts.",
                sourceAnswer = sourceAnswer)
            val gap = reviewRequest(1, IntakeOpenQuestionDisposition.CONFIRMED_GAP, "Printing needs an accessible printer; none is cited.",
                targets = listOf(IntakeQuestionActionTargetCandidate(2, "Print receipts")))
            val optional = reviewRequest(2, IntakeOpenQuestionDisposition.OPTIONAL, "A digest is not needed to retain the tally.")
            val sourceGap = reviewRequest(3, IntakeOpenQuestionDisposition.CONFIRMED_GAP,
                "The definition determines which orders are shown first.",
                targets = listOf(IntakeQuestionActionTargetCandidate(0, "Show")))
            suspend fun submit(
                request: ReviewIntakeOpenQuestionRequest,
                expectedStatus: HttpStatusCode = HttpStatusCode.OK,
            ): ConversationApiResponse {
                val reviewed = client.post(advertised.first().path) {
                    contentType(ContentType.Application.Json)
                    setBody(Json.encodeToString(request))
                }
                assertEquals(expectedStatus, reviewed.status, reviewed.bodyAsText())
                return Json.decodeFromString(reviewed.bodyAsText())
            }

            assertEquals("INVALID_REQUEST", submit(answered.copy(
                review = answered.review.copy(sourceAnswer = sourceAnswer.copy(quote = "Send alerts.")),
            ), HttpStatusCode.BadRequest).status)
            assertEquals("INVALID_REQUEST", submit(gap.copy(
                review = gap.review.copy(affectedActions = listOf(IntakeQuestionActionTargetCandidate(2, "Send receipts"))),
            ), HttpStatusCode.BadRequest).status)
            assertEquals(projection, reopen().projection(id))
            for (request in listOf(answered, gap, optional, sourceGap)) {
                val recorded = submit(request)
                assertEquals("RECORDED", recorded.status, recorded.diagnostic)
            }
            assertEquals("ALREADY_RECORDED", submit(gap).status)
            assertEquals("REJECTED", submit(gap.copy(review = gap.review.copy(rationale = "A different review.")),
                HttpStatusCode.UnprocessableEntity).status)
            val reviewed = assertNotNull(reopen().projection(id))
            val reviewedAttention = assertNotNull(reviewed.requirementAttention)
            val reviewedActions = assertNotNull(reviewedAttention.actionReview)
            assertEquals(listOf(answered.review.disposition, gap.review.disposition, optional.review.disposition),
                reviewedAttention.openQuestions.map { it.disposition })
            assertEquals(sourceGap.review.disposition, reviewedAttention.sourceQuestionReviews.single().disposition)
            assertTrue(reviewedAttention.openQuestions.all { it.reviewReference != null })
            assertEquals(listOf("Which printer can staff use?", "Does pending mean unpaid or unshipped?"),
                reviewedActions.waitingForUser().map { it.question.question })
            assertEquals(review.actions.map { it.reference() }, reviewedActions.actions.map { it.reference() })
            assertEquals(reviewedAttention.openQuestions[1].reviewReference,
                reviewedActions.waitingForUser()[0].question.openQuestionReviewReference)
            assertEquals("HUMAN_REVIEW", reviewedActions.waitingForUser()[1].actionBlocks.single().evidence.name)
            assertEquals(listOf("Keep a daily tally"), reviewedActions.refinableActions().map { it.quote })
            assertEquals(draft, reviewed.objectives.single())
            assertTrue(reviewed.commands.isEmpty())
            assertEquals(ConversationOperationStatus.REJECTED, reopen().submitMessage(id,
                scopedRequest(formerlyIndependent.requestBody, "Print one copy.")).status)
            val printerAction = pilot(reviewed).authorizedActions.single { it.id.startsWith("answer-intake-question-") &&
                it.reason == "Which printer can staff use?" }
            val printerAnswer = scopedRequest(printerAction.requestBody, "Use the existing front-desk printer.")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, reopen().submitMessage(id, printerAnswer).status)
            assertEquals("REJECTED", submit(optional, HttpStatusCode.UnprocessableEntity).status)
            val resolved = assertNotNull(reopen().projection(id))
            val afterAttention = assertNotNull(resolved.requirementAttention)
            val afterAnswer = assertNotNull(afterAttention.actionReview)
            assertEquals(reviewedAttention.openQuestions, afterAttention.openQuestions)
            assertEquals(reviewedAttention.sourceQuestionReviews, afterAttention.sourceQuestionReviews)
            val answerMessage = resolved.messages.single { it.intent == MESSAGE_INTENT_INTAKE_ANSWER }
            assertEquals("message:${answerMessage.messageId}@${answerMessage.hash}",
                afterAnswer.questionWork.single { it.question.question == printerAction.reason }.answerReference)
            assertEquals(listOf("Print receipts", "Keep a daily tally"), afterAnswer.refinableActions().map { it.quote })
            assertEquals("Does pending mean unpaid or unshipped?", afterAnswer.waitingForUser().single().question.question)
            assertEquals(1, prompts.size)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `explicitly undefined attributes keep the named model and its cross passage question`() = runBlocking {
        val response = """{"models":[{"id":"M1","passage":0,"clause":0,"name":"Loan","quote":"loan",
            "rationale":"The request names the recorded entity.","attributeState":"UNSPECIFIED","attributes":[]}],"passages":[
            [{"quote":"Record each loan; show loans.","role":"BEHAVIOR","concepts":[],
             "actions":[{"id":"A1","quote":"Record each loan","qualifiers":[],"modelTargets":[
                {"target":"M1","relationship":"records an instance"}]}]}],
            [{"quote":"The loan attributes are not defined yet.","role":"UNSPECIFIED","question":"Which attributes define a Loan?",
             "questionTargets":["M1"],"concepts":[],"actions":[]}],
            [{"quote":"Keep the question open when refining the request.","role":"CONVERSATION_INSTRUCTION",
             "concepts":[],"actions":[]}]]}"""
        val conductor = service(TransientConversationStore(), localInterpreter(mutableListOf(), ArrayDeque(listOf(response))))
        val id = assertNotNull(conductor.create(CreateConversationRequest("Loan records")).projection)
            .conversation.conversationId
        val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest("loan-question", 1,
            "Record each loan; show loans.\nThe loan attributes are not defined yet.\nKeep the question open when refining the request.",
            intent = MESSAGE_INTENT_PROJECT_INTAKE)).projection)
            .objectives.single()
        val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        val attention = assertNotNull(result.projection?.requirementAttention)
        assertEquals(listOf("BEHAVIOR", "UNSPECIFIED"), attention.obligations.map { it.claim.capability })
        assertEquals("Keep the question open when refining the request.", attention.passages.last().text)
        val review = assertNotNull(attention.actionReview)
        val model = review.modelCandidates.single()
        assertEquals("UNSPECIFIED", model.attributeState.name)
        assertTrue(model.attributes.isEmpty())
        val question = review.questions.single()
        assertEquals("Which attributes define a Loan?", question.question)
        assertEquals(1, question.passage)
        assertEquals(model.passage, question.modelTargets.single().passage)
        assertEquals(model.quote, question.modelTargets.single().modelQuote)
    }

    @Test
    fun `source IDs bind reordered groups and inclusive tokens preserve exact Unicode and interior whitespace`() = runBlocking {
        val accent = "cafe\u0301"
        val emoji = "\uD83D\uDC69\uD83C\uDFFD\u200D\uD83D\uDD2C"
        val source = "Keep  $accent; hide $emoji.\nKeep timestamps."
        val secondGroup = """{"sourceId":"R1","clauses":[{"span":"all","role":"BEHAVIOR","concepts":[],
            "actions":[{"id":"A3","span":"T0","qualifiers":[],"modelTargets":[]}]}]}"""
        val output = """{"models":[{"id":"M1","sourceId":"R0","clause":0,"span":"T1","name":"Entry",
            "rationale":"Named source entity.","attributeState":"STATED",
            "attributes":[{"span":"T1","name":"Name","rationale":"Source spelling."}]}],
            "passages":[$secondGroup,{"sourceId":"R0","clauses":[
            {"span":"T0:T2","role":"BEHAVIOR","concepts":[],"actions":[{"id":"A1","span":"T0:T1",
            "qualifiers":[{"span":"T1","relationship":"object of action"}],
            "modelTargets":[{"target":"M1","relationship":"keeps entry"}]}]},
            {"span":"T3:T5","role":"PROHIBITION","concepts":[],"actions":[{"id":"A2","span":"T3",
            "qualifiers":[{"span":"T4","relationship":"protected value"}],"modelTargets":[]}]}]}]}"""
        suspend fun analyze(wire: String, input: String = source): ConversationOperationResult {
            val conductor = service(TransientConversationStore(),
                localInterpreter(mutableListOf(), ArrayDeque(listOf(wire)), wireOutput = true))
            val id = assertNotNull(conductor.create(CreateConversationRequest("Unicode sources")).projection).conversation.conversationId
            val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest(
                "unicode-request", 1, input, intent = MESSAGE_INTENT_PROJECT_INTAKE,
            )).projection).objectives.single()
            return conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
        }
        val result = analyze(output)
        assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
        val clauses = assertNotNull(result.projection?.activities?.single { it.authorityType == REQUIREMENT_ANALYSIS }?.requirementClauses)
        assertEquals(listOf("Keep  $accent;", "hide $emoji.", "Keep timestamps."), clauses.map { it.quote })
        assertEquals(listOf("Keep  $accent", "hide", "Keep"), clauses.map { it.actions?.single()?.quote })
        assertEquals(accent, clauses[0].models?.single()?.attributes?.single()?.quote)
        assertEquals(RequirementActionModelTarget(0, accent, "keeps entry"), clauses[0].actions?.single()?.modelTargets?.single())
        assertEquals(emoji, clauses[1].actions?.single()?.qualifiers?.single()?.quote)
        val equalEndpoints = analyze(output.replace("\"span\":\"T1\"", "\"span\":\"T1:T1\""))
        assertEquals(ConversationOperationStatus.RECORDED, equalEndpoints.status, equalEndpoints.diagnostic)
        assertEquals(clauses, equalEndpoints.projection?.activities?.single { it.authorityType == REQUIREMENT_ANALYSIS }?.requirementClauses)
        for ((wire, reason) in listOf(
            output.replace(secondGroup, secondGroup.replace("R1", "R0")) to "DUPLICATE_SOURCE_ID",
            output.replace("T0:T2", "T0:T1") to "INVALID_SOURCE_COVERAGE",
            output.replace("\"id\":\"A2\",\"span\":\"T3\"", "\"id\":\"A2\",\"span\":\"T0\"") to "OUTSIDE_CLAUSE_SPAN",
        )) {
            val rejected = analyze(wire)
            assertEquals(ConversationOperationStatus.REJECTED, rejected.status)
            assertTrue(reason in rejected.diagnostic, rejected.diagnostic)
        }
        val repeated = analyze("""{"models":[],"passages":[{"sourceId":"R0","clauses":[
            {"span":"T0:T2","role":"BEHAVIOR","concepts":[],"actions":[{"id":"A1","span":"T0","qualifiers":[],"modelTargets":[]}]},
            {"span":"T3:T5","role":"BEHAVIOR","concepts":[],"actions":[{"id":"A2","span":"T3","qualifiers":[],"modelTargets":[]}]}]},
            {"sourceId":"R1","clauses":[{"span":"all","role":"AMBIGUITY","concepts":[],"actions":[],
            "question":"Is retention required?","questionTargets":["A2"]}]}]}""",
            "Keep data; Keep timestamps.\nRetention is unclear.")
        assertEquals(ConversationOperationStatus.REJECTED, repeated.status)
        assertTrue("AMBIGUOUS_RECEIPT_TARGET at passages[R1].clauses[0].questionTargets[0]" in repeated.diagnostic, repeated.diagnostic)
    }

    @Test
    fun `intake sends mandatory clause schema and GPT OSS final channel while honoring explicit format`() = runBlocking {
        val requests = mutableListOf<String>()
        val engine = MockEngine { request ->
            requests += (request.body as TextContent).text
            respond(
                """{"response":"{\"models\":[],\"passages\":[{\"sourceId\":\"R0\",\"clauses\":[{\"span\":\"all\"}]}]}","done":true}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val catalog = defaultLocalModelProviderCatalog()
        val binding = catalog.bindings.single().copy(model = "gpt-oss:120b")
        val formats = listOf(binding to true, binding.copy(configuration = binding.configuration + ("input.format" to "raw")) to false)
        formats.forEachIndexed { index, (candidate, finalChannel) ->
            CatalogModelProvider(catalog.endpoints.single(), candidate, engine = engine).use { provider ->
                val conductor = service(TransientConversationStore(), ModelConversationInterpreter(listOf(provider)))
                val id = assertNotNull(conductor.create(CreateConversationRequest("Retention")).projection).conversation.conversationId
                val passages = listOf("Keep data.", "Keep timestamps.").take(index + 1)
                val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest("retention-request", 1,
                    passages.joinToString("\n"), intent = MESSAGE_INTENT_PROJECT_INTAKE)).projection).objectives.single()
                val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
                assertEquals(ConversationOperationStatus.REJECTED, result.status, result.diagnostic)
                assertTrue("MISSING_FIELD at passages[0].clauses[0].role" in result.diagnostic, result.diagnostic)
                assertEquals(index + 1, requests.size)
                val payload = Json.parseToJsonElement(requests.last()).jsonObject
                val prompt = payload.getValue("prompt").jsonPrimitive.content
                assertEquals(finalChannel, prompt.endsWith("<|start|>assistant<|channel|>final<|message|>"))
                if (!finalChannel) assertTrue(prompt.startsWith("What actions and concepts"))
                assertTrue("Never copy source text or instructions into attribution fields." in prompt)
                assertTrue("Follow uncertain terms across passages; do not limit targets to the uncertainty's own clause." in prompt)
                assertTrue("For each explicit decision include \"actionLinks\"" in prompt)
                assertTrue("Do not invent fields, types, keys, nullability, constraints, or a physical database schema." in prompt)
                assertEquals("false", payload.getValue("think").jsonPrimitive.content)
                val root = payload.getValue("format").jsonObject
                assertTrue(prompt.encodeToByteArray().size + root.toString().encodeToByteArray().size <=
                    DefaultModelExecutionProfiles.boundedConversationConductor.inputBudgetTokens)
                assertEquals(listOf("models", "passages"), root.getValue("required").jsonArray.map { it.jsonPrimitive.content })
                val rootFields = root.getValue("properties").jsonObject
                val slots = rootFields.getValue("passages").jsonObject
                assertEquals(JsonPrimitive(passages.size), slots["minItems"])
                assertEquals(JsonPrimitive(passages.size), slots["maxItems"])
                val slot = slots.getValue("items").jsonObject
                val slotFields = slot.getValue("properties").jsonObject
                val sourceIds = JsonArray(passages.indices.map { JsonPrimitive("R$it") })
                assertEquals(sourceIds, slotFields.getValue("sourceId").jsonObject["enum"])
                val clauses = slotFields.getValue("clauses").jsonObject
                assertEquals(JsonPrimitive(1), clauses["minItems"])
                val branches = clauses.getValue("items").jsonObject.getValue("oneOf").jsonArray
                val model = rootFields.getValue("models").jsonObject.getValue("items").jsonObject
                assertEquals(setOf("id", "sourceId", "clause", "name", "span", "rationale", "attributes", "attributeState"),
                    model.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet())
                val modelFields = model.getValue("properties").jsonObject
                assertEquals(sourceIds, modelFields.getValue("sourceId").jsonObject["enum"])
                assertEquals(JsonPrimitive(0), modelFields.getValue("clause").jsonObject["minimum"])
                assertEquals("array", modelFields.getValue("attributes").jsonObject.getValue("type").jsonPrimitive.content)
                assertEquals(setOf("UNSPECIFIED", "NONE_REQUIRED", "STATED"),
                    modelFields.getValue("attributeState").jsonObject.getValue("enum").jsonArray
                        .map { it.jsonPrimitive.content }.toSet())
                assertEquals(3, branches.size)
                val expectedUncertain = setOf("ASSUMPTION", "UNSPECIFIED", "AMBIGUITY")
                val seenRoles = mutableSetOf<String>()
                branches.forEach { branch ->
                    val clause = branch.jsonObject
                    assertEquals("false", clause.getValue("additionalProperties").jsonPrimitive.content)
                    val fields = clause.getValue("properties").jsonObject
                    assertTrue("sourceId" !in fields && "quote" !in fields && "models" !in fields)
                    val span = Regex(fields.getValue("span").jsonObject.getValue("pattern").jsonPrimitive.content)
                    assertTrue(span.matches("T1"))
                    assertTrue(span.matches("T1:T3"))
                    assertTrue(span.matches("all"))
                    assertFalse(span.matches("B1:B3"))
                    assertFalse(span.matches("Keep data."))
                    val roles = fields.getValue("role").jsonObject.getValue("enum").jsonArray.map { it.jsonPrimitive.content }.toSet()
                    assertTrue(seenRoles.intersect(roles).isEmpty())
                    seenRoles.addAll(roles)
                    val required = clause.getValue("required").jsonArray.map { it.jsonPrimitive.content }
                    val question = fields.getValue("question").jsonObject
                    val openQuestions = fields.getValue("openQuestions").jsonObject
                    assertEquals("array", openQuestions.getValue("type").jsonPrimitive.content)
                    assertEquals("string", openQuestions.getValue("items").jsonObject.getValue("type").jsonPrimitive.content)
                    assertTrue("openQuestions" !in required)
                    assertEquals("array", fields.getValue("actions").jsonObject.getValue("type").jsonPrimitive.content)
                    val actionItems = fields.getValue("actions").jsonObject.getValue("items").jsonObject
                    assertEquals(setOf("id", "span", "qualifiers", "modelTargets"),
                        actionItems.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet())
                    fun linkTarget(links: JsonObject): Regex {
                        assertEquals("array", links.getValue("type").jsonPrimitive.content)
                        val linkFields = links.getValue("items").jsonObject.getValue("properties").jsonObject
                        assertEquals(setOf("target", "relationship"), linkFields.keys)
                        return Regex(linkFields.getValue("target").jsonObject.getValue("pattern").jsonPrimitive.content)
                    }
                    val modelTarget = linkTarget(actionItems.getValue("properties").jsonObject.getValue("modelTargets").jsonObject)
                    assertTrue(modelTarget.matches("M1"))
                    assertFalse(modelTarget.matches("A1"))
                    if (roles == expectedUncertain) {
                        assertEquals(listOf("span", "role", "concepts", "actions", "question", "questionTargets"), required)
                        assertEquals("string", question.getValue("type").jsonPrimitive.content)
                        assertEquals("1", question.getValue("minLength").jsonPrimitive.content)
                        val questionTargets = fields.getValue("questionTargets").jsonObject
                        assertEquals("array", questionTargets.getValue("type").jsonPrimitive.content)
                        assertEquals("string", questionTargets.getValue("items").jsonObject.getValue("type").jsonPrimitive.content)
                        assertEquals("null", fields.getValue("actionLinks").jsonObject.getValue("type").jsonPrimitive.content)
                    } else if (roles == setOf("DECISION")) {
                        assertEquals(listOf("span", "role", "concepts", "actions", "actionLinks"), required)
                        assertEquals("null", question.getValue("type").jsonPrimitive.content)
                        assertEquals("null", fields.getValue("questionTargets").jsonObject.getValue("type").jsonPrimitive.content)
                        val actionTarget = linkTarget(fields.getValue("actionLinks").jsonObject)
                        assertTrue(actionTarget.matches("A1"))
                        assertFalse(actionTarget.matches("M1"))
                    } else {
                        assertEquals(listOf("span", "role", "concepts", "actions"), required)
                        assertEquals("null", question.getValue("type").jsonPrimitive.content)
                        assertEquals("null", fields.getValue("questionTargets").jsonObject.getValue("type").jsonPrimitive.content)
                        assertEquals("null", fields.getValue("actionLinks").jsonObject.getValue("type").jsonPrimitive.content)
                    }
                }
                assertEquals(RequirementRole.entries.map { it.name }.toSet(), seenRoles)
            }
        }
    }

    @Test
    fun `opted in intake trace captures provider request generation and coverage failure locally`() = runBlocking {
        val directory = kotlin.io.path.createTempDirectory("orchard-intake-trace-")
        try {
            val response = """{"models":[],"passages":[{"sourceId":"R0","clauses":[{"span":"T0","role":"BEHAVIOR","concepts":[],"actions":[]}]}]}"""
            val engine = MockEngine {
                respond(
                    """{"response":${Json.encodeToString(response)},"thinking":"private reasoning","done":true}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
            val catalog = defaultLocalModelProviderCatalog()
            CatalogModelProvider(catalog.endpoints.single(), catalog.bindings.single(), engine = engine).use { provider ->
                val conductor = ConversationConductorService(
                    TransientConversationStore(), ModelConversationInterpreter(listOf(provider)),
                    ConversationCapabilityRegistry(emptyList()), modelBoundaryTraces = ModelBoundaryTraceStore(directory),
                )
                val id = assertNotNull(conductor.create(CreateConversationRequest("Retention")).projection).conversation.conversationId
                val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest("retention-request", 1,
                    "Keep data.", intent = MESSAGE_INTENT_PROJECT_INTAKE)).projection).objectives.single()
                val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
                assertEquals(ConversationOperationStatus.REJECTED, result.status)
                assertTrue("INCOMPLETE_SOURCE_COVERAGE at passages[0].clauses" in result.diagnostic, result.diagnostic)
                assertTrue("private reasoning" !in result.toString())
                val path = Files.list(directory).use { it.toList().single() }
                assertTrue(path.fileName.toString().startsWith("requirements-$id-${draft.objectiveId}-"))
                val events = Files.readAllLines(path).map { Json.decodeFromString<ModelBoundaryTraceEvent>(it) }
                assertEquals(listOf("REQUIREMENT_START", "REQUIREMENT_REQUEST", "PROVIDER_REQUEST", "PROVIDER_RESPONSE",
                    "MODEL_GENERATION", "REQUIREMENT_DECODE"), events.map { it.stage })
                assertEquals(draft.hash, events.first().details["objectiveHash"])
                val source = promptSources(events[1].payload).getValue("R0")
                assertEquals("Keep data.", source.getValue("text").jsonPrimitive.content)
                assertEquals(JsonObject(mapOf("T0" to JsonPrimitive("Keep"), "T1" to JsonPrimitive("data"),
                    "T2" to JsonPrimitive("."))), source["tokens"])
                assertEquals(events[1].payload.encodeToByteArray().size.toString(), events[1].details["promptBytes"])
                assertEquals(Json.parseToJsonElement(events[2].payload).jsonObject.getValue("format").toString().encodeToByteArray().size.toString(),
                    events[1].details["schemaBytes"])
                assertTrue("\"format\"" in events[2].payload)
                assertEquals("", events[3].payload)
                assertEquals(response, events[4].payload)
                assertEquals("true", events[4].details["providerCompleted"])
                assertEquals("INCOMPLETE_SOURCE_COVERAGE at passages[0].clauses", events[5].payload)
                assertTrue(events.none { "private reasoning" in it.payload })
                assertTrue(result.projection?.commands?.isEmpty() == true)
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `intake trace failure blocks dispatch and is reported as storage unavailable`() = runBlocking {
        val directory = kotlin.io.path.createTempDirectory("orchard-intake-trace-full-")
        try {
            val prompts = mutableListOf<String>()
            val conductor = ConversationConductorService(
                TransientConversationStore(), localInterpreter(prompts, ArrayDeque()),
                ConversationCapabilityRegistry(emptyList()), modelBoundaryTraces = ModelBoundaryTraceStore(directory, maxTraceBytes = 1),
            )
            val id = assertNotNull(conductor.create(CreateConversationRequest("Retention")).projection).conversation.conversationId
            val draft = assertNotNull(conductor.submitMessage(id, SubmitConversationMessageRequest("retention-request", 1,
                "Keep data.", intent = MESSAGE_INTENT_PROJECT_INTAKE)).projection).objectives.single()
            val result = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
            assertEquals(ConversationOperationStatus.STORAGE_UNAVAILABLE, result.status)
            assertTrue(prompts.isEmpty())
            assertEquals(draft, result.projection?.objectives?.single())
            assertTrue(result.projection?.commands?.isEmpty() == true)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `rejected requirement generations retain safe attributable diagnostics across restart`() = runBlocking {
        val directory = kotlin.io.path.createTempDirectory("orchard-rejections-")
        try {
            fun group(clauses: String, id: String = "R0") = """{"sourceId":"$id","clauses":[$clauses]}"""
            fun response(clauses: String, models: String = "") = """{"models":[$models],"passages":[${group(clauses)}]}"""
            val path = "passages[R0].clauses[0]"
            val wirePath = "passages[0].clauses[0]"
            val clause = """{"span":"all","role":"BEHAVIOR","concepts":[],"actions":[]}"""
            val model = """{"id":"M1","sourceId":"R0","clause":0,"name":"Data","span":"T1","rationale":"An entity.","attributeState":"UNSPECIFIED","attributes":[]}"""
            val action = """{"id":"A1","span":"T0","qualifiers":[],"modelTargets":[]}"""
            for ((output, reason) in listOf(
                """{"passages":["private""" to "INVALID_JSON",
                "[]" to "EXPECTED_OBJECT at root",
                response("""{"role":"OUTCOME"}""") to "MISSING_FIELD at $wirePath.span",
                """{"passages":[],"private":"secret"}""" to "UNKNOWN_FIELD at root",
                response(clause, model.replace("\"sourceId\":\"R0\"", "\"sourceId\":[]")) to "EXPECTED_STRING at models[0].sourceId",
                response(clause, model.replace("\"clause\":0", "\"clause\":\"0\"")) to "EXPECTED_INTEGER at models[0].clause",
                response(clause.replace("BEHAVIOR", "private")) to "INVALID_ROLE at $wirePath.role",
                response("""{"span":"all","role":"BEHAVIOR"}""") to "MISSING_FIELD at $wirePath.concepts",
                response("""{"span":"all","role":"BEHAVIOR","concepts":[]}""") to "MISSING_FIELD at $wirePath.actions",
                """{"passages":[${group(clause)}]}""" to "MISSING_FIELD at models",
                response(clause.replace("\"actions\":[]", """"actions":[{"id":"A1","span":"T0","qualifiers":[]}]""")) to
                    "MISSING_FIELD at $wirePath.actions[0].modelTargets",
                response(clause, model.replace("T1", "T1:T9")) to "INVALID_SOURCE_SPAN at models[0].span",
                response(clause, model.replace("T1", "B2:B3")) to "INVALID_SOURCE_SPAN at models[0].span",
                response(clause.replace("all", "T0") + "," + clause.replace("all", "T1:T2"), model) to
                    "OUTSIDE_CLAUSE_SPAN at models[0].span",
                response(clause, model.replace("UNSPECIFIED", "STATED")
                    .replace("\"attributes\":[]", """"attributes":[{"name":"ID","span":"T9","rationale":"An identifier."}]""")) to
                    "INVALID_SOURCE_SPAN at models[0].attributes[0].span",
                response(clause.replace("\"actions\":[]",
                    """"actions":[{"id":"A1","span":"T0","qualifiers":[],"modelTargets":[{"target":"A1","relationship":"acts on"}]}]""")) to
                    "WRONG_DECLARATION_KIND at $path.actions[0].modelTargets[0].target",
                response(clause.replace("BEHAVIOR", "DECISION")) to "MISSING_FIELD at $path.actionLinks",
                response("""{"span":"all","role":"DECISION","concepts":[],"actions":[],
                    "actionLinks":[{"target":"M1","relationship":"selects persistence"}]}""", model) to
                    "WRONG_DECLARATION_KIND at $path.actionLinks[0].target",
                response(clause.replace("BEHAVIOR", "AMBIGUITY")) to "MISSING_FIELD at $path.questionTargets",
                response("""{"span":"all","role":"AMBIGUITY","concepts":[],"actions":[$action],
                    "question":"Which?","questionTargets":[{"passage":0,"action":"Keep"}]}""") to
                    "EXPECTED_STRING at $wirePath.questionTargets[0]",
                response(clause.replace("\"actions\":[]", """"actions":[$action,$action]""")) to
                    "DUPLICATE_DECLARATION_ID at $path.actions[1].id",
                response(clause, "$model,$model") to "DUPLICATE_DECLARATION_ID at models[1].id",
                response(clause.replace("\"actions\":[]", """"actions":[${action.replace("A1", "private")}]""")) to
                    "INVALID_DECLARATION_ID at $path.actions[0].id",
                response("""{"span":"all","role":"BEHAVIOR","concepts":[{"rationale":"x","practiceIds":[]}]}""") to
                    "MISSING_FIELD at $wirePath.concepts[0].name",
                """{"models":[],"passages":[]}""" to "PASSAGE_SLOT_COUNT at passages: expected 1, got 0.",
                """{"models":[],"passages":[${group(clause)},${group(clause)}]}""" to "PASSAGE_SLOT_COUNT at passages: expected 1, got 2.",
                """{"models":[],"passages":[${group(clause, "private")}]}""" to "UNKNOWN_SOURCE_ID at passages[0].sourceId",
                response("") to "EMPTY_PASSAGE_SLOT at passages[0].clauses",
                response(clause.replace("all", "T1:T1")) to "INVALID_SOURCE_COVERAGE at $wirePath.span",
                response(clause, model.replace("R0", "R1")) to "UNKNOWN_SOURCE_ID at models[0].sourceId",
                response(clause, model.replace("\"clause\":0", "\"clause\":1")) to "UNKNOWN_CLAUSE_SLOT at models[0].clause",
                response("$clause,$clause") to "INVALID_SOURCE_COVERAGE at passages[0].clauses[1].span",
                response("""{"span":"all","quote":"private prompt instructions","role":"BEHAVIOR","concepts":[],"actions":[]}""") to
                    "UNKNOWN_FIELD at $wirePath",
                response("""{"span":"all","role":"ASSUMPTION","concepts":[],"actions":[],"questionTargets":[]}""") to
                    "VALIDATION: Missing or blank uncertainty question for ASSUMPTION in requirement 0, clause 0.",
                response("""{"span":"all","role":"AMBIGUITY","question":"  ","concepts":[],"actions":[],"questionTargets":[]}""") to
                    "VALIDATION: Missing or blank uncertainty question for AMBIGUITY in requirement 0, clause 0.",
                response("""{"span":"all","role":"BEHAVIOR","concepts":[],"actions":[],"openQuestions":[{"question":"private","target":"A1"}]}""") to
                    "EXPECTED_STRING at $wirePath.openQuestions[0]",
                response("""{"span":"all","role":"BEHAVIOR","concepts":[],"actions":[],"openQuestions":["  "]}""") to
                    "VALIDATION: Invalid optional open questions in clause 0.",
                response("""{"span":"all","role":"PROHIBITION","question":"private","concepts":[],"actions":[]}""") to
                    "VALIDATION: Unexpected uncertainty question for PROHIBITION in requirement 0, clause 0.",
                response("""{"span":"all","role":"BEHAVIOR","actions":[],"concepts":[{"name":"Storage","rationale":"Records","practiceIds":["INVENTED"]}]}""") to
                    "VALIDATION: Invalid concept candidate or practice reference",
                response("""{"span":"all","role":"BEHAVIOR","actions":[],"concepts":[{"name":"Storage","rationale":"Records","practiceIds":[]},{"name":" storage ","rationale":"Records","practiceIds":[]}]}""") to
                    "VALIDATION: Invalid concept candidate or practice reference",
                response("""{"span":"all","role":"BEHAVIOR","actions":[],"concepts":[{"name":"Storage","rationale":"Records","practiceIds":["AUTHORITY_INTEGRITY","AUTHORITY_INTEGRITY"]}]}""") to
                    "VALIDATION: Invalid concept candidate or practice reference",
                response(clause.replace("\"actions\":[]", """"actions":[${action.replace("T0", "T2:T0")}]""")) to
                    "INVALID_SOURCE_SPAN at $path.actions[0].span",
                response(clause.replace("\"actions\":[]", """"actions":[$action,${action.replace("A1", "A2")}]""")) to
                    "VALIDATION: Invalid actions in clause 0.",
                response(clause.replace("\"actions\":[]", """"actions":[${action.replace("T0", "T1")},${action.replace("A1", "A2")}]""")) to
                    "VALIDATION: Invalid action source in clause 0.",
                response("""{"span":"all","role":"BEHAVIOR","actions":[{"id":"A1","span":"T0","qualifiers":[
                    {"span":"private","relationship":"unsupported"}],"modelTargets":[]}],"concepts":[]}""") to
                    "INVALID_SOURCE_SPAN at $path.actions[0].qualifiers[0].span",
                response("""{"span":"all","role":"AMBIGUITY","question":"Which?","actions":[$action],"questionTargets":["A2"],"concepts":[]}""") to
                    "UNKNOWN_DECLARATION_ID at $path.questionTargets[0]",
                response("""{"span":"all","role":"UNSPECIFIED","question":"Which fields define the data?","actions":[],"questionTargets":["M1"],"concepts":[]}""") to
                    "UNKNOWN_DECLARATION_ID at $path.questionTargets[0]",
                response("""{"span":"all","role":"BEHAVIOR","actions":[],"questionTargets":[],"concepts":[]}""") to
                    "VALIDATION: Unexpected question targets in clause 0.",
                "{}" to "BUDGET_EXCEEDED: completionTokens",
            )) {
                val tokens = if (output == "{}") 4001 else 60
                val prompts = mutableListOf<String>()
                val interpreter = localInterpreter(prompts, ArrayDeque(listOf(output)), tokens, wireOutput = true)
                fun reopen() = service(FileConversationStore(directory), interpreter)
                val id = assertNotNull(reopen().create(CreateConversationRequest("Retention")).projection).conversation.conversationId
                val draft = assertNotNull(reopen().submitMessage(id, SubmitConversationMessageRequest("request-$id", 1,
                    "Keep data.", intent = MESSAGE_INTENT_PROJECT_INTAKE)).projection).objectives.single()
                val result = reopen().analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
                assertEquals(ConversationOperationStatus.REJECTED, result.status)
                val projection = assertNotNull(reopen().projection(id))
                val failure = projection.activities.single { it.authorityType == REQUIREMENT_ANALYSIS_FAILED }
                assertTrue("$REQUIREMENT_CONTRACT $reason" in failure.summary, failure.summary)
                assertTrue("private" !in projection.toString())
                val provenance = assertNotNull(failure.modelProvenance)
                assertEquals(conversationAuthorityHash(output), provenance.outputHash)
                assertEquals(conversationAuthorityHash(prompts.single()), provenance.promptHash)
                assertEquals(tokens, provenance.completionTokens)
                assertEquals("qwen3-coder:30b", provenance.model)
                assertEquals(draft, projection.objectives.single())
                assertNull(failure.requirementClauses)
                assertTrue(projection.commands.isEmpty())
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `semantic analysis refuses omissions contradictions and invented requirements without repeated inference`() = runBlocking {
        for (reference in listOf("T0", "Delete data.", "Keep data. Add tracking.")) {
            val prompts = mutableListOf<String>()
            val interpreter = localInterpreter(prompts, ArrayDeque(listOf(
                """{"models":[],"passages":[{"sourceId":"R0","clauses":[{"span":"$reference","role":"BEHAVIOR","concepts":[],"actions":[]}]}]}""",
            )), wireOutput = true)
            val conductor = service(TransientConversationStore(), interpreter)
            val id = assertNotNull(conductor.create(CreateConversationRequest("Retention")).projection).conversation.conversationId
            val result = conductor.submitMessage(id, SubmitConversationMessageRequest("retention-request", 1,
                "Keep data.", intent = MESSAGE_INTENT_PROJECT_INTAKE))
            val draft = assertNotNull(result.projection).objectives.single()
            repeat(2) {
                val rejected = conductor.analyzeRequirements(draft.objectiveId, AnalyzeRequirementsRequest(draft.hash))
                assertEquals(ConversationOperationStatus.REJECTED, rejected.status)
                assertEquals(draft, rejected.projection?.objectives?.single())
                assertTrue(assertNotNull(rejected.projection?.requirementAttention).obligations.isEmpty())
            }
            assertEquals(1, prompts.size)
        }
    }

    @Test
    fun `real conversation decoder keeps clarification distinct from an invalid response and provider failure`() = runBlocking {
        val outputs = ArrayDeque(listOf(
            """{"speechAct":"CLARIFY","question":"Which destination?"}""",
            """{"speechAct":"CLARIFY","question":"Which?","capabilityId":"MUTATE_TEST"}""",
            """{"speechAct":"REVISE_OBJECTIVE","response":"Updated","objective":{"title":"Export","outcome":"Export records.","constraints":["Use local storage."]}}""",
        ))
        val prompts = mutableListOf<String>()
        val interpreter = localInterpreter(prompts, outputs)
        val store = TransientConversationStore()
        fun reopen() = service(store, interpreter)
        val id = assertNotNull(reopen().create(CreateConversationRequest("Export")).projection).conversation.conversationId
        val intake = reopen().submitMessage(id, SubmitConversationMessageRequest(
            "initial-request", 1, "Export records.", intent = MESSAGE_INTENT_PROJECT_INTAKE,
        ))
        assertTrue(prompts.isEmpty())
        val original = assertNotNull(intake.projection).objectives.single()
        suspend fun refine(sequence: Long, feedback: String, basis: ConversationObjectiveRevision = original) =
            reopen().submitMessage(id, SubmitConversationMessageRequest("feedback-$sequence", sequence, feedback,
                basis.objectiveId, intent = MESSAGE_INTENT_OBJECTIVE_REFINEMENT, expectedObjectiveHash = basis.hash))
        val clarification = refine(3, "Set the destination.")
        assertEquals(ConversationOperationStatus.RECORDED, clarification.status)
        assertEquals("Which destination?", assertNotNull(clarification.projection).messages.last().content)
        val malformed = refine(5, "Do not change anything.")
        assertEquals(ConversationOperationStatus.REJECTED, malformed.status)
        assertTrue(malformed.diagnostic.startsWith("INVALID_MODEL_OUTPUT"))
        assertEquals(original, assertNotNull(malformed.projection).objectives.single())
        assertTrue(malformed.projection.commands.isEmpty())
        val updated = assertNotNull(refine(7, "Use local storage.").projection)
        assertTrue("Which destination?" in prompts.last() && "Set the destination." in prompts.last())
        assertTrue("Do not change anything." !in prompts.last())
        val revised = updated.objectives.single()
        assertNull(updated.pendingClarification(revised))
        assertEquals(OBJECTIVE_AWAITING_ADMISSION, revised.state)
        assertEquals(ConversationOperationStatus.MODEL_UNAVAILABLE, refine(9, "Change destination.", revised).status)
        assertEquals(4, prompts.size)
    }

    @Test
    fun `message retry is idempotent and mutation requires exact admission`() = runBlocking {
        val store = TransientConversationStore()
        val executions = AtomicInteger()
        val capability = testCapability("MUTATE_TEST", mutation = true) {
            executions.incrementAndGet()
            ConversationCapabilityResult(true, "Mutation correlated.", "TEST_AUTHORITY", "42", HASH)
        }
        val interpreter = QueueInterpreter(
            objectiveTurn("First objective"),
            commandTurn("MUTATE_TEST"),
        )
        val service = service(store, interpreter, capability)
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Test conversation")).projection)
            .conversation.conversationId

        val objectiveRequest = SubmitConversationMessageRequest("client-objective-0001", 1, "Create an objective")
        val proposed = service.submitMessage(conversationId, objectiveRequest)
        assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposed.status)
        val duplicate = service.submitMessage(conversationId, objectiveRequest)
        assertEquals(ConversationOperationStatus.ALREADY_RECORDED, duplicate.status)
        assertEquals(1, interpreter.calls.get())

        val projection = requireNotNull(service.projection(conversationId))
        val objective = projection.objectives.single()
        val source = projection.messages.single { it.role == MESSAGE_ROLE_USER }
        assertEquals(OBJECTIVE_AWAITING_ADMISSION, objective.state)
        assertEquals(ConversationOperationStatus.RECORDED, service.controlObjective(
            objective.objectiveId,
            ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_ADMIT, source.messageId, source.hash),
        ).status)

        val commandProposal = service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest("client-command-0001", 3, "Run the mutation", objective.objectiveId),
        )
        assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, commandProposal.status)
        assertEquals(0, executions.get())
        val command = requireNotNull(service.projection(conversationId)).commands.single().proposal
        assertEquals(ConversationOperationStatus.REJECTED, service.admitCommand(
            command.commandId,
            AdmitConversationCommandRequest("0".repeat(64)),
        ).status)
        assertEquals(0, executions.get())

        val admitted = service.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
        assertEquals(ConversationOperationStatus.RECORDED, admitted.status)
        assertEquals(1, executions.get())
        val commandView = requireNotNull(admitted.projection).commands.single()
        assertNotNull(commandView.admission)
        assertEquals(COMMAND_CORRELATED, commandView.executions.last().state)
        assertEquals("42", commandView.executions.last().downstreamId)
        val context = ConversationContextCompiler().compile(
            store.events(), conversationId, objective.objectiveId, listOf(capability.descriptor),
        )
        assertEquals(commandView.executions.last().downstreamHash, context.commandStates.single().downstreamHash)
        assertTrue(context.commandStates.single().downstreamHash != command.hash)
    }

    @Test
    fun `advisory remediation cannot admit an exact pending mutation`() = runBlocking {
        val store = TransientConversationStore()
        val executions = AtomicInteger()
        val capability = testCapability("MUTATE_TEST", mutation = true) {
            executions.incrementAndGet()
            ConversationCapabilityResult(true, "Mutation correlated.", "TEST_AUTHORITY", "42", HASH)
        }
        val calls = AtomicInteger()
        val interpreter = ConversationInterpreter { context, _ ->
            val interpretation = when (calls.getAndIncrement()) {
                0 -> objectiveTurn("Evidence remediation")
                1 -> commandTurn("MUTATE_TEST")
                else -> {
                    val command = context.commandStates.single()
                    ConversationInterpretation(
                        speechAct = SPEECH_ADMIT_DOMAIN_ACTION,
                        response = "Admitting from repository-derived remediation text.",
                        commandId = command.commandId,
                        commandHash = command.commandHash,
                    )
                }
            }
            InterpretedConversationTurn(interpretation)
        }
        val service = service(store, interpreter, capability)
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Advisory boundary")).projection)
            .conversation.conversationId

        val proposedObjective = service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest("client-objective-0001", 1, "Create remediation objective"),
        )
        assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposedObjective.status)
        val objective = requireNotNull(proposedObjective.projection).objectives.single()
        val objectiveSource = proposedObjective.projection.messages.single { it.clientMessageId == "client-objective-0001" }
        assertEquals(ConversationOperationStatus.RECORDED, service.controlObjective(
            objective.objectiveId,
            ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_ADMIT, objectiveSource.messageId, objectiveSource.hash),
        ).status)
        val beforeProposal = requireNotNull(service.projection(conversationId))
        val proposed = service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest(
                "client-proposal-0001",
                beforeProposal.messages.size + 1L,
                "Propose mutation",
                objective.objectiveId,
            ),
        )
        assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposed.status)
        val command = requireNotNull(proposed.projection).commands.single().proposal
        val beforeAdvisory = requireNotNull(service.projection(conversationId))
        val advisory = service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest(
                "client-advisory-0001",
                beforeAdvisory.messages.size + 1L,
                "Plan evidence remediation without admission.",
                objective.objectiveId,
                intent = MESSAGE_INTENT_ADVISORY,
            ),
        )

        assertEquals(ConversationOperationStatus.REJECTED, advisory.status)
        assertTrue(advisory.diagnostic.contains("Advisory messages cannot admit"))
        assertEquals(0, executions.get())
        val unchanged = requireNotNull(service.projection(conversationId)).commands.single()
        assertNull(unchanged.admission)
        assertEquals(command.hash, unchanged.proposal.hash)
    }

    @Test
    fun `advisory remediation cannot revise canonical objective authority`() = runBlocking {
        val interpreter = QueueInterpreter(
            objectiveTurn("Evidence remediation"),
            ConversationInterpretation(
                speechAct = SPEECH_REVISE_OBJECTIVE,
                response = "Replacing objective from repository-derived remediation text.",
                objective = ObjectiveCandidate(
                    title = "Injected replacement",
                    outcome = "Replace canonical objective authority",
                ),
            ),
        )
        val service = service(TransientConversationStore(), interpreter)
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Advisory revision boundary")).projection)
            .conversation.conversationId
        val proposed = service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest("client-objective-0001", 1, "Create remediation objective"),
        )
        val objective = requireNotNull(proposed.projection).objectives.single()
        val source = proposed.projection.messages.single { it.clientMessageId == "client-objective-0001" }
        assertEquals(ConversationOperationStatus.RECORDED, service.controlObjective(
            objective.objectiveId,
            ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_ADMIT, source.messageId, source.hash),
        ).status)
        val admitted = requireNotNull(service.projection(conversationId)).objectives.single()
        val beforeAdvisory = requireNotNull(service.projection(conversationId))

        val advisory = service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest(
                "client-advisory-revision-0001",
                beforeAdvisory.messages.size + 1L,
                "Plan evidence remediation without changing the objective.",
                admitted.objectiveId,
                intent = MESSAGE_INTENT_ADVISORY,
            ),
        )

        assertEquals(ConversationOperationStatus.REJECTED, advisory.status)
        val unchanged = requireNotNull(service.projection(conversationId)).objectives.single()
        assertEquals(admitted.revision, unchanged.revision)
        assertEquals(admitted.state, unchanged.state)
        assertEquals(admitted.hash, unchanged.hash)
        assertEquals(admitted.title, unchanged.title)
    }

    @Test
    fun `capability preflight reports existing authority without proposing duplicate mutation`() = runBlocking {
        val store = TransientConversationStore()
        val executions = AtomicInteger()
        val capability = object : ConversationCapability {
            override val descriptor = ConversationCapabilityDescriptor(
                "EXISTING_TEST",
                "Existing authority",
                true,
                "{}",
                emptySet(),
                "TestService",
                "EXACT_COMMAND_HASH",
                "TEST_AUTHORITY",
                "CANONICAL_SOURCE",
            )

            override suspend fun preflight(
                payloadJson: String,
                objective: ConversationObjectiveRevision?,
            ) = ConversationCapabilityResult(true, "Already exists. Next: inspect it.", "TEST_AUTHORITY", "42", HASH)

            override suspend fun execute(
                payloadJson: String,
                objective: ConversationObjectiveRevision?,
                command: ConversationCommandProposal,
            ): ConversationCapabilityResult {
                executions.incrementAndGet()
                return ConversationCapabilityResult(true, "Unexpected execution.", "TEST_AUTHORITY", "42", HASH)
            }
        }
        val service = service(store, QueueInterpreter(commandTurn("EXISTING_TEST")), capability)
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Existing authority")).projection)
            .conversation.conversationId

        val result = service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest("client-existing-0001", 1, "Do it again"),
        )

        assertEquals(ConversationOperationStatus.RECORDED, result.status)
        assertEquals(0, executions.get())
        val projection = requireNotNull(result.projection)
        assertTrue(projection.commands.isEmpty())
        assertEquals("Already exists. Next: inspect it.", projection.messages.last().content)
        assertEquals("42", projection.activities.single().authorityId)
    }

    @Test
    fun `pending command rejection is durable and prevents later admission`() = runBlocking {
        val store = TransientConversationStore()
        val executions = AtomicInteger()
        val capability = object : ConversationCapability {
            override val descriptor = ConversationCapabilityDescriptor(
                "REJECT_TEST",
                "Reject test",
                true,
                "{}",
                emptySet(),
                "TestService",
                "EXACT_COMMAND_HASH",
                "TEST_AUTHORITY",
                "TEST_KEY",
            )

            override suspend fun execute(
                payloadJson: String,
                objective: ConversationObjectiveRevision?,
                command: ConversationCommandProposal,
            ): ConversationCapabilityResult {
                executions.incrementAndGet()
                return ConversationCapabilityResult(true, "Unexpected execution.", "TEST_AUTHORITY", "42", HASH)
            }
        }
        val service = service(store, QueueInterpreter(commandTurn("REJECT_TEST")), capability)
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Reject proposal")).projection)
            .conversation.conversationId
        val proposed = service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest("client-reject-0001", 1, "Propose it"),
        )
        val command = requireNotNull(proposed.projection).commands.single().proposal

        val rejected = service.rejectCommand(command.commandId, RejectConversationCommandRequest(command.hash))

        assertEquals(ConversationOperationStatus.RECORDED, rejected.status)
        assertEquals(COMMAND_REJECTED, requireNotNull(rejected.projection).commands.single().executions.last().state)
        assertEquals("Dismissed REJECT_TEST proposal ${command.commandId}.", rejected.projection.messages.last().content)
        assertEquals(ConversationOperationStatus.REJECTED, service.admitCommand(
            command.commandId,
            AdmitConversationCommandRequest(command.hash),
        ).status)
        assertEquals(0, executions.get())
        assertEquals(ConversationOperationStatus.ALREADY_RECORDED, service.rejectCommand(
            command.commandId,
            RejectConversationCommandRequest(command.hash),
        ).status)
    }

    @Test
    fun `independent objective commands execute concurrently`() = runBlocking {
        val store = TransientConversationStore()
        val active = AtomicInteger()
        val bothStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val capability = testCapability("PARALLEL_TEST", mutation = true) {
            if (active.incrementAndGet() == 2) bothStarted.complete(Unit)
            withTimeout(2_000) { bothStarted.await() }
            release.await()
            active.decrementAndGet()
            ConversationCapabilityResult(true, "Parallel mutation correlated.", "TEST_AUTHORITY", "parallel", HASH)
        }
        val interpreter = QueueInterpreter(
            objectiveTurn("Objective one"),
            objectiveTurn("Objective two"),
            commandTurn("PARALLEL_TEST"),
            commandTurn("PARALLEL_TEST"),
        )
        val service = service(store, interpreter, capability)
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Parallel conversation")).projection)
            .conversation.conversationId
        service.submitMessage(conversationId, SubmitConversationMessageRequest("client-objective-0001", 1, "First objective"))
        service.submitMessage(conversationId, SubmitConversationMessageRequest("client-objective-0002", 3, "Second objective"))
        val initial = requireNotNull(service.projection(conversationId))
        initial.objectives.forEach { objective ->
            val source = initial.messages.single { it.messageId == objective.sourceMessageId }
            assertEquals(ConversationOperationStatus.RECORDED, service.controlObjective(
                objective.objectiveId,
                ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_ADMIT, source.messageId, source.hash),
            ).status)
        }
        val objectives = requireNotNull(service.projection(conversationId)).objectives
        service.submitMessage(conversationId, SubmitConversationMessageRequest(
            "client-command-0001", 5, "Run first", objectives[0].objectiveId,
        ))
        service.submitMessage(conversationId, SubmitConversationMessageRequest(
            "client-command-0002", 7, "Run second", objectives[1].objectiveId,
        ))
        val commands = requireNotNull(service.projection(conversationId)).commands.map { it.proposal }

        coroutineScope {
            val first = async { service.admitCommand(commands[0].commandId, AdmitConversationCommandRequest(commands[0].hash)) }
            val second = async { service.admitCommand(commands[1].commandId, AdmitConversationCommandRequest(commands[1].hash)) }
            withTimeout(2_000) { bothStarted.await() }
            assertEquals(2, active.get())
            release.complete(Unit)
            assertEquals(ConversationOperationStatus.RECORDED, first.await().status)
            assertEquals(ConversationOperationStatus.RECORDED, second.await().status)
        }
        assertTrue(requireNotNull(service.projection(conversationId)).commands.all {
            it.executions.last().state == COMMAND_CORRELATED
        })
    }

    @Test
    fun `restart adopts dispatched command without repeating mutation`() = runBlocking {
        val store = TransientConversationStore()
        val conversation = newConversation(Conversation(1, "Recovery", "HUMAN", NOW, ""))
        val message = newConversationMessage(ConversationMessage(
            1, 1, 1, "client-recovery-0001", MESSAGE_ROLE_USER, "Recover exact command", actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        val objective = newConversationObjective(ConversationObjectiveRevision(
            1, 1, 1, title = "Recovery", outcome = "Adopt downstream authority", state = OBJECTIVE_READY,
            sourceMessageId = message.messageId, sourceMessageHash = message.hash, actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        val command = newConversationCommand(ConversationCommandProposal(
            1, 1, objective.objectiveId, message.messageId, message.hash, "RECOVER_TEST", "{}", true, NOW, "",
        ))
        store.appendConversation(conversation)
        store.appendMessage(message)
        store.appendObjective(objective)
        store.appendCommand(command)
        store.appendAdmission(newConversationAdmission(ConversationCommandAdmission(1, 1, command.hash, "HUMAN", NOW, "")))
        store.appendExecution(newConversationExecution(ConversationCommandExecution(
            1, 1, command.hash, COMMAND_ADMITTED, recordedAt = NOW, hash = "",
        )))
        store.appendExecution(newConversationExecution(ConversationCommandExecution(
            2, 1, command.hash, COMMAND_DISPATCHED, recordedAt = NOW, hash = "",
        )))
        val repeated = AtomicInteger()
        val capability = object : ConversationCapability {
            override val descriptor = ConversationCapabilityDescriptor(
                "RECOVER_TEST", "Recovery", true, "{}", setOf(OBJECTIVE_READY),
                "TestService", "EXACT_COMMAND_HASH", "TEST_AUTHORITY", "COMMAND_REFERENCE",
            )

            override suspend fun reconcile(
                command: ConversationCommandProposal,
                objective: ConversationObjectiveRevision?,
            ) = ConversationCapabilityResult(true, "Adopted exact authority.", "TEST_AUTHORITY", "99", HASH)

            override suspend fun execute(
                payloadJson: String,
                objective: ConversationObjectiveRevision?,
                command: ConversationCommandProposal,
            ): ConversationCapabilityResult {
                repeated.incrementAndGet()
                return ConversationCapabilityResult(true, "Repeated.", "TEST_AUTHORITY", "100", HASH)
            }
        }
        val service = service(store, QueueInterpreter(), capability)

        assertEquals(1, service.reconcilePending())

        assertEquals(0, repeated.get())
        val execution = requireNotNull(service.projection(1)).commands.single().executions.last()
        assertEquals(COMMAND_CORRELATED, execution.state)
        assertEquals("99", execution.downstreamId)
    }

    @Test
    fun `long transcript persists source linked summary and bounds active context`() = runBlocking {
        val store = TransientConversationStore()
        val contexts = mutableListOf<ConversationContextManifest>()
        val interpreter = ConversationInterpreter { context, _ ->
            contexts += context
            InterpretedConversationTurn(ConversationInterpretation(SPEECH_DISCUSS, "Bounded reply."))
        }
        val service = service(store, interpreter)
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Long context")).projection)
            .conversation.conversationId

        repeat(13) { index ->
            val expectedSequence = requireNotNull(service.projection(conversationId)).messages.size + 1L
            assertEquals(ConversationOperationStatus.RECORDED, service.submitMessage(
                conversationId,
                SubmitConversationMessageRequest("client-context-${index.toString().padStart(4, '0')}", expectedSequence, "Message $index"),
            ).status)
        }

        val projection = requireNotNull(service.projection(conversationId))
        assertEquals(26, projection.messages.size)
        assertEquals(24, projection.summaries.single().sourceMessageIds.size)
        assertTrue(contexts.last().recentMessages.size <= 24)
        assertEquals(projection.summaries.single().hash, contexts.last().summaries.single().hash)
    }

    @Test
    fun `canonical conversation title is included in bounded context`() = runBlocking {
        val store = TransientConversationStore()
        val contexts = mutableListOf<ConversationContextManifest>()
        val service = service(store, ConversationInterpreter { context, _ ->
            contexts += context
            InterpretedConversationTurn(ConversationInterpretation(SPEECH_DISCUSS, "Scoped reply."))
        })
        val title = "Project 42 ticket 7: Build the inbox"
        val conversationId = requireNotNull(service.create(CreateConversationRequest(title)).projection)
            .conversation.conversationId

        assertEquals(ConversationOperationStatus.RECORDED, service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest("canonical-title-0001", 1, "What is blocking this ticket?"),
        ).status)

        assertEquals(title, contexts.single().conversationTitle)
    }

    @Test
    fun `explicit standalone onboarding isolates stale conversation history`() = runBlocking {
        val store = TransientConversationStore()
        val contexts = mutableListOf<ConversationContextManifest>()
        val interpreter = ConversationInterpreter { context, _ ->
            contexts += context
            InterpretedConversationTurn(ConversationInterpretation(SPEECH_DISCUSS, "Recorded."))
        }
        val onboardingCapability = testCapability(CAPABILITY_ONBOARD_REPOSITORY, mutation = true) {
            ConversationCapabilityResult(true, "Onboarded.", "REPOSITORY_ONBOARDING", "1", HASH)
        }
        val service = service(store, interpreter, onboardingCapability)
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Polluted context")).projection)
            .conversation.conversationId

        repeat(13) { index ->
            val expectedSequence = requireNotNull(service.projection(conversationId)).messages.size + 1L
            assertEquals(ConversationOperationStatus.RECORDED, service.submitMessage(
                conversationId,
                SubmitConversationMessageRequest(
                    "client-pollution-${index.toString().padStart(4, '0')}",
                    expectedSequence,
                    "Failed onboarding attempt $index",
                ),
            ).status)
        }
        assertTrue(requireNotNull(service.projection(conversationId)).summaries.isNotEmpty())

        val expectedSequence = requireNotNull(service.projection(conversationId)).messages.size + 1L
        assertEquals(ConversationOperationStatus.RECORDED, service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest(
                "client-isolated-onboarding-0001",
                expectedSequence,
                "Would you mind onboarding: https://github.com/alchevrier/autumn",
            ),
        ).status)

        assertEquals(listOf("Would you mind onboarding: https://github.com/alchevrier/autumn"), contexts.last().recentMessages.map { it.content })
        assertTrue(contexts.last().summaries.isEmpty())
        assertTrue(contexts.last().capabilities.any { it.id == CAPABILITY_ONBOARD_REPOSITORY })
    }

    @Test
    fun `invented and assistant supplied import sources are rejected before preflight`() = runBlocking {
        val location = "https://github.com/example/spring-boot-h2-content-lookup.git"
        for (request in listOf(
            "Create a Spring Boot H2 application from nothing with unit and integration tests.",
            "Import $location-other instead.",
            "Import \"$location-other\" instead.",
        )) {
            val store = TransientConversationStore()
            val baseCapability = testCapability(CAPABILITY_ONBOARD_REPOSITORY, true, emptySet()) {
                error("An unsupplied repository must not execute")
            }
            val capability = object : ConversationCapability by baseCapability {
                override suspend fun preflight(
                    payloadJson: String,
                    objective: ConversationObjectiveRevision?,
                ): ConversationCapabilityResult? = error("An unsupplied repository must not reach preflight")
            }
            val service = service(store, QueueInterpreter(
                ConversationInterpretation(SPEECH_DISCUSS, "Consider $location"),
                commandTurn(CAPABILITY_ONBOARD_REPOSITORY).copy(
                    payloadJson = Json.encodeToString(OnboardRepositoryCapabilityPayload("GIT_URL", location, "Example")),
                ),
            ), capability)
            val conversationId = requireNotNull(service.create(CreateConversationRequest("Greenfield intake")).projection)
                .conversation.conversationId
            service.submitMessage(conversationId, SubmitConversationMessageRequest("initial-request", 1, request))

            val result = service.submitMessage(
                conversationId,
                SubmitConversationMessageRequest("continue-request", 3, "Continue with the original request."),
            )

            assertEquals(ConversationOperationStatus.REJECTED, result.status)
            assertTrue(result.diagnostic.contains("GREENFIELD_LOCAL"))
            assertTrue(requireNotNull(result.projection).commands.isEmpty())
            assertEquals(result.diagnostic, result.projection.messages.last().content)
        }
    }

    @Test
    fun `previously supplied exact import sources still require admission`() = runBlocking {
        for ((sourceType, location) in listOf(
            "GIT_URL" to "https://example.com/acme/repository.git",
            "LOCAL_FOLDER" to "/tmp/a repository with spaces",
        )) {
            val store = TransientConversationStore()
            val executions = AtomicInteger()
            val capability = testCapability(CAPABILITY_ONBOARD_REPOSITORY, true, emptySet()) {
                executions.incrementAndGet()
                ConversationCapabilityResult(true, "Onboarded.", "REPOSITORY_ONBOARDING", "1", HASH)
            }
            val service = service(store, QueueInterpreter(
                ConversationInterpretation(SPEECH_DISCUSS, "Ready to propose the import."),
                commandTurn(CAPABILITY_ONBOARD_REPOSITORY).copy(
                    payloadJson = Json.encodeToString(OnboardRepositoryCapabilityPayload(sourceType, location, "Example")),
                ),
            ), capability)
            val conversationId = requireNotNull(service.create(CreateConversationRequest("Existing import")).projection)
                .conversation.conversationId
            service.submitMessage(conversationId, SubmitConversationMessageRequest("source-request", 1, "Import \"$location\"."))

            val proposed = service.submitMessage(
                conversationId,
                SubmitConversationMessageRequest("continue-request", 3, "Propose that import."),
            )

            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposed.status)
            assertEquals(0, executions.get())
            val command = requireNotNull(proposed.projection).commands.single().proposal
            val admitted = service.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
            assertEquals(ConversationOperationStatus.RECORDED, admitted.status)
            assertEquals(1, executions.get())
            assertEquals(COMMAND_CORRELATED, requireNotNull(admitted.projection).commands.single().executions.last().state)
        }
    }

    @Test
    fun `restored unsafe imports cannot be admitted or dispatched using later source messages`() = runBlocking {
        val location = "https://github.com/example/spring-boot-h2-content-lookup.git"
        for (alreadyAdmitted in listOf(false, true)) {
            val store = TransientConversationStore()
            val capability = testCapability(CAPABILITY_ONBOARD_REPOSITORY, true, emptySet()) {
                error("A restored unsupplied import must not execute")
            }
            val service = service(store, QueueInterpreter(
                ConversationInterpretation(SPEECH_DISCUSS, "Recorded."),
                ConversationInterpretation(SPEECH_DISCUSS, "Recorded later source."),
            ), capability)
            val initial = requireNotNull(service.create(CreateConversationRequest("Restored greenfield request")).projection)
            val conversationId = initial.conversation.conversationId
            val submitted = service.submitMessage(
                conversationId,
                SubmitConversationMessageRequest("original-request", 1, "Build a new product from nothing."),
            )
            val source = requireNotNull(submitted.projection).messages.first()
            val command = newConversationCommand(ConversationCommandProposal(
                commandId = 1,
                conversationId = conversationId,
                sourceMessageId = source.messageId,
                sourceMessageHash = source.hash,
                capabilityId = CAPABILITY_ONBOARD_REPOSITORY,
                payloadJson = Json.encodeToString(OnboardRepositoryCapabilityPayload("GIT_URL", location, "Example")),
                mutation = true,
                proposedAt = NOW,
                hash = "",
            ))
            store.appendCommand(command)
            if (alreadyAdmitted) {
                store.appendAdmission(newConversationAdmission(ConversationCommandAdmission(1, command.commandId, command.hash, "HUMAN", NOW, "")))
            }
            service.submitMessage(conversationId, SubmitConversationMessageRequest("later-source", 3, "Here is $location"))
            val restored = service(store, QueueInterpreter(), capability)

            val result = restored.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))

            assertEquals(ConversationOperationStatus.REJECTED, result.status)
            assertTrue(result.diagnostic.contains("before this proposal"))
            val view = requireNotNull(result.projection).commands.single()
            assertEquals(alreadyAdmitted, view.admission != null)
            if (alreadyAdmitted) {
                assertEquals(COMMAND_FAILED, view.executions.single().state)
                assertEquals(result.diagnostic, view.executions.single().diagnostic)
            } else {
                assertTrue(view.executions.isEmpty())
            }
        }
    }

    @Test
    fun `new project payloads are validated before admission without creating workspace state`() = runBlocking {
        val workspace = WorkspaceStore()
        val store = TransientConversationStore()
        val payload = CreateWorkItemCapabilityPayload(
            entityTypeId = 1,
            title = "Spring Boot H2 Content Lookup",
            content = "Persist Hello World at ID 1 in H2; deliver HTTP lookup and unit and integration tests.",
        )
        val validPayload = Json.encodeToString(payload)
        val invalidPayload = validPayload.dropLast(1) + ",\"epicId\":null,\"storyId\":null}"
        val service = ConversationConductorService(
            store,
            QueueInterpreter(
                objectiveTurn("Build a new content service"),
                commandTurn(CAPABILITY_CREATE_WORK_ITEM).copy(payloadJson = invalidPayload),
                commandTurn(CAPABILITY_CREATE_WORK_ITEM).copy(payloadJson = validPayload),
            ),
            defaultConversationCapabilities(workspace),
            now = { NOW },
        )
        val conversationId = requireNotNull(service.create(CreateConversationRequest("From nothing")).projection)
            .conversation.conversationId
        val proposed = requireNotNull(service.submitMessage(
            conversationId, SubmitConversationMessageRequest("initial-goal", 1, payload.content),
        ).projection)
        val objective = proposed.objectives.single()
        val source = proposed.messages.first()
        service.controlObjective(
            objective.objectiveId,
            ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_ADMIT, source.messageId, source.hash),
        )

        val rejected = service.submitMessage(
            conversationId, SubmitConversationMessageRequest("invalid-project", 3, "Create the project.", objective.objectiveId),
        )

        assertEquals(ConversationOperationStatus.REJECTED, rejected.status)
        assertTrue(rejected.diagnostic.contains("before admission"))
        assertTrue(requireNotNull(rejected.projection).commands.isEmpty())
        assertEquals(0, workspace.entityCount)

        val corrected = service.submitMessage(
            conversationId, SubmitConversationMessageRequest("valid-project", 5, "Propose the corrected project.", objective.objectiveId),
        )
        assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, corrected.status)
        assertEquals(0, workspace.entityCount)
        val command = requireNotNull(corrected.projection).commands.single().proposal
        val admitted = service.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
        assertEquals(ConversationOperationStatus.RECORDED, admitted.status)
        assertEquals(1, workspace.entityCount)
        assertEquals(payload.content, workspace.entityAt(0).content)
        assertTrue(workspace.snapshot(com.orchard.backend.workspace.MESSAGE_READY).repositories.isEmpty())
        assertEquals(1, service.projectWorkspaceActivity(workspace))
        val bound = requireNotNull(service.projection(conversationId)).objectives.single()
        assertEquals(workspace.entityAt(0).id, bound.projectId)
        assertEquals(OBJECTIVE_READY, bound.state)
        assertEquals(objective.outcome, bound.outcome)
        assertEquals(objective.constraints, bound.constraints)
        assertEquals(objective.sourceMessageHash, bound.sourceMessageHash)
        assertEquals("ORCHARD_PROJECTION", bound.actor)
        assertEquals(0, service.projectWorkspaceActivity(workspace))
        assertEquals(com.orchard.backend.workspace.ProjectArchiveStatus.ARCHIVED, workspace.archiveProject(requireNotNull(bound.projectId)).status)
        assertEquals(1, service.projectWorkspaceActivity(workspace))
        val archivedObjective = requireNotNull(service.projection(conversationId)).objectives.single()
        assertEquals(OBJECTIVE_CANCELLED, archivedObjective.state)
        assertEquals(objective.sourceMessageHash, archivedObjective.sourceMessageHash)
        assertEquals(0, service.projectWorkspaceActivity(workspace))
    }

    @Test
    fun `dispatch revalidates dependencies and paused objectives gate correlated runs`() = runBlocking {
        val store = TransientConversationStore()
        val executions = AtomicInteger()
        val capability = testCapability("RUN_TEST", mutation = true) {
            executions.incrementAndGet()
            ConversationCapabilityResult(true, "Run correlated.", "WORKFLOW_RUN", "42", HASH)
        }
        val service = service(
            store,
            QueueInterpreter(objectiveTurn("Dependency"), objectiveTurn("Dependent"), commandTurn("RUN_TEST")),
            capability,
        )
        val conversationId = requireNotNull(service.create(CreateConversationRequest("Dispatch controls")).projection)
            .conversation.conversationId
        service.submitMessage(conversationId, SubmitConversationMessageRequest("client-dependency-0001", 1, "Dependency"))
        service.submitMessage(conversationId, SubmitConversationMessageRequest("client-dependent-0001", 3, "Dependent"))
        val proposed = requireNotNull(service.projection(conversationId))
        proposed.objectives.forEach { objective ->
            val source = proposed.messages.single { it.messageId == objective.sourceMessageId }
            assertEquals(ConversationOperationStatus.RECORDED, service.controlObjective(
                objective.objectiveId,
                ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_ADMIT, source.messageId, source.hash),
            ).status)
        }
        val dependency = proposed.objectives[0]
        val dependent = proposed.objectives[1]
        val dependentSource = proposed.messages.single { it.messageId == dependent.sourceMessageId }
        assertEquals(ConversationOperationStatus.RECORDED, service.controlObjective(
            dependent.objectiveId,
            ControlConversationObjectiveRequest(
                OBJECTIVE_CONTROL_SET_DEPENDENCIES,
                dependentSource.messageId,
                dependentSource.hash,
                dependencyObjectiveIds = listOf(dependency.objectiveId),
            ),
        ).status)
        assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, service.submitMessage(
            conversationId,
            SubmitConversationMessageRequest("client-dependent-run-0001", 5, "Run dependent", dependent.objectiveId),
        ).status)
        val command = requireNotNull(service.projection(conversationId)).commands.single().proposal
        assertEquals(ConversationOperationStatus.REJECTED, service.admitCommand(
            command.commandId,
            AdmitConversationCommandRequest(command.hash),
        ).status)
        assertEquals(0, executions.get())

        val dependencySource = proposed.messages.single { it.messageId == dependency.sourceMessageId }
        assertEquals(ConversationOperationStatus.RECORDED, service.controlObjective(
            dependency.objectiveId,
            ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_COMPLETE, dependencySource.messageId, dependencySource.hash),
        ).status)
        assertEquals(ConversationOperationStatus.RECORDED, service.admitCommand(
            command.commandId,
            AdmitConversationCommandRequest(command.hash),
        ).status)
        assertEquals(listOf(42L, 99L), service.dispatchableRunIds(listOf(42L, 99L)))
        assertEquals(ConversationOperationStatus.RECORDED, service.controlObjective(
            dependent.objectiveId,
            ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_PAUSE, dependentSource.messageId, dependentSource.hash),
        ).status)
        assertEquals(listOf(99L), service.dispatchableRunIds(listOf(42L, 99L)))
    }

    @Test
    fun `company authority projects audit acceptance and terminal promotion exactly once`() {
        val store = TransientConversationStore()
        val conversation = newConversation(Conversation(1, "Company projection", "HUMAN", NOW, ""))
        val message = newConversationMessage(ConversationMessage(
            1, 1, 1, "client-company-0001", MESSAGE_ROLE_USER, "Deliver the change.",
            actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        val objective = newConversationObjective(ConversationObjectiveRevision(
            1, 1, 1, 1, "Delivery", "Promote one revision.", state = OBJECTIVE_ACTIVE,
            sourceMessageId = message.messageId, sourceMessageHash = message.hash,
            actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        val command = newConversationCommand(ConversationCommandProposal(
            1, 1, objective.objectiveId, message.messageId, message.hash, "START_WORKFLOW", "{\"workItemId\":4}",
            true, NOW, "",
        ))
        store.appendConversation(conversation)
        store.appendMessage(message)
        store.appendObjective(objective)
        store.appendCommand(command)
        store.appendAdmission(newConversationAdmission(ConversationCommandAdmission(1, 1, command.hash, "HUMAN", NOW, "")))
        store.appendExecution(newConversationExecution(ConversationCommandExecution(
            1, 1, command.hash, COMMAND_CORRELATED, "WORKFLOW_RUN", "42", HASH, recordedAt = NOW, hash = "",
        )))
        val service = service(store, QueueInterpreter())
        val audit = AuditJudgment(
            1, 1, 42, 1, ROLE_ARCHITECTURE_AUDITOR, GIT_HASH, HASH, HASH, HASH,
            emptyList(), AUDIT_CONFORMING, "Conforming.", NOW, HASH,
        )
        val acceptance = CompanyAcceptance(2, 1, 42, GIT_HASH, HASH, HASH, listOf(1), "ORCHARD", NOW, HASH)
        val promotion = LocalPromotion(3, 1, 42, 2, GIT_HASH, GIT_HASH, GIT_HASH, NOW, HASH)
        val project = CompanyProjectView(
            1, "OBSERVATION", "HEALTHY", audits = listOf(audit), acceptances = listOf(acceptance), promotions = listOf(promotion),
        )

        assertEquals(4, service.projectCompanyActivity(listOf(project)))
        val projection = requireNotNull(service.projection(1))
        assertEquals(OBJECTIVE_COMPLETED, projection.objectives.single().state)
        assertEquals(listOf("COMPANY_AUDIT", "COMPANY_ACCEPTANCE", "LOCAL_PROMOTION"), projection.activities.map { it.authorityType })
        assertEquals(0, service.projectCompanyActivity(listOf(project)))
    }

    @Test
    fun `candidate review and correction activities project once into their correlated conversation`() {
        val store = TransientConversationStore()
        val conversation = newConversation(Conversation(1, "Candidate review", "HUMAN", NOW, ""))
        val message = newConversationMessage(ConversationMessage(
            1, 1, 1, "client-candidate-0001", MESSAGE_ROLE_USER, "Deliver the change.", actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        val objective = newConversationObjective(ConversationObjectiveRevision(
            1, 1, 1, 1, "Delivery", "Review one candidate.", state = OBJECTIVE_ACTIVE,
            sourceMessageId = message.messageId, sourceMessageHash = message.hash, actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        val command = newConversationCommand(ConversationCommandProposal(
            1, 1, objective.objectiveId, message.messageId, message.hash, "START_WORKFLOW", "{\"workItemId\":4}", true, NOW, "",
        ))
        store.appendConversation(conversation)
        store.appendMessage(message)
        store.appendObjective(objective)
        store.appendCommand(command)
        store.appendAdmission(newConversationAdmission(ConversationCommandAdmission(1, 1, command.hash, "HUMAN", NOW, "")))
        store.appendExecution(newConversationExecution(ConversationCommandExecution(
            1, 1, command.hash, COMMAND_CORRELATED, "WORKFLOW_RUN", "42", HASH, recordedAt = NOW, hash = "",
        )))
        val pullRequestDraft = CandidatePullRequest(
            1, runId = 42, workPackageId = 3, workPackageHash = "a".repeat(64), baseRevision = "b".repeat(40),
            candidateRevision = "c".repeat(40), changedPaths = listOf("src/Main.kt"), implementationClaims = listOf("The change works."),
            checks = listOf("./gradlew test"), evidence = listOf(CandidatePullRequestEvidence("TEST", "./gradlew test", true, HASH, "Passed.")),
            deviations = emptyList(), createdAt = NOW, hash = "",
        )
        val pullRequest = pullRequestDraft.copy(hash = candidatePullRequestHash(pullRequestDraft))
        val finding = CandidatePullRequestReviewFinding(
            "Accepted behavior", "The candidate needs a repair.", "BLOCKER", REVIEW_CORRECTION_CANDIDATE_REPAIR, listOf(HASH),
        )
        val review = newCandidatePullRequestReview(1, pullRequest, CANDIDATE_REVIEW_INTENT, "intent-reviewer", listOf(finding))
        val correction = newCandidatePullRequestCorrection(1, review, pullRequest, REVIEW_CORRECTION_CANDIDATE_REPAIR, listOf(finding))
        val service = service(store, QueueInterpreter())

        assertEquals(2, service.projectCandidatePullRequestActivity(listOf(pullRequest), listOf(review), listOf(correction)))
        val activities = requireNotNull(service.projection(conversation.conversationId)).activities
        assertEquals(listOf("CANDIDATE_PR_REVIEW", "CANDIDATE_PR_CORRECTION"), activities.map { it.authorityType })
        assertEquals(listOf(review.hash, correction.hash), activities.map { it.authorityHash })
        assertEquals(0, service.projectCandidatePullRequestActivity(listOf(pullRequest), listOf(review), listOf(correction)))
        assertEquals(2, requireNotNull(service.projection(conversation.conversationId)).activities.size)
    }

    private fun service(
        store: ConversationStore,
        interpreter: ConversationInterpreter,
        vararg capabilities: ConversationCapability,
    ) = ConversationConductorService(
        store,
        interpreter,
        ConversationCapabilityRegistry(capabilities.toList()),
        now = { NOW },
    )

    private fun testCapability(
        id: String,
        mutation: Boolean,
        allowedObjectiveStates: Set<String> = setOf(OBJECTIVE_READY, OBJECTIVE_ACTIVE),
        execute: suspend () -> ConversationCapabilityResult,
    ) = object : ConversationCapability {
        override val descriptor = ConversationCapabilityDescriptor(
            id,
            "Test capability",
            mutation,
            "{}",
            allowedObjectiveStates,
            "TestService",
            if (mutation) "EXACT_COMMAND_HASH" else "NONE",
            "TEST_AUTHORITY",
            "TEST_KEY",
        )

        override suspend fun execute(
            payloadJson: String,
            objective: ConversationObjectiveRevision?,
            command: ConversationCommandProposal,
        ): ConversationCapabilityResult = execute()
    }

    private fun objectiveTurn(title: String) = ConversationInterpretation(
        SPEECH_PROPOSE_OBJECTIVE,
        "$title awaits admission.",
        ObjectiveCandidate(title = title, outcome = "Complete $title"),
    )

    private fun commandTurn(capabilityId: String) = ConversationInterpretation(
        SPEECH_PROPOSE_DOMAIN_ACTION,
        "The command awaits admission.",
        capabilityId = capabilityId,
        payloadJson = "{}",
    )

    private class QueueInterpreter(vararg turns: ConversationInterpretation) : ConversationInterpreter {
        private val pending = ArrayDeque(turns.toList())
        val calls = AtomicInteger()
        val contexts = mutableListOf<ConversationContextManifest>()

        override suspend fun interpret(
            context: ConversationContextManifest,
            message: ConversationMessage,
        ): InterpretedConversationTurn {
            calls.incrementAndGet()
            contexts += context
            return InterpretedConversationTurn(pending.removeFirst())
        }
    }

    private companion object {
        const val NOW = "2026-06-21T00:00:00Z"
        const val HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val GIT_HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}