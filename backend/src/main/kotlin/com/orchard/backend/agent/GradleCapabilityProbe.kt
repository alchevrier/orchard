package com.orchard.backend.agent

import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.attention.AttentionClaim
import com.orchard.backend.attention.AttentionCondition
import com.orchard.backend.attention.attentionGraph
import com.orchard.backend.attention.AttentionEvaluation
import com.orchard.backend.attention.AttentionEvidence
import com.orchard.backend.attention.AttentionEvidenceKind
import com.orchard.backend.attention.AttentionFact
import com.orchard.backend.attention.AttentionRequirement
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.BuildCapabilities
import com.orchard.backend.attention.BuildTarget
import com.orchard.backend.attention.CapabilityAdapter
import com.orchard.backend.attention.CapabilityObservation
import com.orchard.backend.attention.CapabilityQuestion
import com.orchard.backend.attention.DEPENDENCY_AVAILABLE
import com.orchard.backend.attention.INVOCATION_SUPPORTED
import com.orchard.backend.attention.INVOCATION_WITHOUT_PROVIDER
import com.orchard.backend.attention.LanguageToolchain
import com.orchard.backend.attention.ProbeProposal
import com.orchard.backend.attention.ToolIdentity
import com.orchard.backend.attention.OutcomeChallenge
import com.orchard.backend.workspace.GreenfieldBuildReceipt
import com.orchard.backend.workspace.capabilityCriteria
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
) {
    val hash: String by lazy { sha256Content(Json.encodeToString(this)) }
    val environment: Map<String, String> by lazy {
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
    val capabilities = receipt?.capabilitiesFor(trials)
    for (operation in plan.content.operations) {
        val file = files[operation.path] ?: continue
        val criteria = file.criterionIndexes.ifEmpty { definition.acceptanceCriteria.indices.toList() }
        val names = file.compilePackages + reported.filter { it.first == file.path }.map { it.second }
        for (name in names.distinct().sorted()) {
            val claim = AttentionClaim("package:$name", AttentionCondition.AVAILABLE, file.path, capabilityMethodHash, environment)
            val mandatory = definition.requiresPackage(name) || productIntent.contains(name, ignoreCase = true)
            requirements += AttentionRequirement(operation.order, claim, mandatory, criteria)
            if (receipt != null && capabilities != null) {
                val assessment = capabilities.dependency(file.path, name)
                assessment.observation?.let {
                    observations += AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL, it.source, assessment.decision))
                }
                if (assessment.decision != CapabilityDecision.SUPPORTED) continue
                val reason = file.justifications.singleOrNull { it.prerequisite == name } ?: continue
                reason.requirements(operation.order, mandatory, receipt, capabilities,
                    definition.capabilityCriteria(delivery.files.filter { name in it.compilePackages }),
                    definition.acceptanceCriteria, challenges).forEach { (edge, evidence) ->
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
    return plan.attentionGraph(requirements).evaluate(observations)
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

private fun JavaApiCheck.source(index: Int): String {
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

internal fun GreenfieldBuildReceipt.supportsRootInspection(): Boolean =
    passed && gradleCompileEvidence?.requirement?.projectPaths == listOf(":") &&
        gradleCompileEvidence.testDiscovery?.observedTaskPaths == listOf(":test")

internal fun CodingWorkspaceGateway.inspectRootGradle(
    path: String, receipt: GreenfieldBuildReceipt, checkoutCurrent: () -> Boolean,
    checks: List<JavaApiCheck> = emptyList(),
    reportChecks: (List<CapabilityDecision>) -> Unit = {},
    omit: List<String> = emptyList(),
    reportControls: (List<CapabilityDecision>) -> Unit = {},
    candidatePaths: List<String> = emptyList(),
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
            require(omit.all { it.matches(Regex("""[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*""")) })
            if (candidatePaths.isEmpty()) require(omit.size == checks.size)
            else {
                require(omit.size == 1 && checks.isEmpty())
                Files.write(directory.resolve("candidate.txt"), candidatePaths)
            }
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
        fun decisions(name: String, expected: Int): List<CapabilityDecision> {
            val measurement = directory.resolve(name)
            require(Files.isRegularFile(measurement, LinkOption.NOFOLLOW_LINKS) && Files.size(measurement) <= 128)
            val decisions = Files.readAllLines(measurement).map(CapabilityDecision::valueOf)
            require(decisions.size == expected)
            return decisions
        }
        if (checks.isNotEmpty()) reportChecks(decisions("checks.txt", checks.size))
        if (omit.isNotEmpty()) reportControls(decisions("controls.txt", omit.size))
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
            directory.resolve("candidate.txt"), report, init, directory).forEach(Files::deleteIfExists)
    }
}
