package com.orchard.backend.conversation

import com.orchard.backend.agent.DefinitionIntelligenceService
import com.orchard.backend.agent.GenesisIntelligenceService
import com.orchard.backend.agent.GenesisProposalRequest
import com.orchard.backend.agent.GenesisProposalStatus
import com.orchard.backend.agent.GradleRecoveryApiObservation
import com.orchard.backend.agent.LocalCodingWorkspaceGateway
import com.orchard.backend.agent.observeGradleRecoveryApi
import com.orchard.backend.attention.activeReleaseJavaCompilerMajor
import com.orchard.backend.attention.javaPrerequisite
import com.orchard.backend.attention.ModelAssignment
import com.orchard.backend.vector.ModelOutputContract
import com.orchard.backend.workspace.ENTITY_EPIC
import com.orchard.backend.workspace.GENESIS_ADMISSION
import com.orchard.backend.workspace.GENESIS_ARCHITECTURE
import com.orchard.backend.workspace.GENESIS_BLUEPRINT
import com.orchard.backend.workspace.GENESIS_CLASSIFICATION
import com.orchard.backend.workspace.GENESIS_EXPERIENCE
import com.orchard.backend.workspace.GENESIS_READY
import com.orchard.backend.workspace.MESSAGE_READY
import com.orchard.backend.workspace.PROJECT_GREENFIELD_LOCAL
import com.orchard.backend.workspace.ProjectGenesisSubmission
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.slf4j.LoggerFactory

@Serializable
enum class ProjectSetupStep(val capabilityId: String, val modelBacked: Boolean = false) {
    CLASSIFY(CAPABILITY_ADVANCE_PROJECT_GENESIS),
    DEFINE_EXPERIENCE(CAPABILITY_ADVANCE_PROJECT_GENESIS, true),
    CREATE_FIRST_OUTCOME(CAPABILITY_CREATE_WORK_ITEM),
    DEFINE_ARCHITECTURE(CAPABILITY_ADVANCE_PROJECT_GENESIS, true),
    DEFINE_BLUEPRINT(CAPABILITY_ADVANCE_PROJECT_GENESIS, true),
    ADMIT_GENESIS(CAPABILITY_ADMIT_PROJECT_GENESIS),
    START_DELIVERY(CAPABILITY_START_COMPANY),
    PREPARE_BUILD(CAPABILITY_PREPARE_GREENFIELD_BUILD, true),
    PROMOTE_BUILD(CAPABILITY_PROMOTE_GREENFIELD_BUILD),
    PLAN_FIRST_SLICE(CAPABILITY_ACCEPT_WORK_DEFINITION, true),
    ADMIT_FIRST_SLICE(CAPABILITY_ACCEPT_WORK_DEFINITION),
}

@Serializable
enum class ProjectSetupStatus { READY, AWAITING_ADMISSION, DISPATCHING, HANDED_OFF, BLOCKED }

@Serializable
data class ProjectSetupState(
    val status: ProjectSetupStatus,
    val projectId: Int? = null,
    val phase: String? = null,
    val step: ProjectSetupStep? = null,
    val commandId: Long? = null,
    val commandHash: String? = null,
    val diagnostic: String = "",
    val workItemId: Int? = null,
    val proposalId: Long? = null,
    val proposalHash: String? = null,
    val buildRepairBasisHash: String? = null,
    val remainingBuildAttempts: Int? = null,
    val buildFeedbackHash: String? = null,
    val buildFeedbackScope: String? = null,
    val buildFeedbackApiRecovery: Boolean = false,
)

@Serializable
data class ContinueProjectSetupRequest(
    val actor: String = "HUMAN", val buildRepairBasisHash: String? = null, val buildFeedbackHash: String? = null,
    val allowVerifiedFeedbackRetry: Boolean = false,
)

sealed interface ProjectSetupProposal {
    data class Proposed(val interpretation: ConversationInterpretation) : ProjectSetupProposal
    data class Blocked(val diagnostic: String, val exhaustedBasisHash: String? = null) : ProjectSetupProposal
    class PrepareBuild internal constructor(
        internal val authority: GreenfieldBuildProposal,
        internal val repairScope: GreenfieldBuildRepairScope,
        internal val remainingAttempts: Int,
        val instructions: GreenfieldBuildInstructions,
        internal val feedbackKind: GreenfieldBuildFeedbackKind? = null,
    ) : ProjectSetupProposal {
        internal val repairBasisHash: String get() = stagedPlanHash(
            "bounded-build-repair-v2:$remainingAttempts:${instructions.frame.hash}",
        )
    }
}

class ProjectSetupWorkflow(
    private val workspace: WorkspaceStore,
    private val architect: GenesisIntelligenceService,
    private val json: Json = Json { encodeDefaults = true },
    private val definitionIntelligence: DefinitionIntelligenceService? = null,
    private val observeReleaseCompiler: () -> Int? = ::activeReleaseJavaCompilerMajor,
    private val allowPublicBuildResearch: Boolean = false,
) {
    fun generationBasisHash(objective: ConversationObjectiveRevision): String {
        val state = state(objective.projectId)
        if (state.step == ProjectSetupStep.PREPARE_BUILD) {
            state.workItemId?.let { prepareBuild(objective, it) }?.let { return it.repairBasisHash }
        }
        val revision = workspace.snapshot(MESSAGE_READY).projectGenesis.singleOrNull { it.projectId == objective.projectId }?.revision
        val genesisBasis = listOf(
            objective.hash, state.phase.orEmpty(), state.step?.name.orEmpty(), revision?.hash.orEmpty(),
            architect.bindingFingerprint(), "genesis-final-channel-recovery-v1",
        )
        val planningBasis = state.workItemId?.let { workspace.greenfieldPlanningContext(it)?.basis }?.let {
            listOf(ModelOutputContract.GREENFIELD_FILE_PLAN.versionedId, json.encodeToString(it))
        }.orEmpty()
        return stagedPlanHash(json.encodeToString(genesisBasis + planningBasis))
    }

    internal fun isCurrentCommandBasis(
        state: ProjectSetupState, command: ConversationCommandProposal, objective: ConversationObjectiveRevision,
    ): Boolean {
        if (command.capabilityId != state.step?.capabilityId) return false
        val payload = try {
            json.parseToJsonElement(command.payloadJson) as? JsonObject ?: return false
        } catch (error: SerializationException) {
            LoggerFactory.getLogger(ProjectSetupWorkflow::class.java)
                .warn("Failed command {} has invalid JSON; it cannot represent the current setup basis.", command.commandId, error)
            return false
        }
        if (state.step == ProjectSetupStep.ADMIT_FIRST_SLICE) {
            return (payload["proposalHash"] as? JsonPrimitive)?.contentOrNull == state.proposalHash
        }
        if (state.step == ProjectSetupStep.PREPARE_BUILD) {
            val workItemId = state.workItemId ?: return false
            val build = workspace.greenfieldBuildBasis(workItemId) ?: return false
            val frameHash = (payload["attentionFrameHash"] as? JsonPrimitive)?.contentOrNull
            val javaPrerequisite = build.javaPrerequisite(observeReleaseCompiler)
            return (payload["baseRevision"] as? JsonPrimitive)?.contentOrNull == build.context.head.commitHash &&
                (payload["previousReceiptHash"] as? JsonPrimitive)?.contentOrNull == build.latest?.hash &&
                (frameHash == null && javaPrerequisite == null || frameHash == objective.buildAttention(
                    workItemId, build, javaPrerequisite, allowPublicBuildResearch,
                ).hash)
        }
        if (state.step == ProjectSetupStep.PROMOTE_BUILD) {
            val receipt = state.workItemId?.let(workspace::greenfieldBuildBasis)?.latest ?: return false
            return (payload["receiptHash"] as? JsonPrimitive)?.contentOrNull == receipt.hash
        }
        if ((payload["projectId"] as? JsonPrimitive)?.intOrNull != state.projectId) return false
        val genesis = workspace.snapshot(MESSAGE_READY).projectGenesis.singleOrNull { it.projectId == state.projectId }
            ?: return false
        return when (state.step) {
            ProjectSetupStep.CLASSIFY, ProjectSetupStep.DEFINE_EXPERIENCE,
            ProjectSetupStep.DEFINE_ARCHITECTURE, ProjectSetupStep.DEFINE_BLUEPRINT -> {
                val submission = payload["submission"] as? JsonObject ?: return false
                (submission["baseRevision"] as? JsonPrimitive)?.intOrNull == (genesis.revision?.revision ?: 0) &&
                    (submission["baseHash"] as? JsonPrimitive)?.contentOrNull == genesis.revision?.hash
            }
            ProjectSetupStep.CREATE_FIRST_OUTCOME ->
                (payload["firstOutcomeGenesisHash"] as? JsonPrimitive)?.contentOrNull == genesis.revision?.hash
            ProjectSetupStep.ADMIT_GENESIS, ProjectSetupStep.START_DELIVERY ->
                (payload["genesisHash"] as? JsonPrimitive)?.contentOrNull == genesis.revision?.hash
            ProjectSetupStep.PLAN_FIRST_SLICE, ProjectSetupStep.ADMIT_FIRST_SLICE,
            ProjectSetupStep.PREPARE_BUILD, ProjectSetupStep.PROMOTE_BUILD -> false
        }
    }

    fun state(projectId: Int?): ProjectSetupState {
        val snapshot = workspace.snapshot(MESSAGE_READY)
        val genesis = snapshot.projectGenesis.singleOrNull { it.projectId == projectId }
            ?: return ProjectSetupState(ProjectSetupStatus.BLOCKED, projectId,
                diagnostic = "Select an active project before continuing setup.")
        if (genesis.revision?.classification?.let { it != PROJECT_GREENFIELD_LOCAL } == true ||
            genesis.revision == null && snapshot.repositories.containsKey(projectId)) {
            return ProjectSetupState(ProjectSetupStatus.BLOCKED, projectId, genesis.phase,
                diagnostic = "This workflow owns greenfield local setup, not existing-repository onboarding.")
        }
        val step = when (genesis.phase) {
            GENESIS_CLASSIFICATION -> ProjectSetupStep.CLASSIFY
            GENESIS_EXPERIENCE -> ProjectSetupStep.DEFINE_EXPERIENCE
            GENESIS_ARCHITECTURE -> if (workspace.entities().any { it.type == ENTITY_EPIC && it.parentId == projectId }) {
                ProjectSetupStep.DEFINE_ARCHITECTURE
            } else ProjectSetupStep.CREATE_FIRST_OUTCOME
            GENESIS_BLUEPRINT -> ProjectSetupStep.DEFINE_BLUEPRINT
            GENESIS_ADMISSION -> ProjectSetupStep.ADMIT_GENESIS
            GENESIS_READY -> {
                if (snapshot.workflowRuns.any { it.context.projectId == projectId }) {
                    return ProjectSetupState(ProjectSetupStatus.HANDED_OFF, projectId, genesis.phase,
                        diagnostic = "Setup has handed off to the existing delivery workflow.")
                }
                workspace.greenfieldDispatch(requireNotNull(projectId))?.let { dispatch ->
                    if (workspace.requiresGreenfieldBuild) {
                        val build = workspace.greenfieldBuildBasis(dispatch.workItemId)
                            ?: return ProjectSetupState(ProjectSetupStatus.BLOCKED, projectId, genesis.phase,
                                diagnostic = "Build preparation requires a clean, bound greenfield scaffold.")
                        if (!build.ready) {
                            val latest = build.latest
                            if (latest?.passed == true && latest.baseRevision == build.context.head.commitHash) {
                                return ProjectSetupState(ProjectSetupStatus.READY, projectId, genesis.phase, ProjectSetupStep.PROMOTE_BUILD,
                                    diagnostic = "BUILD passed at ${latest.candidateRevision}. Exact promotion is required before application planning.",
                                    workItemId = dispatch.workItemId)
                            }
                            val diagnostic = when {
                                latest == null -> "Prepare a build-only candidate before application planning."
                                latest.passed -> "BUILD passed but the verified scaffold is not current. Resolve the scaffold authority before coding."
                                else -> latest.summary()
                            }
                            val canPrepare = latest?.passed != true && build.receipts.size < MAX_GREENFIELD_BUILD_ATTEMPTS
                            val prerequisiteBlock = if (canPrepare) build.javaPrerequisite(observeReleaseCompiler)?.blocker() else null
                            return ProjectSetupState(
                                if (canPrepare && prerequisiteBlock == null) ProjectSetupStatus.READY else ProjectSetupStatus.BLOCKED,
                                projectId, genesis.phase, ProjectSetupStep.PREPARE_BUILD,
                                diagnostic = prerequisiteBlock ?: if (canPrepare || latest?.passed == true) diagnostic
                                    else "Build repair budget exhausted. $diagnostic",
                                workItemId = dispatch.workItemId,
                                remainingBuildAttempts = (MAX_GREENFIELD_BUILD_ATTEMPTS - build.receipts.size).coerceAtLeast(0),
                            )
                        }
                    }
                    val context = workspace.greenfieldPlanningContext(dispatch.workItemId)
                        ?: return ProjectSetupState(ProjectSetupStatus.BLOCKED, projectId, genesis.phase,
                            diagnostic = "Pending dispatch ${dispatch.dispatchId} cannot start: its clean scaffold or current initial definition is unavailable.")
                    val proposal = snapshot.definitionProposals.lastOrNull {
                        it.proposal.workItemId == dispatch.workItemId && it.acceptedDefinitionId == null &&
                            it.proposal.content.definition.greenfieldDelivery?.let { plan ->
                                context.diagnostic(plan, persistedProposal = true) == null
                            } == true
                    }?.proposal
                    return ProjectSetupState(
                        ProjectSetupStatus.READY, projectId, genesis.phase,
                        if (proposal == null) ProjectSetupStep.PLAN_FIRST_SLICE else ProjectSetupStep.ADMIT_FIRST_SLICE,
                        diagnostic = if (proposal == null) {
                            val definition = snapshot.workDefinitions.lastOrNull { it.workItemId == dispatch.workItemId }
                            val blocker = snapshot.definitionProposals.singleOrNull {
                                it.proposal.proposalId == definition?.sourceProposal?.proposalId
                            }?.proposal?.content?.coordinateRepairDiagnostic
                            listOfNotNull("Pending dispatch ${dispatch.dispatchId} needs an exact initial file plan.", blocker).joinToString(" ")
                        } else "Initial file proposal ${proposal.proposalId} is ready for exact admission.",
                        workItemId = dispatch.workItemId, proposalId = proposal?.proposalId, proposalHash = proposal?.hash,
                    )
                }
                ProjectSetupStep.START_DELIVERY
            }
            else -> return ProjectSetupState(ProjectSetupStatus.BLOCKED, projectId, genesis.phase,
                diagnostic = "The current Genesis phase has no supported setup transition.")
        }
        return ProjectSetupState(ProjectSetupStatus.READY, projectId, genesis.phase, step)
    }

    suspend fun propose(
        objective: ConversationObjectiveRevision,
        originalRequirement: String,
        refined: Boolean = false,
        planningAssignment: ModelAssignment? = null,
    ): ProjectSetupProposal {
        val state = state(objective.projectId)
        if (state.status != ProjectSetupStatus.READY) return ProjectSetupProposal.Blocked(state.diagnostic)
        val projectId = requireNotNull(state.projectId)
        val genesis = workspace.snapshot(MESSAGE_READY).projectGenesis.single { it.projectId == projectId }
        val content = (listOf(objective.outcome) + objective.constraints).joinToString("\n")
        val requirement = if (refined && planningAssignment == null) {
            "Admitted objective (including clarifications):\n$content\n\nOriginal request (background):\n$originalRequirement"
        } else originalRequirement
        val step = requireNotNull(state.step)
        val payload = when (step) {
            ProjectSetupStep.CLASSIFY -> json.encodeToString(AdvanceProjectGenesisCapabilityPayload(
                projectId,
                ProjectGenesisSubmission(classification = PROJECT_GREENFIELD_LOCAL, productIntent = content,
                    baseRevision = 0),
            ))
            ProjectSetupStep.CREATE_FIRST_OUTCOME -> json.encodeToString(CreateWorkItemCapabilityPayload(
                entityTypeId = ENTITY_EPIC,
                projectId = projectId,
                title = "Deliver the first working outcome",
                content = content,
                firstOutcomeGenesisHash = requireNotNull(genesis.revision).hash,
            ))
            ProjectSetupStep.DEFINE_EXPERIENCE,
            ProjectSetupStep.DEFINE_ARCHITECTURE,
            ProjectSetupStep.DEFINE_BLUEPRINT -> {
                val basis = generationBasisHash(objective)
                val background = if (genesis.revision?.productIntent == content) originalRequirement else requirement
                val result = architect.propose(projectId, GenesisProposalRequest(background, recoverInvalidOutput = true,
                    planningAssignment = planningAssignment))
                val proposal = result.proposal
                    ?: return ProjectSetupProposal.Blocked("${result.status}: ${result.diagnostic}",
                        basis.takeIf { result.recoveryExhausted || result.status == GenesisProposalStatus.CONTEXT_BUDGET_EXCEEDED })
                if (proposal.phase != genesis.phase ||
                    proposal.baseRevision != (genesis.revision?.revision ?: 0) ||
                    proposal.baseHash != genesis.revision?.hash) {
                    return ProjectSetupProposal.Blocked("Genesis authority changed while the phase proposal was being generated.")
                }
                json.encodeToString(AdvanceProjectGenesisCapabilityPayload(projectId, proposal.submission))
            }
            ProjectSetupStep.ADMIT_GENESIS,
            ProjectSetupStep.START_DELIVERY -> json.encodeToString(ProjectCapabilityPayload(projectId, requireNotNull(genesis.revision).hash))
            ProjectSetupStep.PREPARE_BUILD -> return prepareBuild(objective, requireNotNull(state.workItemId))
                ?: ProjectSetupProposal.Blocked("The build scaffold, Java prerequisite, or repair budget changed before preparation.")
            ProjectSetupStep.PROMOTE_BUILD -> {
                val workItemId = requireNotNull(state.workItemId)
                val receipt = workspace.greenfieldBuildBasis(workItemId)?.latest?.takeIf { it.passed }
                    ?: return ProjectSetupProposal.Blocked("The passing build receipt changed before promotion was proposed.")
                json.encodeToString(GreenfieldBuildPromotion(projectId, workItemId, receipt.hash))
            }
            ProjectSetupStep.PLAN_FIRST_SLICE -> {
                val basis = generationBasisHash(objective)
                val result = definitionIntelligence?.propose(requireNotNull(state.workItemId), originalRequirement = requirement,
                    planningAssignment = planningAssignment)
                    ?: return ProjectSetupProposal.Blocked("Initial file planning is unavailable.", basis)
                val next = state(projectId)
                if (next.step != ProjectSetupStep.ADMIT_FIRST_SLICE) {
                    return ProjectSetupProposal.Blocked("Initial file planning: ${result.status}. ${result.diagnostic}".trim(), basis)
                }
                json.encodeToString(ProposalCapabilityPayload(requireNotNull(next.proposalId), requireNotNull(next.proposalHash)))
            }
            ProjectSetupStep.ADMIT_FIRST_SLICE ->
                json.encodeToString(ProposalCapabilityPayload(requireNotNull(state.proposalId), requireNotNull(state.proposalHash)))
        }
        return ProjectSetupProposal.Proposed(ConversationInterpretation(
            speechAct = SPEECH_PROPOSE_DOMAIN_ACTION,
            response = "Project setup selected ${step.name}; the exact command awaits admission.",
            capabilityId = step.capabilityId,
            payloadJson = payload,
        ))
    }

    internal fun prepareBuild(
        objective: ConversationObjectiveRevision, workItemId: Int, feedback: GreenfieldBuildFeedbackKind? = null,
    ): ProjectSetupProposal.PrepareBuild? {
        val build = workspace.greenfieldBuildBasis(workItemId) ?: return null
        val context = build.context
        val projectId = context.genesis.projectId
        if (projectId != objective.projectId || build.latest?.passed == true) return null
        val javaPrerequisite = build.javaPrerequisite(observeReleaseCompiler)
        if (javaPrerequisite?.blocker() != null) return null
        val latest = build.latest
        val frame = objective.buildAttention(workItemId, build, javaPrerequisite, allowPublicBuildResearch)
        if (feedback != null) {
            if (!feedback.acceptsBasis(build) || latest == null || !latest.checkoutVerified ||
                latest.baseRevision != context.head.commitHash || latest.exitCode == 0 ||
                frame.activeBuild.gradleCompileProbe?.admittedTestCommand == null ||
                frame.activeBuild.requiredHypothesisCheck != null) return null
        } else if (build.receipts.size >= MAX_GREENFIELD_BUILD_ATTEMPTS) return null
        return ProjectSetupProposal.PrepareBuild(
            GreenfieldBuildProposal(projectId, workItemId, context.genesis.hash, context.head.commitHash,
                latest?.hash, emptyList()),
            GreenfieldBuildRepairScope(objective.hash, context.basis.dispatchId, context.basis.definitionHash),
            MAX_GREENFIELD_BUILD_ATTEMPTS - build.receipts.size,
            GreenfieldBuildInstructions(frame),
            feedback,
        )
    }

    internal fun feedbackWindow(proposal: ProjectSetupProposal.PrepareBuild, files: List<GreenfieldBuildFile>): GradleFeedbackWindow? {
        val latest = workspace.greenfieldBuildBasis(proposal.authority.workItemId)?.latest ?: return null
        if (latest.hash != proposal.authority.previousReceiptHash || latest.patchHash != greenfieldBuildPatchHash(files)) return null
        val checkout = workspace.verifiedGreenfieldBuildWorkspace(latest) ?: return null
        return gradleFeedbackWindow(latest, checkout, files, proposal.feedbackKind == GreenfieldBuildFeedbackKind.API_RECOVERY)
    }

    internal fun observeRecoveryApi(proposal: ProjectSetupProposal.PrepareBuild): GradleRecoveryApiObservation {
        val latest = requireNotNull(workspace.greenfieldBuildBasis(proposal.authority.workItemId)?.latest?.takeIf {
            it.hash == proposal.authority.previousReceiptHash
        }) { "The failed build receipt changed before the recovery probe." }
        val checkout = requireNotNull(workspace.verifiedGreenfieldBuildWorkspace(latest)) {
            "The failed candidate checkout no longer matches the recovery receipt."
        }
        val version = requireNotNull(latest.gradleCompileEvidence?.gradleVersion) { "The failed receipt has no Gradle version." }
        val observed = LocalCodingWorkspaceGateway().observeGradleRecoveryApi(checkout, latest.candidateRevision, version)
        require(workspace.verifiedGreenfieldBuildWorkspace(latest) == checkout) {
            "The failed candidate checkout changed during the recovery probe."
        }
        return observed
    }
}
