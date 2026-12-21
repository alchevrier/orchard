package com.orchard.backend.engineering

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import java.util.concurrent.TimeUnit

internal fun validatedRoot(workspacePath: String): Path {
    val root = Path.of(workspacePath)
    require(root.isAbsolute && Files.isDirectory(root)) { "Coding workspace must be an absolute directory" }
    require(!Files.isSymbolicLink(root)) { "Coding workspace cannot be a symbolic link" }
    return root.toRealPath()
}

internal fun requireGitWorkspace(root: Path) {
    val inside = runWorkspaceCommand(root, listOf("git", "rev-parse", "--is-inside-work-tree"), GIT_COMMAND_TIMEOUT_SECONDS)
    require(inside.exitCode == 0 && inside.output == "true") { "Coding workspace is not a Git worktree" }
}

internal fun validatedRelative(root: Path, rawPath: String, mustExist: Boolean): Path {
    require(rawPath.isNotBlank() && rawPath.length <= MAX_PATH_LENGTH) { "Coding path is invalid" }
    val relative = Path.of(rawPath)
    require(!relative.isAbsolute && relative.none { it.toString() == ".." }) { "Coding path must remain relative" }
    val normalized = root.resolve(relative).normalize()
    require(normalized.startsWith(root) && normalized != root) { "Coding path escapes the reserved worktree" }
    require(root.relativize(normalized).firstOrNull()?.toString() !in FORBIDDEN_ROOTS) {
        "Coding path targets reserved metadata"
    }
    var current = normalized.parent
    while (current != null && current.startsWith(root) && current != root) {
        require(!Files.isSymbolicLink(current)) { "Coding path traverses a symbolic link" }
        current = current.parent
    }
    if (mustExist) require(Files.exists(normalized)) { "Coding path does not exist" }
    return normalized
}

internal fun runWorkspaceCommand(root: Path, arguments: List<String>, timeoutSeconds: Long): ProcessResult {
    val builder = ProcessBuilder(arguments)
        .directory(root.toFile())
        .redirectErrorStream(true)
    val inherited = System.getenv()
    builder.environment().clear()
    SAFE_ENVIRONMENT.forEach { name -> inherited[name]?.let { builder.environment()[name] = it } }
    builder.environment()["CI"] = "true"
    builder.environment()["GIT_TERMINAL_PROMPT"] = "0"
    val process = builder.start()
    val output = ByteArrayOutputStream(MAX_COMMAND_OUTPUT_BYTES)
    var truncated = false
    val outputReader = Thread({
        process.inputStream.use { input ->
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                val remaining = MAX_COMMAND_OUTPUT_BYTES - output.size()
                if (remaining > 0) output.write(buffer, 0, minOf(count, remaining))
                if (count > remaining) truncated = true
            }
        }
    }, "orchard-command-output").apply {
        isDaemon = true
        start()
    }
    val completed = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
    val suffix = if (completed) "" else "Command timed out after $timeoutSeconds seconds."
    if (!completed) {
        process.descendants().sorted(Comparator.reverseOrder()).forEach { it.destroyForcibly() }
        process.destroyForcibly()
        process.waitFor(5, TimeUnit.SECONDS)
    }
    outputReader.join(5_000)
    if (outputReader.isAlive) {
        process.inputStream.close()
        outputReader.join(1_000)
    }
    check(!outputReader.isAlive) { "Verification output capture did not terminate" }
    return ProcessResult(if (completed) process.exitValue() else 124, boundedOutput(output.toByteArray(), truncated, suffix))
}

private fun boundedOutput(bytes: ByteArray, truncated: Boolean, suffix: String): String {
    return buildString {
        append(bytes.toString(Charsets.UTF_8).trim())
        if (truncated) append("\n[output truncated]")
        if (suffix.isNotBlank()) append("\n").append(suffix)
    }.trim()
}

internal data class ProcessResult(val exitCode: Int, val output: String)

internal const val MAX_PATH_LENGTH = 512
private const val MAX_COMMAND_OUTPUT_BYTES = 256 * 1024
internal const val GIT_COMMAND_TIMEOUT_SECONDS = 30L
internal val GIT_HASH = Regex("[0-9a-fA-F]{40,64}")
private val FORBIDDEN_ROOTS = setOf(".git", ".orchard")
private val SAFE_ENVIRONMENT = setOf(
    "PATH", "HOME", "JAVA_HOME", "GRADLE_USER_HOME", "MAVEN_OPTS", "CARGO_HOME", "RUSTUP_HOME", "NPM_CONFIG_CACHE"
)
