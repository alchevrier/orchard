package com.orchard.backend.pilot

import com.orchard.backend.agent.CODING_ATTEMPT_BLOCKED
import com.orchard.backend.agent.CODING_ATTEMPT_RETRY_AUTHORIZED
import com.orchard.backend.agent.CODING_PROVIDER_FORMAT_DIAGNOSTIC
import com.orchard.backend.agent.CodingWorkerAttempt
import com.orchard.backend.analysis.ANALYSIS_ATTEMPT_BLOCKED
import com.orchard.backend.analysis.ANALYSIS_ATTEMPT_RUNNING
import com.orchard.backend.analysis.AnalysisExecutionProvenance
import com.orchard.backend.analysis.RepositoryAnalysisAttempt
import com.orchard.backend.analysis.RepositoryAnalysisPlanContent
import com.orchard.backend.analysis.RepositoryAnalysisTickStatus
import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.conversation.CAPABILITY_CREATE_WORK_ITEM
import com.orchard.backend.conversation.ConversationApiResponse
import com.orchard.backend.conversation.ConversationConductorService
import com.orchard.backend.conversation.ConversationInterpretation
import com.orchard.backend.conversation.ConversationInterpreter
import com.orchard.backend.conversation.ConversationObjectiveRevision
import com.orchard.backend.conversation.CreateWorkItemCapabilityPayload
import com.orchard.backend.conversation.InterpretedConversationTurn
import com.orchard.backend.conversation.MESSAGE_INTENT_OBJECTIVE_REFINEMENT
import com.orchard.backend.conversation.ObjectiveCandidate
import com.orchard.backend.conversation.OBJECTIVE_ACTIVE
import com.orchard.backend.conversation.OBJECTIVE_AWAITING_ADMISSION
import com.orchard.backend.conversation.OBJECTIVE_READY
import com.orchard.backend.conversation.SPEECH_PROPOSE_DOMAIN_ACTION
import com.orchard.backend.conversation.SPEECH_REVISE_OBJECTIVE
import com.orchard.backend.conversation.TransientConversationStore
import com.orchard.backend.conversation.defaultConversationCapabilities
import com.orchard.backend.config.OrchardOperationMode
import com.orchard.backend.resource.MachineCapacitySnapshot
import com.orchard.backend.resource.MachineResourceConfiguration
import com.orchard.backend.resource.MachineUsagePolicy
import com.orchard.backend.vector.DefaultModelExecutionProfiles
import com.orchard.backend.vector.MODEL_INPUT_FORMAT_GPT_OSS_HARMONY
import com.orchard.backend.vector.ModelBindingProfile
import com.orchard.backend.vector.ModelProfileConfiguration
import com.orchard.backend.vector.ModelProfileOverride
import com.orchard.backend.vector.ModelProviderAuditEvent
import com.orchard.backend.vector.PROVIDER_LOCALITY_LOCAL
import com.orchard.backend.workspace.ContextManifest
import com.orchard.backend.workspace.DispatchWorkspaceReservation
import com.orchard.backend.workspace.ENTITY_PROJECT
import com.orchard.backend.workspace.ENTITY_TASK
import com.orchard.backend.workspace.EvidenceContract
import com.orchard.backend.workspace.EvidenceRequirement
import com.orchard.backend.workspace.MESSAGE_READY
import com.orchard.backend.workspace.RepositoryHead
import com.orchard.backend.workspace.ResolvedWorkflow
import com.orchard.backend.workspace.RUN_STATE_CONTEXT_READY
import com.orchard.backend.workspace.WorkflowRunView
import com.orchard.backend.workspace.WorkspaceSnapshot
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspaceApi
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class PilotServiceTest {
    @Test
    fun `provider format block requires compatible binding selection and explicit retry before coding`() {
        val run = run()
        val plan = RepositoryExecutionPlan(
            3, run.runId, 1, run.context.projectId, run.context.repository.commitHash,
            RepositoryAnalysisPlanContent(
                "UNIMPLEMENTED", "Implement owner", emptyList(), emptyList(), emptyList(), emptyList(),
                operations = emptyList(), verificationCommands = emptyList(),
            ),
            AnalysisExecutionProvenance("analysis", "c".repeat(64), "d".repeat(64), "e".repeat(64), "f".repeat(64), 1),
            hash = "1".repeat(64),
        )
        val profile = DefaultModelExecutionProfiles.boundedCodingPatch.copy(inputBudgetTokens = 16_000, outputBudgetTokens = 4_000)
        val automatic = ModelBindingProfile(
            "ollama:qwen", "ollama", "qwen", 32_000, profile.requiredCapabilities,
            mapOf("locality" to PROVIDER_LOCALITY_LOCAL, "protocol" to "OLLAMA_NATIVE"),
        )
        val verified = automatic.copy(
            bindingId = "ollama:gpt-oss", model = "gpt-oss:120b",
            configuration = automatic.configuration + mapOf(
                "input.format" to MODEL_INPUT_FORMAT_GPT_OSS_HARMONY, "input.format.date" to "2026-11-26",
            ),
        )
        fun settings(binding: ModelBindingProfile) =
            ModelProfileOverride(profile.id, profile.inputBudgetTokens, profile.outputBudgetTokens, binding.bindingId)

        val blocked = CodingWorkerAttempt(
            4, run.runId, plan.planId, plan.hash, CODING_ATTEMPT_BLOCKED, "PLAN_BLOCKED", CODING_PROVIDER_FORMAT_DIAGNOSTIC,
        )
        fun status(selected: ModelBindingProfile, attempt: CodingWorkerAttempt = blocked, running: Boolean = false) = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run)),
            analysisAttempts = emptyList(), analysisPlans = listOf(plan), providerEvents = emptyList(), resources = null,
            objectives = emptyList(), now = Instant.parse("2026-11-26T00:00:00Z"),
            codingAttempts = listOf(attempt), codingRunning = { it == run.runId && running },
            codingProfile = {
                ModelProfileConfiguration(profile, profile, settings(selected), listOf(automatic, verified), listOf(automatic.bindingId, verified.bindingId))
            },
        )

        val formatBlock = status(automatic)
        assertEquals("BLOCKED", formatBlock.state)
        assertEquals(CODING_PROVIDER_FORMAT_DIAGNOSTIC, formatBlock.currentOperation?.diagnostic)
        val select = formatBlock.authorizedActions.single()
        assertEquals("PUT", select.method)
        assertEquals("/api/model-profiles/${profile.id}", select.path)
        assertEquals(settings(verified), Json.decodeFromString<ModelProfileOverride>(select.requestBody.toString()))
        assertEquals("/api/coding-worker/runs/7/tick", formatBlock.disallowedActions.single().path)

        val authorize = status(verified).authorizedActions.single()
        assertEquals("/api/coding-worker/runs/7/retry", authorize.path)
        assertEquals("HUMAN_AUTHORITY", authorize.costClass)
        val authorized = blocked.copy(attemptId = 5, state = CODING_ATTEMPT_RETRY_AUTHORIZED, diagnostic = "One successor authorized.")
        val retry = status(verified, authorized).authorizedActions.single()
        assertEquals("/api/coding-worker/runs/7/tick", retry.path)
        assertEquals("MODEL_DELIVERY", retry.costClass)
        assertEquals("RUNNING", status(verified, authorized, running = true).state)
        assertEquals("inspect-provider-progress", status(verified, authorized, running = true).authorizedActions.single().id)
        assertEquals("run-coding-worker", status(automatic, blocked.copy(executionPlanHash = "2".repeat(64))).authorizedActions.single().id)
    }

    @Test
    fun `pilot initial analysis dispatch targets the selected run`() {
        val status = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run())),
            analysisAttempts = emptyList(), analysisPlans = emptyList(), providerEvents = emptyList(), resources = null, objectives = emptyList(),
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )
        val action = status.authorizedActions.single()
        assertEquals("run-repository-analysis", action.id)
        assertEquals("/api/repository-analysis/runs/7/tick", action.path)
        assertEquals("MODEL_DELIVERY", action.costClass)
    }

    @Test
    fun `project scope selects a new objective without exposing another project's blocked run`() {
        val blocked = runningAttempt().copy(state = ANALYSIS_ATTEMPT_BLOCKED, diagnostic = "The old run needs review.")
        val fresh = ConversationObjectiveRevision(
            objectiveId = 8, revision = 1, conversationId = 3, projectId = 6, title = "Fresh setup",
            outcome = "Set up a new project from a description.", priority = 10, state = OBJECTIVE_READY,
            sourceMessageId = 11, sourceMessageHash = "d".repeat(64), actor = "HUMAN",
            createdAt = "2026-09-16T00:00:02Z", hash = "e".repeat(64),
        )
        fun status(projectId: Int? = null) = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run())),
            analysisAttempts = listOf(blocked), analysisPlans = emptyList(), providerEvents = emptyList(), resources = null,
            objectives = listOf(fresh), now = Instant.parse("2026-09-16T00:00:11Z"),
            projectScopeId = projectId,
        )
        assertEquals(blocked.runId, status().currentRun?.runId)
        val scoped = status(fresh.projectId)
        assertEquals(fresh.objectiveId, scoped.activeObjective?.objectiveId)
        assertNull(scoped.currentRun)
        assertNull(scoped.currentOperation)
        assertTrue(scoped.authorizedActions.isEmpty())
        assertTrue(scoped.disallowedActions.isEmpty())
        assertEquals(blocked.attemptId, status(2).currentOperation?.attemptId)
        assertNull(status(9).activeObjective)
    }

    @Test
    fun `conversational refinement supersedes approval while preserving the intake and its later admissions`() =
        testApplication {
            val workspace = WorkspaceStore()
            val conductor = intakeConductor(workspace, ENTITY_PROJECT)
            val pilot = PilotService(workspace, conversationConductor = conductor, operationMode = OrchardOperationMode.PILOTED)
            application { workspaceApi(workspace, conversationConductor = conductor, pilotService = pilot) }
            val client = client
            suspend fun status(conversationId: Long? = null): PilotStatus {
                val response = client.get("/api/pilot/intake" + (conversationId?.let { "?conversationId=$it" } ?: ""))
                assertEquals(HttpStatusCode.OK, response.status)
                return Json.decodeFromString<PilotStatus>(response.bodyAsText()).also {
                    assertEquals(conversationId, it.conversationScopeId)
                    assertNull(it.currentRun)
                }
            }
            suspend fun perform(
                action: PilotAction,
                expectedStatus: HttpStatusCode,
                vararg fields: Pair<String, JsonPrimitive>,
            ): ConversationApiResponse {
                assertEquals("POST", action.method)
                val response = client.post(action.path) {
                    contentType(ContentType.Application.Json)
                    setBody(JsonObject(action.requestBody + fields.toMap()).toString())
                }
                assertEquals(expectedStatus, response.status, response.bodyAsText())
                return Json.decodeFromString(response.bodyAsText())
            }

            val open = status().authorizedActions.single()
            assertEquals(listOf("title"), open.requiredInputs)
            val opened = perform(open, HttpStatusCode.Created, "title" to JsonPrimitive("New local service"))
            val conversationId = requireNotNull(opened.projection).conversation.conversationId
            assertEquals(HttpStatusCode.NotFound, client.get("/api/pilot/intake?conversationId=${conversationId + 1}").status)
            assertEquals(HttpStatusCode.BadRequest, client.get("/api/pilot/intake?conversationId=1&conversationId=2").status)

            val proposeObjective = status(conversationId).authorizedActions.single()
            assertEquals(listOf("content"), proposeObjective.requiredInputs)
            assertEquals("DETERMINISTIC", proposeObjective.costClass)
            val description = "Deliver a new service and verify persisted content with tests."
            val proposed = perform(proposeObjective, HttpStatusCode.Conflict, "content" to JsonPrimitive(description))
            val objective = requireNotNull(proposed.projection).objectives.single()
            assertEquals(OBJECTIVE_AWAITING_ADMISSION, objective.state)
            assertEquals(description, objective.outcome)
            assertEquals(0, workspace.entityCount)

            suspend fun action(id: String) = status(conversationId).authorizedActions.single { it.id == id }
            val analyze = status(conversationId).authorizedActions.first()
            assertEquals("analyze-intake-requirements", analyze.id)
            assertEquals("MODEL_CONVERSATION", analyze.costClass)
            val analyzed = perform(analyze, HttpStatusCode.OK)
            assertEquals(objective, analyzed.projection?.objectives?.single())
            assertTrue(status(conversationId).authorizedActions.none { it.id == analyze.id })
            val originalAdmission = action("admit-intake-objective")
            val refine = action("refine-intake-objective")
            assertEquals(listOf("content"), refine.requiredInputs)
            assertTrue(refine.costClass.startsWith("MODEL"))
            val feedback = "Use Liquibase and return 404 for a missing ID."
            val wrongBasis = perform(refine, HttpStatusCode.UnprocessableEntity,
                "expectedObjectiveHash" to JsonPrimitive("0".repeat(64)), "content" to JsonPrimitive(feedback))
            assertEquals(analyzed.projection, wrongBasis.projection)

            val invalid = perform(refine, HttpStatusCode.UnprocessableEntity, "content" to JsonPrimitive("Create the project instead."))
            assertEquals(objective, requireNotNull(invalid.projection).objectives.single())
            assertTrue(invalid.projection.commands.isEmpty())
            val result = perform(action("refine-intake-objective"), HttpStatusCode.Conflict, "content" to JsonPrimitive(feedback))
            val projection = requireNotNull(result.projection)
            val revised = projection.objectives.single()
            assertEquals(objective.objectiveId, revised.objectiveId)
            assertEquals(objective.revision + 1, revised.revision)
            assertEquals(objective.hash, revised.previousHash)
            assertEquals(objective.priority, revised.priority)
            assertEquals(OBJECTIVE_AWAITING_ADMISSION, revised.state)
            assertNull(revised.projectId)
            assertEquals(description, revised.outcome)
            assertEquals(listOf(feedback), revised.constraints)
            assertEquals(feedback, projection.messages.single { it.messageId == revised.sourceMessageId }.content)
            assertTrue(projection.commands.isEmpty())
            assertEquals(0, workspace.entityCount)

            val stale = perform(originalAdmission, HttpStatusCode.UnprocessableEntity)
            assertEquals("Objective revision has changed.", stale.diagnostic)
            val admitObjective = action("admit-intake-objective")
            assertEquals("HUMAN_AUTHORITY", admitObjective.costClass)
            perform(admitObjective, HttpStatusCode.UnprocessableEntity,
                "sourceMessageId" to JsonPrimitive(objective.sourceMessageId), "sourceMessageHash" to JsonPrimitive(objective.sourceMessageHash))
            perform(admitObjective, HttpStatusCode.OK)
            val proposeProject = status(conversationId).authorizedActions.single()
            assertEquals("DETERMINISTIC", proposeProject.costClass)
            perform(proposeProject, HttpStatusCode.UnprocessableEntity, "expectedObjectiveHash" to JsonPrimitive(objective.hash))
            val prepared = perform(proposeProject, HttpStatusCode.Conflict)
            val command = requireNotNull(prepared.projection).commands.single().proposal
            val payload = Json.decodeFromString<CreateWorkItemCapabilityPayload>(command.payloadJson)
            assertEquals("$description\n$feedback", payload.content)
            assertEquals(ENTITY_PROJECT, payload.entityTypeId)
            assertEquals(0, workspace.entityCount)

            val admitProject = status(conversationId).authorizedActions.single { it.id == "admit-intake-project" }
            assertEquals("HUMAN_AUTHORITY", admitProject.costClass)
            perform(admitProject, HttpStatusCode.UnprocessableEntity, "commandHash" to JsonPrimitive("0".repeat(64)))
            assertEquals(0, workspace.entityCount)
            perform(admitProject, HttpStatusCode.OK)
            assertEquals("RUNNING", status(conversationId).state)
            assertTrue(status(conversationId).authorizedActions.isEmpty())
            assertEquals(1, conductor.projectWorkspaceActivity(workspace))
            val completed = status(conversationId)
            assertEquals("COMPLETE", completed.state)
            assertEquals(workspace.entityAt(0).id, completed.activeObjective?.projectId)
            assertTrue(completed.authorizedActions.isEmpty())
            assertTrue(workspace.snapshot(MESSAGE_READY).repositories.isEmpty())
            assertTrue(workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
        }

    @Test
    fun `intake preserves the request without inference then checks refinement against the original`() = testApplication {
        val workspace = WorkspaceStore()
        val store = TransientConversationStore()
        val interpreter = ConversationInterpreter { context, message ->
            assertTrue(context.capabilities.isEmpty())
            val assignment = assertNotNull(context.intakeAssignment)
            assertEquals(listOf(3), assignment.openIndexes)
            InterpretedConversationTurn(ConversationInterpretation(SPEECH_REVISE_OBJECTIVE, "Review.",
                objective = ObjectiveCandidate(title = context.objectives.single().title, outcome = "Export events.",
                    constraints = listOf("Run tests.", message.content))))
        }
        fun conductor() = ConversationConductorService(store, interpreter, defaultConversationCapabilities(workspace))
        val service = conductor()
        val id = requireNotNull(service.create(com.orchard.backend.conversation.CreateConversationRequest("Export")).projection)
            .conversation.conversationId
        fun status() = assertNotNull(PilotService(workspace, conversationConductor = conductor(),
            operationMode = OrchardOperationMode.PILOTED).intakeStatus(id))
        suspend fun submit(action: PilotAction, content: String): ConversationApiResponse {
            val request = Json.decodeFromJsonElement(com.orchard.backend.conversation.SubmitConversationMessageRequest.serializer(),
                JsonObject(action.requestBody + ("content" to JsonPrimitive(content))))
            return service.submitMessage(id, request).toApiResponse()
        }
        val proposed = submit(status().authorizedActions.single(), "Export events. Preserve timestamps.\nRun tests.")
        val projection = assertNotNull(proposed.projection)
        val review = assertNotNull(projection.intakeReview)
        assertTrue(review.openIndexes.isEmpty())
        val plan = assertNotNull(projection.intakePlan)
        assertEquals(listOf(0, 1, 2), plan.verification.openIndexes)
        assertEquals(listOf(2, 3, 4, 5), plan.next?.suspendedOrders)
        assertFalse(plan.proposalReady)
        assertEquals(review, conductor().projection(id, projection.lastEventId)?.intakeReview)
        assertEquals(OBJECTIVE_AWAITING_ADMISSION, projection.objectives.single().state)
        val actions = status().authorizedActions
        assertEquals("HUMAN_AUTHORITY", actions.single { it.id == "admit-intake-objective" }.costClass)
        val revised = submit(actions.single { it.id == "refine-intake-objective" }, "Keep the timezone.")
        val updated = assertNotNull(revised.projection)
        assertEquals(listOf(1), assertNotNull(updated.intakeReview).openIndexes)
        assertEquals("Preserve timestamps.", updated.intakeReview?.next?.requirement?.purpose)
        assertTrue("Preserve timestamps." in assertNotNull(status().currentOperation).diagnostic)
        assertEquals(OBJECTIVE_AWAITING_ADMISSION, updated.objectives.single().state)
        assertTrue(updated.commands.isEmpty())
        assertEquals(0, workspace.entityCount)
    }

    @Test
    fun `intake cannot admit a nonproject proposal or retry it after rejection`() = testApplication {
        val workspace = WorkspaceStore()
        val conductor = intakeConductor(workspace, ENTITY_TASK)
        val pilot = PilotService(workspace, conversationConductor = conductor, operationMode = OrchardOperationMode.PILOTED)
        application { workspaceApi(workspace, conversationConductor = conductor, pilotService = pilot) }
        val opened = requireNotNull(conductor.create(com.orchard.backend.conversation.CreateConversationRequest("Local service")).projection)
        val conversationId = opened.conversation.conversationId
        suspend fun action(id: String? = null) = Json.decodeFromString<PilotStatus>(
            client.get("/api/pilot/intake?conversationId=$conversationId").bodyAsText(),
        ).authorizedActions.single { id == null || it.id == id }
        suspend fun perform(action: PilotAction, extra: JsonObject = JsonObject(emptyMap())) =
            client.post(action.path) {
                contentType(ContentType.Application.Json)
                setBody(JsonObject(action.requestBody + extra).toString())
            }.status

        assertEquals(HttpStatusCode.Conflict, perform(action(), JsonObject(mapOf("content" to JsonPrimitive("New service")))))
        assertEquals(HttpStatusCode.OK, perform(action("admit-intake-objective")))
        assertEquals(HttpStatusCode.Conflict, perform(action(), JsonObject(mapOf("intent" to JsonPrimitive("ADVISORY")))))
        val reject = action()
        assertEquals("reject-intake-project", reject.id)
        assertEquals(HttpStatusCode.OK, perform(reject))
        val blocked = Json.decodeFromString<PilotStatus>(client.get("/api/pilot/intake?conversationId=$conversationId").bodyAsText())
        assertEquals("BLOCKED", blocked.state)
        assertTrue(blocked.authorizedActions.isEmpty())
        assertEquals(0, workspace.entityCount)
        val autonomous = PilotService(workspace, conversationConductor = conductor)
        assertTrue(assertNotNull(autonomous.intakeStatus(null)).authorizedActions.isEmpty())
    }

    private fun intakeConductor(workspace: WorkspaceStore, entityType: Int) = ConversationConductorService(
        TransientConversationStore(),
        ConversationInterpreter { context, message ->
            if (context.requirementPassages.isNotEmpty()) {
                return@ConversationInterpreter InterpretedConversationTurn(
                    ConversationInterpretation("DISCUSS", "Candidate"),
                    requirementClauses = listOf(com.orchard.backend.conversation.RequirementClause(
                        0, context.requirementPassages.single().text, com.orchard.backend.conversation.RequirementRole.OUTCOME,
                        concepts = emptyList(), actions = emptyList(), models = emptyList(),
                    )),
                )
            }
            InterpretedConversationTurn(
                when {
                    message.objectiveId == null -> error("Opening intake cannot require a model")
                    message.intent == MESSAGE_INTENT_OBJECTIVE_REFINEMENT && message.content != "Create the project instead." -> {
                        val prior = context.objectives.single()
                        assertEquals(prior.outcome, context.recentMessages.single().content)
                        assertTrue(context.capabilities.isEmpty())
                        ConversationInterpretation(SPEECH_REVISE_OBJECTIVE, "Review the refined objective.",
                            objective = ObjectiveCandidate(title = prior.title, outcome = prior.outcome, constraints = listOf(message.content)))
                    }
                    else -> ConversationInterpretation(SPEECH_PROPOSE_DOMAIN_ACTION, "Review the command.",
                        capabilityId = CAPABILITY_CREATE_WORK_ITEM, payloadJson = Json.encodeToString(
                            CreateWorkItemCapabilityPayload(entityTypeId = entityType, title = "Local service", content = "New product"),
                        ))
                },
            )
        },
        defaultConversationCapabilities(workspace),
        now = { "2026-09-16T00:00:00Z" },
    )

    @Test
    fun `pilot refreshes missing intelligence for admitted coordinates before requesting another successor`() {
        val admitted = run().copy(context = run().context.copy(
            repositoryCoordinateAdmission = com.orchard.backend.workspace.RepositoryCoordinateAdmissionEvidence(
                status = com.orchard.backend.workspace.RepositoryCoordinateAdmissionStatus.READY,
                repositoryId = 2,
                repositoryRevision = "a".repeat(40),
                extractorVersion = 2,
                policyVersion = 1,
                resolutions = emptyList(),
            ),
        ))
        fun status(hasIntelligence: Boolean) = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(admitted)),
            analysisAttempts = emptyList(), analysisPlans = emptyList(), providerEvents = emptyList(), resources = null, objectives = emptyList(),
            intelligenceReady = { hasIntelligence }, coordinatesReady = { false },
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )
        val refresh = status(false).authorizedActions.single()
        assertEquals("ensure-repository-intelligence", refresh.id)
        assertEquals("/api/repository-intelligence/runs/7/ensure", refresh.path)
        assertEquals("DETERMINISTIC", refresh.costClass)
        assertEquals("prepare-coordinate-successor", status(true).authorizedActions.single().id)
    }

    @Test
    fun `pilot clarifies unchanged repair failure and retries only with new capability basis`() {
        val definition = com.orchard.backend.workspace.WorkDefinitionSubmission(
            "Update owner", "Old behavior", "New behavior", listOf("Owner"), listOf("Unrelated code"), emptyList(), emptyList(),
        )
        val proposal = com.orchard.backend.workspace.newDefinitionProposal(
            1, 8, 1, null, "HUMAN",
            com.orchard.backend.workspace.DefinitionProposalContent(
                definition,
                coordinateRepairDiagnostic = "Owner is ambiguous; clarify exact scope.",
                successorOfRunId = 7,
                coordinateRepairRevision = "a".repeat(40),
                coordinateRepairVersion = 1,
            ), null,
        )
        fun status(currentBasis: Boolean, hasIntelligence: Boolean = true) = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run()), definitionProposals = listOf(
                com.orchard.backend.workspace.DefinitionProposalView(proposal, emptyList()),
            )),
            analysisAttempts = emptyList(), analysisPlans = emptyList(), providerEvents = emptyList(), resources = null, objectives = emptyList(),
            intelligenceReady = { hasIntelligence }, coordinatesReady = { false }, repairBasisCurrent = { currentBasis },
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )
        val clarification = status(true).authorizedActions.single()
        assertEquals("clarify-coordinate-successor", clarification.id)
        assertEquals("HUMAN_AUTHORITY", clarification.costClass)
        assertEquals("/api/definition-proposals/1/feedback", clarification.path)
        assertEquals(proposal.content.coordinateRepairDiagnostic, clarification.reason)
        assertEquals(clarification, status(true, hasIntelligence = false).authorizedActions.single())
        val upgraded = status(false).authorizedActions.single()
        assertEquals("prepare-coordinate-successor", upgraded.id)
        assertEquals("DETERMINISTIC", upgraded.costClass)
        assertEquals("/api/workflow-runs/7/coordinate-successor", upgraded.path)
        assertEquals(upgraded, status(false, hasIntelligence = false).authorizedActions.single())
    }

    @Test
    fun `pilot status explains running analysis from deterministic projections`() {
        val revision = "a".repeat(40)
        val run = WorkflowRunView(
            runId = 7,
            createdAt = "2026-09-16T00:00:00Z",
            state = RUN_STATE_CONTEXT_READY,
            context = ContextManifest(
                projectId = 2,
                epicId = 3,
                storyId = 4,
                workItemId = 5,
                workItemType = ENTITY_TASK,
                title = "Implement pilot status",
                content = "Expose compact operator state.",
                workflowId = "default-delivery-task",
                workflowVersion = 4,
                repository = RepositoryHead(2, "/repo", revision, "main", "", clean = true),
                recalledEpisodes = emptyList(),
                hash = "b".repeat(64),
            ),
            workflow = ResolvedWorkflow(
                id = "default-delivery-task",
                version = 4,
                workItemType = ENTITY_TASK,
                steps = listOf("DELIVER_CHANGE"),
                evidenceContract = EvidenceContract(
                    "task-completion",
                    4,
                    listOf(
                        EvidenceRequirement("SOURCE_DIFF", "Source changed."),
                        EvidenceRequirement("TEST", "Tests passed."),
                    ),
                ),
            ),
            evidence = emptyList(),
            attempts = emptyList(),
            decisions = emptyList(),
        )
        val analysisAttempt = RepositoryAnalysisAttempt(
            attemptId = 9,
            runId = 7,
            baseRevision = revision,
            state = ANALYSIS_ATTEMPT_RUNNING,
            resultStatus = RepositoryAnalysisTickStatus.BUSY.name,
            diagnostic = "Repository analysis model execution is running.",
            promptHash = "c".repeat(64),
            recordedAt = "2026-09-16T00:00:01Z",
            executionProfileId = "broad-repository-analysis-v1",
            providerFingerprint = "d".repeat(64),
            inputTokens = 1200,
        )
        val providerEvents = listOf(
            ModelProviderAuditEvent(
                eventId = 1,
                endpointId = "local-ollama",
                bindingId = "ollama:test",
                model = "test-model",
                phase = "REQUEST_STARTED",
                elapsedMillis = 0,
                promptHash = "c".repeat(64),
                promptTokens = 1200,
                contextWindowTokens = 4096,
                maxOutputTokens = 512,
                structured = true,
                recordedAt = "2026-09-16T00:00:02Z",
            ),
            ModelProviderAuditEvent(
                eventId = 2,
                endpointId = "local-ollama",
                bindingId = "ollama:test",
                model = "test-model",
                phase = "RESPONSE_HEADERS_RECEIVED",
                elapsedMillis = 300,
                promptHash = "c".repeat(64),
                promptTokens = 1200,
                contextWindowTokens = 4096,
                maxOutputTokens = 512,
                structured = true,
                diagnostic = "HTTP 200",
                recordedAt = "2026-09-16T00:00:02.300Z",
            ),
        )
        val objective = ConversationObjectiveRevision(
            objectiveId = 3,
            revision = 2,
            conversationId = 1,
            projectId = 2,
            title = "Pilot Orchard",
            outcome = "Operate Orchard without reading implementation code.",
            priority = 90,
            state = OBJECTIVE_ACTIVE,
            sourceMessageId = 1,
            sourceMessageHash = "e".repeat(64),
            actor = "HUMAN",
            createdAt = "2026-09-16T00:00:00Z",
            hash = "f".repeat(64),
        )
        val resources = MachineResourceConfiguration(
            policy = MachineUsagePolicy(),
            capacity = MachineCapacitySnapshot(128, 64, 8, 0.1, "2026-09-16T00:00:03Z"),
            reservedMemoryBytes = 32,
            reservedCpuUnits = 4,
            activeLeases = 1,
        )

        val status = compilePilotStatus(
            WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run)),
            listOf(analysisAttempt),
            emptyList(),
            providerEvents,
            resources,
            listOf(objective),
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )

        assertEquals("RUNNING", status.state)
        assertEquals(OrchardOperationMode.AUTONOMOUS, status.operationMode)
        assertEquals(3, status.activeObjective?.objectiveId)
        assertEquals(7, status.currentRun?.runId)
        assertEquals(9, status.currentOperation?.attemptId)
        assertEquals(10_000, status.currentOperation?.elapsedMillis)
        assertEquals("RESPONSE_HEADERS_RECEIVED", status.model?.latestPhase)
        assertEquals(listOf("REQUEST_STARTED", "RESPONSE_HEADERS_RECEIVED"), status.model?.providerPhases)
        assertEquals(listOf("SOURCE_DIFF", "TEST"), status.evidence.missing)
        assertEquals("inspect-provider-progress", status.authorizedActions.single().id)
        assertEquals("repeat-repository-analysis", status.disallowedActions.single().id)
        assertEquals(1, status.resources?.activeLeases)
    }

    @Test
    fun `pilot status does not attribute unrelated provider failure to analysis attempt`() {
        val status = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run())),
            analysisAttempts = listOf(runningAttempt()),
            analysisPlans = emptyList(),
            providerEvents = listOf(
                ModelProviderAuditEvent(
                    eventId = 1,
                    endpointId = "local-ollama",
                    bindingId = "ollama:other",
                    model = "other-model",
                    phase = "REQUEST_FAILED",
                    elapsedMillis = 37,
                    promptHash = "f".repeat(64),
                    promptTokens = 500,
                    contextWindowTokens = 4096,
                    diagnostic = "Connection refused",
                ),
            ),
            resources = null,
            objectives = emptyList(),
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )

        assertEquals("broad-repository-analysis-v1", status.model?.profileId)
        assertEquals("d".repeat(64), status.model?.providerFingerprint)
        assertEquals(1200, status.model?.promptTokens)
        assertEquals(null, status.model?.latestPhase)
        assertEquals(null, status.model?.model)
        assertTrue(status.model?.providerPhases.orEmpty().isEmpty())
    }

    @Test
    fun `pilot requires repository intelligence before it authorizes analysis`() {
        val status = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run())),
            analysisAttempts = emptyList(),
            analysisPlans = emptyList(),
            providerEvents = emptyList(),
            resources = null,
            objectives = emptyList(),
            intelligenceReady = { false },
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )

        assertEquals("ensure-repository-intelligence", status.authorizedActions.single().id)
        assertEquals("/api/repository-intelligence/runs/7/ensure", status.authorizedActions.single().path)
    }

    @Test
    fun `pilot requires repository intelligence before it authorizes blocked analysis retry`() {
        val blocked = runningAttempt().copy(state = ANALYSIS_ATTEMPT_BLOCKED, diagnostic = "Prior attempt exceeded context budget.")
        val status = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run())),
            analysisAttempts = listOf(blocked),
            analysisPlans = emptyList(),
            providerEvents = emptyList(),
            resources = null,
            objectives = emptyList(),
            intelligenceReady = { false },
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )

        assertEquals("ensure-repository-intelligence", status.authorizedActions.single().id)
    }

    @Test
    fun `pilot directs an authorized analysis retry to its run scoped tick`() {
        val retryAuthorized = runningAttempt().copy(state = RepositoryAnalysisTickStatus.RETRY_AUTHORIZED.name)
        val status = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run())),
            analysisAttempts = listOf(retryAuthorized),
            analysisPlans = emptyList(),
            providerEvents = emptyList(),
            resources = null,
            objectives = emptyList(),
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )

        assertEquals("retry-repository-analysis", status.authorizedActions.single().id)
        assertEquals("/api/repository-analysis/runs/7/tick", status.authorizedActions.single().path)
    }

    @Test
    fun `pilot requires exact scope coordinates before it authorizes analysis retry`() {
        val retryAuthorized = runningAttempt().copy(state = RepositoryAnalysisTickStatus.RETRY_AUTHORIZED.name)
        val status = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(run())),
            analysisAttempts = listOf(retryAuthorized),
            analysisPlans = emptyList(),
            providerEvents = emptyList(),
            resources = null,
            objectives = emptyList(),
            intelligenceReady = { true },
            coordinatesReady = { false },
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )

        assertEquals("prepare-coordinate-successor", status.authorizedActions.single().id)
        assertEquals("DETERMINISTIC", status.authorizedActions.single().costClass)
        assertEquals("POST", status.authorizedActions.single().method)
        assertEquals("/api/workflow-runs/7/coordinate-successor", status.authorizedActions.single().path)
    }

    @Test
    fun `pilot reports pinned reservation revision when present`() {
        val reservationRevision = "b".repeat(40)
        val reservedRun = run().copy(
            context = run().context.copy(
                workspaceReservation = DispatchWorkspaceReservation(
                    mode = "RESERVED",
                    owner = "pilot",
                    path = "/repo-reservation",
                    branch = "pilot/work",
                    baseRevision = reservationRevision,
                )
            )
        )

        val status = compilePilotStatus(
            snapshot = WorkspaceSnapshot(emptyMap(), workflowRuns = listOf(reservedRun)),
            analysisAttempts = emptyList(),
            analysisPlans = emptyList(),
            providerEvents = emptyList(),
            resources = null,
            objectives = emptyList(),
            now = Instant.parse("2026-09-16T00:00:11Z"),
        )

        assertEquals(reservationRevision, status.currentRun?.repositoryRevision)
    }

    @Test
    fun `state atlas declares every transition endpoint`() {
        val atlas = PilotStateAtlas.domains

        assertTrue(atlas.size >= 13)
        assertTrue(atlas.any { it.id == "ORCHARD_OPERATION_MODE" })
        assertEquals(atlas.size, atlas.map { it.id }.distinct().size)
        atlas.forEach { domain ->
            assertTrue(domain.states.isNotEmpty(), domain.id)
            assertTrue(domain.transitions.isNotEmpty(), domain.id)
            domain.transitions.forEach { transition ->
                assertTrue(transition.to in domain.states, "${domain.id}: ${transition.to}")
                assertTrue(transition.from == null || transition.from in domain.states, "${domain.id}: ${transition.from}")
                assertTrue(transition.trigger.isNotBlank())
                assertTrue(transition.authority.isNotBlank())
                assertTrue(transition.operatorMeaning.isNotBlank())
            }
        }
    }

    @Test
    fun `pilot routes expose idle status and complete atlas without a model`() = testApplication {
        val service = PilotService(
            WorkspaceStore(),
            operationMode = OrchardOperationMode.PILOTED,
            now = { Instant.parse("2026-09-16T00:00:00Z") },
        )
        application { workspaceApi(WorkspaceStore(), pilotService = service) }

        val statusResponse = client.get("/api/pilot/status")
        val atlasResponse = client.get("/api/pilot/state-atlas")

        assertEquals(HttpStatusCode.OK, statusResponse.status)
        val status = Json.decodeFromString<PilotStatus>(statusResponse.bodyAsText())
        assertEquals("IDLE", status.state)
        assertEquals(OrchardOperationMode.PILOTED, status.operationMode)
        assertNotNull(status.atlasDomains.singleOrNull { it == "WORKFLOW_RUN" })
        assertTrue(status.authorizedActions.isEmpty())
        assertFalse(statusResponse.bodyAsText().contains("prompt content"))

        val scoped = client.get("/api/pilot/status?projectId=3")
        assertEquals(HttpStatusCode.OK, scoped.status)
        assertEquals(3, Json.decodeFromString<PilotStatus>(scoped.bodyAsText()).projectScopeId)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/pilot/status?projectId=0").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/pilot/status?projectId=3&projectId=4").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/pilot/status?trace=RAW").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/pilot/status?trace=COMPACT&trace=DECISION").status)
        assertEquals(HttpStatusCode.OK, client.get("/api/pilot/status?projectId=3&trace=DIAGNOSTIC").status)

        assertEquals(HttpStatusCode.OK, atlasResponse.status)
        val atlas = Json.decodeFromString<List<PilotStateDomain>>(atlasResponse.bodyAsText())
        assertTrue(atlas.any { it.id == "REPOSITORY_ANALYSIS_ATTEMPT" })
        assertTrue(atlas.any { it.id == "EXTERNAL_OPERATOR_ACTION" })
    }

    private fun run(): WorkflowRunView {
        val revision = "a".repeat(40)
        return WorkflowRunView(
            runId = 7,
            createdAt = "2026-09-16T00:00:00Z",
            state = RUN_STATE_CONTEXT_READY,
            context = ContextManifest(
                projectId = 2,
                epicId = 3,
                storyId = 4,
                workItemId = 5,
                workItemType = ENTITY_TASK,
                title = "Implement pilot status",
                content = "Expose compact operator state.",
                workflowId = "default-delivery-task",
                workflowVersion = 4,
                repository = RepositoryHead(2, "/repo", revision, "main", "", clean = true),
                recalledEpisodes = emptyList(),
                hash = "b".repeat(64),
            ),
            workflow = ResolvedWorkflow(
                id = "default-delivery-task",
                version = 4,
                workItemType = ENTITY_TASK,
                steps = listOf("DELIVER_CHANGE"),
                evidenceContract = EvidenceContract("task-completion", 4, emptyList()),
            ),
            evidence = emptyList(),
            attempts = emptyList(),
            decisions = emptyList(),
        )
    }

    private fun runningAttempt() = RepositoryAnalysisAttempt(
        attemptId = 9,
        runId = 7,
        baseRevision = "a".repeat(40),
        state = ANALYSIS_ATTEMPT_RUNNING,
        resultStatus = RepositoryAnalysisTickStatus.BUSY.name,
        diagnostic = "Repository analysis model execution is running.",
        promptHash = "c".repeat(64),
        recordedAt = "2026-09-16T00:00:01Z",
        executionProfileId = "broad-repository-analysis-v1",
        providerFingerprint = "d".repeat(64),
        inputTokens = 1200,
    )
}
