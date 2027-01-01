package com.orchard.backend.conversation

import com.orchard.backend.attention.IntakeOpenQuestionDisposition
import com.orchard.backend.attention.IntakeQuestionActionTargetCandidate
import com.orchard.backend.attention.IntakeQuestionReviewKind
import com.orchard.backend.attention.isSourceNonProductAction
import com.orchard.backend.attention.uniqueSourceQuoteOffset
import com.orchard.backend.ledger.loadRecoverableJsonl
import com.orchard.backend.ledger.sha256Utf8
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val MESSAGE_ROLE_USER = "USER"
const val MESSAGE_ROLE_ASSISTANT = "ASSISTANT"
const val MESSAGE_ROLE_SYSTEM = "SYSTEM"

const val MESSAGE_INTENT_STANDARD = "STANDARD"
const val MESSAGE_INTENT_ADVISORY = "ADVISORY"
const val MESSAGE_INTENT_PROJECT_INTAKE = "PROJECT_INTAKE"
const val MESSAGE_INTENT_OBJECTIVE_REFINEMENT = "OBJECTIVE_REFINEMENT"
const val MESSAGE_INTENT_INTAKE_ANSWER = "INTAKE_ANSWER"
const val MESSAGE_INTENT_SCOPED_INTAKE_REFINEMENT = "SCOPED_INTAKE_REFINEMENT"

fun isScopedIntakeIntent(intent: String): Boolean =
    intent == MESSAGE_INTENT_INTAKE_ANSWER || intent == MESSAGE_INTENT_SCOPED_INTAKE_REFINEMENT

const val OBJECTIVE_CANDIDATE = "CANDIDATE"
const val OBJECTIVE_AWAITING_ADMISSION = "AWAITING_ADMISSION"
const val OBJECTIVE_READY = "READY"
const val OBJECTIVE_ACTIVE = "ACTIVE"
const val OBJECTIVE_PAUSED = "PAUSED"
const val OBJECTIVE_BLOCKED = "BLOCKED"
const val OBJECTIVE_COMPLETED = "COMPLETED"
const val OBJECTIVE_CANCELLED = "CANCELLED"
const val OBJECTIVE_SUPERSEDED = "SUPERSEDED"

const val COMMAND_PROPOSED = "PROPOSED"
const val COMMAND_ADMITTED = "ADMITTED"
const val COMMAND_DISPATCHED = "DISPATCHED"
const val COMMAND_CORRELATED = "CORRELATED"
const val COMMAND_FAILED = "FAILED"
const val COMMAND_REJECTED = "REJECTED"

const val ACTIVITY_INFO = "INFO"
const val ACTIVITY_ATTENTION = "ATTENTION"
const val ACTIVITY_TERMINAL = "TERMINAL"
const val REQUIREMENT_ANALYSIS = "REQUIREMENT_ANALYSIS"
const val INTAKE_OPEN_QUESTION_REVIEW = "INTAKE_OPEN_QUESTION_REVIEW"

@Serializable
data class Conversation(
    val conversationId: Long,
    val title: String,
    val actor: String,
    val createdAt: String,
    val hash: String,
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class ConversationMessage(
    val messageId: Long,
    val conversationId: Long,
    val sequence: Long,
    val clientMessageId: String,
    val role: String,
    val content: String,
    val objectiveId: Long? = null,
    val replyToMessageId: Long? = null,
    val actor: String,
    val createdAt: String,
    val hash: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val intent: String = MESSAGE_INTENT_STANDARD,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val intakeTarget: String? = null,
)

@Serializable
data class ConversationObjectiveRevision(
    val objectiveId: Long,
    val revision: Int,
    val conversationId: Long,
    val projectId: Int? = null,
    val title: String,
    val outcome: String,
    val constraints: List<String> = emptyList(),
    val priority: Int = 50,
    val dependencyObjectiveIds: List<Long> = emptyList(),
    val state: String,
    val sourceMessageId: Long,
    val sourceMessageHash: String,
    val actor: String,
    val createdAt: String,
    val previousHash: String? = null,
    val hash: String,
)

@Serializable
data class ConversationCommandProposal(
    val commandId: Long,
    val conversationId: Long,
    val objectiveId: Long? = null,
    val sourceMessageId: Long,
    val sourceMessageHash: String,
    val capabilityId: String,
    val payloadJson: String,
    val mutation: Boolean,
    val proposedAt: String,
    val hash: String,
)

@Serializable
data class ConversationCommandAdmission(
    val admissionId: Long,
    val commandId: Long,
    val commandHash: String,
    val actor: String,
    val admittedAt: String,
    val hash: String,
)

@Serializable
data class ConversationCommandExecution(
    val executionId: Long,
    val commandId: Long,
    val commandHash: String,
    val state: String,
    val downstreamType: String? = null,
    val downstreamId: String? = null,
    val downstreamHash: String? = null,
    val repositoryRevision: String? = null,
    val diagnostic: String = "",
    val recordedAt: String,
    val hash: String,
)

@Serializable
data class ConversationSummaryRevision(
    val summaryId: Long,
    val revision: Int,
    val conversationId: Long,
    val objectiveId: Long? = null,
    val content: String,
    val sourceMessageIds: List<Long>,
    val sourceAuthorityHashes: List<String> = emptyList(),
    val createdAt: String,
    val previousHash: String? = null,
    val hash: String,
)

@Serializable
data class ConversationModelProvenance(
    val executionProfileId: String,
    val executionProfileVersion: Int,
    val providerFingerprint: String,
    val bindingId: String,
    val provider: String,
    val model: String,
    val modelDigest: String? = null,
    val configurationHash: String,
    val promptHash: String,
    val outputHash: String,
    val promptTokens: Int,
    val completionTokens: Int,
    val latencyMillis: Long,
    val inputBudgetTokens: Int,
    val outputBudgetTokens: Int,
    val resourceDecision: String,
)

@Serializable
enum class RequirementRole {
    OUTCOME, BEHAVIOR, QUALITY, CONSTRAINT, PROHIBITION, ACCEPTANCE, DECISION, ASSUMPTION, UNSPECIFIED, AMBIGUITY,
    CONVERSATION_INSTRUCTION,
}

@Serializable
data class RequirementConcept(
    val name: String,
    val rationale: String,
    val practiceIds: List<String>,
)

@Serializable
data class RequirementQualifier(
    val quote: String,
    val relationship: String,
)

@Serializable
data class RequirementDataModelAttribute(
    val name: String,
    val quote: String,
    val rationale: String,
)

@Serializable
enum class RequirementDataModelAttributeState {
    UNSPECIFIED, NONE_REQUIRED, STATED,
}

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class RequirementDataModelCandidate(
    val name: String,
    val quote: String,
    val rationale: String,
    val attributes: List<RequirementDataModelAttribute>,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val attributeState: RequirementDataModelAttributeState? = null,
)

@Serializable
data class RequirementActionModelTarget(
    val passage: Int,
    val modelQuote: String,
    val relationship: String,
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class RequirementAction(
    val quote: String,
    val qualifiers: List<RequirementQualifier>,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val modelTargets: List<RequirementActionModelTarget>? = null,
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class RequirementQuestionTarget(
    val passage: Int,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val action: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val modelQuote: String? = null,
)

@Serializable
data class RequirementActionLink(
    val passage: Int,
    val action: String,
    val relationship: String,
)

const val MAX_INTAKE_OPEN_QUESTIONS = 8
const val MAX_INTAKE_OPEN_QUESTION_LENGTH = 500

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class RequirementClause(
    val passage: Int,
    val quote: String,
    val role: RequirementRole,
    val question: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val concepts: List<RequirementConcept>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val actions: List<RequirementAction>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val questionTargets: List<RequirementQuestionTarget>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val actionLinks: List<RequirementActionLink>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val models: List<RequirementDataModelCandidate>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val openQuestions: List<String> = emptyList(),
)

fun requirementRelationshipError(clauses: List<RequirementClause>, requireActions: Boolean): String? {
    if (!requireActions && clauses.all {
            it.actions == null && it.questionTargets == null && it.actionLinks == null && it.models == null && it.openQuestions.isEmpty()
        }) return null
    val uncertain = setOf(RequirementRole.ASSUMPTION, RequirementRole.UNSPECIFIED, RequirementRole.AMBIGUITY)
    for ((index, clause) in clauses.withIndex()) {
        val actions = clause.actions ?: return "Missing action list in clause $index."
        if (clause.role == RequirementRole.CONVERSATION_INSTRUCTION &&
            (clause.question != null || actions.isNotEmpty() || !clause.models.isNullOrEmpty() ||
                !clause.concepts.isNullOrEmpty() || clause.openQuestions.isNotEmpty())
        ) return "Conversation instruction cannot declare product candidates in clause $index."
        val openQuestions = clause.openQuestions
        if (openQuestions.size > MAX_INTAKE_OPEN_QUESTIONS ||
            openQuestions.map(String::lowercase).distinct().size != openQuestions.size ||
            openQuestions.any { it.isBlank() || it != it.trim() || it.length > MAX_INTAKE_OPEN_QUESTION_LENGTH ||
                it.equals(clause.question?.trim(), ignoreCase = true) }
        ) return "Invalid optional open questions in clause $index."
        if (actions.size > 8 || actions.map { it.quote }.distinct().size != actions.size) return "Invalid actions in clause $index."
        val models = clause.models
        if (requireActions && models == null) return "Missing data model candidates in clause $index."
        if (models != null && (models.size > 8 ||
                models.map { it.name.trim().lowercase() }.distinct().size != models.size)) {
            return "Invalid data model candidates in clause $index."
        }
        for (model in models.orEmpty()) {
            if (requireActions && model.attributeState == null) return "Missing data model attribute state in clause $index."
            if (model.name.isBlank() || model.name != model.name.trim() || model.name.length > 120 ||
                model.rationale.isBlank() || model.rationale.length > 500 ||
                uniqueSourceQuoteOffset(clause.quote, model.quote) == null ||
                model.attributes.size > 8 ||
                model.attributes.map { it.name.trim().lowercase() }.distinct().size != model.attributes.size ||
                when (model.attributeState) {
                    RequirementDataModelAttributeState.UNSPECIFIED, RequirementDataModelAttributeState.NONE_REQUIRED ->
                        model.attributes.isNotEmpty()
                    RequirementDataModelAttributeState.STATED -> model.attributes.isEmpty()
                    null -> false
                } ||
                model.attributes.any { attribute ->
                    attribute.name.isBlank() || attribute.name != attribute.name.trim() || attribute.name.length > 120 ||
                        attribute.rationale.isBlank() || attribute.rationale.length > 500 ||
                        uniqueSourceQuoteOffset(clause.quote, attribute.quote) == null
                }) return "Invalid data model candidate in clause $index."
        }
        var previous = -1
        for (action in actions) {
            val offset = uniqueSourceQuoteOffset(clause.quote, action.quote)
            if (offset == null || offset <= previous) return "Invalid action source in clause $index."
            previous = offset
            if (action.qualifiers.size > 8 || action.qualifiers.map { it.quote }.distinct().size != action.qualifiers.size ||
                action.qualifiers.any { uniqueSourceQuoteOffset(clause.quote, it.quote) == null ||
                    it.relationship.isBlank() || it.relationship != it.relationship.trim() || it.relationship.length > 256 }) {
                return "Invalid action qualifier in clause $index."
            }
            val modelTargets = action.modelTargets
            if (requireActions && modelTargets == null) return "Missing action model targets in clause $index."
            if (modelTargets != null && (modelTargets.size > 8 ||
                    modelTargets.map { it.passage to it.modelQuote }.distinct().size != modelTargets.size)) {
                return "Invalid action model targets in clause $index."
            }
            for (target in modelTargets.orEmpty()) {
                if (target.modelQuote.isBlank() || target.modelQuote != target.modelQuote.trim() ||
                    target.relationship.isBlank() || target.relationship != target.relationship.trim() ||
                    target.relationship.length > 256 || clauses.sumOf { source ->
                        if (source.passage == target.passage) source.models.orEmpty().count { it.quote == target.modelQuote } else 0
                    } != 1) return "Unknown or invalid action model target in clause $index."
            }
        }
        val targets = clause.questionTargets
        if (clause.role in uncertain) {
            if (targets == null) return "Missing question targets in clause $index."
            if (targets.size > 8 || targets.distinct().size != targets.size) return "Invalid question targets in clause $index."
            for ((targetIndex, target) in targets.withIndex()) {
                val actionTarget = target.action
                val modelTarget = target.modelQuote
                if ((actionTarget == null) == (modelTarget == null)) return "Invalid question target in clause $index."
                if (actionTarget != null) {
                    if (actionTarget.isBlank()) return "Blank question action target $targetIndex in clause $index."
                    if (actionTarget != actionTarget.trim()) {
                        return "Question action target $targetIndex in clause $index has surrounding whitespace."
                    }
                    val matches = clauses.sumOf { source ->
                        if (source.passage == target.passage) source.actions.orEmpty().count { it.quote == actionTarget } else 0
                    }
                    if (matches == 0) {
                        return "Question action target $targetIndex in clause $index has no match in passage ${target.passage}."
                    }
                    if (matches > 1) {
                        return "Question action target $targetIndex in clause $index is ambiguous in passage ${target.passage}: $matches matches."
                    }
                }
                if (modelTarget != null && (modelTarget.isBlank() || modelTarget != modelTarget.trim() ||
                        clauses.sumOf { source ->
                            if (source.passage == target.passage) source.models.orEmpty().count { it.quote == modelTarget } else 0
                        } != 1)) return "Unknown or ambiguous question model target in clause $index."
            }
        } else if (targets != null) {
            return "Unexpected question targets in clause $index."
        }
        val links = clause.actionLinks
        if (clause.role == RequirementRole.DECISION) {
            if (requireActions && links == null) return "Missing decision action links in clause $index."
            if (links != null && (links.size > 8 || links.distinct().size != links.size)) {
                return "Invalid decision action links in clause $index."
            }
            for (link in links.orEmpty()) {
                if (link.relationship.isBlank() || link.relationship != link.relationship.trim() ||
                    link.relationship.length > 256 || clauses.sumOf { source ->
                        if (source.passage == link.passage) source.actions.orEmpty().count { it.quote == link.action } else 0
                    } != 1) return "Unknown or invalid decision action target in clause $index."
            }
        } else if (links != null) {
            return "Unexpected decision action links in clause $index."
        }
    }
    return null
}

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class ConversationActivity(
    val activityId: Long,
    val conversationId: Long,
    val objectiveId: Long? = null,
    val kind: String,
    val summary: String,
    val authorityType: String? = null,
    val authorityId: String? = null,
    val authorityHash: String? = null,
    val recordedAt: String,
    val hash: String,
    val modelProvenance: ConversationModelProvenance? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val requirementClauses: List<RequirementClause>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val requirementBaselineReference: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val requirementPracticeHashes: Map<String, String>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val intakeOpenQuestionReview: IntakeOpenQuestionReview? = null,
)

@Serializable
data class IntakeQuestionSourceAnswer(val messageId: Long, val messageHash: String, val quote: String)

@Serializable
data class IntakeOpenQuestionReview(
    val analysisReference: String,
    val clauseIndex: Int,
    val questionIndex: Int,
    val disposition: IntakeOpenQuestionDisposition,
    val rationale: String,
    val actor: String,
    val affectedActions: List<IntakeQuestionActionTargetCandidate> = emptyList(),
    val sourceAnswer: IntakeQuestionSourceAnswer? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val kind: IntakeQuestionReviewKind = IntakeQuestionReviewKind.OPEN,
) {
    fun sameQuestion(other: IntakeOpenQuestionReview): Boolean =
        analysisReference == other.analysisReference && kind == other.kind &&
            clauseIndex == other.clauseIndex && questionIndex == other.questionIndex

    fun question(clause: RequirementClause): String? = when (kind) {
        IntakeQuestionReviewKind.OPEN -> clause.openQuestions.getOrNull(questionIndex)
        IntakeQuestionReviewKind.SOURCE_UNCERTAINTY -> clause.question.takeIf { questionIndex == 0 }
    }

    fun validationError(
        clauses: List<RequirementClause>,
        sourceMessages: List<ConversationMessage>,
    ): String? {
        if (clauses.getOrNull(clauseIndex)?.let(::question) == null) {
            return "The review must cite a question of the specified kind in the selected analysis."
        }
        if (actor.isBlank() || rationale.isBlank() || rationale.length > 500) {
            return "Review requires an actor and a rationale of at most 500 characters."
        }
        if (disposition == IntakeOpenQuestionDisposition.CONFIRMED_GAP) {
            if (sourceAnswer != null || affectedActions.isEmpty() || affectedActions.size > 8 ||
                affectedActions.distinct().size != affectedActions.size || affectedActions.any { target ->
                    clauses.filter { it.passage == target.passage }.sumOf { clause ->
                        clause.actions.orEmpty().count { it.quote == target.actionQuote }
                    } != 1 || (kind == IntakeQuestionReviewKind.SOURCE_UNCERTAINTY && clauses.any { clause ->
                        clause.passage == target.passage &&
                            clause.actions.orEmpty().any { it.quote == target.actionQuote } &&
                            (clause.role in setOf(RequirementRole.PROHIBITION, RequirementRole.ACCEPTANCE) ||
                                isSourceNonProductAction(clause.quote, target.actionQuote))
                    })
                }
            ) return "A confirmed gap requires one or more distinct declared actions and no source answer."
        } else if (affectedActions.isNotEmpty()) return "Only a confirmed gap can suspend actions."
        if (disposition == IntakeOpenQuestionDisposition.ANSWERED_FROM_SOURCE) {
            val answer = sourceAnswer ?: return "An answered question requires an exact quote from a current source message."
            val source = sourceMessages.singleOrNull { it.messageId == answer.messageId && it.hash == answer.messageHash }
            if (source == null || uniqueSourceQuoteOffset(source.content, answer.quote, requireTokenEdges = true) == null) {
                return "The source answer quote is unavailable or ambiguous."
            }
        } else if (sourceAnswer != null) return "Only an answered question can cite a source answer."
        return null
    }
}

@Serializable
data class ConversationEvent(
    val version: Int = 1,
    val eventId: Long,
    val conversation: Conversation? = null,
    val message: ConversationMessage? = null,
    val objective: ConversationObjectiveRevision? = null,
    val command: ConversationCommandProposal? = null,
    val admission: ConversationCommandAdmission? = null,
    val execution: ConversationCommandExecution? = null,
    val summary: ConversationSummaryRevision? = null,
    val activity: ConversationActivity? = null,
    val checksum: String,
)

fun ConversationObjectiveRevision.canRefineIntake(): Boolean =
    state == OBJECTIVE_AWAITING_ADMISSION && projectId == null && dependencyObjectiveIds.isEmpty()

fun List<ConversationEvent>.objectiveSource(objective: ConversationObjectiveRevision): ConversationMessage? =
    asSequence().mapNotNull { it.message }.singleOrNull {
        it.conversationId == objective.conversationId && it.messageId == objective.sourceMessageId &&
            it.hash == objective.sourceMessageHash && it.role == MESSAGE_ROLE_USER
    }

fun List<ConversationEvent>.originalObjectiveSource(objective: ConversationObjectiveRevision): ConversationMessage? =
    asSequence().mapNotNull { it.objective }.firstOrNull {
        it.objectiveId == objective.objectiveId && it.conversationId == objective.conversationId && it.revision == 1
    }?.let { objectiveSource(it) }

fun List<ConversationEvent>.intakeRequirementReceipt(draft: ConversationObjectiveRevision): ConversationActivity? {
    val receipts = asSequence().mapNotNull { it.activity }.filter {
        it.objectiveId == draft.objectiveId && it.conversationId == draft.conversationId && it.authorityType == REQUIREMENT_ANALYSIS
    }.groupBy { it.authorityHash }
    val revisions = asReversed().asSequence().mapNotNull { it.objective }.filter {
        it.objectiveId == draft.objectiveId && it.conversationId == draft.conversationId && it.revision <= draft.revision
    }
    for (revision in revisions) {
        receipts[revision.hash]?.let { return it.singleOrNull()?.takeIf { receipt -> receipt.requirementClauses != null } }
        if (objectiveSource(revision)?.let { isScopedIntakeIntent(it.intent) } != true) break
    }
    return null
}

fun List<ConversationEvent>.intakeSources(objective: ConversationObjectiveRevision): List<ConversationMessage> {
    val messages = asSequence().mapNotNull { it.message }
        .filter { it.conversationId == objective.conversationId && it.role == MESSAGE_ROLE_USER }
        .associateBy { it.messageId }
    val revisions = asSequence().mapNotNull { it.objective }.filter {
        it.objectiveId == objective.objectiveId && it.conversationId == objective.conversationId && it.revision <= objective.revision
    }
    var previous: ConversationObjectiveRevision? = null
    return revisions.mapNotNull { revision ->
        val prior = previous
        previous = revision
        messages[revision.sourceMessageId]?.takeIf {
            it.hash == revision.sourceMessageHash && (prior == null ||
                revision.state == OBJECTIVE_AWAITING_ADMISSION && (it.intent == MESSAGE_INTENT_OBJECTIVE_REFINEMENT ||
                    prior.outcome != revision.outcome || prior.constraints != revision.constraints))
        }
    }.distinctBy { it.messageId }.toList()
}

interface ConversationStore {
    fun events(): List<ConversationEvent>
    fun appendConversation(conversation: Conversation)
    fun appendMessage(message: ConversationMessage)
    fun appendObjective(objective: ConversationObjectiveRevision)
    fun appendCommand(command: ConversationCommandProposal)
    fun appendAdmission(admission: ConversationCommandAdmission)
    fun appendExecution(execution: ConversationCommandExecution)
    fun appendSummary(summary: ConversationSummaryRevision)
    fun appendActivity(activity: ConversationActivity)
}

class TransientConversationStore : ConversationStore {
    private val records = mutableListOf<ConversationEvent>()

    override fun events() = records.toList()
    override fun appendConversation(conversation: Conversation) = append(conversation = conversation)
    override fun appendMessage(message: ConversationMessage) = append(message = message)
    override fun appendObjective(objective: ConversationObjectiveRevision) = append(objective = objective)
    override fun appendCommand(command: ConversationCommandProposal) = append(command = command)
    override fun appendAdmission(admission: ConversationCommandAdmission) = append(admission = admission)
    override fun appendExecution(execution: ConversationCommandExecution) = append(execution = execution)
    override fun appendSummary(summary: ConversationSummaryRevision) = append(summary = summary)
    override fun appendActivity(activity: ConversationActivity) = append(activity = activity)

    private fun append(
        conversation: Conversation? = null,
        message: ConversationMessage? = null,
        objective: ConversationObjectiveRevision? = null,
        command: ConversationCommandProposal? = null,
        admission: ConversationCommandAdmission? = null,
        execution: ConversationCommandExecution? = null,
        summary: ConversationSummaryRevision? = null,
        activity: ConversationActivity? = null,
    ) {
        val event = newConversationEvent(
            records.size.toLong() + 1L, conversation, message, objective, command, admission, execution, summary, activity,
        )
        validateConversationEvent(records, event)
        records += event
    }
}

class FileConversationStore(private val directory: Path) : ConversationStore {
    private val path = directory.resolve("conversations.jsonl")
    private val lockPath = directory.resolve("conversations.lock")
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }
    private var cachedFingerprint: Pair<Long, Long>? = null
    private var cachedEvents: List<ConversationEvent>? = null

    @Synchronized override fun events() = load()
    @Synchronized override fun appendConversation(conversation: Conversation) = append(conversation = conversation)
    @Synchronized override fun appendMessage(message: ConversationMessage) = append(message = message)
    @Synchronized override fun appendObjective(objective: ConversationObjectiveRevision) = append(objective = objective)
    @Synchronized override fun appendCommand(command: ConversationCommandProposal) = append(command = command)
    @Synchronized override fun appendAdmission(admission: ConversationCommandAdmission) = append(admission = admission)
    @Synchronized override fun appendExecution(execution: ConversationCommandExecution) = append(execution = execution)
    @Synchronized override fun appendSummary(summary: ConversationSummaryRevision) = append(summary = summary)
    @Synchronized override fun appendActivity(activity: ConversationActivity) = append(activity = activity)

    private fun append(
        conversation: Conversation? = null,
        message: ConversationMessage? = null,
        objective: ConversationObjectiveRevision? = null,
        command: ConversationCommandProposal? = null,
        admission: ConversationCommandAdmission? = null,
        execution: ConversationCommandExecution? = null,
        summary: ConversationSummaryRevision? = null,
        activity: ConversationActivity? = null,
    ) {
        Files.createDirectories(directory)
        FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { lockChannel ->
            lockChannel.lock().use {
                val existing = load()
                val event = newConversationEvent(
                    existing.size.toLong() + 1L, conversation, message, objective, command, admission, execution, summary, activity,
                )
                validateConversationEvent(existing, event)
                FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND).use { channel ->
                    val bytes = ByteBuffer.wrap((json.encodeToString(event) + "\n").toByteArray(Charsets.UTF_8))
                    while (bytes.hasRemaining()) channel.write(bytes)
                    channel.force(true)
                }
                cachedFingerprint = null
                cachedEvents = null
            }
        }
    }

    private fun load(): List<ConversationEvent> {
        val fingerprint = if (Files.exists(path)) {
            Files.size(path) to Files.getLastModifiedTime(path).toMillis()
        } else {
            0L to 0L
        }
        cachedEvents?.takeIf { cachedFingerprint == fingerprint }?.let { return it }
        val events = loadRecoverableJsonl(path, "conversation authority") { line, _ ->
        json.decodeFromString<ConversationEvent>(line)
        }.also { events ->
        val accepted = mutableListOf<ConversationEvent>()
        events.forEach { event -> validateConversationEvent(accepted, event); accepted += event }
        }
        cachedFingerprint = fingerprint
        cachedEvents = events
        return events
    }
}

fun newConversation(conversation: Conversation): Conversation =
    conversation.copy(hash = conversationHash(conversation.copy(hash = "")))

fun newConversationMessage(message: ConversationMessage): ConversationMessage =
    message.copy(hash = conversationHash(message.copy(hash = "")))

fun newConversationObjective(objective: ConversationObjectiveRevision): ConversationObjectiveRevision =
    objective.copy(hash = conversationHash(objective.copy(hash = "")))

fun newConversationCommand(command: ConversationCommandProposal): ConversationCommandProposal =
    command.copy(hash = conversationHash(command.copy(hash = "")))

fun newConversationAdmission(admission: ConversationCommandAdmission): ConversationCommandAdmission =
    admission.copy(hash = conversationHash(admission.copy(hash = "")))

fun newConversationExecution(execution: ConversationCommandExecution): ConversationCommandExecution =
    execution.copy(hash = conversationHash(execution.copy(hash = "")))

fun newConversationSummary(summary: ConversationSummaryRevision): ConversationSummaryRevision =
    summary.copy(hash = conversationHash(summary.copy(hash = "")))

fun newConversationActivity(activity: ConversationActivity): ConversationActivity =
    activity.copy(hash = conversationHash(activity.copy(hash = "")))

private fun newConversationEvent(
    eventId: Long,
    conversation: Conversation?,
    message: ConversationMessage?,
    objective: ConversationObjectiveRevision?,
    command: ConversationCommandProposal?,
    admission: ConversationCommandAdmission?,
    execution: ConversationCommandExecution?,
    summary: ConversationSummaryRevision?,
    activity: ConversationActivity?,
): ConversationEvent {
    val event = ConversationEvent(
        eventId = eventId,
        conversation = conversation,
        message = message,
        objective = objective,
        command = command,
        admission = admission,
        execution = execution,
        summary = summary,
        activity = activity,
        checksum = "",
    )
    return event.copy(checksum = conversationHash(event))
}

private fun validateConversationEvent(existing: List<ConversationEvent>, event: ConversationEvent) {
    require(event.version == 1 && event.eventId == existing.size.toLong() + 1L) { "Conversation event sequence is invalid" }
    require(listOfNotNull(
        event.conversation, event.message, event.objective, event.command, event.admission, event.execution, event.summary, event.activity,
    ).size == 1) { "Conversation event shape is invalid" }
    require(event.checksum == conversationHash(event.copy(checksum = ""))) { "Conversation event checksum is invalid" }

    val conversations = existing.mapNotNull { it.conversation }
    val messages = existing.mapNotNull { it.message }
    val objectives = existing.mapNotNull { it.objective }
    val commands = existing.mapNotNull { it.command }
    val admissions = existing.mapNotNull { it.admission }
    val executions = existing.mapNotNull { it.execution }
    val summaries = existing.mapNotNull { it.summary }
    val activities = existing.mapNotNull { it.activity }

    event.conversation?.let { value ->
        require(value.conversationId > 0 && value.title.isNotBlank() && value.actor.isNotBlank() && value.createdAt.isNotBlank()) {
            "Conversation identity is invalid"
        }
        require(conversations.none { it.conversationId == value.conversationId || it.hash == value.hash }) { "Conversation already exists" }
        require(value.hash == newConversation(value.copy(hash = "")).hash) { "Conversation hash is invalid" }
    }
    event.message?.let { value ->
        val conversation = conversations.singleOrNull { it.conversationId == value.conversationId }
        require(conversation != null && value.messageId > 0 && value.sequence > 0 && value.clientMessageId.matches(CLIENT_KEY) &&
            value.role in MESSAGE_ROLES && value.content.isNotBlank() && value.content.encodeToByteArray().size <= MAX_MESSAGE_BYTES &&
            value.actor.isNotBlank() && value.createdAt.isNotBlank()) { "Conversation message is invalid" }
        require(value.sequence == messages.count { it.conversationId == value.conversationId } + 1L) { "Conversation message sequence is invalid" }
        require(messages.none { it.messageId == value.messageId ||
            (it.conversationId == value.conversationId && it.clientMessageId == value.clientMessageId) }) { "Conversation message already exists" }
        value.replyToMessageId?.let { replyId -> require(messages.any { it.conversationId == value.conversationId && it.messageId == replyId }) }
        value.objectiveId?.let { objectiveId -> require(objectives.any { it.conversationId == value.conversationId && it.objectiveId == objectiveId }) }
        if (isScopedIntakeIntent(value.intent)) {
            val basis = objectives.lastOrNull { it.objectiveId == value.objectiveId && it.conversationId == value.conversationId }
            require(value.role == MESSAGE_ROLE_USER && value.intakeTarget?.matches(SHA256) == true &&
                basis?.state == OBJECTIVE_AWAITING_ADMISSION && basis.projectId == null && basis.dependencyObjectiveIds.isEmpty()) {
                "Scoped intake input requires a target and an unbound objective awaiting admission."
            }
        } else require(value.intakeTarget == null) { "Only scoped intake input may name an intake target." }
        require(value.hash == newConversationMessage(value.copy(hash = "")).hash) { "Conversation message hash is invalid" }
    }
    event.objective?.let { value ->
        val source = messages.singleOrNull { it.messageId == value.sourceMessageId && it.conversationId == value.conversationId }
        val prior = objectives.filter { it.objectiveId == value.objectiveId }.maxByOrNull { it.revision }
        require(conversations.any { it.conversationId == value.conversationId } && source?.hash == value.sourceMessageHash &&
            value.objectiveId > 0 && value.revision == (prior?.revision ?: 0) + 1 && value.previousHash == prior?.hash &&
            value.title.isNotBlank() && value.outcome.isNotBlank() && value.constraints.all(String::isNotBlank) &&
            value.priority in 0..100 && value.state in OBJECTIVE_STATES && value.actor.isNotBlank() && value.createdAt.isNotBlank()) {
            "Conversation objective revision is invalid"
        }
        require(value.dependencyObjectiveIds.distinct().size == value.dependencyObjectiveIds.size && value.objectiveId !in value.dependencyObjectiveIds) {
            "Conversation objective dependencies are invalid"
        }
        require(value.dependencyObjectiveIds.all { dependency -> objectives.any { it.conversationId == value.conversationId && it.objectiveId == dependency } }) {
            "Conversation objective dependency is unavailable"
        }
        if (isScopedIntakeIntent(source.intent) && value.state == OBJECTIVE_AWAITING_ADMISSION &&
            objectives.none { it.sourceMessageId == source.messageId }
        ) {
            require(prior != null && prior.state == OBJECTIVE_AWAITING_ADMISSION && source.objectiveId == prior.objectiveId &&
                value.title == prior.title && value.outcome == prior.outcome && value.constraints == prior.constraints + source.content &&
                value.projectId == prior.projectId && value.priority == prior.priority &&
                value.dependencyObjectiveIds == prior.dependencyObjectiveIds) {
                "Scoped intake revisions may only append the exact input to the existing proposal."
            }
        }
        val latest = (objectives + value).groupBy { it.objectiveId }.mapValues { (_, revisions) -> revisions.maxBy { it.revision } }
        require(!hasDependencyCycle(latest)) { "Conversation objective dependency cycle is invalid" }
        require(value.hash == newConversationObjective(value.copy(hash = "")).hash) { "Conversation objective hash is invalid" }
    }
    event.command?.let { value ->
        val source = messages.singleOrNull { it.messageId == value.sourceMessageId && it.conversationId == value.conversationId }
        require(conversations.any { it.conversationId == value.conversationId } && source?.hash == value.sourceMessageHash &&
            value.commandId > 0 && value.capabilityId.matches(CAPABILITY_ID) && value.payloadJson.isNotBlank() && value.proposedAt.isNotBlank()) {
            "Conversation command is invalid"
        }
        value.objectiveId?.let { objectiveId -> require(objectives.any { it.conversationId == value.conversationId && it.objectiveId == objectiveId }) }
        require(commands.none { it.commandId == value.commandId || it.hash == value.hash }) { "Conversation command already exists" }
        require(value.hash == newConversationCommand(value.copy(hash = "")).hash) { "Conversation command hash is invalid" }
    }
    event.admission?.let { value ->
        val command = commands.singleOrNull { it.commandId == value.commandId }
        require(command?.hash == value.commandHash && command.mutation && value.admissionId > 0 && value.actor.isNotBlank() && value.admittedAt.isNotBlank()) {
            "Conversation command admission is invalid"
        }
        require(admissions.none { it.admissionId == value.admissionId || it.commandId == value.commandId }) { "Conversation command already admitted" }
        require(value.hash == newConversationAdmission(value.copy(hash = "")).hash) { "Conversation admission hash is invalid" }
    }
    event.execution?.let { value ->
        val command = commands.singleOrNull { it.commandId == value.commandId }
        val prior = executions.filter { it.commandId == value.commandId }.maxByOrNull { it.executionId }
        require(command?.hash == value.commandHash && value.executionId > (prior?.executionId ?: 0L) && value.state in COMMAND_STATES &&
            value.recordedAt.isNotBlank() && (value.state != COMMAND_CORRELATED ||
                !value.downstreamType.isNullOrBlank() && !value.downstreamId.isNullOrBlank() && value.downstreamHash?.matches(SHA256) == true)) {
            "Conversation command execution is invalid"
        }
        require(executions.none { it.executionId == value.executionId }) { "Conversation execution already exists" }
        require(value.hash == newConversationExecution(value.copy(hash = "")).hash) { "Conversation execution hash is invalid" }
    }
    event.summary?.let { value ->
        val prior = summaries.filter { it.summaryId == value.summaryId }.maxByOrNull { it.revision }
        require(conversations.any { it.conversationId == value.conversationId } && value.summaryId > 0 &&
            value.revision == (prior?.revision ?: 0) + 1 && value.previousHash == prior?.hash && value.content.isNotBlank() &&
            value.sourceMessageIds.isNotEmpty() && value.sourceMessageIds.distinct().size == value.sourceMessageIds.size &&
            value.sourceMessageIds.all { id -> messages.any { it.conversationId == value.conversationId && it.messageId == id } } &&
            value.sourceAuthorityHashes.all(SHA256::matches) && value.createdAt.isNotBlank()) { "Conversation summary is invalid" }
        value.objectiveId?.let { objectiveId -> require(objectives.any { it.conversationId == value.conversationId && it.objectiveId == objectiveId }) }
        require(value.hash == newConversationSummary(value.copy(hash = "")).hash) { "Conversation summary hash is invalid" }
    }
    event.activity?.let { value ->
        if (value.authorityType == INTAKE_OPEN_QUESTION_REVIEW) {
            val review = requireNotNull(value.intakeOpenQuestionReview) { "Open question review is missing." }
            val basis = objectives.lastOrNull {
                it.objectiveId == value.objectiveId && it.conversationId == value.conversationId
            }
            require(basis != null && basis.hash == value.authorityHash &&
                basis.canRefineIntake() && existing.originalObjectiveSource(basis)?.intent == MESSAGE_INTENT_PROJECT_INTAKE &&
                objectives.none { it.conversationId == value.conversationId && it.objectiveId != basis.objectiveId } &&
                value.kind == ACTIVITY_ATTENTION && value.requirementClauses == null && value.modelProvenance == null) {
                "Open question review must cite the current tentative objective and its analysis."
            }
            val analysis = existing.intakeRequirementReceipt(basis)
            require(analysis?.hash == review.analysisReference) { "Open question review must cite the current intake analysis." }
            val error = review.validationError(requireNotNull(analysis.requirementClauses), existing.intakeSources(basis))
            require(error == null) { requireNotNull(error) }
            require(activities.none { prior ->
                prior.intakeOpenQuestionReview?.sameQuestion(review) == true
            }) { "This open question has already been reviewed for the selected analysis." }
        } else require(value.intakeOpenQuestionReview == null) { "Unexpected intake open question review." }
        value.requirementClauses?.let { clauses ->
            val basis = objectives.lastOrNull { it.objectiveId == value.objectiveId }
            require(basis != null && basis.conversationId == value.conversationId && basis.hash == value.authorityHash &&
                basis.state == OBJECTIVE_AWAITING_ADMISSION && value.authorityType == REQUIREMENT_ANALYSIS &&
                clauses.isNotEmpty() && clauses.all { it.passage >= 0 && it.quote.isNotBlank() }) {
                "Requirement analysis must cite the current tentative objective."
            }
            require(requirementRelationshipError(clauses, requireActions = false) == null) {
                "Requirement action and question references are invalid."
            }
            if (clauses.any { it.concepts != null }) {
                val referencedPractices = clauses.flatMap { it.concepts.orEmpty().flatMap(RequirementConcept::practiceIds) }.toSet()
                require(clauses.all { it.concepts != null } &&
                    value.requirementBaselineReference?.matches(Regex("builtin-engineering-practices:[0-9a-f]{64}")) == true &&
                    value.requirementPracticeHashes?.keys == referencedPractices &&
                    value.requirementPracticeHashes?.values?.all(SHA256::matches) == true &&
                    clauses.all { clause -> requireNotNull(clause.concepts).size <= 8 &&
                        clause.concepts.all { concept ->
                            concept.name.isNotBlank() && concept.name.length <= 120 &&
                                concept.rationale.isNotBlank() && concept.rationale.length <= 500 &&
                                concept.practiceIds.size <= 8 && concept.practiceIds.distinct().size == concept.practiceIds.size &&
                                concept.practiceIds.all { it.isNotBlank() && it.length <= 120 }
                        }
                    }) { "Requirement concept candidates need a bounded baseline reference." }
            } else {
                require(value.requirementBaselineReference == null && value.requirementPracticeHashes == null) {
                    "Practice references require concept candidates."
                }
            }
        }
        require(value.requirementClauses != null ||
            (value.requirementBaselineReference == null && value.requirementPracticeHashes == null)) {
            "Practice references require requirement analysis."
        }
        require(conversations.any { it.conversationId == value.conversationId } && value.activityId > 0 && value.kind in ACTIVITY_KINDS &&
            value.summary.isNotBlank() && value.recordedAt.isNotBlank() &&
            (value.authorityHash == null || value.authorityHash.matches(SHA256))) { "Conversation activity is invalid" }
        value.modelProvenance?.let { provenance ->
            val rejectedAnalysis = value.authorityType == "REQUIREMENT_ANALYSIS_FAILED" && value.requirementClauses == null
            require(provenance.executionProfileId.isNotBlank() && provenance.executionProfileVersion > 0 &&
                provenance.providerFingerprint.matches(SHA256) && provenance.bindingId.isNotBlank() &&
                provenance.provider.isNotBlank() && provenance.model.isNotBlank() && provenance.configurationHash.matches(SHA256) &&
                provenance.promptHash.matches(SHA256) && provenance.outputHash.matches(SHA256) &&
                provenance.promptTokens >= 0 && provenance.completionTokens >= 0 &&
                provenance.inputBudgetTokens >= 0 && provenance.outputBudgetTokens >= 0 &&
                (rejectedAnalysis || (provenance.promptTokens <= provenance.inputBudgetTokens &&
                    provenance.completionTokens <= provenance.outputBudgetTokens)) && provenance.latencyMillis >= 0 &&
                provenance.resourceDecision.isNotBlank()) { "Conversation model provenance is invalid" }
        }
        value.objectiveId?.let { objectiveId -> require(objectives.any { it.conversationId == value.conversationId && it.objectiveId == objectiveId }) }
        require(activities.none { it.activityId == value.activityId || it.hash == value.hash }) { "Conversation activity already exists" }
        require(value.hash == newConversationActivity(value.copy(hash = "")).hash) { "Conversation activity hash is invalid" }
    }
}

private fun hasDependencyCycle(latest: Map<Long, ConversationObjectiveRevision>): Boolean {
    val visiting = mutableSetOf<Long>()
    val visited = mutableSetOf<Long>()
    fun visit(id: Long): Boolean {
        if (id in visiting) return true
        if (!visited.add(id)) return false
        visiting += id
        val cyclic = latest[id]?.dependencyObjectiveIds.orEmpty().any(::visit)
        visiting -= id
        return cyclic
    }
    return latest.keys.any(::visit)
}

private fun conversationHash(value: Any): String {
    val serialized = when (value) {
        is Conversation -> Json.encodeToString(value)
        is ConversationMessage -> Json.encodeToString(value)
        is ConversationObjectiveRevision -> Json.encodeToString(value)
        is ConversationCommandProposal -> Json.encodeToString(value)
        is ConversationCommandAdmission -> Json.encodeToString(value)
        is ConversationCommandExecution -> Json.encodeToString(value)
        is ConversationSummaryRevision -> Json.encodeToString(value)
        is ConversationActivity -> Json.encodeToString(value)
        is ConversationEvent -> Json.encodeToString(value)
        else -> error("Unsupported conversation hash payload")
    }
    return sha256Utf8(serialized)
}

private val CLIENT_KEY = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{7,127}")
private val CAPABILITY_ID = Regex("[A-Z][A-Z0-9_]{2,63}")
private val SHA256 = Regex("[0-9a-f]{64}")
private val MESSAGE_ROLES = setOf(MESSAGE_ROLE_USER, MESSAGE_ROLE_ASSISTANT, MESSAGE_ROLE_SYSTEM)
private val OBJECTIVE_STATES = setOf(
    OBJECTIVE_CANDIDATE, OBJECTIVE_AWAITING_ADMISSION, OBJECTIVE_READY, OBJECTIVE_ACTIVE, OBJECTIVE_PAUSED,
    OBJECTIVE_BLOCKED, OBJECTIVE_COMPLETED, OBJECTIVE_CANCELLED, OBJECTIVE_SUPERSEDED,
)
private val COMMAND_STATES = setOf(COMMAND_PROPOSED, COMMAND_ADMITTED, COMMAND_DISPATCHED, COMMAND_CORRELATED, COMMAND_FAILED, COMMAND_REJECTED)
private val ACTIVITY_KINDS = setOf(ACTIVITY_INFO, ACTIVITY_ATTENTION, ACTIVITY_TERMINAL)
private const val MAX_MESSAGE_BYTES = 65_536
