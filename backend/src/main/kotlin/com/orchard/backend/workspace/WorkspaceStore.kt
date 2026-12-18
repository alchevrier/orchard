package com.orchard.backend.workspace

import com.orchard.backend.api.ConversationCommandReference
import com.orchard.backend.api.DocumentIntent
import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.agent.CodingWorkspaceGateway
import com.orchard.backend.agent.GradleCapabilityReceipt
import com.orchard.backend.agent.inspectRootGradle
import com.orchard.backend.agent.supportsRootInspection
import com.orchard.backend.attention.ProjectCompletionAuthorityService
import com.orchard.backend.attention.PurposeReview
import com.orchard.backend.attention.OutcomeChallenge
import com.orchard.backend.attention.DependencyAction
import java.io.IOException
import java.nio.file.FileSystems
import kotlinx.serialization.Serializable
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val EXTERNAL_VERIFICATION_BUG_MARKER = "externalVerificationRunId="

const val MESSAGE_READY = 0
const val MESSAGE_CREATED = 1
const val MESSAGE_REJECTED = 2
const val MESSAGE_OLLAMA_UNAVAILABLE = 3
const val MESSAGE_CLARIFY = 4
const val MESSAGE_UNSUPPORTED_ACTION = 5
const val MESSAGE_BUSY = 6
const val MESSAGE_WORKFLOW_PARENT_REQUIRED = 7
const val MESSAGE_WORKFLOW_HIERARCHY = 8
const val MESSAGE_BATCH_CREATED = 9
const val MESSAGE_STORAGE_UNAVAILABLE = 10
const val MESSAGE_REPOSITORY_BINDING = 11
const val MESSAGE_WORKFLOW_START = 12
const val MESSAGE_WORKFLOW_EVENT = 13
const val MESSAGE_WORK_DEFINITION = 14
const val MESSAGE_DEFINITION_COLLABORATION = 15
const val MESSAGE_STAGED_DELIVERY_PLAN = 16

@Serializable
data class WorkspaceResource(
    val type: String,
    val path: String,
    val action: String,
)

@Serializable
data class WorkspaceSnapshot(
    val resources: Map<String, WorkspaceResource>,
    val repositories: Map<Int, RepositoryView> = emptyMap(),
    val workflowRuns: List<WorkflowRunView> = emptyList(),
    val workDefinitions: List<WorkDefinitionManifest> = emptyList(),
    val definitionProposals: List<DefinitionProposalView> = emptyList(),
    val modelProfiles: List<ModelCapabilityProfile> = emptyList(),
    val stagedPlans: List<StagedDeliveryPlanView> = emptyList(),
    val circuitProposals: List<CircuitProposalView> = emptyList(),
    val stageWorkflows: List<StageExecutionWorkflowDefinition> = StageExecutionWorkflowRegistry.all(),
    val circuitDispatches: List<CircuitDispatchView> = emptyList(),
    val designRevisions: List<DesignRevisionView> = emptyList(),
    val projectGovernance: List<ProjectGovernanceView> = emptyList(),
    val projectGenesis: List<ProjectGenesisView> = emptyList(),
    val archivedProjects: List<ProjectArchive> = emptyList(),
)

enum class RepositoryBindStatus { BOUND, PROJECT_NOT_FOUND, PROJECT_ARCHIVED, INVALID_REPOSITORY, STORAGE_UNAVAILABLE }

data class RepositoryBindResult(val status: RepositoryBindStatus, val snapshot: WorkspaceSnapshot)

internal fun WorkspaceSnapshot.admittedOutcomeDesign(reference: DesignAuthorityReference): DesignRevision? =
    designRevisions.singleOrNull {
        it.status == DESIGN_STATUS_ADMITTED && it.design.designId == reference.designId &&
            it.design.workItemId == reference.workItemId && it.design.revision == reference.revision &&
            it.design.hash == reference.hash
    }?.design

internal fun WorkspaceSnapshot.matchesOutcomeAuthority(
    projectId: Int,
    genesis: ProjectGenesisRevision?,
    design: DesignAuthorityReference?,
): Boolean {
    val current = projectGenesis.singleOrNull { it.projectId == projectId }?.revision?.takeIf { it.admitted }
    return current?.hash == genesis?.hash && (design == null || admittedOutcomeDesign(design) != null)
}

enum class ProjectGenesisFirstOutcomeStatus {
    CREATED,
    PROJECT_NOT_FOUND,
    WRONG_PHASE,
    STALE_REVISION,
    ALREADY_EXISTS,
    INVALID_INTENT,
    INVALID_TITLE,
    WORKSPACE_REJECTED,
    STORAGE_UNAVAILABLE,
}

data class ProjectGenesisFirstOutcomeResult(
    val status: ProjectGenesisFirstOutcomeStatus,
    val outcomeId: Int? = null,
    val snapshot: WorkspaceSnapshot,
)

enum class WorkflowStartStatus {
    CREATED,
    WORK_ITEM_NOT_FOUND,
    UNSUPPORTED_ENTITY,
    REPOSITORY_UNAVAILABLE,
    REPOSITORY_DIRTY,
    ALREADY_STARTED,
    WORK_DEFINITION_NOT_READY,
    COORDINATE_ADMISSION_BLOCKED,
    STAGED_PLAN_BLOCKED,
    DESIGN_NOT_ADMITTED,
    PROJECT_GENESIS_NOT_ADMITTED,
    PROJECT_ARCHIVED,
    STORAGE_UNAVAILABLE,
}

data class WorkflowStartResult(val status: WorkflowStartStatus, val snapshot: WorkspaceSnapshot)

enum class WorkDefinitionStatus {
    RECORDED,
    WORK_ITEM_NOT_FOUND,
    UNSUPPORTED_ENTITY,
    WORKFLOW_ALREADY_STARTED,
    INVALID_DEFINITION,
    STORAGE_UNAVAILABLE,
}

data class WorkDefinitionResult(val status: WorkDefinitionStatus, val snapshot: WorkspaceSnapshot, val diagnostic: String = "")

enum class WorkflowMutationStatus {
    RECORDED,
    RUN_NOT_FOUND,
    RUN_CLOSED,
    INVALID_RECORD,
    REVISION_INVALID,
    STORAGE_UNAVAILABLE,
}

data class WorkflowMutationResult(val status: WorkflowMutationStatus, val snapshot: WorkspaceSnapshot)

enum class DefinitionCollaborationStatus {
    RECORDED,
    WORK_ITEM_NOT_FOUND,
    PROPOSAL_NOT_FOUND,
    WORKFLOW_ALREADY_STARTED,
    INVALID_RECORD,
    STORAGE_UNAVAILABLE,
}

@Serializable
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
data class DefinitionCollaborationResult(
    val status: DefinitionCollaborationStatus,
    val snapshot: WorkspaceSnapshot,
    val proposal: DefinitionProposal? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val diagnostic: String = "",
)

enum class CircuitProposalStatus {
    RECORDED,
    SCOPE_NOT_FOUND,
    INVALID_SCOPE,
    PLAN_LOCKED,
    STALE_CONTEXT,
    INVALID_PROPOSAL,
    PROPOSAL_NOT_FOUND,
    STORAGE_UNAVAILABLE,
}

data class CircuitProposalResult(
    val status: CircuitProposalStatus,
    val snapshot: WorkspaceSnapshot,
    val proposal: CircuitProposal? = null,
)

enum class StagedPlanStatus {
    ACCEPTED,
    SCOPE_NOT_FOUND,
    PROPOSAL_NOT_FOUND,
    INVALID_SCOPE,
    INVALID_PLAN,
    PLAN_LOCKED,
    STALE_PLAN,
    STORAGE_UNAVAILABLE,
}

data class StagedPlanResult(
    val status: StagedPlanStatus,
    val snapshot: WorkspaceSnapshot,
)

enum class ProjectGenesisStatus {
    RECORDED,
    ADMITTED,
    PROJECT_NOT_FOUND,
    STALE_REVISION,
    INVALID_TRANSITION,
    ORGANIZATION_POLICY_REQUIRED,
    STORAGE_UNAVAILABLE,
}

data class ProjectGenesisResult(
    val status: ProjectGenesisStatus,
    val snapshot: WorkspaceSnapshot,
)

enum class DesignGovernanceStatus {
    RECORDED,
    ADMITTED,
    REJECTED,
    WORK_ITEM_NOT_FOUND,
    INVALID_SCOPE,
    INVALID_DESIGN,
    STALE_DESIGN,
    DESIGN_NOT_FOUND,
    ALREADY_DECIDED,
    GOVERNANCE_ALREADY_ACTIVE,
    WORKFLOW_ALREADY_STARTED,
    STORAGE_UNAVAILABLE,
}

data class DesignGovernanceResult(
    val status: DesignGovernanceStatus,
    val snapshot: WorkspaceSnapshot,
    val design: DesignRevision? = null,
    val decision: DesignAdmissionDecision? = null,
)

class WorkspaceStore(
    private val repository: WorkspaceRepository = TransientWorkspaceRepository,
    private val repositoryBindings: RepositoryBindingStore = TransientRepositoryBindingStore,
    private val workflowMemory: WorkflowMemoryStore = TransientWorkflowMemoryStore(),
    private val definitionStore: WorkDefinitionStore = TransientWorkDefinitionStore(),
    private val collaborationStore: DefinitionCollaborationStore = TransientDefinitionCollaborationStore(),
    private val modelExperienceStore: ModelExperienceStore = TransientModelExperienceStore(),
    private val stagedPlanStore: StagedDeliveryPlanStore = TransientStagedDeliveryPlanStore(),
    private val circuitProposalStore: CircuitProposalStore = TransientCircuitProposalStore(),
    private val circuitDispatchStore: CircuitDispatchStore = TransientCircuitDispatchStore(),
    private val designGovernanceStore: DesignGovernanceStore = TransientDesignGovernanceStore(),
    private val projectGenesisStore: ProjectGenesisStore = TransientProjectGenesisStore(),
    private val enforceProjectGenesis: Boolean = false,
    private var repositoryCoordinateAdmission: RepositoryCoordinateAdmission? = null,
    private val projectArchiveStore: ProjectArchiveStore = TransientProjectArchiveStore(),
    private val requireRepositoryCoordinateAdmission: Boolean = false,
    private val greenfieldBuildReceipts: GreenfieldBuildReceiptStore? = null,
    private val completionAuthority: ProjectCompletionAuthorityService? = null,
) {
    private val entities = mutableListOf<WorkspaceEntity>()
    private var nextEntityId = 1
    private var batchEntityCount = 0
    private var batchNextEntityId = 1

    @get:Synchronized
    val entityCount: Int get() = entities.size
    var lastCreatedId: Int = 0
        private set
    var lastCreatedType: Int = 0
        private set
    var lastWorkflowResult: Int = WORKFLOW_ACCEPTED
        private set
    var lastRejectedType: Int = 0
        private set
    var lastBatchCreatedCount: Int = 0
        private set
    var lastRejectedOperation: Int = 0
        private set
    var lastPlanRejectionReason: Int = 0
        private set

    private var batchLastCreatedId = 0
    private var batchLastCreatedType = 0
    private var batchActive = false
    private var committedEntityCount = 0
    private var committedLastCreatedId = 0
    private var committedLastCreatedType = 0
    private var repositoryMessage = ""
    private var workflowMessage = ""
    private val workflowRuns = mutableListOf<WorkflowRun>()
    private val workflowEvents = mutableListOf<WorkflowEvent>()
    private val workDefinitions = mutableListOf<WorkDefinitionManifest>()
    private val collaborationEvents = mutableListOf<DefinitionCollaborationEvent>()
    private val modelExperienceEvents = mutableListOf<ModelExperienceEvent>()
    private val stagedPlans = mutableListOf<StagedDeliveryPlan>()
    private val circuitProposals = mutableListOf<CircuitProposal>()
    private val circuitDispatches = mutableListOf<CircuitDispatch>()
    private val designGovernanceEvents = mutableListOf<DesignGovernanceEvent>()
    private val projectGenesisEvents = mutableListOf<ProjectGenesisEvent>()
    private val projectArchives = linkedMapOf<Int, ProjectArchive>()
    private var nextRunId = 1L
    private var nextEventId = 1L
    private var nextDefinitionId = 1L
    private var nextCollaborationEventId = 1L
    private var nextModelExperienceEventId = 1L
    private var nextStagedPlanId = 1L
    private var nextCircuitProposalId = 1L
    private var nextCircuitDispatchId = 1L
    private var nextDesignGovernanceEventId = 1L
    private var nextDesignId = 1L
    private var nextDesignDecisionId = 1L
    private var nextAcceptanceContractId = 1L
    private var nextGovernanceActivationId = 1L
    private var nextGenesisEventId = 1L
    private var nextGenesisId = 1L
    private var stagedPlanMessage = ""

    init {
        restore(repository.load())
        restoreModelExperience(modelExperienceStore.loadEvents())
        restoreCollaboration(collaborationStore.loadEvents())
        restoreDefinitions(definitionStore.load())
        restoreDesignGovernance(designGovernanceStore.loadEvents())
        restoreProjectGenesis(projectGenesisStore.loadEvents())
        restoreRuns(workflowMemory.loadRuns())
        restoreEvents(workflowMemory.loadEvents())
        projectArchiveStore.load().forEachIndexed { index, archive ->
            require(archive.archiveId == index + 1L && committedEntity(archive.projectId, ENTITY_PROJECT) != null &&
                archive.actor.isNotBlank() && archive.projectId !in projectArchives) { "Invalid persisted project archive" }
            require(workflowRuns.none { it.context.projectId == archive.projectId && runState(it.runId) !in TERMINAL_RUN_STATES }) {
                "Archived project ${archive.projectId} has unfinished workflow runs"
            }
            projectArchives[archive.projectId] = archive
        }
        validateRunReplacements()
        restoreStagedPlans(stagedPlanStore.load())
        restoreCircuitProposals(circuitProposalStore.load())
        restoreCircuitDispatches(circuitDispatchStore.load())
        reconcileCircuitDispatches()
        if (!requireRepositoryCoordinateAdmission || repositoryCoordinateAdmission != null) advanceCircuitDispatches()
    }

    @Synchronized
    fun beginBatch() {
        check(!batchActive) { "A workspace batch is already active" }
        batchEntityCount = entities.size
        batchNextEntityId = nextEntityId
        batchLastCreatedId = lastCreatedId
        batchLastCreatedType = lastCreatedType
        batchActive = true
    }

    @Synchronized
    fun commitBatch() {
        check(batchActive) { "No workspace batch is active" }
        repository.commit(
            newEntities = entities.subList(batchEntityCount, entities.size).toList(),
            allEntities = entities.toList(),
        )
        committedEntityCount = entities.size
        committedLastCreatedId = lastCreatedId
        committedLastCreatedType = lastCreatedType
        batchActive = false
    }

    @Synchronized
    fun rollbackBatch() {
        check(batchActive) { "No workspace batch is active" }
        while (entities.size > batchEntityCount) entities.removeLast()
        nextEntityId = batchNextEntityId
        lastCreatedId = batchLastCreatedId
        lastCreatedType = batchLastCreatedType
        batchActive = false
    }

    @Synchronized
    fun markBatchCreated(count: Int) {
        lastBatchCreatedCount = count
    }

    @Synchronized
    fun markPlanRejected(operation: Int, reason: Int) {
        lastRejectedOperation = operation
        lastPlanRejectionReason = reason
    }

    @Synchronized
    fun createDefaultEpic(projectId: Int): Boolean {
        check(batchActive) { "Workspace mutations require an active batch" }
        lastRejectedType = ENTITY_EPIC
        if (entities.size >= MAX_ENTITIES) return false
        if (projectId == 0) {
            lastWorkflowResult = WORKFLOW_PARENT_REQUIRED
            return false
        }
        if (entity(projectId, ENTITY_PROJECT) == null || isProjectArchived(projectId)) {
            lastWorkflowResult = WORKFLOW_PARENT_NOT_FOUND
            return false
        }
        lastWorkflowResult = WORKFLOW_ACCEPTED
        return appendEntity(ENTITY_EPIC, projectId, "General", "", DEFAULT_DELIVERY_WORKFLOW_ID)
    }

    @Synchronized
    fun isProjectArchived(projectId: Int): Boolean = projectId in projectArchives

    @Synchronized
    fun archiveProject(
        projectId: Int,
        actor: String = "HUMAN",
        conversationCommand: ConversationCommandReference? = null,
    ): ProjectArchiveResult {
        if (actor.isBlank()) return ProjectArchiveResult(ProjectArchiveStatus.INVALID_ACTOR, diagnostic = "Archive actor is required.")
        if (committedEntity(projectId, ENTITY_PROJECT) == null) {
            return ProjectArchiveResult(ProjectArchiveStatus.PROJECT_NOT_FOUND, diagnostic = "The project does not exist.")
        }
        projectArchives[projectId]?.let { return ProjectArchiveResult(ProjectArchiveStatus.ALREADY_ARCHIVED, it) }
        if (workflowRuns.any { it.context.projectId == projectId && runState(it.runId) !in TERMINAL_RUN_STATES }) {
            return ProjectArchiveResult(
                ProjectArchiveStatus.ACTIVE_WORK,
                diagnostic = "Cancel or complete every unfinished project workflow before archiving.",
            )
        }
        val archive = ProjectArchive(projectArchives.size + 1L, projectId, actor.trim(), conversationCommand = conversationCommand)
        try {
            projectArchiveStore.append(archive)
        } catch (error: IOException) {
            return ProjectArchiveResult(ProjectArchiveStatus.STORAGE_UNAVAILABLE, diagnostic = error.message.orEmpty())
        }
        projectArchives[projectId] = archive
        return ProjectArchiveResult(ProjectArchiveStatus.ARCHIVED, archive)
    }

    @Synchronized
    fun applyIntent(intent: DocumentIntent): Boolean {
        check(batchActive) { "Workspace mutations require an active batch" }
        lastRejectedType = intent.entityTypeId
        if (entities.size >= MAX_ENTITIES || intent.actionTypeId != ACTION_CREATE) return false
        if (intent.boundWorkflowId != DEFAULT_DELIVERY_WORKFLOW_ID) {
            lastWorkflowResult = WORKFLOW_UNSUPPORTED_ENTITY
            return false
        }

        val parentId = validateWorkflowHierarchy(intent)
        if (lastWorkflowResult != WORKFLOW_ACCEPTED) return false
        if (
            intent.entityTypeId in setOf(ENTITY_STORY, ENTITY_TASK) &&
            activeStagedPlan(parentId)?.stages?.flatMap { it.nodes }?.any { planNodeStarted(it.workItemId) } == true
        ) return false
        return appendEntity(
            intent.entityTypeId,
            parentId,
            intent.title,
            intent.content,
            intent.boundWorkflowId,
            intent.conversationCommand,
        )
    }

    @Synchronized
    fun recordExternalVerificationBug(
        runId: Long,
        affectedModule: String,
        command: String,
        outputHash: String,
        summary: String,
    ): Int? {
        val run = workflowRuns.singleOrNull { it.runId == runId } ?: return null
        val workItem = entity(run.context.workItemId, ENTITY_TASK) ?: return null
        val story = entity(workItem.parentId, ENTITY_STORY) ?: return null
        val marker = "$EXTERNAL_VERIFICATION_BUG_MARKER$runId\naffectedModule=$affectedModule\ncommand=$command"
        entities.firstOrNull { it.type == ENTITY_BUG && it.parentId == story.id && it.content.startsWith(marker) }
            ?.let { return it.id }

        val ownsBatch = !batchActive
        if (ownsBatch) beginBatch()
        return try {
            val title = "External verification failure in $affectedModule"
            val content = "$marker\n\n${summary.take(4_000)}"
            if (!applyIntent(DocumentIntent(
                    actionTypeId = ACTION_CREATE,
                    entityTypeId = ENTITY_BUG,
                    boundWorkflowId = DEFAULT_DELIVERY_WORKFLOW_ID,
                    projectId = run.context.projectId,
                    epicId = story.parentId,
                    storyId = story.id,
                    title = title,
                    content = content,
                ))
            ) {
                if (ownsBatch) rollbackBatch()
                null
            } else {
                val bugId = lastCreatedId
                if (ownsBatch) commitBatch()
                bugId
            }
        } catch (_: Exception) {
            if (ownsBatch && batchActive) rollbackBatch()
            null
        }
    }

    @Synchronized
    fun createProjectGenesisFirstOutcome(
        projectId: Int,
        title: String,
        baseRevision: Int,
        baseHash: String?,
        confirmedProductIntent: String? = null,
    ): ProjectGenesisFirstOutcomeResult {
        fun result(status: ProjectGenesisFirstOutcomeStatus, outcomeId: Int? = null) =
            ProjectGenesisFirstOutcomeResult(status, outcomeId, snapshot(MESSAGE_READY))

        val normalizedTitle = title.trim()
        if (normalizedTitle.isEmpty() || normalizedTitle.length > MAX_PLAN_TEXT) {
            return result(ProjectGenesisFirstOutcomeStatus.INVALID_TITLE)
        }
        if (isProjectArchived(projectId) || entity(projectId, ENTITY_PROJECT) == null) {
            return result(ProjectGenesisFirstOutcomeStatus.PROJECT_NOT_FOUND)
        }
        val genesis = currentProjectGenesis(projectId)
        if (genesis?.phase !in setOf(null, GENESIS_CLASSIFICATION, GENESIS_EXPERIENCE, GENESIS_ARCHITECTURE)) {
            return result(ProjectGenesisFirstOutcomeStatus.WRONG_PHASE)
        }
        if ((genesis?.revision ?: 0) != baseRevision || genesis?.hash != baseHash) {
            return result(ProjectGenesisFirstOutcomeStatus.STALE_REVISION)
        }
        val productIntent = confirmedProductIntent?.trim()?.takeIf(String::isNotEmpty) ?: genesis?.productIntent.orEmpty()
        if (productIntent.isEmpty()) {
            return result(ProjectGenesisFirstOutcomeStatus.INVALID_INTENT)
        }
        val classification = genesis?.classification ?: if (repositoryBindings.views(setOf(projectId))[projectId] != null) {
            PROJECT_EXISTING_LOCAL
        } else {
            return result(ProjectGenesisFirstOutcomeStatus.WRONG_PHASE)
        }
        entities.singleOrNull { it.type == ENTITY_EPIC && it.parentId == projectId }?.let { existing ->
            return if (recordOutcomeForAdmission(projectId, genesis, classification, productIntent, existing.id)) {
                result(ProjectGenesisFirstOutcomeStatus.ALREADY_EXISTS, existing.id)
            } else {
                result(ProjectGenesisFirstOutcomeStatus.STORAGE_UNAVAILABLE, existing.id)
            }
        }

        beginBatch()
        return try {
            val accepted = applyIntent(DocumentIntent(
                ACTION_CREATE,
                ENTITY_EPIC,
                DEFAULT_DELIVERY_WORKFLOW_ID,
                projectId,
                0,
                0,
                normalizedTitle,
            ))
            if (!accepted) {
                rollbackBatch()
                result(ProjectGenesisFirstOutcomeStatus.WORKSPACE_REJECTED)
            } else {
                val outcomeId = lastCreatedId
                commitBatch()
                if (recordOutcomeForAdmission(projectId, genesis, classification, productIntent, outcomeId)) {
                    result(ProjectGenesisFirstOutcomeStatus.CREATED, outcomeId)
                } else {
                    result(ProjectGenesisFirstOutcomeStatus.STORAGE_UNAVAILABLE, outcomeId)
                }
            }
        } catch (_: Exception) {
            if (batchActive) rollbackBatch()
            result(ProjectGenesisFirstOutcomeStatus.STORAGE_UNAVAILABLE)
        }
    }

    private fun recordOutcomeForAdmission(
        projectId: Int,
        current: ProjectGenesisRevision?,
        classification: String,
        productIntent: String,
        outcomeId: Int,
    ): Boolean {
        val revision = newProjectGenesisRevision(
            projectId = projectId,
            phase = GENESIS_ADMISSION,
            classification = classification,
            productIntent = productIntent,
            experience = current?.experience ?: ExperienceContract(),
            firstEpicId = outcomeId,
            previous = current,
        )
        return appendProjectGenesisRevision(revision)
    }

    @Synchronized
    fun entityAt(index: Int): WorkspaceEntity = entities[index]

    @Synchronized
    fun entities(): List<WorkspaceEntity> = entities.toList()

    @Synchronized
    fun bindRepository(projectId: Int, path: String): RepositoryBindResult {
        if (isProjectArchived(projectId)) {
            repositoryMessage = "Archived projects cannot bind repositories."
            return RepositoryBindResult(RepositoryBindStatus.PROJECT_ARCHIVED, snapshot(MESSAGE_REPOSITORY_BINDING))
        }
        if (entity(projectId, ENTITY_PROJECT) == null) {
            repositoryMessage = "The selected project does not exist."
            return RepositoryBindResult(RepositoryBindStatus.PROJECT_NOT_FOUND, snapshot(MESSAGE_REPOSITORY_BINDING))
        }
        val status = try {
            repositoryBindings.bind(projectId, path)
            repositoryMessage = "Repository bound to the selected project."
            RepositoryBindStatus.BOUND
        } catch (_: IllegalArgumentException) {
            repositoryMessage = "Select an existing directory inside a Git repository."
            RepositoryBindStatus.INVALID_REPOSITORY
        } catch (_: Exception) {
            repositoryMessage = "The repository binding could not be saved."
            RepositoryBindStatus.STORAGE_UNAVAILABLE
        }
        if (status == RepositoryBindStatus.BOUND) tryAdvanceCircuitDispatches()
        return RepositoryBindResult(status, snapshot(MESSAGE_REPOSITORY_BINDING))
    }

    @Synchronized
    fun validateProjectGenesisSubmission(projectId: Int, submission: ProjectGenesisSubmission): ProjectGenesisStatus? =
        projectGenesisCandidate(projectId, submission).first.takeUnless { it == ProjectGenesisStatus.RECORDED }

    private fun projectGenesisCandidate(
        projectId: Int,
        submission: ProjectGenesisSubmission,
    ): Pair<ProjectGenesisStatus, ProjectGenesisRevision?> {
        val project = committedEntity(projectId, ENTITY_PROJECT)?.takeUnless { isProjectArchived(projectId) }
            ?: return ProjectGenesisStatus.PROJECT_NOT_FOUND to null
        val current = currentProjectGenesis(project.id)
        if (submission.baseRevision != (current?.revision ?: 0) || submission.baseHash != current?.hash) {
            return ProjectGenesisStatus.STALE_REVISION to null
        }
        val candidate = when (current?.phase ?: GENESIS_CLASSIFICATION) {
            GENESIS_CLASSIFICATION -> classifyProjectGenesis(project.id, submission)
            GENESIS_EXPERIENCE -> defineProjectExperience(project.id, requireNotNull(current), submission)
            GENESIS_ARCHITECTURE -> defineProjectArchitecture(project.id, requireNotNull(current), submission)
            GENESIS_BLUEPRINT -> defineRepositoryBlueprint(project.id, requireNotNull(current), submission)
            else -> null
        } ?: return ProjectGenesisStatus.INVALID_TRANSITION to null
        return ProjectGenesisStatus.RECORDED to candidate
    }

    @Synchronized
    fun advanceProjectGenesis(
        projectId: Int,
        submission: ProjectGenesisSubmission,
        conversationCommand: ConversationCommandReference? = null,
    ): ProjectGenesisResult {
        val (status, candidate) = projectGenesisCandidate(projectId, submission)
        if (candidate == null) return projectGenesisFailure(status)
        val next = candidate.copy(conversationCommand = conversationCommand, hash = "").let { unsigned ->
            unsigned.copy(hash = projectGenesisHash(unsigned))
        }
        if (!appendProjectGenesisRevision(next)) {
            return projectGenesisFailure(ProjectGenesisStatus.STORAGE_UNAVAILABLE)
        }
        return ProjectGenesisResult(ProjectGenesisStatus.RECORDED, snapshot(MESSAGE_READY))
    }

    @Synchronized
    fun admitProjectGenesis(
        projectId: Int,
        conversationCommand: ConversationCommandReference? = null,
        expectedHash: String? = null,
    ): ProjectGenesisResult {
        val project = committedEntity(projectId, ENTITY_PROJECT)?.takeUnless { isProjectArchived(projectId) }
            ?: return projectGenesisFailure(ProjectGenesisStatus.PROJECT_NOT_FOUND)
        val current = currentProjectGenesis(project.id)
            ?: return projectGenesisFailure(ProjectGenesisStatus.INVALID_TRANSITION)
        if (expectedHash != null && current.hash != expectedHash) {
            return projectGenesisFailure(ProjectGenesisStatus.STALE_REVISION)
        }
        if (current.classification == PROJECT_ORGANIZATION_GOVERNED) {
            return projectGenesisFailure(ProjectGenesisStatus.ORGANIZATION_POLICY_REQUIRED)
        }
        val firstEpicId = current.firstEpicId
        if (current.phase !in setOf(GENESIS_ADMISSION, GENESIS_BLUEPRINT) || firstEpicId == null) {
            return projectGenesisFailure(ProjectGenesisStatus.INVALID_TRANSITION)
        }
        if (committedEntity(firstEpicId, ENTITY_EPIC)?.parentId != project.id) {
            return projectGenesisFailure(ProjectGenesisStatus.INVALID_TRANSITION)
        }
        if (current.classification == PROJECT_EXISTING_LOCAL && repositoryBindings.views(setOf(project.id))[project.id] == null) {
            return projectGenesisFailure(ProjectGenesisStatus.INVALID_TRANSITION)
        }
        val admitted = newProjectGenesisRevision(
            projectId = project.id,
            phase = GENESIS_READY,
            classification = current.classification,
            productIntent = current.productIntent,
            experience = current.experience,
            components = current.components,
            decisions = current.decisions.map { it.copy(status = DESIGN_STATUS_ADMITTED) },
            firstEpicId = current.firstEpicId,
            blueprint = current.blueprint,
            admitted = true,
            previous = current,
            conversationCommand = conversationCommand,
        )
        if (!appendProjectGenesisRevision(admitted)) {
            return projectGenesisFailure(ProjectGenesisStatus.STORAGE_UNAVAILABLE)
        }
        tryAdvanceCircuitDispatches()
        return ProjectGenesisResult(ProjectGenesisStatus.ADMITTED, snapshot(MESSAGE_READY))
    }

    @Synchronized
    fun activateDesignGovernance(projectId: Int): DesignGovernanceResult {
        val project = committedEntity(projectId, ENTITY_PROJECT)
            ?: return designGovernanceFailure(DesignGovernanceStatus.WORK_ITEM_NOT_FOUND)
        if (governanceActivation(project.id) != null) {
            return designGovernanceFailure(DesignGovernanceStatus.GOVERNANCE_ALREADY_ACTIVE)
        }
        val activatedAt = java.time.Instant.now().toString()
        val activation = ProjectGovernanceActivation(
            activationId = nextGovernanceActivationId,
            projectId = project.id,
            activatedBy = COLLABORATOR_HUMAN,
            activatedAt = activatedAt,
            hash = stagedPlanHash("$nextGovernanceActivationId:${project.id}:$COLLABORATOR_HUMAN:$activatedAt"),
        )
        val event = DesignGovernanceEvent(nextDesignGovernanceEventId, activation = activation)
        if (!appendDesignGovernanceEvent(event)) {
            return designGovernanceFailure(DesignGovernanceStatus.STORAGE_UNAVAILABLE)
        }
        nextGovernanceActivationId++
        return DesignGovernanceResult(DesignGovernanceStatus.RECORDED, snapshot(MESSAGE_READY))
    }

    @Synchronized
    fun recordDesignCandidate(submission: DesignSubmission): DesignGovernanceResult =
        recordDesignCandidate(submission, null)

    @Synchronized
    fun recordCorrectiveDesignCandidate(
        submission: DesignSubmission,
        authorization: DesignCorrectionAuthorization,
    ): DesignGovernanceResult = recordDesignCandidate(submission, authorization)

    private fun recordDesignCandidate(
        submission: DesignSubmission,
        authorization: DesignCorrectionAuthorization?,
    ): DesignGovernanceResult {
        val workItem = committedEntity(submission.workItemId)
            ?: return designGovernanceFailure(DesignGovernanceStatus.WORK_ITEM_NOT_FOUND)
        if (workItem.type !in setOf(ENTITY_EPIC, ENTITY_STORY, ENTITY_TASK, ENTITY_BUG)) {
            return designGovernanceFailure(DesignGovernanceStatus.INVALID_SCOPE)
        }
        val project = projectFor(workItem)
            ?: return designGovernanceFailure(DesignGovernanceStatus.INVALID_SCOPE)
        if (governanceActivation(project.id) == null) {
            return designGovernanceFailure(DesignGovernanceStatus.INVALID_SCOPE)
        }
        if (workItem.type in setOf(ENTITY_TASK, ENTITY_BUG) && workflowRuns.any { it.context.workItemId == workItem.id }) {
            val authorized = authorization?.takeIf {
                it.requestId > 0 && it.correctionId > 0 && it.correctionHash.matches(SHA256) &&
                    it.design.designId > 0 && it.design.hash.matches(SHA256)
            }?.let { correction ->
                workflowRuns.any { run ->
                    run.runId == correction.runId && run.context.workItemId == workItem.id &&
                        run.context.acceptanceContract?.design == correction.design
                } && designRevisions().none { it.correctionRequestId == correction.requestId }
            } == true
            if (!authorized) return designGovernanceFailure(DesignGovernanceStatus.WORKFLOW_ALREADY_STARTED)
        }
        val normalized = normalizeDesignSubmission(submission)
            ?: return designGovernanceFailure(DesignGovernanceStatus.INVALID_DESIGN)
        val current = designRevisions().lastOrNull { it.workItemId == workItem.id }
        if (normalized.baseRevision != (current?.revision ?: 0) || normalized.baseHash != current?.hash) {
            return designGovernanceFailure(DesignGovernanceStatus.STALE_DESIGN)
        }
        val createdAt = java.time.Instant.now().toString()
        val revision = (current?.revision ?: 0) + 1
        val requirementLevel = requirementLevel(workItem.type)
        val hash = designRevisionHash(
            nextDesignId,
            revision,
            workItem,
            requirementLevel,
            normalized,
            COLLABORATOR_HUMAN,
            createdAt,
            authorization?.requestId,
        )
        val design = DesignRevision(
            designId = nextDesignId,
            revision = revision,
            workItemId = workItem.id,
            workItemType = workItem.type,
            requirementLevel = requirementLevel,
            content = normalized,
            actor = COLLABORATOR_HUMAN,
            createdAt = createdAt,
            correctionRequestId = authorization?.requestId,
            hash = hash,
        )
        val event = DesignGovernanceEvent(nextDesignGovernanceEventId, design = design)
        if (!appendDesignGovernanceEvent(event)) {
            return designGovernanceFailure(DesignGovernanceStatus.STORAGE_UNAVAILABLE)
        }
        nextDesignId++
        return DesignGovernanceResult(DesignGovernanceStatus.RECORDED, snapshot(MESSAGE_READY), design = design)
    }

    @Synchronized
    fun admitDesign(designId: Long): DesignGovernanceResult {
        val design = designRevisions().singleOrNull { it.designId == designId }
            ?: return designGovernanceFailure(DesignGovernanceStatus.DESIGN_NOT_FOUND)
        if (designDecisions().any { it.designId == designId }) {
            return designGovernanceFailure(DesignGovernanceStatus.ALREADY_DECIDED)
        }
        if (designRevisions().lastOrNull { it.workItemId == design.workItemId }?.designId != designId) {
            return designGovernanceFailure(DesignGovernanceStatus.STALE_DESIGN)
        }
        val workItem = requireNotNull(committedEntity(design.workItemId))
        val project = requireNotNull(projectFor(workItem))
        if (governanceActivation(project.id) == null) {
            return designGovernanceFailure(DesignGovernanceStatus.INVALID_SCOPE)
        }
        val parentDesigns = governingParentDesigns(workItem)
        val findings = inspectDesign(design, workItem, parentDesigns)
        val decidedAt = java.time.Instant.now().toString()
        val contract = if (findings.isEmpty()) compileAcceptanceContract(design, parentDesigns, decidedAt) else null
        val status = if (contract == null) DESIGN_STATUS_REJECTED else DESIGN_STATUS_ADMITTED
        val decisionHash = stagedPlanHash(
            "$nextDesignDecisionId:$designId:$status:$COLLABORATOR_HUMAN:$decidedAt:" +
                Json.encodeToString(findings) + ":" + Json.encodeToString(contract)
        )
        val decision = DesignAdmissionDecision(
            decisionId = nextDesignDecisionId,
            designId = designId,
            status = status,
            reviewer = COLLABORATOR_HUMAN,
            findings = findings,
            decidedAt = decidedAt,
            contract = contract,
            hash = decisionHash,
        )
        val event = DesignGovernanceEvent(nextDesignGovernanceEventId, decision = decision)
        if (!appendDesignGovernanceEvent(event)) {
            return designGovernanceFailure(DesignGovernanceStatus.STORAGE_UNAVAILABLE)
        }
        nextDesignDecisionId++
        if (contract != null) nextAcceptanceContractId++
        tryAdvanceCircuitDispatches()
        return DesignGovernanceResult(
            if (contract == null) DesignGovernanceStatus.REJECTED else DesignGovernanceStatus.ADMITTED,
            snapshot(MESSAGE_READY),
            design,
            decision,
        )
    }

    @Synchronized
    fun submitWorkDefinition(workItemId: Int, submission: WorkDefinitionSubmission): WorkDefinitionResult {
        val proposal = recordDefinitionProposal(
            workItemId,
            COLLABORATOR_HUMAN,
            DefinitionProposalContent(submission, emptyList(), emptyList()),
        )
        if (proposal.status != DefinitionCollaborationStatus.RECORDED || proposal.proposal == null) {
            return definitionFailureFromCollaboration(proposal)
        }
        return acceptDefinitionProposal(proposal.proposal.proposalId)
    }

    @Synchronized
    fun configureRepositoryCoordinateAdmission(admission: RepositoryCoordinateAdmission?) {
        repositoryCoordinateAdmission = admission
    }

    @Synchronized
    internal fun greenfieldDispatch(projectId: Int): CircuitDispatch? {
        if (!requireRepositoryCoordinateAdmission && repositoryCoordinateAdmission == null) return null
        val genesis = currentProjectGenesis(projectId)
            ?.takeIf { it.admitted && it.classification == PROJECT_GREENFIELD_LOCAL } ?: return null
        return circuitDispatches.singleOrNull { dispatch ->
            dispatch.state == CIRCUIT_DISPATCH_PENDING && dispatchRun(dispatch) == null &&
                dispatch.stageId == "implementation" && dispatch.nodeId == "first-slice" &&
                committedEntity(dispatch.scopeId, ENTITY_STORY)?.parentId == genesis.firstEpicId &&
                activeStagedPlan(dispatch.scopeId)?.let { it.planId == dispatch.planId && it.hash == dispatch.planHash } == true
        }
    }

    @Synchronized
    internal fun greenfieldPlanningContext(workItemId: Int, priorHash: String? = null): GreenfieldPlanningContext? {
        val basis = greenfieldScaffoldBasis(workItemId, priorHash) ?: return null
        if (greenfieldBuildReceipts != null && !basis.ready) return null
        return basis.context
    }

    @Synchronized
    internal fun greenfieldBuildBasis(workItemId: Int): GreenfieldBuildBasis? =
        if (greenfieldBuildReceipts == null) null else greenfieldScaffoldBasis(workItemId)

    internal fun verifiedGreenfieldBuildWorkspace(receipt: GreenfieldBuildReceipt): String? =
        (repositoryBindings as? FileRepositoryBindingStore)?.verifiedGreenfieldBuildWorkspace(receipt.commandId, receipt.candidateRevision)

    internal val requiresGreenfieldBuild: Boolean get() = greenfieldBuildReceipts != null

    internal fun rootInspectionBuild(projectId: Int, basis: GreenfieldDeliveryBasis): GreenfieldBuildReceipt? =
        greenfieldBuildReceipts?.load()?.lastOrNull {
            it.projectId == projectId && it.dispatchId == basis.dispatchId && it.genesisHash == basis.genesisHash
        }?.takeIf {
            it.candidateRevision == basis.repositoryRevision && it.hash == basis.buildReceiptHash && it.supportsRootInspection()
        }

    internal fun gradleInspection(buildHash: String) =
        (greenfieldBuildReceipts as? FileGreenfieldBuildReceiptStore)?.inspection(buildHash)

    @Synchronized
    internal fun admittedProductIntent(projectId: Int, basis: GreenfieldDeliveryBasis): String? =
        currentProjectGenesis(projectId)?.takeIf { it.admitted && it.hash == basis.genesisHash }?.productIntent

    internal fun inspectGradle(build: GreenfieldBuildReceipt, gateway: CodingWorkspaceGateway): GradleCapabilityReceipt {
        val store = requireNotNull(greenfieldBuildReceipts as? FileGreenfieldBuildReceiptStore)
        return probeGradle(build, gateway, store)
    }

    private fun probeGradle(
        build: GreenfieldBuildReceipt, gateway: CodingWorkspaceGateway, store: FileGreenfieldBuildReceiptStore,
        checks: List<com.orchard.backend.agent.JavaApiCheck> = emptyList(),
        omit: List<String> = emptyList(),
        reportControls: (List<com.orchard.backend.attention.CapabilityDecision>) -> Unit = {},
        reportChecks: (List<com.orchard.backend.attention.CapabilityDecision>) -> Unit = {},
    ): com.orchard.backend.agent.GradleCapabilityReceipt {
        val checkout = requireNotNull(verifiedGreenfieldBuildWorkspace(build)) { "The verified scaffold checkout is unavailable." }
        fun current(): Boolean {
            val head = repositoryBindings.resolveHead(build.projectId)
            return head?.clean == true && head.commitHash == build.candidateRevision &&
                verifiedGreenfieldBuildWorkspace(build) == checkout
        }
        require(current()) { "The promoted scaffold changed before inspection." }
        return if (checks.isNotEmpty()) gateway.inspectRootGradle(checkout, build, ::current, checks, reportChecks, omit, reportControls)
        else store.inspect(build.hash) { gateway.inspectRootGradle(checkout, build, ::current) }
    }

    internal fun dependencyTrials(receipt: com.orchard.backend.agent.GradleCapabilityReceipt?) =
        (greenfieldBuildReceipts as? FileGreenfieldBuildReceiptStore)?.trials(receipt).orEmpty()

    @Synchronized
    internal fun outcomeChallenges(projectId: Int, basis: GreenfieldDeliveryBasis): List<OutcomeChallenge> {
        val authority = completionAuthority ?: return emptyList()
        val runs = workflowRuns.filter { it.context.projectId == projectId }.mapTo(hashSetOf()) { it.runId }
        val evidence = workflowEvents.filter { it.runId in runs && it.evidence?.revision == basis.repositoryRevision }
        if (evidence.isEmpty()) return emptyList()
        return authority.dependencyChallenges(projectId, basis.genesisHash, basis.repositoryRevision, evidence)
    }

    internal fun challengeDependencies(
        context: GreenfieldPlanningContext,
        reasons: List<DependencyJustification>,
        gateway: CodingWorkspaceGateway,
    ): List<DependencyObservation> {
        val store = requireNotNull(greenfieldBuildReceipts as? FileGreenfieldBuildReceiptStore)
        val build = requireNotNull(rootInspectionBuild(context.genesis.projectId, context.basis))
        val receipt = requireNotNull(context.inspection)
        require(store.inspection(build.hash)?.hash == receipt.hash) { "Dependency inspection is stale." }
        return store.challenge(receipt, reasons) { batch ->
            var normal = emptyList<com.orchard.backend.attention.CapabilityDecision>()
            var controls = emptyList<com.orchard.backend.attention.CapabilityDecision>()
            val probe = probeGradle(build, gateway, store, batch.map { it.check }, batch.map { it.prerequisite },
                reportControls = { controls = it }, reportChecks = { normal = it })
            require(probe.observed == receipt.observed && probe.runtime == receipt.runtime) {
                "The resolved environment changed during the dependency challenge."
            }
            batch.mapIndexed { index, reason ->
                DependencyObservation(receipt.hash, probe.methodHash, reason.prerequisite, reason.check,
                    probe.outputHash, probe.observedAt, com.orchard.backend.attention.DependencyTrial(normal[index], controls[index]))
            }
        }
    }

    internal fun reconcilePlanning(
        link: CompileSuccessor, basis: String, execution: ModelExecutionObservation,
        checks: List<com.orchard.backend.agent.JavaApiCheck>, gateway: CodingWorkspaceGateway,
    ): PlanningReconciliation {
        val history = compilePlanningHistory(link)
        require(history.lastOrNull() == execution && execution.schemaValid)
        val context = requireNotNull(compileSuccessorContext(execution.workItemId, link))
        val build = requireNotNull(rootInspectionBuild(context.genesis.projectId, context.basis))
        require(context.discoveryBasis(history.dropLast(1)) == basis && context.reconciliation == null)
        require(checks.size in 1..3 && checks.all { it.validFor(link.affectedPaths) })
        val store = requireNotNull(greenfieldBuildReceipts as? FileGreenfieldBuildReceiptStore)
        store.reconcile(execution.executionId) {
            var outcomes = emptyList<com.orchard.backend.attention.CapabilityDecision>()
            val probe = probeGradle(build, gateway, store, checks) { outcomes = it }
            val selected = checks.getOrNull(outcomes.indexOf(com.orchard.backend.attention.CapabilityDecision.SUPPORTED))
            PlanningReconciliation(basis, execution.executionId, link.inspectionHash, selected?.owner ?: "UNRESOLVED",
                probe, checks, outcomes).evaluated(context)
        }
        return requireNotNull(store.reconciliation(execution.executionId))
    }

    private fun greenfieldScaffoldBasis(workItemId: Int, priorHash: String? = null): GreenfieldBuildBasis? {
        val project = committedEntity(workItemId)?.let(::projectFor) ?: return null
        if (project.id in projectArchives) return null
        val dispatch = greenfieldDispatch(project.id)?.takeIf { it.workItemId == workItemId } ?: return null
        val genesis = currentProjectGenesis(project.id) ?: return null
        val head = repositoryBindings.resolveHead(project.id)?.takeIf { it.clean && it.remote.isEmpty() } ?: return null
        val tracked = repositoryBindings.trackedPaths(head) ?: return null
        val receipts = greenfieldBuildReceipts?.load().orEmpty().filter {
            it.projectId == project.id && it.dispatchId == dispatch.dispatchId && it.genesisHash == genesis.hash
        }
        val verified = receipts.lastOrNull()?.takeIf { it.passed && it.candidateRevision == head.commitHash }
        if (verified == null && !isGreenfieldScaffold(project.id, genesis.blueprint ?: return null, head, tracked)) return null
        val definition = workDefinitions.lastOrNull {
            it.workItemId == workItemId && (priorHash == null || it.hash == priorHash)
        }?.takeIf { it.assessment.status == DEFINITION_READY && it.definition.greenfieldDelivery == null } ?: return null
        val inspection = verified?.let { gradleInspection(it.hash) }
        val basis = GreenfieldDeliveryBasis(dispatch.dispatchId, genesis.hash, definition.hash, head.commitHash, verified?.hash)
        return GreenfieldBuildBasis(GreenfieldPlanningContext(
            basis, definition.definition, genesis, head, tracked,
            inspection = inspection, trials = dependencyTrials(inspection),
            challenges = outcomeChallenges(project.id, basis),
        ), receipts)
    }

    private fun greenfieldPlanDiagnostic(
        workItemId: Int, definition: WorkDefinitionSubmission, persistedProposal: Boolean = false,
    ): String? {
        val plan = definition.greenfieldDelivery ?: return null
        val successor = plan.successor
        val context = (if (successor != null) compileSuccessorContext(workItemId, successor)
            else greenfieldPlanningContext(workItemId))
            ?: return "Initial file planning requires the pending first slice and its clean, bound scaffold."
        return context.diagnostic(plan, persistedProposal) ?: if (definition != context.definitionFor(plan.files)) {
            "The initial file plan may not change admitted behavior, checks, scope, or scaffold evidence."
        } else null
    }

    private fun CompileSuccessor.marker() = "compileSuccessor=$sourceRunId:$basisHash\n"

    internal fun compileSourceCurrent(runId: Long, reservation: DispatchWorkspaceReservation, failed: String): Boolean =
        (repositoryBindings as? FileRepositoryBindingStore)?.matchesFailedOrRestoredCheckout(reservation, failed, runId) == true

    @Synchronized
    internal fun compilePlanningHistory(link: CompileSuccessor): List<ModelExecutionObservation> {
        val items = entities.take(committedEntityCount).filter {
            it.type == ENTITY_BUG && it.content.startsWith("compileSuccessor=${link.sourceRunId}:")
        }.mapTo(hashSetOf()) { it.id }
        return modelExecutions().filter { it.workItemId in items }
    }

    @Synchronized
    internal fun reviewedSuccessor(runId: Long, planHash: String): CompileSuccessor? {
        val run = workflowRuns.singleOrNull { it.runId == runId } ?: return null
        if (runState(runId) != RUN_STATE_DONE || run.context.projectId in projectArchives) return null
        if (workflowRuns.any { it.context.projectId == run.context.projectId && it.runId > runId &&
                it.workDefinition?.definition?.greenfieldDelivery?.successor?.sourceRunId != runId }) return null
        val source = run.workDefinition ?: return null
        val delivery = source.definition.greenfieldDelivery?.takeIf { it.successor == null } ?: return null
        val view = runView(run)
        val objective = view.currentPurposeObjective(planHash)?.takeIf {
            it.action == DependencyAction.SIMPLIFY && !it.requirement.mandatory
        } ?: return null
        val revision = view.evidence.lastOrNull()?.revision ?: return null
        if (objective.requirement.claim.environment != revision ||
            view.purposeReviews.none { it.accepted && it.objective == objective && it.targetRevision == revision &&
                it.contractHash == run.context.purposeContractHash && it.pair != null } ||
            (repositoryBindings as? FileRepositoryBindingStore)?.checkoutMatches(
                run.context.workspaceReservation?.path ?: return null, revision) != true
        ) return null
        val capability = objective.requirement.claim.capability
        val consumers = delivery.files.filter { capability in it.compilePackages }
        if (consumers.isEmpty() || source.definition.requiresPackage(capability) ||
            admittedProductIntent(run.context.projectId, delivery.basis)?.contains(capability, true) != false ||
            consumers.any { file -> file.justifications.singleOrNull { it.prerequisite == capability } == null } ||
            source.definition.capabilityCriteria(consumers) != objective.requirement.criterionIndexes) return null
        val build = rootInspectionBuild(run.context.projectId, delivery.basis) ?: return null
        val inspection = gradleInspection(build.hash) ?: return null
        return CompileSuccessor(runId, planHash, source.hash, emptyList(), inspection.hash, null, consumers.map { it.path }, objective)
    }

    @Synchronized
    internal fun compileSuccessorContext(workItemId: Int, link: CompileSuccessor): GreenfieldPlanningContext? {
        val run = workflowRuns.singleOrNull { it.runId == link.sourceRunId } ?: return null
        val item = committedEntity(workItemId, ENTITY_BUG) ?: return null
        if (!item.content.startsWith(link.marker()) || item.parentId != run.context.storyId ||
            run.context.projectId in projectArchives
        ) return null
        val source = run.workDefinition?.takeIf { it.hash == link.sourceDefinitionHash }?.definition ?: return null
        val delivery = source.greenfieldDelivery?.takeIf { it.successor == null } ?: return null
        val revisionObjective = link.revisionObjective
        val reproduction = if (revisionObjective != null) {
            if (reviewedSuccessor(run.runId, link.sourcePlanHash) != link) return null
            "Run ${run.runId} met the reviewed criteria without ${revisionObjective.requirement.claim.capability}."
        } else {
            if (runState(run.runId) != RUN_STATE_EVIDENCE_BLOCKED) return null
            val checks = eventsFor(run.runId).mapNotNull { it.evidence }.filter { it.kind == "BUILD" }.takeLast(2)
            if (checks.size != 2 || checks.map { it.evidenceId } != link.failedChecks || checks.any { it.passed }) return null
            val retained = run.context.workspaceReservation ?: return null
            if (eventsFor(run.runId).lastOrNull()?.evidence != checks.last() ||
                !compileSourceCurrent(run.runId, retained, checks.last().revision)
            ) return null
            "Build checks ${link.failedChecks} on run ${run.runId} failed to resolve ${link.missingPackage}."
        }
        val genesis = currentProjectGenesis(run.context.projectId)?.takeIf { it.admitted && it.hash == delivery.basis.genesisHash }
            ?: return null
        val build = rootInspectionBuild(run.context.projectId, delivery.basis) ?: return null
        val inspection = gradleInspection(build.hash)?.takeIf { it.hash == link.inspectionHash } ?: return null
        val head = repositoryBindings.resolveHead(run.context.projectId)?.takeIf {
            it.clean && it.remote.isEmpty() && it.commitHash == delivery.basis.repositoryRevision
        } ?: return null
        return GreenfieldPlanningContext(delivery.basis, source.copy(
            reproduction = source.reproduction.ifBlank { reproduction },
            regressionCriterion = source.regressionCriterion.ifBlank { source.requiredBehavior },
        ), genesis, head, repositoryBindings.trackedPaths(head) ?: return null, inspection, link,
            modelExecutions(workItemId).firstNotNullOfOrNull {
                (greenfieldBuildReceipts as? FileGreenfieldBuildReceiptStore)?.reconciliation(it.executionId)
            }, trials = dependencyTrials(inspection), challenges = outcomeChallenges(run.context.projectId, delivery.basis))
    }

    @Synchronized
    internal fun prepareCompileSuccessor(link: CompileSuccessor): Int? {
        val run = workflowRuns.singleOrNull { it.runId == link.sourceRunId } ?: return null
        val item = committedEntity(run.context.workItemId, ENTITY_TASK) ?: return null
        val story = committedEntity(item.parentId, ENTITY_STORY) ?: return null
        if (collaborationEvents.any { it.proposal?.content?.successorOfRunId == run.runId }) return null
        val id = successorItem(run, item, story, ENTITY_BUG, link.marker()) ?: return null
        val context = compileSuccessorContext(id, link) ?: return null
        val history = compilePlanningHistory(link)
        if (link.revisionObjective != null) return id.takeIf { history.isEmpty() }
        return id.takeIf { context.correctionBasis(history)?.workItemId == id ||
            (context.reconciliation == null && context.discoveryBasis(history) != null && history.all { it.workItemId == id }) }
    }

    private fun successorItem(
        run: WorkflowRun, workItem: WorkspaceEntity, story: WorkspaceEntity, type: Int, marker: String,
    ): Int? {
        entities.take(committedEntityCount).firstOrNull {
            it.parentId == story.id && it.type == type && it.content.startsWith(marker)
        }?.let { return it.id }
        if (batchActive) return null
        beginBatch()
        try {
            if (!applyIntent(DocumentIntent(
                    actionTypeId = ACTION_CREATE, entityTypeId = type, boundWorkflowId = workItem.workflowId,
                    projectId = run.context.projectId, epicId = story.parentId, storyId = story.id,
                    title = workItem.title, content = marker + workItem.content,
                ))) return null
            val id = lastCreatedId
            commitBatch()
            return id
        } finally {
            if (batchActive) rollbackBatch()
        }
    }

    @Synchronized
    fun prepareCoordinateSuccessor(runId: Long): DefinitionCollaborationResult {
        val run = workflowRuns.singleOrNull { it.runId == runId }
            ?: return collaborationFailure(DefinitionCollaborationStatus.WORK_ITEM_NOT_FOUND, "The source run does not exist.")
        val previous = collaborationEvents.mapNotNull { it.proposal }.lastOrNull { it.content.successorOfRunId == runId }
        if (previous != null && (coordinateRepairBasisCurrent(previous) ||
            workDefinitions.any { it.sourceProposal?.proposalId == previous.proposalId } ||
            workflowRuns.any { it.context.workItemId == previous.workItemId }
        )) return DefinitionCollaborationResult(DefinitionCollaborationStatus.RECORDED, snapshot(MESSAGE_DEFINITION_COLLABORATION), previous)
        val source = run.workDefinition?.definition
            ?: return collaborationFailure(DefinitionCollaborationStatus.INVALID_RECORD, "The source run has no pinned work definition.")
        val head = runCatching { repositoryBindings.resolveHead(run.context.projectId) }.getOrNull()
            ?: return collaborationFailure(DefinitionCollaborationStatus.INVALID_RECORD, "The bound repository is unavailable.")
        if (!head.clean) return collaborationFailure(DefinitionCollaborationStatus.INVALID_RECORD, "Commit repository changes before preparing a coordinate successor.")
        val repair = repositoryCoordinateAdmission?.repair(run.context.projectId, head.path, head.commitHash, source)
            ?: return collaborationFailure(
            DefinitionCollaborationStatus.INVALID_RECORD,
            "Exact coordinate discovery is unavailable; do not retry broad analysis.",
        )
        val diagnostic = repair.diagnostic
        val repairedDefinition = if (diagnostic == null) repair.definition else repair.definition.copy(
            unresolvedQuestions = (repair.definition.unresolvedQuestions + "Resolve repository scope: ${diagnostic.take(2_000)}").distinct(),
        )
        val workItem = requireNotNull(committedEntity(run.context.workItemId))
        val story = requireNotNull(committedEntity(workItem.parentId, ENTITY_STORY))
        val frozenPlan = activeStagedPlan(story.id)?.stages?.flatMap { it.nodes }?.any { planNodeStarted(it.workItemId) } == true
        val successorType = if (workItem.type == ENTITY_TASK && frozenPlan) ENTITY_BUG else workItem.type
        val marker = "coordinateSuccessorOfRunId=$runId\n"
        val successorId = try {
            successorItem(run, workItem, story, successorType, marker)
        } catch (_: IOException) {
            return collaborationFailure(DefinitionCollaborationStatus.STORAGE_UNAVAILABLE, "The successor work item could not be saved.")
        } ?: return collaborationFailure(DefinitionCollaborationStatus.INVALID_RECORD, "The successor work item could not be admitted.")
        return recordDefinitionProposal(
            successorId,
            COLLABORATOR_HUMAN,
            DefinitionProposalContent(
                definition = if (successorType == ENTITY_BUG && workItem.type == ENTITY_TASK) repairedDefinition.copy(
                    reproduction = repairedDefinition.reproduction.ifBlank { "Attempt coordinate recovery of blocked workflow run $runId against its pinned work definition." },
                    regressionCriterion = repairedDefinition.regressionCriterion.ifBlank { repairedDefinition.requiredBehavior },
                ) else repairedDefinition,
                observations = listOf("Attempted coordinate recovery from run $runId at repository revision ${head.commitHash} using repair capability $REPOSITORY_COORDINATE_REPAIR_VERSION; the source run remains immutable."),
                coordinateRepairEvidence = repair.evidence,
                coordinateRepairDiagnostic = diagnostic,
                successorOfRunId = runId,
                coordinateRepairRevision = head.commitHash,
                coordinateRepairVersion = REPOSITORY_COORDINATE_REPAIR_VERSION,
            ),
        )
    }

    @Synchronized
    fun coordinateRepairBasisCurrent(proposal: DefinitionProposal): Boolean {
        val project = committedEntity(proposal.workItemId)?.let(::projectFor) ?: return false
        val head = runCatching { repositoryBindings.resolveHead(project.id) }.getOrNull() ?: return false
        return proposal.content.coordinateRepairVersion == REPOSITORY_COORDINATE_REPAIR_VERSION &&
            proposal.content.coordinateRepairRevision == head.commitHash
    }

    private fun persistWorkDefinition(
        workItemId: Int,
        submission: WorkDefinitionSubmission,
        sourceProposal: DefinitionProposalReference?,
    ): WorkDefinitionResult {
        val workItem = committedEntity(workItemId)
            ?: return definitionFailure(WorkDefinitionStatus.WORK_ITEM_NOT_FOUND, "The selected work item does not exist.")
        if (workItem.type != ENTITY_TASK && workItem.type != ENTITY_BUG) return definitionFailure(
            WorkDefinitionStatus.UNSUPPORTED_ENTITY,
            "Only tasks and bugs have a work-definition workflow.",
        )
        if (workflowRuns.any { it.context.workItemId == workItemId }) return definitionFailure(
            WorkDefinitionStatus.WORKFLOW_ALREADY_STARTED,
            "The work definition cannot change after delivery has started.",
        )
        val definition = normalizeDefinition(submission)
        greenfieldPlanDiagnostic(workItemId, definition, persistedProposal = sourceProposal != null)?.let { diagnostic ->
            return definitionFailure(WorkDefinitionStatus.INVALID_DEFINITION, diagnostic)
        }
        if (!validDefinitionSize(definition)) return definitionFailure(
            WorkDefinitionStatus.INVALID_DEFINITION,
            "The work definition exceeds the supported size or contains an empty entry.",
        )
        val workflow = DefaultSystemWorkflow.resolve(workItem.type)
        check(
            WorkflowStepEngine.canStart(workflow.stepDefinitions.single(), setOf(FACT_WORK_ITEM_EXISTS))
        ) { "The work-definition step start condition is inconsistent with workspace admission" }
        val assessment = DefaultSystemWorkflow.assess(workItem.type, definition)
        val manifest = newWorkDefinitionManifest(
            definitionId = nextDefinitionId,
            revision = workDefinitions.count { it.workItemId == workItemId } + 1,
            workItemId = workItemId,
            workflow = workflow,
            definition = definition,
            assessment = assessment,
            sourceProposal = sourceProposal,
        )
        try {
            definitionStore.append(manifest)
        } catch (_: Exception) {
            return definitionFailure(
                WorkDefinitionStatus.STORAGE_UNAVAILABLE,
                "The work definition could not be saved.",
            )
        }
        workDefinitions += manifest
        nextDefinitionId++
        tryAdvanceCircuitDispatches()
        workflowMessage = when (assessment.status) {
            DEFINITION_READY -> "The work definition is ready for delivery admission."
            DEFINITION_NEEDS_CLARIFICATION -> "The work definition has unresolved questions."
            DEFINITION_NEEDS_SPLIT -> "The requested outcomes should be split into separate work items."
            else -> "The work definition needs more observable facts before delivery can start."
        }
        return WorkDefinitionResult(WorkDefinitionStatus.RECORDED, snapshot(MESSAGE_WORK_DEFINITION))
    }

    @Synchronized
    fun definitionStepContext(workItemId: Int): DefinitionStepContext? {
        val workItem = committedEntity(workItemId) ?: return null
        if (workItem.type != ENTITY_TASK && workItem.type != ENTITY_BUG) return null
        val story = committedEntity(workItem.parentId, ENTITY_STORY) ?: return null
        val epic = committedEntity(story.parentId, ENTITY_EPIC) ?: return null
        val project = committedEntity(epic.parentId, ENTITY_PROJECT) ?: return null
        return DefinitionStepContext(
            workItemId = workItem.id,
            workItemType = workItem.type,
            projectTitle = project.title,
            epicTitle = epic.title,
            storyTitle = story.title,
            title = workItem.title,
            content = workItem.content,
            systemWorkflow = DefaultSystemWorkflow.resolve(workItem.type),
            currentDefinition = workDefinitions.lastOrNull { it.workItemId == workItemId },
            proposals = definitionProposalViews().filter { it.proposal.workItemId == workItemId },
            feedback = collaborationEvents.mapNotNull { it.feedback }
                .filter { feedback ->
                    collaborationEvents.mapNotNull { it.proposal }
                        .any { it.workItemId == workItemId && it.proposalId == feedback.proposalId }
                }
        )
    }

    @Synchronized
    fun recordDefinitionProposal(
        workItemId: Int,
        actor: String,
        content: DefinitionProposalContent,
        provenance: DefinitionExecutionProvenance? = null,
        parentProposalId: Long? = null,
        conversationCommand: ConversationCommandReference? = null,
    ): DefinitionCollaborationResult {
        val workItem = committedEntity(workItemId)
            ?: return collaborationFailure(DefinitionCollaborationStatus.WORK_ITEM_NOT_FOUND, "The work item does not exist.")
        if (workItem.type != ENTITY_TASK && workItem.type != ENTITY_BUG) return collaborationFailure(
            DefinitionCollaborationStatus.WORK_ITEM_NOT_FOUND,
            "Only tasks and bugs support definition collaboration.",
        )
        if (workflowRuns.any { it.context.workItemId == workItemId }) return collaborationFailure(
            DefinitionCollaborationStatus.WORKFLOW_ALREADY_STARTED,
            "Definition collaboration is closed after delivery starts.",
        )
        val originalDefinition = normalizeDefinition(content.definition)
        val successor = originalDefinition.greenfieldDelivery?.successor
        if (workItem.content.startsWith("compileSuccessor=") && (successor == null ||
            content.successorOfRunId != successor.sourceRunId || actor != COLLABORATOR_LOCAL_LLM)
        ) return collaborationFailure(DefinitionCollaborationStatus.INVALID_RECORD, "The compile correction requires its linked planner proposal.")
        if (originalDefinition.greenfieldDelivery != null && actor != COLLABORATOR_LOCAL_LLM) return collaborationFailure(
            DefinitionCollaborationStatus.INVALID_RECORD, "Admit the exact model-generated initial file plan without edits.",
        )
        greenfieldPlanDiagnostic(workItemId, originalDefinition)?.let { diagnostic ->
            return collaborationFailure(DefinitionCollaborationStatus.INVALID_RECORD, diagnostic)
        }
        val project = projectFor(workItem)
        val head = project?.let { runCatching { repositoryBindings.resolveHead(it.id) }.getOrNull() }
        val repair = if (head != null && repositoryCoordinateAdmission != null && validDefinitionSize(originalDefinition)) {
            repositoryCoordinateAdmission?.repair(requireNotNull(project).id, head.path, head.commitHash, originalDefinition)
        } else null
        val definition = repair?.definition ?: originalDefinition
        if (originalDefinition.greenfieldDelivery != null && repair?.evidence == null) return collaborationFailure(
            DefinitionCollaborationStatus.INVALID_RECORD,
            repair?.diagnostic ?: "The initial file plan has no pinned scaffold evidence.",
        )
        if (
            actor !in setOf(COLLABORATOR_HUMAN, COLLABORATOR_LOCAL_LLM) ||
            (actor == COLLABORATOR_LOCAL_LLM && provenance == null) ||
            !validDefinitionSize(definition) ||
            content.observations.size > MAX_DEFINITION_ENTRIES ||
            content.assumptions.size > MAX_DEFINITION_ENTRIES ||
            (content.observations + content.assumptions).any { it.isBlank() || it.length > MAX_DEFINITION_TEXT }
        ) return collaborationFailure(
            DefinitionCollaborationStatus.INVALID_RECORD,
            "The definition proposal is invalid.",
        )
        if (actor == COLLABORATOR_LOCAL_LLM) {
            val execution = provenance?.executionId?.let { executionId ->
                modelExperienceEvents.mapNotNull { it.execution }.singleOrNull { it.executionId == executionId }
            }
            if (execution == null || !provenanceMatchesExecution(workItemId, requireNotNull(provenance), execution)) {
                return collaborationFailure(
                    DefinitionCollaborationStatus.INVALID_RECORD,
                    "The local model proposal does not reference its exact execution evidence.",
                )
            }
        }
        val proposals = collaborationEvents.mapNotNull { it.proposal }.filter { it.workItemId == workItemId }
        val action = if (proposals.isEmpty()) ACTION_PROPOSE else ACTION_REVISE
        if (!WorkflowStepEngine.canPerform(DefaultSystemWorkflow.resolve(workItem.type).stepDefinitions.single(), actor, action)) {
            return collaborationFailure(
                DefinitionCollaborationStatus.INVALID_RECORD,
                "$actor is not authorized to $action this definition.",
            )
        }
        val proposal = newDefinitionProposal(
            proposalId = nextCollaborationEventId,
            workItemId = workItemId,
            revision = proposals.size + 1,
            parentProposalId = parentProposalId ?: proposals.lastOrNull()?.proposalId,
            actor = actor,
            content = content.copy(
                definition = definition,
                observations = content.observations.map(String::trim),
                assumptions = content.assumptions.map(String::trim),
                coordinateRepairEvidence = repair?.evidence ?: content.coordinateRepairEvidence,
                coordinateRepairDiagnostic = if (repair != null) repair.diagnostic else content.coordinateRepairDiagnostic,
            ),
            provenance = provenance,
            conversationCommand = conversationCommand,
        )
        val event = DefinitionCollaborationEvent(nextCollaborationEventId, proposal = proposal)
        if (!appendCollaborationEvent(event)) return collaborationFailure(
            DefinitionCollaborationStatus.STORAGE_UNAVAILABLE,
            "The definition proposal could not be saved.",
        )
        workflowMessage = "Recorded ${if (actor == COLLABORATOR_HUMAN) "a human" else "a local LLM"} definition proposal."
        return DefinitionCollaborationResult(
            DefinitionCollaborationStatus.RECORDED,
            snapshot(MESSAGE_DEFINITION_COLLABORATION),
            proposal,
        )
    }

    @Synchronized
    fun recordDefinitionFeedback(proposalId: Long, content: String): DefinitionCollaborationResult {
        val proposal = collaborationEvents.mapNotNull { it.proposal }.firstOrNull { it.proposalId == proposalId }
            ?: return collaborationFailure(DefinitionCollaborationStatus.PROPOSAL_NOT_FOUND, "The proposal does not exist.")
        if (workflowRuns.any { it.context.workItemId == proposal.workItemId }) return collaborationFailure(
            DefinitionCollaborationStatus.WORKFLOW_ALREADY_STARTED,
            "Definition collaboration is closed after delivery starts.",
        )
        val workItem = requireNotNull(committedEntity(proposal.workItemId))
        if (!WorkflowStepEngine.canPerform(
                DefaultSystemWorkflow.resolve(workItem.type).stepDefinitions.single(),
                COLLABORATOR_HUMAN,
                ACTION_FEEDBACK,
            )
        ) return collaborationFailure(DefinitionCollaborationStatus.INVALID_RECORD, "Human feedback is not authorized.")
        val normalized = content.trim()
        if (normalized.isEmpty() || normalized.length > MAX_DEFINITION_TEXT) return collaborationFailure(
            DefinitionCollaborationStatus.INVALID_RECORD,
            "Feedback must contain bounded text.",
        )
        val event = DefinitionCollaborationEvent(
            eventId = nextCollaborationEventId,
            feedback = DefinitionFeedback(nextCollaborationEventId, proposalId, COLLABORATOR_HUMAN, normalized),
        )
        if (!appendCollaborationEvent(event)) return collaborationFailure(
            DefinitionCollaborationStatus.STORAGE_UNAVAILABLE,
            "The feedback could not be saved.",
        )
        workflowMessage = "Recorded human feedback for proposal revision ${proposal.revision}."
        return DefinitionCollaborationResult(
            DefinitionCollaborationStatus.RECORDED,
            snapshot(MESSAGE_DEFINITION_COLLABORATION),
            proposal,
        )
    }

    @Synchronized
    fun acceptDefinitionProposal(
        proposalId: Long,
        editedDefinition: WorkDefinitionSubmission? = null,
        expectedProposalHash: String? = null,
    ): WorkDefinitionResult {
        val proposal = collaborationEvents.mapNotNull { it.proposal }.firstOrNull { it.proposalId == proposalId }
            ?: return definitionFailure(WorkDefinitionStatus.WORK_ITEM_NOT_FOUND, "The proposal does not exist.")
        if ((expectedProposalHash != null || proposal.content.definition.greenfieldDelivery != null) &&
            proposal.hash != expectedProposalHash
        ) return definitionFailure(WorkDefinitionStatus.INVALID_DEFINITION, "The exact work-definition proposal hash is required.")
        val workItem = committedEntity(proposal.workItemId)
            ?: return definitionFailure(WorkDefinitionStatus.WORK_ITEM_NOT_FOUND, "The proposal work item does not exist.")
        if (!WorkflowStepEngine.canPerform(
                DefaultSystemWorkflow.resolve(workItem.type).stepDefinitions.single(),
                COLLABORATOR_HUMAN,
                ACTION_ACCEPT,
            )
        ) return definitionFailure(WorkDefinitionStatus.INVALID_DEFINITION, "Human acceptance is not authorized.")
        var acceptedProposal = proposal
        val normalizedEdit = editedDefinition?.let(::normalizeDefinition)
        val humanRevisionFields = normalizedEdit?.let { definitionRevisionFields(proposal.content.definition, it) } ?: 0
        if (normalizedEdit != null && normalizedEdit != proposal.content.definition) {
            val revised = recordDefinitionProposal(
                proposal.workItemId,
                COLLABORATOR_HUMAN,
            proposal.content.copy(definition = normalizedEdit),
                parentProposalId = proposal.proposalId,
            )
            if (revised.status != DefinitionCollaborationStatus.RECORDED || revised.proposal == null) {
                return definitionFailureFromCollaboration(revised)
            }
            acceptedProposal = revised.proposal
        }
        val result = persistWorkDefinition(
            acceptedProposal.workItemId,
            acceptedProposal.content.definition,
            DefinitionProposalReference(acceptedProposal.proposalId, acceptedProposal.hash),
        )
        if (result.status == WorkDefinitionStatus.RECORDED) return result.copy(snapshot = snapshot(MESSAGE_WORK_DEFINITION))
        return result
    }

    @Synchronized
    fun recordModelExecution(draft: ModelExecutionObservationDraft): ModelExecutionObservation? {
        val observation = ModelExecutionObservation(
            executionId = nextModelExperienceEventId,
            profile = draft.profile,
            binding = draft.binding,
            workflowStepId = draft.workflowStepId,
            workItemId = draft.workItemId,
            envelopeHash = draft.envelopeHash,
            promptHash = draft.promptHash,
            attentionFrameHash = draft.attentionFrameHash,
            outputHash = draft.outputHash,
            inputTokens = draft.inputTokens,
            outputTokens = draft.outputTokens,
            latencyMillis = draft.latencyMillis,
            schemaValid = draft.schemaValid,
            resourceAdmission = draft.resourceAdmission,
            inputAccounting = draft.inputAccounting,
            qualityReport = draft.qualityReport,
            compileRejection = draft.compileRejection,
            prerequisites = draft.prerequisites,
            dependencyObjective = draft.dependencyObjective,
            dependencyTransition = draft.dependencyTransition,
        )
        val event = ModelExperienceEvent(nextModelExperienceEventId, execution = observation)
        return if (appendModelExperienceEvent(event)) observation else null
    }

    @Synchronized
    fun modelProfiles(): List<ModelCapabilityProfile> =
        modelCapabilityProfiles(modelExperienceEvents, authoritativeModelSatisfaction())

    @Synchronized
    fun modelExecutions(workItemId: Int? = null): List<ModelExecutionObservation> =
        modelExperienceEvents.mapNotNull { it.execution }
            .filter { workItemId == null || it.workItemId == workItemId }

    @Synchronized
    fun circuitSynthesisContext(scopeId: Int): CircuitSynthesisContext? {
        val scope = committedEntity(scopeId)
            ?.takeIf { it.type in setOf(ENTITY_EPIC, ENTITY_STORY) }
            ?: return null
        val active = activeStagedPlan(scope.id)
        return CircuitSynthesisContext(
            scopeId = scope.id,
            scopeType = scope.type,
            scopeTitle = scope.title,
            scopeContent = scope.content,
            members = directPlanChildren(scope).map { member ->
                CircuitSynthesisMember(
                    workItemId = member.id,
                    workItemType = member.type,
                    title = member.title,
                    content = member.content,
                    definition = workDefinitions.lastOrNull { it.workItemId == member.id },
                    artifactEvidenceKinds = if (member.type in setOf(ENTITY_TASK, ENTITY_BUG)) {
                        DefaultDeliveryWorkflow.resolve(
                            member.type,
                            workDefinitions.lastOrNull { it.workItemId == member.id },
                        ).evidenceContract.requirements.map { it.kind }
                    } else {
                        emptyList()
                    },
                )
            },
            activePlan = active,
            planLocked = active?.stages?.flatMap { it.nodes }?.any { planNodeStarted(it.workItemId) } == true,
            stageWorkflows = StageExecutionWorkflowRegistry.all(),
        )
    }

    @Synchronized
    fun recordCircuitProposal(
        content: CircuitProposalContent,
        provenance: CircuitExecutionProvenance,
        expectedContext: CircuitSynthesisContext? = null,
        conversationCommand: ConversationCommandReference? = null,
    ): CircuitProposalResult {
        val submission = content.plan
        val scope = committedEntity(submission.scopeId)
            ?: return circuitProposalFailure(CircuitProposalStatus.SCOPE_NOT_FOUND)
        if (scope.type !in setOf(ENTITY_EPIC, ENTITY_STORY)) {
            return circuitProposalFailure(CircuitProposalStatus.INVALID_SCOPE)
        }
        if (expectedContext != null && circuitSynthesisContext(scope.id) != expectedContext) {
            return circuitProposalFailure(CircuitProposalStatus.STALE_CONTEXT)
        }
        val current = activeStagedPlan(scope.id)
        if (current?.stages?.flatMap { it.nodes }?.any { planNodeStarted(it.workItemId) } == true) {
            return circuitProposalFailure(CircuitProposalStatus.PLAN_LOCKED)
        }
        if (
            submission.baseRevision != (current?.revision ?: 0) ||
            submission.baseHash != current?.hash ||
            submission.sourceProposal != null
        ) return circuitProposalFailure(CircuitProposalStatus.STALE_CONTEXT)
        val stages = normalizedPlanStages(submission)
            ?: return circuitProposalFailure(CircuitProposalStatus.INVALID_PROPOSAL)
        if (
            stages.flatMap { it.nodes }.mapTo(linkedSetOf()) { it.workItemId } !=
            directPlanChildren(scope).mapTo(linkedSetOf()) { it.id }
        ) return circuitProposalFailure(CircuitProposalStatus.INVALID_PROPOSAL)
        val normalizedContent = content.copy(
            plan = submission.copy(
                title = submission.title.trim(),
                stages = stages.map(::stageSubmission),
            ),
            observations = content.observations.map(String::trim),
            assumptions = content.assumptions.map(String::trim),
        )
        val proposal = newCircuitProposal(
            proposalId = nextCircuitProposalId,
            scopeId = scope.id,
            revision = circuitProposals.count { it.scopeId == scope.id } + 1,
            content = normalizedContent,
            provenance = provenance,
            conversationCommand = conversationCommand,
        )
        return try {
            circuitProposalStore.append(proposal)
            circuitProposals += proposal
            nextCircuitProposalId++
            CircuitProposalResult(CircuitProposalStatus.RECORDED, snapshot(MESSAGE_STAGED_DELIVERY_PLAN), proposal)
        } catch (_: Exception) {
            circuitProposalFailure(CircuitProposalStatus.STORAGE_UNAVAILABLE)
        }
    }

    @Synchronized
    fun acceptCircuitProposal(proposalId: Long): StagedPlanResult {
        val proposal = circuitProposals.singleOrNull { it.proposalId == proposalId }
            ?: return stagedPlanFailure(StagedPlanStatus.PROPOSAL_NOT_FOUND, "The circuit proposal does not exist.")
        return acceptStagedPlan(
            proposal.content.plan.copy(
                sourceProposal = CircuitProposalReference(proposal.proposalId, proposal.hash),
            )
        )
    }

    @Synchronized
    fun acceptStagedPlan(submission: StagedDeliveryPlanSubmission): StagedPlanResult {
        val scope = committedEntity(submission.scopeId)
            ?: return stagedPlanFailure(StagedPlanStatus.SCOPE_NOT_FOUND, "The staged-plan scope does not exist.")
        if (scope.type !in setOf(ENTITY_EPIC, ENTITY_STORY)) {
            return stagedPlanFailure(StagedPlanStatus.INVALID_SCOPE, "Only Epics and Stories can own staged plans.")
        }
        val current = stagedPlans.lastOrNull { it.scopeId == scope.id }
        if (current != null && current.stages.flatMap { it.nodes }.any { planNodeStarted(it.workItemId) }) {
            return stagedPlanFailure(StagedPlanStatus.PLAN_LOCKED, "The staged plan is pinned because one of its nodes has started.")
        }
        if (
            submission.baseRevision != (current?.revision ?: 0) ||
            submission.baseHash != current?.hash
        ) return stagedPlanFailure(
            StagedPlanStatus.STALE_PLAN,
            "The staged plan changed after this edit began. Reload the active circuit before revising it.",
        )
        val sourceProposal = submission.sourceProposal?.let { reference ->
            circuitProposals.singleOrNull {
                it.proposalId == reference.proposalId && it.hash == reference.proposalHash &&
                    it.scopeId == submission.scopeId &&
                    it.content.plan.baseRevision == submission.baseRevision &&
                    it.content.plan.baseHash == submission.baseHash
            } ?: return stagedPlanFailure(StagedPlanStatus.INVALID_PLAN, "The circuit proposal provenance is invalid.")
        }
        val stages = normalizedPlanStages(submission) ?: return stagedPlanFailure(
            StagedPlanStatus.INVALID_PLAN,
            "The staged plan hierarchy, dependencies, artifacts, or workflows are invalid.",
        )
        val expectedChildren = directPlanChildren(scope).mapTo(linkedSetOf()) { it.id }
        if (stages.flatMap { it.nodes }.mapTo(linkedSetOf()) { it.workItemId } != expectedChildren) {
            return stagedPlanFailure(
                StagedPlanStatus.INVALID_PLAN,
                "The staged plan must contain every current direct child exactly once.",
            )
        }
        val acceptedProposalUnchanged = sourceProposal?.let { proposal ->
            proposal.content.plan.title.trim() == submission.title.trim() &&
                normalizedPlanStages(proposal.content.plan) == stages
        } == true
        val revision = stagedPlans.count { it.scopeId == scope.id } + 1
        val acceptedAt = java.time.Instant.now().toString()
        val hashSource = Json.encodeToString(
            StagedPlanHashSource(
                nextStagedPlanId,
                revision,
                scope.id,
                scope.type,
                submission.title.trim(),
                stages,
                COLLABORATOR_HUMAN,
                acceptedAt,
                submission.sourceProposal,
                acceptedProposalUnchanged,
            )
        )
        val plan = StagedDeliveryPlan(
            planId = nextStagedPlanId,
            revision = revision,
            scopeId = scope.id,
            scopeType = scope.type,
            title = submission.title.trim(),
            stages = stages,
            acceptedAt = acceptedAt,
            hash = stagedPlanHash(hashSource),
            sourceProposal = submission.sourceProposal,
            acceptedProposalUnchanged = acceptedProposalUnchanged,
        )
        try {
            stagedPlanStore.append(plan)
        } catch (_: Exception) {
            return stagedPlanFailure(StagedPlanStatus.STORAGE_UNAVAILABLE, "The staged delivery circuit could not be saved.")
        }
        stagedPlans += plan
        nextStagedPlanId++
        tryAdvanceCircuitDispatches()
        stagedPlanMessage = "The staged delivery circuit was accepted and is now authoritative."
        return StagedPlanResult(StagedPlanStatus.ACCEPTED, snapshot(MESSAGE_STAGED_DELIVERY_PLAN))
    }

    @Synchronized
    fun startWorkflow(
        workItemId: Int,
        conversationCommand: ConversationCommandReference? = null,
    ): WorkflowStartResult {
        if (committedEntity(workItemId)?.let(::projectFor)?.id in projectArchives) {
            return workflowFailure(WorkflowStartStatus.PROJECT_ARCHIVED, "Archived projects cannot start delivery.")
        }
        reconcileCircuitDispatches()
        val latest = circuitDispatches.lastOrNull { dispatch ->
            dispatch.workItemId == workItemId &&
                activeStagedPlan(dispatch.scopeId)?.planId == dispatch.planId
        }
        if (latest?.let(::dispatchRun)?.let { runState(it.runId) == RUN_STATE_CANCELLED } == true) {
            val plan = requireNotNull(activeStagedPlan(latest.scopeId))
            val stage = requireNotNull(plan.stages.singleOrNull { it.stageId == latest.stageId })
            val node = requireNotNull(stage.nodes.singleOrNull { it.nodeId == latest.nodeId })
            try {
                appendCircuitDispatch(plan, stage, node)
            } catch (_: Exception) {
                return workflowFailure(
                    WorkflowStartStatus.STORAGE_UNAVAILABLE,
                    "The replacement circuit dispatch could not be saved.",
                )
            }
        }
        val pending = circuitDispatches.lastOrNull { dispatch ->
            dispatch.workItemId == workItemId && dispatchRun(dispatch) == null &&
                activeStagedPlan(dispatch.scopeId)?.planId == dispatch.planId
        }
        val definition = workDefinitions.lastOrNull { it.workItemId == workItemId }
        val proposal = definition?.sourceProposal?.let { reference ->
            collaborationEvents.mapNotNull { it.proposal }.singleOrNull {
                it.proposalId == reference.proposalId && it.hash == reference.proposalHash
            }
        }
        val original = proposal?.content?.successorOfRunId?.let { sourceRunId -> workflowRuns.singleOrNull { it.runId == sourceRunId } }
        val coordinateCorrection = committedEntity(workItemId)?.let { workItem ->
            workItem.type == ENTITY_BUG && original?.context?.storyId == workItem.parentId &&
                original.context.workItemId != workItemId && proposal.workItemId == workItemId &&
                proposal.content.coordinateRepairEvidence?.status == RepositoryCoordinateAdmissionStatus.READY
        } == true
        return startWorkflow(workItemId, pending?.dispatchId, conversationCommand, allowIsolatedCorrection = coordinateCorrection)
    }

    @Synchronized
    fun startExternalVerificationCorrection(workItemId: Int): WorkflowStartResult {
        val bug = committedEntity(workItemId)
        if (bug == null || bug.type != ENTITY_BUG || !bug.content.startsWith(EXTERNAL_VERIFICATION_BUG_MARKER)) {
            return workflowFailure(
                WorkflowStartStatus.UNSUPPORTED_ENTITY,
                "Only recorded external-verification bugs can start an isolated correction workflow.",
            )
        }
        return startWorkflow(
            workItemId = workItemId,
            circuitDispatchId = null,
            allowIsolatedCorrection = true,
        )
    }

    private fun startWorkflow(
        workItemId: Int,
        circuitDispatchId: Long?,
        conversationCommand: ConversationCommandReference? = null,
        allowIsolatedCorrection: Boolean = false,
    ): WorkflowStartResult {
        val workItem = committedEntity(workItemId)
        if (workItem == null) return workflowFailure(
            WorkflowStartStatus.WORK_ITEM_NOT_FOUND,
            "The selected work item does not exist.",
        )
        if (workItem.let(::projectFor)?.id in projectArchives) {
            return workflowFailure(WorkflowStartStatus.PROJECT_ARCHIVED, "Archived projects cannot start delivery.")
        }
        if (workItem.type != ENTITY_TASK && workItem.type != ENTITY_BUG) return workflowFailure(
            WorkflowStartStatus.UNSUPPORTED_ENTITY,
            "Only tasks and bugs can start an execution workflow.",
        )
        if (workflowRuns.lastOrNull { it.context.workItemId == workItemId }?.let { runState(it.runId) != RUN_STATE_CANCELLED } == true) return workflowFailure(
            WorkflowStartStatus.ALREADY_STARTED,
            "This work item already has an active workflow run.",
        )
        if (!allowIsolatedCorrection) {
            stagedPlanBlockReason(workItem)?.let { reason ->
                return workflowFailure(WorkflowStartStatus.STAGED_PLAN_BLOCKED, reason)
            }
        }
        val workDefinition = workDefinitions.lastOrNull { it.workItemId == workItemId }
        if (workDefinition?.assessment?.status != DEFINITION_READY ||
            DefaultSystemWorkflow.assess(workItem.type, workDefinition.definition).status != DEFINITION_READY
        ) return workflowFailure(
            WorkflowStartStatus.WORK_DEFINITION_NOT_READY,
            "Complete the system work-definition workflow before starting delivery.",
        )
        val source = workDefinition.sourceProposal
        val acceptedProposal = source?.let { reference ->
            collaborationEvents.mapNotNull { it.proposal }.singleOrNull {
                it.proposalId == reference.proposalId && it.hash == reference.proposalHash
            }
        }
        if (acceptedProposal?.workItemId != workItemId) return workflowFailure(
            WorkflowStartStatus.WORK_DEFINITION_NOT_READY,
            "Accept a source-pinned definition proposal before starting delivery.",
        )

        val story = committedEntity(workItem.parentId, ENTITY_STORY)
            ?: return workflowFailure(WorkflowStartStatus.WORK_ITEM_NOT_FOUND, "The work item hierarchy is incomplete.")
        val epic = committedEntity(story.parentId, ENTITY_EPIC)
            ?: return workflowFailure(WorkflowStartStatus.WORK_ITEM_NOT_FOUND, "The work item hierarchy is incomplete.")
        val project = committedEntity(epic.parentId, ENTITY_PROJECT)
            ?: return workflowFailure(WorkflowStartStatus.WORK_ITEM_NOT_FOUND, "The work item hierarchy is incomplete.")
        if (enforceProjectGenesis && currentProjectGenesis(project.id)?.takeIf { it.phase == GENESIS_READY && it.admitted } == null) {
            return workflowFailure(
                WorkflowStartStatus.PROJECT_GENESIS_NOT_ADMITTED,
                "Complete and admit the guided product genesis before starting implementation.",
            )
        }
        val acceptanceContract = if (governanceActivation(project.id) == null) null else {
            currentAcceptanceContract(workItem) ?: return workflowFailure(
                WorkflowStartStatus.DESIGN_NOT_ADMITTED,
                "Admit a current implementation design whose contract references the active parent designs.",
            )
        }
        val head = runCatching { repositoryBindings.resolveHead(project.id) }.getOrNull()
            ?: return workflowFailure(
                WorkflowStartStatus.REPOSITORY_UNAVAILABLE,
                "Bind an available repository with at least one commit before starting work.",
            )
        if (!head.clean) return workflowFailure(
            WorkflowStartStatus.REPOSITORY_DIRTY,
            "Commit or discard existing repository changes before pinning workflow context.",
        )
        val firstDispatch = greenfieldDispatch(project.id)?.takeIf { it.workItemId == workItemId }
        val initialPlan = workDefinition.definition.greenfieldDelivery
        if (requiresGreenfieldBuild && firstDispatch == null && currentProjectGenesis(project.id)?.classification == PROJECT_GREENFIELD_LOCAL &&
            workflowRuns.none { it.context.projectId == project.id }
        ) {
            return workflowFailure(WorkflowStartStatus.WORK_DEFINITION_NOT_READY,
                "Start a new greenfield project's first delivery through the build-prepared setup workflow.")
        }
        val successor = initialPlan?.successor
        if (successor != null) {
            val originalDesign = workflowRuns.singleOrNull { it.runId == successor.sourceRunId }
                ?.context?.acceptanceContract?.design
            val preserved = designRevisions().singleOrNull { it.hash == originalDesign?.hash }?.content
                ?.copy(workItemId = workItemId, baseHash = null, baseRevision = 0)
            if (originalDesign != null && (preserved == null || latestAdmittedDesign(workItemId)?.content != preserved)) {
                return workflowFailure(WorkflowStartStatus.DESIGN_NOT_ADMITTED, "The successor must preserve the original design and acceptance criteria.")
            }
            if (!allowIsolatedCorrection || circuitDispatchId != null ||
                acceptedProposal.content.successorOfRunId != successor.sourceRunId
            ) return workflowFailure(WorkflowStartStatus.WORK_DEFINITION_NOT_READY, "A compile successor requires isolated correction authority.")
            greenfieldPlanDiagnostic(workItemId, workDefinition.definition, persistedProposal = true)?.let {
                return workflowFailure(WorkflowStartStatus.WORK_DEFINITION_NOT_READY, it)
            }
        } else if (firstDispatch != null || initialPlan != null) {
            if (requiresGreenfieldBuild && greenfieldScaffoldBasis(workItemId, initialPlan?.basis?.definitionHash)?.ready != true) {
                return workflowFailure(WorkflowStartStatus.WORK_DEFINITION_NOT_READY,
                    "Greenfield application coding requires a successful BUILD receipt for its exact scaffold revision.")
            }
            if (initialPlan == null) return workflowFailure(
                WorkflowStartStatus.WORK_DEFINITION_NOT_READY,
                "The pending greenfield first slice requires an admitted initial file plan.",
            )
            val initialContext = greenfieldPlanningContext(workItemId, initialPlan.basis.definitionHash)
            val diagnostic = when {
                firstDispatch?.dispatchId != circuitDispatchId -> "The initial file plan requires its exact staged dispatch."
                initialContext == null -> "The admitted initial file plan no longer matches the bound scaffold."
                else -> initialContext.diagnostic(initialPlan, persistedProposal = true)
            }
            if (diagnostic != null) return workflowFailure(WorkflowStartStatus.WORK_DEFINITION_NOT_READY, diagnostic)
        }
        val coordinateAdmission = repositoryCoordinateAdmission?.assess(
            project.id,
            head.path,
            head.commitHash,
            workDefinition.definition.repositoryCoordinates,
        )
        if (coordinateAdmission == null && requireRepositoryCoordinateAdmission) return workflowFailure(
            WorkflowStartStatus.COORDINATE_ADMISSION_BLOCKED,
            "Repository coordinate admission is not available.",
        )
        if (coordinateAdmission != null && coordinateAdmission.status != RepositoryCoordinateAdmissionStatus.READY) {
            return workflowFailure(
                WorkflowStartStatus.COORDINATE_ADMISSION_BLOCKED,
                coordinateAdmission.diagnostic ?: "Repository coordinates are not admitted for the pinned revision.",
            )
        }
        val dispatch = circuitDispatchId?.let { id -> circuitDispatches.singleOrNull { it.dispatchId == id } }
        if (circuitDispatchId != null && dispatch == null) return workflowFailure(
            WorkflowStartStatus.STORAGE_UNAVAILABLE,
            "The circuit dispatch authority is unavailable.",
        )
        val (executionRepository, workspaceReservation) = try {
            if (dispatch == null && !allowIsolatedCorrection) head to null
            else if (dispatch == null) {
                repositoryBindings.reserveWorkspace(project.id, Long.MAX_VALUE - workItem.id, head, integrationOwner = false)
            } else {
                repositoryBindings.reserveWorkspace(project.id, dispatch.dispatchId, head, dispatch.integrationOwner)
            }
        } catch (_: Exception) {
            return workflowFailure(
                WorkflowStartStatus.REPOSITORY_UNAVAILABLE,
                "The isolated dispatch workspace could not be reserved.",
            )
        }
        val workflow = DefaultDeliveryWorkflow.resolve(workItem.type, workDefinition, acceptanceContract)
        val deliveryStep = workflow.stepDefinitions.single()
        check(
            WorkflowStepEngine.canStart(
                deliveryStep,
                setOf(FACT_WORK_DEFINITION_READY, FACT_REPOSITORY_AVAILABLE, FACT_REPOSITORY_CLEAN),
            )
        ) { "The delivery step start condition is inconsistent with workflow admission" }
        val recalls = try {
            workflowMemory.recallEpisodes(
                EpisodeQuery(project.id, workItem.type, workflow.id, workItem.title, workItem.content)
            )
        } catch (_: Exception) {
            return workflowFailure(
                WorkflowStartStatus.STORAGE_UNAVAILABLE,
                "Past work could not be recalled, so no workflow run was started.",
            )
        }
        val purposeContract = if (initialPlan != null && completionAuthority != null) {
            val genesis = currentProjectGenesis(project.id)?.takeIf {
                it.admitted && it.hash == initialPlan.basis.genesisHash
            } ?: return workflowFailure(WorkflowStartStatus.WORK_DEFINITION_NOT_READY, "Project purpose changed.")
            try {
                completionAuthority.ensureDeliveryContract(genesis, workDefinition, acceptanceContract)
            } catch (error: IOException) {
                return workflowFailure(WorkflowStartStatus.STORAGE_UNAVAILABLE,
                    "The purpose contract could not be recorded: ${error.message}")
            }
        } else null
        val unsignedManifest = ContextManifest(
            projectId = project.id,
            epicId = epic.id,
            storyId = story.id,
            workItemId = workItem.id,
            workItemType = workItem.type,
            title = workItem.title,
            content = workItem.content,
            workflowId = workflow.id,
            workflowVersion = workflow.version,
            repository = executionRepository,
            recalledEpisodes = recalls,
            hash = "",
            circuitDispatchId = circuitDispatchId,
            workspaceReservation = workspaceReservation,
            acceptanceContract = acceptanceContract,
            repositoryCoordinateAdmission = coordinateAdmission,
            purposeContractHash = purposeContract?.hash,
        )
        check(
            WorkflowStepEngine.hasRequiredContext(
                deliveryStep,
                setOf(
                    CONTEXT_TICKET,
                    CONTEXT_SYSTEM_POLICY,
                    CONTEXT_WORK_DEFINITION,
                    CONTEXT_REPOSITORY_REVISION,
                    CONTEXT_EPISODIC_MEMORY,
                ),
            )
        ) { "The delivery context does not satisfy its step contract" }
        val run = WorkflowRun(
            runId = nextRunId,
            createdAt = java.time.Instant.now().toString(),
            state = RUN_STATE_CONTEXT_READY,
            context = unsignedManifest.copy(hash = manifestHash(unsignedManifest)),
            workflow = workflow,
            workDefinition = workDefinition,
            conversationCommand = conversationCommand,
        )
        try {
            workflowMemory.appendRun(run)
        } catch (_: Exception) {
            return workflowFailure(
                WorkflowStartStatus.STORAGE_UNAVAILABLE,
                "The workflow context could not be saved. No run was started.",
            )
        }
        workflowRuns += run
        nextRunId++
        workflowMessage = buildString {
            append("Context recalled and ${workflow.id} resolved at ${head.commitHash.take(8)}.")
            if (recalls.isNotEmpty()) append(" Recalled ${recalls.size} related work episode${if (recalls.size == 1) "" else "s"}.")
        }
        return WorkflowStartResult(WorkflowStartStatus.CREATED, snapshot(MESSAGE_WORKFLOW_START))
    }

    @Synchronized
    fun recordAttempt(runId: Long, submission: AttemptSubmission): WorkflowMutationResult {
        val run = workflowRuns.firstOrNull { it.runId == runId }
            ?: return workflowMutationFailure(WorkflowMutationStatus.RUN_NOT_FOUND, "The workflow run does not exist.")
        if (runState(runId) in TERMINAL_RUN_STATES) return workflowMutationFailure(
            WorkflowMutationStatus.RUN_CLOSED,
            "The workflow run is already closed.",
        )
        if (
            submission.description.isBlank() || submission.description.length > MAX_ATTEMPT_TEXT ||
            submission.outcome.isBlank() || submission.outcome.length > MAX_ATTEMPT_TEXT ||
            !submission.diagnosticHash.matches(SHA256)
        ) return workflowMutationFailure(WorkflowMutationStatus.INVALID_RECORD, "The attempt record is invalid.")

        val now = java.time.Instant.now().toString()
        val event = WorkflowEvent(
            eventId = nextEventId,
            runId = run.runId,
            attempt = AttemptRecord(
                attemptId = nextEventId,
                description = submission.description.trim(),
                outcome = submission.outcome.trim(),
                diagnosticHash = submission.diagnosticHash.lowercase(),
                successful = submission.successful,
                recordedAt = now,
            ),
        )
        if (!appendWorkflowEvent(event)) return workflowMutationFailure(
            WorkflowMutationStatus.STORAGE_UNAVAILABLE,
            "The attempt could not be saved.",
        )
        workflowMessage = "Recorded ${if (submission.successful) "a successful" else "a failed"} approach for this run."
        return WorkflowMutationResult(WorkflowMutationStatus.RECORDED, snapshot(MESSAGE_WORKFLOW_EVENT))
    }

    fun submitEvidence(runId: Long, submission: EvidenceSubmission): WorkflowMutationResult =
        submitEvidence(runId, submission, workerVerification = false)

    internal fun submitWorkerVerification(
        runId: Long, submission: EvidenceSubmission, plan: RepositoryExecutionPlan? = null,
    ): WorkflowMutationResult = submitEvidence(runId, submission, workerVerification = true, plan = plan)

    @Synchronized
    private fun submitEvidence(
        runId: Long, submission: EvidenceSubmission, workerVerification: Boolean, plan: RepositoryExecutionPlan? = null,
    ): WorkflowMutationResult {
        val run = workflowRuns.firstOrNull { it.runId == runId }
            ?: return workflowMutationFailure(WorkflowMutationStatus.RUN_NOT_FOUND, "The workflow run does not exist.")
        val currentState = runState(runId)
        if (currentState in TERMINAL_RUN_STATES) return workflowMutationFailure(
            WorkflowMutationStatus.RUN_CLOSED,
            "The workflow run is already closed.",
        )
        val kind = submission.kind.trim().uppercase()
        val step = deliveryStep(run)
        val requirement = step.evidenceContract.requirements.firstOrNull { it.kind == kind }
            ?: return workflowMutationFailure(
                WorkflowMutationStatus.INVALID_RECORD,
                "Evidence kind $kind is not required by this workflow.",
            )
        if (requirement.gate == CRITERION_HUMAN) return workflowMutationFailure(
            WorkflowMutationStatus.INVALID_RECORD,
            "Criterion ${requirement.criterionId} requires an explicit human approval record.",
        )
        val admittedVerification = requirement.verification?.takeIf(String::isNotBlank) ?: run.workDefinition?.definition
            ?.takeIf { kind == "ACCEPTANCE" }
            ?.acceptanceCriteria
            ?.map { it.verification }
            ?.let(::admittedAcceptanceVerifications)
            ?.lastOrNull()
        if (requirement.gate == CRITERION_AUTOMATED && submission.command.trim() != admittedVerification) return workflowMutationFailure(
            WorkflowMutationStatus.INVALID_RECORD,
            "Criterion ${requirement.criterionId} requires its admitted verification command.",
        )
        if (
            !submission.revision.matches(GIT_HASH) || !submission.outputHash.matches(SHA256) ||
            submission.summary.isBlank() || submission.summary.length > MAX_EVIDENCE_SUMMARY ||
            submission.producer.isBlank() || submission.producer.length > MAX_PRODUCER_LENGTH ||
            submission.command.length > MAX_COMMAND_LENGTH ||
            (kind != "SOURCE_DIFF" && submission.command.isBlank())
        ) return workflowMutationFailure(WorkflowMutationStatus.INVALID_RECORD, "The evidence record is invalid.")

        val revision = runCatching {
            repositoryBindings.validateRevision(
                run.context.projectId,
                run.context.repository.commitHash,
                submission.revision,
            )
        }.getOrNull() ?: return workflowMutationFailure(
            WorkflowMutationStatus.REVISION_INVALID,
            "The evidence revision is not a descendant of the pinned repository context.",
        )
        val passed = if (kind == "SOURCE_DIFF") revision.changedFromBase else submission.exitCode == 0
        val now = java.time.Instant.now().toString()
        val evidence = EvidenceRecord(
            evidenceId = nextEventId,
            kind = requirement.kind,
            revision = revision.commitHash,
            command = if (kind == "SOURCE_DIFF") {
                "git diff --quiet ${run.context.repository.commitHash} ${revision.commitHash}"
            } else {
                submission.command.trim()
            },
            exitCode = submission.exitCode,
            outputHash = if (kind == "SOURCE_DIFF") revision.diffHash ?: submission.outputHash.lowercase()
                else submission.outputHash.lowercase(),
            summary = submission.summary.trim(),
            producer = submission.producer.trim(),
            passed = passed,
            recordedAt = now,
            canonicalOutput = kind == "SOURCE_DIFF" && revision.diffHash != null,
        )
        val satisfaction = gateSatisfaction(run, revision.commitHash, pendingEvidence = evidence)
        val completed = satisfaction.satisfiedCount == step.evidenceContract.requirements.size
        val signalName = when {
            completed -> SIGNAL_COMPLETED
            passed -> SIGNAL_EVIDENCE_ACCEPTED
            else -> SIGNAL_EVIDENCE_REJECTED
        }
        val signal = WorkflowStepEngine.resolveSignal(step, signalName)
        val decision = TransitionDecision(
            decisionId = nextEventId,
            fromState = currentState,
            toState = signal.target,
            accepted = signal.accepted,
            reason = when (signalName) {
                SIGNAL_COMPLETED -> "All ${satisfaction.satisfiedCount} evidence gates passed for revision ${revision.commitHash}."
                SIGNAL_EVIDENCE_ACCEPTED -> "${requirement.kind} evidence passed deterministic validation."
                else -> "${requirement.kind} evidence failed deterministic validation."
            },
            evidenceIds = if (completed) satisfaction.evidence.map { it.evidenceId }.sorted() else listOf(evidence.evidenceId),
            decidedAt = now,
            signal = signal.signal,
            judgmentIds = if (completed) satisfaction.judgments.map { it.judgmentId }.sorted() else emptyList(),
        )
        val episode = if (completed) {
            completionEpisode(run, revision.commitHash, satisfaction.evidence, satisfaction.judgments, now)
        } else null
        val definition = run.workDefinition?.definition
        val basis = definition?.greenfieldDelivery?.basis
        val observations = if (workerVerification && basis != null && completionAuthority != null) {
            require(plan == null || (plan.runId == runId && plan.projectId == run.context.projectId)) {
                "The verification plan does not belong to the current run."
            }
            val intent = admittedProductIntent(run.context.projectId, basis)
            if (intent == null) emptyList() else completionAuthority.observe(
                run.context.projectId, basis.genesisHash, runId, evidence, eventsFor(runId), plan?.hash,
                run.context.purposeContractHash,
            ) { trigger, before, after -> definition.observationTransition(trigger, intent, plan, before, after) }
        } else emptyList()
        val event = WorkflowEvent(nextEventId, runId, evidence, decision = decision, producedEpisode = episode,
            purposeObservations = observations)
        if (!appendWorkflowEvent(event)) return workflowMutationFailure(
            WorkflowMutationStatus.STORAGE_UNAVAILABLE,
            "The evidence and transition decision could not be saved.",
        )
        workflowMessage = when {
            completed -> "All evidence gates passed. The work item is done and its work episode is available for future recall."
            passed -> "${requirement.kind} evidence passed. ${step.evidenceContract.requirements.size - satisfaction.satisfiedCount} gate${if (step.evidenceContract.requirements.size - satisfaction.satisfiedCount == 1) "" else "s"} remain."
            else -> "${requirement.kind} evidence failed. The workflow remains blocked until passing evidence is submitted."
        }
        if (completed) {
            tryAdvanceCircuitDispatches()
        }
        return WorkflowMutationResult(WorkflowMutationStatus.RECORDED, snapshot(MESSAGE_WORKFLOW_EVENT))
    }

    @Synchronized
    fun reviewPurpose(
        runId: Long, review: PurposeReview, plan: RepositoryExecutionPlan?,
    ): WorkflowMutationResult {
        val run = workflowRuns.singleOrNull { it.runId == runId }
            ?: return workflowMutationFailure(WorkflowMutationStatus.RUN_NOT_FOUND, "The workflow run does not exist.")
        val definition = run.workDefinition?.definition
        val basis = definition?.greenfieldDelivery?.basis
        val intent = basis?.let { admittedProductIntent(run.context.projectId, it) }
        val records = eventsFor(runId).filter { event ->
            event.evidence?.revision == review.revision && event.purposeObservations.any { it.planHash == plan?.hash }
        }
        val latest = records.flatMap { it.purposeObservations }.lastOrNull {
            it.contractHash == review.contractHash && it.claimId == review.claimId
        }
        if (completionAuthority == null || definition == null || intent == null || latest == null ||
            review.authority.isBlank() || review.authority.length > MAX_PRODUCER_LENGTH ||
            review.revision != eventsFor(runId).lastOrNull { it.evidence != null }?.evidence?.revision ||
            plan?.runId?.let { it != runId } == true || latest.planHash != plan?.hash
        ) return workflowMutationFailure(WorkflowMutationStatus.INVALID_RECORD,
            "Purpose review requires current project, plan, revision and observed claim authority.")
        try {
            completionAuthority.review(runId, review, records) { trigger, before, after ->
                definition.observationTransition(trigger, intent, plan, before, after)
            }
        } catch (error: IllegalArgumentException) {
            return workflowMutationFailure(WorkflowMutationStatus.INVALID_RECORD, error.message.orEmpty())
        } catch (error: IOException) {
            return workflowMutationFailure(WorkflowMutationStatus.STORAGE_UNAVAILABLE,
                "Could not record the purpose review: ${error.message}")
        }
        workflowMessage = "Purpose review recorded. Workflow gates and execution authority are unchanged."
        return WorkflowMutationResult(WorkflowMutationStatus.RECORDED, snapshot(MESSAGE_WORKFLOW_EVENT))
    }

    @Synchronized
    fun recordCriterionJudgment(
        runId: Long,
        submission: CriterionJudgmentSubmission,
    ): WorkflowMutationResult {
        val run = workflowRuns.firstOrNull { it.runId == runId }
            ?: return workflowMutationFailure(WorkflowMutationStatus.RUN_NOT_FOUND, "The workflow run does not exist.")
        val currentState = runState(runId)
        if (currentState in TERMINAL_RUN_STATES) return workflowMutationFailure(
            WorkflowMutationStatus.RUN_CLOSED,
            "The workflow run is already closed.",
        )
        val criterionId = submission.criterionId.trim().uppercase()
        val requirement = deliveryStep(run).evidenceContract.requirements.singleOrNull {
            it.criterionId == criterionId
        } ?: return workflowMutationFailure(
            WorkflowMutationStatus.INVALID_RECORD,
            "Criterion $criterionId is not required by this workflow.",
        )
        if (requirement.gate != CRITERION_HUMAN) return workflowMutationFailure(
            WorkflowMutationStatus.INVALID_RECORD,
            "Criterion $criterionId is not a human judgment gate.",
        )
        val contract = run.context.acceptanceContract
            ?: return workflowMutationFailure(WorkflowMutationStatus.INVALID_RECORD, "The run has no acceptance contract.")
        if (
            !submission.revision.matches(GIT_HASH) ||
            submission.approver.isBlank() || submission.approver.length > MAX_PRODUCER_LENGTH ||
            submission.rationale.isBlank() || submission.rationale.length > MAX_EVIDENCE_SUMMARY
        ) return workflowMutationFailure(WorkflowMutationStatus.INVALID_RECORD, "The criterion judgment is invalid.")
        val revision = runCatching {
            repositoryBindings.validateRevision(
                run.context.projectId,
                run.context.repository.commitHash,
                submission.revision,
            )
        }.getOrNull() ?: return workflowMutationFailure(
            WorkflowMutationStatus.REVISION_INVALID,
            "The judgment revision is not a descendant of the pinned repository context.",
        )
        val now = java.time.Instant.now().toString()
        val judgment = CriterionJudgment(
            judgmentId = nextEventId,
            criterionId = criterionId,
            requirementId = requireNotNull(requirement.requirementId),
            revision = revision.commitHash,
            contractHash = contract.hash,
            approver = submission.approver.trim(),
            rationale = submission.rationale.trim(),
            approved = submission.approved,
            recordedAt = now,
        )
        val satisfaction = gateSatisfaction(run, revision.commitHash, pendingJudgment = judgment)
        val completed = satisfaction.satisfiedCount == deliveryStep(run).evidenceContract.requirements.size
        val signalName = when {
            completed -> SIGNAL_COMPLETED
            judgment.approved -> SIGNAL_EVIDENCE_ACCEPTED
            else -> SIGNAL_EVIDENCE_REJECTED
        }
        val signal = WorkflowStepEngine.resolveSignal(deliveryStep(run), signalName)
        val decision = TransitionDecision(
            decisionId = nextEventId,
            fromState = currentState,
            toState = signal.target,
            accepted = signal.accepted,
            reason = when (signalName) {
                SIGNAL_COMPLETED -> "All ${satisfaction.satisfiedCount} evidence and judgment gates passed for revision ${revision.commitHash}."
                SIGNAL_EVIDENCE_ACCEPTED -> "Human criterion $criterionId was approved by ${judgment.approver}."
                else -> "Human criterion $criterionId was rejected by ${judgment.approver}."
            },
            evidenceIds = if (completed) satisfaction.evidence.map { it.evidenceId }.sorted() else emptyList(),
            decidedAt = now,
            signal = signal.signal,
            judgmentIds = if (completed) {
                satisfaction.judgments.map { it.judgmentId }.sorted()
            } else listOf(judgment.judgmentId),
        )
        val episode = if (completed) {
            completionEpisode(run, revision.commitHash, satisfaction.evidence, satisfaction.judgments, now)
        } else null
        val event = WorkflowEvent(
            nextEventId,
            runId,
            decision = decision,
            producedEpisode = episode,
            judgment = judgment,
        )
        if (!appendWorkflowEvent(event)) return workflowMutationFailure(
            WorkflowMutationStatus.STORAGE_UNAVAILABLE,
            "The judgment and transition decision could not be saved.",
        )
        workflowMessage = when {
            completed -> "All evidence and judgment gates passed. The work item is done."
            judgment.approved -> "Human criterion $criterionId was approved."
            else -> "Human criterion $criterionId was rejected and the workflow remains blocked."
        }
        if (completed) tryAdvanceCircuitDispatches()
        return WorkflowMutationResult(WorkflowMutationStatus.RECORDED, snapshot(MESSAGE_WORKFLOW_EVENT))
    }

    @Synchronized
    fun cancelWorkflow(runId: Long): WorkflowMutationResult {
        val run = workflowRuns.firstOrNull { it.runId == runId }
            ?: return workflowMutationFailure(WorkflowMutationStatus.RUN_NOT_FOUND, "The workflow run does not exist.")
        val currentState = runState(runId)
        if (currentState in TERMINAL_RUN_STATES) return workflowMutationFailure(
            WorkflowMutationStatus.RUN_CLOSED,
            "The workflow run is already closed.",
        )
        val now = java.time.Instant.now().toString()
        val signal = WorkflowStepEngine.resolveSignal(deliveryStep(run), SIGNAL_CANCELLED)
        val event = WorkflowEvent(
            eventId = nextEventId,
            runId = run.runId,
            decision = TransitionDecision(
                decisionId = nextEventId,
                fromState = currentState,
                toState = signal.target,
                accepted = signal.accepted,
                reason = "The workflow run was cancelled by an explicit workspace command.",
                evidenceIds = emptyList(),
                decidedAt = now,
                signal = signal.signal,
            ),
        )
        if (!appendWorkflowEvent(event)) return workflowMutationFailure(
            WorkflowMutationStatus.STORAGE_UNAVAILABLE,
            "The cancellation could not be saved.",
        )
        workflowMessage = "The workflow run was cancelled."
        return WorkflowMutationResult(WorkflowMutationStatus.RECORDED, snapshot(MESSAGE_WORKFLOW_EVENT))
    }

    @Synchronized
    fun requireAuditRepair(runId: Long, reason: String): WorkflowMutationResult {
        val run = workflowRuns.firstOrNull { it.runId == runId }
            ?: return workflowMutationFailure(WorkflowMutationStatus.RUN_NOT_FOUND, "The workflow run does not exist.")
        val currentState = runState(runId)
        if (currentState !in setOf(RUN_STATE_DONE, RUN_STATE_EVIDENCE_PENDING)) return workflowMutationFailure(
            WorkflowMutationStatus.INVALID_RECORD,
            "Only completed work or work awaiting external verification can be reopened by independent audit.",
        )
        val normalized = reason.trim()
        if (normalized.isBlank() || normalized.length > MAX_EVIDENCE_SUMMARY) return workflowMutationFailure(
            WorkflowMutationStatus.INVALID_RECORD,
            "The audit repair mandate is invalid.",
        )
        val now = java.time.Instant.now().toString()
        val event = WorkflowEvent(
            eventId = nextEventId,
            runId = runId,
            decision = TransitionDecision(
                decisionId = nextEventId,
                fromState = currentState,
                toState = RUN_STATE_EVIDENCE_BLOCKED,
                accepted = false,
                reason = normalized,
                evidenceIds = eventsFor(runId).mapNotNull { it.evidence }.map { it.evidenceId },
                decidedAt = now,
                signal = SIGNAL_AUDIT_REPAIR_REQUIRED,
            ),
        )
        if (!appendWorkflowEvent(event)) return workflowMutationFailure(
            WorkflowMutationStatus.STORAGE_UNAVAILABLE,
            "The audit repair mandate could not be saved.",
        )
        workflowMessage = "Independent audit reopened this work for repair."
        return WorkflowMutationResult(WorkflowMutationStatus.RECORDED, snapshot(MESSAGE_WORKFLOW_EVENT))
    }

    fun snapshot(messageCode: Int, includeArchived: Boolean = false): WorkspaceSnapshot {
        val projectIds = synchronized(this) {
            entities.take(committedEntityCount)
                .filter { it.type == ENTITY_PROJECT && (includeArchived || it.id !in projectArchives) }
                .mapTo(linkedSetOf()) { it.id }
        }
        val repositoryViews = repositoryBindings.views(projectIds)
        val genesisViews = synchronized(this) {
            projectGenesisViews(projectIds, repositoryViews)
        }
        return synchronized(this) {
        val activeProjectIds = if (includeArchived) projectIds else projectIds - projectArchives.keys
        val visibleEntities = entities.take(committedEntityCount).filter { includeArchived || projectFor(it)?.id !in projectArchives }
        val focus = visibleEntities.lastOrNull { it.id == committedLastCreatedId } ?: visibleEntities.lastOrNull()
        val resources = linkedMapOf<String, WorkspaceResource>()
        resources["focus"] = WorkspaceResource(
            "FOCUS",
            (focus?.id ?: 0).toString(),
            (focus?.type ?: 0).toString(),
        )
        resources["message"] = WorkspaceResource("MESSAGE", message(messageCode), "none")
        visibleEntities.forEach { entity ->
            val run = workflowRuns.lastOrNull { it.context.workItemId == entity.id }
            val projectedStatus = when (run?.let { runState(it.runId) }) {
                RUN_STATE_DONE -> 3
                RUN_STATE_CANCELLED, null -> entity.status
                else -> 1
            }
            resources["entity-${entity.id}"] = WorkspaceResource(
                type = typeLabel(entity.type),
                path = entity.title,
                action = "id=${entity.id};parent=${entity.parentId};status=$projectedStatus",
            )
        }
        val latestDefinitions = workDefinitions.groupBy { it.workItemId }
            .values
            .map { revisions -> revisions.maxBy { it.revision } }
            .sortedBy { it.workItemId }
        return WorkspaceSnapshot(
            resources,
            repositoryViews.filterKeys { it in activeProjectIds },
            workflowRuns.filter { includeArchived || it.context.projectId !in projectArchives }.map(::runView),
            latestDefinitions,
            definitionProposalViews(),
            modelProfiles(),
            stagedPlanViews(),
            circuitProposalViews(),
            StageExecutionWorkflowRegistry.all(),
            circuitDispatchViews(),
            designRevisionViews(),
            projectGovernanceViews(),
            genesisViews.filter { it.projectId in activeProjectIds },
            projectArchives.values.toList(),
        )
        }
    }

    @Synchronized
    fun dispatchEligible(): WorkspaceSnapshot {
        reconcileCircuitDispatches()
        advanceCircuitDispatches()
        return snapshot(MESSAGE_READY)
    }

    private fun tryAdvanceCircuitDispatches(): Boolean = runCatching {
        reconcileCircuitDispatches()
        advanceCircuitDispatches()
    }.isSuccess

    private fun appendEntity(
        entityType: Int,
        parentId: Int,
        title: String,
        content: String,
        workflowId: Long,
        conversationCommand: ConversationCommandReference? = null,
    ): Boolean {
        val entity = WorkspaceEntity(
            id = nextEntityId++,
            type = entityType,
            workflowId = workflowId,
            parentId = parentId,
            title = title,
            content = content,
            conversationCommand = conversationCommand,
        )
        entities += entity
        lastCreatedId = entity.id
        lastCreatedType = entity.type
        return true
    }

    private fun restore(restoredEntities: List<WorkspaceEntity>) {
        require(restoredEntities.size <= MAX_ENTITIES) { "Workspace contains more than $MAX_ENTITIES entities" }
        restoredEntities.forEach { restored ->
            require(restored.id == nextEntityId) { "Expected workspace entity ID $nextEntityId, found ${restored.id}" }
            require(restored.type in ENTITY_PROJECT..ENTITY_BUG) { "Unsupported persisted entity type ${restored.type}" }
            require(restored.workflowId == DEFAULT_DELIVERY_WORKFLOW_ID) { "Unsupported persisted workflow ${restored.workflowId}" }
            val requiredParentType = DefaultDeliveryWorkflow.requiredParentType(restored.type)
            if (requiredParentType == 0) {
                require(restored.parentId == 0) { "Project ${restored.id} cannot have a parent" }
            } else {
                require(entity(restored.parentId, requiredParentType) != null) {
                    "Entity ${restored.id} has invalid parent ${restored.parentId}"
                }
            }
            entities += restored
            nextEntityId = restored.id + 1
            lastCreatedId = restored.id
            lastCreatedType = restored.type
        }
        committedEntityCount = entities.size
        committedLastCreatedId = lastCreatedId
        committedLastCreatedType = lastCreatedType
    }

    private fun restoreRuns(restoredRuns: List<WorkflowRun>) {
        restoredRuns.forEach { run ->
            require(run.runId == nextRunId) { "Expected workflow run ID $nextRunId, found ${run.runId}" }
            val workItem = committedEntity(run.context.workItemId)
            require(workItem != null && workItem.type == run.context.workItemType) {
                "Workflow run ${run.runId} references an invalid work item"
            }
            val story = committedEntity(run.context.storyId, ENTITY_STORY)
            val epic = committedEntity(run.context.epicId, ENTITY_EPIC)
            val project = committedEntity(run.context.projectId, ENTITY_PROJECT)
            require(
                workItem.parentId == story?.id &&
                    story.parentId == epic?.id &&
                    epic.parentId == project?.id
            ) { "Workflow run ${run.runId} references an invalid hierarchy" }
            require(
                run.context.repository.projectId == project.id &&
                    run.context.workflowId == run.workflow.id &&
                    run.context.workflowVersion == run.workflow.version &&
                    DefaultDeliveryWorkflow.isCompatible(
                        run.workflow,
                        workItem.type,
                        run.workDefinition,
                        run.context.acceptanceContract,
                    )
            ) { "Workflow run ${run.runId} references an invalid workflow context" }
            run.workDefinition?.let { definition ->
                require(
                    definition.assessment.status == DEFINITION_READY &&
                        definition.workItemId == workItem.id &&
                        workDefinitions.any { it.definitionId == definition.definitionId && it == definition }
                ) { "Workflow run ${run.runId} references an invalid work definition" }
            }
            run.context.acceptanceContract?.let { contract ->
                require(
                    contract.design.workItemId == workItem.id &&
                        designDecisions().singleOrNull {
                            it.status == DESIGN_STATUS_ADMITTED && it.contract == contract
                        } != null
                ) { "Workflow run ${run.runId} references invalid design authority" }
            }
            run.context.purposeContractHash?.let { hash ->
                val contract = requireNotNull(completionAuthority).contract(hash)
                val delivery = requireNotNull(run.workDefinition?.definition?.greenfieldDelivery)
                require(contract.projectId == project.id && contract.genesisHash == delivery.basis.genesisHash &&
                    contract.deliveryBasis == stagedPlanHash("${run.workDefinition.hash}:${run.context.acceptanceContract?.hash.orEmpty()}")) {
                    "Workflow run ${run.runId} references a different purpose or delivery contract."
                }
            }
            workflowRuns += run
            nextRunId++
        }
    }

    private fun restoreDefinitions(restoredDefinitions: List<WorkDefinitionManifest>) {
        restoredDefinitions.forEach { manifest ->
            require(manifest.definitionId == nextDefinitionId) {
                "Expected work definition ID $nextDefinitionId, found ${manifest.definitionId}"
            }
            val workItem = committedEntity(manifest.workItemId)
            require(workItem != null && workItem.type == manifest.systemWorkflow.workItemType) {
                "Work definition ${manifest.definitionId} references an invalid work item"
            }
            val expectedRevision = workDefinitions.count { it.workItemId == manifest.workItemId } + 1
            require(manifest.revision == expectedRevision) {
                "Expected work definition revision $expectedRevision for item ${manifest.workItemId}"
            }
            require(DefaultSystemWorkflow.isCompatible(manifest.systemWorkflow)) {
                "Work definition ${manifest.definitionId} references an invalid system workflow"
            }
            require(manifest.assessment == DefaultSystemWorkflow.assess(workItem.type, manifest.definition, manifest.assessmentPolicyVersion)) {
                "Work definition ${manifest.definitionId} has an invalid assessment"
            }
            manifest.sourceProposal?.let { source ->
                val proposal = collaborationEvents.mapNotNull { it.proposal }
                    .singleOrNull { it.proposalId == source.proposalId }
                require(proposal != null && proposal.workItemId == workItem.id && proposal.hash == source.proposalHash) {
                    "Work definition ${manifest.definitionId} references an invalid proposal"
                }
            }
            workDefinitions += manifest
            nextDefinitionId++
        }
    }

    private fun restoreCollaboration(restoredEvents: List<DefinitionCollaborationEvent>) {
        restoredEvents.forEach { event ->
            require(event.eventId == nextCollaborationEventId) {
                "Expected collaboration event ID $nextCollaborationEventId, found ${event.eventId}"
            }
            event.proposal?.let { proposal ->
                val workItem = committedEntity(proposal.workItemId)
                require(workItem != null && workItem.type in setOf(ENTITY_TASK, ENTITY_BUG)) {
                    "Proposal ${proposal.proposalId} references an invalid work item"
                }
                require(proposal.revision == collaborationEvents.mapNotNull { it.proposal }
                    .count { it.workItemId == proposal.workItemId } + 1) {
                    "Proposal ${proposal.proposalId} has an invalid revision"
                }
                proposal.provenance?.let { provenance ->
                    val execution = modelExperienceEvents.mapNotNull { it.execution }
                        .singleOrNull { it.executionId == provenance.executionId }
                    require(execution != null && provenanceMatchesExecution(proposal.workItemId, provenance, execution)) {
                        "Proposal ${proposal.proposalId} references an invalid model execution"
                    }
                }
            }
            collaborationEvents += event
            nextCollaborationEventId++
        }
    }

    private fun restoreModelExperience(restoredEvents: List<ModelExperienceEvent>) {
        restoredEvents.forEach { event ->
            require(event.eventId == nextModelExperienceEventId) {
                "Expected model experience event ID $nextModelExperienceEventId, found ${event.eventId}"
            }
            modelExperienceEvents += event
            nextModelExperienceEventId++
        }
    }

    private fun restoreStagedPlans(restoredPlans: List<StagedDeliveryPlan>) {
        restoredPlans.forEach { plan ->
            require(plan.planId == nextStagedPlanId) { "Expected staged plan ID $nextStagedPlanId, found ${plan.planId}" }
            val scope = committedEntity(plan.scopeId)
            require(scope != null && scope.type == plan.scopeType && scope.type in setOf(ENTITY_EPIC, ENTITY_STORY)) {
                "Staged plan ${plan.planId} references an invalid scope"
            }
            require(plan.revision == stagedPlans.count { it.scopeId == plan.scopeId } + 1) {
                "Staged plan ${plan.planId} has an invalid revision"
            }
            val submission = StagedDeliveryPlanSubmission(
                plan.scopeId,
                plan.title,
                plan.stages.map { stage ->
                    StagedPlanStageSubmission(
                        stage.stageId,
                        stage.title,
                        stage.executionWorkflowId,
                        stage.executionWorkflowVersion,
                        stage.nodes.map { node ->
                            StagedPlanNodeSubmission(node.nodeId, node.workItemId, node.dependsOn, node.consumes, node.produces)
                        },
                    )
                },
            )
            val normalized = requireNotNull(normalizedPlanStages(submission)) { "Staged plan ${plan.planId} is invalid" }
            require(normalized == plan.stages) { "Staged plan ${plan.planId} is not normalized" }
            val expectedHash = stagedPlanHash(
                Json.encodeToString(
                    StagedPlanHashSource(
                        plan.planId,
                        plan.revision,
                        plan.scopeId,
                        plan.scopeType,
                        plan.title,
                        plan.stages,
                        plan.acceptedBy,
                        plan.acceptedAt,
                        plan.sourceProposal,
                        plan.acceptedProposalUnchanged,
                    )
                )
            )
            require(plan.hash == expectedHash) { "Staged plan ${plan.planId} hash is invalid" }
            stagedPlans += plan
            nextStagedPlanId++
        }
    }

    private fun restoreCircuitProposals(restoredProposals: List<CircuitProposal>) {
        restoredProposals.forEach { proposal ->
            require(proposal.proposalId == nextCircuitProposalId) {
                "Expected circuit proposal ID $nextCircuitProposalId, found ${proposal.proposalId}"
            }
            val scope = committedEntity(proposal.scopeId)
            require(scope?.type in setOf(ENTITY_EPIC, ENTITY_STORY)) {
                "Circuit proposal ${proposal.proposalId} references an invalid scope"
            }
            val execution = modelExperienceEvents.mapNotNull { it.execution }
                .singleOrNull { it.executionId == proposal.provenance.executionId }
            require(
                execution != null && execution.workItemId == proposal.scopeId &&
                    execution.profile.id == proposal.provenance.executionProfileId &&
                    com.orchard.backend.vector.modelBindingFingerprint(execution.binding) == proposal.provenance.bindingFingerprint &&
                    execution.promptHash == proposal.provenance.promptHash &&
                    execution.envelopeHash == proposal.provenance.contextHash &&
                    execution.outputHash == proposal.provenance.outputHash && execution.schemaValid
            ) { "Circuit proposal ${proposal.proposalId} references invalid model execution evidence" }
            circuitProposals += proposal
            nextCircuitProposalId++
        }
        stagedPlans.mapNotNull { plan -> plan.sourceProposal?.let { plan to it } }.forEach { (plan, reference) ->
            require(circuitProposals.any { it.proposalId == reference.proposalId && it.hash == reference.proposalHash }) {
                "Staged plan ${plan.planId} references an invalid circuit proposal"
            }
        }
    }

    private fun appendCollaborationEvent(event: DefinitionCollaborationEvent): Boolean = try {
        collaborationStore.appendEvent(event)
        collaborationEvents += event
        nextCollaborationEventId++
        true
    } catch (_: Exception) {
        false
    }

    private fun appendModelExperienceEvent(event: ModelExperienceEvent): Boolean = try {
        modelExperienceStore.appendEvent(event)
        modelExperienceEvents += event
        nextModelExperienceEventId++
        true
    } catch (_: Exception) {
        false
    }

    private fun authoritativeModelSatisfaction(): List<ModelSatisfactionObservation> = buildList {
        val proposals = collaborationEvents.mapNotNull { it.proposal }.associateBy { it.proposalId }
        collaborationEvents.mapNotNull { it.feedback }.forEach { feedback ->
            val proposal = proposals[feedback.proposalId] ?: return@forEach
            val executionId = proposal.provenance?.executionId ?: return@forEach
            add(
                ModelSatisfactionObservation(
                    satisfactionId = feedback.feedbackId,
                    executionId = executionId,
                    workItemId = proposal.workItemId,
                    proposalId = proposal.proposalId,
                    signal = MODEL_SATISFACTION_REVISION_REQUESTED,
                )
            )
        }
        workDefinitions.forEach { manifest ->
            val accepted = manifest.sourceProposal?.proposalId?.let(proposals::get) ?: return@forEach
            val modelProposal = if (accepted.provenance != null) accepted else accepted.parentProposalId?.let(proposals::get)
            val executionId = modelProposal?.provenance?.executionId ?: return@forEach
            val changedFields = definitionRevisionFields(modelProposal.content.definition, accepted.content.definition)
            add(
                ModelSatisfactionObservation(
                    satisfactionId = manifest.definitionId,
                    executionId = executionId,
                    workItemId = accepted.workItemId,
                    proposalId = modelProposal.proposalId,
                    signal = if (changedFields == 0) {
                        MODEL_SATISFACTION_ACCEPTED_UNCHANGED
                    } else {
                        MODEL_SATISFACTION_ACCEPTED_AFTER_EDIT
                    },
                    humanRevisionFields = changedFields,
                )
            )
        }
        stagedPlans.forEach { plan ->
            val reference = plan.sourceProposal ?: return@forEach
            val proposal = circuitProposals.singleOrNull {
                it.proposalId == reference.proposalId && it.hash == reference.proposalHash
            } ?: return@forEach
            add(
                ModelSatisfactionObservation(
                    satisfactionId = plan.planId,
                    executionId = proposal.provenance.executionId,
                    workItemId = proposal.scopeId,
                    proposalId = proposal.proposalId,
                    signal = if (plan.acceptedProposalUnchanged) {
                        MODEL_SATISFACTION_ACCEPTED_UNCHANGED
                    } else {
                        MODEL_SATISFACTION_ACCEPTED_AFTER_EDIT
                    },
                    humanRevisionFields = circuitRevisionFields(proposal.content.plan, plan),
                    recordedAt = plan.acceptedAt,
                )
            )
        }
    }

    private fun provenanceMatchesExecution(
        workItemId: Int,
        provenance: DefinitionExecutionProvenance,
        execution: ModelExecutionObservation,
    ): Boolean = execution.workItemId == workItemId &&
        execution.binding.model == provenance.model &&
        execution.profile.id == provenance.executionProfileId &&
        com.orchard.backend.vector.modelBindingFingerprint(execution.binding) == provenance.bindingFingerprint &&
        execution.envelopeHash == provenance.contextHash &&
        execution.promptHash == provenance.promptHash &&
        execution.outputHash == provenance.outputHash

    private fun definitionProposalViews(): List<DefinitionProposalView> {
        val feedback = collaborationEvents.mapNotNull { it.feedback }.groupBy { it.proposalId }
        val accepted = workDefinitions.mapNotNull { definition ->
            definition.sourceProposal?.proposalId?.let { it to definition.definitionId }
        }.toMap()
        return collaborationEvents.mapNotNull { it.proposal }.map { proposal ->
            DefinitionProposalView(proposal, feedback[proposal.proposalId].orEmpty(), accepted[proposal.proposalId])
        }
    }

    private fun restoreEvents(restoredEvents: List<WorkflowEvent>) {
        restoredEvents.forEach { event ->
            require(event.eventId == nextEventId) { "Expected workflow event ID $nextEventId, found ${event.eventId}" }
            val run = workflowRuns.firstOrNull { it.runId == event.runId }
            require(run != null) { "Workflow event ${event.eventId} references an invalid run" }
            event.purposeObservations.forEach { observation ->
                val contract = requireNotNull(completionAuthority).contract(observation.contractHash)
                val claim = contract.claims.single { it.claimId == observation.claimId }
                val control = requireNotNull(claim.dependencyControl)
                val evidence = requireNotNull(event.evidence)
                require(contract.projectId == run.context.projectId &&
                    contract.genesisHash == run.workDefinition?.definition?.greenfieldDelivery?.basis?.genesisHash &&
                    (contract.deliveryBasis == null || contract.hash == run.context.purposeContractHash) &&
                    observation.evidenceId == evidence.evidenceId &&
                    ((evidence.kind == claim.verificationKind && evidence.command == claim.verificationMethod) ||
                        (evidence.kind == control.absenceKind && evidence.command == control.absenceMethod))
                ) { "Workflow event ${event.eventId} contains an inapplicable purpose observation." }
                observation.pair?.let { pair ->
                    val ids = setOf(pair.evidenceId, pair.absenceEvidenceId)
                    val other = workflowEvents.lastOrNull { prior ->
                        prior.runId == run.runId && prior.eventId in ids && prior.evidence?.revision == evidence.revision &&
                            prior.purposeObservations.any { it.claimId == claim.claimId && it.contractHash == contract.hash &&
                                it.planHash == observation.planHash }
                    }
                    require(pair.contractHash == contract.hash && pair.claimId == claim.claimId &&
                        pair.observationBoundary == claim.observationBoundary && evidence.evidenceId in ids &&
                        other != null && other.evidence?.command != evidence.command &&
                        (pair.evidenceId == event.eventId) == (evidence.command == claim.verificationMethod)) {
                        "Workflow event ${event.eventId} contains an invalid dependency control pair."
                    }
                }
            }
            require(listOfNotNull(event.evidence, event.attempt, event.judgment).size <= 1) {
                "Workflow event ${event.eventId} contains conflicting artifacts"
            }
            event.evidence?.let { evidence ->
                val requirement = deliveryStep(run).evidenceContract.requirements.singleOrNull {
                    it.kind == evidence.kind
                }
                require(requirement != null && requirement.gate != CRITERION_HUMAN) {
                    "Workflow event ${event.eventId} contains evidence outside its contract"
                }
                if (requirement.gate == CRITERION_AUTOMATED) {
                    require(evidence.command == requirement.verification) {
                        "Workflow event ${event.eventId} does not use its admitted verification"
                    }
                }
                val revision = requireNotNull(
                    repositoryBindings.validateRevision(
                        run.context.projectId,
                        run.context.repository.commitHash,
                        evidence.revision,
                    )
                ) { "Workflow event ${event.eventId} references an invalid repository revision" }
                require(revision.commitHash == evidence.revision) {
                    "Workflow event ${event.eventId} does not use the canonical repository revision"
                }
                if (evidence.kind == "SOURCE_DIFF" && evidence.canonicalOutput) {
                    require(revision.diffHash == evidence.outputHash) {
                        "Workflow event ${event.eventId} does not use the canonical source diff hash"
                    }
                }
                val expectedPassed = if (evidence.kind == "SOURCE_DIFF") {
                    revision.changedFromBase
                } else {
                    evidence.exitCode == 0
                }
                require(evidence.passed == expectedPassed) {
                    "Workflow event ${event.eventId} contains an invalid evidence outcome"
                }
            }
            event.judgment?.let { judgment ->
                val requirement = deliveryStep(run).evidenceContract.requirements.singleOrNull {
                    it.criterionId == judgment.criterionId
                }
                require(
                    judgment.judgmentId == event.eventId &&
                        requirement?.gate == CRITERION_HUMAN &&
                        requirement.requirementId == judgment.requirementId &&
                        judgment.contractHash == run.context.acceptanceContract?.hash &&
                        judgment.revision.matches(GIT_HASH) &&
                        judgment.approver.isNotBlank() && judgment.approver.length <= MAX_PRODUCER_LENGTH &&
                        judgment.rationale.isNotBlank() && judgment.rationale.length <= MAX_EVIDENCE_SUMMARY
                ) { "Workflow event ${event.eventId} contains an invalid criterion judgment" }
                val revision = requireNotNull(
                    repositoryBindings.validateRevision(
                        run.context.projectId,
                        run.context.repository.commitHash,
                        judgment.revision,
                    )
                ) { "Workflow event ${event.eventId} references an invalid judgment revision" }
                require(revision.commitHash == judgment.revision) {
                    "Workflow event ${event.eventId} does not use the canonical judgment revision"
                }
            }
            event.decision?.let { decision ->
                require(decision.fromState == runState(run.runId)) {
                    "Workflow event ${event.eventId} starts from an invalid derived state"
                }
                val effectiveSignal = decision.signal.ifBlank { legacyDecisionSignal(decision) }
                if (effectiveSignal == SIGNAL_AUDIT_REPAIR_REQUIRED) {
                    require(
                        decision.fromState in setOf(RUN_STATE_DONE, RUN_STATE_EVIDENCE_PENDING) &&
                            decision.toState == RUN_STATE_EVIDENCE_BLOCKED &&
                            !decision.accepted && event.evidence == null && event.judgment == null
                    ) { "Workflow event ${event.eventId} contains an invalid audit repair transition" }
                } else {
                    val declared = WorkflowStepEngine.resolveSignal(deliveryStep(run), effectiveSignal)
                    require(declared.target == decision.toState && declared.accepted == decision.accepted) {
                        "Workflow event ${event.eventId} contains an invalid transition signal"
                    }
                }
                val availableEvidence = workflowEvents.filter { it.runId == run.runId }.mapNotNull { it.evidence } +
                    listOfNotNull(event.evidence)
                val availableJudgments = workflowEvents.filter { it.runId == run.runId }.mapNotNull { it.judgment } +
                    listOfNotNull(event.judgment)
                require(decision.evidenceIds.all { id -> availableEvidence.any { it.evidenceId == id } }) {
                    "Workflow event ${event.eventId} references invalid evidence"
                }
                require(decision.judgmentIds.all { id -> availableJudgments.any { it.judgmentId == id } }) {
                    "Workflow event ${event.eventId} references invalid judgments"
                }
                when (effectiveSignal) {
                    SIGNAL_EVIDENCE_ACCEPTED -> require(
                        event.evidence?.passed == true || event.judgment?.approved == true
                    ) { "Workflow event ${event.eventId} accepts a rejected artifact" }
                    SIGNAL_EVIDENCE_REJECTED -> require(
                        event.evidence?.passed == false || event.judgment?.approved == false
                    ) { "Workflow event ${event.eventId} rejects no failed artifact" }
                    SIGNAL_CANCELLED -> require(event.evidence == null && event.judgment == null) {
                        "Workflow event ${event.eventId} combines cancellation with an artifact"
                    }
                }
                if (effectiveSignal == SIGNAL_COMPLETED) {
                    val revision = event.evidence?.revision ?: event.judgment?.revision
                        ?: availableEvidence.firstOrNull { it.evidenceId in decision.evidenceIds }?.revision
                    require(revision != null)
                    val satisfaction = gateSatisfaction(
                        run,
                        revision,
                        pendingEvidence = event.evidence,
                        pendingJudgment = event.judgment,
                    )
                    require(
                        satisfaction.satisfiedCount == deliveryStep(run).evidenceContract.requirements.size &&
                            decision.evidenceIds.toSet() == satisfaction.evidence.map { it.evidenceId }.toSet() &&
                            decision.judgmentIds.toSet() == satisfaction.judgments.map { it.judgmentId }.toSet()
                    ) { "Workflow event ${event.eventId} claims completion without satisfying its contract" }
                }
            }
            event.producedEpisode?.let { episode ->
                require(
                    episode.projectId == run.context.projectId &&
                        episode.workItemType == run.context.workItemType &&
                        episode.workflowId == run.workflow.id
                ) { "Workflow event ${event.eventId} produced an invalid episode" }
            }
            workflowEvents += event
            nextEventId++
        }
    }

    private fun legacyDecisionSignal(decision: TransitionDecision): String = when {
        decision.toState == RUN_STATE_EVIDENCE_PENDING && decision.accepted -> SIGNAL_EVIDENCE_ACCEPTED
        decision.toState == RUN_STATE_EVIDENCE_BLOCKED && !decision.accepted -> SIGNAL_EVIDENCE_REJECTED
        decision.toState == RUN_STATE_DONE && decision.accepted -> SIGNAL_COMPLETED
        decision.toState == RUN_STATE_CANCELLED && decision.accepted -> SIGNAL_CANCELLED
        else -> throw IllegalArgumentException("Legacy workflow decision has no valid transition signal")
    }

    private fun restoreDesignGovernance(restoredEvents: List<DesignGovernanceEvent>) {
        restoredEvents.forEach { event ->
            require(event.eventId == nextDesignGovernanceEventId)
            require(listOfNotNull(event.design, event.decision, event.activation).size == 1)
            event.activation?.let { activation ->
                require(activation.activationId == nextGovernanceActivationId)
                require(committedEntity(activation.projectId, ENTITY_PROJECT) != null)
                require(governanceActivation(activation.projectId) == null)
                require(
                    activation.hash == stagedPlanHash(
                        "${activation.activationId}:${activation.projectId}:${activation.activatedBy}:${activation.activatedAt}"
                    )
                )
                nextGovernanceActivationId++
            }
            event.design?.let { design ->
                require(design.designId == nextDesignId)
                val workItem = requireNotNull(committedEntity(design.workItemId))
                val project = requireNotNull(projectFor(workItem))
                require(governanceActivation(project.id) != null)
                require(design.workItemType == workItem.type && design.requirementLevel == requirementLevel(workItem.type))
                val prior = designRevisions().lastOrNull { it.workItemId == design.workItemId }
                require(design.revision == (prior?.revision ?: 0) + 1)
                require(
                    design.hash == designRevisionHash(
                        design.designId,
                        design.revision,
                        workItem,
                        design.requirementLevel,
                        design.content,
                        design.actor,
                        design.createdAt,
                        design.correctionRequestId,
                    )
                )
                nextDesignId++
            }
            event.decision?.let { decision ->
                require(decision.decisionId == nextDesignDecisionId)
                val design = designRevisions().singleOrNull { it.designId == decision.designId }
                require(design != null && designDecisions().none { it.designId == decision.designId })
                require(designRevisions().lastOrNull { it.workItemId == design.workItemId }?.designId == design.designId)
                require(decision.status in setOf(DESIGN_STATUS_ADMITTED, DESIGN_STATUS_REJECTED))
                require((decision.status == DESIGN_STATUS_ADMITTED) == (decision.contract != null))
                val workItem = requireNotNull(committedEntity(design.workItemId))
                val parentDesigns = governingParentDesigns(workItem)
                val expectedFindings = inspectDesign(design, workItem, parentDesigns)
                require(decision.findings == expectedFindings)
                decision.contract?.let { contract ->
                    require(contract.contractId == nextAcceptanceContractId)
                    require(contract.design.designId == design.designId && contract.design.hash == design.hash)
                    require(contract.compiledAt == decision.decidedAt)
                    require(contract.parentDesigns == parentDesigns.map { it.reference() })
                    require(contract == compileAcceptanceContract(design, parentDesigns, decision.decidedAt))
                    nextAcceptanceContractId++
                }
                require(
                    decision.hash == designDecisionHash(
                        decision.decisionId,
                        decision.designId,
                        decision.status,
                        decision.reviewer,
                        decision.decidedAt,
                        decision.findings,
                        decision.contract,
                    )
                )
                nextDesignDecisionId++
            }
            designGovernanceEvents += event
            nextDesignGovernanceEventId++
        }
    }

    private fun appendDesignGovernanceEvent(event: DesignGovernanceEvent): Boolean = try {
        designGovernanceStore.append(event)
        designGovernanceEvents += event
        nextDesignGovernanceEventId++
        true
    } catch (_: Exception) {
        false
    }

    private fun restoreProjectGenesis(restoredEvents: List<ProjectGenesisEvent>) {
        restoredEvents.forEach { event ->
            require(event.eventId == nextGenesisEventId)
            val previous = currentProjectGenesis(event.revision.projectId)
            require(event.revision.revision == (previous?.revision ?: 0) + 1)
            require(event.revision.genesisId == nextGenesisId)
            require(event.revision.hash == projectGenesisHash(event.revision.copy(hash = "")))
            projectGenesisEvents += event
            nextGenesisEventId++
            nextGenesisId++
        }
    }

    private fun appendProjectGenesisRevision(revision: ProjectGenesisRevision): Boolean = try {
        val event = ProjectGenesisEvent(nextGenesisEventId, revision)
        projectGenesisStore.append(event)
        projectGenesisEvents += event
        nextGenesisEventId++
        nextGenesisId++
        true
    } catch (_: Exception) {
        false
    }

    private fun classifyProjectGenesis(projectId: Int, submission: ProjectGenesisSubmission): ProjectGenesisRevision? {
        if (
            submission.classification !in setOf(
                PROJECT_GREENFIELD_LOCAL,
                PROJECT_EXISTING_LOCAL,
                PROJECT_ORGANIZATION_GOVERNED,
            ) || submission.experience != null || submission.components != null || submission.decisions != null ||
            submission.firstEpicId != null || submission.blueprint != null
        ) return null
        val intent = submission.productIntent?.trim().orEmpty()
        if (intent.isEmpty()) return null
        return newProjectGenesisRevision(
            projectId = projectId,
            phase = GENESIS_EXPERIENCE,
            classification = submission.classification,
            productIntent = intent,
        )
    }

    private fun defineProjectExperience(
        projectId: Int,
        current: ProjectGenesisRevision,
        submission: ProjectGenesisSubmission,
    ): ProjectGenesisRevision? {
        if (
            submission.classification != null || submission.components != null || submission.decisions != null ||
            submission.firstEpicId != null || submission.blueprint != null
        ) return null
        val experience = submission.experience ?: return null
        val intent = submission.productIntent?.trim()?.takeIf(String::isNotEmpty) ?: current.productIntent
        if (
            experience.audience.isBlank() || experience.productPromise.isBlank() ||
            experience.primaryJourney.isEmpty() || experience.interactionPrinciples.isEmpty() ||
            experience.emotionalQualities.isEmpty() || experience.mustNotFeelLike.isEmpty()
        ) return null
        return newProjectGenesisRevision(
            projectId = projectId,
            phase = GENESIS_ARCHITECTURE,
            classification = current.classification,
            productIntent = intent,
            experience = experience.normalized(),
            previous = current,
        )
    }

    private fun defineProjectArchitecture(
        projectId: Int,
        current: ProjectGenesisRevision,
        submission: ProjectGenesisSubmission,
    ): ProjectGenesisRevision? {
        if (
            submission.classification != null || submission.productIntent != null || submission.experience != null ||
            submission.blueprint != null
        ) return null
        val components = submission.components?.map { component ->
            component.copy(
                componentId = component.componentId.trim(),
                name = component.name.trim(),
                responsibility = component.responsibility.trim(),
                dependsOn = component.dependsOn.map(String::trim).filter(String::isNotEmpty).distinct(),
                requirementIds = component.requirementIds.map(String::trim).filter(String::isNotEmpty).distinct(),
                repositoryPaths = component.repositoryPaths.map(String::trim).filter(String::isNotEmpty).distinct(),
            )
        } ?: return null
        val decisions = submission.decisions?.map { decision ->
            decision.copy(
                decisionId = decision.decisionId.trim(),
                title = decision.title.trim(),
                status = DESIGN_STATUS_CANDIDATE,
                context = decision.context.trim(),
                decision = decision.decision.trim(),
                consequences = decision.consequences.map(String::trim).filter(String::isNotEmpty).distinct(),
                componentIds = decision.componentIds.map(String::trim).filter(String::isNotEmpty).distinct(),
                requirementIds = decision.requirementIds.map(String::trim).filter(String::isNotEmpty).distinct(),
            )
        } ?: return null
        val componentIds = components.map { it.componentId }
        if (
            components.isEmpty() || components.any { it.componentId.isEmpty() || it.name.isEmpty() || it.responsibility.isEmpty() } ||
            componentIds.distinct().size != componentIds.size || components.any { component -> component.dependsOn.any { it !in componentIds } } ||
            decisions.isEmpty() || decisions.any {
                it.decisionId.isEmpty() || it.title.isEmpty() || it.context.isEmpty() || it.decision.isEmpty() ||
                    it.componentIds.any { componentId -> componentId !in componentIds }
            } || decisions.map { it.decisionId }.distinct().size != decisions.size ||
            committedEntity(submission.firstEpicId ?: 0, ENTITY_EPIC)?.parentId != projectId
        ) return null
        return newProjectGenesisRevision(
            projectId = projectId,
            phase = GENESIS_BLUEPRINT,
            classification = current.classification,
            productIntent = current.productIntent,
            experience = current.experience,
            components = components,
            decisions = decisions,
            firstEpicId = submission.firstEpicId,
            previous = current,
        )
    }

    private fun defineRepositoryBlueprint(
        projectId: Int,
        current: ProjectGenesisRevision,
        submission: ProjectGenesisSubmission,
    ): ProjectGenesisRevision? {
        if (
            submission.classification != null || submission.productIntent != null || submission.experience != null ||
            submission.components != null || submission.decisions != null || submission.firstEpicId != null
        ) return null
        val blueprint = submission.blueprint?.normalized() ?: return null
        val greenfield = current.classification == PROJECT_GREENFIELD_LOCAL
        if (
            blueprint.rootName.isEmpty() || blueprint.toolchain.isEmpty() ||
            blueprint.verificationCommands.isEmpty() ||
            blueprint.absenceChecks.size >= blueprint.verificationCommands.size ||
            blueprint.absenceChecks.size > MAX_COMPILE_PACKAGES ||
            blueprint.absenceChecks.distinctBy { it.capability }.size != blueprint.absenceChecks.size ||
            blueprint.absenceChecks.distinctBy { it.verification }.size != blueprint.absenceChecks.size ||
            blueprint.absenceChecks.any {
                it.verification !in blueprint.verificationCommands || it.capability.length !in 1..200 ||
                    it.capability.any(Char::isISOControl)
            } ||
            (!greenfield && blueprint.modules.isEmpty()) ||
            (greenfield && GreenfieldToolchain.from(blueprint.toolchain) == null)
        ) return null
        return newProjectGenesisRevision(
            projectId = projectId,
            phase = GENESIS_ADMISSION,
            classification = current.classification,
            productIntent = current.productIntent,
            experience = current.experience,
            components = current.components,
            decisions = current.decisions,
            firstEpicId = current.firstEpicId,
            blueprint = blueprint,
            previous = current,
        )
    }

    private fun newProjectGenesisRevision(
        projectId: Int,
        phase: String,
        classification: String?,
        productIntent: String,
        experience: ExperienceContract = ExperienceContract(),
        components: List<ArchitectureComponent> = emptyList(),
        decisions: List<ArchitectureDecision> = emptyList(),
        firstEpicId: Int? = null,
        blueprint: RepositoryBlueprint? = null,
        admitted: Boolean = false,
        previous: ProjectGenesisRevision? = null,
        conversationCommand: ConversationCommandReference? = null,
    ): ProjectGenesisRevision {
        val unsigned = ProjectGenesisRevision(
            genesisId = nextGenesisId,
            projectId = projectId,
            revision = (previous?.revision ?: 0) + 1,
            phase = phase,
            classification = classification,
            productIntent = productIntent,
            experience = experience,
            components = components,
            decisions = decisions,
            firstEpicId = firstEpicId,
            blueprint = blueprint,
            admitted = admitted,
            actor = COLLABORATOR_HUMAN,
            hash = "",
            conversationCommand = conversationCommand,
        )
        return unsigned.copy(hash = projectGenesisHash(unsigned))
    }

    private fun ExperienceContract.normalized(): ExperienceContract = copy(
        audience = audience.trim(),
        productPromise = productPromise.trim(),
        primaryJourney = primaryJourney.map(String::trim).filter(String::isNotEmpty).distinct(),
        interactionPrinciples = interactionPrinciples.map(String::trim).filter(String::isNotEmpty).distinct(),
        emotionalQualities = emotionalQualities.map(String::trim).filter(String::isNotEmpty).distinct(),
        mustNotFeelLike = mustNotFeelLike.map(String::trim).filter(String::isNotEmpty).distinct(),
        accessibility = accessibility.map(String::trim).filter(String::isNotEmpty).distinct(),
    )

    private fun RepositoryBlueprint.normalized(): RepositoryBlueprint = copy(
        rootName = rootName.trim(),
        toolchain = toolchain.trim(),
        modules = modules.map(String::trim).filter(String::isNotEmpty).distinct(),
        verificationCommands = verificationCommands.map(String::trim).filter(String::isNotEmpty).distinct(),
        absenceChecks = absenceChecks.map { AbsenceCheck(it.capability.trim(), it.verification.trim()) },
        policyPackIds = policyPackIds.map(String::trim).filter(String::isNotEmpty).distinct(),
    )

    private fun projectGenesisHash(revision: ProjectGenesisRevision): String =
        stagedPlanHash(Json.encodeToString(revision.copy(hash = "")))

    private fun currentProjectGenesis(projectId: Int): ProjectGenesisRevision? =
        projectGenesisEvents.lastOrNull { it.revision.projectId == projectId }?.revision

    private fun projectGenesisViews(
        projectIds: Set<Int>,
        repositoryViews: Map<Int, RepositoryView>,
    ): List<ProjectGenesisView> = projectIds.sorted().map { projectId ->
        val revision = currentProjectGenesis(projectId)
        val phase = revision?.phase ?: GENESIS_CLASSIFICATION
        val organizationBlocked = revision?.classification == PROJECT_ORGANIZATION_GOVERNED
        val repositoryRequired = revision?.classification == PROJECT_EXISTING_LOCAL &&
            repositoryViews[projectId] == null
        ProjectGenesisView(
            projectId = projectId,
            phase = phase,
            revision = revision,
            progress = when (phase) {
                GENESIS_CLASSIFICATION -> 0
                GENESIS_EXPERIENCE -> 20
                GENESIS_ARCHITECTURE -> 40
                GENESIS_BLUEPRINT -> 60
                GENESIS_ADMISSION -> 80
                else -> 100
            },
            nextQuestion = when (phase) {
                GENESIS_CLASSIFICATION -> "Is this a new local product, existing local work, or organization-governed work?"
                GENESIS_EXPERIENCE -> "Who is this for, and what should the primary journey feel like?"
                GENESIS_ARCHITECTURE -> "What should people be able to accomplish first?"
                GENESIS_BLUEPRINT, GENESIS_ADMISSION -> "Review the intended experience and first outcome, then admit them as project authority."
                else -> "The product genesis is admitted. Implementation may proceed under this authority."
            },
            permittedAction = when (phase) {
                GENESIS_ADMISSION -> "ADMIT"
                GENESIS_READY -> "INSPECT"
                else -> "ADVANCE"
            },
            blockingReason = when {
                organizationBlocked ->
                    "Verified organizational policy sources are required before this project can be admitted."
                repositoryRequired ->
                    "Bind the existing local Git repository before admitting this product genesis."
                else -> null
            },
        )
    }

    private fun normalizeDesignSubmission(submission: DesignSubmission): DesignSubmission? {
        fun normalizeList(values: List<String>): List<String>? {
            if (values.size > MAX_DESIGN_ENTRIES) return null
            return values.map(String::trim).takeIf { entries ->
                entries.all { it.isNotEmpty() && it.length <= MAX_DESIGN_TEXT }
            }
        }
        val requirements = submission.requirements.map { requirement ->
            requirement.copy(
                requirementId = requirement.requirementId.trim().uppercase(),
                statement = requirement.statement.trim(),
                parentRequirementIds = requirement.parentRequirementIds.map { it.trim().uppercase() },
                criteria = requirement.criteria.map { criterion ->
                    criterion.copy(
                        description = criterion.description.trim(),
                        verification = criterion.verification.trim(),
                        verifiesAbsenceOf = criterion.verifiesAbsenceOf?.trim(),
                        gate = criterion.gate.trim().uppercase(),
                    )
                },
            )
        }
        if (
            submission.title.isBlank() || submission.title.length > MAX_DESIGN_TEXT ||
            submission.problem.isBlank() || submission.problem.length > MAX_DESIGN_TEXT ||
            submission.securityImpact.length > MAX_DESIGN_TEXT ||
            submission.complianceImpact.length > MAX_DESIGN_TEXT ||
            requirements.size > MAX_DESIGN_REQUIREMENTS ||
            requirements.map { it.requirementId }.distinct().size != requirements.size ||
            requirements.any { requirement ->
                !requirement.requirementId.matches(REQUIREMENT_ID) ||
                    requirement.statement.isBlank() || requirement.statement.length > MAX_DESIGN_TEXT ||
                    requirement.parentRequirementIds.size > MAX_DESIGN_REQUIREMENTS ||
                    requirement.parentRequirementIds.distinct().size != requirement.parentRequirementIds.size ||
                    requirement.parentRequirementIds.any { !it.matches(REQUIREMENT_ID) } ||
                    requirement.criteria.size > MAX_DESIGN_CRITERIA ||
                    requirement.criteria.any {
                        it.description.length > MAX_DESIGN_TEXT || it.verification.length > MAX_DESIGN_TEXT
                    }
            }
        ) return null
        return submission.copy(
            title = submission.title.trim(),
            problem = submission.problem.trim(),
            scope = normalizeList(submission.scope) ?: return null,
            assumptions = normalizeList(submission.assumptions) ?: return null,
            constraints = normalizeList(submission.constraints) ?: return null,
            alternatives = normalizeList(submission.alternatives) ?: return null,
            architecture = normalizeList(submission.architecture) ?: return null,
            failureModes = normalizeList(submission.failureModes) ?: return null,
            qualityAttributes = normalizeList(submission.qualityAttributes) ?: return null,
            securityImpact = submission.securityImpact.trim(),
            complianceImpact = submission.complianceImpact.trim(),
            requirements = requirements,
        )
    }

    private fun inspectDesign(
        design: DesignRevision,
        workItem: WorkspaceEntity,
        parentDesigns: List<DesignRevision>,
    ): List<DesignFinding> = buildList {
        val content = design.content
        listOf(
            "SCOPE_REQUIRED" to content.scope,
            "ASSUMPTIONS_REQUIRED" to content.assumptions,
            "CONSTRAINTS_REQUIRED" to content.constraints,
            "ALTERNATIVES_REQUIRED" to content.alternatives,
            "ARCHITECTURE_REQUIRED" to content.architecture,
            "FAILURE_MODES_REQUIRED" to content.failureModes,
            "QUALITY_ATTRIBUTES_REQUIRED" to content.qualityAttributes,
        ).filter { (_, values) -> values.isEmpty() }.forEach { (code, _) ->
            add(DesignFinding(code, "The design must explicitly address ${code.removeSuffix("_REQUIRED").lowercase().replace('_', ' ')}."))
        }
        if (content.securityImpact.isBlank()) add(DesignFinding("SECURITY_IMPACT_REQUIRED", "Security impact must be explicit, including none."))
        if (content.complianceImpact.isBlank()) add(DesignFinding("COMPLIANCE_IMPACT_REQUIRED", "Compliance impact must be explicit, including none."))
        if (content.requirements.isEmpty()) add(DesignFinding("REQUIREMENTS_REQUIRED", "At least one exact requirement is required."))
        val directParent = parentDesigns.firstOrNull()
        if (workItem.type != ENTITY_EPIC && directParent == null) {
            add(DesignFinding("PARENT_DESIGN_REQUIRED", "The direct parent must have an admitted design before this design can be admitted."))
        }
        val validParentIds = directParent?.content?.requirements?.mapTo(linkedSetOf()) { it.requirementId }.orEmpty()
        val allocatedParentIds = content.requirements.flatMapTo(linkedSetOf()) { it.parentRequirementIds }
        if (directParent != null && !allocatedParentIds.containsAll(validParentIds)) {
            add(
                DesignFinding(
                    "PARENT_REQUIREMENT_UNALLOCATED",
                    "Every direct-parent requirement must be allocated to at least one child requirement.",
                )
            )
        }
        content.requirements.forEach { requirement ->
            when {
                workItem.type == ENTITY_EPIC && requirement.parentRequirementIds.isNotEmpty() -> add(
                    DesignFinding("SYSTEM_REQUIREMENT_HAS_PARENT", "System requirements cannot name a parent requirement.", requirement.requirementId)
                )
                workItem.type != ENTITY_EPIC && requirement.parentRequirementIds.isEmpty() -> add(
                    DesignFinding("PARENT_TRACE_REQUIRED", "The requirement must trace to at least one direct parent requirement.", requirement.requirementId)
                )
                workItem.type != ENTITY_EPIC && requirement.parentRequirementIds.any { it !in validParentIds } -> add(
                    DesignFinding("PARENT_TRACE_INVALID", "The requirement references a requirement outside the admitted direct-parent design.", requirement.requirementId)
                )
            }
            if (requirement.criteria.isEmpty()) {
                add(DesignFinding("ACCEPTANCE_PATH_REQUIRED", "Every requirement needs an acceptance criterion or human gate.", requirement.requirementId))
            }
            requirement.criteria.forEach { criterion ->
                val absence = criterion.verifiesAbsenceOf
                if (absence != null && (criterion.gate != CRITERION_AUTOMATED ||
                    absence.length !in 1..200 || absence.any(Char::isISOControl))
                ) add(DesignFinding("INVALID_ABSENCE_CONTROL",
                    "An absence check requires a bounded capability and automated verification.", requirement.requirementId))
                if (criterion.gate !in setOf(CRITERION_AUTOMATED, CRITERION_HUMAN)) {
                    add(DesignFinding("CRITERION_GATE_INVALID", "Criterion gate must be AUTOMATED or HUMAN.", requirement.requirementId))
                } else if (criterion.description.isBlank() || criterion.gate == CRITERION_AUTOMATED && criterion.verification.isBlank()) {
                    add(DesignFinding("CRITERION_INCOMPLETE", "Automated criteria require an exact verification; all criteria require a description.", requirement.requirementId))
                }
            }
        }
    }

    private fun compileAcceptanceContract(
        design: DesignRevision,
        parentDesigns: List<DesignRevision>,
        compiledAt: String,
    ): AcceptanceContract {
        val criteria = design.content.requirements.flatMap { requirement ->
            requirement.criteria.mapIndexed { index, criterion ->
                ContractCriterion(
                    criterionId = "${requirement.requirementId}:C${index + 1}",
                    requirementId = requirement.requirementId,
                    description = criterion.description,
                    verification = criterion.verification,
                    gate = criterion.gate,
                    verifiesAbsenceOf = criterion.verifiesAbsenceOf,
                )
            }
        }
        val unsigned = AcceptanceContract(
            contractId = nextAcceptanceContractId,
            design = design.reference(),
            parentDesigns = parentDesigns.map { it.reference() },
            inheritedRequirementIds = parentDesigns.flatMap { parent ->
                parent.content.requirements.map { it.requirementId }
            }.distinct(),
            criteria = criteria,
            compiledAt = compiledAt,
            hash = "",
        )
        return unsigned.copy(hash = acceptanceContractHash(unsigned))
    }

    private fun DesignRevision.reference(): DesignAuthorityReference =
        DesignAuthorityReference(workItemId, designId, revision, hash)

    private fun designRevisionHash(
        designId: Long,
        revision: Int,
        workItem: WorkspaceEntity,
        level: String,
        content: DesignSubmission,
        actor: String,
        createdAt: String,
        correctionRequestId: Long? = null,
    ): String = stagedPlanHash(
        "$designId:$revision:${workItem.id}:${workItem.type}:$level:$actor:$createdAt:${Json.encodeToString(content)}" +
            correctionRequestId?.let { ":correction-request:$it" }.orEmpty()
    )

    private fun acceptanceContractHash(contract: AcceptanceContract): String = stagedPlanHash(
        Json.encodeToString(contract.copy(hash = ""))
    )

    private fun designDecisionHash(
        decisionId: Long,
        designId: Long,
        status: String,
        reviewer: String,
        decidedAt: String,
        findings: List<DesignFinding>,
        contract: AcceptanceContract?,
    ): String = stagedPlanHash(
        "$decisionId:$designId:$status:$reviewer:$decidedAt:${Json.encodeToString(findings)}:" +
            Json.encodeToString<AcceptanceContract?>(contract)
    )

    private fun designRevisions(): List<DesignRevision> = designGovernanceEvents.mapNotNull { it.design }

    private fun designDecisions(): List<DesignAdmissionDecision> = designGovernanceEvents.mapNotNull { it.decision }

    private fun governanceActivation(projectId: Int): ProjectGovernanceActivation? =
        designGovernanceEvents.mapNotNull { it.activation }.singleOrNull { it.projectId == projectId }

    private fun latestAdmittedDesign(workItemId: Int): DesignRevision? {
        val admittedIds = designDecisions().filter { it.status == DESIGN_STATUS_ADMITTED }.mapTo(hashSetOf()) { it.designId }
        return designRevisions().lastOrNull { it.workItemId == workItemId && it.designId in admittedIds }
    }

    private fun currentAcceptanceContract(workItem: WorkspaceEntity): AcceptanceContract? {
        val design = latestAdmittedDesign(workItem.id) ?: return null
        val contract = designDecisions().singleOrNull {
            it.designId == design.designId && it.status == DESIGN_STATUS_ADMITTED
        }?.contract ?: return null
        val currentParents = governingParentDesigns(workItem).map { it.reference() }
        return contract.takeIf { it.design == design.reference() && it.parentDesigns == currentParents }
    }

    private fun governingParentDesigns(workItem: WorkspaceEntity): List<DesignRevision> = when (workItem.type) {
        ENTITY_EPIC -> emptyList()
        ENTITY_STORY -> listOfNotNull(latestAdmittedDesign(workItem.parentId))
        ENTITY_TASK, ENTITY_BUG -> {
            val story = committedEntity(workItem.parentId, ENTITY_STORY)
            val epic = story?.let { committedEntity(it.parentId, ENTITY_EPIC) }
            listOfNotNull(story?.let { latestAdmittedDesign(it.id) }, epic?.let { latestAdmittedDesign(it.id) })
        }
        else -> emptyList()
    }

    private fun designRevisionViews(): List<DesignRevisionView> {
        val decisions = designDecisions().associateBy { it.designId }
        val latestAdmittedByItem = designRevisions().groupBy { it.workItemId }.mapValues { (_, designs) ->
            designs.lastOrNull { decisions[it.designId]?.status == DESIGN_STATUS_ADMITTED }?.designId
        }
        return designRevisions().map { design ->
            val decision = decisions[design.designId]
            val status = when {
                decision == null -> DESIGN_STATUS_CANDIDATE
                decision.status == DESIGN_STATUS_ADMITTED && latestAdmittedByItem[design.workItemId] != design.designId -> DESIGN_STATUS_SUPERSEDED
                else -> decision.status
            }
            DesignRevisionView(design, status, decision)
        }
    }

    private fun projectGovernanceViews(): List<ProjectGovernanceView> =
        designGovernanceEvents.mapNotNull { it.activation }.map { activation ->
            ProjectGovernanceView(activation, governanceFindings(activation.projectId))
        }

    private fun governanceFindings(projectId: Int): List<DesignFinding> {
        val project = committedEntity(projectId, ENTITY_PROJECT) ?: return emptyList()
        return entities.take(committedEntityCount).filter { entity ->
            projectFor(entity)?.id == project.id && entity.type in setOf(ENTITY_EPIC, ENTITY_STORY, ENTITY_TASK, ENTITY_BUG)
        }.mapNotNull { entity ->
            when {
                latestAdmittedDesign(entity.id) == null -> DesignFinding(
                    "DESIGN_NOT_ADMITTED",
                    "${typeLabel(entity.type)} ${entity.id} has no admitted design.",
                )
                currentAcceptanceContract(entity) == null -> DesignFinding(
                    "DESIGN_AUTHORITY_STALE",
                    "${typeLabel(entity.type)} ${entity.id} must be readmitted against the current parent designs.",
                )
                else -> null
            }
        }
    }

    private fun projectFor(entity: WorkspaceEntity): WorkspaceEntity? = when (entity.type) {
        ENTITY_PROJECT -> entity
        ENTITY_EPIC -> committedEntity(entity.parentId, ENTITY_PROJECT)
        ENTITY_STORY -> committedEntity(entity.parentId, ENTITY_EPIC)?.let { committedEntity(it.parentId, ENTITY_PROJECT) }
        ENTITY_TASK, ENTITY_BUG -> committedEntity(entity.parentId, ENTITY_STORY)
            ?.let { committedEntity(it.parentId, ENTITY_EPIC) }
            ?.let { committedEntity(it.parentId, ENTITY_PROJECT) }
        else -> null
    }

    private fun requirementLevel(workItemType: Int): String = when (workItemType) {
        ENTITY_EPIC -> "SYSTEM"
        ENTITY_STORY -> "SUBSYSTEM"
        ENTITY_TASK, ENTITY_BUG -> "IMPLEMENTATION"
        else -> error("Unsupported design work item type $workItemType")
    }

    private fun designGovernanceFailure(status: DesignGovernanceStatus): DesignGovernanceResult =
        DesignGovernanceResult(status, snapshot(MESSAGE_READY))

    private fun projectGenesisFailure(status: ProjectGenesisStatus): ProjectGenesisResult =
        ProjectGenesisResult(status, snapshot(MESSAGE_READY))

    private fun validateRunReplacements() {
        workflowRuns.groupBy { it.context.workItemId }.values.forEach { runs ->
            runs.sortedBy { it.runId }.dropLast(1).forEach { prior ->
                require(runState(prior.runId) == RUN_STATE_CANCELLED) {
                    "Work item ${prior.context.workItemId} has overlapping workflow runs"
                }
            }
        }
    }

    private fun completionEpisode(
        run: WorkflowRun,
        revision: String,
        evidence: List<EvidenceRecord>,
        judgments: List<CriterionJudgment>,
        recordedAt: String,
    ): WorkEpisode {
        val attempts = eventsFor(run.runId).mapNotNull { it.attempt }
        val failedApproaches = buildList {
            attempts.filterNot { it.successful }.forEach { add("${it.description}: ${it.outcome}") }
            eventsFor(run.runId).mapNotNull { it.evidence }.filterNot { it.passed }.forEach { add(it.summary) }
        }
        val resolution = attempts.lastOrNull { it.successful }?.outcome
            ?: evidence.firstOrNull { it.kind == "SOURCE_DIFF" }?.summary
            ?: "Completed the resolved workflow evidence contract."
        return WorkEpisode(
            episodeId = workflowMemory.nextEpisodeId(),
            projectId = run.context.projectId,
            workItemType = run.context.workItemType,
            workflowId = run.workflow.id,
            title = run.context.title,
            problem = run.context.content.ifBlank { run.context.title },
            failedApproaches = failedApproaches,
            resolution = resolution,
            evidenceSummary = buildList {
                evidence.sortedBy { it.kind }.forEach { add("${it.kind}: ${it.summary}") }
                judgments.sortedBy { it.criterionId }.forEach {
                    add("${it.criterionId}: approved by ${it.approver} - ${it.rationale}")
                }
            }.joinToString(" | "),
            sourceRevision = revision,
            recordedAt = recordedAt,
        )
    }

    private fun appendWorkflowEvent(event: WorkflowEvent): Boolean = try {
        workflowMemory.appendEvent(event)
        workflowEvents += event
        nextEventId++
        true
    } catch (_: Exception) {
        false
    }

    private fun eventsFor(runId: Long): List<WorkflowEvent> = workflowEvents.filter { it.runId == runId }

    private data class GateSatisfaction(
        val satisfiedCount: Int,
        val evidence: List<EvidenceRecord>,
        val judgments: List<CriterionJudgment>,
    )

    private fun gateSatisfaction(
        run: WorkflowRun,
        revision: String,
        pendingEvidence: EvidenceRecord? = null,
        pendingJudgment: CriterionJudgment? = null,
    ): GateSatisfaction {
        val events = eventsFor(run.runId)
        val evidence = (events.mapNotNull { it.evidence } + listOfNotNull(pendingEvidence))
            .filter { it.revision == revision }
            .groupBy { it.kind }
            .mapValues { (_, records) -> records.maxBy { it.evidenceId } }
        val judgments = (events.mapNotNull { it.judgment } + listOfNotNull(pendingJudgment))
            .filter { it.revision == revision }
            .groupBy { it.criterionId }
            .mapValues { (_, records) -> records.maxBy { it.judgmentId } }
        val satisfiedEvidence = mutableListOf<EvidenceRecord>()
        val satisfiedJudgments = mutableListOf<CriterionJudgment>()
        deliveryStep(run).evidenceContract.requirements.forEach { requirement ->
            if (requirement.gate == CRITERION_HUMAN) {
                judgments[requirement.criterionId]?.takeIf { it.approved }?.let(satisfiedJudgments::add)
            } else {
                evidence[requirement.kind]?.takeIf { it.passed }?.let(satisfiedEvidence::add)
            }
        }
        return GateSatisfaction(
            satisfiedEvidence.size + satisfiedJudgments.size,
            satisfiedEvidence,
            satisfiedJudgments,
        )
    }

    private fun runState(runId: Long): String {
        val events = eventsFor(runId)
        val latestDecision = events.mapNotNull { it.decision }.lastOrNull()
        if (latestDecision != null) {
            if (!latestDecision.accepted && latestDecision.toState == RUN_STATE_DONE) {
                return RUN_STATE_EVIDENCE_BLOCKED
            }
            return latestDecision.toState
        }
        return if (events.any { it.evidence != null }) RUN_STATE_EVIDENCE_PENDING else RUN_STATE_CONTEXT_READY
    }

    private fun deliveryStep(run: WorkflowRun): WorkflowStepDefinition =
        run.workflow.stepDefinitions.singleOrNull()
            ?: DefaultDeliveryWorkflow.resolve(
                run.context.workItemType,
                run.workDefinition,
                run.context.acceptanceContract,
            ).stepDefinitions.single()

    @Synchronized
    internal fun currentPurposeObjective(runId: Long, planHash: String, active: List<Int>? = null) =
        workflowRuns.singleOrNull { it.runId == runId }?.let { run ->
            if (eventsFor(runId).none { it.purposeObservations.isNotEmpty() }) null
            else runView(run).currentPurposeObjective(planHash, active)
        }

    private fun runView(run: WorkflowRun): WorkflowRunView {
        val events = eventsFor(run.runId)
        return WorkflowRunView(
            runId = run.runId,
            createdAt = run.createdAt,
            state = runState(run.runId),
            context = run.context,
            workflow = run.workflow,
            evidence = events.mapNotNull { it.evidence },
            attempts = events.mapNotNull { it.attempt },
            decisions = events.mapNotNull { it.decision },
            workDefinition = run.workDefinition,
            judgments = events.mapNotNull { it.judgment },
            criterionGates = criterionGateViews(run),
            conversationCommand = run.conversationCommand,
            purposeObservations = events.flatMap { it.purposeObservations },
            purposeContract = run.context.purposeContractHash?.let { completionAuthority?.contract(it) },
            purposeReviews = if (events.none { it.purposeObservations.isNotEmpty() }) emptyList() else
                completionAuthority?.events().orEmpty().mapNotNull { it.acceptance }.filter { it.runId == run.runId },
        )
    }

    private fun criterionGateViews(run: WorkflowRun): List<CriterionGateView> {
        val events = eventsFor(run.runId)
        val completion = events.mapNotNull { it.decision }.lastOrNull { it.signal == SIGNAL_COMPLETED }
        val completionEvidenceIds = completion?.evidenceIds?.toSet().orEmpty()
        val completionJudgmentIds = completion?.judgmentIds?.toSet().orEmpty()
        val completionEvidence = events.mapNotNull { it.evidence }.filter { it.evidenceId in completionEvidenceIds }
        val completionJudgments = events.mapNotNull { it.judgment }.filter { it.judgmentId in completionJudgmentIds }
        val latestAuthority = events.mapNotNull { event ->
            event.evidence?.let { event.eventId to it.revision }
                ?: event.judgment?.let { event.eventId to it.revision }
        }.maxByOrNull { it.first }
        val revision = completionEvidence.firstOrNull()?.revision
            ?: completionJudgments.firstOrNull()?.revision
            ?: latestAuthority?.second
        val evidence = if (completion != null) {
            completionEvidence.associateBy { it.kind }
        } else {
            events.mapNotNull { it.evidence }.filter { it.revision == revision }.associateBy { it.kind }
        }
        val judgments = if (completion != null) {
            completionJudgments.associateBy { it.criterionId }
        } else {
            events.mapNotNull { it.judgment }.filter { it.revision == revision }.associateBy { it.criterionId }
        }
        return deliveryStep(run).evidenceContract.requirements.mapNotNull { requirement ->
            val criterionId = requirement.criterionId ?: return@mapNotNull null
            val judgment = judgments[criterionId]
            val record = evidence[requirement.kind]
            val status = when {
                requirement.gate == CRITERION_HUMAN && judgment?.approved == true -> "PASSED"
                requirement.gate == CRITERION_HUMAN && judgment != null -> "REJECTED"
                requirement.gate != CRITERION_HUMAN && record?.passed == true -> "PASSED"
                requirement.gate != CRITERION_HUMAN && record != null -> "REJECTED"
                else -> "PENDING"
            }
            CriterionGateView(
                criterionId = criterionId,
                requirementId = requireNotNull(requirement.requirementId),
                kind = requirement.kind,
                gate = requireNotNull(requirement.gate),
                description = requirement.description,
                verification = requirement.verification.orEmpty(),
                status = status,
                revision = revision,
                authorityEventId = judgment?.judgmentId ?: record?.evidenceId,
            )
        }
    }

    private fun workflowFailure(status: WorkflowStartStatus, message: String): WorkflowStartResult {
        workflowMessage = message
        return WorkflowStartResult(status, snapshot(MESSAGE_WORKFLOW_START))
    }

    private fun definitionFailure(status: WorkDefinitionStatus, message: String): WorkDefinitionResult {
        workflowMessage = message
        return WorkDefinitionResult(status, snapshot(MESSAGE_WORK_DEFINITION), message)
    }

    private fun collaborationFailure(
        status: DefinitionCollaborationStatus,
        message: String,
    ): DefinitionCollaborationResult {
        workflowMessage = message
        return DefinitionCollaborationResult(status, snapshot(MESSAGE_DEFINITION_COLLABORATION), diagnostic = message)
    }

    private fun definitionFailureFromCollaboration(result: DefinitionCollaborationResult): WorkDefinitionResult {
        val status = when (result.status) {
            DefinitionCollaborationStatus.WORK_ITEM_NOT_FOUND,
            DefinitionCollaborationStatus.PROPOSAL_NOT_FOUND -> WorkDefinitionStatus.WORK_ITEM_NOT_FOUND
            DefinitionCollaborationStatus.WORKFLOW_ALREADY_STARTED -> WorkDefinitionStatus.WORKFLOW_ALREADY_STARTED
            DefinitionCollaborationStatus.INVALID_RECORD -> WorkDefinitionStatus.INVALID_DEFINITION
            DefinitionCollaborationStatus.STORAGE_UNAVAILABLE -> WorkDefinitionStatus.STORAGE_UNAVAILABLE
            DefinitionCollaborationStatus.RECORDED -> WorkDefinitionStatus.STORAGE_UNAVAILABLE
        }
        return WorkDefinitionResult(status, result.snapshot, result.diagnostic)
    }

    private fun normalizeDefinition(submission: WorkDefinitionSubmission): WorkDefinitionSubmission = submission.copy(
        requestedOutcome = submission.requestedOutcome.trim(),
        currentBehavior = submission.currentBehavior.trim(),
        requiredBehavior = submission.requiredBehavior.trim(),
        scope = submission.scope.map(String::trim),
        nonGoals = submission.nonGoals.map(String::trim),
        constraints = submission.constraints.map(String::trim),
        acceptanceCriteria = submission.acceptanceCriteria.map {
            it.copy(description = it.description.trim(), verification = it.verification.trim())
        },
        unresolvedQuestions = submission.unresolvedQuestions.map(String::trim),
        proposedSplitTitles = submission.proposedSplitTitles.map(String::trim),
        reproduction = submission.reproduction.trim(),
        regressionCriterion = submission.regressionCriterion.trim(),
        repositoryEvidenceSelectors = submission.repositoryEvidenceSelectors.map { selector ->
            selector.copy(
                selectorId = selector.selectorId.trim(),
                pathGlobs = selector.pathGlobs.map(String::trim),
                contentLiterals = selector.contentLiterals.map(String::trim),
                contentMatch = selector.contentMatch.trim(),
                selection = selector.selection.trim(),
                affinitySelectorId = selector.affinitySelectorId.trim(),
            )
        },
        repositoryCoordinates = submission.repositoryCoordinates.map { coordinate ->
            coordinate.copy(
                coordinateId = coordinate.coordinateId.trim(),
                path = coordinate.path.trim(),
            )
        },
    )

    private fun validDefinitionSize(definition: WorkDefinitionSubmission): Boolean {
        val collections = listOf(
            definition.scope,
            definition.nonGoals,
            definition.constraints,
            definition.unresolvedQuestions,
            definition.proposedSplitTitles,
        )
        val scalarValues = listOf(
            definition.requestedOutcome,
            definition.currentBehavior,
            definition.requiredBehavior,
            definition.reproduction,
            definition.regressionCriterion,
        )
        return collections.all { it.size <= MAX_DEFINITION_ENTRIES && it.all { value -> value.length <= MAX_DEFINITION_TEXT } } &&
            scalarValues.all { it.length <= MAX_DEFINITION_TEXT } &&
            definition.acceptanceCriteria.size <= MAX_DEFINITION_ENTRIES &&
            definition.acceptanceCriteria.all {
                it.description.length <= MAX_DEFINITION_TEXT && it.verification.length <= MAX_DEFINITION_TEXT
            } && validRepositoryEvidenceSelectors(definition) && validRepositoryCoordinates(definition)
    }

    private fun validRepositoryEvidenceSelectors(definition: WorkDefinitionSubmission): Boolean {
        val selectors = definition.repositoryEvidenceSelectors
        if (selectors.size > MAX_DEFINITION_ENTRIES || selectors.map { it.selectorId }.distinct().size != selectors.size) return false
        val byId = selectors.associateBy { it.selectorId }
        return selectors.all { selector ->
            selector.selectorId.isNotBlank() && selector.selectorId.length <= MAX_SELECTOR_ID &&
                selector.scopeIndexes.isNotEmpty() && selector.scopeIndexes.distinct().size == selector.scopeIndexes.size &&
                selector.scopeIndexes.all { it in definition.scope.indices } &&
                selector.pathGlobs.isNotEmpty() &&
                selector.pathGlobs.all(::validRepositoryGlob) &&
                selector.contentLiterals.size <= MAX_DEFINITION_ENTRIES &&
                selector.contentLiterals.all { it.isNotBlank() && it.length <= MAX_SELECTOR_LITERAL } &&
                selector.contentMatch in setOf(REPOSITORY_EVIDENCE_MATCH_ANY, REPOSITORY_EVIDENCE_MATCH_ALL) &&
                selector.selection in setOf(REPOSITORY_EVIDENCE_ALL_MATCHES, REPOSITORY_EVIDENCE_AFFINE_TEST) &&
                if (selector.selection == REPOSITORY_EVIDENCE_AFFINE_TEST) {
                    selector.affinitySelectorId != selector.selectorId &&
                        byId[selector.affinitySelectorId]?.selection == REPOSITORY_EVIDENCE_ALL_MATCHES
                } else {
                    selector.affinitySelectorId.isEmpty()
                }
        }
    }

    private fun validRepositoryCoordinates(definition: WorkDefinitionSubmission): Boolean {
        val coordinates = definition.repositoryCoordinates
        return coordinates.map { it.coordinateId }.distinct().size == coordinates.size &&
            coordinates.all { coordinate ->
                coordinate.coordinateId.isNotBlank() && coordinate.coordinateId.length <= MAX_SELECTOR_ID &&
                    coordinate.path.isNotBlank() && coordinate.path.length <= MAX_SELECTOR_GLOB &&
                    validRepositoryGlob(coordinate.path) &&
                    coordinate.path.none { it in "*?[]{}" } &&
                    coordinate.scopeIndexes.isNotEmpty() &&
                    coordinate.scopeIndexes.distinct().size == coordinate.scopeIndexes.size &&
                    coordinate.scopeIndexes.all { it in definition.scope.indices }
            }
    }

    private fun validRepositoryGlob(value: String): Boolean {
        val segments = value.replace('\\', '/').split('/')
        return value.isNotBlank() && value.length <= MAX_SELECTOR_GLOB && !value.startsWith('/') &&
            segments.none { it == ".." || it.isEmpty() } &&
            runCatching { FileSystems.getDefault().getPathMatcher("glob:$value") }.isSuccess
    }

    private fun definitionRevisionFields(before: WorkDefinitionSubmission, after: WorkDefinitionSubmission): Int =
        listOf(
            before.requestedOutcome != after.requestedOutcome,
            before.currentBehavior != after.currentBehavior,
            before.requiredBehavior != after.requiredBehavior,
            before.scope != after.scope,
            before.nonGoals != after.nonGoals,
            before.constraints != after.constraints,
            before.acceptanceCriteria != after.acceptanceCriteria,
            before.unresolvedQuestions != after.unresolvedQuestions,
            before.proposedSplitTitles != after.proposedSplitTitles,
            before.reproduction != after.reproduction,
            before.regressionCriterion != after.regressionCriterion,
            before.repositoryEvidenceSelectors != after.repositoryEvidenceSelectors,
            before.repositoryCoordinates != after.repositoryCoordinates,
        ).count { it }

    private fun circuitRevisionFields(before: StagedDeliveryPlanSubmission, after: StagedDeliveryPlan): Int {
        val beforeStages = before.stages
        return listOf(
            before.title.trim() != after.title,
            beforeStages.size != after.stages.size,
            beforeStages.map { it.stageId.trim() } != after.stages.map { it.stageId },
            beforeStages.map { it.title.trim() } != after.stages.map { it.title },
            beforeStages.map { it.executionWorkflowId.trim() to it.executionWorkflowVersion } !=
                after.stages.map { it.executionWorkflowId to it.executionWorkflowVersion },
            beforeStages.flatMap { it.nodes }.map { it.nodeId.trim() to it.workItemId } !=
                after.stages.flatMap { it.nodes }.map { it.nodeId to it.workItemId },
            beforeStages.flatMap { it.nodes }.map { it.dependsOn.map(String::trim) } !=
                after.stages.flatMap { it.nodes }.map { it.dependsOn },
            beforeStages.flatMap { it.nodes }.map { it.consumes } != after.stages.flatMap { it.nodes }.map { it.consumes },
            beforeStages.flatMap { it.nodes }.map { it.produces } != after.stages.flatMap { it.nodes }.map { it.produces },
        ).count { it }
    }

    private fun normalizedPlanStages(submission: StagedDeliveryPlanSubmission): List<StagedPlanStage>? {
        val scope = committedEntity(submission.scopeId) ?: return null
        if (
            scope.type !in setOf(ENTITY_EPIC, ENTITY_STORY) ||
            submission.title.isBlank() || submission.title.length > MAX_PLAN_TEXT ||
            submission.stages.isEmpty() || submission.stages.size > MAX_PLAN_STAGES
        ) return null
        val stageIds = submission.stages.map { it.stageId.trim() }
        if (stageIds.any { !it.matches(PLAN_ID) } || stageIds.distinct().size != stageIds.size) return null
        val submittedNodes = submission.stages.flatMap { it.nodes }
        if (
            submittedNodes.isEmpty() || submittedNodes.size > MAX_PLAN_NODES ||
            submittedNodes.map { it.nodeId.trim() }.distinct().size != submittedNodes.size ||
            submittedNodes.map { it.workItemId }.distinct().size != submittedNodes.size ||
            (scope.type == ENTITY_EPIC && submittedNodes.any { it.consumes.isNotEmpty() || it.produces.isNotEmpty() })
        ) return null
        val nodeStage = buildMap {
            submission.stages.forEachIndexed { index, stage ->
                if (stage.nodes.isEmpty() || stage.nodes.size > 26) return null
                stage.nodes.forEach { node ->
                    val nodeId = node.nodeId.trim()
                    if (!nodeId.matches(PLAN_ID)) return null
                    put(nodeId, index + 1)
                }
            }
        }
        val submittedById = submittedNodes.associateBy { it.nodeId.trim() }
        return submission.stages.mapIndexed { stageIndex, submittedStage ->
            val ordinal = stageIndex + 1
            val stageTitle = submittedStage.title.trim()
            val workflowId = submittedStage.executionWorkflowId.trim()
            if (
                stageTitle.isBlank() || stageTitle.length > MAX_PLAN_TEXT ||
                StageExecutionWorkflowRegistry.resolve(workflowId, submittedStage.executionWorkflowVersion) == null ||
                (workflowId == "integration-v1" && submittedStage.nodes.size != 1)
            ) return null
            val nodes = submittedStage.nodes.mapIndexed { nodeIndex, submittedNode ->
                val nodeId = submittedNode.nodeId.trim()
                val workItem = committedEntity(submittedNode.workItemId) ?: return null
                val validChild = workItem.parentId == scope.id && when (scope.type) {
                    ENTITY_EPIC -> workItem.type == ENTITY_STORY
                    ENTITY_STORY -> workItem.type in setOf(ENTITY_TASK, ENTITY_BUG)
                    else -> false
                }
                if (!validChild) return null
                val dependencies = submittedNode.dependsOn.map(String::trim)
                if (
                    dependencies.size > MAX_PLAN_EDGES_PER_NODE ||
                    dependencies.distinct().size != dependencies.size || dependencies.any { it == nodeId } ||
                    submittedNode.consumes.size > MAX_PLAN_ARTIFACTS_PER_NODE ||
                    submittedNode.produces.size > MAX_PLAN_ARTIFACTS_PER_NODE
                ) return null
                val dependencyStages = dependencies.map { dependency -> nodeStage[dependency] ?: return null }
                if (dependencyStages.any { it >= ordinal }) return null
                val priorStageAllowsSettledTransition = ordinal > 1 &&
                    StageExecutionWorkflowRegistry.resolve(
                        submission.stages[ordinal - 2].executionWorkflowId.trim(),
                        submission.stages[ordinal - 2].executionWorkflowVersion,
                    )?.exitPolicy == "ALL_STAGE_NODES_SETTLED"
                if (
                    (dependencyStages.maxOrNull()?.plus(1) ?: 1) != ordinal &&
                    !(dependencies.isEmpty() && priorStageAllowsSettledTransition)
                ) return null
                val produces = submittedNode.produces.map { artifact ->
                    artifact.copy(
                        kind = artifact.kind.trim(),
                        name = artifact.name.trim(),
                        evidenceKind = artifact.evidenceKind.trim(),
                    )
                }
                val validEvidenceKinds = if (workItem.type in setOf(ENTITY_TASK, ENTITY_BUG)) {
                    DefaultDeliveryWorkflow.resolve(
                        workItem.type,
                        workDefinitions.lastOrNull { it.workItemId == workItem.id },
                    ).evidenceContract.requirements.mapTo(linkedSetOf()) { it.kind }
                } else {
                    emptySet()
                }
                if (
                    produces.any {
                        it.kind.isBlank() || it.name.isBlank() ||
                            it.kind.length > MAX_PLAN_TEXT || it.name.length > MAX_PLAN_TEXT ||
                            it.evidenceKind !in validEvidenceKinds
                    } ||
                    produces.map { it.kind }.distinct().size != produces.size
                ) return null
                val consumes = submittedNode.consumes.map { requirement ->
                    requirement.copy(producerNodeId = requirement.producerNodeId.trim(), kind = requirement.kind.trim())
                }
                if (consumes.distinct().size != consumes.size || consumes.any { requirement ->
                        requirement.producerNodeId !in dependencies || requirement.kind.isBlank() ||
                            submittedById[requirement.producerNodeId]?.produces?.none {
                                it.kind.trim() == requirement.kind
                            } != false
                    }
                ) return null
                StagedPlanNode(
                    nodeId = nodeId,
                    label = "$ordinal${('a'.code + nodeIndex).toChar()}",
                    workItemId = workItem.id,
                    dependsOn = dependencies,
                    consumes = consumes,
                    produces = produces,
                )
            }
            StagedPlanStage(
                stageId = submittedStage.stageId.trim(),
                ordinal = ordinal,
                title = stageTitle,
                executionWorkflowId = workflowId,
                executionWorkflowVersion = submittedStage.executionWorkflowVersion,
                nodes = nodes,
            )
        }
    }

    private fun directPlanChildren(scope: WorkspaceEntity): List<WorkspaceEntity> = entities.take(committedEntityCount)
        .filter { child ->
            child.parentId == scope.id && when (scope.type) {
                ENTITY_EPIC -> child.type == ENTITY_STORY
                ENTITY_STORY -> child.type in setOf(ENTITY_TASK, ENTITY_BUG)
                else -> false
            }
        }

    private fun stageSubmission(stage: StagedPlanStage): StagedPlanStageSubmission = StagedPlanStageSubmission(
        stageId = stage.stageId,
        title = stage.title,
        executionWorkflowId = stage.executionWorkflowId,
        executionWorkflowVersion = stage.executionWorkflowVersion,
        nodes = stage.nodes.map { node ->
            StagedPlanNodeSubmission(
                nodeId = node.nodeId,
                workItemId = node.workItemId,
                dependsOn = node.dependsOn,
                consumes = node.consumes,
                produces = node.produces,
            )
        },
    )

    private fun activeStagedPlan(scopeId: Int): StagedDeliveryPlan? = stagedPlans.lastOrNull { it.scopeId == scopeId }

    private fun planNodeStarted(workItemId: Int): Boolean {
        val workItem = committedEntity(workItemId) ?: return false
        return when (workItem.type) {
            ENTITY_TASK, ENTITY_BUG -> workflowRuns.lastOrNull { it.context.workItemId == workItem.id }
                ?.let { runState(it.runId) != RUN_STATE_CANCELLED } == true
            ENTITY_STORY -> directPlanChildren(workItem).any { planNodeStarted(it.id) }
            else -> false
        }
    }

    private fun planNodeComplete(workItemId: Int): Boolean {
        val workItem = committedEntity(workItemId) ?: return false
        return when (workItem.type) {
            ENTITY_TASK, ENTITY_BUG -> workflowRuns.lastOrNull { it.context.workItemId == workItem.id }
                ?.let { runState(it.runId) == RUN_STATE_DONE } == true
            ENTITY_STORY -> directPlanChildren(workItem).takeIf { it.isNotEmpty() }
                ?.all { planNodeSettled(it.id) } == true
            else -> false
        }
    }

    private fun planNodeCancelled(workItemId: Int): Boolean {
        val workItem = committedEntity(workItemId) ?: return false
        return when (workItem.type) {
            ENTITY_TASK, ENTITY_BUG -> workflowRuns.lastOrNull { it.context.workItemId == workItem.id }
                ?.let { runState(it.runId) == RUN_STATE_CANCELLED } == true
            ENTITY_STORY -> directPlanChildren(workItem).takeIf { it.isNotEmpty() }
                ?.all { planNodeCancelled(it.id) } == true
            else -> false
        }
    }

    private fun planNodeSettled(workItemId: Int): Boolean =
        planNodeComplete(workItemId) || planNodeCancelled(workItemId)

    private fun stagedPlanBlockReason(workItem: WorkspaceEntity): String? {
        val story = committedEntity(workItem.parentId, ENTITY_STORY) ?: return null
        val epic = committedEntity(story.parentId, ENTITY_EPIC) ?: return null
        return listOf(epic.id to story.id, story.id to workItem.id).firstNotNullOfOrNull { (scopeId, memberId) ->
            val plan = activeStagedPlan(scopeId) ?: return@firstNotNullOfOrNull null
            val nodes = plan.stages.flatMap { it.nodes }
            val node = nodes.firstOrNull { it.workItemId == memberId }
                ?: return@firstNotNullOfOrNull "This work item is not included in the active staged delivery circuit."
            stagedPlanNodeBlockReason(plan, node)
        }
    }

    private fun stagedPlanNodeBlockReason(plan: StagedDeliveryPlan, node: StagedPlanNode): String? {
        val scope = committedEntity(plan.scopeId)
            ?: return "The staged delivery circuit scope no longer exists."
        if (!planCoversCurrentHierarchy(plan, scope)) {
            return "The staged delivery circuit is stale because its hierarchy changed. Accept a covering revision."
        }
        val nodes = plan.stages.flatMap { it.nodes }
        val artifacts = stagedPlanArtifactInstances(plan)
        val stage = plan.stages.single { candidate -> candidate.nodes.any { it.nodeId == node.nodeId } }
        val previousStage = plan.stages.getOrNull(stage.ordinal - 2)
        if (previousStage != null) {
            val previousPolicy = requireNotNull(
                StageExecutionWorkflowRegistry.resolve(
                    previousStage.executionWorkflowId,
                    previousStage.executionWorkflowVersion,
                )
            )
            val incomplete = previousStage.nodes.filterNot {
                if (previousPolicy.exitPolicy == "ALL_STAGE_NODES_SETTLED") {
                    planNodeSettled(it.workItemId)
                } else {
                    planNodeComplete(it.workItemId)
                }
            }
            if (incomplete.isNotEmpty()) {
                return "Waiting for stage ${previousStage.ordinal} to satisfy its exit policy."
            }
            if (
                previousPolicy.exitPolicy == "ALL_STAGE_NODES_DONE_AND_OUTPUTS_ACCEPTED" &&
                previousStage.nodes.any { producer ->
                    producer.produces.any { output ->
                        artifacts.none { it.producerNodeId == producer.nodeId && it.kind == output.kind }
                    }
                }
            ) return "Waiting for stage ${previousStage.ordinal} output artifacts."
        }
        val policy = requireNotNull(
            StageExecutionWorkflowRegistry.resolve(stage.executionWorkflowId, stage.executionWorkflowVersion)
        )
        val priorNodes = plan.stages.filter { it.ordinal < stage.ordinal }.flatMap { it.nodes }
        if (
            policy.entryPolicy in setOf("ALL_PRIOR_STAGE_NODES_DONE", "ALL_PRIOR_STAGE_OUTPUTS_ACCEPTED") &&
            priorNodes.any { prior ->
                val priorStage = plan.stages.single { candidate -> candidate.nodes.any { it.nodeId == prior.nodeId } }
                val priorPolicy = requireNotNull(
                    StageExecutionWorkflowRegistry.resolve(
                        priorStage.executionWorkflowId,
                        priorStage.executionWorkflowVersion,
                    )
                )
                if (priorPolicy.exitPolicy == "ALL_STAGE_NODES_SETTLED") {
                    !planNodeSettled(prior.workItemId)
                } else {
                    !planNodeComplete(prior.workItemId)
                }
            }
        ) return "Waiting for all prior circuit stages."
        if (
            policy.entryPolicy == "ALL_PRIOR_STAGE_OUTPUTS_ACCEPTED" &&
            priorNodes.any { producer ->
                producer.produces.any { output ->
                    artifacts.none { it.producerNodeId == producer.nodeId && it.kind == output.kind }
                }
            }
        ) return "Waiting for all prior stage output artifacts."
        val incomplete = node.dependsOn.mapNotNull { dependency -> nodes.firstOrNull { it.nodeId == dependency } }
            .filterNot { planNodeComplete(it.workItemId) }
        if (incomplete.isNotEmpty()) return incomplete.joinToString(
            prefix = "Waiting for circuit nodes ",
            postfix = ".",
        ) { it.label }
        return node.consumes.filterNot { requirement ->
            artifacts.any { it.producerNodeId == requirement.producerNodeId && it.kind == requirement.kind }
        }.takeIf { it.isNotEmpty() }?.joinToString(
            prefix = "Waiting for accepted artifacts ",
            postfix = ".",
        ) { "${it.producerNodeId}:${it.kind}" }
    }

    private fun planCoversCurrentHierarchy(plan: StagedDeliveryPlan, scope: WorkspaceEntity): Boolean =
        directPlanChildren(scope)
            .filterNot { it.type == ENTITY_BUG && it.content.startsWith(EXTERNAL_VERIFICATION_BUG_MARKER) }
            .mapTo(linkedSetOf()) { it.id } ==
            plan.stages.flatMap { it.nodes }.mapTo(linkedSetOf()) { it.workItemId }

    private fun stagedPlanArtifactInstances(plan: StagedDeliveryPlan): List<StagedPlanArtifactInstance> =
        plan.stages.flatMap { it.nodes }.flatMap { node ->
            val run = workflowRuns.lastOrNull { it.context.workItemId == node.workItemId }
                ?.takeIf { runState(it.runId) == RUN_STATE_DONE }
                ?: return@flatMap emptyList()
            val events = eventsFor(run.runId)
            val completion = events.mapNotNull { it.decision }
                .lastOrNull { it.accepted && it.toState == RUN_STATE_DONE }
                ?: return@flatMap emptyList()
            val acceptedEvidence = events.mapNotNull { it.evidence }
                .filter { it.evidenceId in completion.evidenceIds }
                .associateBy { it.kind }
            node.produces.mapNotNull { artifact ->
                val evidence = acceptedEvidence[artifact.evidenceKind] ?: return@mapNotNull null
                val evidenceHash = stagedPlanHash(
                    "${evidence.evidenceId}:${evidence.kind}:${evidence.revision}:${evidence.outputHash}:${evidence.passed}"
                )
                StagedPlanArtifactInstance(
                    producerNodeId = node.nodeId,
                    workItemId = node.workItemId,
                    kind = artifact.kind,
                    name = artifact.name,
                    workflowRunId = run.runId,
                    evidenceId = evidence.evidenceId,
                    evidenceKind = evidence.kind,
                    revision = evidence.revision,
                    outputHash = evidence.outputHash,
                    evidenceHash = evidenceHash,
                )
            }
        }

    private fun stagedPlanViews(): List<StagedDeliveryPlanView> = stagedPlans.groupBy { it.scopeId }
        .values
        .map { revisions -> revisions.maxBy { it.revision } }
        .sortedBy { it.scopeId }
        .map { plan ->
            val nodes = plan.stages.flatMap { it.nodes }
            StagedDeliveryPlanView(plan, nodes.map { node ->
                val workItem = committedEntity(node.workItemId)
                val blockReason = stagedPlanNodeBlockReason(plan, node)
                when {
                    planNodeComplete(node.workItemId) -> StagedPlanNodeView(node, PLAN_NODE_DONE)
                    planNodeCancelled(node.workItemId) -> StagedPlanNodeView(node, PLAN_NODE_CANCELLED)
                    planNodeStarted(node.workItemId) -> StagedPlanNodeView(node, PLAN_NODE_RUNNING)
                    blockReason != null -> StagedPlanNodeView(node, PLAN_NODE_BLOCKED_DEPENDENCY, blockReason)
                    workItem?.type in setOf(ENTITY_TASK, ENTITY_BUG) &&
                        workDefinitions.lastOrNull { it.workItemId == node.workItemId }?.assessment?.status != DEFINITION_READY ->
                        StagedPlanNodeView(node, PLAN_NODE_BLOCKED_DEFINITION, "The Work Definition is not READY.")
                    else -> StagedPlanNodeView(node, PLAN_NODE_ELIGIBLE)
                }
            }, stagedPlanArtifactInstances(plan))
        }

    private fun restoreCircuitDispatches(restored: List<CircuitDispatch>) {
        restored.forEachIndexed { index, dispatch ->
            require(dispatch.dispatchId == index + 1L) { "Circuit dispatch IDs must be contiguous" }
            require(dispatch.state == CIRCUIT_DISPATCH_PENDING) { "Unknown circuit dispatch state ${dispatch.state}" }
            require(dispatch.priority > 0) { "Circuit dispatch priority must be positive" }
            val plan = stagedPlans.singleOrNull { it.planId == dispatch.planId }
            require(plan?.revision == dispatch.planRevision && plan.hash == dispatch.planHash) {
                "Circuit dispatch references unknown plan authority"
            }
            val stage = plan.stages.singleOrNull { it.stageId == dispatch.stageId }
            val node = stage?.nodes?.singleOrNull { it.nodeId == dispatch.nodeId }
            require(node?.workItemId == dispatch.workItemId) { "Circuit dispatch references unknown node authority" }
            require(
                dispatch.hash == circuitDispatchHash(
                    dispatch.dispatchId,
                    plan,
                    requireNotNull(stage),
                    requireNotNull(node),
                    dispatch.state,
                    dispatch.createdAt,
                    dispatch.priority,
                    dispatch.integrationOwner,
                )
            ) { "Circuit dispatch hash mismatch" }
            circuitDispatches += dispatch
        }
        nextCircuitDispatchId = (circuitDispatches.maxOfOrNull { it.dispatchId } ?: 0L) + 1L
    }

    private fun reconcileCircuitDispatches() {
        stagedPlans.groupBy { it.scopeId }.values.map { revisions -> revisions.maxBy { it.revision } }
            .flatMap { plan -> plan.stages.map { stage -> plan to stage } }
            .flatMap { (plan, stage) -> stage.nodes.map { node -> Triple(plan, stage, node) } }
            .filter { (plan, _, node) ->
                val workItem = committedEntity(node.workItemId)
                workItem?.type in setOf(ENTITY_TASK, ENTITY_BUG) &&
                    stagedPlanNodeBlockReason(plan, node) == null &&
                    !planNodeStarted(node.workItemId) &&
                    !planNodeCancelled(node.workItemId) &&
                    workDefinitions.lastOrNull { it.workItemId == node.workItemId }?.assessment?.status == DEFINITION_READY &&
                    circuitDispatches.none { it.planId == plan.planId && it.nodeId == node.nodeId }
            }
            .forEach { (plan, stage, node) ->
                appendCircuitDispatch(plan, stage, node)
            }
    }

    private fun appendCircuitDispatch(
        plan: StagedDeliveryPlan,
        stage: StagedPlanStage,
        node: StagedPlanNode,
    ): CircuitDispatch {
        val createdAt = java.time.Instant.now().toString()
        val priority = stage.ordinal * 1_000 + stage.nodes.indexOf(node) + 1
        val integrationOwner = stage.executionWorkflowId == "integration-v1"
        val dispatch = CircuitDispatch(
            dispatchId = nextCircuitDispatchId,
            planId = plan.planId,
            planRevision = plan.revision,
            planHash = plan.hash,
            scopeId = plan.scopeId,
            stageId = stage.stageId,
            nodeId = node.nodeId,
            workItemId = node.workItemId,
            priority = priority,
            integrationOwner = integrationOwner,
            createdAt = createdAt,
            hash = circuitDispatchHash(
                nextCircuitDispatchId,
                plan,
                stage,
                node,
                CIRCUIT_DISPATCH_PENDING,
                createdAt,
                priority,
                integrationOwner,
            ),
        )
        circuitDispatchStore.append(dispatch)
        circuitDispatches += dispatch
        nextCircuitDispatchId++
        return dispatch
    }

    private fun advanceCircuitDispatches() {
        circuitDispatches.filter { dispatch ->
            dispatch.state == CIRCUIT_DISPATCH_PENDING && dispatchRun(dispatch) == null &&
                committedEntity(dispatch.workItemId)?.let(::projectFor)?.id !in projectArchives &&
                activeStagedPlan(dispatch.scopeId)?.let { it.planId == dispatch.planId && it.hash == dispatch.planHash } == true
        }.sortedWith(compareBy<CircuitDispatch> { it.priority }.thenBy { it.dispatchId }).forEach { dispatch ->
            startWorkflow(dispatch.workItemId, dispatch.dispatchId)
        }
    }

    private fun dispatchRun(dispatch: CircuitDispatch): WorkflowRun? = workflowRuns.lastOrNull {
        it.context.circuitDispatchId == dispatch.dispatchId
    }

    private fun circuitDispatchViews(): List<CircuitDispatchView> = circuitDispatches.map { dispatch ->
        val run = dispatchRun(dispatch)
        val state = run?.let {
            when (runState(it.runId)) {
                RUN_STATE_DONE -> PLAN_NODE_DONE
                RUN_STATE_CANCELLED -> RUN_STATE_CANCELLED
                else -> PLAN_NODE_RUNNING
            }
        } ?: CIRCUIT_DISPATCH_PENDING
        CircuitDispatchView(dispatch, state, run?.runId)
    }

    private fun circuitDispatchHash(
        dispatchId: Long,
        plan: StagedDeliveryPlan,
        stage: StagedPlanStage,
        node: StagedPlanNode,
        state: String,
        createdAt: String,
        priority: Int,
        integrationOwner: Boolean,
    ): String = stagedPlanHash(
        "$dispatchId:${plan.planId}:${plan.revision}:${plan.hash}:${plan.scopeId}:${stage.stageId}:${node.nodeId}:${node.workItemId}:$priority:$integrationOwner:$state:$createdAt"
    )

    private fun circuitProposalViews(): List<CircuitProposalView> = circuitProposals.map { proposal ->
        val accepted = stagedPlans.lastOrNull {
            it.sourceProposal?.proposalId == proposal.proposalId &&
                it.sourceProposal?.proposalHash == proposal.hash
        }
        CircuitProposalView(
            proposal = proposal,
            acceptedPlanId = accepted?.planId,
            acceptedUnchanged = accepted?.acceptedProposalUnchanged == true,
        )
    }

    private fun circuitProposalFailure(status: CircuitProposalStatus): CircuitProposalResult =
        CircuitProposalResult(status, snapshot(MESSAGE_STAGED_DELIVERY_PLAN))

    private fun stagedPlanFailure(status: StagedPlanStatus, message: String): StagedPlanResult {
        stagedPlanMessage = message
        return StagedPlanResult(status, snapshot(MESSAGE_STAGED_DELIVERY_PLAN))
    }

    private fun workflowMutationFailure(
        status: WorkflowMutationStatus,
        message: String,
    ): WorkflowMutationResult {
        workflowMessage = message
        return WorkflowMutationResult(status, snapshot(MESSAGE_WORKFLOW_EVENT))
    }

    private fun committedEntity(id: Int, type: Int? = null): WorkspaceEntity? = entities
        .take(committedEntityCount)
        .firstOrNull { it.id == id && (type == null || it.type == type) }

    private fun validateWorkflowHierarchy(intent: DocumentIntent): Int {
        val requiredParentType = DefaultDeliveryWorkflow.requiredParentType(intent.entityTypeId)
        if (intent.entityTypeId !in ENTITY_PROJECT..ENTITY_BUG) {
            lastWorkflowResult = WORKFLOW_UNSUPPORTED_ENTITY
            return 0
        }
        if (requiredParentType == 0) {
            lastWorkflowResult = WORKFLOW_ACCEPTED
            return 0
        }

        val requestedParentId = when (intent.entityTypeId) {
            ENTITY_EPIC -> intent.projectId
            ENTITY_STORY -> intent.epicId
            else -> intent.storyId
        }
        if (requestedParentId == 0) {
            lastWorkflowResult = WORKFLOW_PARENT_REQUIRED
            return 0
        }
        val parent = entity(requestedParentId, requiredParentType)
        if (parent == null || projectFor(parent)?.id in projectArchives) {
            lastWorkflowResult = WORKFLOW_PARENT_NOT_FOUND
            return 0
        }

        val hierarchyMatches = when (intent.entityTypeId) {
            ENTITY_STORY -> epicHierarchyMatches(parent, intent.projectId)
            ENTITY_TASK, ENTITY_BUG -> taskHierarchyMatches(parent, intent.epicId, intent.projectId)
            else -> true
        }
        lastWorkflowResult = if (hierarchyMatches) WORKFLOW_ACCEPTED else WORKFLOW_HIERARCHY_MISMATCH
        return if (hierarchyMatches) requestedParentId else 0
    }

    private fun taskHierarchyMatches(story: WorkspaceEntity, requestedEpicId: Int, requestedProjectId: Int): Boolean {
        val epic = entity(story.parentId, ENTITY_EPIC) ?: return false
        if (requestedEpicId != 0 && requestedEpicId != epic.id) return false
        val project = entity(epic.parentId, ENTITY_PROJECT) ?: return false
        return requestedProjectId == 0 || requestedProjectId == project.id
    }

    private fun epicHierarchyMatches(epic: WorkspaceEntity, requestedProjectId: Int): Boolean {
        val project = entity(epic.parentId, ENTITY_PROJECT) ?: return false
        return requestedProjectId == 0 || requestedProjectId == project.id
    }

    private fun entity(id: Int, type: Int): WorkspaceEntity? = entities.firstOrNull { it.id == id && it.type == type }

    private fun message(messageCode: Int): String = when (messageCode) {
        MESSAGE_CREATED -> "Created ${typeLabel(lastCreatedType)}: ${entities.lastOrNull()?.title.orEmpty()}"
        MESSAGE_REJECTED -> "The Architect rejected operation $lastRejectedOperation: ${planRejectionLabel(lastPlanRejectionReason)}."
        MESSAGE_OLLAMA_UNAVAILABLE -> "The configured local Ollama model is unavailable. Check the endpoint and installed model bindings."
        MESSAGE_CLARIFY -> "I could not identify both the action and item. Include project, epic, story, task, or bug plus what you want done."
        MESSAGE_UNSUPPORTED_ACTION -> "I understood the request, but this MVP currently supports creation only. Update, delete, and query actions are classified but not yet applied."
        MESSAGE_BUSY -> "The Architect is still processing the previous request. Please send this again when it completes."
        MESSAGE_WORKFLOW_PARENT_REQUIRED -> "The Default Delivery workflow requires this ${typeLabel(lastRejectedType)} to reference an existing ${typeLabel(DefaultDeliveryWorkflow.requiredParentType(lastRejectedType))} ID."
        MESSAGE_WORKFLOW_HIERARCHY -> "The Default Delivery workflow rejected the parent reference because the complete Project, Epic, and Story hierarchy does not exist or does not match."
        MESSAGE_BATCH_CREATED -> "Created $lastBatchCreatedCount governed items from the Architect plan."
        MESSAGE_STORAGE_UNAVAILABLE -> "The workspace could not be saved. No changes were applied."
        MESSAGE_REPOSITORY_BINDING -> repositoryMessage
        MESSAGE_WORKFLOW_START -> workflowMessage
        MESSAGE_WORKFLOW_EVENT -> workflowMessage
        MESSAGE_WORK_DEFINITION -> workflowMessage
        MESSAGE_DEFINITION_COLLABORATION -> workflowMessage
        MESSAGE_STAGED_DELIVERY_PLAN -> stagedPlanMessage
        else -> "Describe a project, epic, story, task, or bug to the Architect."
    }

    private fun typeLabel(entityType: Int): String = when (entityType) {
        ENTITY_PROJECT -> "PROJECT"
        ENTITY_EPIC -> "EPIC"
        ENTITY_STORY -> "STORY"
        ENTITY_TASK -> "TASK"
        ENTITY_BUG -> "BUG"
        else -> "UNKNOWN"
    }

    private fun planRejectionLabel(reason: Int): String = when (reason) {
        1 -> "unsupported action"
        2 -> "missing or unsupported entity type"
        3 -> "missing title"
        4 -> "required parent could not be resolved"
        6 -> "workflow validation failed"
        else -> "malformed operation"
    }

    private companion object {
        const val MAX_ENTITIES = 512
        const val MAX_ATTEMPT_TEXT = 4096
        const val MAX_EVIDENCE_SUMMARY = 4096
        const val MAX_PRODUCER_LENGTH = 128
        const val MAX_COMMAND_LENGTH = 2048
        const val MAX_DEFINITION_ENTRIES = 16
        const val MAX_DEFINITION_TEXT = 4096
        const val MAX_SELECTOR_ID = 128
        const val MAX_SELECTOR_GLOB = 512
        const val MAX_SELECTOR_LITERAL = 512
        const val MAX_PLAN_TEXT = 256
        const val MAX_PLAN_STAGES = 16
        const val MAX_PLAN_NODES = 26
        const val MAX_PLAN_EDGES_PER_NODE = 26
        const val MAX_PLAN_ARTIFACTS_PER_NODE = 16
        const val MAX_DESIGN_ENTRIES = 64
        const val MAX_DESIGN_REQUIREMENTS = 128
        const val MAX_DESIGN_CRITERIA = 32
        const val MAX_DESIGN_TEXT = 4096
        val PLAN_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        val REQUIREMENT_ID = Regex("[A-Z][A-Z0-9_-]{2,63}")
        val GIT_HASH = Regex("[0-9a-fA-F]{40}|[0-9a-fA-F]{64}")
        val SHA256 = Regex("[0-9a-fA-F]{64}")
        val TERMINAL_RUN_STATES = setOf(RUN_STATE_DONE, RUN_STATE_CANCELLED)
    }
}

@Serializable
@OptIn(ExperimentalSerializationApi::class)
private data class StagedPlanHashSource(
    val planId: Long,
    val revision: Int,
    val scopeId: Int,
    val scopeType: Int,
    val title: String,
    val stages: List<StagedPlanStage>,
    val acceptedBy: String,
    val acceptedAt: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val sourceProposal: CircuitProposalReference? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val acceptedProposalUnchanged: Boolean = false,
)