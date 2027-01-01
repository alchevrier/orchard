package com.orchard.backend.conversation

import com.orchard.backend.attention.IntakeOpenQuestionDisposition
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ConversationAuthorityTest {
    @Test
    fun `a repeated substring does not make a unique token ambiguous`() {
        val model = RequirementDataModelCandidate("Entry", "entry", "An item in the request.", emptyList(),
            RequirementDataModelAttributeState.UNSPECIFIED)
        val clause = RequirementClause(0, "Show reentry status for each entry.", RequirementRole.BEHAVIOR,
            actions = listOf(RequirementAction("Show", listOf(RequirementQualifier("entry", "object of action")), emptyList())),
            models = listOf(model))
        assertEquals(null, requirementRelationshipError(listOf(clause), requireActions = true))
        assertEquals("Invalid data model candidate in clause 0.",
            requirementRelationshipError(listOf(clause.copy(quote = "Show each entry and the previous entry.")), requireActions = true))
        assertEquals("Invalid data model candidate in clause 0.",
            requirementRelationshipError(listOf(clause.copy(quote = "Show reentry and reentry status.")), requireActions = true))
    }

    @Test
    fun `conversation instructions cannot declare product actions or open questions`() {
        val clause = RequirementClause(0, "Review the request before continuing.", RequirementRole.CONVERSATION_INSTRUCTION,
            concepts = emptyList(), models = emptyList(), actions = emptyList())
        assertEquals(null, requirementRelationshipError(listOf(clause), requireActions = true))
        assertEquals("Conversation instruction cannot declare product candidates in clause 0.",
            requirementRelationshipError(listOf(clause.copy(actions = listOf(RequirementAction("Review", emptyList(), emptyList())))),
                requireActions = true))
        assertEquals("Conversation instruction cannot declare product candidates in clause 0.",
            requirementRelationshipError(listOf(clause.copy(openQuestions = listOf("Should the product send reminders?"))),
                requireActions = false))
    }

    @Test
    fun `legacy requirement activity retains its serialized identity`() {
        val legacy = """{"activityId":1,"conversationId":1,"objectiveId":1,"kind":"ATTENTION","summary":"Candidate.","authorityType":"REQUIREMENT_ANALYSIS","authorityId":"1","authorityHash":"${"b".repeat(64)}","recordedAt":"$NOW","hash":"${"a".repeat(64)}","requirementClauses":[{"passage":0,"quote":"Keep data.","role":"BEHAVIOR"}]}"""
        val activity = Json.decodeFromString<ConversationActivity>(legacy)
        assertEquals(legacy, Json.encodeToString(activity))
    }

    @Test
    fun `concept-only requirement activity retains its serialized identity`() {
        val legacy = """{"activityId":1,"conversationId":1,"objectiveId":1,"kind":"ATTENTION","summary":"Candidate.","authorityType":"REQUIREMENT_ANALYSIS","authorityId":"1","authorityHash":"${"b".repeat(64)}","recordedAt":"$NOW","hash":"${"a".repeat(64)}","requirementClauses":[{"passage":0,"quote":"Keep data.","role":"BEHAVIOR","concepts":[{"name":"Storage","rationale":"Records","practiceIds":[]}]}]}"""
        val activity = Json.decodeFromString<ConversationActivity>(legacy)
        assertEquals(legacy, Json.encodeToString(activity))
        assertEquals(null, requirementRelationshipError(requireNotNull(activity.requirementClauses), requireActions = false))
        assertEquals(null, activity.requirementBaselineReference)
    }

    @Test
    fun `legacy decision clauses replay without decision action links`() {
        val legacy = """{"activityId":1,"conversationId":1,"objectiveId":1,"kind":"ATTENTION","summary":"Candidate.","authorityType":"REQUIREMENT_ANALYSIS","authorityId":"1","authorityHash":"${"b".repeat(64)}","recordedAt":"$NOW","hash":"${"a".repeat(64)}","requirementClauses":[{"passage":0,"quote":"Use SQLite.","role":"DECISION","actions":[]}]}"""
        val activity = Json.decodeFromString<ConversationActivity>(legacy)
        assertEquals(legacy, Json.encodeToString(activity))
        assertEquals(null, requirementRelationshipError(requireNotNull(activity.requirementClauses), requireActions = false))
    }

    @Test
    fun `decision action links survive activity serialization`() {
        val serialized = """{"activityId":1,"conversationId":1,"objectiveId":1,"kind":"ATTENTION","summary":"Candidate.","authorityType":"REQUIREMENT_ANALYSIS","authorityId":"1","authorityHash":"${"b".repeat(64)}","recordedAt":"$NOW","hash":"${"a".repeat(64)}","requirementClauses":[{"passage":0,"quote":"Use SQLite.","role":"DECISION","actions":[],"actionLinks":[{"passage":1,"action":"Record each loan","relationship":"selects local durable storage"}]}]}"""
        val activity = Json.decodeFromString<ConversationActivity>(serialized)
        assertEquals(serialized, Json.encodeToString(activity))
        assertEquals("selects local durable storage",
            requireNotNull(activity.requirementClauses).single().actionLinks?.single()?.relationship)
    }

    @Test
    fun `legacy action and decision records omit new model fields on replay`() {
        val legacy = """{"activityId":1,"conversationId":1,"objectiveId":1,"kind":"ATTENTION","summary":"Candidate.","authorityType":"REQUIREMENT_ANALYSIS","authorityId":"1","authorityHash":"${"b".repeat(64)}","recordedAt":"$NOW","hash":"${"a".repeat(64)}","requirementClauses":[{"passage":0,"quote":"Record each loan.","role":"BEHAVIOR","actions":[{"quote":"Record each loan","qualifiers":[]}]}]}"""
        val activity = Json.decodeFromString<ConversationActivity>(legacy)
        assertEquals(legacy, Json.encodeToString(activity))
        assertEquals(null, requirementRelationshipError(requireNotNull(activity.requirementClauses), requireActions = false))
    }

    @Test
    fun `data model candidates and action links survive activity serialization`() {
        val serialized = """{"activityId":1,"conversationId":1,"objectiveId":1,"kind":"ATTENTION","summary":"Candidate.","authorityType":"REQUIREMENT_ANALYSIS","authorityId":"1","authorityHash":"${"b".repeat(64)}","recordedAt":"$NOW","hash":"${"a".repeat(64)}","requirementClauses":[{"passage":0,"quote":"Record each loan with its due date.","role":"BEHAVIOR","actions":[{"quote":"Record each loan","qualifiers":[],"modelTargets":[{"passage":0,"modelQuote":"loan","relationship":"records an instance"}]}],"models":[{"name":"Loan","quote":"loan","rationale":"The request names the recorded entity.","attributes":[{"name":"Due date","quote":"due date","rationale":"The request names this detail."}]}]}]}"""
        val activity = Json.decodeFromString<ConversationActivity>(serialized)
        assertEquals(serialized, Json.encodeToString(activity))
        val clause = requireNotNull(activity.requirementClauses).single()
        assertEquals("due date", clause.models?.single()?.attributes?.single()?.quote)
        assertEquals("loan", clause.actions?.single()?.modelTargets?.single()?.modelQuote)
    }

    @Test
    fun `model-targeted clarification survives replay without changing legacy serialization`() {
        val serialized = """{"activityId":1,"conversationId":1,"objectiveId":1,"kind":"ATTENTION","summary":"Question.",
            "authorityType":"REQUIREMENT_ANALYSIS","authorityId":"1","authorityHash":"${"b".repeat(64)}",
            "recordedAt":"$NOW","hash":"${"a".repeat(64)}","requirementClauses":[
            {"passage":0,"quote":"Record each loan.","role":"BEHAVIOR",
             "actions":[{"quote":"Record each loan","qualifiers":[],"modelTargets":[
                {"passage":0,"modelQuote":"loan","relationship":"records an instance"}]}],
             "models":[{"name":"Loan","quote":"loan","rationale":"The request names the recorded entity.",
                "attributes":[],"attributeState":"UNSPECIFIED"}]},
            {"passage":1,"quote":"What defines a loan?","role":"AMBIGUITY","question":"Which attributes define a Loan?",
             "concepts":[],"actions":[],"questionTargets":[{"passage":0,"modelQuote":"loan"}],"models":[]}]}"""
        val activity = Json.decodeFromString<ConversationActivity>(serialized)
        assertEquals(Json.parseToJsonElement(serialized), Json.parseToJsonElement(Json.encodeToString(activity)))
        val clauses = requireNotNull(activity.requirementClauses)
        assertEquals("loan", clauses.last().questionTargets?.single()?.modelQuote)
        assertEquals(null, clauses.last().questionTargets?.single()?.action)
        assertEquals(null, requirementRelationshipError(clauses, requireActions = true))
    }

    @Test
    fun `question action target diagnostics distinguish invalid references without echoing model text`() {
        fun clause(passage: Int, quote: String, action: String? = null) = RequirementClause(
            passage, quote, RequirementRole.BEHAVIOR,
            actions = action?.let { listOf(RequirementAction(it, emptyList(), emptyList())) }.orEmpty(),
            models = emptyList(),
        )
        fun error(target: RequirementQuestionTarget, vararg sources: RequirementClause): String? =
            requirementRelationshipError(sources.toList() + RequirementClause(
                1, "Which?", RequirementRole.AMBIGUITY, "Which?",
                actions = emptyList(), questionTargets = listOf(target), models = emptyList(),
            ), requireActions = true)

        val source = clause(0, "Record entries.", "Record")
        assertEquals(null, error(RequirementQuestionTarget(0, action = "Record"), source))
        assertEquals("Blank question action target 0 in clause 1.",
            error(RequirementQuestionTarget(0, action = " "), source))
        assertEquals("Question action target 0 in clause 1 has surrounding whitespace.",
            error(RequirementQuestionTarget(0, action = " Record "), source))
        assertEquals("Question action target 0 in clause 1 has no match in passage 2.",
            error(RequirementQuestionTarget(2, action = "Record"), source))
        assertEquals("Question action target 0 in clause 1 has no match in passage 0.",
            error(RequirementQuestionTarget(0, action = "private invented text"), source))
        assertEquals("Question action target 0 in clause 2 is ambiguous in passage 0: 2 matches.",
            error(RequirementQuestionTarget(0, action = "Record"), source, clause(0, "Record more.", "Record")))
    }

    @Test
    fun `conversation ledger replays ordered messages objectives commands and correlation`() {
        val directory = createTempDirectory("orchard-conversation-")
        val store = FileConversationStore(directory)
        val conversation = newConversation(Conversation(1, "Orchard development", "HUMAN", NOW, ""))
        val message = newConversationMessage(ConversationMessage(
            1, 1, 1, "message-client-0001", MESSAGE_ROLE_USER, "Fix the durable conversation boundary.",
            actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        val objective = newConversationObjective(ConversationObjectiveRevision(
            1, 1, 1, 1, "Durable conversation", "Persist and replay one objective.", priority = 80,
            state = OBJECTIVE_READY, sourceMessageId = message.messageId, sourceMessageHash = message.hash,
            actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        val command = newConversationCommand(ConversationCommandProposal(
            1, 1, objective.objectiveId, message.messageId, message.hash, "START_WORKFLOW", "{\"workItemId\":4}",
            true, NOW, "",
        ))
        val admission = newConversationAdmission(ConversationCommandAdmission(1, 1, command.hash, "HUMAN", NOW, ""))
        val dispatched = newConversationExecution(ConversationCommandExecution(1, 1, command.hash, COMMAND_DISPATCHED, recordedAt = NOW, hash = ""))
        val correlated = newConversationExecution(ConversationCommandExecution(
            2, 1, command.hash, COMMAND_CORRELATED, "WORKFLOW_RUN", "7", "a".repeat(64), "b".repeat(40),
            recordedAt = NOW, hash = "",
        ))
        val activity = newConversationActivity(ConversationActivity(
            1, 1, objective.objectiveId, ACTIVITY_INFO, "Conversation inference recorded.",
            "MODEL_BINDING", "binding", "c".repeat(64), NOW, "",
            ConversationModelProvenance(
                "bounded-conversation-conductor-v1", 1, "c".repeat(64), "binding", "OLLAMA", "phi3:mini",
                configurationHash = "d".repeat(64), promptHash = "e".repeat(64), outputHash = "f".repeat(64),
                promptTokens = 120, completionTokens = 40, latencyMillis = 25,
                inputBudgetTokens = 48_000, outputBudgetTokens = 4_000, resourceDecision = "ADMITTED",
            ),
        ))

        store.appendConversation(conversation)
        store.appendMessage(message)
        store.appendObjective(objective)
        store.appendCommand(command)
        store.appendAdmission(admission)
        store.appendExecution(dispatched)
        store.appendExecution(correlated)
        store.appendActivity(activity)

        val replayed = FileConversationStore(directory).events()
        assertEquals((1L..8L).toList(), replayed.map { it.eventId })
        assertEquals(correlated, replayed[6].execution)
        assertEquals(activity.modelProvenance, replayed.last().activity?.modelProvenance)
        assertFailsWith<IllegalArgumentException> { store.appendMessage(message.copy(messageId = 2, sequence = 2)) }
    }

    @Test
    fun `review authority excludes obsolete analysis and messages used only for control`() {
        val store = TransientConversationStore()
        store.appendConversation(newConversation(Conversation(1, "Receipt station", "HUMAN", NOW, "")))
        val source = newConversationMessage(ConversationMessage(
            1, 1, 1, "receipt-request", MESSAGE_ROLE_USER, "Print receipts.",
            actor = "HUMAN", createdAt = NOW, hash = "", intent = MESSAGE_INTENT_PROJECT_INTAKE,
        ))
        store.appendMessage(source)
        val draft = newConversationObjective(ConversationObjectiveRevision(
            1, 1, 1, title = "Receipt station", outcome = source.content,
            state = OBJECTIVE_AWAITING_ADMISSION, sourceMessageId = source.messageId, sourceMessageHash = source.hash,
            actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        store.appendObjective(draft)
        fun analyze(id: Long, basis: ConversationObjectiveRevision): ConversationActivity =
            newConversationActivity(ConversationActivity(
                id, 1, basis.objectiveId, ACTIVITY_ATTENTION, "Receipt intake candidate.",
                REQUIREMENT_ANALYSIS, basis.objectiveId.toString(), basis.hash, NOW, "",
                requirementClauses = listOf(RequirementClause(
                    0, source.content, RequirementRole.BEHAVIOR, actions = emptyList(),
                    openQuestions = listOf("Which printer is available?"),
                )),
            )).also(store::appendActivity)
        val initial = analyze(1, draft)
        val advisory = newConversationMessage(ConversationMessage(
            2, 1, 2, "printer-advisory", MESSAGE_ROLE_USER, "The printer is in room 1.",
            objectiveId = draft.objectiveId, actor = "HUMAN", createdAt = NOW, hash = "", intent = MESSAGE_INTENT_ADVISORY,
        ))
        store.appendMessage(advisory)
        val revised = newConversationObjective(draft.copy(
            revision = 2, priority = draft.priority + 1, previousHash = draft.hash,
            sourceMessageId = advisory.messageId, sourceMessageHash = advisory.hash, hash = "",
        ))
        store.appendObjective(revised)
        fun review(analysis: ConversationActivity) = newConversationActivity(ConversationActivity(
            3, 1, revised.objectiveId, ACTIVITY_ATTENTION, "Question reviewed.",
            INTAKE_OPEN_QUESTION_REVIEW, "0:0", revised.hash, NOW, "",
            intakeOpenQuestionReview = IntakeOpenQuestionReview(
                analysis.hash, 0, 0, IntakeOpenQuestionDisposition.ANSWERED_FROM_SOURCE, "A location is named.", "HUMAN",
                sourceAnswer = IntakeQuestionSourceAnswer(advisory.messageId, advisory.hash, advisory.content),
            ),
        ))
        assertEquals("Open question review must cite the current intake analysis.",
            assertFailsWith<IllegalArgumentException> { store.appendActivity(review(initial)) }.message)
        val current = analyze(2, revised)
        assertEquals("The source answer quote is unavailable or ambiguous.",
            assertFailsWith<IllegalArgumentException> { store.appendActivity(review(current)) }.message)
    }

    @Test
    fun `objective dependency cycles fail closed`() {
        val store = TransientConversationStore()
        val conversation = newConversation(Conversation(1, "Parallel work", "HUMAN", NOW, ""))
        val firstMessage = newConversationMessage(ConversationMessage(
            1, 1, 1, "message-client-0001", MESSAGE_ROLE_USER, "Create two objectives.", actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        store.appendConversation(conversation)
        store.appendMessage(firstMessage)
        val first = newConversationObjective(ConversationObjectiveRevision(
            1, 1, 1, title = "First", outcome = "First outcome", state = OBJECTIVE_READY,
            sourceMessageId = 1, sourceMessageHash = firstMessage.hash, actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        store.appendObjective(first)
        val second = newConversationObjective(ConversationObjectiveRevision(
            2, 1, 1, title = "Second", outcome = "Second outcome", dependencyObjectiveIds = listOf(1), state = OBJECTIVE_READY,
            sourceMessageId = 1, sourceMessageHash = firstMessage.hash, actor = "HUMAN", createdAt = NOW, hash = "",
        ))
        store.appendObjective(second)
        val cycle = newConversationObjective(first.copy(
            revision = 2, dependencyObjectiveIds = listOf(2), previousHash = first.hash, hash = "",
        ))

        assertFailsWith<IllegalArgumentException> { store.appendObjective(cycle) }
    }

    private companion object {
        const val NOW = "2026-07-18T12:00:00Z"
    }
}
