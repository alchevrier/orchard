package com.orchard.backend.analysis

import com.orchard.backend.agent.CodingContextFile
import com.orchard.backend.agent.CodingWorkerAttempt
import com.orchard.backend.agent.CodingWorkerClaim
import com.orchard.backend.agent.CodingWorkerEvent
import com.orchard.backend.agent.CodingWorkerResult
import com.orchard.backend.agent.CodingRepositoryContext
import com.orchard.backend.agent.CODING_ATTEMPT_BLOCKED
import com.orchard.backend.agent.CODING_ATTEMPT_RETRY_AUTHORIZED
import com.orchard.backend.agent.CODING_EXECUTION_COMPLETED
import com.orchard.backend.reasoning.RepositoryForbiddenLiteralFact
import com.orchard.backend.workspace.REPOSITORY_EVIDENCE_AFFINE_TEST
import com.orchard.backend.workspace.RepositoryEvidenceSelector
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RepositoryExecutionPlanStoreTest {
    @Test
    fun `analysis candidate normalizes observed scalar list fields to arrays`() {
        val json = Json { ignoreUnknownKeys = false }
        val normalized = normalizeRepositoryAnalysisCandidateJson(
            "{\"disposition\":\"ACCEPTED\",\"summary\":\"Plan\",\"evidence\":[],\"reuse\":\"Preserve current test\",\"preservedInvariants\":\"Preserve compatibility\",\"nonGoals\":[],\"sourcePaths\":[]}",
            json,
        )

        val candidate = json.decodeFromString<RepositoryAnalysisCandidate>(normalized)

        assertEquals(listOf("Preserve current test"), candidate.reuse)
        assertEquals(listOf("Preserve compatibility"), candidate.preservedInvariants)
    }

    @Test
    fun `only a terminal block on the current plan requests repository reanalysis`() {
        val current = plan(2, 2, "a".repeat(40))
        val blocked = CodingWorkerAttempt(
            attemptId = 1,
            runId = current.runId,
            executionPlanId = current.planId,
            executionPlanHash = current.hash,
            state = CODING_ATTEMPT_BLOCKED,
            resultStatus = "PLAN_BLOCKED",
            diagnostic = "The accepted plan requires a cosmetic source mutation.",
        )

        assertTrue(repositoryPlanRequiresRevision(current, listOf(blocked)))
        assertFalse(repositoryPlanRequiresRevision(current, listOf(blocked.copy(executionPlanId = 1))))
        assertFalse(repositoryPlanRequiresRevision(current, listOf(blocked.copy(state = CODING_ATTEMPT_RETRY_AUTHORIZED))))
        assertFalse(repositoryPlanRequiresRevision(current, listOf(blocked, blocked.copy(attemptId = 2, state = CODING_ATTEMPT_RETRY_AUTHORIZED))))
    }

    @Test
    fun `committed one-operation candidate requires successor analysis at its revision`() {
        val plan = plan(2, 2, "a".repeat(40))
        val claim = CodingWorkerClaim(
            executionId = 5,
            runId = plan.runId,
            attempt = 1,
            contextHash = "b".repeat(64),
            workspacePath = "/workspace",
            bindingFingerprint = "c".repeat(64),
            executionPlanId = plan.planId,
            executionPlanHash = plan.hash,
            workPackageId = 9,
            workPackageHash = "d".repeat(64),
            hash = "e".repeat(64),
        )
        val result = CodingWorkerResult(
            executionId = claim.executionId,
            status = CODING_EXECUTION_COMPLETED,
            revision = "f".repeat(40),
            diagnostic = "Candidate revision was committed.",
            hash = "g".repeat(64),
        )
        val events = listOf(
            CodingWorkerEvent(1, claim = claim),
            CodingWorkerEvent(2, result = result),
        )

        assertTrue(completedCandidateRequiresSuccessor(plan, result.revision.orEmpty(), events))
        assertFalse(completedCandidateRequiresSuccessor(plan, "a".repeat(40), events))
        assertFalse(completedCandidateRequiresSuccessor(plan, result.revision.orEmpty(), listOf(CodingWorkerEvent(1, claim = claim.copy(workPackageId = null)))))
    }

    @Test
    fun `failed candidate requires successor analysis after worktree restoration`() {
        val plan = plan(2, 2, "a".repeat(40))
        val claim = CodingWorkerClaim(
            executionId = 5,
            runId = plan.runId,
            attempt = 1,
            contextHash = "b".repeat(64),
            workspacePath = "/workspace",
            bindingFingerprint = "c".repeat(64),
            executionPlanId = plan.planId,
            executionPlanHash = plan.hash,
            workPackageId = 9,
            workPackageHash = "d".repeat(64),
            hash = "e".repeat(64),
        )
        val result = CodingWorkerResult(
            executionId = claim.executionId,
            status = "FAILED",
            revision = "f".repeat(40),
            diagnostic = "Verification TEST failed.",
            hash = "g".repeat(64),
        )
        val events = listOf(CodingWorkerEvent(1, claim = claim), CodingWorkerEvent(2, result = result))

        assertTrue(failedCandidatePlanRequiresRevision(plan, events))
        assertFalse(failedCandidatePlanRequiresRevision(plan.copy(planId = 3), events))
    }

    @Test
    fun `repository analysis attempt block requires durable explicit retry`() {
        val directory = createTempDirectory("orchard-analysis-attempts-")
        val store = FileRepositoryAnalysisAttemptStore(directory)
        val revision = "a".repeat(40)
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId,
                11,
                revision,
                ANALYSIS_ATTEMPT_BLOCKED,
                RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name,
                "The plan omitted required selector coverage.",
                "b".repeat(64),
            )
        }

        assertTrue(FileRepositoryAnalysisAttemptStore(directory).isBlocked(11, revision))
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId,
                11,
                revision,
                ANALYSIS_ATTEMPT_RETRY_AUTHORIZED,
                "RETRY_AUTHORIZED",
                "A human explicitly authorized one successor attempt.",
            )
        }

        val restored = FileRepositoryAnalysisAttemptStore(directory)
        assertFalse(restored.isBlocked(11, revision))
        assertEquals(
            "Current rejection (1 occurrence): The plan omitted required selector coverage.",
            restored.retryDiagnostic(11, revision),
        )
        assertEquals(listOf(ANALYSIS_ATTEMPT_BLOCKED, ANALYSIS_ATTEMPT_RETRY_AUTHORIZED), restored.load().map { it.state })
        assertFailsWith<IllegalArgumentException> {
            store.appendNext { attemptId ->
                RepositoryAnalysisAttempt(
                    attemptId,
                    11,
                    revision,
                    ANALYSIS_ATTEMPT_RETRY_AUTHORIZED,
                    "RETRY_AUTHORIZED",
                    "Duplicate authorization.",
                )
            }
        }
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId,
                11,
                revision,
                ANALYSIS_ATTEMPT_BLOCKED,
                RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name,
                "The plan omitted a required source operation.",
                "c".repeat(64),
            )
        }
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId,
                11,
                revision,
                ANALYSIS_ATTEMPT_RETRY_AUTHORIZED,
                "RETRY_AUTHORIZED",
                "A human explicitly authorized another successor attempt.",
            )
        }

        assertEquals(
            "Current rejection (1 occurrence): The plan omitted a required source operation.\n" +
                "Previously rejected defects that must remain fixed:\n" +
                "- The plan omitted required selector coverage.",
            store.retryDiagnostic(11, revision),
        )
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId,
                11,
                revision,
                ANALYSIS_ATTEMPT_BLOCKED,
                RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name,
                "The plan omitted a required source operation.",
                "d".repeat(64),
            )
        }
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId,
                11,
                revision,
                ANALYSIS_ATTEMPT_RETRY_AUTHORIZED,
                "RETRY_AUTHORIZED",
                "A human explicitly authorized a repeated correction.",
            )
        }

        assertEquals(
            "Current rejection (2 occurrences): The plan omitted a required source operation.\n" +
                "Previously rejected defects that must remain fixed:\n" +
                "- The plan omitted required selector coverage.",
            store.retryDiagnostic(11, revision),
        )
    }

    @Test
    fun `repository analysis attempt store records in-flight model ownership`() {
        val directory = createTempDirectory("orchard-analysis-running-attempts-")
        val store = FileRepositoryAnalysisAttemptStore(directory)
        val revision = "a".repeat(40)
        val selection = RepositoryAnalysisContextSelection(
            modelInputBudgetTokens = 16_800,
            collectedFileCount = 2,
            omittedFileCount = 5,
            requiredPathCount = 1,
            files = listOf(
                RepositoryAnalysisContextFileSelection(
                    rank = 1,
                    path = "src/Owner.kt",
                    contentHash = "d".repeat(64),
                    excerptBytes = 128,
                    matchedSelectorIds = listOf("owner"),
                    requiredForModel = true,
                    admittedToModel = true,
                ),
                RepositoryAnalysisContextFileSelection(
                    rank = 2,
                    path = "src/Consumer.kt",
                    contentHash = "e".repeat(64),
                    excerptBytes = 64,
                    matchedSelectorIds = emptyList(),
                    requiredForModel = false,
                    admittedToModel = false,
                ),
            ),
        )

        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId = attemptId,
                runId = 11,
                baseRevision = revision,
                state = ANALYSIS_ATTEMPT_RUNNING,
                resultStatus = RepositoryAnalysisTickStatus.BUSY.name,
                diagnostic = "Repository analysis model execution is running.",
                promptHash = "b".repeat(64),
                executionProfileId = "broad-repository-analysis-v1",
                providerFingerprint = "c".repeat(64),
                inputTokens = 1234,
                contextSelection = selection,
            )
        }

        val restored = FileRepositoryAnalysisAttemptStore(directory).load().single()
        assertEquals(ANALYSIS_ATTEMPT_RUNNING, restored.state)
        assertEquals(RepositoryAnalysisTickStatus.BUSY.name, restored.resultStatus)
        assertEquals("broad-repository-analysis-v1", restored.executionProfileId)
        assertEquals("c".repeat(64), restored.providerFingerprint)
        assertEquals(1234, restored.inputTokens)
        assertEquals(selection, restored.contextSelection)
        assertFalse(FileRepositoryAnalysisAttemptStore(directory).isBlocked(11, revision))
    }

    @Test
    fun `repository analysis retry retains the latest schema valid rejected plan`() {
        val directory = createTempDirectory("orchard-rejected-analysis-plan-")
        val store = FileRepositoryAnalysisAttemptStore(directory)
        val revision = "a".repeat(40)
        val rejectedPlan = plan(1, 1, revision).content
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId = attemptId,
                runId = 11,
                baseRevision = revision,
                state = ANALYSIS_ATTEMPT_BLOCKED,
                resultStatus = RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name,
                diagnostic = "The plan omitted explicit compliant evidence.",
                promptHash = "b".repeat(64),
                rejectedPlan = rejectedPlan,
            )
        }
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId = attemptId,
                runId = 11,
                baseRevision = revision,
                state = ANALYSIS_ATTEMPT_RETRY_AUTHORIZED,
                resultStatus = RepositoryAnalysisTickStatus.RETRY_AUTHORIZED.name,
                diagnostic = "One successor is authorized.",
            )
        }

        val restored = FileRepositoryAnalysisAttemptStore(directory)
        assertEquals(rejectedPlan, restored.load().first().rejectedPlan)
        val diagnostic = requireNotNull(restored.retryDiagnostic(11, revision))
        assertTrue(diagnostic.contains("Latest schema-valid rejected plan candidate"))
        assertTrue(diagnostic.contains("\"operations\""))
        assertTrue(diagnostic.contains("\"path\":\"src/Main.kt\""))
    }

    @Test
    fun `repository analysis retry retains a grounded create anchor after candidate regression`() {
        val directory = createTempDirectory("orchard-analysis-create-anchor-")
        val store = FileRepositoryAnalysisAttemptStore(directory)
        val revision = "a".repeat(40)
        val original = plan(1, 1, revision).content
        val createPlan = original.copy(operations = original.operations.map { it.copy(action = PLAN_OPERATION_CREATE, path = "src/New.kt") })
        val regressedPlan = original.copy(operations = original.operations.map { it.copy(path = "src/Existing.kt") })
        listOf(createPlan, regressedPlan).forEachIndexed { index, rejectedPlan ->
            store.appendNext { attemptId ->
                RepositoryAnalysisAttempt(
                    attemptId, 11, revision, ANALYSIS_ATTEMPT_BLOCKED,
                    RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name, "Rejection ${index + 1}.", "b".repeat(64),
                    rejectedPlan = rejectedPlan,
                )
            }
            store.appendNext { attemptId ->
                RepositoryAnalysisAttempt(attemptId, 11, revision, ANALYSIS_ATTEMPT_RETRY_AUTHORIZED, "RETRY_AUTHORIZED", "Authorized.")
            }
        }

        val diagnostic = requireNotNull(store.retryDiagnostic(11, revision))
        assertTrue(diagnostic.contains("Latest schema-valid rejected plan candidate"))
        assertTrue(diagnostic.contains("Grounded CREATE anchor from the most recent earlier candidate"))
        assertTrue(diagnostic.contains("\"path\":\"src/New.kt\""))
    }

    @Test
    fun `repository analysis retry retains an exact path correction anchor`() {
        val directory = createTempDirectory("orchard-analysis-path-anchor-")
        val store = FileRepositoryAnalysisAttemptStore(directory)
        val revision = "a".repeat(40)
        val original = plan(1, 1, revision).content
        val requiredPath = "src/RequiredTest.kt"
        val correctedPlan = original.copy(operations = original.operations.map { it.copy(path = requiredPath) })
        val regressedPlan = original.copy(operations = original.operations.map { it.copy(path = "src/WrongTest.kt") })
        listOf(correctedPlan to "Earlier rejection.", regressedPlan to "Scope requires $requiredPath.").forEach { (rejectedPlan, diagnostic) ->
            store.appendNext { attemptId ->
                RepositoryAnalysisAttempt(
                    attemptId, 11, revision, ANALYSIS_ATTEMPT_BLOCKED,
                    RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name, diagnostic, "b".repeat(64),
                    rejectedPlan = rejectedPlan,
                )
            }
            store.appendNext { attemptId ->
                RepositoryAnalysisAttempt(attemptId, 11, revision, ANALYSIS_ATTEMPT_RETRY_AUTHORIZED, "RETRY_AUTHORIZED", "Authorized.")
            }
        }

        val diagnostic = requireNotNull(store.retryDiagnostic(11, revision))
        assertTrue(diagnostic.contains("Exact-path correction anchor for $requiredPath"))
        assertTrue(diagnostic.contains("\"path\":\"$requiredPath\""))
    }

    @Test
    fun `repository analysis attempt store reads legacy records without rejected plan field`() {
        val directory = createTempDirectory("orchard-legacy-analysis-attempt-")
        val value = """{"attemptId":1,"runId":11,"baseRevision":"${"a".repeat(40)}","state":"BLOCKED","resultStatus":"INVALID_ANALYSIS","diagnostic":"Legacy rejection.","promptHash":"${"b".repeat(64)}","recordedAt":"2026-07-26T00:00:00Z"}"""
        val checksum = com.orchard.backend.workspace.stagedPlanHash(value)
        directory.resolve("repository-analysis-attempts.jsonl").writeText(
            """{"version":1,"value":$value,"checksum":"$checksum"}
""",
        )

        val restored = FileRepositoryAnalysisAttemptStore(directory).load().single()

        assertEquals("Legacy rejection.", restored.diagnostic)
        assertNull(restored.rejectedPlan)
    }

    @Test
    fun `repository analysis trusts measured generation tokens instead of utf8 byte size`() {
        val generation = com.orchard.backend.vector.ModelGeneration("x".repeat(10_000), 18_343, 2_722)

        assert(repositoryAnalysisGenerationWithinBudget(generation, 96_000, 8_000))
        assert(!repositoryAnalysisGenerationWithinBudget(generation.copy(completionTokens = 8_001), 96_000, 8_000))
        assert(!repositoryAnalysisGenerationWithinBudget(generation.copy(promptTokens = 96_001), 96_000, 8_000))
    }

    @Test
    fun `repository acceptance coverage normalizes punctuation and reports exact gaps`() {
        val accepted = listOf("Use platform-default sans.", "Keep machine-readable output.")
        val content = plan(1, 1, "a".repeat(40)).content.copy(
            operations = listOf(
                ExecutionPlanOperation(
                    1,
                    PLAN_OPERATION_MODIFY,
                    "src/Main.kt",
                    "main",
                    "Update it.",
                    listOf("Use platform\u2011default sans", "Keep machine\u2011readable output"),
                )
            ),
        )

        assertNull(repositoryAcceptanceCoverageDiagnostic(accepted, content))
        assertEquals(
            "Execution operations must cover the exact acceptance criteria. Missing: Keep machine-readable output. Unexpected: Invent behavior.",
            repositoryAcceptanceCoverageDiagnostic(
                accepted,
                content.copy(operations = content.operations.map { it.copy(acceptanceCriteria = listOf("Use platform-default sans.", "Invent behavior.")) }),
            ),
        )
    }

    @Test
    fun `repository analysis decoding diagnostics preserve bounded root cause`() {
        val generation = com.orchard.backend.vector.ModelGeneration("{}", 1, 1)

        assertEquals(
            "The analysis model output exceeded the admitted token budget.",
            repositoryAnalysisDecodeDiagnostic(null, null),
        )
        val diagnostic = repositoryAnalysisDecodeDiagnostic(
            generation,
            IllegalArgumentException("Missing required field\noperations" + "x".repeat(600)),
        )
        assert(diagnostic.startsWith("The analysis model did not return valid strict JSON: Missing required field operations"))
        assert(diagnostic.length <= 570)
    }

    @Test
    fun `repository analyst prompt includes a complete strict json example`() {
        val prompt = requireNotNull(
            RepositoryAnalysisService::class.java.classLoader.getResourceAsStream(
                "default-system-prompts/repository_analysis_agent.md"
            )
        ).bufferedReader().use { it.readText() }

        assert(prompt.contains("This stage identifies ownership, existing behavior, and concrete source paths that require mutation."))
        assert(prompt.contains("\"disposition\":\"PARTIALLY_IMPLEMENTED\""))
        assert(prompt.contains("Deterministic compilation owns scope coverage, evidence-only paths, acceptance criteria, verification commands, operation ordering, test-path synthesis, and operation-budget enforcement."))
        assert(prompt.contains("Do not emit scopeCoverage or operations."))
        assert(prompt.contains("\"sourcePaths\":[\"exact repository-relative paths that require source mutation\"]"))
        assert(prompt.contains("Every sourcePaths entry must be a concrete path from the supplied implementation context."))
        assert(prompt.contains("If priorRejectedCodingPlanDiagnostic is present"))
    }

    @Test
    fun `execution plans recover immutable successors including revised plans on one base`() {
        val directory = createTempDirectory("orchard-analysis-plans-")
        val store = FileRepositoryExecutionPlanStore(directory)
        val first = plan(1, 1, "a".repeat(40))
        val successor = plan(2, 2, "b".repeat(40))
        val revisedSuccessor = plan(3, 3, "b".repeat(40))

        store.append(first)
        store.append(successor)
        store.append(revisedSuccessor)

        assertEquals(listOf(first, successor, revisedSuccessor), FileRepositoryExecutionPlanStore(directory).load())
        assertFailsWith<IllegalArgumentException> {
            store.append(plan(4, 3, "c".repeat(40)))
        }
        assertEquals(3, FileRepositoryExecutionPlanStore(directory).load().size)
        assertEquals(3, Files.readAllLines(directory.resolve("repository-analysis-plans.jsonl")).size)
    }

    @Test
    fun `repository operation diagnostics identify invalid path shape`() {
        val context = com.orchard.backend.agent.CodingRepositoryContext(
            files = listOf(com.orchard.backend.agent.CodingContextFile("src/Main.kt", "fun main() = Unit")),
            omittedFileCount = 0,
        )
        val valid = plan(1, 1, "a".repeat(40)).content

        assertNull(repositoryOperationShapeDiagnostic(context, valid))
        assertEquals(
            "Execution operation 1 cannot CREATE existing path src/Main.kt.",
            repositoryOperationShapeDiagnostic(
                context,
                valid.copy(operations = valid.operations.map { it.copy(action = PLAN_OPERATION_CREATE) }),
            ),
        )
        assertNull(
            repositoryOperationShapeDiagnostic(
                context,
                valid.copy(operations = listOf(
                    ExecutionPlanOperation(1, PLAN_OPERATION_CREATE, "src/New.kt", "new", "Create it.", listOf("Behavior works.")),
                    ExecutionPlanOperation(2, PLAN_OPERATION_VERIFY, "src/New.kt", "new", "Verify it.", listOf("Behavior works.")),
                )),
            )
        )
        assertNull(
            repositoryOperationShapeDiagnostic(
                context,
                valid.copy(operations = listOf(
                    ExecutionPlanOperation(1, PLAN_OPERATION_MODIFY, "src/Main.kt", "main", "Change it.", listOf("Behavior works.")),
                    ExecutionPlanOperation(2, PLAN_OPERATION_VERIFY, ".", null, "Verify the repository.", listOf("Behavior works.")),
                )),
            )
        )
        assertEquals(
            "Execution operation 1 cannot VERIFY unavailable path src/New.kt.",
            repositoryOperationShapeDiagnostic(
                context,
                valid.copy(operations = listOf(
                    ExecutionPlanOperation(1, PLAN_OPERATION_VERIFY, "src/New.kt", "new", "Verify it.", listOf("Behavior works.")),
                )),
            ),
        )
        assertEquals(
            "Execution operation 1 cannot MODIFY unobserved path src/Missing.kt.",
            repositoryOperationShapeDiagnostic(
                context,
                valid.copy(operations = valid.operations.map { it.copy(path = "src/Missing.kt") }),
            ),
        )
    }

    @Test
    fun `repository evidence diagnostics identify unavailable paths and changed hashes`() {
        val context = com.orchard.backend.agent.CodingRepositoryContext(
            files = listOf(com.orchard.backend.agent.CodingContextFile("src/Main.kt", "fun main() = Unit", "c".repeat(64))),
            omittedFileCount = 0,
        )
        val valid = plan(1, 1, "a".repeat(40)).content

        assertNull(repositoryEvidenceDiagnostic(context, valid))
        assertEquals(
            "Repository evidence citation 1 uses unavailable path src/Missing.kt.",
            repositoryEvidenceDiagnostic(
                context,
                valid.copy(evidence = valid.evidence.map { it.copy(path = "src/Missing.kt") }),
            ),
        )
        assertEquals(
            "Repository evidence citation 1 has the wrong content hash for src/Main.kt " +
                "(expected ${"c".repeat(64)}; received \"${"d".repeat(64)}\").",
            repositoryEvidenceDiagnostic(
                context,
                valid.copy(evidence = valid.evidence.map { it.copy(contentHash = "d".repeat(64)) }),
            ),
        )
        assertNull(repositoryAnalysisIdentityDiagnostic(context, valid.copy(operations = emptyList())))
        assertEquals(
            "Analysis identity is incomplete.",
            repositoryAnalysisIdentityDiagnostic(context, valid.copy(summary = "")),
        )
    }

    @Test
    fun `repository scope coverage requires exact clauses pinned evidence and source operations`() {
        val scope = listOf("Inspect the owner.", "Add regression coverage.")
        val content = plan(1, 1, "a".repeat(40)).content.copy(
            coveredScope = scope,
            scopeCoverage = listOf(
                ExecutionPlanScopeCoverage(scope[0], listOf("src/Main.kt"), listOf(1)),
                ExecutionPlanScopeCoverage(scope[1], listOf("src/MainTest.kt"), listOf(2)),
            ),
            operations = listOf(
                ExecutionPlanOperation(1, PLAN_OPERATION_MODIFY, "src/Main.kt", null, "Change it.", listOf("Behavior works.")),
                ExecutionPlanOperation(2, PLAN_OPERATION_MODIFY, "src/MainTest.kt", null, "Test it.", listOf("Behavior works.")),
            ),
        )

        assertNull(repositoryScopeCoverageDiagnostic(scope, content))
        assertNull(
            repositoryScopeCoverageDiagnostic(
                scope,
                content.copy(scopeCoverage = content.scopeCoverage.map {
                    if (it.scope == "Add regression coverage.") it else it.copy(scope = "Inspect the owner.\u00a0")
                }),
            ),
        )
        val commaDrift = content.copy(
            scopeCoverage = content.scopeCoverage.map {
                if (it.scope == scope[1]) it.copy(scope = "Add, regression coverage.") else it
            },
        )
        assertNull(repositoryScopeIdentityDiagnostic(scope, commaDrift))
        val hyphenatedScope = listOf("Review machine-readable output.")
        assertNull(
            repositoryScopeCoverageDiagnostic(
                hyphenatedScope,
                content.copy(
                    scopeCoverage = listOf(
                        ExecutionPlanScopeCoverage("Review machine\u2011readable output.", listOf("src/Main.kt"), listOf(1))
                    ),
                ),
            ),
        )
        assertEquals(
            "Execution plan scope coverage must map every accepted scope clause exactly once. Missing: Add regression coverage.",
            repositoryScopeCoverageDiagnostic(scope, content.copy(scopeCoverage = content.scopeCoverage.take(1))),
        )
        assertEquals(
            "Execution plan scope coverage must map every accepted scope clause exactly once. Duplicated: Inspect the owner. Unexpected: Invent another scope.",
            repositoryScopeCoverageDiagnostic(
                scope,
                content.copy(scopeCoverage = listOf(
                    content.scopeCoverage.first(),
                    content.scopeCoverage.first(),
                    content.scopeCoverage.last().copy(scope = "Invent another scope."),
                    content.scopeCoverage.last(),
                )),
            ),
        )
        assertEquals(
            "Scope coverage 1 does not cite pinned evidence or a concrete source operation.",
            repositoryScopeCoverageDiagnostic(
                scope,
                content.copy(scopeCoverage = content.scopeCoverage.map { it.copy(evidencePaths = listOf("src/Missing.kt")) }),
            ),
        )
        val createContent = content.copy(
            scopeCoverage = scope.map { ExecutionPlanScopeCoverage(it, listOf("src/NewTest.kt"), listOf(1)) },
            operations = listOf(ExecutionPlanOperation(1, PLAN_OPERATION_CREATE, "src/NewTest.kt", null, "Create it.", listOf("Behavior works."))),
        )
        assertNull(repositoryScopeCoverageDiagnostic(scope, createContent))
        val modifiedWithoutDuplicateCitation = content.copy(
            scopeCoverage = scope.map { ExecutionPlanScopeCoverage(it, listOf("src/OtherTest.kt"), listOf(1)) },
            operations = listOf(ExecutionPlanOperation(1, PLAN_OPERATION_MODIFY, "src/OtherTest.kt", null, "Change it.", listOf("Behavior works."))),
        )
        assertNull(repositoryScopeCoverageDiagnostic(scope, modifiedWithoutDuplicateCitation))
        val verifyOnly = content.copy(
            evidence = content.evidence + RepositoryEvidenceCitation("src/MainTest.kt", null, "Test owner.", "d".repeat(64)),
            scopeCoverage = content.scopeCoverage.map { it.copy(operationOrders = listOf(1)) },
            operations = listOf(ExecutionPlanOperation(1, PLAN_OPERATION_VERIFY, ".", null, "Verify it.", listOf("Behavior works."))),
        )
        assertEquals(
            "Scope coverage 2 requires a CREATE or MODIFY operation for its pinned test source path: src/MainTest.kt. " +
                "DELETE and compliant evidence cannot satisfy regression scope.",
            repositoryScopeCoverageDiagnostic(scope, verifyOnly),
        )
        assertEquals(
            "Scope coverage 1 uses compliant evidence classification for evidence-only scope.",
            repositoryScopeCoverageDiagnostic(
                scope,
                content.copy(scopeCoverage = content.scopeCoverage.mapIndexed { index, coverage ->
                    if (index == 0) coverage.copy(compliantEvidencePaths = coverage.evidencePaths) else coverage
                }),
            ),
        )
        assertEquals(
            "Scope coverage 2 requires a CREATE or MODIFY operation for its pinned test source path: src/MainTest.kt. " +
                "DELETE and compliant evidence cannot satisfy regression scope.",
            repositoryScopeCoverageDiagnostic(
                scope,
                verifyOnly.copy(scopeCoverage = verifyOnly.scopeCoverage.mapIndexed { index, coverage ->
                    if (index == 1) coverage.copy(compliantEvidencePaths = coverage.evidencePaths) else coverage
                }),
            ),
        )
        val declarativeRegressionScope = listOf(
            "Deterministic typography regression coverage in frontend/src/desktopTest/kotlin/TypographyTest.kt"
        )
        assertEquals(
            "Scope coverage 1 requires a CREATE or MODIFY operation for its pinned test source path: src/MainTest.kt. " +
                "DELETE and compliant evidence cannot satisfy regression scope.",
            repositoryScopeCoverageDiagnostic(
                declarativeRegressionScope,
                verifyOnly.copy(
                    scopeCoverage = listOf(
                        ExecutionPlanScopeCoverage(
                            declarativeRegressionScope.single(),
                            listOf("src/MainTest.kt"),
                            listOf(1),
                            compliantEvidencePaths = listOf("src/MainTest.kt"),
                        )
                    ),
                ),
            ),
        )
        val deleteRegressionTest = verifyOnly.copy(
            scopeCoverage = verifyOnly.scopeCoverage.mapIndexed { index, coverage ->
                if (index == 1) coverage.copy(operationOrders = listOf(1)) else coverage
            },
            operations = listOf(
                ExecutionPlanOperation(1, PLAN_OPERATION_DELETE, "src/MainTest.kt", null, "Delete it.", listOf("Behavior works.")),
            ),
        )
        assertEquals(
            "Scope coverage 2 requires a CREATE or MODIFY operation for its pinned test source path: src/MainTest.kt. " +
                "DELETE and compliant evidence cannot satisfy regression scope.",
            repositoryScopeCoverageDiagnostic(scope, deleteRegressionTest),
        )
        val unmatchedEvidence = content.copy(
            evidence = content.evidence + RepositoryEvidenceCitation("src/Other.kt", null, "Another owner.", "d".repeat(64)),
            scopeCoverage = scope.map { ExecutionPlanScopeCoverage(it, listOf("src/Other.kt"), listOf(1)) },
        )
        assertEquals(
            "Scope coverage 2 must link an existing test mutation by adding its path to evidencePaths and its order to operationOrders: " +
                "order 2 (src/MainTest.kt).",
            repositoryScopeCoverageDiagnostic(scope, unmatchedEvidence),
        )
        val createdRegression = unmatchedEvidence.copy(
            scopeCoverage = scope.mapIndexed { index, clause ->
                ExecutionPlanScopeCoverage(clause, listOf("src/Other.kt"), if (index == 1) listOf(1, 2) else listOf(1))
            },
            operations = listOf(
                ExecutionPlanOperation(1, PLAN_OPERATION_CREATE, "src/Other.kt", null, "Create owner.", listOf("Behavior works.")),
                ExecutionPlanOperation(2, PLAN_OPERATION_CREATE, "src/NewTest.kt", null, "Create regression.", listOf("Behavior works.")),
            ),
        )
        assertNull(repositoryScopeCoverageDiagnostic(scope, createdRegression))
        val unlinkedCreatedRegression = createdRegression.copy(
            scopeCoverage = createdRegression.scopeCoverage.mapIndexed { index, coverage ->
                if (index == 1) coverage.copy(operationOrders = listOf(1)) else coverage
            },
        )
        assertEquals(
            "Scope coverage 2 must link an existing test mutation by adding its path to evidencePaths and its order to operationOrders: " +
                "order 2 (src/NewTest.kt).",
            repositoryScopeCoverageDiagnostic(scope, unlinkedCreatedRegression),
        )
        assertNull(
            repositoryScopeCoverageDiagnostic(
                listOf("Inspect the owners."),
                unmatchedEvidence.copy(
                    scopeCoverage = listOf(ExecutionPlanScopeCoverage("Inspect the owners.", listOf("src/Other.kt"), listOf(1))),
                ),
            ),
        )
    }

    @Test
    fun `execution plan store accepts compliant evidence without an operation order`() {
        val directory = createTempDirectory("repository-plan-compliant-evidence-")
        val store = FileRepositoryExecutionPlanStore(directory)
        val original = plan(1, 1, "a".repeat(40))
        val compliant = original.copy(
            content = original.content.copy(
                scopeCoverage = listOf(ExecutionPlanScopeCoverage(
                    scope = "Preserve the existing owner.",
                    evidencePaths = listOf("src/Main.kt"),
                    operationOrders = emptyList(),
                    compliantEvidencePaths = listOf("src/Main.kt"),
                )),
            ),
            hash = "",
        ).let { it.copy(hash = repositoryExecutionPlanHash(it)) }

        store.appendNext(compliant.runId) { _, _ -> compliant }

        assertEquals(compliant, store.load().single())
        val uncovered = compliant.copy(
            planId = 2,
            revision = 2,
            content = compliant.content.copy(
                scopeCoverage = compliant.content.scopeCoverage.map {
                    it.copy(compliantEvidencePaths = emptyList())
                },
            ),
            hash = "",
        ).let { it.copy(hash = repositoryExecutionPlanHash(it)) }
        assertFailsWith<IllegalArgumentException> {
            store.appendNext(uncovered.runId) { _, _ -> uncovered }
        }
    }

    @Test
    fun `verification failed candidate paths require corrective source operations`() {
        val content = plan(1, 1, "a".repeat(40)).content.copy(
            operations = listOf(
                ExecutionPlanOperation(1, PLAN_OPERATION_MODIFY, "src/Test.kt", null, "Repair test.", listOf("Behavior works.")),
                ExecutionPlanOperation(2, PLAN_OPERATION_VERIFY, ".", null, "Verify.", listOf("Behavior works.")),
            ),
        )

        assertEquals(
            "A verification-failed candidate requires corrective source operations for every changed path: src/Main.kt.",
            failedCandidateCorrectionDiagnostic(setOf("src/Main.kt", "src/Test.kt"), content),
        )
        assertNull(
            failedCandidateCorrectionDiagnostic(
                setOf("src/Main.kt", "src/Test.kt"),
                content.copy(
                    operations = listOf(
                        ExecutionPlanOperation(1, PLAN_OPERATION_MODIFY, "src/Main.kt", null, "Repair source.", listOf("Behavior works.")),
                        ExecutionPlanOperation(2, PLAN_OPERATION_MODIFY, "src/Test.kt", null, "Repair test.", listOf("Behavior works.")),
                    ),
                ),
            ),
        )
    }

    @Test
    fun `compliant evidence cannot contain a literal forbidden by acceptance criteria`() {
        val path = "frontend/src/main/GuidedGenesisWorkspace.kt"
        val scope = "Guided genesis typography in $path"
        val output = plan(1, 1, "a".repeat(40)).content.copy(
            scopeCoverage = listOf(ExecutionPlanScopeCoverage(
                scope = scope,
                evidencePaths = listOf(path),
                operationOrders = emptyList(),
                compliantEvidencePaths = listOf(path),
            )),
        )
        val criterion = "None of the bounded production files contains FontFamily.Serif or another decorative family."

        assertEquals(
            "Pinned evidence contains forbidden literal FontFamily.Serif 5 times in $path, so the execution plan must include a source mutation on that exact path. " +
                "Currently selected source mutation paths: src/Main.kt. " +
                "If the source-operation budget is full, replace a selected mutation rather than omitting $path.",
            repositoryForbiddenLiteralComplianceDiagnostic(
                listOf(criterion),
                CodingRepositoryContext(
                    listOf(CodingContextFile(
                        path,
                        "[Orchard lexical query counts: fontfamily=13, monospace=8, serif=5]\n",
                    )),
                    omittedFileCount = 0,
                ),
                output,
            ),
        )
        val mutatedOutput = output.copy(
            operations = output.operations + ExecutionPlanOperation(
                order = 2,
                action = "MODIFY",
                path = path,
                symbol = "GuidedGenesisWorkspace",
                instruction = "Replace the forbidden family.",
                acceptanceCriteria = listOf(criterion),
            ),
        )
        assertEquals(
            "Scope '$scope' marks $path compliant, but pinned evidence contains forbidden literal FontFamily.Serif 5 times.",
            repositoryForbiddenLiteralComplianceDiagnostic(
                listOf(criterion),
                CodingRepositoryContext(
                    listOf(CodingContextFile(path, "[Orchard lexical query counts: serif=5]\n")),
                    omittedFileCount = 0,
                ),
                mutatedOutput,
            ),
        )
        assertNull(repositoryForbiddenLiteralComplianceDiagnostic(
            listOf("Every remaining FontFamily.Monospace use must be machine-readable."),
            CodingRepositoryContext(listOf(CodingContextFile(path, "FontFamily.Monospace")), omittedFileCount = 0),
            output,
        ))
        assertNull(repositoryForbiddenLiteralComplianceDiagnostic(
            listOf(criterion),
            CodingRepositoryContext(
                listOf(CodingContextFile(
                    path,
                    "[Orchard lexical query counts: fontfamily=8, serif=0]\n",
                )),
                omittedFileCount = 0,
            ),
            output,
        ))
        assertNull(repositoryForbiddenLiteralComplianceDiagnostic(
            listOf(criterion),
            CodingRepositoryContext(
                listOf(
                    CodingContextFile(path, "[Orchard lexical query counts: serif=0]\n"),
                    CodingContextFile(
                        "backend/src/test/CodingWorkerTest.kt",
                        "[Orchard lexical query counts: serif=7]\n",
                    ),
                ),
                omittedFileCount = 0,
            ),
            output,
        ))
        assertEquals(
            "Scope '$scope' marks $path compliant, but pinned evidence is unavailable.",
            repositoryForbiddenLiteralComplianceDiagnostic(
                listOf(criterion),
                CodingRepositoryContext(emptyList(), omittedFileCount = 1),
                output,
            ),
        )
    }

    @Test
    fun `forbidden literal facts preserve exact path counts`() {
        val guidedGenesisPath = "frontend/src/main/GuidedGenesisWorkspace.kt"
        val binderPath = "frontend/src/main/OrchardCircuitBinder.kt"

        assertEquals(
            listOf(
                RepositoryForbiddenLiteralFact(guidedGenesisPath, "FontFamily.Serif", 6),
                RepositoryForbiddenLiteralFact(binderPath, "FontFamily.Serif", 0),
            ),
            repositoryForbiddenLiteralFacts(
                listOf("None of the bounded production files contains FontFamily.Serif or another decorative family."),
                CodingRepositoryContext(
                    listOf(
                        CodingContextFile(guidedGenesisPath, "[Orchard lexical query counts: serif=6]\n"),
                        CodingContextFile(binderPath, "[Orchard lexical query counts: serif=0]\n"),
                    ),
                    omittedFileCount = 0,
                ),
            ),
        )
    }

    @Test
    fun `architect escalation cannot contradict path bound forbidden literal facts`() {
        val binderPath = "frontend/src/main/OrchardCircuitBinder.kt"
        val claim = "The file $binderPath contains FontFamily.Serif literals required by the shared theme."

        assertEquals(
            "Architect escalation contradicts pinned evidence: $binderPath contains FontFamily.Serif 0 times, but unresolvedQuestions claims: $claim",
            repositoryArchitectEscalationEvidenceDiagnostic(
                listOf(RepositoryForbiddenLiteralFact(binderPath, "FontFamily.Serif", 0)),
                CodingRepositoryContext(emptyList(), 0),
                emptyList(),
                listOf(claim),
            ),
        )
        assertNull(repositoryArchitectEscalationEvidenceDiagnostic(
            listOf(RepositoryForbiddenLiteralFact(binderPath, "FontFamily.Serif", 1)),
            CodingRepositoryContext(emptyList(), 0),
            emptyList(),
            listOf(claim),
        ))
        assertEquals(
            "Architect escalation contradicts pinned evidence: $binderPath contains FontFamily.Serif 0 times, but unresolvedQuestions claims: " +
                "OrchardCircuitBinder.kt still contains FontFamily.Serif literals.",
            repositoryArchitectEscalationEvidenceDiagnostic(
                listOf(RepositoryForbiddenLiteralFact(binderPath, "FontFamily.Serif", 0)),
                CodingRepositoryContext(emptyList(), 0),
                emptyList(),
                listOf("OrchardCircuitBinder.kt still contains FontFamily.Serif literals."),
            ),
        )
        val absenceClaim = "Shared OrchardCircuitBinder.kt lacks FontFamily.Default; a MODIFY operation is required."
        assertEquals(
            "Architect escalation contradicts compliant pinned evidence for $binderPath: $absenceClaim",
            repositoryArchitectEscalationEvidenceDiagnostic(
                emptyList(),
                CodingRepositoryContext(emptyList(), 0),
                listOf(binderPath),
                listOf(absenceClaim),
            ),
        )
        assertEquals(
            "Architect escalation contradicts pinned source evidence for $binderPath: $absenceClaim",
            repositoryArchitectEscalationEvidenceDiagnostic(
                emptyList(),
                CodingRepositoryContext(
                    listOf(CodingContextFile(binderPath, "val body = FontFamily.Default")),
                    0,
                ),
                emptyList(),
                listOf(absenceClaim),
            ),
        )
        assertEquals(
            "Architect escalation contradicts inherited platform-default typography on $binderPath: pinned evidence contains FontFamily.Serif 0 times, " +
                "so an explicit FontFamily.Default declaration is not required. Claim: $absenceClaim",
            repositoryArchitectEscalationEvidenceDiagnostic(
                listOf(RepositoryForbiddenLiteralFact(binderPath, "FontFamily.Serif", 0)),
                CodingRepositoryContext(emptyList(), 0),
                emptyList(),
                listOf(absenceClaim),
            ),
        )
    }

    @Test
    fun `missing requested implementation requires create operations rather than architect escalation`() {
        val claim = "Missing concrete backend source files that implement the append-only correlation authority."

        assertEquals(
            "Architect escalation treats required new implementation as missing evidence; emit grounded CREATE operations instead: $claim",
            repositoryMissingImplementationEscalationDiagnostic(listOf(claim)),
        )
        assertNull(repositoryMissingImplementationEscalationDiagnostic(listOf("Two existing authorities claim ownership; which one is canonical?")))
    }

    @Test
    fun `matching create operation resolves missing implementation question`() {
        val original = plan(1, 1, "a".repeat(40)).content
        val question = "Concrete backend source files implementing immutable projection revision derivation are missing."
        val output = original.copy(
            operations = original.operations.map {
                it.copy(action = PLAN_OPERATION_CREATE, path = "src/ProjectionAuthority.kt", instruction = "Implement immutable projection revisions.")
            },
            unresolvedQuestions = listOf(question, "Which existing authority wins a real ownership conflict?"),
        )

        assertEquals(
            listOf("Which existing authority wins a real ownership conflict?"),
            compileResolvedCreateQuestions(output).unresolvedQuestions,
        )
        assertEquals(listOf(question), compileResolvedCreateQuestions(output.copy(
            operations = output.operations.map { it.copy(path = "src/Correlation.kt", instruction = "Implement correlation records.") },
            unresolvedQuestions = listOf(question),
        )).unresolvedQuestions)
    }

    @Test
    fun `derived scope operation orders may be omitted from model json`() {
        val decoded = Json.decodeFromString<ExecutionPlanScopeCoverage>(
            """{"scope":"Inbox integration","evidencePaths":["frontend/src/test/InboxTest.kt"]}""",
        )

        assertEquals(emptyList(), decoded.operationOrders)
    }

    @Test
    fun `retains earlier model authored operation for an exact required test path`() {
        val store = TransientRepositoryAnalysisAttemptStore()
        val earlier = plan(1, 1, "a".repeat(40)).content
        val uiPath = "frontend/src/desktopTest/kotlin/com/orchard/frontend/ui/InboxTest.kt"
        val retainedOperation = earlier.operations.first().copy(
            action = PLAN_OPERATION_MODIFY,
            path = uiPath,
            instruction = "Prove the integrated Inbox behavior.",
        )
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId = attemptId,
                runId = 21,
                baseRevision = "a".repeat(40),
                state = ANALYSIS_ATTEMPT_BLOCKED,
                resultStatus = RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name,
                diagnostic = "missing operation",
                rejectedPlan = earlier.copy(operations = listOf(retainedOperation)),
            )
        }
        val latest = earlier.copy(
            operations = earlier.operations.filter { it.path != uiPath },
            scopeCoverage = earlier.scopeCoverage.map { it.copy(compliantEvidencePaths = listOf(uiPath)) },
        )

        val compiled = store.compileRetainedExactPathOperations(
            21,
            "a".repeat(40),
            setOf(uiPath),
            latest,
        )

        assertEquals(retainedOperation.copy(order = compiled.operations.indexOfFirst { it.path == uiPath } + 1), compiled.operations.first { it.path == uiPath })
        assertTrue(compiled.scopeCoverage.all { uiPath !in it.compliantEvidencePaths })
        assertTrue(compiled.scopeCoverage.all { coverage ->
            uiPath !in coverage.evidencePaths || compiled.operations.first { it.path == uiPath }.order in coverage.operationOrders
        })
        assertEquals(latest, store.compileRetainedExactPathOperations(21, "a".repeat(40), setOf("other/Test.kt"), latest))
    }

    @Test
    fun `retains earlier model authored create for backend implementation scope`() {
        val store = TransientRepositoryAnalysisAttemptStore()
        val original = plan(1, 1, "a".repeat(40)).content
        val create = original.operations.first().copy(
            action = PLAN_OPERATION_CREATE,
            path = "backend/src/main/kotlin/com/orchard/backend/correlation/Correlation.kt",
        )
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId = attemptId,
                runId = 21,
                baseRevision = "a".repeat(40),
                state = ANALYSIS_ATTEMPT_BLOCKED,
                resultStatus = RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name,
                diagnostic = "missing backend source",
                rejectedPlan = original.copy(operations = listOf(create)),
            )
        }
        val latest = original.copy(
            operations = original.operations.map { it.copy(action = PLAN_OPERATION_MODIFY, path = "frontend/src/Test.kt") },
            scopeCoverage = listOf(ExecutionPlanScopeCoverage("Backend correlation authority", emptyList())),
        )

        val compiled = store.compileRetainedExactPathOperations(21, "a".repeat(40), emptySet(), latest)

        assertEquals(create.path, compiled.operations.first { it.action == PLAN_OPERATION_CREATE }.path)
    }

    @Test
    fun `retains earlier model authored test linkage for the same scope`() {
        val store = TransientRepositoryAnalysisAttemptStore()
        val original = plan(1, 1, "a".repeat(40)).content
        val scope = "Backend correlation authority and focused tests"
        val test = original.operations.first().copy(order = 2, path = "frontend/src/desktopTest/NetworkTest.kt")
        val earlier = original.copy(
            operations = listOf(test),
            scopeCoverage = listOf(ExecutionPlanScopeCoverage(scope, listOf(test.path), listOf(2))),
        )
        store.appendNext { attemptId ->
            RepositoryAnalysisAttempt(
                attemptId = attemptId,
                runId = 21,
                baseRevision = "a".repeat(40),
                state = ANALYSIS_ATTEMPT_BLOCKED,
                resultStatus = RepositoryAnalysisTickStatus.INVALID_ANALYSIS.name,
                diagnostic = "citation unavailable",
                rejectedPlan = earlier,
            )
        }
        val latest = earlier.copy(
            operations = listOf(test.copy(order = 1)),
            scopeCoverage = listOf(ExecutionPlanScopeCoverage(scope, emptyList())),
        )

        val compiled = store.compileRetainedExactPathOperations(21, "a".repeat(40), emptySet(), latest)

        assertEquals(listOf(test.path), compiled.scopeCoverage.single().evidencePaths)
        assertEquals(listOf(1), compiled.scopeCoverage.single().operationOrders)
    }

    @Test
    fun `matching test mutation resolves extension question`() {
        val original = plan(1, 1, "a".repeat(40)).content
        val question = "Does DurableConversationWorkspaceTest need extension to assert correlation behavior?"
        val output = original.copy(
            operations = original.operations.map {
                it.copy(
                    action = PLAN_OPERATION_MODIFY,
                    path = "frontend/src/desktopTest/kotlin/com/orchard/frontend/ui/DurableConversationWorkspaceTest.kt",
                )
            },
            unresolvedQuestions = listOf(question, "Which authority owns a genuine conflict?"),
        )

        assertEquals(
            listOf("Which authority owns a genuine conflict?"),
            compileResolvedTestQuestions(output).unresolvedQuestions,
        )
        assertEquals(listOf(question), compileResolvedTestQuestions(output.copy(
            operations = output.operations.map { it.copy(path = "frontend/src/desktopTest/OtherTest.kt") },
            unresolvedQuestions = listOf(question),
        )).unresolvedQuestions)
    }

    @Test
    fun `required regression mutation is not an architect question`() {
        val claim = "Is DesktopNetworkClientTest.kt sufficient, or does it require modification?"

        assertEquals(
            "Architect escalation asks whether accepted regression scope requires a test mutation; emit the required linked CREATE or MODIFY operation instead: $claim",
            repositoryRequiredTestEscalationDiagnostic(listOf("Add focused desktop tests."), listOf(claim)),
        )
        assertNull(repositoryRequiredTestEscalationDiagnostic(listOf("Inspect the production owner."), listOf(claim)))
    }

    @Test
    fun `repository analysis bounds source operations per coding slice`() {
        val original = plan(1, 1, "a".repeat(40)).content
        val operations = (1..4).map { order ->
            ExecutionPlanOperation(
                order,
                PLAN_OPERATION_MODIFY,
                "src/Owner$order.kt",
                null,
                "Update owner $order.",
                listOf("Behavior works."),
            )
        }

        assertEquals(
            "Execution plan has 13 source operations; at most 12 are allowed for this bounded coding slice. " +
                "Classify unchanged pinned paths as compliant evidence and defer additional mutations to a successor plan.",
            repositorySourceOperationBudgetDiagnostic(original.copy(operations = (1..13).map { order ->
                ExecutionPlanOperation(order, PLAN_OPERATION_MODIFY, "src/Owner$order.kt", null, "Update owner $order.", listOf("Behavior works."))
            })),
        )
        assertNull(repositorySourceOperationBudgetDiagnostic(original.copy(operations = operations)))
        val requiredThree = original.copy(
            operations = (1..13).map { order ->
                ExecutionPlanOperation(order, PLAN_OPERATION_MODIFY, "src/Owner$order.kt", null, "Update owner $order.", listOf("Behavior works."))
            },
            scopeCoverage = listOf(ExecutionPlanScopeCoverage(
                scope = "Required owners and focused tests",
                evidencePaths = (1..13).map { "src/Owner$it.kt" },
                operationOrders = (1..13).toList(),
            )),
        )
        assertEquals(
            "Execution plan has 13 source operations; at most 12 are allowed for this bounded coding slice. " +
                "Classify unchanged pinned paths as compliant evidence and defer additional mutations to a successor plan.",
            repositorySourceOperationBudgetDiagnostic(requiredThree),
        )
    }

    @Test
    fun `empty rejected correction paths fall back to broad repository analysis`() {
        val rejected = plan(1, 1, "a".repeat(40)).content.copy(
            operations = listOf(
                ExecutionPlanOperation(
                    order = 1,
                    action = PLAN_OPERATION_VERIFY,
                    path = ".",
                    instruction = "Run verification.",
                    acceptanceCriteria = listOf("Verification passes."),
                ),
            ),
            scopeCoverage = listOf(
                ExecutionPlanScopeCoverage(
                    scope = "Implement the admitted change.",
                    evidencePaths = emptyList(),
                    operationOrders = emptyList(),
                ),
            ),
        )

        assertEquals(emptyList(), focusedCorrectionContextPaths(rejected))
        assertNull(focusedCorrectionContextPathsOrNull(rejected))
    }

    @Test
    fun `implementation scope cannot be satisfied by a test mutation alone`() {
        val original = plan(1, 1, "a".repeat(40)).content
        val testOperation = original.operations.first().copy(
            order = 1,
            action = PLAN_OPERATION_MODIFY,
            path = "frontend/src/desktopTest/NetworkClientTest.kt",
        )
        val output = original.copy(
            operations = listOf(testOperation),
            scopeCoverage = listOf(ExecutionPlanScopeCoverage(
                scope = "Compose Desktop Inbox integration and focused tests",
                evidencePaths = listOf(testOperation.path),
                operationOrders = listOf(1),
            )),
        )

        assertEquals(
            "Scope coverage 1 requires a linked CREATE or MODIFY operation for concrete non-test implementation source.",
            repositoryScopeCoverageDiagnostic(listOf(output.scopeCoverage.single().scope), output),
        )
    }

    @Test
    fun `implementation diagnostic names admitted owner paired to linked test`() {
        val original = plan(1, 1, "a".repeat(40)).content
        val owner = "frontend/src/desktopMain/ui/DurableConversationWorkspace.kt"
        val test = "frontend/src/desktopTest/ui/DurableConversationWorkspaceTest.kt"
        val operation = original.operations.first().copy(order = 1, action = PLAN_OPERATION_MODIFY, path = test)
        val output = original.copy(
            operations = listOf(operation),
            scopeCoverage = listOf(ExecutionPlanScopeCoverage(
                scope = "Compose Desktop Inbox integration with focused tests",
                evidencePaths = listOf(test),
                operationOrders = listOf(1),
            )),
        )

        assertEquals(
            "Scope coverage 1 requires a linked CREATE or MODIFY operation for available production owner $owner.",
            repositoryImplementationOwnerDiagnostic(
                CodingRepositoryContext(listOf(CodingContextFile(owner, "fun DurableConversationWorkspace()")), 0),
                output,
            ),
        )
    }

    @Test
    fun `implementation owner compiler links admitted production owner from exact test operation`() {
        val original = plan(1, 1, "a".repeat(40)).content
        val owner = "frontend/src/desktopMain/ui/DurableConversationWorkspace.kt"
        val test = "frontend/src/desktopTest/ui/DurableConversationWorkspaceTest.kt"
        val operation = original.operations.first().copy(order = 1, action = PLAN_OPERATION_MODIFY, path = test)
        val output = original.copy(
            operations = listOf(operation),
            scopeCoverage = listOf(ExecutionPlanScopeCoverage(
                scope = "Compose Desktop Inbox integration with focused tests",
                evidencePaths = listOf(test),
                operationOrders = listOf(1),
            )),
        )
        val context = CodingRepositoryContext(listOf(CodingContextFile(owner, "fun DurableConversationWorkspace()")), 0)

        val compiled = compileRepositoryImplementationOwners(context, output)

        assertEquals(listOf(test, owner), compiled.operations.map { it.path })
        assertEquals(listOf(1, 2), compiled.scopeCoverage.single().operationOrders)
        assertNull(repositoryImplementationOwnerDiagnostic(context, compiled))
        assertEquals(output, compileRepositoryImplementationOwners(CodingRepositoryContext(emptyList(), 0), output))
    }

    @Test
    fun `unrelated production operation does not satisfy affine implementation owner`() {
        val original = plan(1, 1, "a".repeat(40)).content
        val owner = "frontend/src/desktopMain/ui/DurableConversationWorkspace.kt"
        val test = "frontend/src/desktopTest/ui/DurableConversationWorkspaceTest.kt"
        val backend = "backend/src/main/Correlation.kt"
        val output = original.copy(
            operations = listOf(
                original.operations.first().copy(order = 1, action = PLAN_OPERATION_MODIFY, path = test),
                original.operations.first().copy(order = 2, action = PLAN_OPERATION_CREATE, path = backend),
            ),
            scopeCoverage = listOf(ExecutionPlanScopeCoverage(
                scope = "Compose Desktop Inbox integration with focused tests",
                evidencePaths = listOf(test, backend),
                operationOrders = listOf(1, 2),
            )),
        )
        val context = CodingRepositoryContext(listOf(CodingContextFile(owner, "fun DurableConversationWorkspace()")), 0)

        assertEquals(
            "Scope coverage 1 requires a linked CREATE or MODIFY operation for available production owner $owner.",
            repositoryImplementationOwnerDiagnostic(context, output),
        )
        assertEquals(listOf(test, backend, owner), compileRepositoryImplementationOwners(context, output).operations.map { it.path })
    }

    @Test
    fun `required test evidence pins its affine production owner`() {
        val owner = "frontend/src/desktopMain/ui/DurableConversationWorkspace.kt"
        val test = "frontend/src/desktopTest/ui/DurableConversationWorkspaceTest.kt"
        val context = CodingRepositoryContext(
            listOf(
                CodingContextFile(owner, "fun DurableConversationWorkspace()"),
                CodingContextFile(test, "class DurableConversationWorkspaceTest"),
                CodingContextFile("frontend/src/desktopMain/ui/OtherWorkspace.kt", "fun OtherWorkspace()"),
            ),
            0,
        )

        assertEquals(setOf(owner), affineProductionOwnerPaths(context, setOf(test)))
        assertEquals(emptySet(), affineProductionOwnerPaths(context, emptySet()))
    }

    @Test
    fun `collected test pins affine production owner without evidence selectors`() {
        val owner = "frontend/src/desktopMain/ui/DurableConversationWorkspace.kt"
        val test = "frontend/src/desktopTest/ui/DurableConversationWorkspaceTest.kt"
        val context = CodingRepositoryContext(
            listOf(
                CodingContextFile(owner, "fun DurableConversationWorkspace()"),
                CodingContextFile(test, "class DurableConversationWorkspaceTest"),
            ),
            0,
        )
        val collectedTests = context.files.map { it.path }.filter { "/desktopTest/" in it }.toSet()

        assertEquals(setOf(owner), affineProductionOwnerPaths(context, collectedTests))
    }

    @Test
    fun `repository analysis compiles exact verification command authority`() {
        val original = plan(1, 1, "a".repeat(40)).content.copy(
            verificationCommands = listOf("invented command"),
        )
        val required = listOf("./gradlew test", "Inspect deterministic layout evidence.")

        assertEquals(
            required,
            compileRepositoryVerificationAuthority(required, original).verificationCommands,
        )
    }

    @Test
    fun `repository selectors require every matched owner and an affine test operation`() {
        val context = CodingRepositoryContext(
            listOf(
                CodingContextFile("frontend/src/main/Theme.kt", "[excerpt without declaration]", matchedEvidenceSelectorIds = listOf("owners")),
                CodingContextFile("frontend/src/main/Inbox.kt", "[excerpt without declaration]", matchedEvidenceSelectorIds = listOf("owners")),
                CodingContextFile("frontend/src/main/Body.kt", "Text(\"Body\")"),
                CodingContextFile(
                    "backend/src/test/AnalysisTest.kt",
                    "val fixture = \"FontFamily.Serif\"",
                    matchedEvidenceSelectorIds = listOf("tests"),
                ),
                CodingContextFile("frontend/src/test/TypographyTest.kt", "class TypographyTest", matchedEvidenceSelectorIds = listOf("tests")),
            ),
            omittedFileCount = 0,
        )
        val selectors = listOf(
            RepositoryEvidenceSelector(
                selectorId = "owners",
                scopeIndexes = listOf(0),
                pathGlobs = listOf("frontend/src/main/*.kt"),
                contentLiterals = listOf("PlatformTypography"),
            ),
            RepositoryEvidenceSelector(
                selectorId = "tests",
                scopeIndexes = listOf(1),
                pathGlobs = listOf("**/src/test/*.kt"),
                selection = REPOSITORY_EVIDENCE_AFFINE_TEST,
                affinitySelectorId = "owners",
            ),
        )
        val scope = listOf("Restore native typography across all surfaces.", "Add focused regression coverage.")
        val complete = plan(1, 1, "a".repeat(40)).content.copy(
            evidence = listOf(context.files[0], context.files[1], context.files[4]).map {
                RepositoryEvidenceCitation(it.path, null, "Explicit typography owner.", it.contentHash)
            },
            scopeCoverage = listOf(
                ExecutionPlanScopeCoverage(scope[0], context.files.take(2).map { it.path }, listOf(1, 2)),
                ExecutionPlanScopeCoverage(scope[1], listOf("frontend/src/test/TypographyTest.kt"), listOf(3, 4)),
            ),
            operations = listOf(
                ExecutionPlanOperation(1, PLAN_OPERATION_MODIFY, context.files[0].path, null, "Use native typography.", listOf("Behavior works.")),
                ExecutionPlanOperation(2, PLAN_OPERATION_MODIFY, context.files[1].path, null, "Review monospace.", listOf("Behavior works.")),
                ExecutionPlanOperation(3, PLAN_OPERATION_MODIFY, "frontend/src/test/TypographyTest.kt", null, "Add coverage.", listOf("Behavior works.")),
                ExecutionPlanOperation(4, PLAN_OPERATION_VERIFY, ".", null, "Verify visually.", listOf("Behavior works.")),
            ),
        )

        assertNull(repositoryScopeCoverageDiagnostic(scope, complete))
        assertEquals(
            listOf(
                "frontend/src/main/Inbox.kt",
                "frontend/src/main/Theme.kt",
                "frontend/src/test/TypographyTest.kt",
            ),
            requiredRepositoryEvidencePaths(selectors, context),
        )
        assertNull(repositoryUniversalScopeCoverageDiagnostic(scope, selectors, context, complete))
        assertNull(repositoryRequiredScopeEvidencePathsDiagnostic(scope, selectors, context, complete))
        assertNull(repositoryEvidenceSelectionDiagnostic(selectors, context))
        assertEquals(
            "Repository evidence selectors matched no required paths: owners, tests.",
            repositoryEvidenceSelectionDiagnostic(
                selectors,
                context.copy(files = context.files.map { it.copy(matchedEvidenceSelectorIds = emptyList()) }),
            ),
        )

        assertEquals(
            "Scope coverage 2 paths differ from deterministic scope authority. " +
                "Expected: frontend/src/test/TypographyTest.kt. Actual: frontend/src/main/Theme.kt.",
            repositoryRequiredScopeEvidencePathsDiagnostic(
                scope,
                selectors,
                context,
                complete.copy(scopeCoverage = complete.scopeCoverage.map {
                    if (it.scope == scope[1]) it.copy(evidencePaths = listOf(context.files[0].path)) else it
                }),
            ),
        )
        val misplacedTest = complete.copy(scopeCoverage = complete.scopeCoverage.map {
            if (it.scope == scope[0]) {
                it.copy(evidencePaths = listOf("frontend/src/test/TypographyTest.kt"), operationOrders = listOf(4))
            } else {
                it
            }
        })
        assertNull(repositoryScopeIdentityDiagnostic(scope, misplacedTest))
        assertEquals(
            "Scope coverage 1 paths differ from deterministic scope authority. " +
                "Expected: frontend/src/main/Inbox.kt, frontend/src/main/Theme.kt. " +
                "Actual: frontend/src/test/TypographyTest.kt.",
            repositoryRequiredScopeEvidencePathsDiagnostic(scope, selectors, context, misplacedTest),
        )
        val swappedScopePaths = complete.copy(scopeCoverage = complete.scopeCoverage.map {
            when (it.scope) {
                scope[0] -> it.copy(evidencePaths = listOf("frontend/src/test/TypographyTest.kt"))
                scope[1] -> it.copy(evidencePaths = listOf("frontend/src/main/Theme.kt"))
                else -> it
            }
        })
        assertEquals(
            "Scope coverage 1 paths differ from deterministic scope authority. " +
                "Expected: frontend/src/main/Inbox.kt, frontend/src/main/Theme.kt. " +
                "Actual: frontend/src/test/TypographyTest.kt.\n" +
                "Scope coverage 2 paths differ from deterministic scope authority. " +
                "Expected: frontend/src/test/TypographyTest.kt. Actual: frontend/src/main/Theme.kt.",
            repositoryRequiredScopeEvidencePathsDiagnostic(scope, selectors, context, swappedScopePaths),
        )
        val compiledScopeAuthority = compileRepositoryScopeAuthority(scope, selectors, context, swappedScopePaths)
        assertEquals(scope, compiledScopeAuthority.scopeCoverage.map { it.scope })
        assertEquals(
            listOf(
                listOf("frontend/src/main/Inbox.kt", "frontend/src/main/Theme.kt"),
                listOf("frontend/src/test/TypographyTest.kt"),
            ),
            compiledScopeAuthority.scopeCoverage.map { it.evidencePaths },
        )
        assertEquals(listOf(listOf(1, 2), listOf(3, 4)), compiledScopeAuthority.scopeCoverage.map { it.operationOrders })
        assertNull(repositoryRequiredScopeEvidencePathsDiagnostic(scope, selectors, context, compiledScopeAuthority))
        assertNull(repositoryScopeCoverageDiagnostic(scope, compiledScopeAuthority))
        val alreadyCompliantOwner = complete.copy(
            scopeCoverage = complete.scopeCoverage.map { coverage ->
                if (coverage.scope == scope[0]) {
                    coverage.copy(
                        compliantEvidencePaths = listOf("frontend/src/main/Inbox.kt"),
                        operationOrders = listOf(1, 4),
                    )
                } else {
                    coverage
                }
            },
            operations = complete.operations.filter { it.order != 2 },
        )
        val compiledAlreadyCompliantOwner = compileRepositoryScopeAuthority(scope, selectors, context, alreadyCompliantOwner)
        assertEquals(
            listOf(
                Triple(1, PLAN_OPERATION_MODIFY, "frontend/src/main/Theme.kt"),
                Triple(2, PLAN_OPERATION_MODIFY, "frontend/src/test/TypographyTest.kt"),
                Triple(3, PLAN_OPERATION_VERIFY, "."),
            ),
            compiledAlreadyCompliantOwner.operations.map { Triple(it.order, it.action, it.path) },
        )
        assertEquals(
            listOf("frontend/src/main/Inbox.kt"),
            compiledAlreadyCompliantOwner.scopeCoverage.first().compliantEvidencePaths,
        )
        assertNull(repositoryUniversalScopeCoverageDiagnostic(scope, selectors, context, compiledAlreadyCompliantOwner))
        assertNull(repositoryScopeCoverageDiagnostic(scope, compiledAlreadyCompliantOwner))
        val omittedOwnerClassification = complete.copy(
            operations = complete.operations.filter { it.path != "frontend/src/main/Inbox.kt" },
            scopeCoverage = complete.scopeCoverage.map { coverage ->
                if (coverage.scope == scope[0]) coverage.copy(compliantEvidencePaths = emptyList()) else coverage
            },
        )
        val compiledOmittedOwner = compileRepositoryScopeAuthority(scope, selectors, context, omittedOwnerClassification)
        assertEquals(
            listOf("frontend/src/main/Inbox.kt"),
            compiledOmittedOwner.scopeCoverage.first().compliantEvidencePaths,
        )
        assertNull(repositoryUniversalScopeCoverageDiagnostic(scope, selectors, context, compiledOmittedOwner))
        assertNull(repositoryScopeCoverageDiagnostic(scope, compiledOmittedOwner))
        val missingTestOperation = complete.copy(operations = complete.operations.filter { it.order != 3 })
        val compiledMissingTest = compileRepositoryScopeAuthority(
            scope,
            selectors,
            context,
            missingTestOperation,
        )
        assertEquals(
            listOf(
                Triple(1, PLAN_OPERATION_MODIFY, "frontend/src/main/Theme.kt"),
                Triple(2, PLAN_OPERATION_MODIFY, "frontend/src/main/Inbox.kt"),
                Triple(3, PLAN_OPERATION_MODIFY, "frontend/src/test/TypographyTest.kt"),
                Triple(4, PLAN_OPERATION_VERIFY, "."),
            ),
            compiledMissingTest.operations.map { Triple(it.order, it.action, it.path) },
        )
        assertEquals(listOf(listOf(1, 2), listOf(3, 4)), compiledMissingTest.scopeCoverage.map { it.operationOrders })
        assertNull(repositoryUniversalScopeCoverageDiagnostic(scope, selectors, context, compiledMissingTest))
        assertNull(repositoryScopeCoverageDiagnostic(scope, compiledMissingTest))
        assertNull(repositoryScopeAuthorityDiagnostic(scope, selectors, context, compiledMissingTest))
        assertNull(repositoryAcceptanceCoverageDiagnostic(listOf("Behavior works."), compiledMissingTest))
        assertNull(repositoryOperationShapeDiagnostic(context, compiledMissingTest))
        assertEquals(
            "Required repository paths omit evidence: frontend/src/main/Inbox.kt, frontend/src/test/TypographyTest.kt.",
            repositoryUniversalScopeCoverageDiagnostic(scope, selectors, context, complete.copy(evidence = complete.evidence.take(1))),
        )
        assertEquals(
            "Required repository paths omit source operations or explicit compliant evidence: frontend/src/main/Inbox.kt.",
            repositoryUniversalScopeCoverageDiagnostic(scope, selectors, context, complete.copy(operations = complete.operations.filter { it.order != 2 })),
        )
        val inspectionScope = "Inspect `frontend/src/main/Inbox.kt` provenance."
        assertEquals(
            "Required repository paths omit source operations or explicit compliant evidence: frontend/src/main/Inbox.kt.",
            repositoryUniversalScopeCoverageDiagnostic(
                scope + inspectionScope,
                selectors,
                context,
                complete.copy(
                    operations = complete.operations.filter { it.order != 2 },
                    scopeCoverage = complete.scopeCoverage + ExecutionPlanScopeCoverage(
                        scope = inspectionScope,
                        evidencePaths = listOf("frontend/src/main/Inbox.kt"),
                        operationOrders = listOf(4),
                    ),
                ),
            ),
        )
        val missingPinnedOwner = complete.copy(
            evidence = complete.evidence.take(1),
            operations = complete.operations.filter { it.order != 2 },
        )
        assertEquals(
            "Scope coverage 1 does not cite pinned evidence or a concrete source operation.",
            repositoryScopeCoverageDiagnostic(scope, missingPinnedOwner),
        )
        assertEquals(
            "Required repository paths omit evidence: frontend/src/main/Inbox.kt, frontend/src/test/TypographyTest.kt.\n" +
                "Required repository paths omit source operations or explicit compliant evidence: frontend/src/main/Inbox.kt.",
            repositoryScopeAuthorityDiagnostic(scope, selectors, context, missingPinnedOwner),
        )
        assertEquals(
            "Scope coverage 2 must link an existing test mutation by adding its path to evidencePaths and its order to operationOrders: " +
                "order 3 (frontend/src/test/TypographyTest.kt).",
            repositoryScopeCoverageDiagnostic(
                scope,
                complete.copy(
                    scopeCoverage = complete.scopeCoverage.map {
                        if (it.scope == scope[1]) it.copy(evidencePaths = listOf(context.files[0].path), operationOrders = listOf(1, 4)) else it
                    },
                ),
            ),
        )
        val scopeWithEvidenceOnlyClause = scope + "Produce source-diff and promotion evidence."
        val compiledMissingEvidenceOnlyScope = compileRepositoryScopeAuthority(
            scopeWithEvidenceOnlyClause,
            selectors,
            context,
            complete,
        )
        assertEquals(scopeWithEvidenceOnlyClause, compiledMissingEvidenceOnlyScope.scopeCoverage.map { it.scope })
        assertEquals(emptyList<String>(), compiledMissingEvidenceOnlyScope.scopeCoverage.last().evidencePaths)
        assertEquals(listOf(4), compiledMissingEvidenceOnlyScope.scopeCoverage.last().operationOrders)
        assertEquals(emptyList<String>(), compiledMissingEvidenceOnlyScope.scopeCoverage.last().compliantEvidencePaths)
    }

    @Test
    fun `scope authority excludes unselected create paths`() {
        val scope = listOf("Backend correlation authority and focused tests")
        val test = "backend/src/test/CorrelationTest.kt"
        val created = "backend/src/main/Correlation.kt"
        val selectors = listOf(RepositoryEvidenceSelector(
            selectorId = "tests",
            scopeIndexes = listOf(0),
            pathGlobs = listOf("backend/src/test/**"),
        ))
        val context = CodingRepositoryContext(
            listOf(CodingContextFile(test, "class CorrelationTest", matchedEvidenceSelectorIds = listOf("tests"))),
            0,
        )
        val original = plan(1, 1, "a".repeat(40)).content
        val output = original.copy(
            operations = listOf(
                original.operations.first().copy(order = 1, action = PLAN_OPERATION_CREATE, path = created),
                original.operations.first().copy(order = 2, action = PLAN_OPERATION_MODIFY, path = test),
            ),
            scopeCoverage = listOf(ExecutionPlanScopeCoverage(
                scope = scope.single(),
                evidencePaths = listOf(created, test),
                operationOrders = listOf(1, 2),
            )),
        )

        val compiled = compileRepositoryScopeAuthority(scope, selectors, context, output)

        assertEquals(listOf(test), compiled.scopeCoverage.single().evidencePaths)
        assertEquals(listOf(1), compiled.scopeCoverage.single().operationOrders)
    }

    @Test
    fun `scope authority does not leak unlinked backend creates`() {
        val scope = listOf("Backend correlation authority and focused tests", "Compose Desktop Inbox integration and focused tests")
        val test = "frontend/src/desktopTest/ui/DurableConversationWorkspaceTest.kt"
        val created = "backend/src/main/correlation/ConversationDomainCorrelation.kt"
        val selectors = listOf(RepositoryEvidenceSelector(
            selectorId = "tests",
            scopeIndexes = listOf(0, 1),
            pathGlobs = listOf("frontend/src/desktopTest/**"),
        ))
        val context = CodingRepositoryContext(
            listOf(CodingContextFile(test, "class DurableConversationWorkspaceTest", matchedEvidenceSelectorIds = listOf("tests"))),
            0,
        )
        val original = plan(1, 1, "a".repeat(40)).content
        val output = original.copy(
            operations = listOf(
                original.operations.first().copy(order = 1, action = PLAN_OPERATION_MODIFY, path = test),
                original.operations.first().copy(order = 2, action = PLAN_OPERATION_CREATE, path = created),
            ),
            scopeCoverage = scope.map { ExecutionPlanScopeCoverage(it, listOf(test), operationOrders = listOf(1)) },
        )

        val compiled = compileRepositoryScopeAuthority(scope, selectors, context, output)

        assertEquals(listOf(1), compiled.scopeCoverage[0].operationOrders)
        assertEquals(listOf(1), compiled.scopeCoverage[1].operationOrders)
    }

    @Test
    fun `execution plan provenance can persist manifest identity and graph-local trace`() {
        val baseRevision = "a".repeat(40)
        val original = plan(1, 1, baseRevision)
        val traced = original.copy(
            provenance = original.provenance.copy(
                manifestKey = RepositoryIntelligenceManifestKey(1, baseRevision, 1, 2),
                graphContextTrace = RepositoryIntelligenceContextTrace(
                    graphQuery = REPOSITORY_INTELLIGENCE_GRAPH_LOCAL_QUERY,
                    acceptedScope = listOf("Modify `src/Main.kt` for the accepted behavior."),
                    anchorPaths = listOf("src/Main.kt"),
                    selectedNodeIds = listOf("file:main"),
                    selectedPaths = listOf("src/Main.kt", "src/MainTest.kt"),
                    omittedPaths = listOf("docs/Manual.md"),
                    unresolvedBoundaryIds = listOf("boundary:reflection"),
                ),
                coordinateResolutions = listOf(
                    RepositoryCoordinateResolution("main-source", "src/Main.kt", "file:main", "c".repeat(64)),
                ),
            )
        )

        assertEquals(RepositoryIntelligenceManifestKey(1, baseRevision, 1, 2), traced.provenance.manifestKey)
        assertEquals(listOf("src/Main.kt", "src/MainTest.kt"), traced.provenance.graphContextTrace?.selectedPaths)
        assertEquals(listOf("main-source"), traced.provenance.coordinateResolutions.map { it.coordinateId })
        assertTrue(repositoryExecutionPlanHash(traced).matches(Regex("[0-9a-f]{64}")))
    }

    private fun plan(planId: Long, revision: Int, baseRevision: String): RepositoryExecutionPlan =
        newRepositoryExecutionPlan(
            planId = planId,
            runId = 7,
            revision = revision,
            projectId = 1,
            baseRevision = baseRevision,
            content = RepositoryAnalysisPlanContent(
                disposition = DISPOSITION_PARTIALLY_IMPLEMENTED,
                summary = "Reuse the existing implementation surface.",
                evidence = listOf(
                    RepositoryEvidenceCitation("src/Main.kt", "main", "The owning implementation exists.", "c".repeat(64))
                ),
                reuse = listOf("main"),
                preservedInvariants = listOf("Preserve the public entrypoint."),
                nonGoals = listOf("Do not create a parallel implementation."),
                operations = listOf(
                    ExecutionPlanOperation(1, PLAN_OPERATION_MODIFY, "src/Main.kt", "main", "Extend the existing behavior.", listOf("Behavior works."))
                ),
                verificationCommands = listOf("./gradlew test"),
            ),
            provenance = AnalysisExecutionProvenance(
                executionProfileId = "broad-repository-analysis-v1",
                bindingFingerprint = "d".repeat(64),
                promptHash = "e".repeat(64),
                contextHash = "f".repeat(64),
                outputHash = "1".repeat(64),
                modelExecutionId = planId,
            ),
        )
}
