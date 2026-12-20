package com.orchard.backend.conversation

import com.orchard.backend.vector.MAX_GREENFIELD_BUILD_FILES

import com.orchard.backend.agent.CODING_FILE_WRITE
import com.orchard.backend.agent.CodingFileOperation
import com.orchard.backend.agent.CodingPatchProposal
import com.orchard.backend.agent.CodingWorkspaceGateway
import com.orchard.backend.engineering.GradleScaffoldCompileRequirement
import com.orchard.backend.agent.GradleRecoveryApiObservation
import com.orchard.backend.engineering.GradleScriptLineIssue
import com.orchard.backend.agent.executeGradleScaffoldCompile
import com.orchard.backend.agent.isUnresolvedFileTreeIsNotEmpty
import com.orchard.backend.agent.locateGradleScriptErrors
import com.orchard.backend.attention.AttentionAuthorityReference
import com.orchard.backend.attention.GREENFIELD_BUILD_CHECK
import com.orchard.backend.attention.GreenfieldBuildAttentionFrame
import com.orchard.backend.attention.GreenfieldBuildCheck
import com.orchard.backend.attention.GreenfieldJavaPrerequisite
import com.orchard.backend.attention.activeReleaseJavaCompilerMajor
import com.orchard.backend.attention.compileGreenfieldBuildAttention
import com.orchard.backend.attention.javaPrerequisite
import com.orchard.backend.workspace.FileRepositoryBindingStore
import com.orchard.backend.workspace.GreenfieldBuildBasis
import com.orchard.backend.workspace.GreenfieldBuildReceipt
import com.orchard.backend.workspace.GreenfieldBuildReceiptStore
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspace.buildPreparationPaths
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val CAPABILITY_PREPARE_GREENFIELD_BUILD = "PREPARE_GREENFIELD_BUILD"
const val CAPABILITY_PROMOTE_GREENFIELD_BUILD = "PROMOTE_GREENFIELD_BUILD"
internal val buildSetupCapabilities = setOf(CAPABILITY_PREPARE_GREENFIELD_BUILD, CAPABILITY_PROMOTE_GREENFIELD_BUILD)
internal const val MAX_GREENFIELD_BUILD_ATTEMPTS = 3

internal fun ConversationObjectiveRevision.buildAttention(
    workItemId: Int,
    basis: GreenfieldBuildBasis,
    javaPrerequisite: GreenfieldJavaPrerequisite?,
    allowPublicBuildResearch: Boolean,
) = compileGreenfieldBuildAttention(
    AttentionAuthorityReference("CONVERSATION_OBJECTIVE", objectiveId.toString(), hash, outcome),
    constraints, workItemId, basis, javaPrerequisite, allowPublicBuildResearch,
)

@Serializable
data class GreenfieldBuildFile(val path: String, val content: String)

@Serializable
data class GreenfieldBuildInstructions(
    val frame: GreenfieldBuildAttentionFrame,
    val previousFiles: List<GreenfieldBuildFile> = emptyList(),
    val rejectedDraftDiagnostic: String? = null,
    val hypothesisObservation: GreenfieldBuildHypothesisObservation? = null,
    val rejectedResearchDraftFiles: List<GreenfieldBuildFile> = emptyList(),
    val syntaxCorrection: GradleScriptLineIssue? = null,
    val feedbackWindow: GradleFeedbackWindow? = null,
    val recoveryApiObservation: GradleRecoveryApiObservation? = null,
) {
    internal val lineCorrection: GradleScriptLineIssue?
        get() = syntaxCorrection ?: frame.activeBuild.failedEvidence?.gradleCompileEvidence?.scriptError
            ?.takeIf { requiredCheck == null && feedbackWindow == null }

    internal val springBootResearchTarget: String?
        get() = if (frame.activeBuild.publicSpringBootResearch) declaredSpringBootVersion(previousFiles) else null

    internal val requiredCheck: GreenfieldBuildCheck?
        get() = frame.activeBuild.requiredHypothesisCheck.takeIf { hypothesisObservation == null }

    internal val availableChecks: Set<GreenfieldBuildCheck>
        get() = requiredCheck?.let(::setOf)
            ?: frame.activeBuild.hypothesisChecks.toSet().takeIf {
                hypothesisObservation == null && rejectedDraftDiagnostic == null && lineCorrection == null && feedbackWindow == null
            }.orEmpty()
}

@Serializable
internal data class GreenfieldBuildFeedbackPatch(
    val approvalHash: String,
    val originalFiles: List<GreenfieldBuildFile>,
    val windowEdit: GreenfieldBuildFile,
    val recoveryApiObservation: GradleRecoveryApiObservation? = null,
) {
    val kind: GreenfieldBuildFeedbackKind
        get() = if (recoveryApiObservation == null) GreenfieldBuildFeedbackKind.CONTINUATION else GreenfieldBuildFeedbackKind.API_RECOVERY
}

@Serializable
internal data class GreenfieldBuildRepairScope(val objectiveHash: String, val dispatchId: Long, val definitionHash: String)

@Serializable
internal data class GreenfieldBuildProposal(
    val projectId: Int,
    val workItemId: Int,
    val genesisHash: String,
    val baseRevision: String,
    val previousReceiptHash: String? = null,
    val files: List<GreenfieldBuildFile>,
    val repairScope: GreenfieldBuildRepairScope? = null,
    val attentionFrameHash: String? = null,
    val buildResearchObservationHash: String? = null,
    val feedbackPatch: GreenfieldBuildFeedbackPatch? = null,
) {
    val patchHash: String get() = greenfieldBuildPatchHash(files)
}

internal fun greenfieldBuildPatchHash(files: List<GreenfieldBuildFile>): String =
    stagedPlanHash(Json.encodeToString(files.sortedBy { it.path }))

@Serializable
internal data class GreenfieldBuildPromotion(val projectId: Int, val workItemId: Int, val receiptHash: String)

class GreenfieldBuildCapability(
    private val workspace: WorkspaceStore,
    private val repositories: FileRepositoryBindingStore,
    private val gateway: CodingWorkspaceGateway,
    private val receipts: GreenfieldBuildReceiptStore,
    private val observeReleaseCompiler: () -> Int? = ::activeReleaseJavaCompilerMajor,
    private val allowPublicBuildResearch: Boolean = false,
) : ConversationCapability {
    override val descriptor = ConversationCapabilityDescriptor(
        CAPABILITY_PREPARE_GREENFIELD_BUILD,
        "Prepare and verify the build configuration for a pending greenfield application slice.",
        mutation = true,
        payloadSchema = "System-selected setup transition. Use project setup continuation to propose it.",
        allowedObjectiveStates = setOf(OBJECTIVE_READY, OBJECTIVE_ACTIVE),
        owningService = "GreenfieldBuildCapability",
        admissionRule = "EXACT_COMMAND_HASH",
        resultType = "GREENFIELD_BUILD",
        idempotencyStrategy = "COMMAND_REFERENCE",
    )

    override suspend fun preflight(payloadJson: String, objective: ConversationObjectiveRevision?): ConversationCapabilityResult? {
        validate(Json.decodeFromString<GreenfieldBuildProposal>(payloadJson), objective)
        return null
    }

    internal val promotion = object : ConversationCapability {
        override val descriptor = this@GreenfieldBuildCapability.descriptor.copy(
            id = CAPABILITY_PROMOTE_GREENFIELD_BUILD,
            description = "Advance the bound scaffold to the exact candidate that passed an isolated build.",
            payloadSchema = "System-selected setup transition. Use project setup continuation to propose promotion.",
        )

        override suspend fun preflight(payloadJson: String, objective: ConversationObjectiveRevision?): ConversationCapabilityResult? {
            promotionReceipt(payloadJson, objective)
            return null
        }

        override suspend fun execute(
            payloadJson: String, objective: ConversationObjectiveRevision?, command: ConversationCommandProposal,
        ): ConversationCapabilityResult = withContext(Dispatchers.IO) {
            synchronized(this@GreenfieldBuildCapability) { finish(promotionReceipt(payloadJson, objective)) }
        }
    }

    private fun promotionReceipt(payloadJson: String, objective: ConversationObjectiveRevision?): GreenfieldBuildReceipt {
        val promotion = Json.decodeFromString<GreenfieldBuildPromotion>(payloadJson)
        val basis = workspace.greenfieldBuildBasis(promotion.workItemId)
        val receipt = requireNotNull(basis?.latest) { "No build receipt is available to promote." }
        require(promotion.projectId == objective?.projectId && promotion.projectId == receipt.projectId &&
            promotion.receiptHash == receipt.hash && receipt.passed &&
            basis.context.head.commitHash in setOf(receipt.baseRevision, receipt.candidateRevision)) {
            "The verified build no longer matches the current scaffold or promotion authority."
        }
        return receipt
    }

    private fun validate(
        proposal: GreenfieldBuildProposal, objective: ConversationObjectiveRevision?,
    ): Pair<GreenfieldBuildBasis, GradleScaffoldCompileRequirement?> {
        val basis = requireNotNull(workspace.greenfieldBuildBasis(proposal.workItemId)) {
            "The pending greenfield build does not have a clean, bound scaffold."
        }
        val context = basis.context
        require(proposal.projectId == objective?.projectId && proposal.projectId == context.genesis.projectId &&
            proposal.genesisHash == context.genesis.hash && proposal.baseRevision == context.head.commitHash &&
            proposal.previousReceiptHash == basis.latest?.hash && basis.latest?.passed != true &&
            (proposal.feedbackPatch?.kind?.acceptsBasis(basis) ?: (basis.receipts.size < MAX_GREENFIELD_BUILD_ATTEMPTS))) {
            "The proposed build no longer matches the current greenfield authority or its repair budget is exhausted."
        }
        proposal.repairScope?.let { scope ->
            require(scope.objectiveHash == objective?.hash && scope.dispatchId == context.basis.dispatchId &&
                scope.definitionHash == context.basis.definitionHash) {
                "The build repair no longer matches its authorized objective and dispatch."
            }
        }
        val javaPrerequisite = basis.javaPrerequisite(observeReleaseCompiler)
        javaPrerequisite?.blocker()?.let { throw IllegalArgumentException(it) }
        val frame = if (javaPrerequisite != null || proposal.attentionFrameHash != null) {
            requireNotNull(objective).buildAttention(
                proposal.workItemId, basis, javaPrerequisite, allowPublicBuildResearch,
            ).also {
                require(proposal.attentionFrameHash == it.hash) {
                    "The build Attention frame no longer matches the admitted objective, delivery definition, prerequisites, or evidence."
                }
            }
        } else null
        proposal.feedbackPatch?.let { feedback ->
            val receipt = requireNotNull(basis.latest)
            require(proposal.repairScope != null && frame != null && feedback.approvalHash == greenfieldFeedbackHash(frame, feedback.kind) &&
                receipt.checkoutVerified && receipt.exitCode != 0 && frame.activeBuild.gradleCompileProbe?.admittedTestCommand != null &&
                greenfieldBuildPatchHash(feedback.originalFiles) == receipt.patchHash) {
                "The feedback continuation must match the exhausted receipt, approved frame, and original edits."
            }
            val checkout = requireNotNull(repositories.verifiedGreenfieldBuildWorkspace(receipt.commandId, receipt.candidateRevision)) {
                "The failed candidate checkout no longer matches the feedback receipt."
            }
            feedback.recoveryApiObservation?.let { observation ->
                require(observation.api.gradleVersion == receipt.gradleCompileEvidence?.gradleVersion) {
                    "The recovery API evidence has a different Gradle version than the failed receipt."
                }
            }
            val scoped = gradleFeedbackWindow(receipt, checkout, feedback.originalFiles,
                requireMissingFileTreeApi = feedback.kind == GreenfieldBuildFeedbackKind.API_RECOVERY)
            require(scoped?.apply(feedback.originalFiles, listOf(feedback.windowEdit)) == proposal.files) {
                "The feedback continuation may change only the lines reported by Gradle."
            }
        }
        val paths = proposal.files.map { it.path }
        val allowed = requireNotNull(context.genesis.blueprint).buildPreparationPaths()
        require(paths.size in 1..MAX_GREENFIELD_BUILD_FILES) {
            "Build preparation requires 1 to $MAX_GREENFIELD_BUILD_FILES files."
        }
        require(paths.distinct().size == paths.size) { "The build proposal contains duplicate paths." }
        require(paths.all(allowed::contains)) { "The build proposal contains a path outside the allowed build configuration and probe paths." }
        require(proposal.files.all { it.content.isNotBlank() }) { "Build proposal files must have nonblank content." }
        require(proposal.files.sumOf { it.content.encodeToByteArray().size } <= 24_000) {
            "Build proposal files exceed the combined 24000-byte limit."
        }
        if (proposal.buildResearchObservationHash != null) {
            gradleDraftSyntaxIssue(proposal.files)?.let { throw IllegalArgumentException(it.diagnostic) }
            requireNotNull(declaredSpringBootVersion(proposal.files)) {
                "The researched repair must declare Spring Boot in the root build plugins block."
            }
        }
        require(basis.receipts.none { it.patchHash == proposal.patchHash }) {
            "A build repair must change the previously failed build configuration."
        }
        return basis to frame?.activeBuild?.gradleCompileProbe
    }

    override suspend fun reconcile(
        command: ConversationCommandProposal,
        objective: ConversationObjectiveRevision?,
    ): ConversationCapabilityResult? = receipts.load().singleOrNull {
        it.commandId == command.commandId && it.commandHash == command.hash
    }?.let { finish(it, isolated = Json.decodeFromString<GreenfieldBuildProposal>(command.payloadJson).repairScope != null) }

    override suspend fun execute(
        payloadJson: String,
        objective: ConversationObjectiveRevision?,
        command: ConversationCommandProposal,
    ): ConversationCapabilityResult = withContext(Dispatchers.IO) {
        synchronized(this@GreenfieldBuildCapability) { executeBuild(payloadJson, objective, command) }
    }

    private fun executeBuild(
        payloadJson: String,
        objective: ConversationObjectiveRevision?,
        command: ConversationCommandProposal,
    ): ConversationCapabilityResult {
        val proposal = Json.decodeFromString<GreenfieldBuildProposal>(payloadJson)
        val (basis, compileProbe) = validate(proposal, objective)
        val checkout = repositories.reserveGreenfieldBuildWorkspace(proposal.projectId, command.commandId, basis.context.head)
        val candidate = gateway.applyAndCommit(checkout.path, CodingPatchProposal(
            "Prepare the admitted greenfield build",
            proposal.files.map { CodingFileOperation(CODING_FILE_WRITE, it.path, content = it.content) },
        ), command.commandId)
        val policy = requireNotNull(gateway.resolveToolchainPolicy(checkout.path)) {
            "No toolchain policy matches the greenfield build candidate."
        }
        val verification = requireNotNull(policy.commands[GREENFIELD_BUILD_CHECK]) { "The pinned toolchain policy has no BUILD command." }
        require(basis.latest?.policyHash?.let { it == policy.policyHash } != false) {
            "The repair changed the toolchain verification policy instead of fixing the failed build."
        }
        check(gateway.currentRevision(checkout.path) == candidate.revision) { "Build candidate revision changed before verification." }
        val (observed, compileEvidence) = if (compileProbe != null) {
            gateway.executeGradleScaffoldCompile(checkout.path, candidate.revision, verification, compileProbe) {
                repositories.checkoutMatches(checkout.path, candidate.revision)
            }
        } else gateway.executeVerification(checkout.path, verification) to null
        val checkoutVerified = repositories.checkoutMatches(checkout.path, candidate.revision)
        val scriptErrors = if (compileEvidence != null && observed.exitCode != 0 && checkoutVerified) {
            locateGradleScriptErrors(observed.summary, checkout.path, proposal.files.associate { it.path to it.content }).orEmpty()
        } else emptyList()
        val scriptError = scriptErrors.firstOrNull()?.takeIf { first ->
            scriptErrors.all { it.path == first.path && it.error.line == first.error.line }
        }
        val receipt = GreenfieldBuildReceipt(
            proposal.projectId, basis.context.basis.dispatchId, proposal.genesisHash, command.commandId, command.hash,
            proposal.baseRevision, candidate.revision, policy.policyHash, proposal.patchHash,
            observed.command, observed.exitCode, observed.outputHash, observed.summary,
            checkoutVerified = checkoutVerified,
            gradleCompileEvidence = compileEvidence?.copy(
                scriptError = scriptError,
                scriptApiEvidence = compileEvidence.scriptApiEvidence?.takeIf { scriptErrors.any { it.isUnresolvedFileTreeIsNotEmpty() } },
            ),
        )
        receipts.append(receipt)
        return finish(receipt, isolated = proposal.repairScope != null)
    }

    private fun finish(receipt: GreenfieldBuildReceipt, isolated: Boolean = false): ConversationCapabilityResult {
        if (!receipt.passed) return ConversationCapabilityResult(
            false,
            receipt.summary(),
            "GREENFIELD_BUILD", receipt.dispatchId.toString(), receipt.hash, receipt.candidateRevision,
        )
        if (isolated) return ConversationCapabilityResult(
            true, "BUILD passed at ${receipt.candidateRevision} (output ${receipt.outputHash}). Exact promotion is still required.",
            "GREENFIELD_BUILD", receipt.dispatchId.toString(), receipt.hash, receipt.candidateRevision,
        )
        val head = repositories.resolveHead(receipt.projectId)
        if (head?.clean != true || head.commitHash != receipt.candidateRevision) {
            val validation = repositories.validateRevision(receipt.projectId, receipt.baseRevision, receipt.candidateRevision)
            val diffHash = validation?.diffHash
            if (diffHash == null || repositories.promoteLocal(
                    receipt.projectId, receipt.baseRevision, receipt.candidateRevision, diffHash,
                ) == null
            ) {
                return ConversationCapabilityResult(
                    false, "BUILD passed at ${receipt.candidateRevision}, but the scaffold could not be advanced safely.",
                    "GREENFIELD_BUILD", receipt.dispatchId.toString(), receipt.hash, receipt.candidateRevision,
                )
            }
        }
        return ConversationCapabilityResult(
            true, "BUILD passed at ${receipt.candidateRevision} (output ${receipt.outputHash}).",
            "GREENFIELD_BUILD", receipt.dispatchId.toString(), receipt.hash, receipt.candidateRevision,
        )
    }
}
