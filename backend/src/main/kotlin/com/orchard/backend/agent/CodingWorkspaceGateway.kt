package com.orchard.backend.agent

import com.orchard.backend.analysis.PLAN_OPERATION_CREATE
import com.orchard.backend.analysis.PLAN_OPERATION_DELETE
import com.orchard.backend.analysis.PLAN_OPERATION_MODIFY
import com.orchard.backend.attention.ProtectedFiles
import com.orchard.backend.attention.WorkerAccess
import com.orchard.backend.engineering.GIT_COMMAND_TIMEOUT_SECONDS
import com.orchard.backend.engineering.GIT_HASH
import com.orchard.backend.engineering.LocalRepositoryReader
import com.orchard.backend.engineering.RepositoryReader
import com.orchard.backend.engineering.requireGitWorkspace
import com.orchard.backend.engineering.runWorkspaceCommand
import com.orchard.backend.engineering.validatedRelative
import com.orchard.backend.engineering.validatedRoot
import com.orchard.backend.ledger.sha256Utf8
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val CODING_FILE_WRITE = "WRITE"
const val CODING_FILE_DELETE = "DELETE"
const val CODING_FILE_REPLACE = "REPLACE"
private const val MAX_REJECTED_ANCHOR_PREVIEW_CHARS = 512

@Serializable
data class CodingFileOperation(
    val action: String,
    val path: String,
    val content: String? = null,
    val replacements: List<CodingTextReplacement> = emptyList(),
)

@Serializable
data class CodingTextReplacement(
    val old: String,
    val new: String,
)

@Serializable
data class CodingPatchProposal(
    val summary: String,
    val operations: List<CodingFileOperation>,
)

data class CodingCandidate(
    val revision: String,
    val changedPaths: List<String>,
)

internal fun CodingWorkspaceGateway.verifyGradleModuleRegistration(
    workspacePath: String,
    requiredProjects: List<String>,
): VerificationObservation {
    val command = VerificationCommand("./gradlew", listOf("--no-daemon", "--console=plain", "-q", "projects"))
    val observation = executeVerification(workspacePath, command)
    if (observation.exitCode != 0) return observation
    val registeredProjects = GRADLE_PROJECT_ENTRY.findAll(observation.summary).mapTo(hashSetOf()) { it.groupValues[1] }
    val missing = requiredProjects.filterNot { it in registeredProjects }
    return if (missing.isEmpty()) {
        observation.copy(summary = "Gradle projects registered ${requiredProjects.joinToString()} (${observation.command}).")
    } else observation.copy(exitCode = 1, summary = "Gradle projects did not report required subprojects: ${missing.joinToString()}.")
}

private val GRADLE_PROJECT_ENTRY = Regex("""(?m)^[ |]*[+\\]--- Project '(:[^'\r\n]+)'(?: .*)?\r?$""")

internal fun CodingWorkspaceGateway.observeProtectedFiles(
    workspacePath: String, baseRevision: String, revision: String, paths: Set<String>,
): ProtectedFiles {
    fun unavailable(error: Exception) = ProtectedFiles(baseRevision, revision, paths, emptyMap(), emptyMap(), error.message)
    return try {
        val original = pinnedFileIdentities(workspacePath, baseRevision, paths)
        val observed = if (baseRevision == revision) original else pinnedFileIdentities(workspacePath, revision, paths)
        ProtectedFiles(baseRevision, revision, paths, original, observed)
    } catch (error: java.io.IOException) {
        unavailable(error)
    } catch (error: IllegalArgumentException) {
        unavailable(error)
    } catch (error: IllegalStateException) {
        unavailable(error)
    } catch (error: SecurityException) {
        unavailable(error)
    }
}

internal fun CodingWorkspaceGateway.matchesProcedure(
    workspacePath: String, revision: String, command: VerificationCommand,
): Boolean {
    val blob = requireNotNull(command.executableBlob)
    command.validateStructure()
    val path = command.executable.removePrefix("./")
    if (pinnedFileIdentities(workspacePath, revision, setOf(path))[path] != "100755 blob $blob") return false
    val root = validatedRoot(workspacePath)
    val file = validatedRelative(root, path, mustExist = false)
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !Files.isExecutable(file)) return false
    val observed = runWorkspaceCommand(root, listOf("git", "hash-object", "--no-filters", "--", path), GIT_COMMAND_TIMEOUT_SECONDS)
    check(observed.exitCode == 0) { "Cannot read the verification executable identity." }
    return observed.output == blob
}

interface CodingWorkspaceGateway : RepositoryReader {
    fun observeWorkerAccess(workspacePath: String, path: String, action: String): WorkerAccess =
        WorkerAccess(null, "no worker filesystem observer")
    fun applyAndCommit(workspacePath: String, proposal: CodingPatchProposal, executionId: Long): CodingCandidate
    fun revertCandidate(workspacePath: String, candidateRevision: String, executionId: Long): String? = null
    fun restoreTree(workspacePath: String, expectedRevision: String, baseRevision: String, runId: Long): String? = null
    fun resolveToolchainPolicy(workspacePath: String): ResolvedToolchainPolicy?
    fun verificationMethodSources(workspacePath: String, selected: ResolvedToolchainPolicy, kind: String): List<String>
    fun parseVerificationCommand(command: String): VerificationCommand
    fun executeVerification(
        workspacePath: String,
        command: VerificationCommand,
        evidenceCommand: String = command.canonical(),
    ): VerificationObservation
}

class LocalCodingWorkspaceGateway(
    private val policyCatalog: ToolchainPolicyCatalog = FileToolchainPolicyCatalog(),
    reader: RepositoryReader = LocalRepositoryReader(),
) : CodingWorkspaceGateway, RepositoryReader by reader {
    private val testEvidence = JvmTestEvidenceCollector()

    override fun observeWorkerAccess(workspacePath: String, path: String, action: String): WorkerAccess {
        if (action !in setOf(PLAN_OPERATION_CREATE, PLAN_OPERATION_MODIFY, PLAN_OPERATION_DELETE)) {
            return WorkerAccess(null, "unknown filesystem action")
        }
        return try {
            val root = validatedRoot(workspacePath)
            val target = validatedRelative(root, path, mustExist = false)
            val facts = mutableListOf<String>()
            fun inspect(entry: Path): BasicFileAttributes {
                val posix = Files.getFileAttributeView(entry, PosixFileAttributeView::class.java, LinkOption.NOFOLLOW_LINKS)
                    ?.readAttributes()
                val attributes = posix ?: Files.readAttributes(entry, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                facts += listOf(attributes.fileKey()?.toString().orEmpty(), posix?.owner()?.name.orEmpty(),
                    posix?.group()?.name.orEmpty(), posix?.let { PosixFilePermissions.toString(it.permissions()) }.orEmpty())
                return attributes
            }
            // Atomic replacements need a writable containing directory, not just a writable file.
            var directory = root
            for (segment in root.relativize(target)) {
                if (!inspect(directory).isDirectory || !Files.isExecutable(directory)) {
                    return WorkerAccess(null, "worker cannot traverse a required directory")
                }
                val next = directory.resolve(segment)
                if (Files.notExists(next, LinkOption.NOFOLLOW_LINKS)) {
                    if (action != PLAN_OPERATION_CREATE) return WorkerAccess(null, "required source is missing")
                    break
                }
                if (next == target) {
                    if (action == PLAN_OPERATION_CREATE) return WorkerAccess(null, "creation requires an absent destination")
                    if (!inspect(next).isRegularFile || !Files.isReadable(next)) {
                        return WorkerAccess(null, "worker requires a readable regular source without links")
                    }
                    if (action == PLAN_OPERATION_MODIFY && !Files.isWritable(next)) {
                        return WorkerAccess(null, "worker cannot write the source")
                    }
                } else directory = next
            }
            if (!Files.isWritable(directory) || Files.getFileStore(directory).isReadOnly) {
                return WorkerAccess(null, "worker requires a writable containing directory and filesystem")
            }
            WorkerAccess(sha256Content(Json.encodeToString(facts)))
        } catch (error: IllegalArgumentException) {
            WorkerAccess(null, "invalid workspace or path")
        } catch (error: java.io.IOException) {
            WorkerAccess(null, "filesystem attributes unavailable")
        } catch (error: SecurityException) {
            WorkerAccess(null, "worker access denied")
        }
    }

    override fun revertCandidate(workspacePath: String, candidateRevision: String, executionId: Long): String {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        require(candidateRevision.matches(GIT_HASH)) { "Candidate revision is invalid" }
        val status = runWorkspaceCommand(root, listOf("git", "status", "--porcelain"), GIT_COMMAND_TIMEOUT_SECONDS)
        require(status.exitCode == 0 && status.output.isBlank()) {
            "Coding workspace must be clean before reverting a candidate"
        }
        val head = requireNotNull(currentRevision(workspacePath)) { "Unable to resolve coding workspace revision" }
        require(head == candidateRevision) {
            "Coding workspace revision $head does not match failed candidate $candidateRevision"
        }
        val parent = runWorkspaceCommand(root, listOf("git", "rev-parse", "--verify", "$candidateRevision^"), GIT_COMMAND_TIMEOUT_SECONDS)
        require(parent.exitCode == 0 && parent.output.matches(GIT_HASH)) { "Failed candidate has no valid parent revision" }
        val revert = runWorkspaceCommand(
            root,
            listOf(
                "git", "-c", "user.name=Orchard Coding Worker",
                "-c", "user.email=orchard-worker@localhost",
                "revert", "--no-edit", candidateRevision,
            ),
            GIT_COMMAND_TIMEOUT_SECONDS,
        )
        require(revert.exitCode == 0) { "Unable to revert failed candidate: ${revert.output.take(1_000)}" }
        val restoredTree = runWorkspaceCommand(root, listOf("git", "diff", "--quiet", parent.output, "HEAD", "--"), GIT_COMMAND_TIMEOUT_SECONDS)
        require(restoredTree.exitCode == 0) { "Failed candidate revert did not restore its parent tree" }
        val restoredStatus = runWorkspaceCommand(root, listOf("git", "status", "--porcelain"), GIT_COMMAND_TIMEOUT_SECONDS)
        require(restoredStatus.exitCode == 0 && restoredStatus.output.isBlank()) {
            "Coding workspace is not clean after reverting failed candidate for execution $executionId"
        }
        return requireNotNull(currentRevision(workspacePath)) { "Unable to resolve restored coding workspace revision" }
    }

    override fun restoreTree(workspacePath: String, expectedRevision: String, baseRevision: String, runId: Long): String {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        require(expectedRevision.matches(GIT_HASH) && baseRevision.matches(GIT_HASH)) { "Workspace restoration revision is invalid" }
        val status = runWorkspaceCommand(root, listOf("git", "status", "--porcelain"), GIT_COMMAND_TIMEOUT_SECONDS)
        require(status.exitCode == 0 && status.output.isBlank()) { "Coding workspace must be clean before tree restoration" }
        require(currentRevision(workspacePath) == expectedRevision) { "Coding workspace changed before tree restoration" }
        val ancestor = runWorkspaceCommand(root, listOf("git", "merge-base", "--is-ancestor", baseRevision, expectedRevision), GIT_COMMAND_TIMEOUT_SECONDS)
        require(ancestor.exitCode == 0) { "Pinned restoration base is not an ancestor of the coding workspace" }
        val changed = runWorkspaceCommand(root, listOf("git", "diff", "--quiet", baseRevision, expectedRevision, "--"), GIT_COMMAND_TIMEOUT_SECONDS)
        if (changed.exitCode == 0) return expectedRevision
        require(changed.exitCode == 1) { "Unable to compare coding workspace with its pinned base" }
        val restore = runWorkspaceCommand(root, listOf("git", "restore", "--source", baseRevision, "--staged", "--worktree", "--", "."), GIT_COMMAND_TIMEOUT_SECONDS)
        require(restore.exitCode == 0) { "Unable to restore coding workspace tree: ${restore.output.take(1_000)}" }
        val commit = runWorkspaceCommand(
            root,
            listOf(
                "git", "-c", "user.name=Orchard Coding Worker",
                "-c", "user.email=orchard-worker@localhost",
                "commit", "-m", "Restore failed candidate chain for run $runId",
            ),
            GIT_COMMAND_TIMEOUT_SECONDS,
        )
        require(commit.exitCode == 0) { "Unable to commit coding workspace restoration: ${commit.output.take(1_000)}" }
        val restored = requireNotNull(currentRevision(workspacePath)) { "Unable to resolve restored coding workspace revision" }
        val restoredTree = runWorkspaceCommand(root, listOf("git", "diff", "--quiet", baseRevision, restored, "--"), GIT_COMMAND_TIMEOUT_SECONDS)
        require(restoredTree.exitCode == 0) { "Coding workspace restoration does not match its pinned base tree" }
        return restored
    }

    private fun isSuspiciousRewrite(original: String, candidate: String): Boolean {
        if (original.length < 1_000) return false
        if (candidate.length * 3 < original.length) return true
        val originalImports = importLineCount(original)
        return originalImports >= 3 && importLineCount(candidate) * 2 < originalImports
    }

    private fun importLineCount(source: String): Int = source.lineSequence()
        .count { it.trimStart().startsWith("import ") }

    override fun applyAndCommit(
        workspacePath: String,
        proposal: CodingPatchProposal,
        executionId: Long,
    ): CodingCandidate {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        val initialStatus = runWorkspaceCommand(root, listOf("git", "status", "--porcelain"), GIT_COMMAND_TIMEOUT_SECONDS)
        require(initialStatus.exitCode == 0 && initialStatus.output.isBlank()) {
            "Coding workspace must be clean before applying a proposal"
        }
        require(proposal.summary.isNotBlank() && proposal.summary.length <= MAX_SUMMARY_LENGTH) {
            "Coding proposal summary is invalid"
        }
        require(proposal.operations.isNotEmpty() && proposal.operations.size <= MAX_OPERATIONS) {
            "Coding proposal operation count is invalid"
        }
        val normalized = proposal.operations.map { operation ->
            val target = validatedRelative(
                root,
                operation.path,
                mustExist = operation.action in setOf(CODING_FILE_DELETE, CODING_FILE_REPLACE),
            )
            val relative = root.relativize(target).toString().replace('\\', '/')
            operation.copy(path = relative) to target
        }
        require(normalized.map { it.first.path }.distinct().size == normalized.size) {
            "Coding proposal contains duplicate paths"
        }
        val totalBytes = normalized.sumOf { (operation, _) ->
            (operation.content?.encodeToByteArray()?.size ?: 0) + operation.replacements.sumOf { replacement ->
                replacement.old.encodeToByteArray().size + replacement.new.encodeToByteArray().size
            }
        }
        require(totalBytes <= MAX_PATCH_BYTES) { "Coding proposal exceeds the patch byte limit" }
        normalized.forEach { (operation, target) ->
            require(operation.action in setOf(CODING_FILE_WRITE, CODING_FILE_DELETE, CODING_FILE_REPLACE)) {
                "Unsupported coding file operation ${operation.action}"
            }
            when (operation.action) {
                CODING_FILE_WRITE -> {
                    require(operation.content != null && operation.replacements.isEmpty()) {
                        "WRITE operation requires content without replacements"
                    }
                    require(!Files.exists(target) || Files.isRegularFile(target) && !Files.isSymbolicLink(target)) {
                        "WRITE target must be a regular file"
                    }
                    if (Files.isRegularFile(target) && !Files.isSymbolicLink(target)) {
                        val original = Files.readString(target, Charsets.UTF_8)
                        val candidate = requireNotNull(operation.content)
                        require(!isSuspiciousRewrite(original, candidate)) {
                            "WRITE ${operation.path} appears truncated; use bounded replacements or provide the complete source"
                        }
                    }
                    require(!Files.exists(target) || !Files.readAllBytes(target).contentEquals(operation.content.toByteArray(Charsets.UTF_8))) {
                        "WRITE ${operation.path} content matches the existing file; every required operation must change its target"
                    }
                }
                CODING_FILE_REPLACE -> {
                    require(operation.content == null && operation.replacements.size in 1..MAX_REPLACEMENTS) {
                        "REPLACE operation requires bounded replacements without complete content"
                    }
                    require(Files.isRegularFile(target) && !Files.isSymbolicLink(target)) {
                        "REPLACE target must be an existing regular file"
                    }
                    val original = Files.readString(target, Charsets.UTF_8)
                    var candidate = original
                    operation.replacements.forEachIndexed { index, replacement ->
                        require(replacement.old.isNotEmpty()) {
                            "REPLACE ${operation.path} replacement ${index + 1} old text is empty"
                        }
                        val occurrenceCount = exactOccurrenceCount(candidate, replacement.old)
                        require(occurrenceCount == 1) {
                            val originalOccurrenceCount = exactOccurrenceCount(original, replacement.old)
                            val anchor = rejectedReplacementAnchor(replacement.old)
                            if (occurrenceCount == 0 && originalOccurrenceCount == 1 && index > 0) {
                                "REPLACE ${operation.path} replacement ${index + 1} old text occurs 0 times after prior replacements " +
                                    "but once in the original source; replacements must use non-overlapping anchors ordered from bottom to top; " +
                                    anchor
                            } else {
                                "REPLACE ${operation.path} replacement ${index + 1} old text occurs $occurrenceCount times; expected exactly once; " +
                                    anchor + replacementAnchorDiagnostic(candidate, replacement.old)
                            }
                        }
                        candidate = candidate.replaceFirst(replacement.old, replacement.new)
                    }
                    require(candidate != original) {
                        val noOpIndices = operation.replacements.mapIndexedNotNull { index, replacement ->
                            (index + 1).takeIf { replacement.old == replacement.new }
                        }
                        if (noOpIndices.isNotEmpty()) {
                            "REPLACE ${operation.path} does not change file content; no-op replacement indices: " +
                                "${noOpIndices.joinToString()}; every replacement new text must differ from its old text"
                        } else {
                            "REPLACE ${operation.path} does not change file content; replacements collectively restore the original source"
                        }
                    }
                    require(original.withoutLineComments() != candidate.withoutLineComments()) {
                        "REPLACE ${operation.path} only changes line comments on unchanged source; " +
                            "cosmetic replacement indices: ${operation.replacements.indices.joinToString { (it + 1).toString() }}; " +
                            "every required operation must change source behavior"
                    }
                }
                else -> require(operation.content == null && operation.replacements.isEmpty() && Files.isRegularFile(target) && !Files.isSymbolicLink(target)) {
                    "DELETE target must be an existing regular file without content or replacements"
                }
            }
        }
        val originals = normalized.associate { (_, target) ->
            target to if (Files.exists(target)) Files.readAllBytes(target) else null
        }
        try {
            normalized.forEach { (operation, originalTarget) ->
                val target = validatedRelative(
                    root,
                    operation.path,
                    mustExist = operation.action in setOf(CODING_FILE_DELETE, CODING_FILE_REPLACE),
                )
                require(target == originalTarget) { "Coding path changed before mutation" }
                when (operation.action) {
                    CODING_FILE_WRITE -> writeAtomically(target, requireNotNull(operation.content).toByteArray(Charsets.UTF_8))
                    CODING_FILE_REPLACE -> {
                        var content = Files.readString(target, Charsets.UTF_8)
                        operation.replacements.forEach { replacement ->
                            content = content.replaceFirst(replacement.old, replacement.new)
                        }
                        writeAtomically(target, content.toByteArray(Charsets.UTF_8))
                    }
                    CODING_FILE_DELETE -> Files.delete(target)
                }
            }
            val diffCheck = runWorkspaceCommand(root, listOf("git", "diff", "--check"), GIT_COMMAND_TIMEOUT_SECONDS)
            require(diffCheck.exitCode == 0) { "Candidate patch failed git diff --check: ${diffCheck.output.take(1_000)}" }
            val paths = normalized.map { it.first.path }.sorted()
            val add = runWorkspaceCommand(root, listOf("git", "add", "--all", "--") + paths, GIT_COMMAND_TIMEOUT_SECONDS)
            require(add.exitCode == 0) { "Unable to stage candidate patch: ${add.output.take(1_000)}" }
            val staged = runWorkspaceCommand(root, listOf("git", "diff", "--cached", "--quiet"), GIT_COMMAND_TIMEOUT_SECONDS)
            require(staged.exitCode == 1) { "Coding proposal did not change the repository" }
            val commit = runWorkspaceCommand(
                root,
                listOf(
                    "git", "-c", "user.name=Orchard Coding Worker",
                    "-c", "user.email=orchard-worker@localhost",
                    "commit", "-m", "Orchard coding execution $executionId",
                ),
                GIT_COMMAND_TIMEOUT_SECONDS,
            )
            require(commit.exitCode == 0) { "Unable to commit candidate patch: ${commit.output.take(1_000)}" }
            val revision = runWorkspaceCommand(root, listOf("git", "rev-parse", "--verify", "HEAD"), GIT_COMMAND_TIMEOUT_SECONDS)
            require(revision.exitCode == 0 && revision.output.matches(GIT_HASH)) {
                "Unable to resolve committed candidate revision"
            }
            return CodingCandidate(revision.output, paths)
        } catch (exception: Exception) {
            rollback(originals)
            runCatching {
                runWorkspaceCommand(root, listOf("git", "add", "--all", "--") + originals.keys.map {
                    root.relativize(it).toString().replace('\\', '/')
                }, GIT_COMMAND_TIMEOUT_SECONDS)
            }
            throw exception
        }
    }

    override fun resolveToolchainPolicy(workspacePath: String): ResolvedToolchainPolicy? {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        return policyCatalog.resolve(root)
    }

    override fun verificationMethodSources(workspacePath: String, selected: ResolvedToolchainPolicy, kind: String): List<String> {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        return policyCatalog.methodSources(root, selected, kind)
    }

    override fun parseVerificationCommand(command: String): VerificationCommand {
        require(command.isNotBlank() && command.length <= MAX_COMMAND_LENGTH) { "Verification command is invalid" }
        require(command.none { it in ADMITTED_COMMAND_META }) {
            "Shell operators, quoting, and escaping are not permitted in admitted verification commands"
        }
        val arguments = command.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        require(arguments.isNotEmpty() && arguments.size <= MAX_COMMAND_ARGUMENTS) { "Verification command is invalid" }
        return VerificationCommand(arguments.first(), arguments.drop(1)).also { parsed ->
            parsed.validateStructure()
            require(parsed.canonical() == command) { "Verification command must use canonical argument spacing" }
        }
    }

    override fun executeVerification(
        workspacePath: String,
        command: VerificationCommand,
        evidenceCommand: String,
    ): VerificationObservation {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        command.validateStructure()
        if (command.executable.startsWith("./")) {
            val executable = validatedRelative(root, command.executable.removePrefix("./"), mustExist = true)
            require(Files.isRegularFile(executable, LinkOption.NOFOLLOW_LINKS) && Files.isExecutable(executable)) {
                "Repository-local verification executable is invalid"
            }
        }
        val revision = currentRevision(workspacePath)
        if (command.executableBlob != null) {
            require(revision != null && matchesProcedure(workspacePath, revision, command)) {
                "Verification executable no longer matches ${command.repositorySource}."
            }
        }
        val startedAtMillis = System.currentTimeMillis()
        val result = runWorkspaceCommand(root, listOf(command.executable) + command.arguments, VERIFICATION_TIMEOUT_SECONDS)
        val tests = testEvidence.collect(root, command, startedAtMillis, revision)
        return VerificationObservation(
            command = evidenceCommand,
            exitCode = result.exitCode,
            outputHash = sha256Utf8(result.output + tests?.let { "\nJUnit reports: ${it.reportsHash}" }.orEmpty()),
            summary = result.output.ifBlank { "Command exited with ${result.exitCode}." }.take(MAX_OBSERVATION_SUMMARY),
            testExecution = tests,
        )
    }

    private fun writeAtomically(path: Path, bytes: ByteArray) {
        Files.createDirectories(path.parent)
        val temporary = Files.createTempFile(path.parent, ".orchard-candidate-", ".tmp")
        try {
            FileChannel.open(temporary, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
            }
            FileChannel.open(path.parent, StandardOpenOption.READ).use { it.force(true) }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun rollback(originals: Map<Path, ByteArray?>) {
        originals.forEach { (path, bytes) ->
            if (bytes == null) {
                Files.deleteIfExists(path)
                var parent = path.parent
                while (parent != null && Files.isDirectory(parent) && Files.list(parent).use { !it.findAny().isPresent }) {
                    Files.delete(parent)
                    parent = parent.parent
                }
            } else {
                writeAtomically(path, bytes)
            }
        }
    }

    private companion object {
        const val MAX_REPLACEMENTS = 32
        const val MAX_OPERATIONS = 32
        const val MAX_PATCH_BYTES = 2 * 1024 * 1024
        const val MAX_SUMMARY_LENGTH = 2_000
        const val MAX_COMMAND_LENGTH = 1_024
        const val MAX_COMMAND_ARGUMENTS = 64
        const val MAX_OBSERVATION_SUMMARY = 4_096
        const val VERIFICATION_TIMEOUT_SECONDS = 300L
        val SHELL_META = setOf('|', '&', ';', '>', '<', '`', '\n', '\r')
        val ADMITTED_COMMAND_META = SHELL_META + setOf('\'', '"', '\\')
    }
}

private fun String.withoutLineComments(): String {
    val source = this
    return buildString(source.length) {
        var index = 0
        var state = KotlinLexicalState.CODE
        var escaped = false
        var blockDepth = 0
        while (index < source.length) {
            when (state) {
                KotlinLexicalState.CODE -> when {
                    source.startsWith("//", index) -> {
                        while (isNotEmpty() && last().isWhitespace() && last() != '\n' && last() != '\r') {
                            deleteCharAt(lastIndex)
                        }
                        index = source.indexOf('\n', index).takeIf { it >= 0 } ?: source.length
                    }
                    source.startsWith("/*", index) -> {
                        append("/*")
                        index += 2
                        blockDepth = 1
                        state = KotlinLexicalState.BLOCK_COMMENT
                    }
                    source.startsWith("\"\"\"", index) -> {
                        append("\"\"\"")
                        index += 3
                        state = KotlinLexicalState.RAW_STRING
                    }
                    source[index] == '"' -> {
                        append('"')
                        index++
                        escaped = false
                        state = KotlinLexicalState.STRING
                    }
                    source[index] == '\'' -> {
                        append('\'')
                        index++
                        escaped = false
                        state = KotlinLexicalState.CHARACTER
                    }
                    else -> append(source[index++])
                }
                KotlinLexicalState.STRING, KotlinLexicalState.CHARACTER -> {
                    val character = source[index++]
                    append(character)
                    when {
                        escaped -> escaped = false
                        character == '\\' -> escaped = true
                        state == KotlinLexicalState.STRING && character == '"' -> state = KotlinLexicalState.CODE
                        state == KotlinLexicalState.CHARACTER && character == '\'' -> state = KotlinLexicalState.CODE
                    }
                }
                KotlinLexicalState.RAW_STRING -> {
                    if (source.startsWith("\"\"\"", index)) {
                        append("\"\"\"")
                        index += 3
                        state = KotlinLexicalState.CODE
                    } else {
                        append(source[index++])
                    }
                }
                KotlinLexicalState.BLOCK_COMMENT -> when {
                    source.startsWith("/*", index) -> {
                        append("/*")
                        index += 2
                        blockDepth++
                    }
                    source.startsWith("*/", index) -> {
                        append("*/")
                        index += 2
                        blockDepth--
                        if (blockDepth == 0) state = KotlinLexicalState.CODE
                    }
                    else -> append(source[index++])
                }
            }
        }
    }
}

private enum class KotlinLexicalState { CODE, STRING, CHARACTER, RAW_STRING, BLOCK_COMMENT }

internal fun rejectedReplacementAnchor(old: String): String {
    val preview = old.take(MAX_REJECTED_ANCHOR_PREVIEW_CHARS)
    val suffix = if (preview.length == old.length) "" else " (preview truncated)"
    return "rejected old text ${Json.encodeToString(preview)}$suffix, sha256 ${sha256Content(old)}"
}

internal fun ambiguousReplacementAnchorDiagnostic(content: String, old: String): String {
    if (old.isEmpty() || exactOccurrenceCount(content, old) <= 1) return ""
    val lines = content.split('\n')
    val offsets = buildList {
        var offset = 0
        lines.forEach { line ->
            add(offset)
            offset += line.length + 1
        }
    }
    val suggestions = Regex(Regex.escape(old)).findAll(content).mapNotNull { match ->
        val lineIndex = offsets.indexOfLast { it <= match.range.first }
        (0..MAX_AMBIGUOUS_ANCHOR_CONTEXT_LINES).asSequence().mapNotNull { radius ->
            val first = (lineIndex - radius).coerceAtLeast(0)
            val last = (lineIndex + radius).coerceAtMost(lines.lastIndex)
            val suggestion = lines.subList(first, last + 1).joinToString("\n")
            suggestion.takeIf { exactOccurrenceCount(content, it) == 1 && old in it }
        }.firstOrNull()
    }.distinct().take(MAX_AMBIGUOUS_ANCHOR_SUGGESTIONS).toList()
    if (suggestions.isEmpty()) return ""
    return "; submit one separate replacement for each occurrence using these exact source-backed unique anchor suggestions: " +
        suggestions.joinToString(" | ") { Json.encodeToString(it) }
}

internal fun replacementAnchorDiagnostic(content: String, old: String): String =
    if (exactOccurrenceCount(content, old) == 0) {
        "; the old text is absent from pinned source. Do not invent placeholder anchors; copy old text verbatim from the supplied source"
    } else {
        ambiguousReplacementAnchorDiagnostic(content, old)
    }

private const val MAX_AMBIGUOUS_ANCHOR_CONTEXT_LINES = 3
private const val MAX_AMBIGUOUS_ANCHOR_SUGGESTIONS = 8
internal fun sha256Content(value: String): String = sha256Utf8(value)

private fun exactOccurrenceCount(content: String, value: String): Int {
    var count = 0
    var index = content.indexOf(value)
    while (index >= 0) {
        count += 1
        index = content.indexOf(value, index + 1)
    }
    return count
}
