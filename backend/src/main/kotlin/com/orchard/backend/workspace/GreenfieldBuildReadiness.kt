package com.orchard.backend.workspace

import com.orchard.backend.engineering.DependencyObservation
import com.orchard.backend.engineering.GradleCapabilityReceipt
import com.orchard.backend.engineering.GradleScaffoldCompileEvidence
import com.orchard.backend.engineering.capabilityMethodHash
import com.orchard.backend.engineering.capabilityRuntime
import com.orchard.backend.ledger.loadRecoverableJsonl
import com.orchard.backend.reasoning.PlanningReconciliation
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class GreenfieldBuildReceipt(
    val projectId: Int,
    val dispatchId: Long,
    val genesisHash: String,
    val commandId: Long,
    val commandHash: String,
    val baseRevision: String,
    val candidateRevision: String,
    val policyHash: String,
    val patchHash: String,
    val command: String,
    val exitCode: Int,
    val outputHash: String,
    val diagnostic: String,
    val checkoutVerified: Boolean,
    val gradleCompileEvidence: GradleScaffoldCompileEvidence? = null,
) {
    val passed: Boolean get() = exitCode == 0 && checkoutVerified && gradleCompileEvidence?.diagnostic() == null
    internal fun supportsRootInspection(): Boolean =
        passed && gradleCompileEvidence?.requirement?.projectPaths == listOf(":") &&
            gradleCompileEvidence.testDiscovery?.observedTaskPaths == listOf(":test")
    val hash: String get() = stagedPlanHash(Json.encodeToString(this))

    internal fun buildDiagnostic(): String = buildString {
        if (!checkoutVerified) append("The command changed tracked files, left untracked files outside Git ignores, or moved HEAD. ")
        if (exitCode == 0) gradleCompileEvidence?.diagnostic()?.let { append("$it ") }
        append(diagnostic)
    }

    fun summary(): String =
        "BUILD $command exited $exitCode at $candidateRevision (output $outputHash). ${buildDiagnostic()}"
}

interface GreenfieldBuildReceiptStore {
    fun load(): List<GreenfieldBuildReceipt>
    fun append(receipt: GreenfieldBuildReceipt)
}

class FileGreenfieldBuildReceiptStore(directory: Path) : GreenfieldBuildReceiptStore {
    private val inspectionPath = directory.resolve("gradle-capabilities.jsonl")
    private val inspections = loadRecoverableJsonl(inspectionPath, "gradle-capabilities") { line, _ ->
        val record = Json.decodeFromString<InspectionRecord>(line)
        require(listOfNotNull(record.receipt?.hash, record.reconciliation?.hash, record.dependency?.hash)
            .singleOrNull() == record.hash) { "Invalid Gradle inspection hash." }
        record
    }.toMutableList()

    @Serializable
    private data class InspectionRecord(
        val receipt: GradleCapabilityReceipt? = null,
        val hash: String,
        val reconciliation: PlanningReconciliation? = null,
        val dependency: DependencyObservation? = null,
    )

    @Synchronized
    internal fun inspection(buildHash: String): GradleCapabilityReceipt? = inspections.mapNotNull { it.receipt }.lastOrNull {
        it.buildHash == buildHash && it.methodHash == capabilityMethodHash && it.runtime == capabilityRuntime
    }

    private val inspectionLock = Any()

    @Synchronized
    internal fun trials(receipt: GradleCapabilityReceipt?): List<DependencyObservation> =
        if (receipt == null) emptyList() else inspections.mapNotNull { it.dependency }.filter { it.inspectionHash == receipt.hash }

    internal fun challenge(
        receipt: GradleCapabilityReceipt,
        reasons: List<DependencyJustification>,
        probe: (List<DependencyJustification>) -> List<DependencyObservation>,
    ): List<DependencyObservation> = synchronized(inspectionLock) {
        val known = trials(receipt)
        val pending = reasons.distinctBy { it.prerequisite to it.check }.filterNot { reason ->
            known.any { it.matches(receipt, reason) }
        }
        pending.chunked(3).forEach { batch ->
            val measured = probe(batch)
            require(measured.size == batch.size && measured.zip(batch).all { (fact, reason) -> fact.matches(receipt, reason) })
            measured.forEach { record(InspectionRecord(hash = it.hash, dependency = it)) }
        }
        trials(receipt)
    }

    @Synchronized
    internal fun reconciliation(executionId: Long): PlanningReconciliation? =
        inspections.firstNotNullOfOrNull { it.reconciliation?.takeIf { value -> value.executionId == executionId } }

    internal fun reconcile(executionId: Long, probe: () -> PlanningReconciliation) = synchronized(inspectionLock) {
        if (reconciliation(executionId) == null) {
            val observation = probe()
            require(observation.executionId == executionId)
            record(InspectionRecord(hash = observation.hash, reconciliation = observation))
        }
    }

    private fun record(entry: InspectionRecord) {
        appendLine(inspectionPath, Json.encodeToString(entry))
        synchronized(this) { inspections += entry }
    }

    internal fun inspect(buildHash: String, probe: () -> GradleCapabilityReceipt): GradleCapabilityReceipt = synchronized(inspectionLock) {
        inspection(buildHash)?.let { return it }
        val receipt = probe()
        require(receipt.buildHash == buildHash)
        record(InspectionRecord(receipt, receipt.hash))
        receipt
    }

    private val path = directory.resolve("greenfield-build-receipts.jsonl")
    private val records = loadRecoverableJsonl(path, "greenfield-build-receipts") { line, _ ->
        val record = Json.decodeFromString<GreenfieldBuildReceipt>(line)
        require(record.commandId > 0 && record.command.isNotBlank() && record.outputHash.isNotBlank()) {
            "Invalid greenfield build receipt"
        }
        record
    }.toMutableList()

    @Synchronized
    override fun load(): List<GreenfieldBuildReceipt> = records.toList()

    @Synchronized
    override fun append(receipt: GreenfieldBuildReceipt) {
        require(records.none { it.commandId == receipt.commandId }) { "Build command already has a receipt." }
        appendLine(path, Json.encodeToString(receipt))
        records += receipt
    }

    private fun appendLine(path: Path, line: String) {
        Files.createDirectories(path.parent)
        FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE).use { channel ->
            val bytes = ByteBuffer.wrap((line + "\n").encodeToByteArray())
            while (bytes.hasRemaining()) channel.write(bytes)
            channel.force(true)
        }
    }
}

internal data class GreenfieldBuildBasis(
    val context: GreenfieldPlanningContext,
    val receipts: List<GreenfieldBuildReceipt>,
) {
    val latest: GreenfieldBuildReceipt? get() = receipts.lastOrNull()
    val ready: Boolean get() = latest?.let { it.passed && it.candidateRevision == context.head.commitHash } == true
}

internal fun RepositoryBlueprint.buildPreparationPaths(): Set<String> = when (GreenfieldToolchain.from(toolchain)) {
    GreenfieldToolchain.GRADLE -> setOf(GRADLE_ROOT_BUILD_PATH, GRADLE_SETTINGS_PATH) +
        gradleModuleProjects().map { "${it.removePrefix(":").replace(':', '/')}/build.gradle.kts" }
    GreenfieldToolchain.CARGO -> setOf("Cargo.toml", "orchard-build-probe.rs")
    GreenfieldToolchain.NODE -> setOf("package.json", "orchard-build-probe.js")
    null -> emptySet()
}
