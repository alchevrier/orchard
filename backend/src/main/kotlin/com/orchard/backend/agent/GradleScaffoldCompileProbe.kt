package com.orchard.backend.agent

import com.orchard.backend.workspace.GRADLE_WRAPPER_PROPERTIES_PATH
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Properties
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
data class GradleScaffoldCompileRequirement(
    val methodHash: String,
    val compilerMajor: Int,
    val projectPaths: List<String>,
    val admittedTestCommand: String? = null,
)

@Serializable
data class GradleScaffoldCompilerObservation(
    val projectPath: String,
    val gradleVersion: String,
    val compilerMajor: Int,
    val classHash: String,
)

@Serializable
data class GradleScaffoldCompileEvidence(
    val requirement: GradleScaffoldCompileRequirement,
    val gradleVersion: String,
    val observations: List<GradleScaffoldCompilerObservation>,
    val invalidReport: String? = null,
    val testDiscovery: GradleScaffoldTestDiscovery? = null,
    val scriptError: GradleScriptLineIssue? = null,
    val scriptApiEvidence: GradleScriptApiEvidence? = null,
) {
    internal fun diagnostic(): String? = compilerDiagnostic() ?: requirement.admittedTestCommand?.let { command ->
        val discovery = testDiscovery ?: return "Scaffold test-task discovery is missing for $command."
        if (discovery.exitCode != 0) return "Scaffold test-task discovery for $command exited ${discovery.exitCode}: ${discovery.diagnostic}"
        if (discovery.observedTaskPaths != requirement.testTaskPaths) {
            return "Scaffold test-task discovery for $command did not verify ${requirement.testTaskPaths.joinToString()}: ${discovery.diagnostic}"
        }
        null
    }

    internal fun compilerDiagnostic(): String? {
        if (invalidReport != null) return invalidReport
        val missing = requirement.projectPaths - observations.map { it.projectPath }.toSet()
        if (missing.isNotEmpty()) return "Scaffold compiler proof is missing for Gradle projects ${missing.joinToString()}."
        if (observations.map { it.projectPath }.sorted() != requirement.projectPaths.sorted() ||
            observations.any {
                it.gradleVersion != gradleVersion || it.compilerMajor != requirement.compilerMajor ||
                    !CLASS_HASH.matches(it.classHash)
            }
        ) return "Scaffold compiler proof does not match the admitted Gradle wrapper, JDK, or projects."
        return null
    }
}

@Serializable
data class GradleScaffoldTestDiscovery(
    val command: String,
    val exitCode: Int,
    val outputHash: String,
    val observedTaskPaths: List<String>,
    val diagnostic: String,
)

@Serializable
data class GradleScriptLineIssue(val path: String, val error: KotlinScriptLineError, val fromGradle: Boolean = false) {
    internal val diagnostic: String
        get() {
            val source = if (fromGradle) "Gradle script compilation error" else "Kotlin DSL syntax error"
            return "$path:${error.line}:${error.column}: $source: ${error.message}"
        }
}

@Serializable
data class GradleScriptApiEvidence(
    val gradleVersion: String,
    val signature: String,
    val unresolvedCall: String,
    val kotlinReplacement: String,
)

internal fun GradleScriptLineIssue.isUnresolvedFileTreeIsNotEmpty(): Boolean {
    val offset = error.column - 1
    return error.message == "Unresolved reference 'isNotEmpty'." &&
        error.sourceLine.take(offset).endsWith(".asFileTree.") &&
        error.sourceLine.drop(offset).startsWith("isNotEmpty()")
}

@Serializable
data class GradleRecoveryApiObservation(val api: GradleScriptApiEvidence, val outputHash: String)

internal fun locateGradleScriptErrors(
    summary: String, workspacePath: String, editedScripts: Map<String, String>,
): List<GradleScriptLineIssue>? {
    val locations = GRADLE_SCRIPT_ERROR.findAll(summary).toList()
    if (locations.isEmpty()) return null
    val workspace = Path.of(workspacePath).toRealPath()
    return locations.map { location ->
        val (uri, lineNumber, columnNumber, message) = location.destructured
        val file = editedScripts.entries.singleOrNull { (path, _) ->
            val expected = workspace.resolve(path).toUri()
            uri == expected.toASCIIString() || uri == "file://${expected.path}"
        } ?: return null
        val line = lineNumber.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val text = file.value.lineSequence().elementAtOrNull(line - 1) ?: return null
        val column = columnNumber.toIntOrNull()?.takeIf { it in 1..(text.length + 1) } ?: return null
        GradleScriptLineIssue(file.key, KotlinScriptLineError(line, column, text, message), fromGradle = true)
    }
}

private val GRADLE_SCRIPT_ERROR = Regex("""(?m)^e: (file://[^\r\n]+\.gradle\.kts):(\d+):(\d+): ([^\r\n]+)$""")

private val GradleScaffoldCompileRequirement.testTaskPaths: List<String>
    get() = if (admittedTestCommand == null) emptyList() else projectPaths.map { "${it.removeSuffix(":")}:test" }.sorted()

internal fun gradleScaffoldCompileRequirement(
    compilerMajor: Int, projectPaths: List<String>, verificationCommands: List<String>,
): GradleScaffoldCompileRequirement = GradleScaffoldCompileRequirement(
    gradleScaffoldCompileMethodHash, compilerMajor, projectPaths,
    verificationCommands.firstOrNull { it == "./gradlew test" || it == "./gradlew test --no-daemon" },
)

internal fun CodingWorkspaceGateway.pinnedGradleWrapperVersion(workspacePath: String, revision: String): String {
    val context = collectIntelligenceContext(workspacePath, revision, listOf(GRADLE_WRAPPER_PROPERTIES_PATH))
    val file = requireNotNull(context.files.singleOrNull { it.path == GRADLE_WRAPPER_PROPERTIES_PATH }) {
        "$GRADLE_WRAPPER_PROPERTIES_PATH is missing from scaffold revision $revision."
    }
    val distribution = Properties().apply { load(StringReader(file.content)) }.getProperty("distributionUrl").orEmpty()
    return requireNotNull(GRADLE_DISTRIBUTION.find(distribution)?.groupValues?.get(1)) {
        "$GRADLE_WRAPPER_PROPERTIES_PATH has no recognized Gradle distribution."
    }
}

internal fun CodingWorkspaceGateway.executeGradleScaffoldCompile(
    workspacePath: String,
    candidateRevision: String,
    command: VerificationCommand,
    requirement: GradleScaffoldCompileRequirement,
    checkoutStillMatches: () -> Boolean,
): Pair<VerificationObservation, GradleScaffoldCompileEvidence> {
    require(command.executable == "./gradlew") { "Scaffold compiler proof requires a pinned ./gradlew BUILD command." }
    check(requirement.methodHash == gradleScaffoldCompileMethodHash) { "The admitted scaffold compiler probe changed." }
    val wrapperVersion = pinnedGradleWrapperVersion(workspacePath, candidateRevision)
    val directory = Files.createTempDirectory("orchard-scaffold-compile-").toRealPath()
    val className = "OrchardScaffoldProbe" + UUID.randomUUID().toString().replace("-", "")
    val source = directory.resolve("$className.java")
    val request = directory.resolve("request.json")
    val script = directory.resolve("scaffold-compile.init.gradle")
    val report = directory.resolve("observations.jsonl")
    val testReport = directory.resolve("test-tasks.json")
    val apiReport = directory.resolve("file-tree-api.txt")
    val probeArguments = compileProbeFlags +
        listOf("--init-script", script.toString(), "-Dorchard.scaffold.probe.dir=$directory")
    try {
        Files.writeString(source, PROBE_SOURCE.format(className))
        Files.writeString(request, Json.encodeToString(GradleScaffoldCompileRequest(
            wrapperVersion, requirement.compilerMajor, requirement.projectPaths, className, requirement.testTaskPaths,
        )))
        Files.writeString(script, gradleScaffoldCompileScript)
        val observed = executeVerification(workspacePath, command.copy(
            arguments = command.arguments + probeArguments,
        ))
        val apiEvidence = if (observed.exitCode != 0 && "Unresolved reference 'isNotEmpty'" in observed.summary) {
            readFileTreeApi(apiReport, wrapperVersion)
        } else null
        val evidence = GradleScaffoldCompileEvidence(requirement, wrapperVersion, emptyList(), scriptApiEvidence = apiEvidence)
        if (!Files.exists(report, LinkOption.NOFOLLOW_LINKS)) return observed to evidence
        if (!Files.isRegularFile(report, LinkOption.NOFOLLOW_LINKS)) {
            return observed to evidence.copy(invalidReport = "The scaffold compiler proof report was not a regular file.")
        }
        val bytes = Files.newInputStream(report).use { it.readNBytes(MAX_PROBE_REPORT_BYTES + 1) }
        if (bytes.size > MAX_PROBE_REPORT_BYTES) {
            return observed to evidence.copy(invalidReport = "The scaffold compiler proof report exceeded its size limit.")
        }
        val observations = try {
            bytes.decodeToString().lineSequence().filter(String::isNotBlank)
                .map { Json.decodeFromString<GradleScaffoldCompilerObservation>(it) }.sortedBy { it.projectPath }.toList()
        } catch (_: SerializationException) {
            return observed to evidence.copy(invalidReport = "The scaffold compiler proof report contained invalid observations.")
        }
        val compiled = evidence.copy(observations = observations)
        val testCommand = requirement.admittedTestCommand
        if (testCommand == null || observed.exitCode != 0 || compiled.compilerDiagnostic() != null || !checkoutStillMatches()) {
            return observed to compiled
        }
        val admitted = parseVerificationCommand(testCommand)
        val discovery = executeVerification(workspacePath, admitted.copy(
            arguments = (admitted.arguments + "--no-daemon").distinct() + probeArguments + testDiscoveryFlags,
        ))
        val testEvidence = GradleScaffoldTestDiscovery(discovery.command, discovery.exitCode, discovery.outputHash,
            emptyList(), discovery.summary)
        if (discovery.exitCode != 0) return observed to compiled.copy(testDiscovery = testEvidence)
        if (!Files.isRegularFile(testReport, LinkOption.NOFOLLOW_LINKS)) {
            return observed to compiled.copy(testDiscovery = testEvidence.copy(diagnostic = "The test-task report is missing or not a regular file."))
        }
        val testBytes = Files.newInputStream(testReport).use { it.readNBytes(MAX_PROBE_REPORT_BYTES + 1) }
        val taskPaths = if (testBytes.size > MAX_PROBE_REPORT_BYTES) null else try {
            Json.decodeFromString<List<String>>(testBytes.decodeToString())
        } catch (_: SerializationException) {
            null
        }
        return observed to compiled.copy(testDiscovery = testEvidence.copy(
            observedTaskPaths = taskPaths.orEmpty(), diagnostic = if (taskPaths == null) "The test-task report was oversized or invalid." else discovery.summary,
        ))
    } finally {
        listOf(apiReport, testReport, report, script, request, source, directory).forEach(Files::deleteIfExists)
    }
}

private fun readFileTreeApi(report: Path, wrapperVersion: String): GradleScriptApiEvidence? {
    if (!Files.isRegularFile(report, LinkOption.NOFOLLOW_LINKS)) return null
    val signature = "org.gradle.api.file.FileTree.isEmpty():boolean"
    val expected = "$wrapperVersion:$signature".encodeToByteArray()
    val observed = Files.newInputStream(report).use { it.readNBytes(expected.size + 1) }
    if (!observed.contentEquals(expected)) return null
    return GradleScriptApiEvidence(wrapperVersion, signature, "fileTree.isNotEmpty()", "!fileTree.isEmpty")
}

internal fun CodingWorkspaceGateway.observeGradleRecoveryApi(
    workspacePath: String, candidateRevision: String, expectedVersion: String,
): GradleRecoveryApiObservation {
    val version = pinnedGradleWrapperVersion(workspacePath, candidateRevision)
    require(version == expectedVersion) { "The retained candidate does not match the failed Gradle version." }
    val directory = Files.createTempDirectory("orchard-gradle-recovery-api-").toRealPath()
    try {
        val script = directory.resolve("probe.init.gradle")
        Files.writeString(directory.resolve("settings.gradle"), "rootProject.name = 'orchard-gradle-api-probe'\n")
        Files.writeString(directory.resolve("request.json"), Json.encodeToString(
            GradleScaffoldCompileRequest(version, 0, emptyList(), "Unused", emptyList()),
        ))
        Files.writeString(script, gradleScaffoldCompileScript)
        val observed = executeVerification(workspacePath, VerificationCommand("./gradlew", compileProbeFlags + listOf(
            "--no-daemon", "--offline", "--dry-run", "--project-dir", directory.toString(),
            "--init-script", script.toString(), "-Dorchard.scaffold.probe.dir=$directory", "help",
        )))
        require(observed.exitCode == 0) { "The isolated Gradle API probe exited ${observed.exitCode} (output ${observed.outputHash})." }
        val api = requireNotNull(readFileTreeApi(directory.resolve("file-tree-api.txt"), version)) {
            "The pinned Gradle API probe did not verify FileTree.isEmpty()."
        }
        return GradleRecoveryApiObservation(api, observed.outputHash)
    } finally {
        Files.walk(directory).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }
}

@Serializable
private data class GradleScaffoldCompileRequest(
    val gradleVersion: String,
    val compilerMajor: Int,
    val projectPaths: List<String>,
    val className: String,
    val testTaskPaths: List<String>,
)

private const val PROBE_SOURCE = "final class %s {}\n"
private const val MAX_PROBE_REPORT_BYTES = 65_536
private val CLASS_HASH = Regex("[0-9a-f]{64}")
private val GRADLE_DISTRIBUTION = Regex("""(?:^|/)gradle-([0-9][A-Za-z0-9.+-]*)-(?:bin|all)\.zip(?:[?#].*)?$""")
private val compileProbeFlags = listOf("--no-build-cache", "--no-configuration-cache", "-Porg.gradle.java.installations.auto-download=false")
private val testDiscoveryFlags = listOf("--dry-run", "-Dorchard.scaffold.probe.phase=test-discovery")
private val gradleScaffoldCompileScript by lazy {
    checkNotNull(GradleScaffoldCompileRequirement::class.java.getResourceAsStream("/verification/gradle-scaffold-compile.init.gradle")) {
        "The approved Gradle scaffold compiler probe is missing."
    }.bufferedReader().use { it.readText() }
}
private val gradleScaffoldCompileMethodHash by lazy {
    sha256Content("$gradleScaffoldCompileScript\n$PROBE_SOURCE\n${(compileProbeFlags + testDiscoveryFlags).joinToString(" ")}")
}
