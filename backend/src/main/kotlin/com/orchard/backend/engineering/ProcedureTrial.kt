package com.orchard.backend.engineering

import com.orchard.backend.agent.VerificationCommand
import com.orchard.backend.agent.validateStructure
import com.orchard.backend.attention.InputOmissionTrial
import com.orchard.backend.ledger.sha256Utf8
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

internal fun procedureRuntimeHash(workspace: String, command: VerificationCommand): String {
    command.validateStructure()
    val policy = requireNotNull(command.inputOmissionTrial)
    val script = validatedRelative(validatedRoot(workspace), command.executable.removePrefix("./"), true)
    val header = Files.newInputStream(script, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(256) }
        .toString(Charsets.UTF_8).substringBefore('\n', "")
    require(header.matches(Regex("#!/[A-Za-z0-9_./+-]+")) && !header.endsWith("/env")) {
        "Input omission requires a direct, absolute interpreter."
    }
    val search = requireNotNull(System.getenv("PATH")).split(File.pathSeparator)
    val tools = policy.runtimeTools.map { name ->
        search.asSequence().map { directory ->
            require(Path.of(directory).isAbsolute) { "Relative runtime search paths are not supported." }
            Path.of(directory, name)
        }.firstOrNull { Files.isRegularFile(it) && Files.isExecutable(it) }
            ?: error("Verification runtime tool $name is unavailable.")
    }
    val identities = (listOf(Path.of(header.removePrefix("#!"))) + tools).map { tool ->
        val file = tool.toRealPath()
        require(Files.isRegularFile(file) && Files.isExecutable(file) && Files.size(file) <= 64L * 1024 * 1024) {
            "Verification runtime must be a bounded executable file."
        }
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        "$file:${HexFormat.of().formatHex(digest.digest())}"
    }
    return sha256Utf8(identities.joinToString("\u0000"))
}

/** The two directories isolate files, not process privileges. Only opted-in local policy permits these runs. */
internal fun RepositoryReader.observeInputOmission(
    workspace: String,
    revision: String,
    command: VerificationCommand,
    input: String,
    runtimeHash: String,
    checkAuthority: () -> Unit,
): InputOmissionTrial {
    command.validateStructure()
    require(command.inputOmissionTrial != null)
    val executable = command.executable.removePrefix("./")
    require(input != executable)
    val entries = pinnedFileIdentities(workspace, revision, setOf(executable, input))
    require(entries[executable] == "100755 blob ${command.executableBlob}" &&
        entries[input]?.startsWith("100644 blob ") == true) { "Trial requires a pinned script and regular source input." }
    val files = collectIntelligenceContext(workspace, revision, listOf(executable, input)).files.associateBy { it.path }
    require(files.keys == entries.keys) { "Trial inputs are unavailable or exceed the source budget." }
    fun observe(withInput: Boolean): ProcessResult {
        val root = Files.createTempDirectory("orchard-input-trial-").toRealPath()
        try {
            Files.createDirectories(validatedRelative(root, input, false).parent)
            for (path in listOfNotNull(executable, input.takeIf { withInput })) {
                val target = validatedRelative(root, path, false)
                Files.createDirectories(target.parent)
                Files.writeString(target, files.getValue(path).content, java.nio.file.StandardOpenOption.CREATE_NEW)
                val actual = runWorkspaceCommand(root, listOf("git", "hash-object", "--no-filters", "--", path), GIT_COMMAND_TIMEOUT_SECONDS)
                check(actual.exitCode == 0 && actual.output == entries.getValue(path).substringAfterLast(' ')) {
                    "Trial copy does not match the pinned Git blob."
                }
            }
            check(root.resolve(executable).toFile().setExecutable(true, true))
            checkAuthority()
            check(procedureRuntimeHash(workspace, command) == runtimeHash) { "Verification runtime changed during trial." }
            return runWorkspaceCommand(root, listOf(command.executable), 10)
        } finally {
            Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
        }
    }
    val present = observe(true)
    val absent = observe(false)
    checkAuthority()
    check(procedureRuntimeHash(workspace, command) == runtimeHash) { "Verification runtime changed during trial." }
    return InputOmissionTrial(input, entries.getValue(input).substringAfterLast(' '), runtimeHash,
        present.exitCode, sha256Utf8(present.output), absent.exitCode, sha256Utf8(absent.output))
}
