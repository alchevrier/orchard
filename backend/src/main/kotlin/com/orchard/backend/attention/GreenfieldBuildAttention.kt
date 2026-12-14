package com.orchard.backend.attention

import com.orchard.backend.agent.GradleScaffoldCompileEvidence
import com.orchard.backend.agent.GradleScaffoldCompileRequirement
import com.orchard.backend.agent.gradleScaffoldCompileRequirement
import com.orchard.backend.conversation.ConversationObjectiveRevision
import com.orchard.backend.conversation.requiresGradlePluginCompatibilityCheck
import com.orchard.backend.workspace.AcceptanceCriterion
import com.orchard.backend.workspace.ArchitectureComponent
import com.orchard.backend.workspace.ArchitectureDecision
import com.orchard.backend.workspace.GreenfieldBuildBasis
import com.orchard.backend.workspace.buildPreparationPaths
import com.orchard.backend.workspace.gradleScaffoldProjects
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val GREENFIELD_BUILD_CHECK = "BUILD"

@Serializable
enum class GreenfieldBuildCheck(val actionId: String) {
    ACTIVE_COMPILER("testHypothesis"),
    GRADLE_PLUGIN_COMPATIBILITY("checkGradlePluginCompatibility"),
}

@Serializable
data class GreenfieldBuildAttentionFrame(
    val formatVersion: Int,
    val workflowStepId: String,
    val workItemId: Int,
    val dispatchId: Long,
    val genesisHash: String,
    val definitionHash: String,
    val repositoryRevision: String,
    val objective: AttentionAuthorityReference,
    val constraints: List<String>,
    val activeBuild: ScaffoldBuildAttention,
    val deferredDelivery: DeferredGreenfieldDeliveryAttention,
    val hash: String = "",
)

@Serializable
data class ScaffoldBuildAttention(
    val claimId: String,
    val toolchain: String,
    val modules: List<String>,
    val allowedPaths: List<String>,
    val verificationKind: String,
    val expectedBehavior: List<String>,
    val failedEvidence: GreenfieldBuildFailure? = null,
    val javaPrerequisite: GreenfieldJavaPrerequisite? = null,
    val gradleCompileProbe: GradleScaffoldCompileRequirement? = null,
    val hypothesisChecks: List<GreenfieldBuildCheck> = emptyList(),
    val requiredHypothesisCheck: GreenfieldBuildCheck? = null,
    val publicSpringBootResearch: Boolean = false,
    val allowResearchSyntaxLineCorrection: Boolean = false,
)

@Serializable
data class DeferredGreenfieldDeliveryAttention(
    val requiresClaimId: String,
    val requiredBehavior: String,
    val components: List<ArchitectureComponent>,
    val decisions: List<ArchitectureDecision>,
    val nonGoals: List<String>,
    val acceptanceCriteria: List<AcceptanceCriterion>,
)

@Serializable
data class GreenfieldBuildFailure(
    val receiptHash: String,
    val commandId: Long,
    val commandHash: String,
    val patchHash: String,
    val policyHash: String,
    val baseRevision: String,
    val command: String,
    val exitCode: Int,
    val candidateRevision: String,
    val outputHash: String,
    val diagnostic: String,
    val checkoutVerified: Boolean,
    val gradleCompileEvidence: GradleScaffoldCompileEvidence? = null,
)

internal fun compileGreenfieldBuildAttention(
    objective: ConversationObjectiveRevision,
    workItemId: Int,
    basis: GreenfieldBuildBasis,
    javaPrerequisite: GreenfieldJavaPrerequisite?,
    allowPublicBuildResearch: Boolean = false,
): GreenfieldBuildAttentionFrame {
    val context = basis.context
    val genesis = context.genesis
    val blueprint = requireNotNull(genesis.blueprint)
    val definition = context.definition
    val failed = basis.latest?.takeUnless { it.passed }
    val compatibilityRequired = failed?.takeIf { javaPrerequisite != null && it.exitCode != 0 }?.let { receipt ->
        receipt.gradleCompileEvidence?.let { requiresGradlePluginCompatibilityCheck(it.gradleVersion, receipt.diagnostic) }
    } == true
    val gradleProbe = javaPrerequisite?.let {
        gradleScaffoldCompileRequirement(it.approvedLtsMajor, blueprint.gradleScaffoldProjects(), blueprint.verificationCommands)
    }
    val publicSpringBootResearch = allowPublicBuildResearch && compatibilityRequired
    val activeBuild = ScaffoldBuildAttention(
        claimId = "scaffold-build",
        toolchain = blueprint.toolchain,
        modules = blueprint.modules,
        allowedPaths = blueprint.buildPreparationPaths().sorted(),
        verificationKind = GREENFIELD_BUILD_CHECK,
        expectedBehavior = listOf(
            "The policy BUILD command succeeds on the current scaffold without application, migration, or test files.",
            "Keep the real build and admitted verification entry points available without bypassing checks or using placeholder success tasks.",
            "The prepared build files become read-only for the first application slice. Enable the framework, application dependencies, and test runner needed by deferredDelivery now. Defer running the application, migrations, and tests, not configuring the build they need.",
        ) + if (javaPrerequisite != null) listOf(
            "Orchard supplies the disposable Java source. Gradle configuration and tasks must not generate source files or start the application or its migration during scaffold verification.",
            "For an admitted Gradle test entry point, Orchard dry-runs it after compiling and verifies that it schedules real, enabled Test tasks and their test runtime dependencies resolve.",
        ) else emptyList(),
        failedEvidence = failed?.let {
            GreenfieldBuildFailure(
                it.hash, it.commandId, it.commandHash, it.patchHash, it.policyHash, it.baseRevision,
                it.command, it.exitCode, it.candidateRevision, it.outputHash, it.buildDiagnostic(), it.checkoutVerified,
                it.gradleCompileEvidence,
            )
        },
        javaPrerequisite = javaPrerequisite,
        gradleCompileProbe = gradleProbe,
        hypothesisChecks = if (javaPrerequisite == null) emptyList() else buildList {
            add(GreenfieldBuildCheck.ACTIVE_COMPILER)
            if (failed?.gradleCompileEvidence != null) add(GreenfieldBuildCheck.GRADLE_PLUGIN_COMPATIBILITY)
        },
        requiredHypothesisCheck = GreenfieldBuildCheck.GRADLE_PLUGIN_COMPATIBILITY.takeIf { compatibilityRequired },
        publicSpringBootResearch = publicSpringBootResearch,
        allowResearchSyntaxLineCorrection = publicSpringBootResearch,
    )
    val frame = GreenfieldBuildAttentionFrame(
        formatVersion = ATTENTION_FRAME_VERSION,
        workflowStepId = "PREPARE_BUILD",
        workItemId = workItemId,
        dispatchId = context.basis.dispatchId,
        genesisHash = genesis.hash,
        definitionHash = context.basis.definitionHash,
        repositoryRevision = context.head.commitHash,
        objective = AttentionAuthorityReference("CONVERSATION_OBJECTIVE", objective.objectiveId.toString(), objective.hash, objective.outcome),
        constraints = (objective.constraints + (definition.constraints - genesis.decisions.map { it.decision }.toSet())).distinct(),
        activeBuild = activeBuild,
        deferredDelivery = DeferredGreenfieldDeliveryAttention(
            requiresClaimId = activeBuild.claimId,
            requiredBehavior = definition.requiredBehavior,
            components = genesis.components,
            decisions = genesis.decisions,
            nonGoals = definition.nonGoals,
            acceptanceCriteria = definition.acceptanceCriteria,
        ),
    )
    return frame.copy(hash = greenfieldBuildAttentionHash(frame))
}

internal fun greenfieldBuildAttentionHash(frame: GreenfieldBuildAttentionFrame): String =
    stagedPlanHash(Json.encodeToString(frame.copy(hash = "")))
