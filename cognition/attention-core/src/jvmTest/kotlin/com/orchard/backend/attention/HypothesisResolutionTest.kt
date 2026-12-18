package com.orchard.backend.attention

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HypothesisResolutionTest {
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
