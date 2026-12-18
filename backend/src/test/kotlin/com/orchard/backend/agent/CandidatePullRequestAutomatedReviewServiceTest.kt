package com.orchard.backend.agent

import com.orchard.backend.resource.MachineResourceController
import com.orchard.backend.vector.ModelProfileOverride
import com.orchard.backend.vector.ModelGeneration
import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.TransientModelProfileSettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

class CandidatePullRequestAutomatedReviewServiceTest {
    @Test
    fun `independent evidence arriving during admission retires the pending review without inference`() = runBlocking {
        val store = TransientCandidatePullRequestStore()
        val candidate = store.appendNext(::pullRequest)
        val reviews = CandidatePullRequestReviewService(store, TransientCandidatePullRequestReviewStore())
        var calls = 0
        val provider = object : ModelProvider {
            override suspend fun triage(prompt: String): String = error("unused")
            override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspaceText: String): String = error("unused")
            override fun resourceDemand(profile: com.orchard.backend.vector.ModelExecutionProfile, inputTokens: Int):
                com.orchard.backend.resource.ModelResourceDemand {
                reviews.submit(CandidatePullRequestReviewSubmission(candidate.pullRequestId, CANDIDATE_REVIEW_CODE,
                    "independent", emptyList()))
                return super.resourceDemand(profile, inputTokens)
            }
            override suspend fun executeCircuitSynthesis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration {
                calls++
                error("review already recorded")
            }
        }
        val service = CandidatePullRequestAutomatedReviewService(store, reviews, listOf(provider),
            MachineResourceController.unrestricted())
        assertEquals(CandidateAutomatedReviewTickStatus.IDLE, service.tick().status)
        assertEquals(0, calls)
        assertEquals("independent", reviews.reviews(candidate.pullRequestId).single().reviewer)
    }

    @Test
    fun `automated reviews skip superseded candidates`() {
        val pullRequest = pullRequest(1)
        val superseded = CandidatePullRequestDisposition(
            dispositionId = 1,
            pullRequestId = pullRequest.pullRequestId,
            pullRequestHash = pullRequest.hash,
            status = CANDIDATE_DISPOSITION_SUPERSEDED,
            reason = "A corrective candidate was frozen.",
            recordedAt = "2026-08-07T00:00:00Z",
            hash = "e".repeat(64),
        )

        assertEquals(false, candidateRequiresAutomatedReview(pullRequest, superseded))
        assertEquals(true, candidateRequiresAutomatedReview(pullRequest, superseded.copy(status = CANDIDATE_DISPOSITION_REVIEW_REQUIRED)))
    }

    @Test
    fun `automated review uses the configured bounded audit aperture`() = runBlocking {
        val pullRequests = TransientCandidatePullRequestStore()
        val pullRequest = pullRequests.appendNext { pullRequestId -> pullRequest(pullRequestId) }
        val dispositions = CandidatePullRequestDispositionService(pullRequests)
        dispositions.record(pullRequest.pullRequestId, CANDIDATE_DISPOSITION_REVIEW_REQUIRED, "Candidate awaits review.")
        val reviews = CandidatePullRequestReviewService(
            pullRequests, TransientCandidatePullRequestReviewStore(), dispositionService = dispositions,
        )
        val profileSettings = TransientModelProfileSettingsStore().also { settings ->
            settings.save(listOf(ModelProfileOverride("bounded-independent-audit-v1", 20_000, 4_000)))
        }
        var observedContextWindow: Int? = null
        val service = CandidatePullRequestAutomatedReviewService(
            pullRequests,
            reviews,
            listOf(object : ModelProvider {
                override suspend fun triage(prompt: String): String = error("unused")
                override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspaceText: String): String = error("unused")
                override suspend fun executeCircuitSynthesis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration {
                    observedContextWindow = contextWindowTokens
                    return ModelGeneration("{\"findings\":[]}", 10, 3)
                }
            }),
            MachineResourceController.unrestricted(),
            profileSettings,
        )

        assertEquals(CandidateAutomatedReviewTickStatus.RECORDED, service.tick().status)
        assertEquals(20_512, observedContextWindow)
    }

    @Test
    fun `bounded actors submit all four independent conforming review authorities`() = runBlocking {
        val pullRequests = TransientCandidatePullRequestStore()
        val prompts = mutableListOf<String>()
        val pullRequest = pullRequests.appendNext { pullRequestId ->
            val draft = pullRequest(pullRequestId).copy(runtimeObligations = listOf(
                com.orchard.backend.attention.OutcomeHypothesis("archive", "Protected state survives failure.",
                    "Compare storage after restart.", "Partial write."),
            ))
            draft.copy(hash = candidatePullRequestHash(draft))
        }
        val dispositions = CandidatePullRequestDispositionService(pullRequests)
        dispositions.record(pullRequest.pullRequestId, CANDIDATE_DISPOSITION_REVIEW_REQUIRED, "Candidate awaits review.")
        val reviews = CandidatePullRequestReviewService(
            pullRequests, TransientCandidatePullRequestReviewStore(), dispositionService = dispositions,
        )
        val service = CandidatePullRequestAutomatedReviewService(
            pullRequests,
            reviews,
            listOf(object : ModelProvider {
                override suspend fun triage(prompt: String): String = error("unused")
                override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspaceText: String): String = error("unused")
                override suspend fun executeCircuitSynthesis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration {
                    prompts += prompt
                    return ModelGeneration("{\"findings\":[]}", 10, 3)
                }
            }),
            MachineResourceController.unrestricted(),
        )

        repeat(4) { assertEquals(CandidateAutomatedReviewTickStatus.RECORDED, service.tick().status) }
        val integration = prompts.single { "review cannot certify deployment" in it }
        assertTrue("\"reviewerKind\":\"INTEGRATION\"" in integration && "Compare storage after restart." in integration)

        assertEquals(
            setOf(CANDIDATE_REVIEW_CODE, CANDIDATE_REVIEW_INTENT, CANDIDATE_REVIEW_DESIGN, CANDIDATE_REVIEW_INTEGRATION),
            reviews.reviews(pullRequest.pullRequestId).map { it.kind }.toSet(),
        )
        assertEquals(CANDIDATE_DISPOSITION_ACCEPTED, dispositions.dispositions(pullRequest.pullRequestId).last().status)
        assertEquals(CandidateAutomatedReviewTickStatus.IDLE, service.tick().status)
    }

    @Test
    fun `concurrent ticks do not start overlapping automated reviews`() = runBlocking {
        val pullRequests = TransientCandidatePullRequestStore()
        val pullRequest = pullRequests.appendNext { pullRequestId -> pullRequest(pullRequestId) }
        val dispositions = CandidatePullRequestDispositionService(pullRequests)
        dispositions.record(pullRequest.pullRequestId, CANDIDATE_DISPOSITION_REVIEW_REQUIRED, "Candidate awaits review.")
        val reviews = CandidatePullRequestReviewService(
            pullRequests, TransientCandidatePullRequestReviewStore(), dispositionService = dispositions,
        )
        val generationStarted = CompletableDeferred<Unit>()
        val allowGenerationToFinish = CompletableDeferred<Unit>()
        val service = CandidatePullRequestAutomatedReviewService(
            pullRequests,
            reviews,
            listOf(object : ModelProvider {
                override suspend fun triage(prompt: String): String = error("unused")
                override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspaceText: String): String = error("unused")
                override suspend fun executeCircuitSynthesis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration {
                    generationStarted.complete(Unit)
                    allowGenerationToFinish.await()
                    return ModelGeneration("{\"findings\":[]}", 10, 3)
                }
            }),
            MachineResourceController.unrestricted(),
        )

        val first = async { service.tick() }
        generationStarted.await()
        assertEquals(CandidateAutomatedReviewTickStatus.BUSY, service.tick().status)
        allowGenerationToFinish.complete(Unit)
        assertEquals(CandidateAutomatedReviewTickStatus.RECORDED, first.await().status)
    }

    private fun pullRequest(pullRequestId: Long): CandidatePullRequest {
        val draft = CandidatePullRequest(
            pullRequestId, runId = 7, workPackageId = 3, workPackageHash = "a".repeat(64), baseRevision = "b".repeat(40),
            candidateRevision = "c".repeat(40), changedPaths = listOf("src/Main.kt"), implementationClaims = listOf("Observable behavior."),
            checks = listOf("./gradlew test"), evidence = listOf(CandidatePullRequestEvidence("TEST", "./gradlew test", true, "d".repeat(64), "Passed.")),
            deviations = emptyList(), createdAt = "2026-07-27T00:00:00Z", hash = "",
        )
        return draft.copy(hash = candidatePullRequestHash(draft))
    }
}