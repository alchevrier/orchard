package com.orchard.backend.conversation

import com.orchard.backend.agent.BoundedCodingToolBatch
import com.orchard.backend.agent.BoundedCodingToolOperation
import com.orchard.backend.agent.CodingWorkerService
import com.orchard.backend.agent.CodingWorkerTickStatus
import com.orchard.backend.agent.DefinitionIntelligenceService
import com.orchard.backend.agent.GenesisIntelligenceService
import com.orchard.backend.agent.GenesisProposalOutput
import com.orchard.backend.agent.GreenfieldFileIntent
import com.orchard.backend.agent.GreenfieldFilePlanOutput
import com.orchard.backend.agent.LocalCodingWorkspaceGateway
import com.orchard.backend.analysis.FileRepositoryIntelligenceGraphStore
import com.orchard.backend.analysis.FileRepositoryIntelligenceLifecycleStore
import com.orchard.backend.analysis.RepositoryAnalysisService
import com.orchard.backend.analysis.RepositoryAnalysisTickStatus
import com.orchard.backend.analysis.RepositoryIntelligenceCoordinateAdmission
import com.orchard.backend.analysis.RepositoryIntelligenceImporter
import com.orchard.backend.analysis.RepositoryIntelligenceRunEnsureStatus
import com.orchard.backend.analysis.RepositoryIntelligenceService
import com.orchard.backend.analysis.compileExecutableWorkPackage
import com.orchard.backend.analysis.verifyExecutableWorkPackage
import com.orchard.backend.api.DocumentIntent
import com.orchard.backend.company.CompanyCircuitService
import com.orchard.backend.company.CompanyControlService
import com.orchard.backend.config.OrchardOperationMode
import com.orchard.backend.pilot.PilotService
import com.orchard.backend.vector.ModelGeneration
import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.ModelBindingProfile
import com.orchard.backend.vector.MODEL_CAPABILITY_STRICT_JSON
import com.orchard.backend.vector.MODEL_INPUT_FORMAT_GPT_OSS_HARMONY
import com.orchard.backend.workspace.ACTION_CREATE
import com.orchard.backend.workspace.ArchitectureComponent
import com.orchard.backend.workspace.ArchitectureDecision
import com.orchard.backend.workspace.DEFAULT_DELIVERY_WORKFLOW_ID
import com.orchard.backend.workspace.ENTITY_EPIC
import com.orchard.backend.workspace.ENTITY_PROJECT
import com.orchard.backend.workspace.ExperienceContract
import com.orchard.backend.workspace.FileCircuitDispatchStore
import com.orchard.backend.workspace.FileDefinitionCollaborationStore
import com.orchard.backend.workspace.FileDesignGovernanceStore
import com.orchard.backend.workspace.FileModelExperienceStore
import com.orchard.backend.workspace.FileProjectGenesisStore
import com.orchard.backend.workspace.FileRepositoryBindingStore
import com.orchard.backend.workspace.FileStagedDeliveryPlanStore
import com.orchard.backend.workspace.FileWorkDefinitionStore
import com.orchard.backend.workspace.FileWorkflowMemoryStore
import com.orchard.backend.workspace.FileWorkspaceRepository
import com.orchard.backend.workspace.GreenfieldFileAction
import com.orchard.backend.workspace.GreenfieldFileOperation
import com.orchard.backend.workspace.MESSAGE_READY
import com.orchard.backend.workspace.ProjectGenesisSubmission
import com.orchard.backend.workspace.RepositoryBlueprint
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
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ProjectSetupWorkflowTest {
    @Test
    fun `production coordinates resume the same pending dispatch and compile the entire initial work package`() = runTest {
        Fixture(graphAdmission = true, gradleModule = "app").use { fixture ->
            repeat(7) { fixture.advance() }
            val before = fixture.workspace.snapshot(MESSAGE_READY)
            val dispatch = before.circuitDispatches.single().dispatch
            assertTrue(before.workflowRuns.isEmpty())
            assertEquals(ProjectSetupStep.PLAN_FIRST_SLICE, fixture.state().step)
            assertTrue(fixture.state().diagnostic.contains("exact repository coordinates"))

            val proposal = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposal.status, proposal.diagnostic)
            val command = requireNotNull(proposal.projection).commands.last().proposal
            fixture.reload()
            val pending = fixture.state()
            assertEquals(ProjectSetupStatus.AWAITING_ADMISSION, pending.status)
            assertEquals(command.commandId, pending.commandId)
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
            val unadmitted = fixture.workspace.snapshot(MESSAGE_READY).definitionProposals.last().proposal
            val wrongHash = fixture.workspace.acceptDefinitionProposal(unadmitted.proposalId, expectedProposalHash = "wrong")
            assertTrue("exact work-definition proposal hash" in wrongHash.diagnostic, wrongHash.diagnostic)
            val admitted = fixture.conductor.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
            assertEquals(ConversationOperationStatus.RECORDED, admitted.status, admitted.diagnostic)
            fixture.reload()
            val after = fixture.workspace.snapshot(MESSAGE_READY)
            val run = after.workflowRuns.single()
            assertEquals(dispatch, after.circuitDispatches.single().dispatch)
            assertEquals(dispatch.dispatchId, run.context.circuitDispatchId)
            assertEquals(before.stagedPlans.map { it.plan }, after.stagedPlans.map { it.plan })
            assertEquals(before.repositories, after.repositories)
            assertEquals(ProjectSetupStatus.HANDED_OFF, fixture.state().status)
            assertEquals(1, fixture.model.filePlanCalls)

            val intelligence = RepositoryIntelligenceService(fixture.workspace, fixture.importer).ensure(run.runId)
            assertEquals(RepositoryIntelligenceRunEnsureStatus.READY, intelligence.status, intelligence.message)
            val analysis = RepositoryAnalysisService(fixture.workspace, emptyList(), repositoryIntelligenceImporter = fixture.importer)
            val result = analysis.tick(run.runId)
            assertEquals(RepositoryAnalysisTickStatus.PLAN_CREATED, result.status, result.diagnostic)
            val plan = requireNotNull(result.plan)
            assertEquals(plan, analysis.currentPlan(run.runId))
            assertEquals(RepositoryAnalysisTickStatus.IDLE, analysis.tick(run.runId).status)
            assertEquals(fixture.model.initialFiles.map { it.path }, plan.content.operations.map { it.path })
            assertEquals("MODIFY", plan.content.operations.single { it.path == "build.gradle.kts" }.action)
            val createPaths = fixture.model.initialFiles.filter { it.action == GreenfieldFileAction.CREATE }.map { it.path }
            assertTrue(plan.content.evidence.none { it.path in createPaths })
            val reservation = requireNotNull(run.context.workspaceReservation)
            val definition = requireNotNull(run.workDefinition)
            val context = LocalCodingWorkspaceGateway().collectIntelligenceContext(
                reservation.path, reservation.baseRevision, plan.content.evidence.map { it.path },
            )
            val workPackage = compileExecutableWorkPackage(1, 1, definition, plan, context)
            assertEquals(createPaths.sorted(), workPackage.ownership.createPaths)
            assertEquals(fixture.model.initialFiles.map { it.path }.sorted(), workPackage.ownership.requiredImplementationPaths)
            assertEquals(listOf("./gradlew test --no-daemon"), workPackage.checks.map { it.command })
            assertTrue(verifyExecutableWorkPackage(workPackage).adequate)
            assertFailsWith<IllegalArgumentException> {
                compileExecutableWorkPackage(1, 1, definition, plan, context.copy(files = emptyList()))
            }

            var codingEnvelope: JsonObject? = null
            val coder = object : ModelProvider by fixture.model {
                override fun bindingProfile() = fixture.model.bindingProfile().let {
                    it.copy(model = "gpt-oss:120b", configuration = it.configuration + mapOf(
                        "input.format" to MODEL_INPUT_FORMAT_GPT_OSS_HARMONY, "input.format.date" to "2026-11-26",
                    ))
                }

                override suspend fun executeGreenfieldCodingPatch(
                    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, requiredPaths: Set<String>,
                ): ModelGeneration {
                    assertEquals(fixture.model.initialFiles.map { it.path }.toSet(), requiredPaths)
                    assertTrue(createPaths.all { "CREATE $it:" in prompt })
                    assertTrue("MODIFY settings.gradle.kts: Configure Gradle. Register :app as Gradle subprojects" in prompt)
                    val distribution = Files.readString(Path.of(reservation.path).resolve("gradle/wrapper/gradle-wrapper.properties"))
                        .lines().single { it.startsWith("distributionUrl=") }.substringAfterLast('/')
                    assertTrue("The scaffold pins Gradle ${distribution.removePrefix("gradle-").substringBeforeLast('-')}." in prompt)
                    assertTrue("Configure the required plugins, dependencies, and test framework for :app using build.gradle.kts." in prompt)
                    assertTrue(":app:test: example.ServiceTest" in prompt)
                    codingEnvelope = Json.parseToJsonElement(prompt.substringAfter("Authoritative coding execution envelope:\n")).jsonObject
                    return ModelGeneration(Json.encodeToString(BoundedCodingToolBatch(
                        "Partial batch", reservation.baseRevision, listOf(
                            BoundedCodingToolOperation("CREATE_FILE", createPaths.first(), content = "Must not be written."),
                        ),
                    )), 64, 64)
                }
            }
            val coding = CodingWorkerService(fixture.workspace, listOf(coder), repositoryAnalysis = analysis).tick(run.runId)
            assertEquals(CodingWorkerTickStatus.INVALID_PROPOSAL, coding.status, coding.diagnostic)
            assertEquals("Greenfield coding requires exactly one operation per admitted path (4 total).", coding.diagnostic)
            assertEquals(listOf(":app"), coding.execution?.claim?.requiredGradleProjects)
            assertTrue(createPaths.none { Files.exists(Path.of(reservation.path).resolve(it)) })
            val envelope = requireNotNull(codingEnvelope) { "Coding stopped before inference: ${coding.diagnostic}" }
            assertEquals("null", envelope.getValue("priorRejectedCodingDiagnostic").toString())
            val suppliedFiles = envelope.getValue("repositoryContext").jsonObject.getValue("files").jsonArray
                .associate { it.jsonObject.getValue("path").jsonPrimitive.content to it.jsonObject.getValue("contentHash").jsonPrimitive.content }
            assertEquals(plan.content.evidence.associate { it.path to it.contentHash }, suppliedFiles)
            val attention = envelope.getValue("attention").jsonObject
            val destinations = attention.getValue("sources").jsonObject.values.mapNotNull { it.jsonObject["path"]?.jsonPrimitive?.content }
            assertEquals(createPaths.toSet(), destinations.toSet())
            assertTrue(envelope.getValue("allowedActions").jsonArray.any { it.jsonPrimitive.content == "CREATE_FILE" })
        }
    }

    @Test
    fun `file planning cannot omit settings for an admitted Gradle subproject`() = runTest {
        Fixture(graphAdmission = true, gradleModule = "app").use { fixture ->
            repeat(7) { fixture.advance() }
            fixture.model.initialFiles = fixture.model.initialFiles.filterNot { it.path == "settings.gradle.kts" }
            val workItem = requireNotNull(fixture.state().workItemId)
            val result = DefinitionIntelligenceService(fixture.workspace, fixture.model).propose(workItem, originalRequirement = REQUIREMENT)
            assertTrue("must modify settings.gradle.kts to register Gradle projects :app" in result.diagnostic, result.diagnostic)
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
        }
    }

    @Test
    fun `file planning rejects an unconfigured Gradle subproject and sources placed in the root project`() = runTest {
        Fixture(graphAdmission = true, gradleModule = "app").use { fixture ->
            repeat(7) { fixture.advance() }
            val initialFiles = fixture.model.initialFiles
            val workItem = requireNotNull(fixture.state().workItemId)
            val service = DefinitionIntelligenceService(fixture.workspace, fixture.model)
            fixture.model.initialFiles = initialFiles.filterNot { it.path == "build.gradle.kts" }
            val unconfigured = service.propose(workItem, originalRequirement = REQUIREMENT)
            assertTrue("must authorize build wiring for Gradle projects :app" in unconfigured.diagnostic, unconfigured.diagnostic)

            fixture.model.initialFiles = initialFiles.map {
                if (it.path.startsWith("app/src/test/")) it.copy(path = it.path.removePrefix("app/")) else it
            }
            val misplaced = service.propose(workItem, originalRequirement = REQUIREMENT)
            assertTrue("must belong to a declared project (app/src/): src/test/java/example/ServiceTest.java" in misplaced.diagnostic,
                misplaced.diagnostic)
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
        }
    }

    @Test
    fun `file planning rejects an overwrite and a path outside the scaffold`() = runTest {
        Fixture(graphAdmission = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val workItem = requireNotNull(fixture.state().workItemId)
            val service = DefinitionIntelligenceService(fixture.workspace, fixture.model)
            val root = Path.of(fixture.workspace.snapshot(MESSAGE_READY).repositories.getValue(1).path)
            Files.writeString(root.resolve(".git/info/exclude"), "occupied.txt\n")
            Files.writeString(root.resolve("occupied.txt"), "Do not replace an ignored file.")
            for ((path, reason) in listOf("occupied.txt" to "already exists", "../Escape.java" to "invalid path")) {
                fixture.model.initialFiles = listOf(GreenfieldFileOperation(path, GreenfieldFileAction.CREATE, "Implement the service."))
                val result = service.propose(workItem, originalRequirement = REQUIREMENT)
                assertTrue(reason in result.diagnostic, result.diagnostic)
            }
            assertEquals(1, fixture.workspace.snapshot(MESSAGE_READY).definitionProposals.size)
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
        }
    }

    @Test
    fun `a changed scaffold head invalidates the pending initial file plan`() = runTest {
        Fixture(graphAdmission = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val proposed = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            val command = requireNotNull(proposed.projection).commands.last().proposal
            val root = fixture.workspace.snapshot(MESSAGE_READY).repositories.getValue(1).path
            val git = ProcessBuilder("git", "-C", root, "-c", "user.name=Test", "-c", "user.email=test@localhost",
                "commit", "--allow-empty", "-m", "New scaffold revision").redirectErrorStream(true).start()
            val output = git.inputStream.bufferedReader().use { it.readText() }
            assertEquals(0, git.waitFor(), output)
            val result = fixture.conductor.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
            assertEquals(ConversationOperationStatus.REJECTED, result.status, result.diagnostic)
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
            assertEquals(ProjectSetupStep.PLAN_FIRST_SLICE, fixture.state().step)
        }
    }

    @Test
    fun `persisted setup advances through exact admissions to company delivery without model routing`() = runTest {
        Fixture().use { fixture ->
            val expected = listOf(
                ProjectSetupStep.CLASSIFY, ProjectSetupStep.DEFINE_EXPERIENCE,
                ProjectSetupStep.CREATE_FIRST_OUTCOME, ProjectSetupStep.DEFINE_ARCHITECTURE,
                ProjectSetupStep.DEFINE_BLUEPRINT, ProjectSetupStep.ADMIT_GENESIS, ProjectSetupStep.START_DELIVERY,
            )
            for (step in expected) {
                assertEquals(step, fixture.state().step)
                val before = fixture.workspace.snapshot(MESSAGE_READY)
                val priorCalls = fixture.model.phases.size
                val proposed = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
                assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposed.status, proposed.diagnostic)
                val command = requireNotNull(proposed.projection).commands.last().proposal
                assertEquals(step.capabilityId, command.capabilityId)
                assertEquals(before.projectGenesis, fixture.workspace.snapshot(MESSAGE_READY).projectGenesis)
                assertEquals(before.resources, fixture.workspace.snapshot(MESSAGE_READY).resources)
                assertEquals(priorCalls + if (step.modelBacked) 1 else 0, fixture.model.phases.size)

                if (step == ProjectSetupStep.DEFINE_EXPERIENCE) {
                    fixture.reload()
                    assertEquals(ProjectSetupStatus.AWAITING_ADMISSION, fixture.state().status)
                    val repeated = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
                    assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, repeated.status)
                    assertEquals(command, requireNotNull(repeated.projection).commands.last().proposal)
                    assertEquals(priorCalls + 1, fixture.model.phases.size)
                }
                val admitted = fixture.conductor.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
                assertEquals(ConversationOperationStatus.RECORDED, admitted.status, admitted.diagnostic)
            }
            assertEquals(ProjectSetupStatus.HANDED_OFF, fixture.state().status)
            assertEquals(listOf("EXPERIENCE", "ARCHITECTURE", "BLUEPRINT"), fixture.model.phases)
            assertEquals(0, fixture.interpretations)
            val snapshot = fixture.workspace.snapshot(MESSAGE_READY)
            assertTrue(snapshot.repositories.getValue(1).available)
            assertEquals(1, snapshot.workflowRuns.size)
            assertEquals(1, fixture.workspace.entities().count { it.type == ENTITY_EPIC })
            assertEquals(ConversationOperationStatus.ALREADY_RECORDED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN").status)
            assertEquals(1, fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.size)
        }
    }

    @Test
    fun `stale first outcome cannot create a duplicate or block a changed setup basis`() = runTest {
        Fixture().use { fixture ->
            repeat(2) { fixture.advance() }
            val proposed = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            val command = requireNotNull(proposed.projection).commands.last().proposal
            fixture.workspace.beginBatch()
            assertTrue(fixture.workspace.applyIntent(DocumentIntent(
                ACTION_CREATE, ENTITY_EPIC, DEFAULT_DELIVERY_WORKFLOW_ID, projectId = 1, title = "Concurrent outcome",
            )))
            fixture.workspace.commitBatch()

            val admitted = fixture.conductor.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
            assertEquals(ConversationOperationStatus.REJECTED, admitted.status)
            assertEquals(1, fixture.workspace.entities().count { it.type == ENTITY_EPIC })
            assertEquals(ProjectSetupStatus.READY, fixture.state().status)
            assertEquals(ProjectSetupStep.DEFINE_ARCHITECTURE, fixture.state().step)
            val modelCalls = fixture.model.phases.size
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN").status)
            assertEquals(modelCalls + 1, fixture.model.phases.size)
        }
    }

    @Test
    fun `failed startup blocks equivalent continuation instead of creating retry authority`() = runTest {
        Fixture().use { fixture ->
            repeat(6) { fixture.advance() }
            Files.writeString(fixture.directory.resolve("projects"), "A file blocks the repository directory.")
            val proposed = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            val command = requireNotNull(proposed.projection).commands.last().proposal
            val failed = fixture.conductor.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
            assertEquals(ConversationOperationStatus.REJECTED, failed.status)
            assertEquals(ProjectSetupStatus.BLOCKED, fixture.state().status)
            assertEquals(command.commandId, fixture.state().commandId)
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN").status)
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
            assertEquals(3, fixture.model.phases.size)
        }
    }

    @Test
    fun `unsupported greenfield toolchain never becomes an admissible blueprint`() = runTest {
        Fixture().use { fixture ->
            fixture.model.toolchain = "maven"
            repeat(4) { fixture.advance() }
            val before = fixture.workspace.snapshot(MESSAGE_READY).projectGenesis
            val result = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.REJECTED, result.status)
            assertTrue(result.diagnostic.contains("Unsupported greenfield"), result.diagnostic)
            assertEquals(before, fixture.workspace.snapshot(MESSAGE_READY).projectGenesis)
            assertEquals(4, requireNotNull(result.projection).commands.size)
            assertEquals(3, fixture.model.phases.size)
        }
    }

    @Test
    fun `invalid Architect output leaves authority unchanged and paused setup never invokes a model`() = runTest {
        Fixture().use { fixture ->
            fixture.advance()
            val before = fixture.workspace.snapshot(MESSAGE_READY).projectGenesis
            fixture.model.invalid = true
            val rejected = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.REJECTED, rejected.status)
            assertTrue(rejected.diagnostic.contains("INVALID_OUTPUT"), rejected.diagnostic)
            assertEquals(before, fixture.workspace.snapshot(MESSAGE_READY).projectGenesis)
            assertEquals(2, fixture.model.phases.size)
            val projection = requireNotNull(fixture.conductor.projection(fixture.conversationId))
            assertEquals(1, projection.commands.size)
            val source = projection.messages.first()
            fixture.conductor.controlObjective(fixture.objectiveId,
                ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_PAUSE, source.messageId, source.hash))
            val paused = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.REJECTED, paused.status)
            assertTrue(paused.diagnostic.contains("PAUSED"), paused.diagnostic)
            assertEquals(2, fixture.model.phases.size)
        }
    }

    @Test
    fun `exhausted output recovery survives restart and requires a changed basis`() = runTest {
        Fixture().use { fixture ->
            fixture.advance()
            fixture.model.invalid = true
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN").status)
            assertEquals(2, fixture.model.phases.size)
            assertEquals(ProjectSetupStatus.BLOCKED, fixture.state().status)
            fixture.reload()
            assertEquals(ProjectSetupStatus.BLOCKED, fixture.state().status)
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN").status)
            assertEquals(2, fixture.model.phases.size)
            fixture.model.invalid = false
            fixture.model.bindingRevision++
            assertEquals(ProjectSetupStatus.READY, fixture.state().status)
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN").status)
            assertEquals(3, fixture.model.phases.size)
        }
    }

    @Test
    fun `public continuation and pilot expose the exact deterministic transition and admission`() = testApplication {
        Fixture().use { fixture ->
            val pilot = PilotService(fixture.workspace, conversationConductor = fixture.conductor,
                operationMode = OrchardOperationMode.PILOTED, providerEvents = { emptyList() })
            application { workspaceApi(fixture.workspace, conversationConductor = fixture.conductor) }
            val action = pilot.status().authorizedActions.single()
            assertEquals("/api/conversation-objectives/${fixture.objectiveId}/continue", action.path)
            assertEquals("DETERMINISTIC", action.costClass)
            val response = client.post(action.path) {
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(action.requestBody))
            }
            assertEquals(HttpStatusCode.Conflict, response.status)
            val stateResponse = client.get("/api/conversation-objectives/${fixture.objectiveId}/setup")
            val state = Json.decodeFromString<ProjectSetupState>(stateResponse.bodyAsText())
            assertEquals(ProjectSetupStatus.AWAITING_ADMISSION, state.status)
            val admission = pilot.status().authorizedActions.single { it.id == "admit-project-setup" }
            assertEquals("/api/conversation-commands/${state.commandId}/admission", admission.path)
            assertEquals(state.commandHash, admission.requestBody["commandHash"]?.jsonPrimitive?.content)
            assertEquals("HUMAN_AUTHORITY", admission.costClass)
            val rejection = pilot.status().authorizedActions.single { it.id == "reject-project-setup" }
            assertEquals("/api/conversation-commands/${state.commandId}/rejection", rejection.path)
            assertEquals(admission.requestBody, rejection.requestBody)
            assertEquals(0, fixture.model.phases.size)
        }
    }

    private class Fixture(private val graphAdmission: Boolean = false, gradleModule: String? = null) : AutoCloseable {
        val directory = createTempDirectory("orchard-setup-fsm-")
        val model = Architect(gradleModule)
        var interpretations = 0
        lateinit var workspace: WorkspaceStore
        lateinit var conductor: ConversationConductorService
        lateinit var store: FileConversationStore
        lateinit var importer: RepositoryIntelligenceImporter
        val conversationId: Long
        val objectiveId: Long

        init {
            reload()
            workspace.beginBatch()
            assertTrue(workspace.applyIntent(DocumentIntent(
                ACTION_CREATE, ENTITY_PROJECT, DEFAULT_DELIVERY_WORKFLOW_ID, title = "Local content service", content = REQUIREMENT,
            )))
            workspace.commitBatch()
            conversationId = requireNotNull(conductor.create(CreateConversationRequest("FSM")).projection).conversation.conversationId
            val source = newConversationMessage(ConversationMessage(
                messageId = 1, conversationId = conversationId, sequence = 1, clientMessageId = "original-goal",
                role = MESSAGE_ROLE_USER, content = REQUIREMENT, actor = "HUMAN",
                createdAt = "2026-06-21T00:00:00Z", hash = "",
            ))
            store.appendMessage(source)
            val objective = newConversationObjective(ConversationObjectiveRevision(
                objectiveId = 1, revision = 1, conversationId = conversationId, projectId = 1,
                title = "Deliver local content", outcome = REQUIREMENT, constraints = emptyList(),
                priority = 100, dependencyObjectiveIds = emptyList(), state = OBJECTIVE_AWAITING_ADMISSION,
                sourceMessageId = source.messageId, sourceMessageHash = source.hash, actor = "MODEL_PROPOSAL",
                createdAt = "2026-06-21T00:00:00Z", hash = "",
            ))
            store.appendObjective(objective)
            objectiveId = objective.objectiveId
            assertEquals(ConversationOperationStatus.RECORDED, conductor.controlObjective(objectiveId,
                ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_ADMIT, source.messageId, source.hash)).status)
        }

        fun reload() {
            val bindings = FileRepositoryBindingStore(directory)
            workspace = WorkspaceStore(
                repository = FileWorkspaceRepository(directory), repositoryBindings = bindings,
                projectGenesisStore = FileProjectGenesisStore(directory), enforceProjectGenesis = true,
                workflowMemory = FileWorkflowMemoryStore(directory),
                definitionStore = FileWorkDefinitionStore(directory),
                collaborationStore = FileDefinitionCollaborationStore(directory),
                modelExperienceStore = FileModelExperienceStore(directory),
                stagedPlanStore = FileStagedDeliveryPlanStore(directory),
                circuitDispatchStore = FileCircuitDispatchStore(directory),
                designGovernanceStore = FileDesignGovernanceStore(directory),
                requireRepositoryCoordinateAdmission = graphAdmission,
            )
            importer = RepositoryIntelligenceImporter(
                workspace, FileRepositoryIntelligenceGraphStore(directory),
                lifecycleStore = FileRepositoryIntelligenceLifecycleStore(directory),
            )
            if (graphAdmission) workspace.configureRepositoryCoordinateAdmission(RepositoryIntelligenceCoordinateAdmission(importer))
            val company = CompanyControlService(workspace, listOf(model), repositories = bindings)
            val circuit = CompanyCircuitService(workspace, company, directory.resolve("projects"))
            store = FileConversationStore(directory)
            conductor = ConversationConductorService(
                store,
                ConversationInterpreter { _, _ ->
                    interpretations++
                    error("The FSM must not ask a model to select a workflow action.")
                },
                defaultConversationCapabilities(workspace, companyControl = company, companyCircuit = circuit),
                projectSetup = ProjectSetupWorkflow(workspace, GenesisIntelligenceService(workspace, model),
                    definitionIntelligence = DefinitionIntelligenceService(workspace, model)),
            )
        }

        fun state() = requireNotNull(conductor.projectSetupState(objectiveId))

        suspend fun advance() {
            val proposed = conductor.continueProjectSetup(objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposed.status, proposed.diagnostic)
            val command = requireNotNull(proposed.projection).commands.last().proposal
            assertEquals(ConversationOperationStatus.RECORDED,
                conductor.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash)).status)
        }

        override fun close() { directory.toFile().deleteRecursively() }
    }

    private class Architect(private val gradleModule: String?) : ModelProvider {
        val phases = mutableListOf<String>()
        var filePlanCalls = 0
        var initialFiles = listOfNotNull(
            gradleModule?.let { GreenfieldFileOperation("settings.gradle.kts", GreenfieldFileAction.MODIFY, "Configure Gradle.") },
            GreenfieldFileOperation("build.gradle.kts", GreenfieldFileAction.MODIFY, "Configure the application and test toolchain."),
            GreenfieldFileOperation("${gradleModule?.let { "$it/" }.orEmpty()}src/main/java/example/Service.java", GreenfieldFileAction.CREATE, "Implement the content lookup."),
            GreenfieldFileOperation("${gradleModule?.let { "$it/" }.orEmpty()}src/test/java/example/ServiceTest.java", GreenfieldFileAction.CREATE, "Verify content lookup branches."),
        )
        var invalid = false
        var bindingRevision = 0
        var toolchain = "gradle"
        override fun bindingProfile() = ModelBindingProfile(
            "test:setup", "test-local", "setup-architect", 131_072, setOf(MODEL_CAPABILITY_STRICT_JSON),
            configuration = mapOf("revision" to bindingRevision.toString(), "protocol" to "OLLAMA_NATIVE"),
        )
        override suspend fun triage(prompt: String): String = error("unused")
        override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspace: WorkspaceStore): String = error("unused")
        override suspend fun executeGreenfieldFilePlan(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration {
            assertTrue(REQUIREMENT in prompt)
            assertTrue("build.gradle.kts" in prompt)
            if (gradleModule != null) {
                assertTrue("Include settings.gradle.kts and make its purpose register Gradle project paths :$gradleModule" in prompt)
                assertTrue("build.gradle.kts with the purpose of configuring that subproject, not the root project" in prompt)
            }
            filePlanCalls++
            return ModelGeneration(Json.encodeToString(GreenfieldFilePlanOutput(initialFiles.map {
                GreenfieldFileIntent(it.path, it.purpose)
            })), 64, 64)
        }
        override suspend fun executeWorkDefinition(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration {
            val envelope = Json.parseToJsonElement(prompt.substringAfter("Authoritative genesis envelope:\n")).jsonObject
            val phase = envelope.getValue("current").jsonObject.getValue("phase").jsonPrimitive.content
            assertEquals(REQUIREMENT, envelope.getValue("userMessage").jsonPrimitive.content)
            assertTrue(envelope.getValue("greenfieldToolchainConstraint").jsonPrimitive.content.contains("Maven"))
            assertTrue(envelope.getValue("supportedGreenfieldToolchains").jsonArray.any { it.jsonPrimitive.content == "gradle" })
            phases += phase
            if (invalid) return ModelGeneration("{}", 64, 1)
            val submission = when (phase) {
                "EXPERIENCE" -> ProjectGenesisSubmission(baseRevision = 0, experience = ExperienceContract(
                    audience = "Developers", productPromise = "Look up persisted content.",
                    primaryJourney = listOf("Start", "Fetch content"), interactionPrinciples = listOf("Predictable"),
                    emotionalQualities = listOf("Confident"), mustNotFeelLike = listOf("An untested stub"),
                ))
                "ARCHITECTURE" -> ProjectGenesisSubmission(
                    baseRevision = 0,
                    components = listOf(ArchitectureComponent("app", "Application", "Deliver the content service.",
                        repositoryPaths = listOf("build.gradle.kts"))),
                    decisions = listOf(ArchitectureDecision("local", "Local delivery", context = "Local project.",
                        decision = "Remain local.", componentIds = listOf("app"))),
                    firstEpicId = envelope.getValue("availableFirstEpics").jsonArray.single().jsonObject
                        .getValue("epicId").jsonPrimitive.content.toInt(),
                )
                "BLUEPRINT" -> ProjectGenesisSubmission(baseRevision = 0, blueprint = RepositoryBlueprint(
                    rootName = "local-content", toolchain = toolchain, modules = listOf(gradleModule ?: "src"),
                    verificationCommands = listOf("./gradlew test --no-daemon"), policyPackIds = listOf("orchard.default-toolchains"),
                ))
                else -> error("Unexpected model-backed phase $phase")
            }
            return ModelGeneration(Json.encodeToString(GenesisProposalOutput(submission)), 64, 64)
        }
    }

    private companion object {
        const val REQUIREMENT = "Deliver a local persisted content lookup service with unit and integration tests."
    }
}
