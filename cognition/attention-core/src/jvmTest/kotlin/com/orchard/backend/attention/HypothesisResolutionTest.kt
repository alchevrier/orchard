package com.orchard.backend.attention

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HypothesisResolutionTest {
    @Test
    fun `a source named choice holds only its unique action without changing question identity`() {
        val source = "Publish the bulletin.\nPrint a copy.\nWe have not decided whether publish should run now or at noon.\nPublish the summary."
        val question = IntakeQuestionCandidate(2, 2, source.lines()[2], "When?", "source", "receipt")
        val actions = listOf("Publish the bulletin", "Print").mapIndexed { index, name ->
            IntakeActionCandidate(index, index, 0, source.lines()[index], name, "source", "receipt")
        }
        fun review(candidates: List<IntakeActionCandidate>, answers: Map<String, String> = emptyMap(),
                   proposed: IntakeQuestionCandidate = question) =
            requireNotNull(requirementAttention(mapOf("source" to source), "revision", "receipt", emptyList(),
                actionCandidates = candidates, questionCandidates = listOf(proposed), answers = answers).actionReview)
        val pending = review(actions)
        assertEquals(listOf("Print"), pending.refinableActions().map { it.quote })
        assertEquals(question.reference(), pending.waitingForUser().single().question.reference())
        assertEquals(IntakeQuestionActionTargetCandidate(0, "Publish the bulletin"), pending.waitingForUser().single().sourceActionTarget)
        assertEquals("Publish the bulletin.", pending.waitingForUser().single().actionBlocks.single().actionClause)
        assertEquals(IntakeActionBlockEvidence.SOURCE, pending.waitingForUser().single().actionBlocks.single().evidence)
        assertEquals(actions, review(actions, mapOf(question.reference() to "answer")).refinableActions())
        val wrongTarget = IntakeQuestionActionTargetCandidate(1, "Print")
        val wrong = review(actions, proposed = question.copy(actionTargets = listOf(wrongTarget)))
        assertEquals(listOf("Print"), wrong.refinableActions().map { it.quote })
        assertEquals(listOf(wrongTarget), wrong.relationshipReviews.single().actionTargets)
        val ambiguous = actions + actions.first().copy(passage = 3, clauseIndex = 3, clauseQuote = source.lines()[3], quote = "Publish the summary")
        val unresolved = review(ambiguous)
        assertEquals(ambiguous, unresolved.refinableActions())
        assertEquals(listOf(0, 3), unresolved.relationshipReviews.single().actionTargets.map { it.passage })
        assertTrue(unresolved.waitingForUser().single().actionBlocks.isEmpty())
    }

    @Test
    fun `explicit operation parameters hold distinct actions but a narrower repeat case stays in review`() {
        val lines = listOf(
            "Tag entries for follow-up.", "File the completed forms.", "Index the reference books.", "Scan paper forms.",
            "We still need to define what triggers the timer for tagging: submission or approval.",
            "For filing, the open decision is the timing: daily versus weekly.",
            "We haven't settled whether a repeat index should update the index or rebuild it.",
            "There is no decision on how many forms will arrive, but this is not a prerequisite for scanning.",
        )
        val actions = listOf("Tag", "File", "Index", "Scan").mapIndexed { index, quote ->
            IntakeActionCandidate(index, index, 0, lines[index], quote, "source", "receipt")
        }
        val questions = listOf("What starts the timer?", "When should filing run?", "Update or rebuild?", "How many forms?")
            .mapIndexed { index, text ->
                val passage = index + actions.size
                IntakeQuestionCandidate(passage, passage, lines[passage], text, "source", "receipt")
            }
        fun review(answers: Map<String, String> = emptyMap()) = requireNotNull(requirementAttention(
            mapOf("source" to lines.joinToString("\n")), "revision", "receipt", emptyList(),
            actionCandidates = actions, questionCandidates = questions, answers = answers,
        ).actionReview)
        val pending = review()
        assertEquals(listOf("Tag", "File"), pending.waitingForUser().flatMap { it.actionBlocks }.map { it.target.actionQuote })
        assertTrue(pending.waitingForUser().flatMap { it.actionBlocks }.all { it.evidence == IntakeActionBlockEvidence.SOURCE })
        assertEquals(listOf("Index", "Scan"), pending.refinableActions().map { it.quote })
        assertEquals(listOf(IntakeQuestionActionTargetCandidate(2, "Index")),
            pending.relationshipReviews.single { it.passage == 6 }.actionTargets)
        assertTrue(pending.relationshipReviews.single { it.passage == 7 }.actionTargets.isEmpty())

        val answered = review(mapOf(questions.first().reference() to "answer"))
        assertEquals(listOf("Tag", "Index", "Scan"), answered.refinableActions().map { it.quote })
        assertEquals(listOf("File"), answered.waitingForUser().flatMap { it.actionBlocks }.map { it.target.actionQuote })
    }

    @Test
    fun `model target without source necessity stays in review and does not hold draft work`() {
        val sources = linkedMapOf("message:1@source" to "Archive entries; show unprocessed first.",
            "message:2@source" to "Unprocessed might exclude drafts.")
        val question = IntakeQuestionCandidate(1, 1, "Unprocessed might exclude drafts.",
            "Are drafts excluded?", "message:2@source", "analysis-hash",
            actionTargets = listOf(IntakeQuestionActionTargetCandidate(0, "show unprocessed first")))
        val archive = IntakeActionCandidate(0, 0, 0, "Archive entries; show unprocessed first.",
            "Archive entries", "message:1@source", "analysis-hash")
        val show = IntakeActionCandidate(0, 0, 1, "Archive entries; show unprocessed first.",
            "show unprocessed first", "message:1@source", "analysis-hash",
            listOf(question), listOf(IntakeQualifierCandidate("unprocessed first", "prioritizes unprocessed entries")))
        fun attention(actions: List<IntakeActionCandidate>, questions: List<IntakeQuestionCandidate>) =
            requirementAttention(sources, "revision", "analysis-hash", emptyList(),
                actionCandidates = actions, questionCandidates = questions)
        val review = requireNotNull(attention(listOf(archive, show), listOf(question)).actionReview)
        assertEquals(listOf(emptyList(), emptyList(), emptyList()), review.dependencies.map { it.dependsOn })
        assertEquals(listOf(archive, show), review.refinableActions())
        assertEquals(question.actionTargets, review.relationshipReviews.single().actionTargets)
        assertEquals(question.question, review.next?.requirement?.purpose)
        assertEquals("unprocessed first", review.actions[1].qualifiers.single().quote)
        assertEquals(listOf(1), review.next?.suspendedOrders)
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
    fun `answering one of two source choices for an action does not release the other`() {
        val lines = listOf("Publish the bulletin.", "Print a copy.",
            "We have not decided whether publish should run now or at noon.",
            "We still need to decide whether publish should use email or the notice board.")
        val actions = listOf("Publish", "Print").mapIndexed { index, name ->
            IntakeActionCandidate(index, index, 0, lines[index], name, "source", "receipt")
        }
        val questions = listOf("When?", "Which channel?").mapIndexed { index, text ->
            IntakeQuestionCandidate(index + 2, index + 2, lines[index + 2], text, "source", "receipt")
        }
        val partial = requireNotNull(requirementAttention(mapOf("source" to lines.joinToString("\n")),
            "revision", "receipt", emptyList(), actionCandidates = actions, questionCandidates = questions,
            answers = mapOf(questions.first().reference() to "answer")).actionReview)
        assertEquals(listOf(questions.last()), partial.waitingForUser().map { it.question })
        assertEquals(listOf(actions.last()), partial.refinableActions())
    }

    @Test
    fun `an unmodeled action object produces a source linked review without holding refinement`() {
        val source = "Record each loan."
        val action = IntakeActionCandidate(
            0, 0, 0, source, "Record each loan", "message:1@source", "analysis-hash",
            qualifiers = listOf(IntakeQualifierCandidate("each loan", "object of action")),
        )
        val review = requireNotNull(requirementAttention(
            mapOf("message:1@source" to source),
            "revision",
            "analysis-hash",
            emptyList(),
            actionCandidates = listOf(action),
        ).actionReview)

        val question = review.questions.single()
        assertTrue(question.question.contains("each loan"))
        assertEquals(listOf(IntakeQuestionActionTargetCandidate(0, action.quote)), question.actionTargets)
        assertEquals(listOf(question), review.actions.single().questions)
        assertEquals(listOf(emptyList(), emptyList()), review.dependencies.map { it.dependsOn })
        assertTrue(review.waitingForUser().isEmpty())
        assertEquals(listOf(1), review.questionWork.single().suspendedOrders)
        assertEquals(review.actions, review.refinableActions())
    }

    @Test
    fun `reviewing a declared object preserves recorded answers and does not match embedded words`() {
        fun review(objectQuote: String, declared: Boolean, answers: Map<String, String> = emptyMap()): IntakeActionReview {
            val source = "Archive $objectQuote."
            val action = IntakeActionCandidate(0, 0, 0, source, "Archive", "message:1@source", "analysis-hash",
                qualifiers = listOf(IntakeQualifierCandidate(objectQuote, "object of action")))
            val models = if (declared) listOf(IntakeDataModelCandidate(
                0, 0, source, "code", "Code", "Identifies the archived entity.", emptyList(),
                "message:1@source", "analysis-hash", IntakeDataModelAttributeState.UNSPECIFIED,
            )) else emptyList()
            return requireNotNull(requirementAttention(mapOf(action.messageReference to source), "revision", action.analysisReference,
                emptyList(), actionCandidates = listOf(action), modelCandidates = models, answers = answers).actionReview)
        }
        val prior = review("each code", declared = false)
        val oldQuestion = prior.questionWork.single().question
        val current = review("each code", declared = true)
        val linkReview = current.questionWork.single { !it.requiresUserInput }
        assertEquals(oldQuestion.reference(), linkReview.question.reference())
        assertEquals(prior.actions.single().reference(), current.actions.single().reference())
        assertEquals(current.actions, current.refinableActions())
        assertTrue(current.dependencies.any { operation ->
            operation.prerequisites.any { it.requirement.purpose?.startsWith("Review the missing model link") == true }
        })
        val answered = review("each code", declared = true, answers = mapOf(oldQuestion.reference() to "message:2@answer"))
        assertEquals("message:2@answer", answered.questionWork.single { !it.requiresUserInput }.answerReference)
        val embedded = review("each codebook", declared = true)
        assertTrue(embedded.questionWork.any { !it.requiresUserInput && it.question.actionTargets.isNotEmpty() })
        assertTrue(embedded.dependencies.none { operation ->
            operation.prerequisites.any { it.requirement.purpose?.startsWith("Review the missing model link") == true }
        })
    }

    @Test
    fun `a question about a shared model tracks applicability without holding either draft action`() {
        val text = "Create and purge accounts."
        val policy = "Expiration is undecided."
        val model = IntakeDataModelCandidate(0, 0, text, "accounts", "Account", "Managed entity.",
            emptyList(), "request", "analysis", IntakeDataModelAttributeState.UNSPECIFIED)
        val question = IntakeQuestionCandidate(1, 1, policy, "When does an account expire?", "policy", "analysis",
            listOf(IntakeQuestionModelTargetCandidate(0, "accounts")),
            listOf(IntakeQuestionActionTargetCandidate(0, "purge")))
        val actions = listOf("Create", "purge").mapIndexed { index, quote ->
            IntakeActionCandidate(0, 0, index, text, quote, "request", "analysis",
                models = listOf(IntakeActionModelLinkCandidate(0, "accounts", "acts on")))
        }
        fun review(answers: Map<String, String>) = requireNotNull(requirementAttention(
            linkedMapOf("request" to text, "policy" to policy), "revision", "analysis", emptyList(),
            actionCandidates = actions, questionCandidates = listOf(question), modelCandidates = listOf(model),
            answers = answers).actionReview)
        val pending = review(emptyMap())
        assertEquals(listOf("Create", "purge"), pending.refinableActions().map { it.quote })
        assertEquals(listOf(1, 2, 3, 4), pending.waitingForUser().single().suspendedOrders)
        assertTrue(pending.waitingForUser().single().actionBlocks.isEmpty())
        assertEquals(pending.actions, review(mapOf(question.reference() to "answer")).refinableActions())
    }

    @Test
    fun `candidate decisions link to affected actions without establishing the choice`() {
        val sources = linkedMapOf(
            "message:1@source" to "Use SQLite for persistence.",
            "message:2@source" to "Record each loan.",
        )
        val decision = IntakeDecisionCandidate(0, 0, "Use SQLite for persistence.",
            "selects local durable storage", "message:1@source", "analysis-hash")
        val action = IntakeActionCandidate(1, 1, 0, "Record each loan.", "Record each loan",
            "message:2@source", "analysis-hash", decisions = listOf(decision))
        val review = requireNotNull(requirementAttention(sources, "revision", "analysis-hash", emptyList(),
            actionCandidates = listOf(action)).actionReview)
        assertEquals(listOf(decision), review.actions.single().decisions)
        assertEquals(listOf(emptyList(), listOf(1)), review.dependencies.map { it.dependsOn })
        assertTrue(requireNotNull(review.next).requirement.purpose?.contains("selects local durable storage") == true)
        assertTrue(review.dependencies.all { it.decision == AttentionDecision.INVESTIGATE &&
            it.prerequisites.all { dependency -> dependency.evidence.isEmpty() && !dependency.requirement.mandatory } })
        val assignment = requireNotNull(reviewIntake(sources, listOf(sources.values.first())).planningAssignment())
            .considerIntakeActions(review)
        assertTrue("decisions constrain" in assignment.question)
        assertTrue("unverified candidates" in assignment.constraint)
        assertFailsWith<IllegalArgumentException> {
            requirementAttention(sources, "revision", "analysis-hash", emptyList(),
                actionCandidates = listOf(action.copy(decisions = listOf(decision.copy(quote = "Fabricated")))))
        }
    }

    @Test
    fun `candidate data model and action link remain unresolved and reach planning`() {
        val source = "Record each loan with due date."
        val sources = mapOf("message:1@source" to source)
        val model = IntakeDataModelCandidate(0, 0, source, "loan", "Loan",
            "The request names the recorded entity.",
            listOf(IntakeDataModelAttributeCandidate("Due date", "due date", "The request states this detail.")),
            "message:1@source", "analysis-hash", IntakeDataModelAttributeState.STATED)
        val action = IntakeActionCandidate(0, 0, 0, source, "Record each loan",
            "message:1@source", "analysis-hash",
            models = listOf(IntakeActionModelLinkCandidate(0, "loan", "records an instance")))
        val review = requireNotNull(requirementAttention(sources, "revision", "analysis-hash", emptyList(),
            actionCandidates = listOf(action), modelCandidates = listOf(model)).actionReview)
        assertEquals(listOf(model), review.modelCandidates)
        assertEquals(listOf(emptyList(), listOf(1), listOf(2)), review.dependencies.map { it.dependsOn })
        assertEquals("candidate data model", review.next?.requirement?.claim?.capability)
        val assignment = ModelAssignment("Plan the implementation.", emptyList(), "Remain within scope.")
            .considerIntakeActions(review)
        assertTrue("domain models" in assignment.question)
        assertTrue("data-model" in assignment.constraint)
        assertFailsWith<IllegalArgumentException> {
            requirementAttention(sources, "revision", "analysis-hash", emptyList(),
                actionCandidates = listOf(action.copy(models = listOf(
                    IntakeActionModelLinkCandidate(1, "loan", "records an instance"),
                ))), modelCandidates = listOf(model))
        }
    }

    @Test
    fun `explicitly attribute free models do not ask the same clarification`() {
        val source = "Use Loan references only."
        val model = IntakeDataModelCandidate(0, 0, source, "Loan", "Loan",
            "The request explicitly requires no model attributes.", emptyList(),
            "message:1@source", "analysis-hash", IntakeDataModelAttributeState.NONE_REQUIRED)
        val review = requireNotNull(requirementAttention(mapOf("message:1@source" to source),
            "revision", "analysis-hash", emptyList(), actionCandidates = emptyList(),
            modelCandidates = listOf(model)).actionReview)
        assertTrue(review.questions.isEmpty())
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
