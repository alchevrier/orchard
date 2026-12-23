package com.orchard.backend.conversation

import com.orchard.backend.agent.inspectGradle
import com.orchard.backend.agent.challengeDependencies
import com.orchard.backend.vector.ModelResponseFormat
import com.orchard.backend.agent.BoundedCodingToolBatch
import com.orchard.backend.agent.BoundedCodingToolOperation
import com.orchard.backend.agent.CODING_ATTEMPT_BLOCKED
import com.orchard.backend.agent.CODING_EXECUTION_FAILED
import com.orchard.backend.agent.CodingWorkerAttempt
import com.orchard.backend.agent.CodingWorkerClaim
import com.orchard.backend.agent.CodingWorkerEvent
import com.orchard.backend.agent.CodingWorkerResult
import com.orchard.backend.agent.CodingWorkerService
import com.orchard.backend.agent.CodingWorkerTickStatus
import com.orchard.backend.agent.CodingWorkspaceGateway
import com.orchard.backend.agent.CompileInspectionRequest
import com.orchard.backend.pilot.PilotTraceLevel
import com.orchard.backend.agent.DefinitionIntelligenceService
import com.orchard.backend.agent.GenesisIntelligenceService
import com.orchard.backend.agent.GenesisProposalOutput
import com.orchard.backend.agent.GreenfieldFileIntent
import com.orchard.backend.agent.GreenfieldFilePlanOutput
import com.orchard.backend.agent.LocalCodingWorkspaceGateway
import com.orchard.backend.agent.PostRunGradleFeedback
import com.orchard.backend.agent.TransientCodingWorkerAttemptStore
import com.orchard.backend.agent.TransientCodingWorkerStore
import com.orchard.backend.agent.VerificationCommand
import com.orchard.backend.agent.VerificationObservation
import com.orchard.backend.agent.codingWorkerClaimHash
import com.orchard.backend.agent.codingWorkerResultHash
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.observedOutcomeChecks
import com.orchard.backend.attention.ProjectCompletionAuthorityService
import com.orchard.backend.attention.FileProjectCompletionAuthorityStore
import com.orchard.backend.attention.AttentionDecision
import com.orchard.backend.attention.PurposeClaimDefinition
import com.orchard.backend.attention.PurposeDependencyControl
import com.orchard.backend.attention.PurposeReview
import com.orchard.backend.workspace.EvidenceRecord
import com.orchard.backend.workspace.EvidenceSubmission
import com.orchard.backend.workspace.AbsenceCheck
import com.orchard.backend.agent.CodingFileOperation
import com.orchard.backend.agent.CodingPatchProposal
import com.orchard.backend.attention.DependencyAction
import com.orchard.backend.workspace.WorkflowMutationStatus
import com.orchard.backend.attention.observationTransition
import com.orchard.backend.workspace.WorkflowEvent
import com.orchard.backend.workspace.PackageAlternative
import com.orchard.backend.workspace.DependencyJustification
import com.orchard.backend.agent.JavaApiCheck
import com.orchard.backend.agent.inspectRootGradle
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
import com.orchard.backend.attention.PERSISTENCE_BUDGET_EXHAUSTED
import com.orchard.backend.attention.PersistenceDecision
import com.orchard.backend.attention.TransientPersistenceStopStore
import com.orchard.backend.attention.activeReleaseJavaCompilerMajor
import com.orchard.backend.attention.approvedJavaLtsMajor
import com.orchard.backend.attention.greenfieldBuildAttentionHash
import com.orchard.backend.attention.newPersistenceStopRecord
import com.orchard.backend.api.DocumentIntent
import com.orchard.backend.company.CompanyCircuitService
import com.orchard.backend.company.CompanyControlService
import com.orchard.backend.config.OrchardOperationMode
import com.orchard.backend.pilot.PilotService
import com.orchard.backend.standards.defaultEngineeringPractices
import com.orchard.backend.vector.DefaultModelExecutionProfiles
import com.orchard.backend.vector.FileModelProfileSettingsStore
import com.orchard.backend.vector.ModelGeneration
import com.orchard.backend.vector.ModelProfileOverride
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
import com.orchard.backend.workspace.FileGreenfieldBuildReceiptStore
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
import com.orchard.backend.workspace.ModelExecutionObservationDraft
import com.orchard.backend.workspace.ProjectGenesisSubmission
import com.orchard.backend.workspace.RepositoryBlueprint
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspace.WorkflowStartStatus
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
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ProjectSetupWorkflowTest {
    @Test
    fun `authorized successor preserves exhaustion and feeds the actual failed command to exactly one repair`() = runTest {
        assertNull(runGovernedFeedback(repairFailure = null))
    }

    @Test
    fun `terminal repeat of a Gradle linkage failure proposes a scaffold correction`() = runTest {
        val feedback = assertNotNull(runGovernedFeedback(repairFailure = GRADLE_PLUGIN_FAILURE))
        assertEquals(":compileKotlin", feedback.failedTask)
        assertEquals(":app", feedback.requiredGradleProjects.single())
        assertEquals(GRADLE_MISSING_METHOD, feedback.missingGradleApi)
        assertTrue("before model-backed coding" in feedback.recommendedChange)
    }

    @Test
    fun `another nonzero Gradle build exit with a different missing API is not the same failure`() = runTest {
        assertNull(runGovernedFeedback(repairFailure = GRADLE_PLUGIN_FAILURE.replace("getArtifacts", "getFiles")))
    }

    private suspend fun runGovernedFeedback(repairFailure: String?): PostRunGradleFeedback? =
        Fixture(graphAdmission = true, gradleModule = "app").use { fixture ->
            repeat(8) { fixture.advance() }
            val run = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single()
            val reservation = requireNotNull(run.context.workspaceReservation)
            assertEquals(RepositoryIntelligenceRunEnsureStatus.READY,
                RepositoryIntelligenceService(fixture.workspace, fixture.importer).ensure(run.runId).status)
            val analysis = RepositoryAnalysisService(fixture.workspace, emptyList(), repositoryIntelligenceImporter = fixture.importer)
            val plan = requireNotNull(analysis.tick(run.runId).plan)
            val attempts = TransientCodingWorkerAttemptStore()
            val executions = TransientCodingWorkerStore()
            val stops = TransientPersistenceStopStore()
            val model = requireNotNull(fixture.workspace.recordModelExecution(ModelExecutionObservationDraft(
                DefaultModelExecutionProfiles.boundedCodingPatch, fixture.model.bindingProfile(), "DELIVER_CHANGE:CODING_PATCH",
                run.context.workItemId, "a".repeat(64), "b".repeat(64), inputTokens = 100, outputTokens = 50,
                latencyMillis = 100, schemaValid = false,
            )))
            val legacyClaim = CodingWorkerClaim(1, run.runId, 1, run.context.hash, reservation.path, "a".repeat(64),
                executionPlanId = plan.planId, executionPlanHash = plan.hash, hash = "")
            val legacyResult = CodingWorkerResult(1, CODING_EXECUTION_FAILED, model.executionId, diagnostic = "Legacy patch failed.", hash = "")
            executions.append(CodingWorkerEvent(1, claim = legacyClaim.copy(hash = codingWorkerClaimHash(legacyClaim))))
            executions.append(CodingWorkerEvent(2, result = legacyResult.copy(hash = codingWorkerResultHash(legacyResult))))
            val stop = stops.appendNext { id ->
                newPersistenceStopRecord(id, run.runId, "coding-run-${run.runId}", plan.hash, PersistenceDecision(
                    PERSISTENCE_BUDGET_EXHAUSTED, "The purpose-linked workflow exhausted its cumulative inference budget.",
                    1, 100, 50, 100, "b".repeat(64),
                ))
            }
            attempts.appendNext { id ->
                CodingWorkerAttempt(id, run.runId, plan.planId, plan.hash, CODING_ATTEMPT_BLOCKED, CodingWorkerTickStatus.PLAN_BLOCKED.name,
                    "Coding persistence stopped with ${stop.outcome}: ${stop.diagnostic}")
            }
            val local = LocalCodingWorkspaceGateway()
            val outputHash = "c".repeat(64)
            val repairOutputHash = "d".repeat(64)
            var buildChecks = 0
            val gateway = object : CodingWorkspaceGateway by local {
                override fun executeVerification(workspacePath: String, command: VerificationCommand, evidenceCommand: String): VerificationObservation =
                    when (++buildChecks) {
                        1 -> VerificationObservation(evidenceCommand, 1, outputHash, "$GRADLE_PLUGIN_FAILURE\nBUILD FAILED in 4s")
                        2 -> VerificationObservation(evidenceCommand, 1, repairOutputHash, "${requireNotNull(repairFailure)}\nBUILD FAILED in 2s")
                        else -> error("The feedback loop ran an unexpected verification command: $evidenceCommand")
                    }
            }
            val prompts = mutableListOf<String>()
            val coder = object : ModelProvider by fixture.model {
                override fun bindingProfile() = fixture.model.bindingProfile().copy(model = "gpt-oss:120b", configuration = mapOf(
                    "protocol" to "OLLAMA_NATIVE", "input.format" to MODEL_INPUT_FORMAT_GPT_OSS_HARMONY, "input.format.date" to "2026-11-26",
                ))

                override suspend fun executeStructured(
                    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, format: ModelResponseFormat,
                ): ModelGeneration {
                    prompts += prompt
                    if (prompts.size > 1 && repairFailure == null) return ModelGeneration("{}", 100, 50)
                    val files = fixture.model.initialFiles.map {
                        val content = when (it.path) {
                            "settings.gradle.kts" -> "rootProject.name = \"fixture\"\ninclude(\":app\")\n"
                            "build.gradle.kts" -> "project(\":app\") { pluginManager.apply(\"java\") }\n"
                            else -> "// implementation ${prompts.size} for ${it.path}\n"
                        }
                        BoundedCodingToolOperation(if (it.action == GreenfieldFileAction.MODIFY) "REWRITE_FILE" else "CREATE_FILE", it.path, content = content)
                    }
                    val expectedRevision = codingEnvelope(prompt).getValue("currentRevision").jsonPrimitive.content
                    return ModelGeneration(Json.encodeToString(BoundedCodingToolBatch("Implement slice", expectedRevision, files)), 100, 50)
                }
            }
            val worker = CodingWorkerService(fixture.workspace, listOf(coder), workerStore = executions, workspaceGateway = gateway,
                retryBudget = 1, repositoryAnalysis = analysis, attemptStore = attempts, persistenceStopStore = stops)
            val pilot = PilotService(fixture.workspace, analysis, operationMode = OrchardOperationMode.PILOTED, codingWorker = worker)
            assertEquals("authorize-coding-feedback-continuation", pilot.status().authorizedActions.single().id)
            assertEquals(CodingWorkerTickStatus.PLAN_BLOCKED, worker.authorizeRetry(run.runId).status)
            assertEquals(CodingWorkerTickStatus.PLAN_BLOCKED, worker.authorizeFeedbackContinuation(run.runId, "d".repeat(64)).status)
            assertEquals(CodingWorkerTickStatus.RETRY_AUTHORIZED, worker.authorizeFeedbackContinuation(run.runId, stop.hash).status)
            assertEquals(CodingWorkerTickStatus.PLAN_BLOCKED, worker.authorizeFeedbackContinuation(run.runId, stop.hash).status)
            val failed = worker.tick(run.runId)
            assertEquals(CodingWorkerTickStatus.VERIFICATION_FAILED, failed.status, failed.diagnostic)
            assertTrue(GRADLE_MISSING_METHOD in failed.diagnostic.orEmpty(), failed.diagnostic)
            val revision = requireNotNull(failed.execution?.result?.revision)
            val repairReady = pilot.status()
            assertEquals("retry-coding-worker", repairReady.authorizedActions.single().id)
            assertNull(repairReady.postRunFeedback)
            val repair = worker.tick(run.runId)
            val outcome = if (repairFailure == null) CodingWorkerTickStatus.INVALID_PROPOSAL else CodingWorkerTickStatus.VERIFICATION_FAILED
            assertEquals(outcome, repair.status, repair.diagnostic)
            assertTrue(promptContainsFailure(prompts.last(), revision, outputHash))
            assertEquals(2, prompts.size)
            val terminal = pilot.status()
            assertEquals("BLOCKED", terminal.state)
            assertTrue(terminal.authorizedActions.isEmpty())
            assertEquals(if (repairFailure == null) 1 else 2, buildChecks)
            assertEquals(listOf(stop), stops.load())
            terminal.postRunFeedback?.also { feedback ->
                val checks = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single().evidence.filter { it.kind == "BUILD" }
                assertEquals(checks.map { it.evidenceId }, feedback.failedChecks.map { it.evidenceId })
                assertEquals(checks.last().command, feedback.command)
                assertEquals(listOf(revision, repair.execution?.result?.revision), feedback.failedChecks.map { it.revision })
                assertEquals(2, feedback.failedChecks.map { it.revision }.distinct().size)
                assertEquals(listOf(outputHash, repairOutputHash), feedback.failedChecks.map { it.outputHash })
                assertEquals(plan.hash, feedback.executionPlanHash)
                assertEquals(terminal.currentOperation?.attemptId, feedback.blockingAttemptId)
            }
        }

    @Test
    fun `ordinary greenfield retry replaces failed check attention and reads the rejected revision`() = runTest {
        ordinaryRetry(null)
    }

    @Test
    fun `ordinary greenfield retry stops on the same unavailable package across revisions`() = runTest {
        ordinaryRetry("example.persistence")
    }

    @Test
    fun `ordinary greenfield retry does not merge different missing packages`() = runTest {
        ordinaryRetry("example.other")
    }

    @Test
    fun `ordinary greenfield retry on a legacy scaffold can inspect once without a coding dispatch`() = runTest {
        ordinaryRetry("example.persistence", legacy = true)
    }

    @Test
    fun `ordinary greenfield retry refuses an unsupported planner alternative without another dispatch`() = runTest {
        ordinaryRetry("example.persistence", legacy = true, invalidAlternative = true)
    }

    @Test
    fun `ordinary greenfield retry revises a rejected choice once with independently verified evidence`() = runTest {
        ordinaryRetry("example.persistence", legacy = true, invalidAlternative = true, verified = true)
    }

    @Test
    fun `ordinary greenfield retry reconciles a historical planner rejection with fresh compiler evidence`() = runTest {
        ordinaryRetry("example.logging", legacy = true, historical = true)
    }

    @Test
    fun `ordinary greenfield retry cannot draft when every proposed API fails compilation`() = runTest {
        ordinaryRetry("example.persistence", legacy = true, noMatch = true)
    }

    @Test
    fun `ordinary greenfield retry replaces a refuted invocation with the compiled call and reruns the suite`() = runTest {
        ordinaryRetry("example.persistence", legacy = true, verified = true, reviseCall = true)
    }

    private fun junitLibraries() = listOf(Test::class.java, org.hamcrest.Matcher::class.java).joinToString {
        Json.encodeToString(Path.of(it.protectionDomain.codeSource.location.toURI()).toString())
    }

    private suspend fun ordinaryRetry(
        secondPackage: String?, legacy: Boolean = false, invalidAlternative: Boolean = false, verified: Boolean = false,
        historical: Boolean = false,
        noMatch: Boolean = false, reviseCall: Boolean = false,
    ) {
        Fixture(graphAdmission = true, buildReadiness = legacy).use { fixture ->
            repeat(7) { fixture.advance() }
            if (legacy) {
                val prepared = fixture.admit(fixture.proposeBuild("""
                    plugins { java }
                    dependencies {
                        implementation(files("gradle/wrapper/gradle-wrapper.jar"))
                    ${if (reviseCall) "    testImplementation(files(${junitLibraries()}))" else ""}
                    }
                """.trimIndent()))
                assertEquals(ConversationOperationStatus.RECORDED, prepared.status, prepared.diagnostic)
                fixture.model.initialFiles = fixture.model.initialFiles.filterNot { it.path == "build.gradle.kts" }
            }
            fixture.advance()
            if (legacy) {
                // Recreate a pre-inspection workspace: the original scaffold receipt and plan remain intact.
                Files.delete(fixture.directory.resolve("gradle-capabilities.jsonl"))
                fixture.reload()
            }
            val run = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single()
            val intelligence = RepositoryIntelligenceService(fixture.workspace, fixture.importer)
            assertEquals(RepositoryIntelligenceRunEnsureStatus.READY, intelligence.ensure(run.runId).status)
            val executions = TransientCodingWorkerStore()
            val analysis = RepositoryAnalysisService(fixture.workspace, emptyList(), repositoryIntelligenceImporter = fixture.importer,
                codingWorkerStore = executions)
            val plan = requireNotNull(analysis.tick(run.runId).plan)
            val prompts = mutableListOf<String>()
            val source = "src/main/java/example/Service.java"
            val local = LocalCodingWorkspaceGateway()
            val gateway = object : CodingWorkspaceGateway by local {
                override fun executeVerification(workspacePath: String, command: VerificationCommand, evidenceCommand: String): VerificationObservation {
                    if ("--init-script" in command.arguments || reviseCall && prompts.size == 3) {
                        return local.executeVerification(workspacePath, command, evidenceCommand)
                    }
                    val pkg = if (prompts.size == 1 && !historical) "example.persistence" else secondPackage
                    val message = if (secondPackage == null) "missing dependency" else "package $pkg does not exist"
                    return VerificationObservation(evidenceCommand, 1, prompts.size.toString().repeat(64),
                        "$workspacePath/$source:${prompts.size}: error: $message")
                }
            }
            val coder = object : ModelProvider by fixture.model {
                override fun bindingProfile() = fixture.model.bindingProfile().copy(model = "gpt-oss:120b", configuration = mapOf(
                    "protocol" to "OLLAMA_NATIVE", "input.format" to MODEL_INPUT_FORMAT_GPT_OSS_HARMONY, "input.format.date" to "2026-11-26",
                ))
                override suspend fun executeStructured(
                    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, format: ModelResponseFormat,
                ): ModelGeneration {
                    prompts += prompt
                    if (reviseCall && prompts.size == 3) {
                        val current = codingEnvelope(prompt).getValue("currentRevision").jsonPrimitive.content
                        val files = listOf(
                            BoundedCodingToolOperation("CREATE_FILE", source, """
                                package example;
                                public class Service {
                                    public Object configuration() { return new org.gradle.wrapper.WrapperConfiguration(); }
                                }
                            """.trimIndent()),
                            BoundedCodingToolOperation("CREATE_FILE", "src/test/java/example/ServiceTest.java", """
                                package example;
                                public class ServiceTest {
                                    @org.junit.Test public void configuration() {
                                        org.junit.Assert.assertNotNull(new Service().configuration());
                                    }
                                }
                            """.trimIndent()),
                        )
                        return ModelGeneration(Json.encodeToString(BoundedCodingToolBatch("Use verified call", current, files)), 100, 100)
                    }
                    if (legacy && prompts.size == 3) return ModelGeneration("{}", 100, 50)
                    if (prompts.size > 1 && secondPackage == null) return ModelGeneration("{}", 100, 50)
                    val files = fixture.model.initialFiles.map {
                        BoundedCodingToolOperation(if (it.action == GreenfieldFileAction.MODIFY) "REWRITE_FILE" else "CREATE_FILE",
                            it.path, content = if (it.path == "build.gradle.kts") "plugins { java }\n" else "// rejected source at ${it.path} ${prompts.size}\n")
                    }
                    val current = codingEnvelope(prompt).getValue("currentRevision").jsonPrimitive.content
                    return ModelGeneration(Json.encodeToString(BoundedCodingToolBatch("Implement slice", current, files)), 100, 50)
                }
            }
            val worker = CodingWorkerService(fixture.workspace, listOf(coder), workerStore = executions,
                workspaceGateway = gateway, repositoryAnalysis = analysis)
            val failed = worker.tick(run.runId)
            assertEquals(CodingWorkerTickStatus.VERIFICATION_FAILED, failed.status, failed.diagnostic)
            val revision = requireNotNull(failed.execution?.result?.revision)
            if (secondPackage == "example.other") {
                val snapshot = fixture.workspace.snapshot(MESSAGE_READY)
                val genesis = requireNotNull(snapshot.projectGenesis.single().revision)
                val build = snapshot.workflowRuns.single().evidence.single { it.kind == "BUILD" }
                val criterion = requireNotNull(run.workDefinition).definition.acceptanceCriteria.first()
                val control = PurposeDependencyControl("optional provider", build.kind, build.command)
                val claim = PurposeClaimDefinition("behavior", genesis.experience.productPromise, criterion.description,
                    "TEST", criterion.verification, "isolated environment", dependencyControl = control)
                ProjectCompletionAuthorityService(FileProjectCompletionAuthorityStore(fixture.directory))
                    .recordContract(genesis, listOf(claim))
            }
            assertEquals(RepositoryIntelligenceRunEnsureStatus.READY, intelligence.ensure(run.runId).status)
            val retry = worker.tick(run.runId)
            if (secondPackage != null) {
                assertEquals(CodingWorkerTickStatus.VERIFICATION_FAILED, retry.status, retry.diagnostic)
                assertEquals(RepositoryIntelligenceRunEnsureStatus.READY, intelligence.ensure(run.runId).status)
                val pilot = PilotService(fixture.workspace, analysis, operationMode = OrchardOperationMode.PILOTED, codingWorker = worker)
                val status = pilot.status()
                if (secondPackage == "example.other") {
                    val recorded = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single()
                    val observation = recorded.purposeObservations.single()
                    val check = recorded.evidence.single { it.evidenceId == observation.evidenceId }
                    assertEquals(retry.execution?.result?.revision, check.revision)
                    assertEquals(check.command, observation.nextCheck)
                    assertEquals(plan.hash, observation.planHash)
                    assertNull(observation.pair)
                    assertNull(status.compileReview)
                    assertEquals("retry-coding-worker", status.authorizedActions.single().id)
                    return
                }
                val review = assertNotNull(status.compileReview)
                assertEquals(plan.hash, review.executionPlanHash)
                assertEquals(source, review.path)
                assertEquals(listOf(revision, retry.execution?.result?.revision), review.failedChecks.map { it.revision })
                assertNull(status.compileTrace)
                val decision = pilot.status(trace = PilotTraceLevel.DECISION)
                val detailed = pilot.status(trace = PilotTraceLevel.DIAGNOSTIC)
                assertEquals(status.scorecard, detailed.scorecard)
                assertEquals(status.authorizedActions, detailed.authorizedActions)
                assertEquals(status.disallowedActions, decision.disallowedActions)
                assertTrue(assertNotNull(decision.compileTrace).attempts.all { it.promptHash == null })
                val traces = assertNotNull(detailed.compileTrace).attempts
                assertEquals(review.failedChecks.map { it.evidenceId }, traces.map { it.evidenceId })
                assertTrue(traces.all { it.promptHash != null && it.inputTokens != null })
                assertTrue(Json.encodeToString(status).length < Json.encodeToString(decision).length)
                assertTrue(Json.encodeToString(decision).length < Json.encodeToString(detailed).length)
                if (legacy) {
                    assertEquals("ACTION_REQUIRED", status.state)
                    assertEquals("inspect-compile-classpath", status.authorizedActions.single().id)
                    assertNull(worker.inspectCompileCapability(run.runId, CompileInspectionRequest("stale")))
                    val request = CompileInspectionRequest(assertNotNull(review.inspectionBasis))
                    val inspected = assertNotNull(worker.inspectCompileCapability(run.runId, request))
                    assertEquals("CONTRADICTED", inspected.packageDecision)
                    assertEquals("REPLAN", inspected.dependencyDecision?.name)
                    assertEquals(DependencyAction.RESTORE_CAPABILITY, inspected.dependencyObjective?.action)
                    assertTrue(plan.content.operations.single { it.path == source }.order in inspected.suspendedOrders)
                    assertEquals(inspected, worker.inspectCompileCapability(run.runId, request))
                    val reservation = assertNotNull(run.context.workspaceReservation)
                    val failedRevision = inspected.failedChecks.last().revision
                    gateway.restoreTree(reservation.path, failedRevision, reservation.baseRevision, run.runId)
                    assertTrue(fixture.workspace.compileSourceCurrent(run.runId, reservation, failedRevision))
                    assertTrue(!fixture.workspace.compileSourceCurrent(run.runId, reservation, revision))
                    assertEquals("DISCOVER", pilot.status().scorecard?.recovery)
                    val propose = pilot.status().authorizedActions.single()
                    assertEquals("discover-compile-alternatives", propose.id)
                    val discoveryBasis = propose.requestBody.getValue("basis").jsonPrimitive.content
                    fixture.model.apiCheck = when {
                        noMatch -> com.orchard.backend.agent.JavaApiCheck(source, "java.lang.String", "INSTANCE",
                            "unknownMethod", emptyList(), "int")
                        historical -> com.orchard.backend.agent.JavaApiCheck(source, "java.util.logging.Logger", "STATIC",
                            "getLogger", listOf("java.lang.String"), "java.util.logging.Logger")
                        verified -> com.orchard.backend.agent.JavaApiCheck(source, "org.gradle.wrapper.WrapperConfiguration",
                            "CONSTRUCTOR", "", emptyList(), "org.gradle.wrapper.WrapperConfiguration")
                        else -> com.orchard.backend.agent.JavaApiCheck(source, "java.net.URI", "STATIC",
                            "create", listOf("java.lang.String"), "java.net.URI")
                    }
                    fixture.model.initialFiles = fixture.model.initialFiles.filter { it.path == source }.map {
                        it.copy(purpose = "Use ${fixture.model.apiCheck.owner} for the required behavior.",
                            compilePackages = if (invalidAlternative) listOf("example.other") else emptyList(),
                            alternatives = if (invalidAlternative) listOf(PackageAlternative("example.other",
                                if (verified) "org.gradle.wrapper" else "example.absent")) else emptyList())
                    }
                    val planner = DefinitionIntelligenceService(fixture.workspace, fixture.model)
                    assertNull(worker.proposeCompileSuccessor(run.runId, "stale", planner))
                    if (historical) {
                        val link = assertNotNull(inspected.successor)
                        val item = assertNotNull(fixture.workspace.prepareCompileSuccessor(link))
                        val initial = fixture.workspace.modelExecutions(run.context.workItemId).last()
                        val previous = assertNotNull(fixture.workspace.recordModelExecution(
                            com.orchard.backend.workspace.ModelExecutionObservationDraft(
                                initial.profile, initial.binding, initial.workflowStepId, item, initial.envelopeHash,
                                initial.promptHash, initial.outputHash, 64, 64, 100, false,
                            )))
                        assertNull(worker.proposeCompileSuccessor(run.runId, discoveryBasis, planner))
                        val action = pilot.status().authorizedActions.single()
                        assertEquals("discover-compile-alternatives", action.id)
                        val probe = action.requestBody.getValue("basis").jsonPrimitive.content
                        val calls = fixture.model.filePlanCalls
                        val checked = assertNotNull(worker.proposeCompileSuccessor(run.runId, probe, planner))
                        assertEquals("CHECKS_RECORDED", checked.status.name, checked.diagnostic)
                        val reconciled = assertNotNull(pilot.status().compileReview)
                        assertEquals("java.util.logging.Logger", reconciled.compiledAlternative, reconciled.diagnostic)
                        assertEquals(AttentionDecision.RETAIN, reconciled.discoveryTransition?.decision)
                        assertTrue(assertNotNull(reconciled.discoveryTransition).changedOrders.isNotEmpty())
                        assertNull(reconciled.blockedPrerequisite)
                        assertNull(worker.proposeCompileSuccessor(run.runId, probe, planner))
                        assertEquals(calls, fixture.model.filePlanCalls)
                        val updated = pilot.status().authorizedActions.single().requestBody.getValue("basis").jsonPrimitive.content
                        assertTrue(updated != probe)
                        val corrected = assertNotNull(worker.proposeCompileSuccessor(run.runId, updated, planner))
                        assertEquals("CREATED", corrected.status.name, corrected.diagnostic)
                        assertTrue("getLogger" in fixture.model.lastPlanPrompt)
                        assertTrue("nonexistentMethod" !in fixture.model.lastPlanPrompt)
                        assertTrue("compileArtifacts" !in fixture.model.lastPlanPrompt)
                        assertTrue(assertNotNull(reconciled.reconciliationHash) in fixture.model.lastPlanPrompt)
                        assertNull(worker.proposeCompileSuccessor(run.runId, updated, planner))
                        fixture.reload()
                        val retained = assertNotNull(fixture.workspace.compileSuccessorContext(item, link))
                        assertEquals(reconciled.reconciliationHash, retained.reconciliation?.hash)
                        val history = fixture.workspace.compilePlanningHistory(link)
                        assertEquals(previous, history.first())
                        assertEquals(3, history.size)
                        assertEquals(listOf(CapabilityDecision.CONTRADICTED, CapabilityDecision.SUPPORTED),
                            retained.reconciliation?.outcomes)
                        assertNull(retained.correctionBasis(history))
                        assertEquals(2, prompts.size)
                        return
                    }
                    val priorCalls = fixture.model.filePlanCalls
                    val checked = assertNotNull(worker.proposeCompileSuccessor(run.runId, discoveryBasis, planner))
                    assertEquals("CHECKS_RECORDED", checked.status.name, checked.diagnostic)
                    assertNull(worker.proposeCompileSuccessor(run.runId, discoveryBasis, planner))
                    assertEquals(priorCalls, fixture.model.filePlanCalls)
                    if (noMatch) {
                        val stopped = pilot.status()
                        assertEquals("OWNER_REVIEW", stopped.scorecard?.recovery)
                        assertNull(stopped.compileReview?.compiledAlternative)
                        assertTrue(stopped.authorizedActions.isEmpty())
                        assertEquals(2, prompts.size)
                        return
                    }
                    val draft = pilot.status().authorizedActions.single()
                    assertEquals("propose-compile-successor", draft.id)
                    val basis = draft.requestBody.getValue("basis").jsonPrimitive.content
                    if (reviseCall) {
                        val check = fixture.model.apiCheck
                        val reason = DependencyJustification(check.packageName, 0, "Construct configuration",
                            "Configuration cannot be created", check)
                        val replacement = fixture.model.initialFiles.single().copy(compilePackages = listOf(check.packageName),
                            justifications = listOf(reason))
                        fixture.model.initialFiles = listOf(replacement.copy(justifications = listOf(
                            reason.copy(check = check.copy(operation = "STATIC", member = "missingFactory")))))
                        val rejected = assertNotNull(worker.proposeCompileSuccessor(run.runId, basis, planner))
                        assertEquals("INVALID_OUTPUT", rejected.status.name)
                        val blocked = pilot.status()
                        assertEquals(DependencyAction.REVISE_IMPLEMENTATION, blocked.compileReview?.plannerObjective?.action)
                        assertNull(worker.proposeCompileSuccessor(run.runId, basis, planner))
                        fixture.model.initialFiles = listOf(replacement)
                    }
                    val currentBasis = pilot.status().authorizedActions.single().requestBody.getValue("basis").jsonPrimitive.content
                    val result = assertNotNull(worker.proposeCompileSuccessor(run.runId, currentBasis, planner))
                    if (reviseCall) {
                        assertTrue("missingFactory" in fixture.model.lastPlanPrompt)
                        assertNull(worker.proposeCompileSuccessor(run.runId, currentBasis, planner))
                    }
                    if (invalidAlternative) {
                        assertEquals("INVALID_OUTPUT", result.status.name)
                        val blocked = pilot.status()
                        assertEquals("UNAVAILABLE_PACKAGE", blocked.compileReview?.plannerRejection)
                        val finding = assertNotNull(blocked.compileReview?.blockedPrerequisite)
                        assertEquals("example.other", finding.prerequisite)
                        assertEquals(CapabilityDecision.CONTRADICTED, finding.decision)
                        assertEquals(inspected.inspectionHash, finding.evidenceHash)
                        assertEquals(run.workDefinition?.hash, finding.definitionHash)
                        assertEquals(run.workDefinition?.definition?.acceptanceCriteria?.indices?.toList(), finding.criterionIndexes)
                        val executionId = blocked.compileReview?.plannerExecutionId
                        assertNull(worker.proposeCompileSuccessor(run.runId, basis, planner))
                        if (verified) {
                            assertEquals(CapabilityDecision.SUPPORTED, finding.alternativeDecision)
                            assertEquals("REPLAN", blocked.scorecard?.recovery)
                            val updated = blocked.authorizedActions.single().requestBody.getValue("basis").jsonPrimitive.content
                            assertTrue(updated != basis)
                            fixture.model.initialFiles = fixture.model.initialFiles.map {
                                it.copy(compilePackages = listOf("org.gradle.wrapper"), alternatives = emptyList(),
                                    justifications = listOf(DependencyJustification("org.gradle.wrapper", 0,
                                        "Configure the wrapper", "The configuration cannot be constructed", fixture.model.apiCheck)))
                            }
                            val revised = assertNotNull(worker.proposeCompileSuccessor(run.runId, updated, planner))
                            assertEquals("CREATED", revised.status.name, revised.diagnostic)
                            assertTrue("example.other" in fixture.model.lastPlanPrompt && "WrapperConfiguration" in fixture.model.lastPlanPrompt)
                            assertNull(worker.proposeCompileSuccessor(run.runId, updated, planner))
                            assertEquals("accept-compile-successor", pilot.status().authorizedActions.single().id)
                            val proposal = revised.snapshot.definitionProposals.single { it.proposal.content.successorOfRunId == run.runId }.proposal
                            assertEquals(run.workDefinition?.definition?.acceptanceCriteria, proposal.content.definition.acceptanceCriteria)
                            fixture.reload()
                            val history = fixture.workspace.compilePlanningHistory(assertNotNull(proposal.content.definition.greenfieldDelivery?.successor))
                            assertEquals(3, history.size)
                            assertEquals(192, history.sumOf { it.inputTokens })
                            assertEquals(2, prompts.size)
                            return
                        }
                        assertEquals(CapabilityDecision.CONTRADICTED, finding.alternativeDecision)
                        fixture.reload()
                        val stored = fixture.workspace.modelExecutions().single { it.executionId == executionId }
                        assertEquals(finding, stored.prerequisites.single())
                        assertEquals("OWNER_REVIEW", blocked.scorecard?.recovery)
                        assertTrue(blocked.authorizedActions.isEmpty())
                        assertNull(worker.proposeCompileSuccessor(run.runId, basis, planner))
                        assertEquals(2, prompts.size)
                        return
                    }
                    assertEquals("CREATED", result.status.name, result.diagnostic)
                    assertNull(worker.proposeCompileSuccessor(run.runId, basis, planner))
                    val proposal = result.snapshot.definitionProposals.single { it.proposal.content.successorOfRunId == run.runId }.proposal
                    val revised = proposal.content.definition
                    assertEquals(run.workDefinition?.definition?.acceptanceCriteria, revised.acceptanceCriteria)
                    val link = assertNotNull(revised.greenfieldDelivery?.successor)
                    val context = assertNotNull(fixture.workspace.compileSuccessorContext(proposal.workItemId, link))
                    val test = GreenfieldFileOperation("src/integrationTest/java/example/ContentIT.java",
                        GreenfieldFileAction.CREATE, "Verify the lookup end to end.")
                    val prior = assertNotNull(context.definition.greenfieldDelivery)
                    val unwired = context.copy(definition = context.definition.copy(greenfieldDelivery = prior.copy(files = prior.files + test)))
                    val moved = unwired.successorFiles(fixture.model.initialFiles)
                    assertEquals(test.copy(path = "src/test/java/example/ContentIT.java"), moved.last())
                    val corrected = assertNotNull(unwired.definitionFor(moved).greenfieldDelivery)
                    assertNull(unwired.diagnostic(corrected))
                    assertNotNull(unwired.diagnostic(corrected.copy(files = moved.dropLast(1))))
                    assertNotNull(unwired.diagnostic(corrected.copy(files = moved.dropLast(1) + moved.last().copy(purpose = "Skip integration."))))
                    assertNotNull(unwired.diagnostic(corrected.copy(files = moved.dropLast(1) + moved.last().copy(path = "src/test/java/example/Other.java"))))
                    assertEquals("accept-compile-successor", pilot.status().authorizedActions.single().id)
                    assertEquals("INVALID_DEFINITION", fixture.workspace.acceptDefinitionProposal(proposal.proposalId,
                        expectedProposalHash = "stale").status.name)
                    val accepted = fixture.workspace.acceptDefinitionProposal(proposal.proposalId, expectedProposalHash = proposal.hash)
                    assertEquals("RECORDED", accepted.status.name)
                    val designAction = pilot.status().authorizedActions.single()
                    assertEquals("prepare-compile-design", designAction.id)
                    val design = fixture.workspace.recordDesignCandidate(Json.decodeFromString<com.orchard.backend.workspace.DesignSubmission>(
                        designAction.requestBody.toString(),
                    ))
                    assertEquals("admit-compile-design", pilot.status().authorizedActions.single().id)
                    fixture.workspace.admitDesign(assertNotNull(design.design).designId)
                    assertEquals("start-compile-successor", pilot.status().authorizedActions.single().id)
                    val started = fixture.workspace.startWorkflow(proposal.workItemId)
                    val successor = started.snapshot.workflowRuns.singleOrNull { it.runId != run.runId }
                    assertNotNull(successor, started.status.name)
                    assertEquals("ISOLATED", successor.context.workspaceReservation?.mode)
                    assertEquals(RepositoryIntelligenceRunEnsureStatus.READY, intelligence.ensure(successor.runId).status)
                    val compiled = analysis.tick(successor.runId)
                    assertEquals(RepositoryAnalysisTickStatus.PLAN_CREATED, compiled.status, compiled.diagnostic)
                    assertEquals(fixture.model.initialFiles.single().purpose, compiled.plan?.content?.operations?.single { it.path == source }?.instruction)
                    assertEquals(successor.runId, pilot.status().currentRun?.runId)
                    assertTrue(run.runId !in worker.eligibleRunIds())
                    assertEquals(2, prompts.size)
                    val next = worker.tick(successor.runId)
                    if (reviseCall) {
                        assertEquals(CodingWorkerTickStatus.CANDIDATE_COMPLETED, next.status, next.diagnostic)
                        val completed = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single { it.runId == successor.runId }
                        assertEquals("DONE", completed.state)
                        assertTrue(completed.evidence.all { it.passed && it.revision == next.execution?.result?.revision })
                        assertTrue(completed.evidence.any { it.kind == "TEST" && "1 executed, 0 failed" in it.summary })
                        assertEquals("2", codingEnvelope(prompts.last()).getValue("persistence").jsonObject.getValue("attemptsUsed").jsonPrimitive.content)
                        return
                    }
                    assertEquals(CodingWorkerTickStatus.INVALID_PROPOSAL, next.status, next.diagnostic)
                    val refreshed = codingEnvelope(prompts.last())
                    assertEquals("2", refreshed.getValue("persistence").jsonObject.getValue("attemptsUsed").jsonPrimitive.content)
                    assertFalse("attention" in refreshed)
                    assertTrue("compileCapabilities" in refreshed.getValue("report").jsonObject)
                    val dependencies = refreshed.getValue("report").jsonObject.getValue("prerequisites")
                    assertTrue("VERIFIED_DISCOVERY" in dependencies.toString())
                    assertTrue("java.net.URI" in dependencies.toString())
                    assertTrue(fixture.model.initialFiles.single().purpose in prompts.last())
                    assertTrue("Implement the content lookup." !in prompts.last())
                    return
                }
                val after = pilot.status()
                assertEquals("BLOCKED", after.state)
                assertTrue(after.authorizedActions.isEmpty())
                assertTrue(run.runId !in worker.eligibleRunIds())
                val before = worker.attempts()
                val stopped = worker.tick(run.runId)
                assertEquals(CodingWorkerTickStatus.PLAN_BLOCKED, stopped.status)
                assertEquals(after.currentOperation?.diagnostic, stopped.diagnostic)
                assertEquals(before, worker.attempts())
                assertEquals(after.compileReview, pilot.status().compileReview)
                assertEquals(2, prompts.size)
                return
            }
            assertEquals(CodingWorkerTickStatus.INVALID_PROPOSAL, retry.status, retry.diagnostic)
            val refreshed = codingEnvelope(prompts.last())
            val diagnostic = refreshed.getValue("priorRejectedCodingDiagnostic").jsonPrimitive.content
            assertTrue(revision in diagnostic && "missing dependency" in diagnostic && "rejected source at $source" in diagnostic, diagnostic)
            fun failedCheck(prompt: String) = codingEnvelope(prompt).getValue("report").jsonObject.getValue("failedCheck")
            assertEquals("null", failedCheck(prompts.first()).toString())
            assertTrue(revision in failedCheck(prompts.last()).jsonPrimitive.content)
            assertEquals(2, prompts.size)
        }
    }

    private fun promptContainsFailure(prompt: String, revision: String, outputHash: String): Boolean {
        val diagnostic = codingEnvelope(prompt).getValue("priorRejectedCodingDiagnostic").jsonPrimitive.content
        return GRADLE_MISSING_METHOD in diagnostic && revision in diagnostic && outputHash in diagnostic
    }

    private fun codingPaths(format: ModelResponseFormat): Set<String> =
        requireNotNull(format.schema).getValue("properties").jsonObject.getValue("operations").jsonObject
            .getValue("items").jsonObject.getValue("properties").jsonObject.getValue("path").jsonObject
            .getValue("enum").jsonArray.map { it.jsonPrimitive.content }.toSet()

    private fun codingEnvelope(prompt: String): JsonObject =
        Json.parseToJsonElement(prompt.substringAfter("Authoritative coding execution envelope:\n")).jsonObject

    @Test
    fun `admitted checks derive a scoped simplification without inventing a command or renewing a retry`() = runTest {
        verifyPurposeFeedback(dispatchWorker = false)
    }

    @Test
    fun `coding worker collects the admitted pair and exposes review without reopening delivery`() = runTest {
        verifyPurposeFeedback(dispatchWorker = true)
    }

    @Test
    fun `coding worker simplifies all direct consumers together and retains the original suite`() = runTest {
        verifyPurposeFeedback(dispatchWorker = true, shared = true)
    }

    private suspend fun verifyPurposeFeedback(dispatchWorker: Boolean, shared: Boolean = false) {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            val capability = "org.gradle.wrapper"
            val absence = AbsenceCheck(capability, "./gradlew verifyIsolation --no-daemon")
            fixture.model.absenceChecks = listOf(absence)
            repeat(7) { fixture.advance() }
            val libraries = junitLibraries()
            val prepared = fixture.admit(fixture.proposeBuild("""
                plugins { java }
                dependencies {
                    compileOnly(files("gradle/wrapper/gradle-wrapper.jar"))
                    testImplementation(files($libraries))
                }
                tasks.register("verifyIsolation") {
                    doLast { check(configurations.testRuntimeClasspath.get().files.none { it.name == "gradle-wrapper.jar" }) }
                }
            """.trimIndent()))
            assertEquals(ConversationOperationStatus.RECORDED, prepared.status, prepared.diagnostic)
            val owner = "org.gradle.wrapper.WrapperConfiguration"
            val storage = "src/main/java/example/Storage.java"
            if (shared) fixture.model.initialFiles += GreenfieldFileOperation(storage, GreenfieldFileAction.CREATE,
                "Provide storage for the lookup service.")
            fixture.model.initialFiles = fixture.model.initialFiles.filterNot { it.path == "build.gradle.kts" }.map {
                if (!it.path.startsWith("src/main/")) it else it.copy(compilePackages = listOf(capability),
                    justifications = listOf(DependencyJustification(capability, 0, "Construct configuration",
                        "Configuration unavailable", JavaApiCheck(it.path, owner, "CONSTRUCTOR", "", emptyList(), owner))))
            }
            fixture.advance()
            val run = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single()
            val contract = assertNotNull(run.purposeContract)
            val claim = contract.claims.single()
            val control = assertNotNull(claim.dependencyControl)
            assertEquals(capability, control.capability)
            assertEquals(absence.verification, control.absenceMethod)
            assertTrue(run.workflow.evidenceContract.requirements.any {
                it.kind == control.absenceKind && it.verification == control.absenceMethod
            })
            val intelligence = RepositoryIntelligenceService(fixture.workspace, fixture.importer)
            assertEquals(RepositoryIntelligenceRunEnsureStatus.READY, intelligence.ensure(run.runId).status)
            val analysis = RepositoryAnalysisService(fixture.workspace, emptyList(), repositoryIntelligenceImporter = fixture.importer)
            val plan = assertNotNull(analysis.tick(run.runId).plan)
            val gateway = LocalCodingWorkspaceGateway()
            val path = assertNotNull(run.context.workspaceReservation).path
            val patch = CodingPatchProposal("Verify isolated lookup", listOf(
                CodingFileOperation("WRITE", "src/main/java/example/Service.java", """
                    package example;
                    public class Service {
                        private final java.util.Map<Integer, String> entries = ${if (shared) "Storage.create()" else "new java.util.HashMap<>()"};
                        public void store(int id, String value) { entries.put(id, value); }
                        public String lookup(int id) { return entries.get(id); }
                    }
                """.trimIndent()),
                CodingFileOperation("WRITE", "src/test/java/example/ServiceTest.java", """
                    package example;
                    public class ServiceTest {
                        @org.junit.Test public void lookup() {
                            Service service = new Service();
                            service.store(42, "sample");
                            org.junit.Assert.assertEquals("sample", service.lookup(42));
                            org.junit.Assert.assertNull(service.lookup(41));
                        }
                    }
                """.trimIndent()),
            ) + if (shared) listOf(CodingFileOperation("WRITE", storage, """
                package example;
                public class Storage {
                    public static java.util.Map<Integer, String> create() { return new java.util.HashMap<>(); }
                }
            """.trimIndent())) else emptyList())
            if (dispatchWorker) {
                var calls = 0
                val coder = object : ModelProvider by fixture.model {
                    override fun bindingProfile() = fixture.model.bindingProfile().copy(model = "gpt-oss:120b", configuration = mapOf(
                        "protocol" to "OLLAMA_NATIVE", "input.format" to MODEL_INPUT_FORMAT_GPT_OSS_HARMONY, "input.format.date" to "2026-11-26",
                    ))
                    override suspend fun executeStructured(
                        prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, format: ModelResponseFormat,
                    ): ModelGeneration {
                        val requiredPaths = codingPaths(format)
                        calls++
                        val current = codingEnvelope(prompt).getValue("currentRevision").jsonPrimitive.content
                        if (calls == 2) {
                            assertEquals(if (shared) setOf("src/main/java/example/Service.java", storage)
                                else setOf("src/main/java/example/Service.java"), requiredPaths)
                            assertTrue("unusedConfiguration" in prompt)
                            assertEquals("1", codingEnvelope(prompt).getValue("persistence").jsonObject.getValue("attemptsUsed").jsonPrimitive.content)
                        }
                        val files = patch.operations.filter { it.path in requiredPaths }.map {
                            val content = if (calls == 1 && it.path.startsWith("src/main/"))
                                requireNotNull(it.content).replaceFirst("{", "{\n    private $owner unusedConfiguration;")
                            else it.content
                            BoundedCodingToolOperation("CREATE_FILE", it.path, content)
                        }
                        return ModelGeneration(Json.encodeToString(BoundedCodingToolBatch("Verify lookup", current, files)), 100, 100)
                    }
                }
                val worker = CodingWorkerService(fixture.workspace, listOf(coder), repositoryAnalysis = analysis)
                val result = worker.tick(run.runId)
                assertEquals(CodingWorkerTickStatus.CANDIDATE_COMPLETED, result.status, result.diagnostic)
                val completed = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single()
                assertEquals("DONE", completed.state)
                val pair = assertNotNull(completed.purposeObservations.last().pair)
                assertEquals(2, completed.purposeObservations.size)
                val outcome = completed.evidence.single { it.evidenceId == pair.evidenceId }
                assertTrue("1 executed, 0 failed" in outcome.summary, outcome.summary)
                assertEquals(gateway.currentRevision(path), outcome.revision)
                val pilot = PilotService(fixture.workspace, analysis, operationMode = OrchardOperationMode.PILOTED, codingWorker = worker)
                val status = pilot.status(run.context.projectId)
                assertEquals("review-purpose-pair", status.authorizedActions.singleOrNull()?.id, status.state)
                assertEquals("IDLE", pilot.status().state)
                assertTrue(worker.eligibleRunIds().isEmpty())
                val reviewed = fixture.workspace.reviewPurpose(run.runId, PurposeReview(contract.hash, claim.claimId,
                    outcome.revision, pair.evidenceId, requireNotNull(pair.absenceEvidenceId), true, "owner"), plan)
                val after = reviewed.snapshot.workflowRuns.single()
                assertEquals(DependencyAction.SIMPLIFY, after.currentPurposeObjective(plan.hash)?.action)
                assertEquals(completed.state, after.state)
                assertEquals(completed.evidence, after.evidence)
                fun next() = pilot.status(run.context.projectId).authorizedActions.single()
                val propose = next()
                assertEquals("propose-dependency-successor", propose.id)
                val basis = propose.requestBody.getValue("basis").jsonPrimitive.content
                val planner = DefinitionIntelligenceService(fixture.workspace, fixture.model)
                val original = fixture.model.initialFiles
                val sources = original.filter { capability in it.compilePackages }
                fixture.model.initialFiles = sources.map { it.copy(
                    purpose = if (it.path == storage) "Create a map for stored entries." else "Implement lookup using existing storage.",
                    compilePackages = emptyList(), justifications = emptyList()) }
                val count = fixture.model.filePlanCalls
                assertNull(worker.proposeCompileSuccessor(run.runId, "stale", planner))
                val marker = Files.createFile(Path.of(path, "stale-review.txt"))
                assertNull(worker.proposeCompileSuccessor(run.runId, basis, planner))
                Files.delete(marker)
                val proposed = assertNotNull(worker.proposeCompileSuccessor(run.runId, basis, planner))
                assertEquals("CREATED", proposed.status.name, proposed.diagnostic)
                val proposal = proposed.snapshot.definitionProposals.single { it.proposal.content.successorOfRunId == run.runId }.proposal
                val delivery = assertNotNull(proposal.content.definition.greenfieldDelivery)
                assertEquals(original.map { prior -> fixture.model.initialFiles.singleOrNull { it.path == prior.path } ?: prior }, delivery.files)
                val link = assertNotNull(delivery.successor)
                assertEquals(sources.map { it.path }, link.affectedPaths)
                if (shared) {
                    val build = assertNotNull(fixture.workspace.rootInspectionBuild(run.context.projectId, delivery.basis))
                    var result = CapabilityDecision.UNRESOLVED
                    gateway.inspectRootGradle(path, build, { gateway.currentRevision(path) == outcome.revision },
                        omit = listOf(capability), candidatePaths = link.affectedPaths, reportControls = { result = it.single() })
                    assertEquals(CapabilityDecision.CONTRADICTED, result)
                }
                assertEquals(after.currentPurposeObjective(plan.hash), link.revisionObjective)
                val context = assertNotNull(fixture.workspace.compileSuccessorContext(proposal.workItemId, link))
                assertNotNull(context.diagnostic(delivery.copy(files = original)))
                if (shared) {
                    assertFailsWith<IllegalArgumentException> { context.successorFiles(fixture.model.initialFiles.take(1)) }
                    assertNotNull(context.diagnostic(delivery.copy(files = delivery.files.map {
                        if (it.path == storage) sources.single { source -> source.path == storage } else it
                    })))
                }
                assertNotNull(context.diagnostic(delivery.copy(files = delivery.files.dropLast(1))))
                assertNull(worker.proposeCompileSuccessor(run.runId, basis, planner))
                assertEquals(count + 1, fixture.model.filePlanCalls)
                assertEquals("accept-compile-successor", next().id)
                val accepted = fixture.workspace.acceptDefinitionProposal(proposal.proposalId, expectedProposalHash = proposal.hash)
                assertEquals("RECORDED", accepted.status.name)
                val design = next()
                assertEquals("prepare-compile-design", design.id)
                val candidate = fixture.workspace.recordDesignCandidate(Json.decodeFromString<com.orchard.backend.workspace.DesignSubmission>(
                    design.requestBody.toString()))
                assertEquals("admit-compile-design", next().id)
                fixture.workspace.admitDesign(assertNotNull(candidate.design).designId)
                assertEquals("start-compile-successor", next().id)
                val started = fixture.workspace.startWorkflow(proposal.workItemId)
                val successor = assertNotNull(started.snapshot.workflowRuns.singleOrNull { it.runId != run.runId }, started.status.name)
                assertEquals("ISOLATED", successor.context.workspaceReservation?.mode)
                assertEquals(RepositoryIntelligenceRunEnsureStatus.READY, intelligence.ensure(successor.runId).status)
                val compiled = analysis.tick(successor.runId)
                assertEquals(RepositoryAnalysisTickStatus.PLAN_CREATED, compiled.status, compiled.diagnostic)
                assertEquals(1, calls)
                val executed = worker.tick(successor.runId)
                assertEquals(CodingWorkerTickStatus.CANDIDATE_COMPLETED, executed.status, executed.diagnostic)
                val runs = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns
                val verified = runs.single { it.runId == successor.runId }
                assertEquals("DONE", verified.state)
                assertEquals(2, calls)
                val successorPath = requireNotNull(verified.context.workspaceReservation).path
                for (source in sources) {
                    assertTrue(owner in Files.readString(Path.of(path, source.path)))
                    assertTrue(owner !in Files.readString(Path.of(successorPath, source.path)))
                }
                val testPath = original.single { it !in sources }.path
                assertEquals(Files.readString(Path.of(path, testPath)),
                    Files.readString(Path.of(successorPath, testPath)))
                assertTrue(verified.evidence.all { it.passed && it.revision == executed.execution?.result?.revision })
                assertTrue(verified.evidence.any { it.command == control.absenceMethod })
                assertTrue(verified.evidence.any { "Compiled candidate main sources without providers of $capability" in it.summary })
                assertTrue(verified.evidence.any { it.command == claim.verificationMethod && "1 executed, 0 failed" in it.summary })
                assertEquals(after, runs.single { it.runId == run.runId })
                assertEquals("IDLE", pilot.status(run.context.projectId).state)
                fixture.reload()
                assertEquals(verified.evidence, fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single {
                    it.runId == successor.runId
                }.evidence)
                return
            }
            val revision = gateway.applyAndCommit(path, patch, 1).revision
            val result = gateway.executeVerification(path,
                gateway.parseVerificationCommand(control.absenceMethod), control.absenceMethod)
            assertEquals(0, result.exitCode, result.summary)
            val first = fixture.workspace.submitWorkerVerification(run.runId, EvidenceSubmission(
                control.absenceKind, revision, result.command, result.exitCode, result.outputHash, result.summary, "fixture"), plan)
            assertEquals(WorkflowMutationStatus.RECORDED, first.status)
            val capture = first.snapshot.workflowRuns.single().purposeObservations.single()
            assertTrue(first.snapshot.workflowRuns.single().observedOutcomeChecks(plan.hash, revision).isEmpty())
            assertEquals(claim.verificationMethod, capture.nextCheck)
            assertEquals(AttentionDecision.INVESTIGATE, capture.objective?.decision)
            val firstChange = assertNotNull(capture.transition)
            assertEquals(capture.objective?.suspendedOrders, firstChange.changedOrders)
            val worker = CodingWorkerService(fixture.workspace, listOf(fixture.model), repositoryAnalysis = analysis)
            val pilot = PilotService(fixture.workspace, analysis, operationMode = OrchardOperationMode.PILOTED, codingWorker = worker)
            assertTrue(pilot.status().authorizedActions.isEmpty())
            val outcome = gateway.executeVerification(path, gateway.parseVerificationCommand(claim.verificationMethod),
                claim.verificationMethod)
            assertEquals(0, outcome.exitCode, outcome.summary)
            assertEquals(1, assertNotNull(outcome.testExecution).executedTests)
            assertEquals(revision, gateway.currentRevision(path))
            val second = fixture.workspace.submitWorkerVerification(run.runId, EvidenceSubmission(claim.verificationKind,
                revision, outcome.command, outcome.exitCode, outcome.outputHash, outcome.summary, "fixture"), plan)
            val paired = second.snapshot.workflowRuns.single().purposeObservations.last()
            val pair = assertNotNull(paired.pair)
            val observedRun = second.snapshot.workflowRuns.single()
            val verifiedCheck = observedRun.observedOutcomeChecks(plan.hash, revision).single()
            assertEquals(claim.statement, verifiedCheck.statement)
            assertEquals(listOf(pair.evidenceId), verifiedCheck.evidenceIds)
            assertEquals(CapabilityDecision.SUPPORTED, verifiedCheck.decision)
            assertTrue(observedRun.observedOutcomeChecks("other-plan", revision).isEmpty())
            assertTrue(observedRun.observedOutcomeChecks(plan.hash, "other-revision").isEmpty())
            assertTrue(observedRun.copy(purposeObservations = emptyList()).observedOutcomeChecks(plan.hash, revision).isEmpty())
            val failedRun = observedRun.copy(evidence = observedRun.evidence.map {
                if (it.evidenceId == pair.evidenceId) it.copy(exitCode = 1, passed = false) else it
            })
            assertEquals(CapabilityDecision.CONTRADICTED, failedRun.observedOutcomeChecks(plan.hash, revision).single().decision)
            val pairChange = assertNotNull(paired.transition)
            assertEquals(firstChange.afterHash, pairChange.beforeHash)
            assertEquals(2, pairChange.objective?.evidenceReferences?.size)
            val status = pilot.status()
            assertEquals("ACTION_REQUIRED", status.state)
            val action = status.authorizedActions.single()
            assertEquals("review-purpose-pair", action.id)
            assertEquals("HUMAN_AUTHORITY", action.costClass)
            assertEquals(listOf("accepted", "authority"), action.requiredInputs)
            assertEquals("/api/workflow-runs/${run.runId}/purpose-reviews", action.path)
            val review = PurposeReview(contract.hash, claim.claimId, revision, pair.evidenceId,
                requireNotNull(pair.absenceEvidenceId), true, "owner")
            assertEquals(review, Json.decodeFromJsonElement<PurposeReview>(JsonObject(action.requestBody + mapOf(
                "accepted" to kotlinx.serialization.json.JsonPrimitive(true),
                "authority" to kotlinx.serialization.json.JsonPrimitive("owner"),
            ))))
            assertEquals(WorkflowMutationStatus.INVALID_RECORD,
                fixture.workspace.reviewPurpose(run.runId, review, plan.copy(hash = "stale")).status)
            val reviewed = fixture.workspace.reviewPurpose(run.runId, review, plan)
            assertEquals(WorkflowMutationStatus.RECORDED, reviewed.status)
            val updated = reviewed.snapshot.workflowRuns.single()
            val objective = assertNotNull(updated.currentPurposeObjective(plan.hash))
            assertEquals(DependencyAction.SIMPLIFY, objective.action)
            val transition = assertNotNull(updated.purposeReviews.single().transition)
            assertEquals(pairChange.afterHash, transition.beforeHash)
            assertEquals(objective.suspendedOrders, transition.changedOrders)
            assertTrue(transition.beforeHash != transition.afterHash)
            assertTrue(assertNotNull(fixture.workspace.modelExecutions(run.context.workItemId)
                .mapNotNull { it.dependencyTransition }.singleOrNull()).changedOrders.isNotEmpty())
            assertNull(updated.currentPurposeObjective("obsolete"))
            val pending = updated.purposeObservations.last().copy(claimId = "another-dimension", pair = null)
            val unresolved = updated.copy(purposeObservations = updated.purposeObservations + pending)
            assertEquals(DependencyAction.INVESTIGATE, unresolved.currentPurposeObjective(plan.hash)?.action)
            assertNull(unresolved.currentPurposeObjective(plan.hash, listOf(objective.suspendedOrders.max() + 1)))
            assertTrue(run.runId !in worker.eligibleRunIds())
            assertEquals(objective, pilot.status().dependencyObjective)
            assertTrue(pilot.status().authorizedActions.isEmpty())
            assertEquals(CodingWorkerTickStatus.PLAN_BLOCKED, worker.tick(run.runId).status)
            assertEquals(CodingWorkerTickStatus.PLAN_BLOCKED, worker.authorizeRetry(run.runId).status)
            assertTrue(worker.attempts().isEmpty())
            assertTrue(worker.executions().isEmpty())
            val conflicting = fixture.workspace.submitWorkerVerification(run.runId, EvidenceSubmission(
                control.absenceKind, revision, result.command, 1, "e".repeat(64), "Isolation failed", "fixture"), plan)
            assertEquals(WorkflowMutationStatus.RECORDED, conflicting.status)
            val changed = conflicting.snapshot.workflowRuns.single()
            val conflict = assertNotNull(changed.purposeObservations.last().transition)
            assertEquals(transition.afterHash, conflict.beforeHash)
            assertEquals(AttentionDecision.INVESTIGATE, conflict.decision)
            assertEquals(conflict.objective, changed.currentPurposeObjective(plan.hash))
            assertTrue(pilot.status().authorizedActions.isEmpty())
            assertEquals(WorkflowMutationStatus.INVALID_RECORD, fixture.workspace.reviewPurpose(run.runId, review, plan).status)
            fixture.reload()
            val restored = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single()
            assertEquals(conflict.objective, restored.currentPurposeObjective(plan.hash))
            assertEquals(listOf(firstChange, pairChange, conflict), restored.purposeObservations.map { it.transition })
            assertEquals(verifiedCheck, restored.observedOutcomeChecks(plan.hash, revision).single())
            assertEquals(transition, restored.purposeReviews.single().transition)
        }
    }

    @Test
    fun `worker evidence pairs automatically without trusting a submitted producer or earlier acceptance`() = runTest {
        Fixture(graphAdmission = true).use { fixture ->
            repeat(8) { fixture.advance() }
            val snapshot = fixture.workspace.snapshot(MESSAGE_READY)
            val genesis = requireNotNull(snapshot.projectGenesis.single().revision)
            val run = snapshot.workflowRuns.single()
            val definition = requireNotNull(run.workDefinition).definition
            val basis = requireNotNull(definition.greenfieldDelivery).basis
            val criterion = definition.acceptanceCriteria.first()
            val control = PurposeDependencyControl("optional provider", "BUILD", "verify absence")
            val claim = PurposeClaimDefinition("behavior", genesis.experience.productPromise, criterion.description,
                "TEST", criterion.verification, "isolated environment", dependencyControl = control)
            val authority = ProjectCompletionAuthorityService(FileProjectCompletionAuthorityStore(fixture.directory))
            val contract = authority.recordContract(genesis, listOf(claim))
            val revision = basis.repositoryRevision
            authority.recordAcceptance(contract.hash, claim.claimId, revision, true, "owner")
            val absence = EvidenceSubmission(control.absenceKind, revision, control.absenceMethod, 0,
                "a".repeat(64), "Provider absent", "worker")
            val outcome = EvidenceSubmission(claim.verificationKind, revision, claim.verificationMethod, 0,
                "b".repeat(64), "Outcome observed", "worker")
            val external = fixture.workspace.submitEvidence(run.runId, absence)
            assertEquals(WorkflowMutationStatus.RECORDED, external.status)
            assertTrue(external.snapshot.workflowRuns.single().purposeObservations.isEmpty())
            val first = fixture.workspace.submitWorkerVerification(run.runId, outcome)
            assertEquals(WorkflowMutationStatus.RECORDED, first.status)
            val captured = first.snapshot.workflowRuns.single().purposeObservations.single()
            assertNull(captured.pair)
            assertEquals(control.absenceMethod, captured.nextCheck)
            assertEquals(CapabilityDecision.UNRESOLVED, fixture.workspace.outcomeChallenges(genesis.projectId, basis).single().decision)
            fixture.reload()
            val second = fixture.workspace.submitWorkerVerification(run.runId, absence)
            assertEquals(WorkflowMutationStatus.RECORDED, second.status)
            val observations = second.snapshot.workflowRuns.single().purposeObservations
            val pair = assertNotNull(observations.last().pair)
            assertNull(observations.last().nextCheck)
            assertEquals(captured.evidenceId, pair.evidenceId)
            assertEquals(observations.last().evidenceId, pair.absenceEvidenceId)
            assertEquals(CapabilityDecision.UNRESOLVED, fixture.workspace.outcomeChallenges(genesis.projectId, basis).single().decision)
            val review = PurposeReview(contract.hash, claim.claimId, revision, pair.evidenceId,
                requireNotNull(pair.absenceEvidenceId), true, "owner")
            assertEquals(WorkflowMutationStatus.INVALID_RECORD,
                fixture.workspace.reviewPurpose(run.runId, review.copy(evidenceId = 1), null).status)
            val reviewed = fixture.workspace.reviewPurpose(run.runId, review, null)
            assertEquals(WorkflowMutationStatus.RECORDED, reviewed.status)
            assertEquals(pair, reviewed.snapshot.workflowRuns.single().purposeReviews.single().pair)
            fixture.reload()
            assertEquals(WorkflowMutationStatus.RECORDED, fixture.workspace.reviewPurpose(run.runId, review, null).status)
            assertEquals(observations, fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single().purposeObservations)
            assertEquals(CapabilityDecision.CONTRADICTED, fixture.workspace.outcomeChallenges(genesis.projectId, basis).single().decision)
            assertEquals(2, authority.events().count { it.acceptance != null })
            val failed = fixture.workspace.submitWorkerVerification(run.runId, absence.copy(exitCode = 1))
            assertEquals(control.absenceMethod, failed.snapshot.workflowRuns.single().purposeObservations.last().nextCheck)
            assertEquals(CapabilityDecision.UNRESOLVED, fixture.workspace.outcomeChallenges(genesis.projectId, basis).single().decision)
        }
    }

    @Test
    fun `a root-only blueprint releases the first slice on the root scaffold`() = runTest {
        Fixture(graphAdmission = true).use { fixture ->
            val pilot = PilotService(fixture.workspace, conversationConductor = fixture.conductor, operationMode = OrchardOperationMode.PILOTED)
            assertEquals(
                "/api/conversation-objectives/${fixture.objectiveId}/continue",
                pilot.status(projectId = 1).authorizedActions.single().path,
            )
            assertTrue(pilot.status(projectId = 2).authorizedActions.isEmpty())
            repeat(8) { fixture.advance() }
            fixture.reload()
            val snapshot = fixture.workspace.snapshot(MESSAGE_READY)
            val blueprint = requireNotNull(snapshot.projectGenesis.single().revision?.blueprint)
            val repository = snapshot.repositories.getValue(1)
            val slice = requireNotNull(snapshot.workflowRuns.single().workDefinition?.definition?.greenfieldDelivery)
            val run = snapshot.workflowRuns.single()
            val contract = assertNotNull(run.purposeContract)
            assertEquals(run.context.purposeContractHash, contract.hash)
            assertEquals(slice.basis.genesisHash, contract.genesisHash)
            assertEquals(requireNotNull(run.workDefinition).definition.acceptanceCriteria.map { it.description }.sorted(),
                contract.claims.map { it.statement }.sorted())
            assertTrue(blueprint.modules.isEmpty())
            assertTrue(Files.notExists(Path.of(repository.path, "app")))
            assertEquals(LocalCodingWorkspaceGateway().currentRevision(repository.path), slice.basis.repositoryRevision)
            assertEquals(
                listOf("build.gradle.kts", "src/main/java/example/Service.java", "src/test/java/example/ServiceTest.java"),
                slice.files.map { it.path },
            )
            assertEquals(ProjectSetupStatus.HANDED_OFF, fixture.state().status)
        }
    }

    @Test
    fun `Gradle build preparation requires the approved LTS before inference and rechecks it before a build`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val approved = approvedJavaLtsMajor
            val remaining = fixture.state().remainingBuildAttempts
            for (compiler in listOf(approved - 1, approved + 1, null)) {
                fixture.releaseCompilerMajor = compiler
                val state = fixture.state()
                assertEquals(ProjectSetupStep.PREPARE_BUILD, state.step)
                assertEquals(ProjectSetupStatus.BLOCKED, state.status)
                assertEquals(remaining, state.remainingBuildAttempts)
                assertTrue("requires JDK $approved LTS" in state.diagnostic, state.diagnostic)
                val result = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
                assertEquals(ConversationOperationStatus.REJECTED, result.status)
                assertEquals(state.diagnostic, result.diagnostic)
            }
            assertTrue(PilotService(fixture.workspace, conversationConductor = fixture.conductor).status(1).authorizedActions.isEmpty())
            assertEquals(0, fixture.model.buildCalls)
            assertTrue(fixture.buildReceipts().isEmpty())

            fixture.releaseCompilerMajor = approved
            val pending = fixture.proposeBuild("plugins { java }\n")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, pending.status, pending.diagnostic)
            val prerequisite = assertNotNull(fixture.model.lastBuildInstructions?.frame?.activeBuild?.javaPrerequisite)
            assertEquals(approved, prerequisite.approvedLtsMajor)
            assertEquals(approved, prerequisite.activeReleaseCompilerMajor)

            fixture.releaseCompilerMajor = approved - 1
            val rejected = fixture.admit(pending)
            assertEquals(ConversationOperationStatus.REJECTED, rejected.status, rejected.diagnostic)
            assertTrue("requires JDK $approved LTS" in rejected.diagnostic, rejected.diagnostic)
            assertTrue(fixture.buildReceipts().isEmpty())
        }
    }

    @Test
    fun `non JVM build preparation does not require a Java compiler`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            fixture.model.toolchain = "node"
            fixture.releaseCompilerMajor = null
            repeat(7) { fixture.advance() }
            assertEquals(ProjectSetupStep.PREPARE_BUILD, fixture.state().step)
            assertEquals(ProjectSetupStatus.READY, fixture.state().status)
        }
    }

    @Test
    fun `build preparation accepts only files and pins the command before admission`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            assertEquals(ProjectSetupStep.PREPARE_BUILD, fixture.state().step)
            val snapshot = fixture.workspace.snapshot(MESSAGE_READY)
            val repository = snapshot.repositories.getValue(1)
            val scaffold = LocalCodingWorkspaceGateway().currentRevision(repository.path)
            val allowed = GreenfieldBuildFile("build.gradle.kts", "plugins { java }\n")
            for ((output, diagnostic) in listOf(
                """{"speechAct":"PROPOSE_DOMAIN_ACTION","payloadJson":"{}"}""" to "must contain only the files field",
                """{"files":[{"path":"build.gradle.kts","content":42}]}""" to "files[0] must contain only path and content strings",
                Json.encodeToString(GreenfieldBuildDraft(listOf(allowed.copy(path = "src/main/java/App.java")))) to
                    "outside the allowed build configuration",
            )) {
                val rejected = fixture.proposeBuildOutput(output)
                assertEquals(ConversationOperationStatus.REJECTED, rejected.status, rejected.diagnostic)
                assertTrue(diagnostic in rejected.diagnostic, rejected.diagnostic)
                assertEquals(rejected.diagnostic, rejected.projection?.messages?.last()?.content)
                assertEquals(ProjectSetupStep.PREPARE_BUILD, fixture.state().step)
                assertNull(fixture.state().commandId)
            }

            val pending = fixture.proposeBuild(allowed.content)
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, pending.status, pending.diagnostic)
            val command = requireNotNull(pending.projection).commands.last()
            val payload = Json.decodeFromString<GreenfieldBuildProposal>(command.proposal.payloadJson)
            assertEquals(CAPABILITY_PREPARE_GREENFIELD_BUILD, command.proposal.capabilityId)
            assertEquals(1, payload.projectId)
            assertEquals(snapshot.circuitDispatches.single().dispatch.workItemId, payload.workItemId)
            assertEquals(snapshot.projectGenesis.single().revision?.hash, payload.genesisHash)
            assertEquals(scaffold, payload.baseRevision)
            assertEquals(listOf(allowed), payload.files)
            assertNull(command.admission)
            assertTrue(fixture.buildReceipts().isEmpty())
            assertEquals(scaffold, LocalCodingWorkspaceGateway().currentRevision(repository.path))
            assertEquals(0, fixture.interpretations)
            assertEquals(4, fixture.model.buildCalls)
        }
    }

    @Test
    fun `a repair tests the active compiler and receives the observation without spending a build attempt`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val failed = fixture.admit(fixture.proposeBuild(failedBuildScript("build readiness fixture failed")))
            assertEquals(ConversationOperationStatus.REJECTED, failed.status, failed.diagnostic)
            val failedReceipt = fixture.buildReceipts().single()
            val remaining = fixture.state().remainingBuildAttempts
            val currentMajor = Runtime.version().feature()
            val requestedMajor = currentMajor + 1
            fixture.model.buildOutputs.add(hypothesisDraft(requestedMajor))
            fixture.model.buildOutputs.add(buildDraft("plugins { java }\n"))

            val result = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, result.status, result.diagnostic)
            val (initial, followUp) = fixture.model.buildRequests.takeLast(2)
            assertNull(initial.hypothesisObservation)
            val observation = assertIs<GreenfieldBuildHypothesisObservation.ActiveCompiler>(followUp.hypothesisObservation)
            assertEquals(GreenfieldBuildHypothesisOutcome.REFUTED, observation.outcome)
            assertEquals(requestedMajor, observation.requestedCompilerMajor)
            assertEquals(currentMajor, observation.observedCompilerMajor)
            assertEquals(initial.frame.hash, observation.frameHash)
            assertEquals(initial.frame, followUp.frame)
            assertEquals(initial.previousFiles, followUp.previousFiles)
            assertEquals(failedReceipt.hash, followUp.frame.activeBuild.failedEvidence?.receiptHash)
            val projection = assertNotNull(result.projection)
            val command = projection.commands.last()
            assertNull(command.admission)
            val payload = Json.decodeFromString<GreenfieldBuildProposal>(command.proposal.payloadJson)
            assertEquals(observation.frameHash, payload.attentionFrameHash)
            assertEquals(listOf(failedReceipt), fixture.buildReceipts())
            assertEquals(remaining, fixture.state().remainingBuildAttempts)
            val activity = projection.activities.single { it.authorityType == "GREENFIELD_BUILD_HYPOTHESIS" }
            assertEquals(observation.frameHash, activity.authorityId)
            assertEquals(observation.hash, activity.authorityHash)
            fixture.reload()
            assertTrue(activity in assertNotNull(fixture.conductor.projection(projection.conversation.conversationId)).activities)
        }
    }

    @Test
    fun `a Gradle linkage failure does not prove the suggested plugin caused it`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val pluginCheck = """{"checkGradlePluginCompatibility":{"pluginId":"io.spring.dependency-management","pluginVersion":"1.1.4"}}"""
            val unavailable = fixture.proposeBuildOutput(pluginCheck)
            assertEquals(ConversationOperationStatus.REJECTED, unavailable.status)
            assertTrue("No hypothesis check is available" in unavailable.diagnostic)

            val missing = "void org.gradle.api.example.OtherApi.configure()"
            val failed = fixture.admit(fixture.proposeBuild(failedBuildScript("'$missing'")))
            assertEquals(ConversationOperationStatus.REJECTED, failed.status, failed.diagnostic)
            val receipt = fixture.buildReceipts().single()
            val remaining = fixture.state().remainingBuildAttempts
            val calls = fixture.model.buildCalls
            fixture.model.buildOutputs.add(buildDraft("plugins { java }\n"))
            val result = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, result.status, result.diagnostic)
            assertEquals(calls + 1, fixture.model.buildCalls)
            val initial = fixture.model.buildRequests.last()
            val observation = assertIs<GreenfieldBuildHypothesisObservation.GradleLinkage>(initial.hypothesisObservation)
            assertEquals(GreenfieldBuildHypothesisOutcome.UNKNOWN, observation.outcome)
            assertEquals(":assemble", observation.task)
            assertEquals(assertNotNull(receipt.gradleCompileEvidence).gradleVersion, observation.gradleVersion)
            assertEquals(missing, observation.missingApi)
            assertEquals(receipt.hash, observation.receiptHash)
            assertEquals(receipt.hash, initial.frame.activeBuild.failedEvidence?.receiptHash)
            assertEquals(initial.frame.hash, observation.frameHash)
            val activity = assertNotNull(result.projection).activities.single { it.authorityType == "GREENFIELD_BUILD_HYPOTHESIS" }
            assertEquals(observation.hash, activity.authorityHash)
            assertEquals(listOf(receipt), fixture.buildReceipts())
            assertEquals(remaining, fixture.state().remainingBuildAttempts)

            val uncheckedVersion = testGreenfieldBuildHypothesis(initial.frame,
                GreenfieldBuildResponse.CheckGradlePluginCompatibility("io.spring.dependency-management", "1.1.4"))
            assertEquals(GreenfieldBuildHypothesisOutcome.UNKNOWN, uncheckedVersion.outcome)
        }
    }

    @Test
    fun `a build hypothesis cannot include commands or request another probe on its follow-up turn`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val major = Runtime.version().feature()
            val invalid = fixture.proposeBuildOutput("""{"testHypothesis":{"activeCompilerMajor":$major,"command":"./gradlew assemble"}}""")
            assertEquals(ConversationOperationStatus.REJECTED, invalid.status)
            assertTrue("only a positive integer activeCompilerMajor" in invalid.diagnostic)
            assertTrue(assertNotNull(invalid.projection).activities.none { it.authorityType == "GREENFIELD_BUILD_HYPOTHESIS" })
            fixture.model.buildOutputs.add(hypothesisDraft(major))
            fixture.model.buildOutputs.add(hypothesisDraft(major + 1))

            val repeated = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.REJECTED, repeated.status)
            assertTrue("No hypothesis check is available" in repeated.diagnostic)
            assertEquals(GreenfieldBuildHypothesisOutcome.SUPPORTED, fixture.model.lastBuildInstructions?.hypothesisObservation?.outcome)
            assertEquals(1, assertNotNull(repeated.projection).activities.count { it.authorityType == "GREENFIELD_BUILD_HYPOTHESIS" })
            assertNull(fixture.state().commandId)
            assertTrue(fixture.buildReceipts().isEmpty())
        }
    }

    private fun hypothesisDraft(major: Int): String = """{"testHypothesis":{"activeCompilerMajor":$major}}"""

    @Test
    fun `receipt backed public research repairs a new syntax error without rewriting the draft`() = runTest {
        val researched = SpringBootBuildResearch("Documented Gradle and JDK support.", listOf(
            BuildResearchSource(SPRING_BOOT_PLUGIN_METADATA, "a".repeat(64)),
            BuildResearchSource(requirementsSource("7.23.4"), "b".repeat(64)),
        ), "7.23.4")
        val local = LocalCodingWorkspaceGateway()
        val gateway = object : CodingWorkspaceGateway by local {
            override fun executeVerification(workspacePath: String, command: VerificationCommand, evidenceCommand: String) =
                VerificationObservation(evidenceCommand, 1, "c".repeat(64), GRADLE_PLUGIN_FAILURE)
        }
        var researchCalls = 0
        Fixture(graphAdmission = true, buildReadiness = true, buildGateway = gateway, publicBuildResearch = { gradle, jdk ->
            assertEquals(approvedJavaLtsMajor, jdk)
            researchCalls++
            researched.copy(checkedGradle = gradle, checkedJdk = jdk)
        }).use { fixture ->
            repeat(7) { fixture.advance() }
            fun script(version: String) = """
                plugins {
                    id("org.springframework.boot") version "$version"
                    java
                }
            """.trimIndent()
            val initial = fixture.proposeBuild(script("3.2.5"))
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, initial.status, initial.diagnostic)
            assertEquals(0, researchCalls)
            assertEquals(ConversationOperationStatus.REJECTED, fixture.admit(initial).status)
            val receipt = fixture.buildReceipts().single()

            val check = """{"checkGradlePluginCompatibility":{"pluginId":"org.springframework.boot","pluginVersion":"3.2.5"}}"""
            val skipped = fixture.proposeBuild("plugins { java }\n")
            assertEquals(ConversationOperationStatus.REJECTED, skipped.status)
            assertTrue("requires checkGradlePluginCompatibility before file edits" in skipped.diagnostic)
            val malformed = fixture.proposeBuildOutput(check.replace("}}", ""","command":"./gradlew tasks"}}"""))
            assertEquals(ConversationOperationStatus.REJECTED, malformed.status)
            assertTrue("requires only an exact pluginId and pluginVersion" in malformed.diagnostic)
            fixture.model.buildOutputs.add(check)
            fixture.model.buildOutputs.add(buildDraft(script("3.3.0")))
            val unrelatedVersion = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.REJECTED, unrelatedVersion.status)
            assertTrue("must use the researched Spring Boot 7.23.4" in unrelatedVersion.diagnostic)
            assertEquals(1, researchCalls)

            val settings = GreenfieldBuildFile("settings.gradle.kts", "rootProject.name = \"researched-content\"")
            val corrected = script("7.23.4") + """

                dependencies {
                    implementation(platform("org.springframework.boot:spring-boot-dependencies:7.23.4"))
                    implementation("org.liquibase:liquibase-core")
                    runtimeOnly("com.h2database:h2")
                }
            """.trimIndent().let { "\n$it" }
            val bomLine = corrected.lineSequence().single { "implementation(platform" in it }
            val bomTypo = "$bomLine)"
            val rejectedRoot = GreenfieldBuildFile("build.gradle.kts", corrected.replace(bomLine, bomTypo))
            fixture.model.buildOutputs.add(check)
            fixture.model.buildOutputs.add(Json.encodeToString(GreenfieldBuildDraft(listOf(rejectedRoot, settings))))
            fixture.model.buildOutputs.add(Json.encodeToString(GreenfieldBuildResponse.SyntaxLine(bomLine)))
            val repaired = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, repaired.status, repaired.diagnostic)
            val (checkTurn, fileTurn, syntaxTurn) = fixture.model.buildRequests.takeLast(3)
            assertEquals(checkTurn.frame, syntaxTurn.frame)
            assertEquals(fileTurn.hypothesisObservation, syntaxTurn.hypothesisObservation)
            assertTrue(syntaxTurn.rejectedResearchDraftFiles.isEmpty())
            val feedback = requireNotNull(syntaxTurn.rejectedDraftDiagnostic)
            assertTrue(Regex("""build\.gradle\.kts:\d+:\d+: Kotlin DSL syntax error:""").containsMatchIn(feedback))
            val issue = assertNotNull(syntaxTurn.syntaxCorrection)
            assertEquals("build.gradle.kts", issue.path)
            assertEquals(bomTypo, issue.error.sourceLine)
            assertEquals(bomTypo.length, issue.error.column)
            assertEquals(corrected.lines().indexOf(bomLine) + 1, issue.error.line)
            val observation = assertIs<GreenfieldBuildHypothesisObservation.GradlePluginCompatibility>(
                syntaxTurn.hypothesisObservation,
            )
            assertEquals(researched.copy(checkedGradle = observation.gradleVersion, checkedJdk = approvedJavaLtsMajor),
                observation.publicResearch)
            val command = assertNotNull(repaired.projection).commands.last()
            assertNull(command.admission)
            val payload = Json.decodeFromString<GreenfieldBuildProposal>(command.proposal.payloadJson)
            assertEquals(observation.hash, payload.buildResearchObservationHash)
            assertEquals(listOf(rejectedRoot.copy(content = corrected), settings), payload.files)
            assertEquals(listOf(receipt), fixture.buildReceipts())
            assertEquals(2, researchCalls)

            assertEquals(ConversationOperationStatus.RECORDED, fixture.conductor.rejectCommand(
                command.proposal.commandId, RejectConversationCommandRequest(command.proposal.hash),
            ).status)
            val approval = requireNotNull(fixture.state().buildRepairBasisHash)
            val modelCalls = fixture.model.buildCalls
            fixture.model.buildOutputs.add(check)
            fixture.model.buildOutputs.add(buildDraft(rejectedRoot.content))
            val h2Line = corrected.lineSequence().single { """runtimeOnly("com.h2database:h2")""" in it }
            fixture.model.buildOutputs.add(Json.encodeToString(GreenfieldBuildResponse.SyntaxLine("$h2Line)")))
            val exhausted = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", approval)
            assertEquals(ConversationOperationStatus.REJECTED, exhausted.status)
            assertTrue("stopped on the same research basis" in exhausted.diagnostic)
            assertTrue("Kotlin DSL syntax error" in exhausted.diagnostic)
            assertEquals(modelCalls + 3, fixture.model.buildCalls)
            assertEquals(3, researchCalls)
            assertEquals(listOf(receipt), fixture.buildReceipts())
            fixture.reload()
            assertEquals(ProjectSetupStatus.BLOCKED, fixture.state().status)
        }
    }

    @Test
    fun `real Gradle script failure limits the worker to its reported line before verification`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val checkout = fixture.workspace.snapshot(MESSAGE_READY).repositories.getValue(1).path
            val gateway = LocalCodingWorkspaceGateway()
            val originalRevision = gateway.currentRevision(checkout)
            val failingLine = """val hasSources = layout.projectDirectory.dir("src/main/java").asFileTree.isNotEmpty()"""
            val script = "plugins { java }\n\n$failingLine\n"
            val settings = GreenfieldBuildFile("settings.gradle.kts", """rootProject.name = "line-repair"""")
            val initialFiles = listOf(GreenfieldBuildFile("build.gradle.kts", script), settings)
            fixture.model.buildOutputs.add(Json.encodeToString(GreenfieldBuildDraft(initialFiles)))
            val failed = fixture.admit(fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN"))
            assertEquals(ConversationOperationStatus.REJECTED, failed.status, failed.diagnostic)
            val receipt = fixture.buildReceipts().single()
            val issue = assertNotNull(receipt.gradleCompileEvidence?.scriptError, receipt.diagnostic)
            assertEquals("build.gradle.kts", issue.path)
            assertEquals(3, issue.error.line)
            assertEquals(failingLine, issue.error.sourceLine)
            assertTrue("Unresolved reference 'isNotEmpty'" in issue.error.message, issue.diagnostic)
            val apiEvidence = assertNotNull(receipt.gradleCompileEvidence?.scriptApiEvidence, receipt.diagnostic)
            assertEquals(receipt.gradleCompileEvidence?.gradleVersion, apiEvidence.gradleVersion)
            assertEquals("org.gradle.api.file.FileTree.isEmpty():boolean", apiEvidence.signature)
            assertEquals("!fileTree.isEmpty", apiEvidence.kotlinReplacement)

            fixture.reload()
            val replacement = """val hasSources = !layout.projectDirectory.dir("src/main/java").asFileTree.isEmpty"""
            fixture.model.buildOutputs.add(Json.encodeToString(GreenfieldBuildResponse.SyntaxLine(replacement)))
            val repaired = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, repaired.status, repaired.diagnostic)
            val focused = assertNotNull(fixture.model.lastBuildInstructions)
            assertEquals(issue, focused.lineCorrection)
            assertEquals(apiEvidence, focused.frame.activeBuild.failedEvidence?.gradleCompileEvidence?.scriptApiEvidence)
            assertEquals(receipt.candidateRevision, focused.frame.activeBuild.failedEvidence?.candidateRevision)
            assertEquals(receipt.hash, focused.frame.activeBuild.failedEvidence?.receiptHash)
            val command = assertNotNull(repaired.projection).commands.last().proposal
            val payload = Json.decodeFromString<GreenfieldBuildProposal>(command.payloadJson)
            assertEquals(listOf(initialFiles.first().copy(content = script.replace(failingLine, replacement)), settings), payload.files)
            assertEquals(listOf(receipt), fixture.buildReceipts())
            assertEquals(originalRevision, gateway.currentRevision(checkout))

            val accepted = fixture.admit(repaired)
            assertEquals(ConversationOperationStatus.RECORDED, accepted.status, accepted.diagnostic)
            val verified = fixture.buildReceipts().last()
            assertTrue(verified.passed, verified.diagnostic)
            val evidence = assertNotNull(verified.gradleCompileEvidence)
            assertEquals(":", evidence.observations.single().projectPath)
            assertEquals(listOf(":test"), evidence.testDiscovery?.observedTaskPaths)
            assertEquals(verified.candidateRevision, gateway.currentRevision(checkout))
            assertEquals(ProjectSetupStep.PLAN_FIRST_SLICE, fixture.state().step)
        }
    }

    @Test
    fun `worker reporting it cannot repair the Gradle line stops without spending a build attempt`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val failed = fixture.admit(fixture.proposeBuild("plugins { java }\nval hasSources = layout.projectDirectory.isNotEmpty()\n"))
            assertEquals(ConversationOperationStatus.REJECTED, failed.status, failed.diagnostic)
            val receipt = fixture.buildReceipts().single()
            val issue = assertNotNull(receipt.gradleCompileEvidence?.scriptError, receipt.diagnostic)
            assertTrue("Unresolved reference 'isNotEmpty'" in issue.error.message, issue.diagnostic)
            assertNull(receipt.gradleCompileEvidence?.scriptApiEvidence)
            fixture.model.buildOutputs.add(Json.encodeToString(
                GreenfieldBuildResponse.LineRepairBlocked("The missing definition requires an edit outside the reported line."),
            ))
            val stopped = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.REJECTED, stopped.status, stopped.diagnostic)
            assertTrue("missing definition requires an edit outside" in stopped.diagnostic)
            assertEquals(listOf(receipt), fixture.buildReceipts())
            fixture.reload()
            assertEquals(ProjectSetupStatus.BLOCKED, fixture.state().status)
        }
    }

    @Test
    fun `Gradle diagnostics without a probe report do not imply API evidence`() = runTest {
        val line = """val hasSources = layout.projectDirectory.dir("src/main/java").asFileTree.isNotEmpty()"""
        val column = line.indexOf("isNotEmpty") + 1
        val gateway = object : CodingWorkspaceGateway by LocalCodingWorkspaceGateway() {
            override fun executeVerification(workspacePath: String, command: VerificationCommand, evidenceCommand: String): VerificationObservation {
                val script = Path.of(workspacePath).toRealPath().resolve("build.gradle.kts").toUri()
                return VerificationObservation(evidenceCommand, 1, "c".repeat(64),
                    "e: $script:2:$column: Unresolved reference 'isNotEmpty'.")
            }
        }
        Fixture(graphAdmission = true, buildReadiness = true, buildGateway = gateway).use { fixture ->
            repeat(7) { fixture.advance() }
            val failed = fixture.admit(fixture.proposeBuild("plugins { java }\n$line\n"))
            assertEquals(ConversationOperationStatus.REJECTED, failed.status, failed.diagnostic)
            val receipt = fixture.buildReceipts().single()
            val evidence = assertNotNull(receipt.gradleCompileEvidence, receipt.diagnostic)
            assertEquals(line, evidence.scriptError?.error?.sourceLine)
            assertNull(evidence.scriptApiEvidence)
        }
    }

    @Test
    fun `a green assemble without compiler execution cannot release coding but a disposable compile can`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val path = fixture.workspace.snapshot(MESSAGE_READY).repositories.getValue(1).path
            val gateway = LocalCodingWorkspaceGateway()
            val scaffold = gateway.currentRevision(path)
            val skipped = fixture.admit(fixture.proposeBuild("""
                plugins { java }
                tasks.compileJava { enabled = false }
            """.trimIndent()))
            assertEquals(ConversationOperationStatus.REJECTED, skipped.status, skipped.diagnostic)
            assertTrue("Scaffold compiler proof is missing" in skipped.diagnostic, skipped.diagnostic)
            assertEquals(0, fixture.buildReceipts().single().exitCode)
            assertEquals(scaffold, gateway.currentRevision(path))
            assertEquals(ProjectSetupStep.PREPARE_BUILD, fixture.state().step)

            val pending = fixture.proposeBuild("""
                plugins { java }
                dependencies { implementation(files("gradle/wrapper/gradle-wrapper.jar")) }
                tasks.compileJava { options.release.set(17) }
            """.trimIndent())
            val build = assertNotNull(fixture.model.lastBuildInstructions?.frame?.activeBuild)
            val first = fixture.buildReceipts().single()
            assertEquals(first.gradleCompileEvidence, build.failedEvidence?.gradleCompileEvidence)
            assertTrue("Scaffold compiler proof is missing" in assertNotNull(build.failedEvidence).diagnostic)
            val accepted = fixture.admit(pending)
            assertEquals(ConversationOperationStatus.RECORDED, accepted.status, accepted.diagnostic)
            val receipt = fixture.buildReceipts().last()
            val proof = assertNotNull(receipt.gradleCompileEvidence)
            assertEquals(build.gradleCompileProbe, proof.requirement)
            val compiled = proof.observations.single()
            assertEquals(":", compiled.projectPath)
            assertEquals(approvedJavaLtsMajor, compiled.compilerMajor)
            assertEquals(proof.gradleVersion, compiled.gradleVersion)
            val testDiscovery = assertNotNull(proof.testDiscovery)
            assertEquals(listOf(":test"), testDiscovery.observedTaskPaths)
            assertTrue(testDiscovery.command.startsWith("./gradlew test --no-daemon "))
            assertTrue("--dry-run" in testDiscovery.command)
            val inspection = gateway.inspectGradle(fixture.workspace, receipt)
            assertEquals(17, inspection.observed.release)
            assertEquals(approvedJavaLtsMajor, inspection.observed.compilerMajor)
            val sourcePath = "src/main/java/example/Service.java"
            assertEquals(CapabilityDecision.SUPPORTED, inspection.capabilities.dependency(sourcePath, "org.gradle.wrapper").decision)
            assertEquals(CapabilityDecision.CONTRADICTED, inspection.capabilities.dependency(sourcePath, "example.persistence").decision)
            assertEquals(CapabilityDecision.UNRESOLVED,
                inspection.capabilities.dependency("src/main/java/example/Service.kt", "org.gradle.wrapper").decision)
            assertNull(inspection.sourceDiagnostic("src/test/java/example/ServiceTest.java"))
            assertNotNull(inspection.sourceDiagnostic("src/integrationTest/java/example/ServiceIT.java"))
            fixture.reload()
            val noProbe = object : CodingWorkspaceGateway by gateway {
                override fun executeVerification(workspacePath: String, command: VerificationCommand, evidenceCommand: String) =
                    error("Applicable inspection must survive restart.")
            }
            assertEquals(inspection, noProbe.inspectGradle(fixture.workspace, receipt))
            val planning = assertNotNull(fixture.workspace.greenfieldPlanningContext(assertNotNull(fixture.state().workItemId)))
            val file = GreenfieldFileOperation("src/main/java/example/Service.java", GreenfieldFileAction.CREATE, "Implement service")
            fun validate(pkg: String) = planning.diagnostic(assertNotNull(planning.definitionFor(
                listOf(file.copy(compilePackages = listOf(pkg))),
            ).greenfieldDelivery))
            assertTrue("Justify" in assertNotNull(validate("org.gradle.wrapper")))
            val legacy = assertNotNull(planning.definitionFor(
                listOf(file.copy(compilePackages = listOf("org.gradle.wrapper"))),
            ).greenfieldDelivery)
            assertNull(planning.diagnostic(legacy, persistedProposal = true))
            val wrongLanguage = legacy.copy(files = listOf(legacy.files.single().copy(path = "src/main/java/example/Service.kt")))
            assertTrue("unresolved" in assertNotNull(planning.diagnostic(wrongLanguage, persistedProposal = true)))
            val wrapper = "org.gradle.wrapper.WrapperConfiguration"
            val requiredCall = JavaApiCheck(file.path, wrapper, "CONSTRUCTOR", "", emptyList(), wrapper)
            val independentCall = JavaApiCheck(file.path, "java.net.URI", "STATIC", "create",
                listOf("java.lang.String"), "java.net.URI")
            val justification = DependencyJustification("org.gradle.wrapper", 0, "Create configuration",
                "Configuration cannot be created", requiredCall)
            val unnecessary = justification.copy(check = independentCall)
            val trials = gateway.challengeDependencies(fixture.workspace, planning, listOf(justification, unnecessary))
            assertEquals(listOf(CapabilityDecision.SUPPORTED, CapabilityDecision.CONTRADICTED), trials.map { it.trial.necessity })
            fun planFor(reason: DependencyJustification) = assertNotNull(planning.definitionFor(
                listOf(file.copy(compilePackages = listOf(reason.prerequisite), justifications = listOf(reason))),
            ).greenfieldDelivery)
            val evaluated = planning.copy(trials = trials)
            assertNull(evaluated.diagnostic(planFor(justification)))
            val authority = ProjectCompletionAuthorityService()
            val criterion = planning.definition.acceptanceCriteria.first()
            val control = PurposeDependencyControl(justification.prerequisite, "ISOLATION", "verify provider absent")
            val claim = PurposeClaimDefinition("behavior", planning.genesis.experience.productPromise,
                criterion.description, "ACCEPTANCE", criterion.verification, "public boundary", dependencyControl = control)
            val contract = authority.recordContract(planning.genesis, listOf(claim))
            val target = planning.basis.repositoryRevision
            authority.linkEvidence(contract.hash, claim.claimId, 1, claim.observationBoundary, absenceEvidenceId = 2)
            authority.recordAcceptance(contract.hash, claim.claimId, target, true, "owner")
            fun observed(id: Long, kind: String, method: String) = WorkflowEvent(id, 10,
                EvidenceRecord(id, kind, target, method, 0, "a".repeat(64), "Verified", "fixture", true, inspection.observedAt))
            val equivalent = authority.dependencyChallenges(contract.projectId, contract.genesisHash, target, listOf(
                observed(1, claim.verificationKind, claim.verificationMethod),
                observed(2, control.absenceKind, control.absenceMethod),
            )).single()
            val alternativeContext = evaluated.copy(challenges = listOf(equivalent),
                definition = evaluated.definition.copy(acceptanceCriteria = listOf(criterion)))
            val declared = alternativeContext.definition.copy(greenfieldDelivery = planFor(justification))
            val trigger = observed(1, claim.verificationKind, claim.verificationMethod)
            val captured = authority.observe(contract.projectId, contract.genesisHash, trigger.runId,
                requireNotNull(trigger.evidence), emptyList()) { challenge, before, after ->
                declared.observationTransition(challenge, planning.genesis.productIntent, null, before, after)
            }
            val objective = assertNotNull(captured.single().objective)
            assertEquals(AttentionDecision.INVESTIGATE, objective.decision)
            assertEquals(listOf(1), objective.suspendedOrders)
            assertEquals(listOf("evidence:1:${"a".repeat(64)}"), objective.evidenceReferences)
            assertTrue("REPLAN" in assertNotNull(alternativeContext.diagnostic(planFor(justification), persistedProposal = true)))
            assertTrue("REPLAN" in assertNotNull(alternativeContext.copy(trials = emptyList()).diagnostic(
                planFor(justification), verify = { error("Existing counterexample needs no new compiler trial") },
            )))
            assertNull(alternativeContext.copy(challenges = listOf(equivalent.copy(
                criterion = equivalent.criterion.copy(description = "Other outcome"),
            ))).diagnostic(planFor(justification)))
            val second = criterion.copy(description = "Preserve the result after restart", verification = "verify restart")
            val dimensions = alternativeContext.copy(definition = evaluated.definition.copy(
                acceptanceCriteria = listOf(criterion, second)))
            val partial = assertNotNull(dimensions.diagnostic(planFor(justification)))
            assertTrue("INVESTIGATE" in partial && second.description in partial, partial)
            val restart = equivalent.copy(criterion = second, claim = equivalent.claim.copy(method = "restart"),
                references = listOf("restart-evidence"))
            val firstFile = planFor(justification).files.single().copy(criterionIndexes = listOf(0))
            val otherPath = "src/main/java/example/Storage.java"
            val otherFile = firstFile.copy(path = otherPath, criterionIndexes = listOf(1), justifications = listOf(
                justification.copy(criterionIndex = 1, check = requiredCall.copy(path = otherPath))))
            val split = dimensions.definition.copy(greenfieldDelivery = planFor(justification).copy(files = listOf(firstFile, otherFile)))
            fun sharedObjective(other: Set<Long>) = assertNotNull(split.observationTransition(equivalent,
                planning.genesis.productIntent, null, emptyList(), listOf(equivalent, restart.copy(runIds = other)))?.objective)
            assertEquals(DependencyAction.INVESTIGATE, sharedObjective(setOf(11)).action)
            val joint = sharedObjective(setOf(10))
            assertEquals(DependencyAction.SIMPLIFY, joint.action)
            assertEquals(listOf(1, 2), joint.suspendedOrders)
            assertEquals(listOf(0, 1), joint.requirement.criterionIndexes)
            assertTrue("restart-evidence" in joint.evidenceReferences)
            val separate = dimensions.copy(challenges = listOf(equivalent, restart.copy(runIds = setOf(11))))
            assertTrue("INVESTIGATE" in assertNotNull(separate.diagnostic(planFor(justification))))
            val together = dimensions.copy(challenges = listOf(equivalent, restart))
            assertTrue("REPLAN" in assertNotNull(together.diagnostic(planFor(justification), onObjective = {
                assertEquals(listOf(0, 1), it.requirement.criterionIndexes)
                assertEquals(3, it.evidenceReferences.size)
            })))
            assertTrue("REPLAN: NECESSARY" in assertNotNull(evaluated.diagnostic(planFor(unnecessary))))
            val mandatory = evaluated.copy(definition = planning.definition.copy(constraints = listOf("Use org.gradle.wrapper")))
            assertTrue("OWNER_REVIEW" in assertNotNull(mandatory.diagnostic(planFor(unnecessary))))
            assertTrue("INVESTIGATE" in assertNotNull(evaluated.diagnostic(planFor(justification.copy(
                check = requiredCall.copy(operation = "STATIC", member = "changed"),
            )))))
            assertNotNull(evaluated.diagnostic(planFor(justification.copy(criterionIndex = -1)),
                verify = { error("Invalid criterion must not launch a probe") }))
            val ambiguous = trials.last().copy(trial = trials.first().trial)
            assertTrue("INVESTIGATE" in assertNotNull(planning.copy(trials = listOf(ambiguous))
                .diagnostic(planFor(unnecessary))))
            assertTrue("INVESTIGATE" in assertNotNull(planning.copy(trials = listOf(trials.first().copy(methodHash = "old")))
                .diagnostic(planFor(justification), persistedProposal = true)))
            fixture.reload()
            assertEquals(trials, noProbe.challengeDependencies(fixture.workspace, planning, listOf(justification, unnecessary)))
            assertTrue("lacks example.persistence" in assertNotNull(validate("example.persistence")))
            val required = planning.copy(definition = planning.definition.copy(constraints = listOf("Use example.persistence")))
            val challenged = file.copy(compilePackages = listOf("example.persistence"),
                alternatives = listOf(PackageAlternative("example.persistence", "org.gradle.wrapper")))
            val candidate = assertNotNull(required.definitionFor(listOf(challenged)).greenfieldDelivery)
            val blocked = required.diagnostic(candidate) {
                assertTrue(it.single().mandatory)
                assertEquals(CapabilityDecision.SUPPORTED, it.single().alternativeDecision)
            }
            assertTrue("build-owner review" in assertNotNull(blocked))
            val incomplete = planning.copy(inspection = inspection.copy(observed = inspection.observed.copy(complete = false)))
            assertTrue("unresolved" in assertNotNull(incomplete.diagnostic(candidate)))
            val invalid = candidate.copy(files = listOf(challenged.copy(criterionIndexes = listOf(-1))))
            assertNotNull(planning.diagnostic(invalid) { error("Invalid criterion must not become evidence") })
            assertEquals(CapabilityDecision.UNRESOLVED,
                inspection.copy(methodHash = "obsolete").capabilities.dependency(sourcePath, "org.gradle.wrapper").decision)
            assertTrue(receipt.checkoutVerified)
            assertEquals(receipt.candidateRevision, gateway.currentRevision(path))
            assertEquals(ProjectSetupStep.PLAN_FIRST_SLICE, fixture.state().step)
        }
    }

    @Test
    fun `successful compilation cannot promote a scaffold with disabled tests or unresolved test dependencies`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val path = fixture.workspace.snapshot(MESSAGE_READY).repositories.getValue(1).path
            val gateway = LocalCodingWorkspaceGateway()
            val scaffold = gateway.currentRevision(path)
            val expectations = listOf(
                "tasks.test { enabled = false }" to "does not schedule enabled Gradle Test tasks: :test",
                """repositories { flatDir { dirs("empty") } }
                    |dependencies { testRuntimeOnly("example:missing-scaffold-test-fixture:1") }
                """.trimMargin() to "missing-scaffold-test-fixture",
            )
            for ((script, diagnostic) in expectations) {
                val result = fixture.admit(fixture.proposeBuild("plugins { java }\n$script"))
                assertEquals(ConversationOperationStatus.REJECTED, result.status, result.diagnostic)
                assertTrue(diagnostic in result.diagnostic, result.diagnostic)
                val receipt = fixture.buildReceipts().last()
                assertEquals(0, receipt.exitCode)
                val evidence = assertNotNull(receipt.gradleCompileEvidence)
                assertEquals(":", evidence.observations.single().projectPath)
                assertTrue(assertNotNull(evidence.testDiscovery).exitCode != 0)
                assertEquals(scaffold, gateway.currentRevision(path))
                assertEquals(ProjectSetupStep.PREPARE_BUILD, fixture.state().step)
            }

            val result = fixture.admit(fixture.proposeBuild("""
                plugins { java }
                val testWork = tasks.register("testSetup") { doLast { error("The scaffold must not execute test work") } }
                tasks.test { dependsOn(testWork) }
            """.trimIndent()))
            assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
            val receipt = fixture.buildReceipts().last()
            assertEquals(listOf(":test"), receipt.gradleCompileEvidence?.testDiscovery?.observedTaskPaths)
            assertEquals(receipt.candidateRevision, gateway.currentRevision(path))
        }
    }

    @Test
    fun `an active LTS cannot substitute for the compiler requested by the candidate`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val otherMajor = if (approvedJavaLtsMajor == 21) 17 else 21
            val pending = fixture.proposeBuild("""
                plugins { java }
                java { toolchain { languageVersion.set(JavaLanguageVersion.of($otherMajor)) } }
            """.trimIndent())
            val result = fixture.admit(pending)
            assertEquals(ConversationOperationStatus.REJECTED, result.status, result.diagnostic)
            val receipt = fixture.buildReceipts().single()
            assertTrue(receipt.exitCode != 0, result.diagnostic)
            assertTrue(
                "it selected Java $otherMajor" in receipt.diagnostic ||
                    "languageVersion=$otherMajor" in receipt.diagnostic,
                receipt.diagnostic,
            )
            assertTrue(assertNotNull(receipt.gradleCompileEvidence).observations.isEmpty())
            assertEquals(ProjectSetupStep.PREPARE_BUILD, fixture.state().step)
        }
    }

    @Test
    fun `a root compiler does not prove the admitted Gradle subproject can compile`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true, gradleModule = "app").use { fixture ->
            repeat(7) { fixture.advance() }
            val rootJava = "plugins { java }\n"
            val settings = GreenfieldBuildFile("settings.gradle.kts", "rootProject.name = \"fixture\"\ninclude(\":app\")\n")
            val rejected = fixture.admit(fixture.proposeBuild(rootJava, settings))
            assertEquals(ConversationOperationStatus.REJECTED, rejected.status, rejected.diagnostic)
            assertTrue("requires a main compileJava task in Gradle project :app" in rejected.diagnostic, rejected.diagnostic)
            val appBuild = GreenfieldBuildFile("app/build.gradle.kts", rootJava)
            val appRepair = Json.encodeToString(GreenfieldBuildDraft(listOf(appBuild)))
            val accepted = fixture.admit(fixture.proposeBuildOutput(appRepair))
            assertEquals(ConversationOperationStatus.RECORDED, accepted.status, accepted.diagnostic)
            val evidence = assertNotNull(fixture.buildReceipts().last().gradleCompileEvidence)
            assertEquals(listOf(":app"), evidence.observations.map { it.projectPath })
        }
    }

    @Test
    fun `failed greenfield build survives restart and only a passing new candidate releases application coding`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val snapshot = fixture.workspace.snapshot(MESSAGE_READY)
            val first = snapshot.circuitDispatches.single().dispatch.workItemId
            val path = snapshot.repositories.getValue(1).path
            val git = LocalCodingWorkspaceGateway()
            val scaffold = git.currentRevision(path)
            assertEquals(ProjectSetupStep.PREPARE_BUILD, fixture.state().step)
            assertEquals(WorkflowStartStatus.WORK_DEFINITION_NOT_READY, fixture.workspace.startWorkflow(first).status)
            val failedPatch = failedBuildScript("build readiness fixture failed")
            val settings = GreenfieldBuildFile("settings.gradle.kts", "rootProject.name = \"feedback-fixture\"\n")
            val failed = fixture.admit(fixture.proposeBuild(failedPatch, settings))
            assertEquals(ConversationOperationStatus.REJECTED, failed.status, failed.diagnostic)
            val rejected = fixture.buildReceipts().single()
            assertTrue(rejected.command.startsWith("./gradlew assemble --no-daemon "))
            assertTrue("--init-script" in rejected.command)
            assertTrue(rejected.exitCode != 0 && "build readiness fixture failed" in rejected.diagnostic, rejected.diagnostic)
            assertEquals(scaffold, git.currentRevision(path))
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())

            fixture.reload()
            assertEquals(rejected, fixture.buildReceipts().single())
            assertEquals(ProjectSetupStep.PREPARE_BUILD, fixture.state().step)
            assertTrue(rejected.outputHash in fixture.state().diagnostic)
            assertEquals(WorkflowStartStatus.WORK_DEFINITION_NOT_READY, fixture.workspace.startWorkflow(first).status)
            val unchanged = fixture.proposeBuild(failedPatch)
            assertEquals(ConversationOperationStatus.REJECTED, unchanged.status)
            assertTrue("must change" in unchanged.diagnostic)
            val pending = fixture.proposeBuild("plugins { java }\n")
            val evidence = assertNotNull(fixture.model.lastBuildInstructions?.frame?.activeBuild?.failedEvidence)
            assertEquals(rejected.command, evidence.command)
            assertEquals(rejected.candidateRevision, evidence.candidateRevision)
            assertEquals(rejected.exitCode, evidence.exitCode)
            assertEquals(rejected.outputHash, evidence.outputHash)
            assertEquals(rejected.diagnostic, evidence.diagnostic)
            val command = requireNotNull(pending.projection).commands.last().proposal
            val reconstructed = Json.decodeFromString<GreenfieldBuildProposal>(command.payloadJson)
            assertEquals(rejected.hash, reconstructed.previousReceiptHash)
            assertEquals(settings, reconstructed.files.single { it.path == settings.path })
            assertEquals(scaffold, reconstructed.baseRevision)
            val repaired = fixture.admit(pending)
            assertEquals(ConversationOperationStatus.RECORDED, repaired.status, repaired.diagnostic)
            val accepted = fixture.buildReceipts().last()
            assertTrue(accepted.passed)
            assertTrue(rejected.candidateRevision != accepted.candidateRevision)
            assertEquals(accepted.candidateRevision, git.currentRevision(path))
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())

            fixture.reload()
            assertEquals(ProjectSetupStep.PLAN_FIRST_SLICE, fixture.state().step)
            val unexpected = Path.of(path, "unexpected-file.txt")
            Files.writeString(unexpected, "uncommitted")
            assertEquals(ProjectSetupStatus.BLOCKED, fixture.state().status)
            Files.delete(unexpected)
            fixture.model.initialFiles = fixture.model.initialFiles.filterNot { it.path == "build.gradle.kts" }
            fixture.advance()
            val run = fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.single()
            val delivery = requireNotNull(run.workDefinition?.definition?.greenfieldDelivery)
            assertEquals(accepted.hash, delivery.basis.buildReceiptHash)
            assertEquals(accepted.candidateRevision, run.context.repository.commitHash)
            assertTrue(delivery.files.none { it.path == "build.gradle.kts" })
            assertEquals(ProjectSetupStatus.HANDED_OFF, fixture.state().status)
            val intelligence = RepositoryIntelligenceService(fixture.workspace, fixture.importer).ensure(run.runId)
            assertEquals(RepositoryIntelligenceRunEnsureStatus.READY, intelligence.status, intelligence.message)
            val analysis = RepositoryAnalysisService(fixture.workspace, emptyList(), repositoryIntelligenceImporter = fixture.importer)
            val compiled = analysis.tick(run.runId)
            assertEquals(RepositoryAnalysisTickStatus.PLAN_CREATED, compiled.status, compiled.diagnostic)
            assertEquals(accepted.candidateRevision, compiled.plan?.baseRevision)
            assertEquals(delivery.files.map { it.path }, compiled.plan?.content?.operations?.map { it.path })
        }
    }

    @Test
    fun `one scoped build approval feeds back successive failures and waits for exact promotion`() = runTest {
        val integration = "The HTTP integration test must start with fresh H2 and run the real Liquibase migration."
        Fixture(graphAdmission = true, buildReadiness = true, refinedConstraint = integration).use { fixture ->
            fixture.model.architectureComponents = listOf(
                ArchitectureComponent("migration", "Migration", "Create and seed the content table.",
                    repositoryPaths = listOf("build.gradle.kts")),
                ArchitectureComponent("app", "Application", "Deliver the content service.",
                    dependsOn = listOf("migration"), repositoryPaths = listOf("build.gradle.kts")),
            )
            repeat(7) { fixture.advance() }
            val snapshot = fixture.workspace.snapshot(MESSAGE_READY)
            val path = snapshot.repositories.getValue(1).path
            val first = snapshot.circuitDispatches.single().dispatch.workItemId
            val git = LocalCodingWorkspaceGateway()
            val scaffold = git.currentRevision(path)
            val action = PilotService(fixture.workspace, conversationConductor = fixture.conductor)
                .status(1).authorizedActions.single { it.id == "run-greenfield-build-repair" }
            val approval = requireNotNull(action.requestBody["buildRepairBasisHash"]).jsonPrimitive.content
            assertEquals(approval, fixture.state().buildRepairBasisHash)
            assertEquals("MODEL_GREENFIELD_BUILD", action.costClass)
            val stale = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", "stale")
            assertEquals(ConversationOperationStatus.REJECTED, stale.status)
            assertEquals(0, fixture.model.buildCalls)

            val firstFailure = failedBuildScript("build readiness fixture failed in setup")
            val secondFailure = failedBuildScript("build readiness fixture failed after setup progressed")
            fixture.model.buildOutputs.addAll(listOf(firstFailure, firstFailure, secondFailure, "plugins { java }\n").map(::buildDraft))
            val checked = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", approval)
            assertEquals(ConversationOperationStatus.RECORDED, checked.status, checked.diagnostic)
            val receipts = fixture.buildReceipts()
            assertEquals(listOf(false, false, true), receipts.map { it.passed })
            assertEquals(3, receipts.map { it.patchHash }.distinct().size)
            val requests = fixture.model.buildRequests
            val frames = requests.map { it.frame }
            val initial = frames.first()
            val definition = snapshot.workDefinitions.single { it.workItemId == first }
            val genesis = requireNotNull(snapshot.projectGenesis.single().revision)
            val projection = requireNotNull(checked.projection)
            assertEquals(projection.objectives.single().hash, initial.objective.sourceHash)
            assertEquals(definition.hash, initial.definitionHash)
            assertEquals(genesis.hash, initial.genesisHash)
            assertEquals(listOf(integration), initial.constraints)
            assertEquals(initial.activeBuild.claimId, initial.deferredDelivery.requiresClaimId)
            assertEquals(genesis.components, initial.deferredDelivery.components)
            assertEquals(listOf("migration"), initial.deferredDelivery.components.single { it.componentId == "app" }.dependsOn)
            assertEquals(genesis.decisions, initial.deferredDelivery.decisions)
            assertEquals(definition.definition.acceptanceCriteria, initial.deferredDelivery.acceptanceCriteria)
            assertTrue(frames.all { it.deferredDelivery == initial.deferredDelivery && it.constraints == initial.constraints })
            assertEquals(listOf(null, receipts[0].outputHash, receipts[0].outputHash, receipts[1].outputHash),
                frames.map { it.activeBuild.failedEvidence?.outputHash })
            assertTrue("must change" in requireNotNull(requests[2].rejectedDraftDiagnostic))
            val commands = projection.commands.takeLast(3)
            assertEquals(listOf(null, receipts[0].hash, receipts[1].hash), commands.map {
                Json.decodeFromString<GreenfieldBuildProposal>(it.proposal.payloadJson).previousReceiptHash
            })
            assertEquals(listOf(frames[0].hash, frames[2].hash, frames[3].hash), commands.map {
                Json.decodeFromString<GreenfieldBuildProposal>(it.proposal.payloadJson).attentionFrameHash
            })
            assertEquals(frames[1].hash, frames[2].hash)
            assertEquals(3, frames.map { it.hash }.distinct().size)
            assertEquals(1, commands.map { it.proposal.sourceMessageHash }.distinct().size)
            assertTrue(commands.all { it.admission?.commandHash == it.proposal.hash })
            assertEquals(scaffold, git.currentRevision(path))
            assertEquals(WorkflowStartStatus.WORK_DEFINITION_NOT_READY, fixture.workspace.startWorkflow(first).status)

            fixture.reload()
            assertEquals(ProjectSetupStep.PROMOTE_BUILD, fixture.state().step)
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", approval).status)
            val promotion = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, promotion.status)
            val command = requireNotNull(promotion.projection).commands.last().proposal
            assertEquals(CAPABILITY_PROMOTE_GREENFIELD_BUILD, command.capabilityId)
            assertEquals(receipts.last().hash, Json.decodeFromString<GreenfieldBuildPromotion>(command.payloadJson).receiptHash)
            assertEquals(scaffold, git.currentRevision(path))
            assertEquals(ConversationOperationStatus.RECORDED, fixture.admit(promotion).status)
            assertEquals(receipts.last().candidateRevision, git.currentRevision(path))
            assertEquals(ProjectSetupStep.PLAN_FIRST_SLICE, fixture.state().step)
            assertEquals(4, fixture.model.buildCalls)
        }
    }

    @Test
    fun `a pending build cannot execute against a superseded objective Attention frame`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val build = fixture.proposeBuild("plugins { java }\n")
            val objective = requireNotNull(build.projection).objectives.single()
            val revised = fixture.conductor.controlObjective(fixture.objectiveId, ControlConversationObjectiveRequest(
                OBJECTIVE_CONTROL_SET_PRIORITY, objective.sourceMessageId, objective.sourceMessageHash,
                priority = 95, expectedObjectiveHash = objective.hash,
            ))
            assertEquals(ConversationOperationStatus.RECORDED, revised.status, revised.diagnostic)
            val rejected = fixture.admit(build)
            assertEquals(ConversationOperationStatus.REJECTED, rejected.status)
            assertTrue("Attention frame no longer matches" in rejected.diagnostic)
            assertTrue(fixture.buildReceipts().isEmpty())
            fixture.reload()
            assertEquals(ProjectSetupStatus.READY, fixture.state().status)
            val successor = fixture.proposeBuild("plugins { java }\n")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, successor.status, successor.diagnostic)
        }
    }

    @Test
    fun `repair exhaustion counts prior approved builds and preserves all failed checks`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val settings = GreenfieldBuildFile("settings.gradle.kts", "rootProject.name = \"feedback-fixture\"\n")
            val first = fixture.admit(fixture.proposeBuild(failedBuildScript("build readiness fixture failed"), settings))
            assertEquals(ConversationOperationStatus.REJECTED, first.status)
            val newBuild = GreenfieldBuildFile("build.gradle.kts", failedBuildScript("build readiness fixture failed again"))
            fixture.model.buildOutputs.add(Json.encodeToString(mapOf("files" to listOf(
                mapOf("path" to newBuild.path, "content" to newBuild.content),
                mapOf("path" to settings.path, "content" to null),
            ))))
            fixture.model.buildOutputs.add(buildDraft(failedBuildScript("build readiness fixture failed on final attempt")))
            assertEquals(2, fixture.state().remainingBuildAttempts)
            val repair = fixture.conductor.continueProjectSetup(
                fixture.objectiveId, "HUMAN", fixture.state().buildRepairBasisHash, allowVerifiedFeedbackRetry = true,
            )
            val command = requireNotNull(repair.projection).commands.takeLast(2).first().proposal
            assertEquals(listOf(newBuild), Json.decodeFromString<GreenfieldBuildProposal>(command.payloadJson).files)
            assertEquals(ConversationOperationStatus.REJECTED, repair.status)
            assertTrue("repair budget exhausted" in repair.diagnostic)
            fixture.reload()
            val receipts = fixture.buildReceipts()
            assertEquals(3, receipts.size)
            assertTrue(receipts.none { it.passed })
            assertEquals(3, receipts.map { it.outputHash }.distinct().size)
            val blocked = fixture.state()
            assertEquals(ProjectSetupStatus.BLOCKED, blocked.status)
            assertTrue("repair budget exhausted" in blocked.diagnostic && receipts.last().outputHash in blocked.diagnostic)
            assertEquals(ConversationOperationStatus.REJECTED, fixture.proposeBuild("plugins { java }").status)
            assertEquals(3, fixture.model.buildCalls)
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
        }
    }

    @Test
    fun `build repair uses its preapproved retry on new verified Gradle guidance`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val checkout = fixture.workspace.snapshot(MESSAGE_READY).repositories.getValue(1).path
            val gateway = LocalCodingWorkspaceGateway()
            val originalRevision = gateway.currentRevision(checkout)
            for (reason in listOf("first failed build", "second failed build")) {
                assertEquals(ConversationOperationStatus.REJECTED, fixture.admit(fixture.proposeBuild(failedBuildScript(reason))).status)
            }
            val failing = """val hasSources = layout.projectDirectory.dir("src/main/java").asFileTree.isNotEmpty()"""
            val fixed = """val hasSources = !layout.projectDirectory.dir("src/main/java").asFileTree.isEmpty"""
            val action = PilotService(fixture.workspace, conversationConductor = fixture.conductor, operationMode = OrchardOperationMode.PILOTED)
                .status(1).authorizedActions.single { it.id == "run-greenfield-build-repair" }
            val approval = Json.decodeFromJsonElement<ContinueProjectSetupRequest>(action.requestBody)
            assertTrue(approval.allowVerifiedFeedbackRetry)
            fixture.model.buildOutputs.addAll(listOf(buildDraft("plugins { java }\n$failing\n"), buildDraft(fixed)))
            val repair = fixture.conductor.continueProjectSetup(fixture.objectiveId, approval.actor, approval.buildRepairBasisHash,
                allowVerifiedFeedbackRetry = approval.allowVerifiedFeedbackRetry)
            assertEquals(ConversationOperationStatus.RECORDED, repair.status, repair.diagnostic)

            val receipts = fixture.buildReceipts()
            assertEquals(listOf(false, false, false, true), receipts.map { it.passed })
            val request = assertNotNull(fixture.model.lastBuildInstructions)
            assertEquals(listOf(failing), request.feedbackWindow?.lines)
            assertEquals(receipts[2].hash, request.frame.activeBuild.failedEvidence?.receiptHash)
            assertNotNull(request.frame.activeBuild.failedEvidence?.gradleCompileEvidence?.scriptApiEvidence)
            assertEquals(listOf(":test"), receipts.last().gradleCompileEvidence?.testDiscovery?.observedTaskPaths)
            assertEquals(originalRevision, gateway.currentRevision(checkout))
            fixture.reload()
            assertEquals(ProjectSetupStep.PROMOTE_BUILD, fixture.state().step)
            assertEquals(receipts, fixture.buildReceipts())
        }
    }

    @Test
    fun `build repair does not spend the preapproved retry on API guidance already supplied`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.admit(fixture.proposeBuild(failedBuildScript("first failed build"))).status)
            val failing = """val hasSources = layout.projectDirectory.dir("src/main/java").asFileTree.isNotEmpty()"""
            assertEquals(ConversationOperationStatus.REJECTED, fixture.admit(fixture.proposeBuild("plugins { java }\n$failing\n")).status)
            fixture.model.buildOutputs.add(Json.encodeToString(GreenfieldBuildResponse.SyntaxLine(
                failing.replace("hasSources", "containsSources"),
            )))
            val checked = fixture.conductor.continueProjectSetup(
                fixture.objectiveId, "HUMAN", fixture.state().buildRepairBasisHash, allowVerifiedFeedbackRetry = true,
            )
            assertEquals(ConversationOperationStatus.REJECTED, checked.status, checked.diagnostic)
            val receipts = fixture.buildReceipts()
            assertEquals(listOf(false, false, false), receipts.map { it.passed })
            val evidence = assertNotNull(receipts[1].gradleCompileEvidence?.scriptApiEvidence)
            assertEquals(evidence, receipts.last().gradleCompileEvidence?.scriptApiEvidence)
            assertEquals(3, fixture.model.buildCalls)
            assertEquals(ProjectSetupStatus.BLOCKED, fixture.state().status)
        }
    }

    @Test
    fun `exhausted Gradle build accepts one exact scoped continuation and requires separate promotion`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val checkout = fixture.workspace.snapshot(MESSAGE_READY).repositories.getValue(1).path
            val gateway = LocalCodingWorkspaceGateway()
            val originalRevision = gateway.currentRevision(checkout)
            for (reason in listOf("first failed build", "second failed build")) {
                assertEquals(ConversationOperationStatus.REJECTED, fixture.admit(fixture.proposeBuild(failedBuildScript(reason))).status)
            }
            val failing = """
                plugins { java }
                jar {
                    enabled = layout.projectDirectory.dir("src/main/java").asFileTree.isNotEmpty()
                }
            """.trimIndent()
            val settings = GreenfieldBuildFile("settings.gradle.kts", """rootProject.name = "feedback-continuation"""")
            val initialFiles = listOf(GreenfieldBuildFile("build.gradle.kts", failing), settings)
            val failed = fixture.admit(fixture.proposeBuild(failing, settings))
            assertEquals(ConversationOperationStatus.REJECTED, failed.status, failed.diagnostic)
            val receipts = fixture.buildReceipts()
            assertEquals(3, receipts.size)
            assertEquals(0, fixture.state().remainingBuildAttempts)
            assertEquals(ConversationOperationStatus.REJECTED, fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN").status)
            val pilot = PilotService(fixture.workspace, conversationConductor = fixture.conductor, operationMode = OrchardOperationMode.PILOTED)
            val action = pilot.status(1).authorizedActions.single()
            assertEquals("propose-greenfield-build-feedback", action.id)
            val hash = requireNotNull(action.requestBody["buildFeedbackHash"]).jsonPrimitive.content
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", buildFeedbackHash = "stale").status)
            val replacement = """
                tasks.jar {
                    enabled = !layout.projectDirectory.dir("src/main/java").asFileTree.isEmpty
            """.trimIndent()
            fixture.model.buildOutputs.add(buildDraft(replacement))
            val proposed = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", buildFeedbackHash = hash)
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposed.status, proposed.diagnostic)
            val window = assertNotNull(fixture.model.lastBuildInstructions?.feedbackWindow)
            assertEquals(failing.lines().subList(1, 3), window.lines)
            assertEquals("!fileTree.isEmpty", fixture.model.lastBuildInstructions?.frame?.activeBuild?.failedEvidence
                ?.gradleCompileEvidence?.scriptApiEvidence?.kotlinReplacement)
            assertEquals(listOf(2, 3), window.diagnostics.map { it.split(':')[1].toInt() }.distinct())
            val payload = Json.decodeFromString<GreenfieldBuildProposal>(requireNotNull(proposed.projection).commands.last().proposal.payloadJson)
            assertEquals(listOf(initialFiles.first().copy(content = "plugins { java }\n$replacement\n}"), settings), payload.files)
            assertEquals(receipts, fixture.buildReceipts())
            assertEquals(originalRevision, gateway.currentRevision(checkout))

            fixture.reload()
            assertEquals(ProjectSetupStatus.AWAITING_ADMISSION, fixture.state().status)
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", buildFeedbackHash = hash).status)
            val verified = fixture.admit(proposed)
            assertEquals(ConversationOperationStatus.RECORDED, verified.status, verified.diagnostic)
            val all = fixture.buildReceipts()
            assertEquals(receipts, all.dropLast(1))
            assertTrue(all.last().passed, all.last().diagnostic)
            assertEquals(listOf(":test"), all.last().gradleCompileEvidence?.testDiscovery?.observedTaskPaths)
            assertEquals(originalRevision, gateway.currentRevision(checkout))
            assertEquals(ProjectSetupStep.PROMOTE_BUILD, fixture.state().step)
            val promotion = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.RECORDED, fixture.admit(promotion).status)
            assertEquals(all.last().candidateRevision, gateway.currentRevision(checkout))
            assertEquals(ProjectSetupStep.PLAN_FIRST_SLICE, fixture.state().step)
        }
    }

    @Test
    fun `legacy Gradle failure can verify new API evidence and recover without rewriting exhausted receipts`() = runTest {
        val local = LocalCodingWorkspaceGateway()
        val legacy = object : CodingWorkspaceGateway by local {
            override fun executeVerification(workspacePath: String, command: VerificationCommand, evidenceCommand: String): VerificationObservation {
                val observed = local.executeVerification(workspacePath, command, evidenceCommand)
                command.arguments.singleOrNull { it.startsWith("-Dorchard.scaffold.probe.dir=") }?.let {
                    Files.deleteIfExists(Path.of(it.substringAfter('=')).resolve("file-tree-api.txt"))
                }
                return observed
            }
        }
        Fixture(graphAdmission = true, buildReadiness = true, buildGateway = legacy).use { fixture ->
            repeat(7) { fixture.advance() }
            val checkout = fixture.workspace.snapshot(MESSAGE_READY).repositories.getValue(1).path
            val originalRevision = local.currentRevision(checkout)
            for (reason in listOf("first failure", "second failure")) {
                assertEquals(ConversationOperationStatus.REJECTED, fixture.admit(fixture.proposeBuild(failedBuildScript(reason))).status)
            }
            val failing = """val hasSources = layout.projectDirectory.dir("src/main/java").asFileTree.isNotEmpty()"""
            val fixed = """val containsSources = !layout.projectDirectory.dir("src/main/java").asFileTree.isEmpty"""
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.admit(fixture.proposeBuild("plugins { java }\n$failing\n")).status)
            val firstHash = requireNotNull(fixture.state().buildFeedbackHash)
            fixture.model.buildOutputs.add(buildDraft(failing.replace("hasSources", "containsSources")))
            val first = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", buildFeedbackHash = firstHash)
            assertEquals(ConversationOperationStatus.REJECTED, fixture.admit(first).status)
            val history = fixture.buildReceipts()
            assertEquals(4, history.size)
            assertTrue(history.none { it.passed || it.gradleCompileEvidence?.scriptApiEvidence != null })

            fixture.reload()
            val pilot = PilotService(fixture.workspace, conversationConductor = fixture.conductor, operationMode = OrchardOperationMode.PILOTED)
            val action = pilot.status(1).authorizedActions.single()
            assertEquals("propose-greenfield-build-api-recovery", action.id)
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", buildFeedbackHash = firstHash).status)
            val hash = requireNotNull(action.requestBody["buildFeedbackHash"]).jsonPrimitive.content
            fixture.model.buildOutputs.add(buildDraft(fixed))
            val proposed = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", buildFeedbackHash = hash)
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposed.status, proposed.diagnostic)
            val instructions = assertNotNull(fixture.model.lastBuildInstructions)
            assertEquals(history.last().hash, instructions.frame.activeBuild.failedEvidence?.receiptHash)
            assertEquals("!fileTree.isEmpty", instructions.recoveryApiObservation?.api?.kotlinReplacement)
            assertEquals(history, fixture.buildReceipts())
            fixture.reload()
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", buildFeedbackHash = hash).status)
            val result = fixture.admit(proposed)
            assertEquals(ConversationOperationStatus.RECORDED, result.status, result.diagnostic)
            val receipts = fixture.buildReceipts()
            assertEquals(history, receipts.dropLast(1))
            assertTrue(receipts.last().passed, receipts.last().diagnostic)
            assertEquals(listOf(":test"), receipts.last().gradleCompileEvidence?.testDiscovery?.observedTaskPaths)
            assertEquals(originalRevision, local.currentRevision(checkout))
            assertEquals(ProjectSetupStep.PROMOTE_BUILD, fixture.state().step)
        }
    }

    @Test
    fun `a build that creates an untracked source cannot advance the scaffold even after a successful compile`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val result = fixture.admit(fixture.proposeBuild("""
                plugins { java }
                val unexpected = file("src/main/java/Unexpected.java")
                unexpected.parentFile.mkdirs()
                unexpected.writeText("final class Unexpected {}")
            """.trimIndent()))
            assertEquals(ConversationOperationStatus.REJECTED, result.status, result.diagnostic)
            val receipt = fixture.buildReceipts().single()
            assertEquals(0, receipt.exitCode, result.diagnostic)
            assertTrue(assertNotNull(receipt.gradleCompileEvidence).observations.isNotEmpty())
            assertTrue(!receipt.checkoutVerified)
            assertTrue("untracked files" in result.diagnostic)
            assertEquals(ProjectSetupStep.PREPARE_BUILD, fixture.state().step)
        }
    }

    @Test
    fun `an approved repair loop cannot run a human dismissed patch and blocks repeated rejections across restart`() = runTest {
        Fixture(graphAdmission = true, buildReadiness = true).use { fixture ->
            repeat(7) { fixture.advance() }
            val failedPatch = failedBuildScript("build readiness fixture failed")
            fixture.admit(fixture.proposeBuild(failedPatch))
            val pending = fixture.proposeBuild("plugins { java }\n")
            val dismissed = requireNotNull(pending.projection).commands.last().proposal
            assertEquals(ConversationOperationStatus.RECORDED,
                fixture.conductor.rejectCommand(dismissed.commandId, RejectConversationCommandRequest(dismissed.hash)).status)
            fixture.reload()
            val repeated = fixture.proposeBuild("plugins { java }\n")
            assertEquals(ConversationOperationStatus.REJECTED, repeated.status)
            assertTrue("A human already rejected these exact build edits" in repeated.diagnostic)
            assertEquals(dismissed.commandId, requireNotNull(repeated.projection).commands.last().proposal.commandId)
            val approval = requireNotNull(fixture.state().buildRepairBasisHash)
            val stopped = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", approval)
            assertEquals(ConversationOperationStatus.REJECTED, stopped.status)
            assertTrue("two rejected drafts" in stopped.diagnostic)
            assertTrue("A human already rejected these exact build edits" in stopped.diagnostic)
            assertTrue("already rejected" in requireNotNull(fixture.model.lastBuildInstructions?.rejectedDraftDiagnostic))
            assertEquals(1, fixture.buildReceipts().size)
            assertEquals(5, fixture.model.buildCalls)
            fixture.reload()
            assertEquals(ProjectSetupStatus.BLOCKED, fixture.state().status)
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN", approval).status)
            assertEquals(5, fixture.model.buildCalls)
        }
    }

    private fun buildDraft(script: String): String =
        Json.encodeToString(GreenfieldBuildDraft(listOf(GreenfieldBuildFile("build.gradle.kts", script))))

    private fun failedBuildScript(reason: String) = """
        plugins { java }
        tasks.named("assemble") {
            doLast { throw GradleException("$reason") }
        }
    """.trimIndent()

    @Test
    fun `production coordinates resume the same pending dispatch and compile the entire initial work package`() = runTest {
        Fixture(graphAdmission = true, gradleModule = "app").use { fixture ->
            repeat(7) { fixture.advance() }
            val before = fixture.workspace.snapshot(MESSAGE_READY)
            val dispatch = before.circuitDispatches.single().dispatch
            assertEquals(listOf("app"), before.projectGenesis.single().revision?.blueprint?.modules)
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

                override suspend fun executeStructured(
                    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, format: ModelResponseFormat,
                ): ModelGeneration {
                    assertEquals(fixture.model.initialFiles.map { it.path }.toSet(), codingPaths(format))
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
            assertFalse("attention" in envelope)
            val destinations = envelope.getValue("assignment").jsonObject.getValue("edits").jsonArray
                .filter { edit -> edit.jsonObject.getValue("allowedActions").jsonArray.any { it.jsonPrimitive.content == "CREATE_FILE" } }
                .map { it.jsonObject.getValue("path").jsonPrimitive.content }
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
    fun `a new project's scaffold does not reuse the blueprint name's existing checkout`() = runTest {
        Fixture().use { fixture ->
            repeat(6) { fixture.advance() }
            val legacy = Files.createDirectories(fixture.directory.resolve("projects/local-content"))
            Files.createDirectory(legacy.resolve(".git"))
            Files.writeString(legacy.resolve("README.md"), "Historical checkout")
            fixture.advance()

            val bound = Path.of(fixture.workspace.snapshot(MESSAGE_READY).repositories.getValue(1).path)
            assertTrue(bound != legacy && bound.parent == legacy.toRealPath().parent)
            assertEquals("Historical checkout", Files.readString(legacy.resolve("README.md")))
            assertTrue(Files.notExists(legacy.resolve("build.gradle.kts")))
            assertTrue(Files.isRegularFile(bound.resolve("build.gradle.kts")))
        }
    }

    @Test
    fun `startup refuses a preexisting unbound project-specific scaffold path`() = runTest {
        Fixture().use { fixture ->
            repeat(6) { fixture.advance() }
            val occupied = Files.createDirectories(fixture.directory.resolve("projects/1-local-content"))
            Files.writeString(occupied.resolve("README.md"), "Do not adopt")

            val proposed = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            val result = fixture.admit(proposed)
            assertEquals(ConversationOperationStatus.REJECTED, result.status)
            assertTrue("already exists and is not bound" in result.diagnostic, result.diagnostic)
            assertEquals("Do not adopt", Files.readString(occupied.resolve("README.md")))
            assertTrue(Files.notExists(occupied.resolve(".git")))
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).repositories.isEmpty())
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
    fun `source gaps survive admission and restart as planning questions not new authority`() = runTest {
        Fixture(graphAdmission = true, proposedOutcome = "Provide content lookup.").use { fixture ->
            fixture.advance()
            fixture.reload()
            fixture.advance()
            val envelope = assertNotNull(fixture.model.lastGenesisEnvelope)
            val assignment = envelope.getValue("planningAssignment").jsonObject
            assertEquals("[0]", assignment.getValue("openIndexes").toString())
            assertEquals(REQUIREMENT, envelope.getValue("userMessage").jsonPrimitive.content)
            assertEquals("Provide content lookup.", envelope.getValue("current").jsonObject.getValue("revision")
                .jsonObject.getValue("productIntent").jsonPrimitive.content)
            repeat(5) { fixture.advance() }
            assertEquals(ProjectSetupStep.PLAN_FIRST_SLICE, fixture.state().step)
            val planned = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, planned.status, planned.diagnostic)
            assertTrue("\"planningAssignment\"" in fixture.model.lastPlanPrompt)
            assertTrue("\"verificationAssignment\"" in fixture.model.lastPlanPrompt)
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
        }
    }

    @Test
    fun `source linked candidates reach planning after restart without becoming authority`() = runTest {
        Fixture(graphAdmission = true, proposedOutcome = "Provide content lookup.", conceptCandidate = true,
            refinedConstraint = "Which tests are required?").use { fixture ->
            fixture.advance()
            fixture.reload()
            fixture.advance()
            val envelope = assertNotNull(fixture.model.lastGenesisEnvelope)
            val assignment = envelope.getValue("planningAssignment").jsonObject
            assertTrue("support or refutation" in assignment.getValue("question").jsonPrimitive.content)
            val constraint = assignment.getValue("constraint").jsonPrimitive.content
            assertTrue("unverified candidates, not policy" in constraint)
            assertTrue("Data durability" in constraint && REQUIREMENT in constraint && "AUTHORITY_INTEGRITY" in constraint)
            assertTrue("separate evidence" in assignment.getValue("question").jsonPrimitive.content)
            assertTrue("Deliver a local persisted content lookup service" in constraint && "Which tests are required?" in constraint)
            assertTrue("limits where the service runs" in constraint)
            assertTrue("do not resolve questions by assumption" in constraint)
            assertTrue(fixture.workspace.snapshot(MESSAGE_READY).workflowRuns.isEmpty())
        }
    }

    @Test
    fun `refined blueprint retains the approved constraint once and overflow requires a changed budget`() = runTest {
        val constraint = "The seeded ID 1 must return exactly Hello World and a missing ID must return 404."
        Fixture(refinedConstraint = constraint).use { fixture ->
            repeat(4) { fixture.advance() }
            assertEquals(ProjectSetupStep.DEFINE_BLUEPRINT, fixture.state().step)
            val profile = DefaultModelExecutionProfiles.boundedDefinitionReasoning
            fixture.profileSettings.save(listOf(ModelProfileOverride(profile.id, 1_024, profile.outputBudgetTokens)))

            val overflow = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.REJECTED, overflow.status)
            assertTrue("CONTEXT_BUDGET_EXCEEDED" in overflow.diagnostic && "1024" in overflow.diagnostic)
            assertEquals(listOf("EXPERIENCE", "ARCHITECTURE"), fixture.model.phases)
            fixture.reload()
            assertEquals(ProjectSetupStatus.BLOCKED, fixture.state().status)
            assertEquals(ConversationOperationStatus.REJECTED,
                fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN").status)
            assertEquals(listOf("EXPERIENCE", "ARCHITECTURE"), fixture.model.phases)

            fixture.profileSettings.save(listOf(ModelProfileOverride(profile.id, 16_000, profile.outputBudgetTokens)))
            assertEquals(ProjectSetupStatus.READY, fixture.state().status)
            val pending = fixture.conductor.continueProjectSetup(fixture.objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, pending.status, pending.diagnostic)
            val envelope = assertNotNull(fixture.model.lastGenesisEnvelope)
            assertEquals(REQUIREMENT, envelope.getValue("userMessage").jsonPrimitive.content)
            assertTrue(constraint in envelope.getValue("current").jsonObject.getValue("revision").jsonObject
                .getValue("productIntent").jsonPrimitive.content)
            assertTrue(envelope.getValue("availableFirstEpics").jsonArray.isEmpty())
            assertEquals("BLUEPRINT", fixture.state().phase)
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

    private class Fixture(
        private val graphAdmission: Boolean = false,
        gradleModule: String? = null,
        private val buildReadiness: Boolean = false,
        refinedConstraint: String? = null,
        proposedOutcome: String = REQUIREMENT,
        private val buildGateway: CodingWorkspaceGateway = LocalCodingWorkspaceGateway(),
        private val publicBuildResearch: (suspend (String, Int) -> SpringBootBuildResearch)? = null,
        private val conceptCandidate: Boolean = false,
    ) : AutoCloseable {
        val directory = createTempDirectory("orchard-setup-fsm-")
        val profileSettings = FileModelProfileSettingsStore(directory)
        val model = Architect(gradleModule, if (conceptCandidate) refinedConstraint else null)
        var releaseCompilerMajor = activeReleaseJavaCompilerMajor()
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
            val first = newConversationObjective(ConversationObjectiveRevision(
                objectiveId = 1, revision = 1, conversationId = conversationId, projectId = 1,
                title = "Deliver local content", outcome = proposedOutcome, constraints = emptyList(),
                priority = 100, dependencyObjectiveIds = emptyList(), state = OBJECTIVE_AWAITING_ADMISSION,
                sourceMessageId = source.messageId, sourceMessageHash = source.hash, actor = "MODEL_PROPOSAL",
                createdAt = "2026-06-21T00:00:00Z", hash = "",
            ))
            store.appendObjective(first)
            val objective = refinedConstraint?.let { constraint ->
                val feedback = newConversationMessage(source.copy(
                    messageId = 2, sequence = 2, clientMessageId = "refine-goal", content = constraint,
                    objectiveId = first.objectiveId, intent = MESSAGE_INTENT_OBJECTIVE_REFINEMENT, hash = "",
                ))
                store.appendMessage(feedback)
                newConversationObjective(first.copy(
                    revision = 2, constraints = listOf(constraint), sourceMessageId = feedback.messageId,
                    sourceMessageHash = feedback.hash, previousHash = first.hash, hash = "",
                )).also(store::appendObjective)
            } ?: first
            objectiveId = objective.objectiveId
            if (conceptCandidate) {
                val catalog = defaultEngineeringPractices().sortedBy { it.practiceId }
                val practice = catalog.single { it.practiceId == "AUTHORITY_INTEGRITY" }
                store.appendActivity(newConversationActivity(ConversationActivity(
                    activityId = 1, conversationId = conversationId, objectiveId = objectiveId, kind = ACTIVITY_ATTENTION,
                    summary = "Unverified requirement candidate.", authorityType = REQUIREMENT_ANALYSIS,
                    authorityId = objectiveId.toString(), authorityHash = objective.hash,
                    recordedAt = "2026-06-21T00:00:00Z", hash = "",
                    requirementClauses = listOf(RequirementClause(0, REQUIREMENT, RequirementRole.OUTCOME,
                        concepts = listOf(RequirementConcept("Data durability", "The request says persisted.",
                            listOf(practice.practiceId))),
                        actions = listOf(RequirementAction("Deliver a local persisted content lookup service",
                            listOf(RequirementQualifier("local", "limits where the service runs")))))) +
                        listOfNotNull(refinedConstraint?.let {
                            RequirementClause(1, it, RequirementRole.UNSPECIFIED, question = it, concepts = emptyList(),
                                actions = emptyList(), questionTargets = listOf(
                                    RequirementQuestionTarget(0, "Deliver a local persisted content lookup service")))
                        }),
                    requirementBaselineReference = "builtin-engineering-practices:${conversationAuthorityHash(Json.encodeToString(catalog))}",
                    requirementPracticeHashes = mapOf(practice.practiceId to conversationAuthorityHash(Json.encodeToString(practice))),
                )))
            }
            assertEquals(ConversationOperationStatus.RECORDED, conductor.controlObjective(objectiveId,
                ControlConversationObjectiveRequest(OBJECTIVE_CONTROL_ADMIT, objective.sourceMessageId, objective.sourceMessageHash,
                    expectedObjectiveHash = objective.hash)).status)
        }

        fun reload() {
            val bindings = FileRepositoryBindingStore(directory)
            val receipts = if (buildReadiness) FileGreenfieldBuildReceiptStore(directory) else null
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
                greenfieldBuildReceipts = receipts,
                completionAuthority = ProjectCompletionAuthorityService(FileProjectCompletionAuthorityStore(directory)),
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
                defaultConversationCapabilities(workspace, companyControl = company, companyCircuit = circuit,
                    greenfieldBuild = receipts?.let {
                        GreenfieldBuildCapability(workspace, bindings, buildGateway, it,
                            observeReleaseCompiler = { releaseCompilerMajor }, allowPublicBuildResearch = publicBuildResearch != null)
                    }),
                projectSetup = ProjectSetupWorkflow(workspace, GenesisIntelligenceService(workspace, model,
                    profileSettingsStore = profileSettings),
                    definitionIntelligence = DefinitionIntelligenceService(workspace, model),
                    observeReleaseCompiler = { releaseCompilerMajor }, allowPublicBuildResearch = publicBuildResearch != null),
                greenfieldBuildProposer = ModelGreenfieldBuildProposer(listOf(model)),
                springBootBuildResearch = publicBuildResearch ?: { _, _ -> error("Public research was not enabled.") },
            )
        }

        fun state() = requireNotNull(conductor.projectSetupState(objectiveId))

        fun buildReceipts() = FileGreenfieldBuildReceiptStore(directory).load()

        suspend fun proposeBuild(script: String, vararg files: GreenfieldBuildFile): ConversationOperationResult =
            proposeBuildOutput(Json.encodeToString(GreenfieldBuildDraft(listOf(GreenfieldBuildFile("build.gradle.kts", script), *files))))

        suspend fun proposeBuildOutput(output: String): ConversationOperationResult {
            model.buildOutput = output
            return conductor.continueProjectSetup(objectiveId, "HUMAN")
        }

        suspend fun admit(result: ConversationOperationResult): ConversationOperationResult {
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, result.status, result.diagnostic)
            val command = requireNotNull(result.projection).commands.last().proposal
            return conductor.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash))
        }

        suspend fun advance() {
            val proposed = conductor.continueProjectSetup(objectiveId, "HUMAN")
            assertEquals(ConversationOperationStatus.ADMISSION_REQUIRED, proposed.status, proposed.diagnostic)
            val command = requireNotNull(proposed.projection).commands.last().proposal
            assertEquals(ConversationOperationStatus.RECORDED,
                conductor.admitCommand(command.commandId, AdmitConversationCommandRequest(command.hash)).status)
        }

        override fun close() { directory.toFile().deleteRecursively() }
    }

    private class Architect(private val gradleModule: String?, private val refinedConstraint: String?) : ModelProvider {
        val phases = mutableListOf<String>()
        var lastGenesisEnvelope: JsonObject? = null
            private set
        var buildOutput = ""
        val buildOutputs = ArrayDeque<String>()
        val buildRequests = mutableListOf<GreenfieldBuildInstructions>()
        var buildCalls = 0
            private set
        var lastBuildInstructions: GreenfieldBuildInstructions? = null
            private set
        var filePlanCalls = 0
        var lastPlanPrompt = ""
        var initialFiles = listOfNotNull(
            gradleModule?.let { GreenfieldFileOperation("settings.gradle.kts", GreenfieldFileAction.MODIFY, "Configure Gradle.") },
            GreenfieldFileOperation("build.gradle.kts", GreenfieldFileAction.MODIFY, "Configure the application and test toolchain."),
            GreenfieldFileOperation("${gradleModule?.let { "$it/" }.orEmpty()}src/main/java/example/Service.java", GreenfieldFileAction.CREATE, "Implement the content lookup."),
            GreenfieldFileOperation("${gradleModule?.let { "$it/" }.orEmpty()}src/test/java/example/ServiceTest.java", GreenfieldFileAction.CREATE, "Verify content lookup branches."),
        )
        var invalid = false
        var bindingRevision = 0
        var toolchain = "gradle"
        var absenceChecks = emptyList<AbsenceCheck>()
        var architectureComponents = listOf(ArchitectureComponent(
            "app", "Application", "Deliver the content service.", repositoryPaths = listOf("build.gradle.kts"),
        ))
        override fun bindingProfile() = ModelBindingProfile(
            "test:setup", "test-local", "setup-architect", 131_072, setOf(MODEL_CAPABILITY_STRICT_JSON),
            configuration = mapOf("revision" to bindingRevision.toString(), "protocol" to "OLLAMA_NATIVE"),
        )
        override suspend fun triage(prompt: String): String = error("unused")
        override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspaceText: String): String = error("unused")
        override suspend fun executeStructured(
            prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, format: ModelResponseFormat,
        ): ModelGeneration = when (format.versionedId) {
            "genesis-proposal-v2" -> genesis(prompt)
            "greenfield-build-files-v1" -> build(prompt, requireNotNull(format.schema))
            "greenfield-file-plan-v5" -> filePlan(prompt)
            "json-object-v1" -> discover(prompt)
            else -> error("Unexpected setup contract: ${format.versionedId}")
        }

        private fun build(prompt: String, schema: JsonObject): ModelGeneration {
            val instructions = Json.decodeFromString<GreenfieldBuildInstructions>(prompt.substringAfter("Build instructions:\n"))
            lastBuildInstructions = instructions
            buildRequests += instructions
            val frame = instructions.frame
            val failure = frame.activeBuild.failedEvidence
            if (failure?.gradleCompileEvidence?.scriptApiEvidence != null) {
                assertTrue("Use the observed scriptApiEvidence for the unresolved call" in prompt)
            }
            assertEquals(REQUIREMENT, frame.objective.text)
            assertEquals(greenfieldBuildAttentionHash(frame), frame.hash)
            val feedback = instructions.feedbackWindow
            val lineCorrection = instructions.lineCorrection != null
            val requiredCheck = instructions.requiredCheck
            assertEquals(greenfieldBuildSchema(
                feedback?.let { setOf(it.path) } ?: frame.activeBuild.allowedPaths.toSet(), failure != null,
                instructions.availableChecks, requiredCheck, lineCorrection,
            ), schema)
            assertEquals(1, Regex(Regex.escape(REQUIREMENT)).findAll(prompt).count())
            if (feedback != null) {
                assertTrue("ONLY the ${feedback.lines.size} replacement lines" in prompt)
                assertTrue(instructions.previousFiles.isEmpty())
            } else if (lineCorrection) {
                assertTrue("""Return only {"replacementLine":""" in prompt)
                assertTrue(instructions.previousFiles.isEmpty())
                assertTrue(instructions.rejectedResearchDraftFiles.isEmpty())
            } else frame.activeBuild.javaPrerequisite?.let {
                assertTrue("Use the checked JDK ${it.approvedLtsMajor} LTS compiler for this scaffold verification" in prompt)
            }
            instructions.availableChecks.forEach { assertTrue("""{"${it.actionId}":""" in prompt) }
            when (instructions.hypothesisObservation) {
                is GreenfieldBuildHypothesisObservation.GradleLinkage ->
                    assertTrue("not the calling plugin" in prompt)
                is GreenfieldBuildHypothesisObservation.ActiveCompiler ->
                    assertTrue("not that the requested JDK is absent from the host" in prompt)
                is GreenfieldBuildHypothesisObservation.GradlePluginCompatibility -> if (!lineCorrection) {
                    assertTrue("UNKNOWN is not evidence of compatibility" in prompt)
                    assertTrue("spring-boot-starter-liquibase" !in prompt && "testRuntimeOnly(" !in prompt)
                }
                null -> Unit
            }
            if (failure != null && !lineCorrection && feedback == null) {
                assertTrue(instructions.previousFiles.any { it.path == "build.gradle.kts" })
                if (requiredCheck == null) assertTrue("Do not echo unchanged files" in prompt)
            } else assertTrue(instructions.previousFiles.isEmpty())
            buildCalls++
            return ModelGeneration(buildOutputs.removeFirstOrNull() ?: buildOutput, 64, 64)
        }

        lateinit var apiCheck: com.orchard.backend.agent.JavaApiCheck

        private fun discover(prompt: String): ModelGeneration {
            assertTrue("Do not draft files" in prompt)
            assertTrue(apiCheck.owner !in prompt)
            val invalid = apiCheck.copy(operation = "STATIC", member = "nonexistentMethod")
            return ModelGeneration(Json.encodeToString(com.orchard.backend.agent.ApiDiscovery(listOf(invalid, apiCheck))), 64, 64)
        }

        private fun filePlan(prompt: String): ModelGeneration {
            assertTrue(REQUIREMENT in prompt)
            assertTrue("build.gradle.kts" in prompt || "\"reconciliationHash\"" in prompt)
            if (gradleModule != null) {
                assertTrue("Include settings.gradle.kts and make its purpose register Gradle project paths :$gradleModule" in prompt)
                assertTrue("build.gradle.kts with the purpose of configuring that subproject, not the root project" in prompt)
            } else if ("already verified for this scaffold" !in prompt) {
                assertTrue("The admitted blueprint has a single root build target." in prompt)
            }
            filePlanCalls++
            lastPlanPrompt = prompt
            return ModelGeneration(Json.encodeToString(GreenfieldFilePlanOutput(initialFiles.map {
                GreenfieldFileIntent(it.path, it.purpose, it.compilePackages, it.alternatives, it.criterionIndexes, it.justifications)
            })), 64, 64)
        }
        private fun genesis(prompt: String): ModelGeneration {
            val envelope = Json.parseToJsonElement(prompt.substringAfter("Authoritative genesis envelope:\n")).jsonObject
            lastGenesisEnvelope = envelope
            val phase = envelope.getValue("current").jsonObject.getValue("phase").jsonPrimitive.content
            assertEquals(listOfNotNull(REQUIREMENT, refinedConstraint).joinToString("\n"),
                envelope.getValue("userMessage").jsonPrimitive.content)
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
                    components = architectureComponents,
                    decisions = listOf(ArchitectureDecision("local", "Local delivery", context = "Local project.",
                        decision = "Remain local.", componentIds = listOf("app"))),
                    firstEpicId = envelope.getValue("availableFirstEpics").jsonArray.single().jsonObject
                        .getValue("epicId").jsonPrimitive.content.toInt(),
                )
                "BLUEPRINT" -> ProjectGenesisSubmission(baseRevision = 0, blueprint = RepositoryBlueprint(
                    rootName = "local-content", toolchain = toolchain,
                    modules = gradleModule?.let { listOf(it) } ?: envelope.getValue("requiredOutputExample").jsonObject
                        .getValue("submission").jsonObject.getValue("blueprint").jsonObject
                        .getValue("modules").jsonArray.map { it.jsonPrimitive.content },
                    verificationCommands = listOf("./gradlew test --no-daemon") + absenceChecks.map { it.verification },
                    policyPackIds = listOf("orchard.default-toolchains"), absenceChecks = absenceChecks,
                ))
                else -> error("Unexpected model-backed phase $phase")
            }
            return ModelGeneration(Json.encodeToString(GenesisProposalOutput(submission)), 64, 64)
        }
    }

    private companion object {
        const val REQUIREMENT = "Deliver a local persisted content lookup service with unit and integration tests."
        const val GRADLE_MISSING_METHOD = "java.util.Set org.gradle.api.artifacts.LenientConfiguration.getArtifacts(org.gradle.api.specs.Spec)"
        const val GRADLE_PLUGIN_FAILURE = "FAILURE: Build failed with an exception.\n\n* What went wrong:\n" +
            "Execution failed for task ':compileKotlin'.\n   > '$GRADLE_MISSING_METHOD'\n\n* Try:\n"
    }
}
