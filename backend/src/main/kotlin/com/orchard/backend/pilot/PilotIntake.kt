package com.orchard.backend.pilot

import com.orchard.backend.config.OrchardOperationMode
import com.orchard.backend.conversation.CAPABILITY_CREATE_WORK_ITEM
import com.orchard.backend.conversation.COMMAND_CORRELATED
import com.orchard.backend.conversation.COMMAND_FAILED
import com.orchard.backend.conversation.COMMAND_REJECTED
import com.orchard.backend.conversation.ConversationCommandProposal
import com.orchard.backend.conversation.ConversationCommandView
import com.orchard.backend.conversation.ConversationProjection
import com.orchard.backend.conversation.CreateWorkItemCapabilityPayload
import com.orchard.backend.conversation.MESSAGE_INTENT_ADVISORY
import com.orchard.backend.conversation.MESSAGE_INTENT_OBJECTIVE_REFINEMENT
import com.orchard.backend.conversation.MESSAGE_ROLE_USER
import com.orchard.backend.conversation.OBJECTIVE_CONTROL_ADMIT
import com.orchard.backend.conversation.OBJECTIVE_READY
import com.orchard.backend.conversation.canRefineIntake
import com.orchard.backend.workspace.ENTITY_PROJECT
import java.time.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun compilePilotIntake(
    conversation: ConversationProjection?,
    operationMode: OrchardOperationMode,
    resources: PilotResourceStatus?,
    now: Instant,
): PilotStatus {
    val conversationId = conversation?.conversation?.conversationId
    val objective = conversation?.objectives?.singleOrNull()
    val status = PilotStatus(
        operationMode = operationMode,
        state = "BLOCKED",
        activeObjective = objective?.let { PilotObjectiveStatus(it.objectiveId, it.projectId, it.title, it.state, it.priority) },
        resources = resources,
        observedAt = now.toString(),
        conversationScopeId = conversationId,
        atlasDomains = listOf("CONVERSATION_OBJECTIVE", "CONVERSATION_COMMAND"),
    )
    fun decision(state: String, diagnostic: String, vararg actions: PilotAction) = status.copy(
        state = state,
        currentOperation = PilotOperationStatus("PROJECT_INTAKE", state, diagnostic = diagnostic),
        authorizedActions = actions.toList(),
    )
    if (operationMode != OrchardOperationMode.PILOTED) {
        return decision("BLOCKED", "Project intake through the pilot requires PILOTED mode.")
    }
    if (resources != null && (resources.activeLeases > 0 || resources.queuedRequests > 0)) {
        return decision("RUNNING", "Model work is active or queued on this Orchard instance; wait before continuing intake.")
    }
    if (conversation == null) return decision(
        "ACTION_REQUIRED", "Start a new intake conversation; existing projects and runs are not affected.",
        PilotAction(
            "open-project-intake", "POST", "/api/conversations", "DETERMINISTIC",
            "Open a conversation for the new project; no project or run is created by this action.",
            buildJsonObject { put("actor", "HUMAN") },
            requiredInputs = listOf("title"),
        ),
    )
    val messagePath = "/api/conversations/$conversationId/messages"
    val sequence = (conversation.messages.maxOfOrNull { it.sequence } ?: 0L) + 1
    if (conversation.messages.isEmpty()) return decision(
        "ACTION_REQUIRED", "Submit just the project description to propose an objective.",
        PilotAction(
            "propose-intake-objective", "POST", messagePath, "MODEL_CONVERSATION",
            "Propose an objective from the supplied description; this cannot admit an objective or command.",
            buildJsonObject {
                put("expectedSequence", sequence)
                put("clientMessageId", "pilot-intake-description")
                put("actor", "HUMAN")
                put("intent", MESSAGE_INTENT_ADVISORY)
            },
            requiredInputs = listOf("content"),
        ),
    )
    if (objective == null) {
        return decision("BLOCKED", "Intake requires exactly one proposed objective. Review the conversation before proceeding.")
    }
    if (objective.projectId == null && objective.dependencyObjectiveIds.isNotEmpty()) {
        return decision("BLOCKED", "An independent new project cannot start through intake with objective dependencies.")
    }
    if (objective.canRefineIntake()) return decision(
        "ACTION_REQUIRED", "Review the current objective. Submit feedback to refine it, or admit this exact revision.",
        PilotAction(
            "admit-intake-objective", "POST", "/api/conversation-objectives/${objective.objectiveId}/control", "HUMAN_AUTHORITY",
            "Admit this objective from its exact source message; this does not create a project.",
            buildJsonObject {
                put("action", OBJECTIVE_CONTROL_ADMIT)
                put("sourceMessageId", objective.sourceMessageId)
                put("sourceMessageHash", objective.sourceMessageHash)
                put("expectedObjectiveHash", objective.hash)
                put("actor", "HUMAN")
            },
        ),
        PilotAction(
            "refine-intake-objective", "POST", messagePath, "MODEL_CONVERSATION",
            "Turn your feedback into a new revision of this objective, without admitting it.",
            buildJsonObject {
                put("expectedSequence", sequence)
                put("clientMessageId", "pilot-intake-refinement-$sequence")
                put("objectiveId", objective.objectiveId)
                put("expectedObjectiveHash", objective.hash)
                put("actor", "HUMAN")
                put("intent", MESSAGE_INTENT_OBJECTIVE_REFINEMENT)
            },
            requiredInputs = listOf("content"),
        ),
    )
    val commands = conversation.commands.filter {
        it.proposal.mutation && it.proposal.objectiveId == objective.objectiveId &&
            it.executions.lastOrNull()?.state != COMMAND_REJECTED
    }
    objective.projectId?.let { projectId ->
        return if (commands.any { it.createdProjectId() == projectId }) {
            decision("COMPLETE", "The objective is bound to project $projectId. Scope pilot status to that project to continue setup.")
        } else {
            decision("BLOCKED", "The objective refers to project $projectId without a correlated intake creation command.")
        }
    }
    if (objective.state != OBJECTIVE_READY) {
        return decision("BLOCKED", "Intake requires an admitted, ready objective; this objective is ${objective.state}.")
    }
    if (commands.size > 1) return decision("BLOCKED", "Intake found multiple command proposals. Resolve them in the conversation first.")
    commands.singleOrNull()?.let { view ->
        val command = view.proposal
        if (view.admission != null || view.executions.isNotEmpty()) {
            val execution = view.executions.lastOrNull()
            return when (execution?.state) {
                COMMAND_CORRELATED -> if (view.createdProjectId() != null) {
                    decision("RUNNING", "Command ${command.commandId} created a project; wait for objective binding.")
                } else {
                    decision("BLOCKED", "Command ${command.commandId} did not correlate a new project.")
                }
                COMMAND_FAILED -> decision("BLOCKED", "Command ${command.commandId} failed: ${execution.diagnostic}")
                else -> decision("RUNNING", "Command ${command.commandId} already has admission or execution authority.")
            }
        }
        val body = buildJsonObject { put("commandHash", command.hash); put("actor", "HUMAN") }
        val path = "/api/conversation-commands/${command.commandId}"
        val reject = PilotAction("reject-intake-project", "POST", "$path/rejection", "HUMAN_AUTHORITY",
            "Reject this exact proposal without creating a project.", body)
        if (!command.createsNewProject()) {
            return decision("BLOCKED", "Command ${command.commandId} does not propose a new project; do not admit it.", reject)
        }
        return decision(
            "ACTION_REQUIRED", "Review the exact project creation proposal before admitting it.",
            PilotAction("admit-intake-project", "POST", "$path/admission", "HUMAN_AUTHORITY",
                "Create the project described by this exact proposed command, without binding a repository.", body),
            reject,
        )
    }
    if (conversation.messages.any {
        it.objectiveId == objective.objectiveId && it.role == MESSAGE_ROLE_USER && it.intent != MESSAGE_INTENT_OBJECTIVE_REFINEMENT
    }) {
        return decision("BLOCKED", "The project proposal was not produced or was rejected. Review the conversation; do not repeat it automatically.")
    }
    return decision(
        "ACTION_REQUIRED", "The objective is admitted; propose creating its local project.",
        PilotAction(
            "propose-intake-project", "POST", messagePath, "MODEL_CONVERSATION",
            "Generate a project-creation proposal for the admitted objective and original description, not a repository import.",
            buildJsonObject {
                put("content", "Propose creating the new project for this admitted objective. Preserve its approved outcome and constraints; use the original description as background. Do not bind a repository or propose another objective.")
                put("expectedSequence", sequence)
                put("clientMessageId", "pilot-intake-project-${objective.objectiveId}")
                put("objectiveId", objective.objectiveId)
                put("actor", "HUMAN")
                put("intent", MESSAGE_INTENT_ADVISORY)
            },
        ),
    )
}

private fun ConversationCommandView.createdProjectId(): Int? {
    val execution = executions.lastOrNull() ?: return null
    if (execution.state != COMMAND_CORRELATED || execution.downstreamType != "WORKSPACE_ENTITY" ||
        admission?.commandHash != proposal.hash || !proposal.createsNewProject()
    ) return null
    return execution.downstreamId?.toIntOrNull()?.takeIf { it > 0 }
}

private fun ConversationCommandProposal.createsNewProject(): Boolean {
    if (capabilityId != CAPABILITY_CREATE_WORK_ITEM) return false
    val payload = try {
        Json.decodeFromString<CreateWorkItemCapabilityPayload>(payloadJson)
    } catch (_: SerializationException) {
        return false
    }
    return payload.entityTypeId == ENTITY_PROJECT && payload.projectId == 0 && payload.epicId == 0 && payload.storyId == 0 &&
        payload.firstOutcomeGenesisHash == null && payload.title.isNotBlank() && payload.content.isNotBlank()
}
