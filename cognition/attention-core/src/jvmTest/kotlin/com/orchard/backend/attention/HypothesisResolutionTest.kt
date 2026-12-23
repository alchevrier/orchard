package com.orchard.backend.attention

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HypothesisResolutionTest {
    @Test
    fun `candidate action dependencies select their unresolved source linked question`() {
        val sources = linkedMapOf("message:1@source" to "Archive entries; show unprocessed first.",
            "message:2@source" to "Unprocessed might exclude drafts.")
        val question = IntakeQuestionCandidate(1, 1, "Unprocessed might exclude drafts.",
            "Are drafts excluded?", "message:2@source", "analysis-hash")
        val archive = IntakeActionCandidate(0, 0, 0, "Archive entries; show unprocessed first.",
            "Archive entries", "message:1@source", "analysis-hash")
        val show = IntakeActionCandidate(0, 0, 1, "Archive entries; show unprocessed first.",
            "show unprocessed first", "message:1@source", "analysis-hash",
            listOf(question), listOf(IntakeQualifierCandidate("unprocessed first", "prioritizes unprocessed entries")))
        fun attention(actions: List<IntakeActionCandidate>, questions: List<IntakeQuestionCandidate>) =
            requirementAttention(sources, "revision", "analysis-hash", emptyList(),
                actionCandidates = actions, questionCandidates = questions)
        val review = requireNotNull(attention(listOf(archive, show), listOf(question)).actionReview)
        assertEquals(listOf(emptyList(), emptyList(), listOf(1)), review.dependencies.map { it.dependsOn })
        assertEquals(question.question, review.next?.requirement?.purpose)
        assertEquals("unprocessed first", review.actions[1].qualifiers.single().quote)
        assertEquals(listOf(1, 3), review.next?.suspendedOrders)
        assertTrue(review.dependencies.all { it.decision == AttentionDecision.INVESTIGATE &&
            it.prerequisites.all { dependency -> dependency.evidence.isEmpty() && !dependency.requirement.mandatory } })
        assertFailsWith<IllegalArgumentException> { attention(listOf(show.copy(quote = "Fabricated")), listOf(question)) }
        assertFailsWith<IllegalArgumentException> {
            attention(listOf(show.copy(qualifiers = listOf(IntakeQualifierCandidate("Fabricated", "priority")))), listOf(question))
        }
        assertFailsWith<IllegalArgumentException> { attention(listOf(show), listOf(question.copy(analysisReference = "other"))) }
        assertFailsWith<IllegalArgumentException> {
            attention(listOf(archive.copy(analysisReference = "old-receipt")), emptyList())
        }
        assertFailsWith<IllegalArgumentException> { attention(listOf(show), emptyList()) }
    }

    @Test
    fun `source linked candidate questions do not establish baseline applicability`() {
        val practice = IntakeBaselinePractice("PRACTICE_A", "REQUIRED", "When relevant", "Protect authority.")
        val candidate = IntakeConceptCandidate(0, "Record a task.", "Durability", "A record may persist.",
            listOf(practice.id), "message:1@source", "analysis-hash", "baseline-one")
        val attention = requirementAttention(mapOf("message:1@source" to "Record a task."), "revision-one",
            "analysis-hash", emptyList(), "baseline-two", listOf(practice), listOf(candidate))
        val question = attention.baselineQuestions.single()
        assertEquals(listOf(candidate), question.candidateConcepts)
        assertEquals(AttentionDecision.INVESTIGATE, question.dependency.decision)
        assertTrue(question.dependency.evidence.isEmpty())
        val assignment = requireNotNull(reviewIntake(mapOf("source" to "Record a task."), listOf("Different.")).planningAssignment())
        assertEquals(assignment, assignment.considerIntakeConcepts(emptyList()))
        assertTrue("support or refutation" in assignment.considerIntakeConcepts(listOf(candidate)).question)
        assertFailsWith<IllegalArgumentException> {
            requirementAttention(mapOf("message:1@source" to "Record a task."), "revision-one", "analysis-hash",
                emptyList(), "baseline-two", listOf(practice), listOf(candidate.copy(practiceIds = listOf("UNKNOWN"))))
        }
        assertFailsWith<IllegalArgumentException> {
            requirementAttention(mapOf("message:1@source" to "Record a task."), "revision-one", "analysis-hash",
                emptyList(), "baseline-two", listOf(practice), listOf(candidate.copy(quote = "Fabricated.")))
        }
    }

    @Test
    fun `intake keeps baseline applicability unresolved and bound to the baseline and request revisions`() {
        val practices = listOf(
            IntakeBaselinePractice("PRACTICE_A", "REQUIRED", "When an authority is persisted", "Protect authority."),
            IntakeBaselinePractice("PRACTICE_B", "ADVISORY", "When decisions exist", "Record evidence."),
        )
        fun attention(revision: String, baseline: String) = requirementAttention(
            mapOf("message:1@source" to "Record a task."), revision, null, emptyList(), baseline, practices,
        )
        val initial = attention("revision-one", "baseline-one")
        assertEquals(listOf(0), initial.assignment?.openIndexes)
        assertEquals(practices, initial.baselineQuestions.map { it.practice })
        assertTrue(initial.baselineQuestions.all {
            it.dependency.decision == AttentionDecision.INVESTIGATE &&
                it.dependency.evidence.isEmpty() && !it.dependency.requirement.mandatory &&
                it.dependency.requirement.criterionIndexes.isEmpty()
        })
        val changedBaseline = attention("revision-one", "baseline-two")
        val changedRequest = attention("revision-two", "baseline-one")
        assertEquals(initial.next, changedBaseline.next)
        assertTrue(initial.baselineQuestions.zip(changedBaseline.baselineQuestions).all { (before, after) ->
            before.dependency.requirement.claim.environment != after.dependency.requirement.claim.environment
        })
        assertTrue(initial.baselineQuestions.zip(changedRequest.baselineQuestions).all { (before, after) ->
            before.dependency.requirement.claim.scope != after.dependency.requirement.claim.scope
        })
    }

    @Test
    fun `intake preserves exact values and treats paraphrase as unresolved not contradicted`() {
        val sources = linkedMapOf("original" to "Support v1.2. Keep Case.\nRecord failures.", "feedback" to "Use local storage.")
        val review = reviewIntake(sources, listOf("Support v1.2. Keep case.", "Log failures.", "Use local storage."))
        assertEquals(listOf(1, 2), review.openIndexes)
        val next = requireNotNull(review.next)
        assertEquals(AttentionDecision.INVESTIGATE, next.decision)
        assertEquals(listOf("original"), next.evidenceReferences)
        assertEquals("Keep Case.", next.requirement.purpose)
        assertEquals(listOf(1, 2), next.suspendedOrders)
        assertEquals(null, reviewIntake(sources, sources.values.toList()).assignment())
    }

    @Test
    fun `an unsupported proposal choice remains a question even after all source passages are present`() {
        val source = mapOf("request" to "Save records.")
        val review = reviewIntake(source, listOf("Save records.", "Use a hosted database."))
        assertTrue(review.openIndexes.isEmpty())
        assertEquals(listOf(1), review.ungroundedFields)
        assertEquals("Use a hosted database.", review.next?.requirement?.purpose)
        assertTrue(requireNotNull(review.planningAssignment()).question.contains("necessary"))
        assertEquals(listOf(1), verificationPlanningAssignment("basis", "Save records.\nReject duplicates.",
            listOf("Save records."))?.openIndexes)
        assertEquals(null, verificationPlanningAssignment("basis", "Save records.", listOf("Save records.")))
    }

    @Test
    fun `input sensitivity requires a successful positive and an ordinary negative exit`() {
        val trial = InputOmissionTrial("src/task", "a".repeat(40), "b".repeat(64),
            0, "c".repeat(64), 1, "d".repeat(64))
        assertEquals(CapabilityDecision.SUPPORTED, trial.decision)
        assertEquals(CapabilityDecision.CONTRADICTED, trial.copy(absentExit = 0).decision)
        assertEquals(CapabilityDecision.UNRESOLVED, trial.copy(presentExit = 1).decision)
        for (failure in listOf(124, 126, 127, 137)) {
            assertEquals(CapabilityDecision.UNRESOLVED, trial.copy(absentExit = failure).decision)
        }
    }

    @Test
    fun `investigate an open input before its mandatory consumer and retire it once established`() {
        fun check(subject: String, parents: List<Int> = emptyList(), condition: AttentionCondition = AttentionCondition.AVAILABLE) =
            HypothesisCheck(OutcomeHypothesis(subject, "readable", "read succeeds", "read fails"),
                "revision", listOf("read-v1"), condition, parents = parents)
        val checks = listOf(check("independent", condition = AttentionCondition.NECESSARY),
            check("input", condition = AttentionCondition.NECESSARY), check("consumer", listOf(2)),
            check("report", listOf(3)))
        val initial = resolveHypotheses(checks, emptyList()).evaluation
        val objective = requireNotNull(initial.nextObjective())
        assertEquals("input", objective.requirement.claim.scope)
        assertEquals(listOf(2, 3, 4), objective.suspendedOrders)
        val receipt = AttentionEvidence(objective.requirement.claim,
            AttentionFact(AttentionEvidenceKind.LOCAL, "input-read", CapabilityDecision.SUPPORTED))
        val revised = resolveHypotheses(checks, listOf(receipt)).evaluation
        val transition = revised.transitionFrom(initial)
        assertEquals("consumer", transition.objective?.requirement?.claim?.scope)
        assertEquals(listOf(2, 3, 4), transition.changedOrders)
        assertEquals(initial.project(listOf(1)), revised.project(listOf(1)))
    }

    @Test
    fun `conflicting observations take precedence over an equal missing check but never override owner review`() {
        val checks = listOf("first", "second").map {
            HypothesisCheck(OutcomeHypothesis(it, "visible", "present", "absent"), "basis", listOf("inspect"))
        }
        val claim = checks.last().claims.getValue("inspect")
        val positive = AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL, "a", CapabilityDecision.SUPPORTED))
        val negative = AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL, "b", CapabilityDecision.CONTRADICTED))
        fun objective(vararg facts: AttentionEvidence) = resolveHypotheses(checks, facts.toList()).evaluation.nextObjective()
        val conflict = requireNotNull(objective(positive, negative))
        assertEquals(claim, conflict.requirement.claim)
        assertEquals(listOf("a", "b"), conflict.evidenceReferences)
        assertEquals(conflict, objective(negative, positive, negative))
        assertEquals(DependencyAction.OWNER_REVIEW, objective(negative)?.action)
        assertEquals("first", objective(positive)?.requirement?.claim?.scope)
    }

    @Test
    fun `unfamiliar controls reuse independent facts only for the original question and method`() {
        val rule = OutcomeHypothesis("rules/Format.nova", "The record keeps its value.",
            "Compare the decoded result.", "A changed value.")
        val consumer = OutcomeHypothesis("src/Answer.flux", "The output is visible.",
            "Observe output.", "No output.")
        fun checks(basis: String = "first", decode: String = "decode-v1", question: OutcomeHypothesis = rule) = listOf(
            HypothesisCheck(question, basis, listOf("encode-v1", decode)),
            HypothesisCheck(consumer, "stable", listOf("observe-v1"), parents = listOf(1)),
        )
        val initial = checks()
        val missing = resolveHypotheses(initial, emptyList())
        assertEquals(listOf(rule, consumer), missing.outstanding)
        val facts = initial.flatMap { check ->
            check.claims.map { (method, claim) ->
                AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL, "receipt:$method", CapabilityDecision.SUPPORTED))
            }
        }
        val settled = resolveHypotheses(checks(), facts.reversed())
        assertTrue(settled.outstanding.isEmpty())
        assertEquals(null, settled.evaluation.nextObjective())
        val retained = settled.evaluation.project(listOf(2)).flatMap { it.prerequisites }.flatMap { edge ->
            edge.evidence.map { AttentionEvidence(edge.requirement.claim, it) }
        }
        for (changed in listOf(checks(basis = "second"), checks(decode = "decode-v2"),
            checks(question = rule.copy(refutation = "A changed value or type.")))) {
            val reopened = resolveHypotheses(changed, retained)
            assertEquals(listOf(changed.first().hypothesis), reopened.outstanding)
            assertEquals(listOf(1, 2), reopened.evaluation.transitionFrom(settled.evaluation).changedOrders)
            assertEquals(listOf(1, 2), reopened.evaluation.nextObjective()?.suspendedOrders)
        }
        val first = facts.first()
        val research = first.copy(fact = first.fact.copy(kind = AttentionEvidenceKind.RESEARCH))
        assertEquals(listOf(rule), resolveHypotheses(checks(), facts.drop(1) + research).outstanding)
        val contradiction = first.copy(fact = first.fact.copy(reference = "counterexample", decision = CapabilityDecision.CONTRADICTED))
        assertEquals(AttentionDecision.OWNER_REVIEW, resolveHypotheses(checks(), facts.drop(1) + contradiction).evaluation.decision)
        assertEquals(AttentionDecision.INVESTIGATE, resolveHypotheses(checks(), facts + contradiction).evaluation.decision)
    }
}
