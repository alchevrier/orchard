package com.orchard.backend.workspace

import com.orchard.backend.agent.GradleCapabilityReceipt
import com.orchard.backend.agent.JavaApiCheck
import com.orchard.backend.agent.omissionMethodHash
import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.attention.AttentionClaim
import com.orchard.backend.attention.AttentionCondition
import com.orchard.backend.attention.AttentionDependencyGraph
import com.orchard.backend.attention.AttentionEvaluation
import com.orchard.backend.attention.AttentionEvidence
import com.orchard.backend.attention.AttentionEvidenceKind
import com.orchard.backend.attention.AttentionFact
import com.orchard.backend.attention.AttentionRequirement
import com.orchard.backend.attention.AttentionObjective
import com.orchard.backend.attention.DependencyAction
import com.orchard.backend.attention.OutcomeChallenge
import com.orchard.backend.attention.outcomeEdges
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.BuildCapabilities
import com.orchard.backend.attention.DependencyTrial
import com.orchard.backend.attention.INVOCATION_SUPPORTED
import com.orchard.backend.attention.INVOCATION_WITHOUT_PROVIDER
import com.orchard.backend.attention.PrerequisiteFinding

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlinx.serialization.json.Json

internal const val MAX_GREENFIELD_FILES = 12
internal const val MAX_COMPILE_PACKAGES = 12
private val PACKAGE_NAME = Regex("""[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*""")

internal fun DependencyJustification.requirements(
    order: Int, mandatory: Boolean, receipt: GradleCapabilityReceipt,
    capabilities: BuildCapabilities,
    criteria: List<Int>, admitted: List<AcceptanceCriterion>, challenges: List<OutcomeChallenge>,
): List<Pair<AttentionRequirement, AttentionEvidence?>> {
    val subject = check.subject(prerequisite)
    val baseline = capabilities.assessSource(check.path, INVOCATION_SUPPORTED, subject)
    val control = capabilities.assessSource(check.path, INVOCATION_WITHOUT_PROVIDER, subject)
    val source = baseline.observation?.source?.takeIf { it == control.observation?.source }
    val trial = source?.let { DependencyTrial(baseline.decision, control.decision) }
    fun edge(condition: AttentionCondition, decision: CapabilityDecision?): Pair<AttentionRequirement, AttentionEvidence?> {
        val claim = AttentionClaim(prerequisite, condition, check.path, omissionMethodHash,
            stagedPlanHash("${receipt.hash}:${Json.encodeToString(check)}"))
        val requirement = AttentionRequirement(order, claim, mandatory, listOf(criterionIndex), purpose, lossIfOmitted)
        val evidence = if (source == null || decision == null) null else
            AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL, source, decision))
        return requirement to evidence
    }
    val implementation = edge(AttentionCondition.NECESSARY, null).first
    val alternatives = challenges.outcomeEdges(implementation.copy(criterionIndexes = criteria), admitted)
    if (alternatives.isNotEmpty() && trial == null) return alternatives
    val applicable = edge(AttentionCondition.APPLICABLE, trial?.withDependency)
    if (trial?.withDependency != CapabilityDecision.SUPPORTED) return listOf(applicable) + alternatives
    // Removing a provider jar can also remove other packages. Only credit a direct type reference.
    val referencesPackage = (check.parameters + check.owner + check.result).any { it.substringBeforeLast('.', "") == prerequisite }
    val necessity = if (!referencesPackage && trial.necessity == CapabilityDecision.SUPPORTED)
        CapabilityDecision.UNRESOLVED else trial.necessity
    return listOf(applicable, edge(AttentionCondition.NECESSARY, necessity)) + alternatives
}

internal fun WorkDefinitionSubmission.capabilityCriteria(files: List<GreenfieldFileOperation>): List<Int> =
    files.flatMap { it.criterionIndexes.ifEmpty { acceptanceCriteria.indices.toList() } }.distinct().sorted()

internal fun WorkDefinitionSubmission.observationTransition(
    challenge: OutcomeChallenge, intent: String, plan: RepositoryExecutionPlan?,
    before: List<OutcomeChallenge>, after: List<OutcomeChallenge>,
): com.orchard.backend.attention.AttentionTransition? {
    val files = greenfieldDelivery?.files ?: return null
    val capability = challenge.claim.capability
    val mandatory = requiresPackage(capability) || intent.contains(capability, true)
    val operations = plan?.content?.operations
    val dependencies = operations?.associate { it.order to it.dependsOnOrders }
        ?: files.indices.associate { it + 1 to emptyList<Int>() }
    val orders = operations?.map { it.order to it.path } ?: files.mapIndexed { index, file -> index + 1 to file.path }
    val consumers = files.filter { capability in it.compilePackages }
    val criteria = capabilityCriteria(consumers)
    if (criteria.none { acceptanceCriteria[it] == challenge.criterion }) return null
    val scope = consumers.singleOrNull()?.path ?: "paths:${stagedPlanHash(Json.encodeToString(consumers.map { it.path }))}"
    val requirements = consumers.map { file ->
        val order = orders.singleOrNull { it.second == file.path }?.first ?: return null
        val reason = file.justifications.singleOrNull { it.prerequisite == capability } ?: return null
        AttentionRequirement(order, challenge.claim.copy(scope = scope), mandatory, criteria,
            reason.purpose, reason.lossIfOmitted)
    }
    fun evaluate(related: List<OutcomeChallenge>): AttentionEvaluation {
        val edges = requirements.flatMap { related.outcomeEdges(it, acceptanceCriteria) }
        return AttentionDependencyGraph(dependencies, edges.map { it.first }).evaluate(edges.mapNotNull { it.second })
    }
    return evaluate(after).transitionFrom(evaluate(before))
}

private fun evaluateJustifications(
    files: List<GreenfieldFileOperation>, definition: WorkDefinitionSubmission, intent: String,
    receipt: GradleCapabilityReceipt, observations: List<DependencyObservation>,
    challenges: List<OutcomeChallenge>,
): AttentionEvaluation {
    val capabilities = receipt.capabilitiesFor(observations)
    val edges = files.flatMapIndexed { index, file ->
        file.justifications.flatMap { reason ->
            reason.requirements(index + 1, definition.requiresPackage(reason.prerequisite) ||
                intent.contains(reason.prerequisite, true), receipt, capabilities,
                definition.capabilityCriteria(files.filter { reason.prerequisite in it.compilePackages }),
                definition.acceptanceCriteria, challenges)
        }
    }
    return AttentionDependencyGraph(files.indices.associate { it + 1 to emptyList<Int>() }, edges.map { it.first })
        .evaluate(edges.mapNotNull { it.second })
}

private fun CompileSuccessor.missingDependencyConfirmed(capabilities: BuildCapabilities): Boolean {
    val prerequisite = missingPackage ?: return false
    return affectedPaths.isNotEmpty() && affectedPaths.all {
        capabilities.dependency(it, prerequisite).decision == CapabilityDecision.CONTRADICTED
    }
}

internal const val GRADLE_SETTINGS_PATH = "settings.gradle.kts"
internal const val GRADLE_ROOT_BUILD_PATH = "build.gradle.kts"
internal const val GRADLE_WRAPPER_PROPERTIES_PATH = "gradle/wrapper/gradle-wrapper.properties"

internal fun RepositoryBlueprint.gradleModuleProjects(): List<String> {
    if (GreenfieldToolchain.from(toolchain) != GreenfieldToolchain.GRADLE) return emptyList()
    // Older blueprints use the module list for root-project source directories as well.
    return modules.filterNot { it.substringBefore('/') in ROOT_GRADLE_SOURCE_DIRECTORIES }
        .map { ":" + it.replace('/', ':') }.distinct().sorted()
}

internal fun RepositoryBlueprint.gradleScaffoldProjects(): List<String> {
    val projects = gradleModuleProjects()
    return if (projects.isEmpty() || modules.any { it.substringBefore('/') in ROOT_GRADLE_SOURCE_DIRECTORIES }) {
        listOf(":") + projects
    } else projects
}

internal data class GreenfieldGradleModule(
    val projectPath: String,
    val sourceRoot: String,
    val buildScripts: List<String>,
)

private fun gradleProjectDirectory(project: String): String = project.removePrefix(":").replace(':', '/')

internal fun greenfieldGradleModules(projects: List<String>, paths: Set<String>): List<GreenfieldGradleModule> =
    projects.mapNotNull { project ->
        val directory = gradleProjectDirectory(project)
        val sourceRoot = "$directory/src/"
        if (paths.none { it.startsWith(sourceRoot) }) return@mapNotNull null
        val buildScripts = listOf("$directory/build.gradle.kts", "$directory/build.gradle", GRADLE_ROOT_BUILD_PATH)
        GreenfieldGradleModule(project, sourceRoot, buildScripts.filter { it in paths })
    }

internal fun RepositoryBlueprint.gradleSourceOwnershipDiagnostic(paths: Set<String>): String? {
    val projects = gradleModuleProjects()
    if (projects.isEmpty()) return null
    val roots = projects.map { "${gradleProjectDirectory(it)}/src/" } +
        if (modules.any { it.substringBefore('/') in ROOT_GRADLE_SOURCE_DIRECTORIES }) listOf("src/") else emptyList()
    val misplaced = paths.filter { path ->
        (path.startsWith("src/") || "/src/" in path) && roots.none { path.startsWith(it) }
    }
    return misplaced.takeIf { it.isNotEmpty() }?.joinToString(
        prefix = "Admitted Gradle sources must belong to a declared project (${roots.joinToString()}): ",
        postfix = ".",
    )
}

internal fun List<GreenfieldGradleModule>.buildWiringDiagnostic(): String? =
    filter { it.buildScripts.isEmpty() }.takeIf { it.isNotEmpty() }?.let { missing ->
        "The initial file plan must authorize build wiring for Gradle projects ${missing.joinToString { it.projectPath }}: " +
            "modify $GRADLE_ROOT_BUILD_PATH to configure the subprojects or include their own build scripts."
    }

internal data class GreenfieldPlanningContext(
    val basis: GreenfieldDeliveryBasis,
    val definition: WorkDefinitionSubmission,
    val genesis: ProjectGenesisRevision,
    val head: RepositoryHead,
    val trackedPaths: Set<String>,
    val inspection: GradleCapabilityReceipt? = null,
    val successor: CompileSuccessor? = null,
    val reconciliation: PlanningReconciliation? = null,
    val trials: List<DependencyObservation> = emptyList(),
    val challenges: List<OutcomeChallenge> = emptyList(),
) {
    val buildPrepared: Boolean get() = basis.buildReceiptHash != null
    val editablePaths: List<String> = trackedPaths.filter {
        it in GREENFIELD_SCAFFOLD_EDITABLE && (!buildPrepared || it == "README.md")
    }.sorted()

    fun successorFiles(proposed: List<GreenfieldFileOperation>): List<GreenfieldFileOperation> {
        val link = requireNotNull(successor)
        val observed = requireNotNull(inspection)
        require(proposed.map { it.path }.sorted() == link.affectedPaths.sorted()) {
            "The planner must replace exactly the affected operations or escalate to the definition owner."
        }
        return requireNotNull(definition.greenfieldDelivery).files.map { prior ->
            proposed.singleOrNull { it.path == prior.path } ?: if (observed.sourceDiagnostic(prior.path) != null) {
                val root = requireNotNull(observed.observed.testRoots.singleOrNull()) { "A unique verified test root is required." }
                prior.copy(path = "$root/${prior.path.removePrefix("src/integrationTest/java/")}")
            } else prior
        }
    }

    fun definitionFor(files: List<GreenfieldFileOperation>): WorkDefinitionSubmission = definition.copy(
        repositoryEvidenceSelectors = emptyList(),
        repositoryCoordinates = (trackedPaths.filter { path ->
            path != "README.md" && (path in editablePaths || buildPrepared && path in genesis.blueprint?.buildPreparationPaths().orEmpty())
        }.sorted() + files.filter {
            it.action == GreenfieldFileAction.MODIFY
        }.map { it.path }).distinct().mapIndexed { index, path ->
            RepositoryCoordinate("scaffold-${index + 1}", path, definition.scope.indices.toList())
        },
        greenfieldDelivery = GreenfieldDeliveryPlan(basis, files, successor),
    )

    fun discoveryBasis(history: List<ModelExecutionObservation>): String? {
        val link = successor ?: return null
        val missingPackage = link.missingPackage ?: return null
        if (link.revisionObjective != null ||
            history.size > 1 || inspection?.hash != link.inspectionHash ||
            !link.missingDependencyConfirmed(inspection.capabilities) ||
            definition.requiresPackage(missingPackage) || genesis.productIntent.contains(missingPackage, true)
        ) return null
        val prior = history.singleOrNull()
        if (prior != null && (prior.schemaValid ||
            (prior.compileRejection != null && prior.compileRejection != "UNAVAILABLE_PACKAGE") ||
            prior.prerequisites.any { it.mandatory && it.decision != CapabilityDecision.SUPPORTED } ||
            prior.outputHash.isNullOrBlank() || prior.inputTokens !in 1 until prior.profile.inputBudgetTokens ||
            prior.outputTokens !in 1 until prior.profile.outputBudgetTokens)) return null
        return stagedPlanHash("${Json.encodeToString(link)}:" +
            "${prior?.executionId}:${prior?.outputHash}:${com.orchard.backend.agent.apiMethodHash}")
    }

    fun correctionBasis(history: List<ModelExecutionObservation>): ModelExecutionObservation? {
        val link = successor ?: return null
        val receipt = inspection?.takeIf { it.hash == link.inspectionHash } ?: return null
        val evidence = reconciliation ?: return null
        val discoveryIndex = history.indexOfFirst { it.executionId == evidence.executionId }
        if (discoveryIndex < 0 || !history[discoveryIndex].schemaValid) return null
        if (discoveryIndex != history.lastIndex) {
            val rejected = history.last()
            val blocked = rejected.prerequisites.filter { it.decision != CapabilityDecision.SUPPORTED }
            if (discoveryIndex != 0 || history.size != 2 || rejected.schemaValid) return null
            if (rejected.compileRejection == "DEPENDENCY_REPLAN") {
                if (blocked.isNotEmpty() || rejectedInvocation(rejected) == null) return null
            } else if (rejected.compileRejection != "UNAVAILABLE_PACKAGE" || blocked.isEmpty() || blocked.any {
                    it.mandatory || it.evidenceHash != receipt.hash || it.definitionHash != link.sourceDefinitionHash ||
                        it.path != evidence.verified?.path || it.prerequisite == link.missingPackage ||
                        it.decision != CapabilityDecision.CONTRADICTED || it.alternative != evidence.verified?.packageName ||
                        it.alternativeDecision != CapabilityDecision.SUPPORTED
                }) return null
        }
        return history.lastOrNull()?.takeIf {
            evidence.basis == discoveryBasis(history.take(discoveryIndex)) && evidence.supportedBy(receipt) &&
                evidence.verified?.validFor(link.affectedPaths) == true &&
                history.sumOf { event -> event.inputTokens } < history.minOf { event -> event.profile.inputBudgetTokens } &&
                history.sumOf { event -> event.outputTokens } < history.minOf { event -> event.profile.outputBudgetTokens }
        }
    }

    fun rejectedInvocation(rejected: ModelExecutionObservation): JavaApiCheck? {
        val objective = rejected.dependencyObjective ?: return null
        val replacement = reconciliation?.verified ?: return null
        val receipt = inspection ?: return null
        val requirement = objective.requirement
        if (objective.action != DependencyAction.REVISE_IMPLEMENTATION || requirement.mandatory ||
            requirement.claim.scope != replacement.path || requirement.claim.capability != replacement.packageName ||
            rejected.dependencyTransition?.objective != objective) return null
        return trials.singleOrNull {
            it.hash == objective.evidenceReferences.singleOrNull() && it.inspectionHash == receipt.hash &&
                it.methodHash == omissionMethodHash && it.prerequisite == replacement.packageName &&
                it.check.path == replacement.path && it.check != replacement &&
                it.trial.withDependency == CapabilityDecision.CONTRADICTED
        }?.check
    }

    fun diagnostic(
        plan: GreenfieldDeliveryPlan,
        persistedProposal: Boolean = false,
        verify: ((List<DependencyJustification>) -> List<DependencyObservation>)? = null,
        onObjective: (AttentionObjective) -> Unit = {},
        onTransition: ((com.orchard.backend.attention.AttentionTransition) -> Unit)? = null,
        record: (List<PrerequisiteFinding>) -> Unit = {},
    ): String? {
        if (plan.basis != basis) return "The admitted Genesis, definition, dispatch, or scaffold revision changed."
        if (plan.successor != successor) return "The compile successor authority changed."
        if (successor != null) {
            val original = requireNotNull(definition.greenfieldDelivery)
            if (inspection?.hash != successor.inspectionHash) return "The successor inspection changed."
            val objective = successor.revisionObjective
            if (objective == null && !successor.missingDependencyConfirmed(inspection.capabilities))
                return "The missing compile package is no longer confirmed."
            if (original.files.size != plan.files.size) return "A successor cannot widen or drop file ownership."
            var moved = 0
            for (prior in original.files) {
                val destination = if (inspection.sourceDiagnostic(prior.path) != null) {
                    if (objective != null) return "An evidence revision cannot relocate a source."
                    if (!prior.path.startsWith("src/integrationTest/java/") || prior.action != GreenfieldFileAction.CREATE ||
                        ++moved > 1 || inspection.observed.testRoots.size != 1
                    ) return "Only one unwired integration test may move to a verified test root."
                    inspection.observed.testRoots.single() + "/" + prior.path.removePrefix("src/integrationTest/java/")
                } else prior.path
                val replacement = plan.files.singleOrNull { it.path == destination && it.action == prior.action }
                    ?: return "The successor must retain $destination and its admitted file action."
                if (prior.path !in successor.affectedPaths && replacement != prior.copy(path = destination)) {
                    return "The successor cannot change the instruction or checks for ${prior.path}."
                }
                if (objective?.action == DependencyAction.SIMPLIFY && prior.path in successor.affectedPaths) {
                    val removed = objective.requirement.claim.capability
                    if (replacement.compilePackages != prior.compilePackages - removed ||
                        replacement.justifications != prior.justifications.filterNot { it.prerequisite == removed } ||
                        replacement.alternatives != prior.alternatives.filterNot { it.prerequisite == removed } ||
                        replacement.criterionIndexes != prior.criterionIndexes ||
                        replacement.purpose == prior.purpose || replacement.purpose.contains(removed, true)
                    ) return "Simplification must remove only $removed and replace its instruction for ${prior.path}."
                }
                if (!replacement.criteria().containsAll(prior.criteria())) {
                    return "The successor cannot drop verification obligations for ${prior.path}."
                }
            }
            if (original.files.none { it.path in successor.affectedPaths && it !in plan.files }) {
                return "The successor must revise a contradicted file instruction."
            }
        }
        if (!head.clean) return "The greenfield scaffold must have a clean Git head."
        if (plan.files.size !in 1..MAX_GREENFIELD_FILES || plan.files.none { it.action == GreenfieldFileAction.CREATE }) {
            return "The initial file plan requires at least one CREATE and at most $MAX_GREENFIELD_FILES files."
        }
        val paths = plan.files.map { it.path.lowercase() }
        if (paths.distinct().size != paths.size || paths.any { path ->
                paths.any { other -> other.startsWith("$path/") }
            }) return "Initial file destinations overlap."
        val root = Path.of(head.path)
        val tracked = trackedPaths.mapTo(hashSetOf()) { it.lowercase() }
        val findings = mutableListOf<PrerequisiteFinding>()
        for (file in plan.files) {
            if (file.criterionIndexes.distinct().size != file.criterionIndexes.size ||
                file.criterionIndexes.any { it !in definition.acceptanceCriteria.indices }
            ) return "File verification references must identify distinct admitted criteria."
            inspection?.sourceDiagnostic(file.path)?.let { return it }
            if (file.compilePackages.size > MAX_COMPILE_PACKAGES || file.compilePackages.distinct().size != file.compilePackages.size) {
                return "Declare at most $MAX_COMPILE_PACKAGES distinct compile packages per file."
            }
            if (file.alternatives.size > file.compilePackages.size ||
                file.alternatives.distinctBy { it.prerequisite }.size != file.alternatives.size ||
                file.alternatives.any { it.prerequisite !in file.compilePackages || it.alternative in file.compilePackages ||
                    it.alternative.length > 200 || !PACKAGE_NAME.matches(it.alternative) }
            ) return "Invalid package alternatives for ${file.path}."
            for (name in file.compilePackages) {
                if (name.length > 200 || !PACKAGE_NAME.matches(name) || inspection == null
                ) return "Invalid or unverified main compile prerequisite for ${file.path}."
                val alternative = file.alternatives.singleOrNull { it.prerequisite == name }?.alternative
                val availability = inspection.capabilities.dependency(file.path, name)
                findings += PrerequisiteFinding(file.path, name, availability.decision, inspection.hash,
                    definition.requiresPackage(name) || genesis.productIntent.contains(name, ignoreCase = true),
                    alternative, alternative?.let { inspection.capabilities.dependency(file.path, it).decision },
                    successor?.sourceDefinitionHash ?: basis.definitionHash, file.criteria())
            }
            val segments = file.path.split('/')
            if (file.path.length > 240 || segments.any { !GREENFIELD_PATH_SEGMENT.matches(it) } ||
                segments.first().lowercase() in GREENFIELD_RESERVED_ROOTS ||
                file.purpose.isBlank() || file.purpose.length > 600 ||
                file.purpose.any { it.isISOControl() || it == '\uFFFD' } || "<|" in file.purpose
            ) return "Initial file operation has an invalid path or purpose: ${file.path}."
            val ancestors = segments.indices.drop(1).map { segments.take(it).joinToString("/") }
            if (ancestors.any { it.lowercase() in tracked || Files.isSymbolicLink(root.resolve(it)) }) {
                return "Initial file operation traverses a tracked file or symbolic link: ${file.path}."
            }
            val destination = root.resolve(file.path)
            when (file.action) {
                GreenfieldFileAction.CREATE -> if (file.path.lowercase() in tracked ||
                    tracked.any { it.startsWith("${file.path.lowercase()}/") } ||
                    !Files.notExists(destination, NOFOLLOW_LINKS)
                ) return "Initial CREATE destination already exists or cannot be proven absent: ${file.path}."
                GreenfieldFileAction.MODIFY -> if (file.path !in editablePaths || !Files.isRegularFile(destination, NOFOLLOW_LINKS)) {
                    return "Initial MODIFY requires an editable tracked scaffold file: ${file.path}."
                }
            }
        }
        val blueprint = genesis.blueprint
        if (buildPrepared && plan.files.any { it.path in blueprint?.buildPreparationPaths().orEmpty() }) {
            return "The application file plan cannot change prepared build files."
        }
        val projects = blueprint?.gradleModuleProjects().orEmpty()
        if (!buildPrepared && projects.isNotEmpty() && plan.files.none { it.path == GRADLE_SETTINGS_PATH && it.action == GreenfieldFileAction.MODIFY }) {
            return "The initial file plan must modify $GRADLE_SETTINGS_PATH to register Gradle projects ${projects.joinToString()}."
        }
        val admittedPaths = plan.files.mapTo(hashSetOf()) { it.path }
        blueprint?.gradleSourceOwnershipDiagnostic(admittedPaths)?.let { return it }
        if (!buildPrepared) greenfieldGradleModules(projects, admittedPaths).buildWiringDiagnostic()?.let { return it }
        record(findings)
        val blocked = findings.firstOrNull { it.decision != CapabilityDecision.SUPPORTED }
        if (blocked != null) return if (blocked.decision == CapabilityDecision.CONTRADICTED) {
            "The verified compile classpath lacks ${blocked.prerequisite} required by ${blocked.path}. ${blocked.nextObjective}"
        } else blocked.nextObjective
        val proposed = plan.files.filter { successor == null || it.path in successor.affectedPaths }
        // Pre-v5 proposals could declare packages but did not capture omission checks.
        if (persistedProposal && plan.files.all { it.justifications.isEmpty() }) return null
        for (file in proposed) {
            if (file.justifications.map { it.prerequisite }.sorted() != file.compilePackages.sorted()) {
                return "Justify each declared dependency exactly once for ${file.path}."
            }
            for (reason in file.justifications) {
                if (reason.criterionIndex !in file.criteria() || !reason.check.validFor(listOf(file.path)) ||
                    listOf(reason.purpose, reason.lossIfOmitted).any { text ->
                        text.isBlank() || text.length > 240 || text.any(Char::isISOControl) || "<|" in text
                    }
                ) return "Invalid dependency purpose, omission challenge, criterion or check for ${file.path}."
            }
        }
        val reasons = plan.files.flatMap { it.justifications }
        if (reasons.isEmpty()) return null
        val receipt = requireNotNull(inspection)
        val observed = if (verify == null) trials else {
            val pending = plan.files.flatMap { file ->
                file.justifications.filterNot { reason ->
                    file.criteria().any { index ->
                        challenges.any { it.matches(reason.prerequisite, definition.acceptanceCriteria[index]) }
                    }
                }
            }
            if (pending.isEmpty()) trials else verify(pending)
        }
        val evaluation = evaluateJustifications(plan.files, definition, genesis.productIntent, receipt, observed, challenges)
        onTransition?.invoke(evaluation.transitionFrom(
            evaluateJustifications(plan.files, definition, genesis.productIntent, receipt, trials, challenges)))
        val objective = evaluation.nextObjective() ?: return null
        onObjective(objective)
        val requirement = objective.requirement
        return "${objective.decision}: ${requirement.claim.condition} challenged for ${requirement.claim.capability} " +
            "at ${requirement.claim.scope}, criteria ${requirement.criterionIndexes.joinToString()}. ${requirement.purpose?.take(240)}"
    }

    private fun GreenfieldFileOperation.criteria(): List<Int> =
        criterionIndexes.ifEmpty { definition.acceptanceCriteria.indices.toList() }
}

internal fun WorkDefinitionSubmission.requiresPackage(name: String): Boolean =
    (listOf(requestedOutcome, requiredBehavior, regressionCriterion) + constraints + scope +
        acceptanceCriteria.flatMap { listOf(it.description, it.verification) })
        .any { it.contains(name, ignoreCase = true) }

internal val GREENFIELD_SCAFFOLD_EDITABLE = setOf("README.md", "build.gradle.kts", "settings.gradle.kts", "Cargo.toml", "package.json")

internal fun RepositoryBlueprint.greenfieldScaffoldDirectoryName(projectId: Int): String =
    "$projectId-${rootName.trim().ifBlank { "project-$projectId" }}"

internal fun isGreenfieldScaffold(projectId: Int, blueprint: RepositoryBlueprint, head: RepositoryHead, tracked: Set<String>): Boolean {
    val root = Path.of(head.path)
    val directoryName = root.fileName.toString()
    if (directoryName != blueprint.greenfieldScaffoldDirectoryName(projectId) && directoryName != blueprint.rootName) return false
    val buildFiles = when (GreenfieldToolchain.from(blueprint.toolchain)) {
        GreenfieldToolchain.GRADLE -> setOf(GRADLE_ROOT_BUILD_PATH, GRADLE_SETTINGS_PATH, "gradlew")
        GreenfieldToolchain.CARGO -> setOf("Cargo.toml")
        GreenfieldToolchain.NODE -> setOf("package.json")
        null -> return false
    }
    val required = buildFiles + setOf("README.md", ".gitignore")
    val scaffold = required + blueprint.modules.map { "$it/.gitkeep" } + setOf(
        "gradle/wrapper/gradle-wrapper.jar", GRADLE_WRAPPER_PROPERTIES_PATH,
    )
    return tracked.containsAll(required) && scaffold.containsAll(tracked) &&
        Files.isRegularFile(root.resolve("README.md"), NOFOLLOW_LINKS) &&
        Files.readString(root.resolve("README.md")) == "# ${blueprint.rootName}\n\nMaterialized from admitted Orchard product genesis.\n"
}

private val GREENFIELD_PATH_SEGMENT = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]*")
private val GREENFIELD_RESERVED_ROOTS = setOf("gradle", "gradlew", "gradlew.bat", "build", "target", "node_modules")
private val ROOT_GRADLE_SOURCE_DIRECTORIES = setOf("src", "test")
