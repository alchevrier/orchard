package com.orchard.backend.agent

import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.attention.AttentionClaim
import com.orchard.backend.attention.AttentionCondition
import com.orchard.backend.attention.AttentionEvaluation
import com.orchard.backend.attention.AttentionEvidence
import com.orchard.backend.attention.AttentionEvidenceKind
import com.orchard.backend.attention.AttentionFact
import com.orchard.backend.attention.AttentionRequirement
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.DependencyTrial
import com.orchard.backend.attention.OutcomeChallenge
import com.orchard.backend.attention.attentionGraph
import com.orchard.backend.engineering.DependencyObservation
import com.orchard.backend.engineering.GradleCapabilities
import com.orchard.backend.engineering.GradleCapabilityReceipt
import com.orchard.backend.engineering.apiMethodHash
import com.orchard.backend.engineering.apiScript
import com.orchard.backend.engineering.capabilityFlags
import com.orchard.backend.engineering.capabilityMethodHash
import com.orchard.backend.engineering.capabilityRuntime
import com.orchard.backend.engineering.capabilityScript
import com.orchard.backend.engineering.omissionMethodHash
import com.orchard.backend.engineering.omissionScript
import com.orchard.backend.reasoning.PlanningReconciliation
import com.orchard.backend.reasoning.requirements
import com.orchard.backend.workspace.CompileSuccessor
import com.orchard.backend.workspace.DependencyJustification
import com.orchard.backend.workspace.FileGreenfieldBuildReceiptStore
import com.orchard.backend.workspace.GreenfieldBuildReceipt
import com.orchard.backend.workspace.GreenfieldPlanningContext
import com.orchard.backend.workspace.ModelExecutionObservation
import com.orchard.backend.workspace.WorkDefinitionSubmission
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspace.capabilityCriteria
import com.orchard.backend.workspace.requiresPackage
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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
            omit.isNotEmpty() -> "$capabilityScript\n$apiScript\n$omissionScript"
            checks.isNotEmpty() -> "$capabilityScript\n$apiScript"
            else -> capabilityScript
        })
        val command = test.copy(arguments = (test.arguments + capabilityFlags).distinct() +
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

internal fun CodingWorkspaceGateway.inspectGradle(workspace: WorkspaceStore, build: GreenfieldBuildReceipt) =
    probeGradle(workspace, build, workspace.inspectionStore)

private fun CodingWorkspaceGateway.probeGradle(
    workspace: WorkspaceStore, build: GreenfieldBuildReceipt, store: FileGreenfieldBuildReceiptStore,
    checks: List<JavaApiCheck> = emptyList(),
    omit: List<String> = emptyList(),
    reportControls: (List<CapabilityDecision>) -> Unit = {},
    reportChecks: (List<CapabilityDecision>) -> Unit = {},
): GradleCapabilityReceipt {
    val checkout = requireNotNull(workspace.verifiedGreenfieldBuildWorkspace(build)) { "The verified scaffold checkout is unavailable." }
    fun current() = workspace.inspectionCheckoutCurrent(build, checkout)
    require(current()) { "The promoted scaffold changed before inspection." }
    return if (checks.isNotEmpty()) inspectRootGradle(checkout, build, ::current, checks, reportChecks, omit, reportControls)
    else store.inspect(build.hash) { inspectRootGradle(checkout, build, ::current) }
}

internal fun CodingWorkspaceGateway.challengeDependencies(
    workspace: WorkspaceStore,
    context: GreenfieldPlanningContext,
    reasons: List<DependencyJustification>,
): List<DependencyObservation> {
    val store = workspace.inspectionStore
    val build = requireNotNull(workspace.rootInspectionBuild(context.genesis.projectId, context.basis))
    val receipt = requireNotNull(context.inspection)
    require(store.inspection(build.hash)?.hash == receipt.hash) { "Dependency inspection is stale." }
    return store.challenge(receipt, reasons) { batch ->
        var normal = emptyList<CapabilityDecision>()
        var controls = emptyList<CapabilityDecision>()
        val probe = probeGradle(workspace, build, store, batch.map { it.check }, batch.map { it.prerequisite },
            reportControls = { controls = it }, reportChecks = { normal = it })
        require(probe.observed == receipt.observed && probe.runtime == receipt.runtime) {
            "The resolved environment changed during the dependency challenge."
        }
        batch.mapIndexed { index, reason ->
            DependencyObservation(receipt.hash, probe.methodHash, reason.prerequisite, reason.check,
                probe.outputHash, probe.observedAt, DependencyTrial(normal[index], controls[index]))
        }
    }
}

internal fun CodingWorkspaceGateway.reconcilePlanning(
    workspace: WorkspaceStore, link: CompileSuccessor, basis: String, execution: ModelExecutionObservation,
    checks: List<JavaApiCheck>,
): PlanningReconciliation {
    val history = workspace.compilePlanningHistory(link)
    require(history.lastOrNull() == execution && execution.schemaValid)
    val context = requireNotNull(workspace.compileSuccessorContext(execution.workItemId, link))
    val build = requireNotNull(workspace.rootInspectionBuild(context.genesis.projectId, context.basis))
    require(context.discoveryBasis(history.dropLast(1)) == basis && context.reconciliation == null)
    require(checks.size in 1..3 && checks.all { it.validFor(link.affectedPaths) })
    val store = workspace.inspectionStore
    store.reconcile(execution.executionId) {
        var outcomes = emptyList<CapabilityDecision>()
        val probe = probeGradle(workspace, build, store, checks) { outcomes = it }
        val selected = checks.getOrNull(outcomes.indexOf(CapabilityDecision.SUPPORTED))
        PlanningReconciliation(basis, execution.executionId, link.inspectionHash, selected?.owner ?: "UNRESOLVED",
            probe, checks, outcomes).evaluated(context.definition, requireNotNull(context.inspection), requireNotNull(context.successor))
    }
    return requireNotNull(store.reconciliation(execution.executionId))
}
