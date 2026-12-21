package com.orchard.backend.attention

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HypothesisResolutionTest {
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
