package com.orchard.backend.workspace

import com.orchard.backend.agent.GradleCapabilityReceipt
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.PrerequisiteFinding

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

internal const val MAX_GREENFIELD_FILES = 12
internal const val MAX_COMPILE_PACKAGES = 12
private val PACKAGE_NAME = Regex("""[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*""")

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GreenfieldDeliveryBasis(
    val dispatchId: Long,
    val genesisHash: String,
    val definitionHash: String,
    val repositoryRevision: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val buildReceiptHash: String? = null,
)

@Serializable
data class PackageAlternative(val prerequisite: String, val alternative: String)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GreenfieldFileOperation(
    val path: String,
    val action: GreenfieldFileAction,
    val purpose: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val compilePackages: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val alternatives: List<PackageAlternative> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val criterionIndexes: List<Int> = emptyList(),
)

@Serializable
enum class GreenfieldFileAction { CREATE, MODIFY }

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GreenfieldDeliveryPlan(
    val basis: GreenfieldDeliveryBasis,
    val files: List<GreenfieldFileOperation>,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val successor: CompileSuccessor? = null,
)

@Serializable
data class CompileSuccessor(
    val sourceRunId: Long,
    val sourcePlanHash: String,
    val sourceDefinitionHash: String,
    val failedChecks: List<Long>,
    val inspectionHash: String,
    val missingPackage: String,
    val affectedPaths: List<String>,
)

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
        if (history.size > 1 || inspection?.hash != link.inspectionHash ||
            inspection.packageDecision(link.missingPackage) != CapabilityDecision.CONTRADICTED ||
            definition.requiresPackage(link.missingPackage) || genesis.productIntent.contains(link.missingPackage, true)
        ) return null
        val prior = history.singleOrNull()
        if (prior != null && (prior.schemaValid ||
            (prior.compileRejection != null && prior.compileRejection != "UNAVAILABLE_PACKAGE") ||
            prior.prerequisites.any { it.mandatory && it.decision != CapabilityDecision.SUPPORTED } ||
            prior.outputHash.isNullOrBlank() || prior.inputTokens !in 1 until prior.profile.inputBudgetTokens ||
            prior.outputTokens !in 1 until prior.profile.outputBudgetTokens)) return null
        return stagedPlanHash("${kotlinx.serialization.json.Json.encodeToString(link)}:" +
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
            if (discoveryIndex != 0 || history.size != 2 || rejected.schemaValid ||
                rejected.compileRejection != "UNAVAILABLE_PACKAGE" || blocked.isEmpty() || blocked.any {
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

    fun diagnostic(plan: GreenfieldDeliveryPlan, record: (List<PrerequisiteFinding>) -> Unit = {}): String? {
        if (plan.basis != basis) return "The admitted Genesis, definition, dispatch, or scaffold revision changed."
        if (plan.successor != successor) return "The compile successor authority changed."
        if (successor != null) {
            val original = requireNotNull(definition.greenfieldDelivery)
            if (inspection?.hash != successor.inspectionHash ||
                inspection.packageDecision(successor.missingPackage) != CapabilityDecision.CONTRADICTED
            ) return "The missing compile package is no longer confirmed."
            if (original.files.size != plan.files.size) return "A successor cannot widen or drop file ownership."
            var moved = 0
            for (prior in original.files) {
                val destination = if (inspection.sourceDiagnostic(prior.path) != null) {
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
                if (name.length > 200 || !PACKAGE_NAME.matches(name) ||
                    inspection == null || inspection.observed.mainRoots.none { file.path.startsWith("$it/") }
                ) return "Invalid or unverified main compile prerequisite for ${file.path}."
                val alternative = file.alternatives.singleOrNull { it.prerequisite == name }?.alternative
                findings += PrerequisiteFinding(file.path, name, inspection.packageDecision(name), inspection.hash,
                    definition.requiresPackage(name) || genesis.productIntent.contains(name, ignoreCase = true),
                    alternative, alternative?.let(inspection::packageDecision),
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
        val blocked = findings.firstOrNull { it.decision != CapabilityDecision.SUPPORTED } ?: return null
        return if (blocked.decision == CapabilityDecision.CONTRADICTED) {
            "The verified compile classpath lacks ${blocked.prerequisite} required by ${blocked.path}. ${blocked.nextObjective}"
        } else blocked.nextObjective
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
