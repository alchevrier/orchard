package com.orchard.backend.workspace

import com.orchard.backend.agent.GradleScaffoldCompileEvidence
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
        Files.createDirectories(path.parent)
        FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE).use { channel ->
            val bytes = ByteBuffer.wrap((Json.encodeToString(receipt) + "\n").encodeToByteArray())
            while (bytes.hasRemaining()) channel.write(bytes)
            channel.force(true)
        }
        records += receipt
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
