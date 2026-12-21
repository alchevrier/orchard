package com.orchard.backend.agent

import com.orchard.backend.engineering.GradlePlanningFacts
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.AttentionObjective
import com.orchard.backend.attention.AttentionTransition
import com.orchard.backend.attention.ModelAssignment
import com.orchard.backend.attention.verificationPlanningAssignment
import com.orchard.backend.workspace.DependencyJustification
import com.orchard.backend.attention.PrerequisiteFinding
import com.orchard.backend.workspace.PackageAlternative

import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.DefaultModelExecutionProfiles
import com.orchard.backend.vector.ModelBindingProfile
import com.orchard.backend.vector.ModelBindingEvidence
import com.orchard.backend.vector.ModelExecutionProfile
import com.orchard.backend.vector.ModelGeneration
import com.orchard.backend.vector.ModelProfileResolver
import com.orchard.backend.vector.ModelProfileConfiguration
import com.orchard.backend.vector.ModelProfileOverride
import com.orchard.backend.vector.ModelProfileSettingsStore
import com.orchard.backend.vector.ModelProfileUpdateResult
import com.orchard.backend.vector.ModelProfileUpdateStatus
import com.orchard.backend.vector.TransientModelProfileSettingsStore
import com.orchard.backend.vector.effectiveModelExecutionProfile
import com.orchard.backend.vector.estimateModelTokens
import com.orchard.backend.vector.modelBindingFingerprint
import com.orchard.backend.resource.MachineResourceConfiguration
import com.orchard.backend.resource.MachineResourceController
import com.orchard.backend.resource.MachineUsagePolicy
import com.orchard.backend.resource.MachineUsagePolicyUpdateResult
import com.orchard.backend.resource.ModelWorkPriority
import com.orchard.backend.resource.ResourceAdmissionDecision
import com.orchard.backend.workspace.COLLABORATOR_LOCAL_LLM
import com.orchard.backend.workspace.DefinitionCollaborationStatus
import com.orchard.backend.workspace.DefinitionExecutionProvenance
import com.orchard.backend.api.ConversationCommandReference
import com.orchard.backend.workspace.DefinitionProposalContent
import com.orchard.backend.workspace.MESSAGE_DEFINITION_COLLABORATION
import com.orchard.backend.workspace.DefinitionStepContext
import com.orchard.backend.workspace.GRADLE_ROOT_BUILD_PATH
import com.orchard.backend.workspace.GRADLE_SETTINGS_PATH
import com.orchard.backend.workspace.GreenfieldFileAction
import com.orchard.backend.workspace.GreenfieldFileOperation
import com.orchard.backend.workspace.MAX_GREENFIELD_FILES
import com.orchard.backend.workspace.ModelExecutionObservationDraft
import com.orchard.backend.workspace.WorkspaceSnapshot
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspace.gradleModuleProjects
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ProposalGenerationStatus {
    CREATED,
    CHECKS_RECORDED,
    WORK_ITEM_NOT_FOUND,
    WORKFLOW_ALREADY_STARTED,
    BUSY,
    MODEL_UNAVAILABLE,
    NO_COMPATIBLE_MODEL,
    CONTEXT_BUDGET_EXCEEDED,
    INVALID_OUTPUT,
    STORAGE_UNAVAILABLE,
    RESOURCE_CAPACITY_UNAVAILABLE,
    RESOURCE_TELEMETRY_UNAVAILABLE,
}

data class ProposalGenerationResult(
    val status: ProposalGenerationStatus,
    val snapshot: WorkspaceSnapshot,
    val diagnostic: String = "",
)

class DefinitionIntelligenceService(
    private val workspace: WorkspaceStore,
    private val modelProviders: List<ModelProvider>,
    private val profileSettingsStore: ModelProfileSettingsStore = TransientModelProfileSettingsStore(),
    private val resourceController: MachineResourceController = MachineResourceController.unrestricted(),
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val systemPrompt: String = loadPrompt(),
) {
    private val workItemMutexes = ConcurrentHashMap<Int, Mutex>()
    private val strictOutputJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    constructor(
        workspace: WorkspaceStore,
        modelProvider: ModelProvider,
        json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
        systemPrompt: String = loadPrompt(),
    ) : this(
        workspace,
        listOf(modelProvider),
        TransientModelProfileSettingsStore(),
        MachineResourceController.unrestricted(),
        json,
        systemPrompt,
    )

    fun machineResourceConfiguration(): MachineResourceConfiguration = resourceController.configuration()

    fun updateMachineUsagePolicy(policy: MachineUsagePolicy): MachineUsagePolicyUpdateResult =
        resourceController.updatePolicy(policy)

    fun profileConfigurations(): List<ModelProfileConfiguration> {
        val overrides = profileSettingsStore.load().associateBy { it.profileId }
        val bindings = modelProviders.map(ModelProvider::bindingProfile).sortedBy { it.bindingId }
        return DefaultModelExecutionProfiles.all().map { defaultProfile ->
            val override = overrides[defaultProfile.id]
            val effective = effectiveModelExecutionProfile(defaultProfile, override)
            ModelProfileConfiguration(
                defaultProfile = defaultProfile,
                effectiveProfile = effective,
                override = override,
                installedBindings = bindings,
                compatibleBindingIds = compatibleProviders(effective).map { it.bindingProfile().bindingId }.sorted(),
            )
        }
    }

    @Synchronized
    fun updateProfile(override: ModelProfileOverride): ModelProfileUpdateResult {
        val currentConfigurations = runCatching { profileConfigurations() }.getOrElse {
            return ModelProfileUpdateResult(ModelProfileUpdateStatus.STORAGE_UNAVAILABLE, emptyList())
        }
        val defaultProfile = runCatching { DefaultModelExecutionProfiles.resolve(override.profileId) }.getOrNull()
            ?: return ModelProfileUpdateResult(ModelProfileUpdateStatus.PROFILE_NOT_FOUND, currentConfigurations)
        if (
            override.inputBudgetTokens !in MIN_INPUT_TOKENS..MAX_PROFILE_TOKENS ||
            override.outputBudgetTokens !in MIN_OUTPUT_TOKENS..MAX_PROFILE_TOKENS
        ) return ModelProfileUpdateResult(ModelProfileUpdateStatus.INVALID_BUDGET, currentConfigurations)
        val effective = effectiveModelExecutionProfile(defaultProfile, override)
        val compatible = compatibleProviders(effective)
        if (compatible.isEmpty() || (
                override.preferredBindingId != null &&
                    compatible.none { it.bindingProfile().bindingId == override.preferredBindingId }
                )
        ) return ModelProfileUpdateResult(ModelProfileUpdateStatus.NO_COMPATIBLE_BINDING, currentConfigurations)
        return try {
            val existing = profileSettingsStore.load().filterNot { it.profileId == override.profileId }
            profileSettingsStore.save(existing + override)
            val updatedConfigurations = runCatching { profileConfigurations() }.getOrElse {
                return ModelProfileUpdateResult(ModelProfileUpdateStatus.STORAGE_UNAVAILABLE, currentConfigurations)
            }
            ModelProfileUpdateResult(ModelProfileUpdateStatus.UPDATED, updatedConfigurations)
        } catch (_: Exception) {
            ModelProfileUpdateResult(ModelProfileUpdateStatus.STORAGE_UNAVAILABLE, currentConfigurations)
        }
    }

    @Synchronized
    fun replaceProfiles(overrides: List<ModelProfileOverride>): ModelProfileUpdateResult {
        val currentConfigurations = runCatching { profileConfigurations() }.getOrElse {
            return ModelProfileUpdateResult(ModelProfileUpdateStatus.STORAGE_UNAVAILABLE, emptyList())
        }
        val defaults = DefaultModelExecutionProfiles.all().associateBy { it.id }
        if (overrides.size != defaults.size || overrides.map { it.profileId }.toSet() != defaults.keys) {
            return ModelProfileUpdateResult(ModelProfileUpdateStatus.PROFILE_NOT_FOUND, currentConfigurations)
        }
        val valid = overrides.all { override ->
            override.inputBudgetTokens in MIN_INPUT_TOKENS..MAX_PROFILE_TOKENS &&
                override.outputBudgetTokens in MIN_OUTPUT_TOKENS..MAX_PROFILE_TOKENS &&
                compatibleProviders(effectiveModelExecutionProfile(defaults.getValue(override.profileId), override)).let { providers ->
                    providers.isNotEmpty() && (
                        override.preferredBindingId == null ||
                            providers.any { it.bindingProfile().bindingId == override.preferredBindingId }
                        )
                }
        }
        if (!valid) return ModelProfileUpdateResult(ModelProfileUpdateStatus.NO_COMPATIBLE_BINDING, currentConfigurations)
        return try {
            profileSettingsStore.save(overrides)
            ModelProfileUpdateResult(ModelProfileUpdateStatus.UPDATED, profileConfigurations())
        } catch (_: Exception) {
            ModelProfileUpdateResult(ModelProfileUpdateStatus.STORAGE_UNAVAILABLE, currentConfigurations)
        }
    }

    suspend fun propose(
        workItemId: Int,
        conversationCommand: ConversationCommandReference? = null,
        originalRequirement: String? = null,
        successor: com.orchard.backend.workspace.CompileSuccessor? = null,
        planningAssignment: ModelAssignment? = null,
    ): ProposalGenerationResult {
        val mutex = workItemMutexes.computeIfAbsent(workItemId) { Mutex() }
        if (!mutex.tryLock()) return result(ProposalGenerationStatus.BUSY)
        return try {
            generate(workItemId, conversationCommand, originalRequirement, successor, planningAssignment)
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun generate(
        workItemId: Int,
        conversationCommand: ConversationCommandReference?,
        originalRequirement: String?,
        successor: com.orchard.backend.workspace.CompileSuccessor?,
        planningAssignment: ModelAssignment?,
    ): ProposalGenerationResult {
        val context = workspace.definitionStepContext(workItemId)
            ?: return result(ProposalGenerationStatus.WORK_ITEM_NOT_FOUND)
        val greenfield = originalRequirement?.let {
            (if (successor == null) workspace.greenfieldPlanningContext(workItemId)
                else workspace.compileSuccessorContext(workItemId, successor))
                ?: return result(ProposalGenerationStatus.INVALID_OUTPUT, "The greenfield planning basis is unavailable.")
        }?.let { planning ->
            val build = workspace.rootInspectionBuild(planning.genesis.projectId, planning.basis) ?: return@let planning
            try {
                planning.copy(inspection = LocalCodingWorkspaceGateway().inspectGradle(workspace, build))
            } catch (error: IllegalArgumentException) {
                return result(ProposalGenerationStatus.INVALID_OUTPUT, "Gradle planning evidence unavailable: ${error.message}")
            } catch (error: java.io.IOException) {
                return result(ProposalGenerationStatus.STORAGE_UNAVAILABLE, "Gradle inspection failed: ${error.message}")
            }
        }
        val history = successor?.let(workspace::compilePlanningHistory).orEmpty()
        val reconciliation = greenfield?.reconciliation
        val rejectedCall = history.lastOrNull()?.let { greenfield?.rejectedInvocation(it) }
        val discovery = if (reconciliation == null) greenfield?.discoveryBasis(history) else null
        if (successor != null && (history.any { it.workItemId != workItemId } ||
                if (successor.revisionObjective != null) history.isNotEmpty()
                else discovery == null && greenfield?.correctionBasis(history) == null)) {
            return result(ProposalGenerationStatus.INVALID_OUTPUT, "No new verified planning basis remains.")
        }
        val challenges = history.flatMap { it.prerequisites }.filter { it.decision != CapabilityDecision.SUPPORTED }
        val step = context.systemWorkflow.stepDefinitions.single()
        val defaultProfile = runCatching {
            DefaultModelExecutionProfiles.resolve(requireNotNull(step.modelExecutionProfileId))
        }.getOrElse { return result(ProposalGenerationStatus.NO_COMPATIBLE_MODEL) }
        val override = runCatching { profileSettingsStore.load() }.getOrElse {
            return result(ProposalGenerationStatus.STORAGE_UNAVAILABLE)
        }.singleOrNull { it.profileId == defaultProfile.id }
        val profile = effectiveModelExecutionProfile(defaultProfile, override)
        val routingEvidence = workspace.modelProfiles().filter {
            it.executionProfileId == profile.id &&
                it.executionProfileVersion == profile.version &&
                it.inputBudgetTokens == profile.inputBudgetTokens &&
                it.outputBudgetTokens == profile.outputBudgetTokens
        }.map {
            ModelBindingEvidence(
                bindingFingerprint = modelBindingFingerprint(it.binding),
                inputBudgetTokens = it.inputBudgetTokens,
                outputBudgetTokens = it.outputBudgetTokens,
                sampleCount = it.sampleCount,
                schemaValidityRate = it.schemaValidityRate,
                acceptedUnchangedCount = it.acceptedUnchangedCount,
                acceptedAfterEditCount = it.acceptedAfterEditCount,
                revisionRequestedCount = it.revisionRequestedCount,
                medianLatencyMillis = it.medianLatencyMillis,
            )
        }
        val eligibleProviders = override?.preferredBindingId?.let { preferred ->
            modelProviders.filter { it.bindingProfile().bindingId == preferred }
        } ?: modelProviders
        val modelProvider = runCatching { ModelProfileResolver.resolve(profile, eligibleProviders, routingEvidence) }
            .getOrElse { return result(ProposalGenerationStatus.NO_COMPATIBLE_MODEL) }
        val binding = modelProvider.bindingProfile()
        val envelope = DefinitionWorkflowStepEnvelope(
            profile = profile,
            workflowStepId = step.id,
            workflowStepVersion = step.version,
            allowedActions = listOf("PROPOSE_DEFINITION", "REVISE_DEFINITION"),
            forbiddenActions = listOf("ACCEPT_DEFINITION", "SIGNAL_READY", "CHANGE_SCOPE_SILENTLY"),
            requiredOutputSchema = "work-definition-proposal-v2",
            context = context,
        )
        val envelopeJson = if (greenfield == null) json.encodeToString(envelope) else if (successor != null) {
            val link = requireNotNull(successor)
            val delivery = requireNotNull(greenfield.definition.greenfieldDelivery)
            json.encodeToString(CompiledCorrectionEnvelope(
                greenfield.genesis.productIntent, greenfield.genesis.decisions,
                greenfield.definition.copy(greenfieldDelivery = null, repositoryCoordinates = emptyList(),
                    repositoryEvidenceSelectors = emptyList()),
                link, delivery.files.filterNot { it.path in link.affectedPaths },
                reconciliation?.hash, reconciliation?.verified, greenfield.inspection?.observed?.release,
                if (discovery == null) emptyList() else requireNotNull(greenfield.inspection).observed.artifacts.map { it.name },
                challenges,
            ))
        } else json.encodeToString(
            GreenfieldPlanningEnvelope(
                requireNotNull(originalRequirement), greenfield.genesis, greenfield.definition,
                greenfield.basis, greenfield.trackedPaths.sorted(), greenfield.editablePaths,
                greenfield.inspection?.planningFacts(successor?.missingPackage),
                challenges,
                planningAssignment,
                verificationPlanningAssignment(greenfield.genesis.hash, greenfield.genesis.productIntent,
                    greenfield.definition.acceptanceCriteria.map { it.description }),
            ),
        )
        val blueprint = greenfield?.genesis?.blueprint
        val moduleRequirement = if (greenfield?.buildPrepared == true) {
            "The build configuration is already verified for this scaffold. Do not edit or add build configuration. " +
                "Use the admitted build targets and verification commands; plan only remaining application and test files."
        } else if (blueprint?.modules?.isEmpty() == true) {
            "The admitted blueprint has a single root build target. Plan the root build and its source and test files without adding another build target."
        } else blueprint?.gradleModuleProjects().orEmpty()
            .takeIf { it.isNotEmpty() }?.let {
                "Include $GRADLE_SETTINGS_PATH and make its purpose register Gradle project paths ${it.joinToString()}. " +
                    "Plan build wiring for each subproject that owns sources: include its own build script or include " +
                    "$GRADLE_ROOT_BUILD_PATH with the purpose of configuring that subproject, not the root project. " +
                    "Place tests under their owning subproject and plan for the admitted Gradle checks to execute them."
            }.orEmpty()
        val revisionObjective = successor?.revisionObjective
        val revisionInstruction = if (successor == null) "" else if (revisionObjective != null) """
            The reviewed outcome evidence supports SIMPLIFY. Revise only ${successor.affectedPaths}.
            Remove the unnecessary ${revisionObjective.requirement.claim.capability} prerequisite, its justification and its alternative from each listed file.
            Preserve all other dependencies, alternatives, paths, criterion indexes and checks. Return one replacement per listed file and nothing else.
            Prior operations: ${json.encodeToString(requireNotNull(greenfield?.definition?.greenfieldDelivery).files.filter { it.path in successor.affectedPaths })}
        """.trimIndent() else """
            Revise the admitted file plan because build evidence ${successor.failedChecks} and the inspected compile classpath contradict ${successor.missingPackage}.
            Return replacements ONLY for these affected files: ${successor.affectedPaths}. Preserve each path and the product requirements.
            Select a supported alternative, not a new dependency. If the missing package is mandatory, return an empty files array for owner review.
            Orchard retains all other files and checks, relocating only an unwired integration test under the verified test root.
            Use the compiledAlternative on its exact path. Name the verified API in that file's purpose and declare its external package.
            Compilation only proves the supplied invocation, not runtime behavior. Never infer missing historical output.
        """.trimIndent() + rejectedCall?.let {
            "\nREVISE_IMPLEMENTATION: the compiler rejected ${json.encodeToString(it)}. Use the exact compiledAlternative as the justification."
        }.orEmpty()
        val prompt = if (discovery != null) """
            Discover alternatives for the contradicted dependency. Do not draft files or choose a final plan.
            Infer the required behavior from admitted obligations and retained consumers. Use available artifacts or standard APIs.
            Return only {"candidates":[{"path":"affected path","owner":"qualified.Type","operation":"INSTANCE","member":"method","parameters":[],"result":"qualified.Type"}]}.
            Rank up to three independent alternatives, best first. Each must distinguish a viable replacement by a concrete call.
            Use CONSTRUCTOR (empty member and owner as result), STATIC or INSTANCE. Use fully qualified Java types or primitives,
            at most six parameters, no generics, arrays, source code or commands. Return an empty list if mandatory or uncertain.
            Orchard checks calls with the pinned compiler. Neither a name nor your prediction is evidence.
            $envelopeJson
        """.trimIndent() else if (greenfield == null) "$systemPrompt\n\nAuthoritative workflow step envelope:\n$envelopeJson" else """
            Plan one coherent first implementation of the original requirement using the admitted Genesis and verification commands below.
            Return only {"files":[{"path":"exact/relative/name.ext","purpose":"what this file must implement or verify","criterionIndexes":[]${if (greenfield.inspection != null) ""","compilePackages":[],"alternatives":[],"justifications":[]""" else ""}}]}.
            Connect each operation to the zero-based acceptanceCriteria indexes it serves. [] retains all checks. Never drop an existing obligation.
            Use 1 to $MAX_GREENFIELD_FILES exact files, enough for the runnable implementation and all requested tests in a single change.
            For an existing file, choose only one of editablePaths. Orchard decides whether to create or modify each file from the scaffold.
            Do not include file contents, shell commands, glob paths, or metadata.
            Allocate unit and integration test files when required. Ensure the admitted commands can execute them,
            not just report success. Keep the admitted module layout, behavior, decisions, and verification commands.
            $moduleRequirement
            $revisionInstruction
            ${if (greenfield.inspection != null) """For each compilePackages entry justify one capability against a zero-based admitted criterion:
            {"prerequisite":"external.package","criterionIndex":0,"purpose":"required capability","lossIfOmitted":"what would break","check":{"path":"same file path","owner":"qualified.Type","operation":"INSTANCE","member":"method","parameters":[],"result":"qualified.Type"}}.
            Use a concrete call the implementation needs, not an artificial use. Use STATIC, INSTANCE or CONSTRUCTOR (empty member, result = owner), qualified Java types or primitives, at most six parameters. Orchard tests the same call with and without the provider. Prefer existing capabilities. Do not invent product requirements.""" else ""}
            ${if (greenfield.inspection != null) """Challenge optional dependencies: for each interchangeable package in compilePackages, supply an alternatives entry {"prerequisite":"chosen.package","alternative":"other.package"} where possible. Do not change product requirements. Orchard verifies package presence independently; a package is not proof of API compatibility.""" else ""}
            ${if (greenfield.inspection != null) "Use observed main and test roots. List exact external Java package names needed by each main Java file in compilePackages (not JDK packages, test dependencies or artifact names). Use [] for none. Do not assume unlisted frameworks or APIs newer than the compiler release." else ""}

            $envelopeJson
        """.trimIndent()
        val estimatedInputTokens = estimateModelTokens(prompt)
        val inputRemaining = history.fold(profile.inputBudgetTokens) { limit, prior -> minOf(limit, prior.profile.inputBudgetTokens) } -
            history.sumOf { it.inputTokens }
        val outputRemaining = history.fold(profile.outputBudgetTokens) { limit, prior -> minOf(limit, prior.profile.outputBudgetTokens) } -
            history.sumOf { it.outputTokens }
        if (estimatedInputTokens > inputRemaining || outputRemaining <= 0) {
            return result(ProposalGenerationStatus.CONTEXT_BUDGET_EXCEEDED,
                "Estimated input $estimatedInputTokens; remaining input $inputRemaining, output $outputRemaining.")
        }
        val admission = resourceController.acquire(modelProvider.resourceDemand(profile), ModelWorkPriority.INTERACTIVE)
        val lease = admission.lease ?: return result(
            if (admission.evidence.decision == ResourceAdmissionDecision.TELEMETRY_UNAVAILABLE) {
                ProposalGenerationStatus.RESOURCE_TELEMETRY_UNAVAILABLE
            } else {
                ProposalGenerationStatus.RESOURCE_CAPACITY_UNAVAILABLE
            }
        )
        val startedAt = System.nanoTime()
        val generation = try {
            lease.use {
                if (discovery != null) modelProvider.executeApiDiscovery(
                    prompt, minOf(768, outputRemaining), inputRemaining + outputRemaining,
                ) else if (greenfield != null) modelProvider.executeGreenfieldFilePlan(
                    prompt,
                    outputRemaining,
                    inputRemaining + outputRemaining,
                    greenfield.inspection?.observed?.packages?.takeIf { names ->
                        names.size <= 1_024 && names.sumOf { it.length } <= 48_000
                    },
                ) else modelProvider.executeWorkDefinition(
                    prompt,
                    profile.outputBudgetTokens,
                    profile.inputBudgetTokens + profile.outputBudgetTokens,
                )
            }
        } catch (exception: CancellationException) {
            recordExecution(
                profile,
                binding,
                step.id,
                workItemId,
                envelopeJson,
                prompt,
                generation = null,
                latencyMillis = elapsedMillis(startedAt),
                schemaValid = false,
                resourceAdmission = admission.evidence,
            )
            throw exception
        } catch (error: Exception) {
            val recorded = recordExecution(
                profile,
                binding,
                step.id,
                workItemId,
                envelopeJson,
                prompt,
                generation = null,
                latencyMillis = elapsedMillis(startedAt),
                schemaValid = false,
                resourceAdmission = admission.evidence,
            ) ?: return result(ProposalGenerationStatus.STORAGE_UNAVAILABLE)
            check(recorded.outputHash == null)
            return result(ProposalGenerationStatus.MODEL_UNAVAILABLE,
                "Provider execution for ${binding.bindingId} did not complete (${error.javaClass.simpleName}).")
        }
        val outputWithinBudget = generation.promptTokens <= inputRemaining &&
            generation.completionTokens <= outputRemaining
        if (discovery != null) {
            val link = requireNotNull(successor)
            val candidates = if (!outputWithinBudget || generation.completionTokens > 768) null else try {
                Json.decodeFromString<ApiDiscovery>(generation.text).candidates.takeIf { checks ->
                    checks.size in 1..3 && checks.distinct().size == checks.size &&
                        checks.all { it.validFor(link.affectedPaths) && it.packageName != link.missingPackage }
                }
            } catch (_: kotlinx.serialization.SerializationException) {
                null
            }
            val observation = recordExecution(profile, binding, step.id, workItemId, envelopeJson, prompt, generation,
                elapsedMillis(startedAt), candidates != null, admission.evidence,
                compileRejection = if (candidates == null) "INVALID_DISCOVERY" else null)
                ?: return result(ProposalGenerationStatus.STORAGE_UNAVAILABLE)
            if (candidates == null) return result(ProposalGenerationStatus.INVALID_OUTPUT, "No valid bounded API checks proposed.")
            val evidence = try {
                LocalCodingWorkspaceGateway().reconcilePlanning(workspace, link, discovery, observation, candidates)
            } catch (error: IllegalArgumentException) {
                return result(ProposalGenerationStatus.INVALID_OUTPUT, "API inspection unavailable: ${error.message}")
            } catch (error: java.io.IOException) {
                return result(ProposalGenerationStatus.STORAGE_UNAVAILABLE, "API inspection failed: ${error.message}")
            }
            return result(ProposalGenerationStatus.CHECKS_RECORDED, evidence.hash)
        }
        var prerequisites = emptyList<PrerequisiteFinding>()
        var objective: AttentionObjective? = null
        var transition: AttentionTransition? = null
        var inspectingDependencies = false
        val decoded = if (outputWithinBudget) {
            runCatching {
                if (greenfield == null) strictOutputJson.decodeFromString<DefinitionProposalOutput>(generation.text)
                else {
                    val proposed = Json.decodeFromString<GreenfieldFilePlanOutput>(generation.text).files.map { file ->
                        GreenfieldFileOperation(
                            file.path,
                            if (file.path in greenfield.editablePaths) GreenfieldFileAction.MODIFY else GreenfieldFileAction.CREATE,
                            file.purpose,
                            file.compilePackages,
                            file.alternatives,
                            file.criterionIndexes,
                            file.justifications,
                        )
                    }
                    val files = if (successor == null) proposed else greenfield.successorFiles(proposed)
                    val definition = greenfield.definitionFor(files)
                    val diagnostic = greenfield.diagnostic(requireNotNull(definition.greenfieldDelivery),
                        verify = { reasons ->
                            inspectingDependencies = true
                            LocalCodingWorkspaceGateway().challengeDependencies(workspace, greenfield, reasons)
                                .also { inspectingDependencies = false }
                        },
                        onObjective = { objective = it },
                        onTransition = { transition = it },
                    ) { prerequisites = it }
                    require(diagnostic == null) { requireNotNull(diagnostic) }
                    reconciliation?.verified?.let { check ->
                        val file = proposed.single { it.path == check.path }
                        if (rejectedCall != null) require(file.justifications.any {
                            it.prerequisite == check.packageName && it.check == check
                        }) { "The revised dependency must use the verified invocation on its admitted path." }
                        require(check.owner.substringAfterLast('.') in file.purpose &&
                            (check.packageName !in requireNotNull(greenfield.inspection).observed.packages ||
                                check.packageName in file.compilePackages)) {
                            "The revised operation must reference the compiled alternative and declare its external package."
                        }
                    }
                    DefinitionProposalOutput(definition)
                }
            }
        } else null
        val output = decoded?.getOrNull()
        val execution = recordExecution(
            profile,
            binding,
            step.id,
            workItemId,
            envelopeJson,
            prompt,
            generation,
            elapsedMillis(startedAt),
            output != null,
            admission.evidence,
            prerequisites = prerequisites,
            dependencyObjective = objective,
            dependencyTransition = transition,
            compileRejection = if (greenfield == null || output != null) null else when {
                !outputWithinBudget -> "OUTPUT_BUDGET"
                inspectingDependencies -> "DEPENDENCY_INSPECTION_FAILED"
                objective != null -> "DEPENDENCY_${objective?.decision}"
                prerequisites.any { it.decision == CapabilityDecision.CONTRADICTED } -> "UNAVAILABLE_PACKAGE"
                prerequisites.any { it.decision == CapabilityDecision.UNRESOLVED } -> "UNRESOLVED_PACKAGE"
                else -> "INVALID_PROPOSAL"
            },
        ) ?: return result(ProposalGenerationStatus.STORAGE_UNAVAILABLE)
        if (output == null) {
            val failure = decoded?.exceptionOrNull()
            if (inspectingDependencies && failure is java.io.IOException) {
                return result(ProposalGenerationStatus.STORAGE_UNAVAILABLE, "Dependency inspection failed: ${failure.message}")
            }
            if (objective != null) return result(ProposalGenerationStatus.INVALID_OUTPUT, requireNotNull(failure?.message))
            val diagnostic = if (!outputWithinBudget) {
                "Model output exceeded the execution profile budget."
            } else {
                decoded?.exceptionOrNull()?.message
                    ?.lineSequence()
                    ?.firstOrNull()
                    ?.take(256)
                    ?.let { "Definition JSON did not match the required schema: $it" }
                    ?: "Definition JSON did not match the required schema."
            }
            return result(ProposalGenerationStatus.INVALID_OUTPUT, diagnostic)
        }
        val recorded = workspace.recordDefinitionProposal(
            workItemId = workItemId,
            actor = COLLABORATOR_LOCAL_LLM,
            content = DefinitionProposalContent(output.definition, output.observations, output.assumptions,
                successorOfRunId = successor?.sourceRunId),
            provenance = DefinitionExecutionProvenance(
                executor = "profile:${profile.id}",
                model = binding.model,
                executionProfileId = profile.id,
                bindingFingerprint = modelBindingFingerprint(binding),
                promptVersion = PROMPT_VERSION,
                promptHash = sha256(prompt),
                contextHash = sha256(envelopeJson),
                outputHash = sha256(generation.text),
                executionId = execution.executionId,
            ),
            conversationCommand = conversationCommand,
        )
        return when (recorded.status) {
            DefinitionCollaborationStatus.RECORDED -> ProposalGenerationResult(
                ProposalGenerationStatus.CREATED,
                recorded.snapshot,
            )
            DefinitionCollaborationStatus.WORKFLOW_ALREADY_STARTED -> result(ProposalGenerationStatus.WORKFLOW_ALREADY_STARTED)
            DefinitionCollaborationStatus.WORK_ITEM_NOT_FOUND -> result(ProposalGenerationStatus.WORK_ITEM_NOT_FOUND)
            DefinitionCollaborationStatus.STORAGE_UNAVAILABLE -> result(ProposalGenerationStatus.STORAGE_UNAVAILABLE)
            DefinitionCollaborationStatus.PROPOSAL_NOT_FOUND,
            DefinitionCollaborationStatus.INVALID_RECORD -> result(
                ProposalGenerationStatus.INVALID_OUTPUT,
                recorded.diagnostic.ifBlank { "Definition JSON decoded but failed semantic validation." },
            )
        }
    }

    private fun result(status: ProposalGenerationStatus, diagnostic: String = ""): ProposalGenerationResult =
        ProposalGenerationResult(status, workspace.snapshot(MESSAGE_DEFINITION_COLLABORATION), diagnostic)

    private fun recordExecution(
        profile: ModelExecutionProfile,
        binding: ModelBindingProfile,
        workflowStepId: String,
        workItemId: Int,
        envelopeJson: String,
        prompt: String,
        generation: ModelGeneration?,
        latencyMillis: Long,
        schemaValid: Boolean,
        resourceAdmission: com.orchard.backend.resource.ResourceAdmissionEvidence,
        compileRejection: String? = null,
        prerequisites: List<PrerequisiteFinding> = emptyList(),
        dependencyObjective: AttentionObjective? = null,
        dependencyTransition: AttentionTransition? = null,
    ) = workspace.recordModelExecution(
        ModelExecutionObservationDraft(
            profile = profile,
            binding = binding,
            workflowStepId = workflowStepId,
            workItemId = workItemId,
            envelopeHash = sha256(envelopeJson),
            promptHash = sha256(prompt),
            outputHash = generation?.text?.let(::sha256),
            inputTokens = generation?.promptTokens ?: estimateModelTokens(prompt),
            outputTokens = generation?.completionTokens ?: 0,
            latencyMillis = latencyMillis,
            schemaValid = schemaValid,
            resourceAdmission = resourceAdmission,
            compileRejection = compileRejection,
            prerequisites = prerequisites,
            dependencyObjective = dependencyObjective,
            dependencyTransition = dependencyTransition,
        )
    )

    private fun elapsedMillis(startedAt: Long): Long = (System.nanoTime() - startedAt) / 1_000_000

    private fun compatibleProviders(profile: ModelExecutionProfile): List<ModelProvider> = modelProviders.filter { provider ->
        val binding = provider.bindingProfile()
        binding.contextWindowTokens.toLong() >=
            profile.inputBudgetTokens.toLong() + profile.outputBudgetTokens.toLong() &&
            binding.capabilities.containsAll(profile.requiredCapabilities)
    }

    private companion object {
        const val PROMPT_VERSION = 1
        const val MIN_INPUT_TOKENS = 1_024
        const val MIN_OUTPUT_TOKENS = 256
        const val MAX_PROFILE_TOKENS = 1_000_000

        fun loadPrompt(): String {
            val stream = requireNotNull(
                DefinitionIntelligenceService::class.java.getResourceAsStream(
                    "/default-system-prompts/work_definition_agent.md"
                )
            ) { "Missing Work Definition agent prompt" }
            return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
    }
}

@Serializable
internal data class GreenfieldFilePlanOutput(val files: List<GreenfieldFileIntent>)

@Serializable
internal data class GreenfieldFileIntent(
    val path: String,
    val purpose: String,
    val compilePackages: List<String> = emptyList(),
    val alternatives: List<PackageAlternative> = emptyList(),
    val criterionIndexes: List<Int> = emptyList(),
    val justifications: List<DependencyJustification> = emptyList(),
)

@Serializable
private data class GreenfieldPlanningEnvelope(
    val originalRequirement: String,
    val admittedGenesis: com.orchard.backend.workspace.ProjectGenesisRevision,
    val admittedDefinition: com.orchard.backend.workspace.WorkDefinitionSubmission,
    val basis: com.orchard.backend.workspace.GreenfieldDeliveryBasis,
    val trackedPaths: List<String>,
    val editablePaths: List<String>,
    val gradle: GradlePlanningFacts?,
    val challenges: List<PrerequisiteFinding>,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val planningAssignment: ModelAssignment? = null,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val verificationAssignment: ModelAssignment? = null,
)

@Serializable
private data class CompiledCorrectionEnvelope(
    val productIntent: String,
    val decisions: List<com.orchard.backend.workspace.ArchitectureDecision>,
    val obligations: com.orchard.backend.workspace.WorkDefinitionSubmission,
    val successor: com.orchard.backend.workspace.CompileSuccessor,
    val retainedFiles: List<com.orchard.backend.workspace.GreenfieldFileOperation>,
    val reconciliationHash: String?,
    val compiledAlternative: JavaApiCheck?,
    val release: Int?,
    val artifacts: List<String>,
    val rejectedPrerequisites: List<PrerequisiteFinding>,
)

@Serializable
private data class DefinitionWorkflowStepEnvelope(
    val envelopeVersion: Int = 1,
    val profile: ModelExecutionProfile,
    val workflowStepId: String,
    val workflowStepVersion: Int,
    val allowedActions: List<String>,
    val forbiddenActions: List<String>,
    val requiredOutputSchema: String,
    val context: DefinitionStepContext,
)

@Serializable
private data class DefinitionProposalOutput(
    val definition: com.orchard.backend.workspace.WorkDefinitionSubmission,
    val observations: List<String> = emptyList(),
    val assumptions: List<String> = emptyList(),
)

private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8))
    .joinToString(separator = "") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }