package com.orchard.backend.attention

import com.orchard.backend.workspace.EvidenceRecord
import com.orchard.backend.workspace.ExperienceContract
import com.orchard.backend.workspace.GENESIS_READY
import com.orchard.backend.workspace.ProjectGenesisRevision
import com.orchard.backend.workspace.WorkflowEvent
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PurposeCompletionTest {
    @Test
    fun `one absence event reevaluates both outcomes together only for the matching plan`() {
        val authority = ProjectCompletionAuthorityService()
        val control = PurposeDependencyControl("optional provider", "ISOLATION", "verify isolation")
        val first = contract().claims.single().copy(dependencyControl = control)
        val second = first.copy(claimId = "restart", statement = "Survives restart", verificationMethod = "verify restart")
        val delivery = authority.recordContract(genesis(), listOf(first, second))
        val revision = "a".repeat(40)
        val records = mutableListOf<WorkflowEvent>()
        fun capture(id: Long, kind: String, method: String, plan: String) {
            val record = evidence(id, kind, method, revision, true)
            val captures = authority.observe(delivery.projectId, delivery.genesisHash, 10, record, records, plan) {
                    _, before, after ->
                if (id == 4L) {
                    assertEquals(2, before.size)
                    assertEquals(2, after.size)
                    assertTrue(before.all { it.references.size == 1 })
                    assertTrue(after.all { it.references.size == 2 && it.references.any { ref -> ref.startsWith("evidence:4:") } })
                }
                null
            }
            records += WorkflowEvent(id, 10, record, purposeObservations = captures)
        }
        capture(1, first.verificationKind, first.verificationMethod, "current")
        capture(2, second.verificationKind, second.verificationMethod, "current")
        capture(3, control.absenceKind, control.absenceMethod, "other")
        assertTrue(records.last().purposeObservations.all { it.pair == null })
        capture(4, control.absenceKind, control.absenceMethod, "current")
        assertEquals(setOf(1L, 2L), records.last().purposeObservations.map { requireNotNull(it.pair).evidenceId }.toSet())
    }

    @Test
    fun `accepted outcome without a provider challenges the choice not the selected implementation`() {
        val directory = createTempDirectory("orchard-absence-")
        fun service() = ProjectCompletionAuthorityService(FileProjectCompletionAuthorityStore(directory))
        val authority = service()
        val control = PurposeDependencyControl("external service", "ISOLATION", "verify isolation")
        val claim = contract().claims.single().copy(dependencyControl = control)
        val contract = authority.recordContract(genesis(), listOf(claim))
        val revision = "a".repeat(40)
        val outcome = WorkflowEvent(1, 10, evidence(1, claim.verificationKind, claim.verificationMethod, revision, true))
        val absence = WorkflowEvent(2, 10, evidence(2, control.absenceKind, control.absenceMethod, revision, true))
        val observations = listOf(outcome, absence)
        fun challenges(events: List<WorkflowEvent> = observations) =
            service().dependencyChallenges(contract.projectId, contract.genesisHash, revision, events)
        authority.linkEvidence(contract.hash, claim.claimId, 1, claim.observationBoundary, absenceEvidenceId = 2)
        assertEquals(CapabilityDecision.UNRESOLVED, challenges().single().decision)
        authority.recordAcceptance(contract.hash, claim.claimId, revision, true, "owner")
        assertTrue(challenges(listOf(outcome)).isEmpty())
        assertTrue(challenges(listOf(outcome, absence.copy(runId = 11))).isEmpty())
        assertTrue(challenges(listOf(outcome, absence.copy(evidence = requireNotNull(absence.evidence)
            .copy(revision = "b".repeat(40))))).isEmpty())
        assertTrue(challenges(listOf(outcome, absence.copy(evidence = requireNotNull(absence.evidence)
            .copy(command = claim.verificationMethod)))).isEmpty())
        val challenge = challenges().single()
        assertEquals(challenge, challenges().single())
        assertEquals(3, authority.events().size)
        authority.linkEvidence(contract.hash, claim.claimId, 1, claim.observationBoundary, absenceEvidenceId = 2)
        assertEquals(challenge, challenges().single())
        assertEquals(CapabilityDecision.UNRESOLVED, challenges(listOf(outcome,
            absence.copy(evidence = requireNotNull(absence.evidence).copy(exitCode = 1, passed = false)))).single().decision)
        val implementation = AttentionClaim(control.capability, AttentionCondition.NECESSARY, "worker", "trial", revision)
        val choice = AttentionRequirement(1, implementation, false, listOf(0))
        val supported = AttentionEvidence(implementation, AttentionFact(AttentionEvidenceKind.LOCAL, "trial", CapabilityDecision.SUPPORTED))
        fun evaluate(required: Boolean): AttentionEvaluation {
            val edges = listOf(challenge).outcomeEdges(choice.copy(mandatory = required), listOf(challenge.criterion))
            return AttentionDependencyGraph(mapOf(1 to emptyList(), 2 to listOf(1), 3 to emptyList()),
                listOf(choice) + edges.map { it.first }).evaluate(listOf(supported) + edges.mapNotNull { it.second })
        }
        val decision = evaluate(false)
        val next = requireNotNull(decision.nextObjective())
        assertEquals(AttentionDecision.REPLAN, next.decision)
        assertEquals(listOf(1, 2), next.suspendedOrders)
        assertEquals(claim.statement, next.requirement.purpose)
        assertEquals(listOf("evidence:1:${"d".repeat(64)}", "evidence:2:${"d".repeat(64)}"), next.evidenceReferences)
        assertEquals(AttentionDecision.RETAIN, decision.project(listOf(3)).single().decision)
        assertEquals(AttentionDecision.OWNER_REVIEW, evaluate(true).decision)
        assertTrue(listOf(challenge).outcomeEdges(choice, listOf(challenge.criterion.copy(verification = "other"))).isEmpty())
        assertTrue(listOf(challenge).outcomeEdges(choice.copy(claim = implementation.copy(capability = "other")),
            listOf(challenge.criterion)).isEmpty())
        authority.recordAcceptance(contract.hash, claim.claimId, revision, false, "owner")
        assertEquals(CapabilityDecision.UNRESOLVED, challenges().single().decision)
    }

    @Test
    fun `project is done only when purpose claims have revision bound evidence and acceptance`() {
        val contract = contract()
        val revision = "a".repeat(40)
        val evidence = listOf(evidence(1, "JOURNEY", "./gradlew journeyTest", revision, passed = true))
        val links = listOf(PurposeEvidenceLink("CLAIM-JOURNEY", contract.hash, 1, "public interface after restart"))

        val unaccepted = assessProjectCompletion(contract, revision, evidence, links, emptyList(), setOf("CLAIM-JOURNEY"))
        val accepted = assessProjectCompletion(
            contract,
            revision,
            evidence,
            links,
            listOf(PurposeClaimAcceptance("CLAIM-JOURNEY", contract.hash, revision, true, "product-owner")),
            setOf("CLAIM-JOURNEY"),
        )

        assertFalse(unaccepted.done)
        assertEquals(PURPOSE_CLAIM_EVIDENCE_PASSED, unaccepted.claimStates.single().state)
        assertTrue(accepted.done)
        assertEquals(PURPOSE_CLAIM_ACCEPTED, accepted.claimStates.single().state)
    }

    @Test
    fun `implementation and wrong revision evidence do not imply project completion`() {
        val contract = contract()
        val target = "a".repeat(40)
        val assessment = assessProjectCompletion(
            contract,
            target,
            listOf(evidence(1, "JOURNEY", "./gradlew journeyTest", "b".repeat(40), passed = true)),
            listOf(PurposeEvidenceLink("CLAIM-JOURNEY", contract.hash, 1, "public interface after restart")),
            listOf(PurposeClaimAcceptance("CLAIM-JOURNEY", contract.hash, target, true, "product-owner")),
            setOf("CLAIM-JOURNEY"),
        )

        assertFalse(assessment.done)
        assertEquals(PURPOSE_CLAIM_IMPLEMENTED_UNVERIFIED, assessment.claimStates.single().state)
    }

    @Test
    fun `evidence at the wrong observation boundary cannot satisfy the purpose claim`() {
        val contract = contract()
        val revision = "a".repeat(40)
        val assessment = assessProjectCompletion(
            contract,
            revision,
            listOf(evidence(1, "JOURNEY", "./gradlew journeyTest", revision, passed = true)),
            listOf(PurposeEvidenceLink("CLAIM-JOURNEY", contract.hash, 1, "serializer unit test")),
            listOf(PurposeClaimAcceptance("CLAIM-JOURNEY", contract.hash, revision, true, "product-owner")),
        )

        assertFalse(assessment.done)
        assertEquals(PURPOSE_CLAIM_DEFINED, assessment.claimStates.single().state)
    }

    @Test
    fun `required skill cannot be skipped before purpose claim acceptance`() {
        val base = contract()
        val contract = base.copy(
            claims = base.claims.map { it.copy(requiredSkillIds = listOf("journey-observation-v1")) },
            hash = "",
        ).let { it.copy(hash = projectCompletionContractHash(it)) }
        val revision = "a".repeat(40)
        val evidence = listOf(evidence(1, "JOURNEY", "./gradlew journeyTest", revision, passed = true))
        val links = listOf(PurposeEvidenceLink("CLAIM-JOURNEY", contract.hash, 1, "public interface after restart"))
        val acceptances = listOf(PurposeClaimAcceptance("CLAIM-JOURNEY", contract.hash, revision, true, "product-owner"))

        val skipped = assessProjectCompletion(contract, revision, evidence, links, acceptances)
        val executed = assessProjectCompletion(
            contract,
            revision,
            evidence,
            links,
            acceptances,
            skillExecutions = listOf(PurposeSkillExecution(
                "journey-observation-v1",
                1,
                contract.hash,
                "CLAIM-JOURNEY",
                "e".repeat(64),
                "f".repeat(64),
                true,
            )),
        )

        assertFalse(skipped.done)
        assertEquals(listOf("journey-observation-v1"), skipped.claimStates.single().missingSkillIds)
        assertTrue(executed.done)
    }

    @Test
    fun `completion compiler rejects claims outside admitted purpose outcomes`() {
        val error = runCatching {
            compileProjectCompletionContract(
                genesis(),
                listOf(PurposeClaimDefinition("CLAIM-X", "Invented outcome", "Something works.", "TEST", "./gradlew test", "public API")),
            )
        }.exceptionOrNull()

        assertEquals("Project completion claim does not trace to an admitted outcome.", error?.message)
    }

    @Test
    fun `completion authority survives restart and reconstructs accepted purpose`() {
        val directory = createTempDirectory("orchard-purpose-completion-")
        val service = ProjectCompletionAuthorityService(FileProjectCompletionAuthorityStore(directory))
        val contract = service.recordContract(genesis(), contract().claims)
        val revision = "a".repeat(40)
        service.linkEvidence(contract.hash, "CLAIM-JOURNEY", 1, "public interface after restart")
        service.recordAcceptance(contract.hash, "CLAIM-JOURNEY", revision, true, "product-owner")

        val recovered = ProjectCompletionAuthorityService(FileProjectCompletionAuthorityStore(directory))
        val assessment = recovered.assess(
            contract.hash,
            revision,
            listOf(evidence(1, "JOURNEY", "./gradlew journeyTest", revision, passed = true)),
        )

        assertTrue(assessment.done)
        assertEquals(3, recovered.events().size)
    }

    private fun contract() = compileProjectCompletionContract(
        genesis(),
        listOf(PurposeClaimDefinition(
            "CLAIM-JOURNEY",
            "A user completes the governed journey.",
            "The governed journey completes through the public interface.",
            "JOURNEY",
            "./gradlew journeyTest",
            "public interface after restart",
        )),
    )

    private fun genesis() = ProjectGenesisRevision(
        genesisId = 4,
        projectId = 1,
        revision = 5,
        phase = GENESIS_READY,
        productIntent = "Let teams deliver governed software with justified completion.",
        experience = ExperienceContract(
            audience = "Software teams",
            productPromise = "A user completes the governed journey.",
            primaryJourney = listOf("A user completes the governed journey."),
            interactionPrinciples = listOf("Authority remains visible."),
            emotionalQualities = listOf("Trustworthy"),
            mustNotFeelLike = listOf("An opaque coding loop"),
            accessibility = listOf("Keyboard operation remains complete."),
        ),
        admitted = true,
        actor = "owner",
        hash = "c".repeat(64),
    )

    private fun evidence(
        id: Long,
        kind: String,
        command: String,
        revision: String,
        passed: Boolean,
    ) = EvidenceRecord(id, kind, revision, command, if (passed) 0 else 1, "d".repeat(64), "Observed result.", "test", passed, "2026-09-12T00:00:00Z")
}