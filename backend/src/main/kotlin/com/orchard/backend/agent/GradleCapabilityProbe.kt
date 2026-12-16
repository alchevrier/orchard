package com.orchard.backend.agent

import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.attention.AttentionClaim
import com.orchard.backend.attention.AttentionCondition
import com.orchard.backend.attention.AttentionDependencyGraph
import com.orchard.backend.attention.AttentionEvaluation
import com.orchard.backend.attention.AttentionEvidence
import com.orchard.backend.attention.AttentionEvidenceKind
import com.orchard.backend.attention.AttentionFact
import com.orchard.backend.attention.AttentionRequirement
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.CapabilityInventory
import com.orchard.backend.attention.CapabilityQuestion
import com.orchard.backend.attention.ProbeProposal
import com.orchard.backend.attention.OutcomeChallenge
import com.orchard.backend.attention.evaluate
import com.orchard.backend.workspace.GreenfieldBuildReceipt
import com.orchard.backend.workspace.DependencyObservation
import com.orchard.backend.workspace.requirements
import com.orchard.backend.workspace.PlanningReconciliation
import com.orchard.backend.workspace.WorkDefinitionSubmission
import com.orchard.backend.workspace.requiresPackage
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
) : CapabilityInventory {
    val hash: String by lazy { sha256Content(Json.encodeToString(this)) }
    override val source: String get() = hash
    override val method: String get() = methodHash
    override val environment: Map<String, String> by lazy {
        mapOf("compiler" to observed.compilerJava, "classpath" to sha256Content(Json.encodeToString(observed.artifacts)),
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

    override fun measure(operation: String, scope: String): Boolean? {
        if (scope != ":compileJava" || !operation.startsWith("package:")) return null
        val present = operation.removePrefix("package:") in observed.packages
        return present.takeIf { it || observed.complete }
    }

    fun packageDecision(name: String): CapabilityDecision {
        val question = CapabilityQuestion(buildHash, "package:$name", ":compileJava", true)
        val probe = ProbeProposal(question, capabilityMethodHash, environment + ("runtime" to capabilityRuntime))
        return probe.evaluate(observe(question))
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

internal fun compilePrerequisites(
    plan: RepositoryExecutionPlan,
    definition: WorkDefinitionSubmission,
    productIntent: String,
    inspection: GradleCapabilityReceipt?,
    discovered: PlanningReconciliation? = null,
    reported: Set<Pair<String, String>> = emptySet(),
    trials: List<DependencyObservation> = emptyList(),
    challenges: List<OutcomeChallenge> = emptyList(),
): AttentionEvaluation {
    val delivery = requireNotNull(definition.greenfieldDelivery)
    val receipt = inspection?.takeIf { it.buildHash == delivery.basis.buildReceiptHash }
    val requirements = mutableListOf<AttentionRequirement>()
    val observations = mutableListOf<AttentionEvidence>()
    val environment = receipt?.let { sha256Content(Json.encodeToString(it.environment)) } ?: plan.baseRevision
    val files = delivery.files.associateBy { it.path }
    for (operation in plan.content.operations) {
        val file = files[operation.path] ?: continue
        val criteria = file.criterionIndexes.ifEmpty { definition.acceptanceCriteria.indices.toList() }
        val names = file.compilePackages + reported.filter { it.first == file.path }.map { it.second }
        for (name in names.distinct().sorted()) {
            val claim = AttentionClaim("package:$name", AttentionCondition.AVAILABLE, ":compileJava", capabilityMethodHash, environment)
            val mandatory = definition.requiresPackage(name) || productIntent.contains(name, ignoreCase = true)
            requirements += AttentionRequirement(operation.order, claim, mandatory, criteria)
            if (receipt != null && receipt.observed.mainRoots.any { file.path.startsWith("$it/") }) {
                observations += AttentionEvidence(claim,
                    AttentionFact(AttentionEvidenceKind.LOCAL, receipt.hash, receipt.packageDecision(name)))
                if (receipt.packageDecision(name) != CapabilityDecision.SUPPORTED) continue
                val reason = file.justifications.singleOrNull { it.prerequisite == name } ?: continue
                reason.requirements(operation.order, mandatory, receipt, trials,
                    criteria, definition.acceptanceCriteria, challenges).forEach { (edge, evidence) ->
                    requirements += edge
                    if (evidence != null) observations += evidence
                }
            }
        }
        val check = discovered?.verified?.takeIf { it.path == file.path } ?: continue
        val claim = AttentionClaim(Json.encodeToString(check), AttentionCondition.APPLICABLE, ":compileJava", apiMethodHash, environment)
        requirements += AttentionRequirement(operation.order, claim, false, criteria)
        if (receipt != null && discovered.supportedBy(receipt)) {
            observations += AttentionEvidence(claim,
                AttentionFact(AttentionEvidenceKind.VERIFIED_DISCOVERY, discovered.hash, CapabilityDecision.SUPPORTED))
        }
    }
    return AttentionDependencyGraph(plan, requirements).evaluate(observations)
}

private val script by lazy {
    checkNotNull(GradleCapabilities::class.java.getResourceAsStream("/verification/gradle-capabilities.init.gradle"))
        .bufferedReader().use { it.readText() }
}
private val flags = listOf("--offline", "--no-daemon", "--dry-run", "--no-build-cache", "--no-configuration-cache",
    "-Porg.gradle.java.installations.auto-download=false")
internal val capabilityMethodHash by lazy { sha256Content("$script\n${flags.joinToString(" ")}") }
internal val capabilityRuntime get() = Runtime.version().toString()

private val apiScript by lazy {
    checkNotNull(GradleCapabilities::class.java.getResourceAsStream("/verification/gradle-api-checks.init.gradle"))
        .bufferedReader().use { it.readText() }
}
internal val apiMethodHash by lazy { sha256Content("java-invocation-v1\n$capabilityMethodHash\n$apiScript") }
private val omissionScript by lazy {
    checkNotNull(GradleCapabilities::class.java.getResourceAsStream("/verification/gradle-omission.init.gradle"))
        .bufferedReader().use { it.readText() }
}
internal val omissionMethodHash by lazy { sha256Content("$apiMethodHash\n$omissionScript") }

@Serializable
internal data class ApiDiscovery(val candidates: List<JavaApiCheck>)

@Serializable
data class JavaApiCheck(
    val path: String, val owner: String, val operation: String, val member: String,
    val parameters: List<String>, val result: String,
) {
    val packageName: String get() = owner.substringBeforeLast('.')

    fun validFor(paths: List<String>): Boolean {
        fun qualified(type: String) = type.length <= 200 && '.' in type &&
            javax.lang.model.SourceVersion.isName(type) && type.all { it.isLetterOrDigit() || it in "_." }
        fun type(value: String) = qualified(value) || value in setOf("boolean", "byte", "short", "int", "long", "float", "double", "char")
        return path in paths && qualified(owner) && parameters.size <= 6 && parameters.all(::type) &&
            when (operation) {
                "CONSTRUCTOR" -> member.isEmpty() && result == owner
                "STATIC", "INSTANCE" -> member.length in 1..100 && '.' !in member &&
                    member.all { it.isLetterOrDigit() || it == '_' } && javax.lang.model.SourceVersion.isName(member) &&
                    (result == "void" || type(result))
                else -> false
            }
    }

    fun source(index: Int): String {
        require(validFor(listOf(path)) && index in 0..2)
        val args = parameters.indices.joinToString { "p$it" }
        val inputs = listOfNotNull(if (operation == "INSTANCE") "$owner receiver" else null) +
            parameters.mapIndexed { i, type -> "$type p$i" }
        val call = when (operation) {
            "CONSTRUCTOR" -> "new $owner"
            "STATIC" -> "$owner.$member"
            else -> "receiver.$member"
        }
        val prefix = if (result == "void") "" else "return "
        return "class ApiCheck$index { static $result check(${inputs.joinToString()}) throws Throwable { $prefix$call($args); } }"
    }
}

internal fun GreenfieldBuildReceipt.supportsRootInspection(): Boolean =
    passed && gradleCompileEvidence?.requirement?.projectPaths == listOf(":") &&
        gradleCompileEvidence.testDiscovery?.observedTaskPaths == listOf(":test")

internal fun CodingWorkspaceGateway.inspectRootGradle(
    path: String, receipt: GreenfieldBuildReceipt, checkoutCurrent: () -> Boolean,
    checks: List<JavaApiCheck> = emptyList(),
    reportChecks: (List<CapabilityDecision>) -> Unit = {},
    omit: List<String> = emptyList(),
    reportControls: (List<CapabilityDecision>) -> Unit = {},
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
        require(checks.size <= 3)
        checks.forEachIndexed { i, check -> Files.writeString(directory.resolve("ApiCheck$i.java"), check.source(i)) }
        if (omit.isNotEmpty()) {
            require(omit.size == checks.size && omit.all { it.matches(Regex("""[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*""")) })
            Files.write(directory.resolve("omit.txt"), omit)
        }
        Files.writeString(init, when {
            omit.isNotEmpty() -> "$script\n$apiScript\n$omissionScript"
            checks.isNotEmpty() -> "$script\n$apiScript"
            else -> script
        })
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
        fun decisions(name: String): List<CapabilityDecision> {
            val measurement = directory.resolve(name)
            require(Files.isRegularFile(measurement, LinkOption.NOFOLLOW_LINKS) && Files.size(measurement) <= 128)
            val decisions = Files.readAllLines(measurement).map(CapabilityDecision::valueOf)
            require(decisions.size == checks.size)
            return decisions
        }
        if (checks.isNotEmpty()) reportChecks(decisions("checks.txt"))
        if (omit.isNotEmpty()) reportControls(decisions("controls.txt"))
        val method = when {
            omit.isNotEmpty() -> omissionMethodHash
            checks.isNotEmpty() -> apiMethodHash
            else -> capabilityMethodHash
        }
        return GradleCapabilityReceipt(receipt.hash, method, capabilityRuntime, result.outputHash, observed)
    } finally {
        checks.indices.forEach { i ->
            Files.deleteIfExists(directory.resolve("ApiCheck$i.java"))
            Files.deleteIfExists(directory.resolve("ApiCheck$i.class"))
        }
        listOf(directory.resolve("checks.txt"), directory.resolve("controls.txt"), directory.resolve("omit.txt"),
            report, init, directory).forEach(Files::deleteIfExists)
    }
}
