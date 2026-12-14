package com.orchard.backend.workspace

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

internal const val MAX_GREENFIELD_FILES = 12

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
data class GreenfieldFileOperation(val path: String, val action: GreenfieldFileAction, val purpose: String)

@Serializable
enum class GreenfieldFileAction { CREATE, MODIFY }

@Serializable
data class GreenfieldDeliveryPlan(val basis: GreenfieldDeliveryBasis, val files: List<GreenfieldFileOperation>)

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
) {
    val buildPrepared: Boolean get() = basis.buildReceiptHash != null
    val editablePaths: List<String> = trackedPaths.filter {
        it in GREENFIELD_SCAFFOLD_EDITABLE && (!buildPrepared || it == "README.md")
    }.sorted()

    fun definitionFor(files: List<GreenfieldFileOperation>): WorkDefinitionSubmission = definition.copy(
        repositoryEvidenceSelectors = emptyList(),
        repositoryCoordinates = (trackedPaths.filter { path ->
            path != "README.md" && (path in editablePaths || buildPrepared && path in genesis.blueprint?.buildPreparationPaths().orEmpty())
        }.sorted() + files.filter {
            it.action == GreenfieldFileAction.MODIFY
        }.map { it.path }).distinct().mapIndexed { index, path ->
            RepositoryCoordinate("scaffold-${index + 1}", path, definition.scope.indices.toList())
        },
        greenfieldDelivery = GreenfieldDeliveryPlan(basis, files),
    )

    fun diagnostic(plan: GreenfieldDeliveryPlan): String? {
        if (plan.basis != basis) return "The admitted Genesis, definition, dispatch, or scaffold revision changed."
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
        for (file in plan.files) {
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
        return blueprint?.gradleSourceOwnershipDiagnostic(admittedPaths)
            ?: if (buildPrepared) null else greenfieldGradleModules(projects, admittedPaths).buildWiringDiagnostic()
    }
}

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
