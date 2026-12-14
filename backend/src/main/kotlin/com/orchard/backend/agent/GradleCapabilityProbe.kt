package com.orchard.backend.agent

import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.CapabilityObservation
import com.orchard.backend.attention.CapabilityQuestion
import com.orchard.backend.attention.ProbeProposal
import com.orchard.backend.attention.evaluate
import com.orchard.backend.workspace.GreenfieldBuildReceipt
import java.nio.file.Files
import java.nio.file.LinkOption
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class CompileArtifact(val name: String, val hash: String)

@Serializable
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
internal data class GradleCapabilityReceipt(
    val buildHash: String,
    val methodHash: String,
    val runtime: String,
    val outputHash: String,
    val observed: GradleCapabilities,
    val observedAt: String = Instant.now().toString(),
) {
    val hash: String get() = sha256Content(Json.encodeToString(this))

    fun planningFacts(missingPackage: String? = null): GradlePlanningFacts {
        val namespace = missingPackage?.split('.')?.take(2)?.joinToString(".")
        val examples = observed.packages.asSequence().filter { it.length <= 100 }
            .filter { namespace == null || it.startsWith("$namespace.") }
            .sortedWith(compareBy<String> { name -> name.count { it == '.' } }.thenBy { it })
            .take(if (namespace == null) 48 else 192).toList()
        return GradlePlanningFacts(hash, observed.compilerJava, observed.release, observed.target,
            observed.mainRoots, observed.testRoots, observed.artifacts.map { it.name }, examples)
    }

    fun packageDecision(name: String): CapabilityDecision {
        val probe = ProbeProposal(
            CapabilityQuestion(buildHash, "package:$name", ":compileJava", true),
            methodHash, mapOf("compiler" to observed.compilerJava, "classpath" to sha256Content(Json.encodeToString(observed.artifacts))),
        )
        val present = name in observed.packages
        return probe.evaluate(CapabilityObservation(probe, hash, present.takeIf { it || observed.complete }))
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

private val script by lazy {
    checkNotNull(GradleCapabilities::class.java.getResourceAsStream("/verification/gradle-capabilities.init.gradle"))
        .bufferedReader().use { it.readText() }
}
private val flags = listOf("--offline", "--no-daemon", "--dry-run", "--no-build-cache", "--no-configuration-cache",
    "-Porg.gradle.java.installations.auto-download=false")
internal val capabilityMethodHash by lazy { sha256Content("$script\n${flags.joinToString(" ")}") }
internal val capabilityRuntime get() = Runtime.version().toString()

internal fun GreenfieldBuildReceipt.supportsRootInspection(): Boolean =
    passed && gradleCompileEvidence?.requirement?.projectPaths == listOf(":") &&
        gradleCompileEvidence.testDiscovery?.observedTaskPaths == listOf(":test")

internal fun CodingWorkspaceGateway.inspectRootGradle(
    path: String, receipt: GreenfieldBuildReceipt, checkoutCurrent: () -> Boolean,
): GradleCapabilityReceipt {
    require(receipt.supportsRootInspection() && checkoutCurrent()) { "A verified root Gradle scaffold is required." }
    val evidence = requireNotNull(receipt.gradleCompileEvidence)
    val test = parseVerificationCommand(requireNotNull(evidence.requirement.admittedTestCommand))
    require(test.executable == "./gradlew" && test.arguments in listOf(listOf("test"), listOf("test", "--no-daemon")))
    require(pinnedGradleWrapperVersion(path, receipt.candidateRevision) == evidence.gradleVersion)
    val directory = Files.createTempDirectory("orchard-gradle-capabilities-").toRealPath()
    val init = directory.resolve("probe.init.gradle")
    val report = directory.resolve("report.json")
    try {
        Files.writeString(init, script)
        val command = test.copy(arguments = (test.arguments + flags).distinct() +
            listOf("--init-script", init.toString(), "-Dorchard.capabilities.report=$report"))
        val result = executeVerification(path, command)
        require(result.exitCode == 0) { "Offline Gradle inspection failed (${result.outputHash}): ${result.summary.takeLast(800)}" }
        require(checkoutCurrent() && Files.isRegularFile(report, LinkOption.NOFOLLOW_LINKS)) {
            "Inspection changed the scaffold or did not produce a regular report."
        }
        val bytes = Files.newInputStream(report, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(524_289) }
        require(bytes.size <= 524_288) { "Gradle capability report exceeded the inspection limit." }
        val observed = Json.decodeFromString<GradleCapabilities>(bytes.decodeToString())
        require(observed.gradleVersion == evidence.gradleVersion && observed.compilerMajor == evidence.requirement.compilerMajor &&
            observed.packages.all { it.length <= 240 && it.matches(Regex("""[A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)*""")) } &&
            observed.artifacts.all { it.name.matches(Regex("""[\w.+-]{1,240}\.jar""")) && it.hash.matches(Regex("[a-f0-9]{64}")) } &&
            (observed.mainRoots + observed.testRoots).all { root ->
                root.split('/').all { it.matches(Regex("""[\w-]+""")) }
            }
        ) { "Gradle inspection did not match the pinned toolchain or returned invalid paths." }
        return GradleCapabilityReceipt(receipt.hash, capabilityMethodHash, capabilityRuntime, result.outputHash, observed)
    } finally {
        listOf(report, init, directory).forEach(Files::deleteIfExists)
    }
}
