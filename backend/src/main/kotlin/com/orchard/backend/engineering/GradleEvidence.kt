package com.orchard.backend.engineering

import com.orchard.backend.agent.JavaApiCheck
import com.orchard.backend.attention.BuildCapabilities
import com.orchard.backend.attention.BuildTarget
import com.orchard.backend.attention.CapabilityAdapter
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.CapabilityObservation
import com.orchard.backend.attention.CapabilityQuestion
import com.orchard.backend.attention.DEPENDENCY_AVAILABLE
import com.orchard.backend.attention.DependencyTrial
import com.orchard.backend.attention.INVOCATION_SUPPORTED
import com.orchard.backend.attention.INVOCATION_WITHOUT_PROVIDER
import com.orchard.backend.attention.LanguageToolchain
import com.orchard.backend.attention.ProbeProposal
import com.orchard.backend.attention.ToolIdentity
import com.orchard.backend.ledger.sha256Utf8
import com.orchard.backend.workspace.DependencyJustification
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val GRADLE_FAILED_TASK = Regex("""Execution failed for task '(:[^'\s]+)'\.""")
private val GRADLE_MISSING_API = Regex(""">\s*'(\S+ org\.gradle\.api\.[\w.]+\([^']*\))'""")

internal fun gradleApiLinkageFailure(summary: String): Pair<String, String>? {
    val cause = summary.substringAfter("* What went wrong:", "").substringBefore("\n* ")
        .lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    val task = cause.firstOrNull()?.let { GRADLE_FAILED_TASK.matchEntire(it)?.groupValues?.get(1) } ?: return null
    val method = cause.firstNotNullOfOrNull { GRADLE_MISSING_API.matchEntire(it)?.groupValues?.get(1) } ?: return null
    return task to method
}

internal const val SCAFFOLD_PROBE_SOURCE = "final class %s {}\n"
internal val compileProbeFlags = listOf("--no-build-cache", "--no-configuration-cache", "-Porg.gradle.java.installations.auto-download=false")
internal val testDiscoveryFlags = listOf("--dry-run", "-Dorchard.scaffold.probe.phase=test-discovery")
internal val gradleScaffoldCompileScript by lazy {
    checkNotNull(GradleScaffoldCompileRequirement::class.java.getResourceAsStream("/verification/gradle-scaffold-compile.init.gradle")) {
        "The approved Gradle scaffold compiler probe is missing."
    }.bufferedReader().use { it.readText() }
}
internal val gradleScaffoldCompileMethodHash by lazy {
    sha256Utf8("$gradleScaffoldCompileScript\n$SCAFFOLD_PROBE_SOURCE\n${(compileProbeFlags + testDiscoveryFlags).joinToString(" ")}")
}

internal fun gradleScaffoldCompileRequirement(
    compilerMajor: Int, projectPaths: List<String>, verificationCommands: List<String>,
): GradleScaffoldCompileRequirement = GradleScaffoldCompileRequirement(
    gradleScaffoldCompileMethodHash, compilerMajor, projectPaths,
    verificationCommands.firstOrNull { it == "./gradlew test" || it == "./gradlew test --no-daemon" },
)

@Serializable
@SerialName("com.orchard.backend.agent.GradleScaffoldCompileRequirement")
data class GradleScaffoldCompileRequirement(
    val methodHash: String,
    val compilerMajor: Int,
    val projectPaths: List<String>,
    val admittedTestCommand: String? = null,
)

@Serializable
@SerialName("com.orchard.backend.agent.GradleScaffoldCompilerObservation")
data class GradleScaffoldCompilerObservation(
    val projectPath: String,
    val gradleVersion: String,
    val compilerMajor: Int,
    val classHash: String,
)

@Serializable
@SerialName("com.orchard.backend.agent.GradleScaffoldCompileEvidence")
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
@SerialName("com.orchard.backend.agent.GradleScaffoldTestDiscovery")
data class GradleScaffoldTestDiscovery(
    val command: String,
    val exitCode: Int,
    val outputHash: String,
    val observedTaskPaths: List<String>,
    val diagnostic: String,
)

@Serializable
@SerialName("com.orchard.backend.agent.GradleScriptLineIssue")
data class GradleScriptLineIssue(val path: String, val error: KotlinScriptLineError, val fromGradle: Boolean = false) {
    internal val diagnostic: String
        get() {
            val source = if (fromGradle) "Gradle script compilation error" else "Kotlin DSL syntax error"
            return "$path:${error.line}:${error.column}: $source: ${error.message}"
        }
}

@Serializable
@SerialName("com.orchard.backend.agent.GradleScriptApiEvidence")
data class GradleScriptApiEvidence(
    val gradleVersion: String,
    val signature: String,
    val unresolvedCall: String,
    val kotlinReplacement: String,
)

internal val GradleScaffoldCompileRequirement.testTaskPaths: List<String>
    get() = if (admittedTestCommand == null) emptyList() else projectPaths.map { "${it.removeSuffix(":")}:test" }.sorted()

private val CLASS_HASH = Regex("[0-9a-f]{64}")

@Serializable
@SerialName("com.orchard.backend.agent.CompileArtifact")
internal data class CompileArtifact(val name: String, val hash: String)

@Serializable
@SerialName("com.orchard.backend.agent.GradlePlanningFacts")
internal data class GradlePlanningFacts(
    val receiptHash: String,
    val compilerJava: String,
    val release: Int?,
    val target: String,
    val mainRoots: List<String>,
    val testRoots: List<String>,
    val compileArtifacts: List<String>,
    val packageExamples: List<String>,
)

@Serializable
@SerialName("com.orchard.backend.agent.GradleCapabilities")
internal data class GradleCapabilities(
    val gradleVersion: String,
    val daemonJava: String,
    val compilerJava: String,
    val compilerMajor: Int,
    val release: Int?,
    val target: String,
    val testJava: String,
    val mainRoots: List<String>,
    val testRoots: List<String>,
    val artifacts: List<CompileArtifact>,
    val packages: List<String>,
    val complete: Boolean,
)

@Serializable
@SerialName("com.orchard.backend.agent.GradleCapabilityReceipt")
internal data class GradleCapabilityReceipt(
    val buildHash: String,
    val methodHash: String,
    val runtime: String,
    val outputHash: String,
    val observed: GradleCapabilities,
    val observedAt: String = Instant.now().toString(),
) {
    val hash: String by lazy { sha256Utf8(Json.encodeToString(this)) }
    val environment: Map<String, String> by lazy {
        mapOf("compiler" to observed.compilerJava, "classpath" to sha256Utf8(Json.encodeToString(observed.artifacts)),
            "gradle" to observed.gradleVersion, "runtime" to runtime, "release" to observed.release.toString(),
            "target" to observed.target)
    }

    fun planningFacts(missingPackage: String? = null): GradlePlanningFacts {
        val namespace = missingPackage?.split('.')?.take(2)?.joinToString(".")
        val examples = observed.packages.asSequence().filter { it.length <= 100 }
            .filter { namespace == null || it.startsWith("$namespace.") }
            .sortedWith(compareBy<String> { name -> name.count { it == '.' } }.thenBy { it })
            .take(if (namespace == null) 48 else 192).toList()
        return GradlePlanningFacts(hash, observed.compilerJava, observed.release, observed.target,
            observed.mainRoots, observed.testRoots, observed.artifacts.map { it.name }, examples)
    }

    private val buildTarget: BuildTarget by lazy {
        val java = LanguageToolchain(
            processor = ToolIdentity("java-compiler", observed.compilerJava),
            platform = "jvm:${observed.release ?: observed.target}",
            sourceRoots = observed.mainRoots.toSet(), sourceSuffixes = setOf(".java"),
        )
        BuildTarget(buildHash, ToolIdentity("gradle", observed.gradleVersion), mapOf("java" to java))
    }

    val capabilities: BuildCapabilities by lazy { capabilitiesFor(emptyList()) }

    fun capabilitiesFor(trials: List<DependencyObservation>): BuildCapabilities {
        val availability = reader(DEPENDENCY_AVAILABLE, capabilityMethodHash) { question ->
            val present = question.subject in observed.packages
            CapabilityObservation(ProbeProposal(question, methodHash, environment), hash, present.takeIf { it || observed.complete })
        }
        fun invocation(operation: String) = reader(operation, omissionMethodHash) { question ->
            val trial = trials.singleOrNull {
                it.applicableTo(this) && it.check.path == question.claimId &&
                    it.check.subject(it.prerequisite) == question.subject
            } ?: return@reader null
            val result = if (operation == INVOCATION_SUPPORTED) trial.trial.withDependency else trial.trial.withoutDependency
            val measured = when (result) {
                CapabilityDecision.SUPPORTED -> true
                CapabilityDecision.CONTRADICTED -> false
                CapabilityDecision.UNRESOLVED -> null
            }
            CapabilityObservation(ProbeProposal(question, trial.methodHash, environment), trial.hash, measured)
        }
        return BuildCapabilities(buildTarget, listOf(availability, invocation(INVOCATION_SUPPORTED),
            invocation(INVOCATION_WITHOUT_PROVIDER)))
    }

    private fun reader(
        capability: String, version: String,
        read: (CapabilityQuestion<Boolean>) -> CapabilityObservation<Boolean>?,
    ) = object : CapabilityAdapter {
        override val target = requireNotNull(buildTarget.forLanguage("java"))
        override val operation = capability
        override val scope = "main"
        override val method = version
        override val environment = this@GradleCapabilityReceipt.environment + ("runtime" to capabilityRuntime)
        override fun observe(question: CapabilityQuestion<Boolean>) = read(question)
    }

    fun sourceDiagnostic(path: String): String? {
        if (!path.endsWith(".java")) return null
        val test = path.startsWith("src/test/") || path.startsWith("src/integrationTest/")
        val roots = if (test) observed.testRoots else observed.mainRoots + observed.testRoots
        if (roots.none { path.startsWith("$it/") }) {
            return "$path is outside the observed Java source roots. Test roots scheduled by :test: ${observed.testRoots}."
        }
        return null
    }
}

@Serializable
@SerialName("com.orchard.backend.workspace.DependencyObservation")
internal data class DependencyObservation(
    val inspectionHash: String,
    val methodHash: String,
    val prerequisite: String,
    val check: JavaApiCheck,
    val outputHash: String,
    val observedAt: String,
    val trial: DependencyTrial,
) {
    val hash: String get() = sha256Utf8(Json.encodeToString(this))
    fun applicableTo(receipt: GradleCapabilityReceipt): Boolean =
        methodHash == omissionMethodHash && inspectionHash == receipt.hash

    fun matches(receipt: GradleCapabilityReceipt, reason: DependencyJustification): Boolean =
        applicableTo(receipt) && prerequisite == reason.prerequisite && check == reason.check
}

internal val capabilityScript by lazy {
    checkNotNull(GradleCapabilities::class.java.getResourceAsStream("/verification/gradle-capabilities.init.gradle"))
        .bufferedReader().use { it.readText() }
}
internal val capabilityFlags = listOf("--offline", "--no-daemon", "--dry-run", "--no-build-cache", "--no-configuration-cache",
    "-Porg.gradle.java.installations.auto-download=false")
internal val capabilityMethodHash by lazy { sha256Utf8("$capabilityScript\n${capabilityFlags.joinToString(" ")}") }
internal val capabilityRuntime get() = Runtime.version().toString()

internal val apiScript by lazy {
    checkNotNull(GradleCapabilities::class.java.getResourceAsStream("/verification/gradle-api-checks.init.gradle"))
        .bufferedReader().use { it.readText() }
}
internal val apiMethodHash by lazy { sha256Utf8("java-invocation-v1\n$capabilityMethodHash\n$apiScript") }
internal val omissionScript by lazy {
    checkNotNull(GradleCapabilities::class.java.getResourceAsStream("/verification/gradle-omission.init.gradle"))
        .bufferedReader().use { it.readText() }
}
internal val omissionMethodHash by lazy { sha256Utf8("$apiMethodHash\n$omissionScript") }
