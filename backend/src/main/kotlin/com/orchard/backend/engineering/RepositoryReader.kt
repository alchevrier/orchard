package com.orchard.backend.engineering

import com.orchard.backend.agent.CodingContextFile
import com.orchard.backend.agent.CodingRepositoryContext
import com.orchard.backend.agent.isRepositoryExecutablePath
import com.orchard.backend.ledger.sha256Utf8
import com.orchard.backend.workspace.REPOSITORY_EVIDENCE_MATCH_ALL
import com.orchard.backend.workspace.RepositoryEvidenceSelector
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtScriptInitializer
import org.jetbrains.kotlin.psi.KtTypeAlias

interface RepositoryReader {
    fun pinnedFileIdentities(workspacePath: String, revision: String, paths: Set<String>): Map<String, String> = emptyMap()

    fun collectContext(workspacePath: String, query: String): CodingRepositoryContext
    fun collectAnalysisContext(workspacePath: String, query: String): CodingRepositoryContext = collectContext(workspacePath, query)
    fun collectAnalysisContext(
        workspacePath: String,
        query: String,
        selectors: List<RepositoryEvidenceSelector>,
    ): CodingRepositoryContext = collectAnalysisContext(workspacePath, query)
    fun collectGenesisContext(workspacePath: String, query: String): CodingRepositoryContext = collectContext(workspacePath, query)
    fun collectPlanContext(
        workspacePath: String,
        repositoryRevision: String,
        paths: List<String>,
        query: String,
    ): CodingRepositoryContext = collectIntelligenceContext(workspacePath, repositoryRevision, paths)
    fun collectPlanContext(
        workspacePath: String,
        repositoryRevision: String,
        paths: List<String>,
        query: String,
        maxSerializedBytes: Int,
    ): CodingRepositoryContext = collectPlanContext(workspacePath, repositoryRevision, paths, query)
    fun collectIntelligenceContext(workspacePath: String, repositoryRevision: String, paths: List<String>): CodingRepositoryContext =
        collectAnalysisContext(workspacePath, paths.joinToString(" "))
    fun currentRevision(workspacePath: String): String? = null
    fun treeMatches(workspacePath: String, firstRevision: String, secondRevision: String): Boolean = false
    fun revisionCompatible(
        workspacePath: String,
        baseRevision: String,
        currentRevision: String,
        relevantPaths: List<String>,
    ): Boolean = false
}

/** A name and Git executable bit identify a review lead, never a command or proof of capability. */
internal fun RepositoryReader.pinnedProcedureSources(
    workspacePath: String, revision: String, kind: String, anchors: List<String>,
): List<String> {
    val name = kind.lowercase()
    if (!isRepositoryExecutablePath(name) || '/' in name) return emptyList()
    val paths = linkedSetOf<String>()
    for (anchor in anchors) {
        var directory = anchor.substringBeforeLast('/', "")
        while (directory.isNotEmpty()) {
            val path = "$directory/$name"
            if (path.length <= MAX_PATH_LENGTH && isRepositoryExecutablePath(path)) paths += path
            directory = directory.substringBeforeLast('/', "")
        }
    }
    paths += name
    val entries = pinnedFileIdentities(workspacePath, revision, paths)
    return paths.asSequence().mapNotNull { path ->
        val identity = entries[path]?.takeIf { it.startsWith("100755 blob ") } ?: return@mapNotNull null
        "git:$path#${identity.substringAfterLast(' ')}"
    }.take(3).toList()
}

class LocalRepositoryReader : RepositoryReader {
    private val contextLocks = ConcurrentHashMap<String, Any>()

    override fun collectContext(workspacePath: String, query: String): CodingRepositoryContext =
        collectContext(workspacePath, query, MAX_CONTEXT_FILES, MAX_CONTEXT_BYTES, MAX_CONTEXT_FILE_BYTES)

    override fun collectAnalysisContext(workspacePath: String, query: String): CodingRepositoryContext =
        collectContext(workspacePath, query, MAX_ANALYSIS_CONTEXT_FILES, MAX_ANALYSIS_CONTEXT_BYTES, MAX_ANALYSIS_CONTEXT_FILE_BYTES)

    override fun collectAnalysisContext(
        workspacePath: String,
        query: String,
        selectors: List<RepositoryEvidenceSelector>,
    ): CodingRepositoryContext = collectContext(
        workspacePath,
        query,
        MAX_ANALYSIS_CONTEXT_FILES,
        MAX_ANALYSIS_CONTEXT_BYTES,
        MAX_ANALYSIS_CONTEXT_FILE_BYTES,
        selectors = selectors,
    )

    override fun collectGenesisContext(workspacePath: String, query: String): CodingRepositoryContext {
        val isOverview: (String) -> Boolean = {
            it.lowercase() in setOf("readme", "readme.md", "readme.markdown", "readme.rst", "readme.txt")
        }
        val overview = collectContext(
            workspacePath, "", 1, MAX_GENESIS_CONTEXT_BYTES / 2, MAX_GENESIS_CONTEXT_BYTES / 2,
            includePath = isOverview,
        )
        val overviewBytes = overview.files.sumOf { file ->
            file.content.encodeToByteArray().size + file.matchedDeclarations.sumOf { it.encodeToByteArray().size }
        }
        val implementation = collectContext(
            workspacePath,
            query,
            MAX_GENESIS_CONTEXT_FILES - overview.files.size,
            MAX_GENESIS_CONTEXT_BYTES - overviewBytes,
            MAX_GENESIS_CONTEXT_BYTES - overviewBytes,
            includePath = { !isOverview(it) && isGenesisImplementationPath(it) },
        )
        return CodingRepositoryContext(
            overview.files + implementation.files,
            overview.omittedFileCount + implementation.omittedFileCount,
        )
    }

    override fun collectPlanContext(
        workspacePath: String,
        repositoryRevision: String,
        paths: List<String>,
        query: String,
    ): CodingRepositoryContext = collectPlanContext(
        workspacePath,
        repositoryRevision,
        paths,
        query,
        MAX_CONTEXT_BYTES,
    )

    override fun collectPlanContext(
        workspacePath: String,
        repositoryRevision: String,
        paths: List<String>,
        query: String,
        maxSerializedBytes: Int,
    ): CodingRepositoryContext {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        require(repositoryRevision.matches(GIT_HASH)) { "Repository plan revision is invalid" }
        val distinctPaths = paths.distinct()
        require(distinctPaths.isNotEmpty() && distinctPaths.size <= MAX_CONTEXT_FILES) {
            "Repository plan path count is invalid"
        }
        require(maxSerializedBytes > 0) { "Repository plan context budget is invalid" }
        val queryTokens = contextTokens(query)
        val sources = distinctPaths.mapNotNull { relative ->
            runCatching { validatedRelative(root, relative, mustExist = false) }.getOrNull() ?: return@mapNotNull null
            val bytes = runCatching {
                readGitBlob(root, repositoryRevision, relative, MAX_CONTEXT_SOURCE_BYTES)
            }.getOrNull() ?: return@mapNotNull null
            if (bytes.any { it == 0.toByte() }) return@mapNotNull null
            relative to bytes.toString(Charsets.UTF_8)
        }
        if (sources.size != distinctPaths.size) {
            return CodingRepositoryContext(emptyList(), distinctPaths.size - sources.size)
        }
        fun context(totalContentBytes: Int): CodingRepositoryContext {
            val budgets = planContextFileBudgets(
                sources.map { (_, source) -> minOf(source.encodeToByteArray().size, MAX_CONTEXT_FILE_BYTES) },
                totalContentBytes,
                MIN_PLAN_CONTEXT_FILE_BYTES,
            )
            return CodingRepositoryContext(
            files = sources.mapIndexed { index, (relative, source) ->
                val kotlinSource = relative.endsWith(".kt") || relative.endsWith(".kts")
                val focused = if (kotlinSource) {
                    kotlinContextExcerpt(source, queryTokens, budgets[index], relative.endsWith(".kts"))
                } else focusedContextExcerpt(source, queryTokens, budgets[index])
                val content = if (!kotlinSource && (focused.encodeToByteArray().size < MIN_PLAN_CONTEXT_FILE_BYTES ||
                    source.lineSequence().any { line ->
                        contextTokens(line).any(SOURCE_OWNER_DECLARATION_TOKENS::contains)
                    } && !focused.lineSequence().any { line ->
                        contextTokens(line).any(SOURCE_OWNER_DECLARATION_TOKENS::contains)
                    }) && source.encodeToByteArray().size >= MIN_PLAN_CONTEXT_FILE_BYTES
                ) {
                    source.encodeToByteArray().copyOf(minOf(budgets[index], source.encodeToByteArray().size)).decodeToString()
                } else {
                    focused
                }
                CodingContextFile(
                    path = relative,
                    content = content,
                    contentHash = sha256Utf8(source),
                    matchedDeclarations = matchedSourceDeclarations(content, queryTokens),
                )
            },
            omittedFileCount = 0,
        )
        }
        var totalContentBytes = minOf(MAX_CONTEXT_FILE_BYTES * distinctPaths.size, maxSerializedBytes)
        require(totalContentBytes >= MIN_PLAN_CONTEXT_FILE_BYTES * distinctPaths.size) {
            "Repository plan context budget is too small"
        }
        var selected = context(totalContentBytes)
        var serializedBytes = CONTEXT_JSON.encodeToString(selected).encodeToByteArray().size
        while (serializedBytes > maxSerializedBytes && totalContentBytes > MIN_PLAN_CONTEXT_FILE_BYTES * distinctPaths.size) {
            totalContentBytes = maxOf(
                MIN_PLAN_CONTEXT_FILE_BYTES * distinctPaths.size,
                minOf(totalContentBytes - 1, totalContentBytes * maxSerializedBytes / serializedBytes),
            )
            selected = context(totalContentBytes)
            serializedBytes = CONTEXT_JSON.encodeToString(selected).encodeToByteArray().size
        }
        require(selected.files.all { it.content.isNotEmpty() || it.contentHash == sha256Utf8("") }) {
            "SOURCE_EVIDENCE_INADEQUATE: complete declarations cannot fit the source excerpt allowance."
        }
        val adequacyDiagnostic = repositoryContextAdequacyDiagnostic(selected)
        require(adequacyDiagnostic == null) { requireNotNull(adequacyDiagnostic) }
        require(serializedBytes <= maxSerializedBytes) {
            "SOURCE_CONTEXT_BYTE_LIMIT: serialized source exceeds the byte guard."
        }
        return selected
    }

    override fun collectIntelligenceContext(
        workspacePath: String,
        repositoryRevision: String,
        paths: List<String>,
    ): CodingRepositoryContext {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        require(repositoryRevision.matches(GIT_HASH)) { "Repository intelligence revision is invalid" }
        val selected = mutableListOf<CodingContextFile>()
        var bytesUsed = 0
        paths.distinct().forEach { relative ->
            runCatching { validatedRelative(root, relative, mustExist = false) }.getOrNull() ?: return@forEach
            val bytes = runCatching { readGitBlob(root, repositoryRevision, relative, MAX_CONTEXT_SOURCE_BYTES) }
                .getOrNull() ?: return@forEach
            if (bytes.any { it == 0.toByte() }) return@forEach
            if (selected.size < MAX_ANALYSIS_CONTEXT_FILES && bytesUsed + bytes.size <= MAX_ANALYSIS_CONTEXT_BYTES) {
                val content = bytes.toString(Charsets.UTF_8)
                selected += CodingContextFile(relative, content)
                bytesUsed += bytes.size
            }
        }
        return CodingRepositoryContext(selected, (paths.distinct().size - selected.size).coerceAtLeast(0))
    }

    private fun readGitBlob(root: Path, revision: String, relative: String, maxBytes: Long): ByteArray? {
        val outputPath = Files.createTempFile("orchard-intelligence-context-", ".blob")
        val errorPath = Files.createTempFile("orchard-intelligence-context-", ".log")
        try {
            val process = ProcessBuilder("git", "-C", root.toString(), "show", "$revision:$relative")
                .redirectOutput(outputPath.toFile())
                .redirectError(errorPath.toFile())
                .start()
            if (!process.waitFor(CONTEXT_COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IllegalStateException("Git repository context read timed out")
            }
            require(process.exitValue() == 0) {
                "Git repository context read failed: ${Files.readString(errorPath).take(512)}"
            }
            if (Files.size(outputPath) > maxBytes) return null
            return Files.readAllBytes(outputPath)
        } finally {
            Files.deleteIfExists(outputPath)
            Files.deleteIfExists(errorPath)
        }
    }

    override fun pinnedFileIdentities(workspacePath: String, revision: String, paths: Set<String>): Map<String, String> {
        require(revision.matches(GIT_HASH) && paths.size in 1..MAX_ANALYSIS_CONTEXT_FILES) {
            "Invalid protected file revision or scope."
        }
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        paths.forEach { validatedRelative(root, it, mustExist = false) }
        val result = runWorkspaceCommand(root, listOf("git", "--no-replace-objects", "--literal-pathspecs", "ls-tree", "-z",
            revision, "--") + paths.sorted(), CONTEXT_COMMAND_TIMEOUT_SECONDS)
        check(result.exitCode == 0) { "Cannot read protected Git entries at $revision." }
        if (result.output.isEmpty()) return emptyMap()
        check(result.output.endsWith('\u0000')) { "Incomplete protected Git entries at $revision." }
        val entries = linkedMapOf<String, String>()
        for (entry in result.output.dropLast(1).split('\u0000')) {
            val path = entry.substringAfter('\t')
            val identity = entry.substringBefore('\t')
            check(path in paths && path !in entries) { "Ambiguous protected Git entry at $revision." }
            if (identity.matches(Regex("100(644|755) blob [0-9a-f]{40}"))) entries[path] = identity
        }
        return entries
    }

    override fun currentRevision(workspacePath: String): String? {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        return runWorkspaceCommand(root, listOf("git", "rev-parse", "--verify", "HEAD"), GIT_COMMAND_TIMEOUT_SECONDS)
            .takeIf { it.exitCode == 0 && it.output.matches(GIT_HASH) }
            ?.output
    }

    override fun treeMatches(workspacePath: String, firstRevision: String, secondRevision: String): Boolean {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        require(firstRevision.matches(GIT_HASH) && secondRevision.matches(GIT_HASH)) {
            "Tree comparison revisions are invalid"
        }
        return runWorkspaceCommand(root, listOf("git", "diff", "--quiet", firstRevision, secondRevision, "--"), GIT_COMMAND_TIMEOUT_SECONDS)
            .exitCode == 0
    }

    override fun revisionCompatible(
        workspacePath: String,
        baseRevision: String,
        currentRevision: String,
        relevantPaths: List<String>,
    ): Boolean {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        require(baseRevision.matches(GIT_HASH) && currentRevision.matches(GIT_HASH)) {
            "Revision compatibility hashes are invalid"
        }
        if (relevantPaths.isEmpty()) return false
        val mergeBase = runWorkspaceCommand(root, listOf("git", "merge-base", baseRevision, currentRevision), GIT_COMMAND_TIMEOUT_SECONDS)
        if (mergeBase.exitCode != 0) return false
        val merge = runWorkspaceCommand(root, listOf("git", "merge-tree", "--write-tree", baseRevision, currentRevision), GIT_COMMAND_TIMEOUT_SECONDS)
        if (merge.exitCode != 0) return false
        val arguments = mutableListOf("git", "diff", "--quiet", baseRevision, currentRevision, "--")
        arguments += relevantPaths.distinct()
        return runWorkspaceCommand(root, arguments, GIT_COMMAND_TIMEOUT_SECONDS).exitCode == 0
    }

    private fun collectContext(
        workspacePath: String,
        query: String,
        maxFiles: Int,
        maxBytes: Int,
        maxFileBytes: Int,
        includePath: (String) -> Boolean = { true },
        selectors: List<RepositoryEvidenceSelector> = emptyList(),
    ): CodingRepositoryContext = synchronized(contextLocks.computeIfAbsent(workspacePath) { Any() }) {
        collectContextUncached(workspacePath, query, maxFiles, maxBytes, maxFileBytes, includePath, selectors)
    }

    private fun collectContextUncached(
        workspacePath: String,
        query: String,
        maxFiles: Int,
        maxBytes: Int,
        maxFileBytes: Int,
        includePath: (String) -> Boolean = { true },
        selectors: List<RepositoryEvidenceSelector> = emptyList(),
    ): CodingRepositoryContext {
        val root = validatedRoot(workspacePath)
        requireGitWorkspace(root)
        val tracked = runWorkspaceCommand(root, listOf("git", "ls-files"), CONTEXT_COMMAND_TIMEOUT_SECONDS).output
            .lineSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .filter(includePath)
            .mapNotNull { relative -> runCatching { validatedRelative(root, relative, mustExist = true) }.getOrNull() }
            .filter { Files.isRegularFile(it) && !Files.isSymbolicLink(it) }
            .toList()
        val queryTokens = contextTokens(query)
        val affineOwnerNames = tracked.asSequence()
            .map { root.relativize(it).toString().replace('\\', '/') }
            .filter(::isTestSourcePath)
            .map { it.substringAfterLast('/').substringBeforeLast('.').removeSuffix("Test").lowercase() }
            .filter(String::isNotBlank)
            .toSet()
        val selectorMatchers = selectors.associateWith { selector ->
            selector.pathGlobs.map { FileSystems.getDefault().getPathMatcher("glob:$it") }
        }
        val ranked = tracked.mapNotNull { path ->
            val size = runCatching { Files.size(path) }.getOrNull() ?: return@mapNotNull null
            if (size > MAX_CONTEXT_SOURCE_BYTES) return@mapNotNull null
            val bytes = runCatching { Files.readAllBytes(path) }.getOrNull() ?: return@mapNotNull null
            if (bytes.any { it == 0.toByte() }) return@mapNotNull null
            val source = bytes.toString(Charsets.UTF_8)
            val relative = root.relativize(path).toString().replace('\\', '/')
            val content = if (relative.endsWith(".kt") || relative.endsWith(".kts")) {
                kotlinContextExcerpt(source, queryTokens, maxFileBytes, relative.endsWith(".kts"))
            } else focusedContextExcerpt(source, queryTokens, maxFileBytes)
            val selectorIds = selectorMatchers.mapNotNull { (selector, matchers) ->
                selector.selectorId.takeIf {
                    matchers.any { it.matches(Path.of(relative)) } && selectorMatchesSource(selector, source)
                }
            }
            val lowerPath = relative.lowercase()
            val sourceTokens = contextTokens(source)
            val score = queryTokens.sumOf { token ->
                (if (lowerPath.contains(token)) 20 else 0) + (if (token in sourceTokens) 1 else 0)
            } + foundationScore(relative) + ownershipScore(relative, queryTokens, selectorIds, affineOwnerNames)
            RankedContextFile(
                score,
                relative,
                CodingContextFile(
                    relative,
                    content,
                    sha256Utf8(source),
                    matchedSourceDeclarations(source, queryTokens),
                    selectorIds,
                ),
            )
        }.sortedWith(compareByDescending<RankedContextFile> { it.score }.thenBy { it.path })

        var bytesUsed = 0
        val selected = mutableListOf<CodingContextFile>()
        val mandatory = ranked.filter { it.file.matchedEvidenceSelectorIds.isNotEmpty() }
        (mandatory + ranked.filter { it.file.matchedEvidenceSelectorIds.isEmpty() }).forEach { rankedFile ->
            val bytes = rankedFile.file.content.encodeToByteArray().size +
                rankedFile.file.matchedDeclarations.sumOf { it.encodeToByteArray().size }
            if (selected.size < maxFiles && bytesUsed + bytes <= maxBytes) {
                selected += rankedFile.file
                bytesUsed += bytes
            }
        }
        val context = CodingRepositoryContext(selected, (tracked.size - selected.size).coerceAtLeast(0))
        val adequacyDiagnostic = repositoryContextAdequacyDiagnostic(context)
        require(adequacyDiagnostic == null) { requireNotNull(adequacyDiagnostic) }
        return context
    }

    private fun isGenesisImplementationPath(path: String): Boolean = path
        .replace('\\', '/')
        .split('/')
        .map(String::lowercase)
        .none { segment ->
            segment == "docs" || segment == "doc" || segment == "examples" || segment == "example" ||
                segment == "samples" || segment == "sample" || segment.contains("sandbox") ||
                segment.contains("benchmark") || segment == "test" || segment.endsWith("test") ||
                segment == "tests" || segment.endsWith("tests")
        }

    private fun foundationScore(path: String): Int {
        if (path in DOCUMENTATION_INDEX_FILES) return 20
        val name = path.substringAfterLast('/')
        return if (name in FOUNDATION_FILES || path.startsWith("docs/")) 10 else 0
    }

    private fun ownershipScore(
        path: String,
        queryTokens: Set<String>,
        selectorIds: List<String>,
        affineOwnerNames: Set<String>,
    ): Int {
        val selectedOwner = selectorIds.isNotEmpty()
        val normalizedPath = path.lowercase()
        val testOwner = isTestSourcePath(path) &&
            queryTokens.any { it !in GENERIC_TEST_TOKENS && normalizedPath.contains(it) }
        val affineProductionOwner = !isTestSourcePath(path) &&
            path.substringAfterLast('/').substringBeforeLast('.').lowercase() in affineOwnerNames
        return (if (selectedOwner) OWNERSHIP_SCORE_BONUS else 0) +
            (if (testOwner) OWNERSHIP_SCORE_BONUS else 0) +
            (if (affineProductionOwner) OWNERSHIP_SCORE_BONUS else 0)
    }

    private fun selectorMatchesSource(selector: RepositoryEvidenceSelector, source: String): Boolean = when {
        selector.contentLiterals.isEmpty() -> true
        selector.contentMatch == REPOSITORY_EVIDENCE_MATCH_ALL -> selector.contentLiterals.all(source::contains)
        else -> selector.contentLiterals.any(source::contains)
    }

    private fun isTestSourcePath(path: String): Boolean {
        val normalized = path.replace('\\', '/').lowercase()
        return "/test/" in normalized || normalized.substringAfterLast('/').contains("test.")
    }

    private data class RankedContextFile(
        val score: Int,
        val path: String,
        val file: CodingContextFile,
    )

    private companion object {
        const val OWNERSHIP_SCORE_BONUS = 10_000
        const val MAX_CONTEXT_FILES = 32
        const val MAX_CONTEXT_FILE_BYTES = 64 * 1024
        const val MAX_CONTEXT_SOURCE_BYTES = 1024 * 1024L
        const val MAX_CONTEXT_BYTES = 256 * 1024
        const val MIN_PLAN_CONTEXT_FILE_BYTES = 128
        const val MAX_ANALYSIS_CONTEXT_FILES = 96
        const val MAX_ANALYSIS_CONTEXT_BYTES = 768 * 1024
        const val MAX_ANALYSIS_CONTEXT_FILE_BYTES = 12 * 1024
        const val MAX_GENESIS_CONTEXT_FILES = 6
        const val MAX_GENESIS_CONTEXT_BYTES = 4 * 1024
        val GENERIC_TEST_TOKENS = setOf("test", "tests", "regression")
        const val CONTEXT_COMMAND_TIMEOUT_SECONDS = 10L
        val FOUNDATION_FILES = setOf(
            "README.md", "ROADMAP.md", "build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle",
            "pom.xml", "Cargo.toml", "meson.build", "CMakeLists.txt", "package.json", "AGENTS.md"
        )
        val DOCUMENTATION_INDEX_FILES = setOf(
            "docs/README.md", "docs/user-guide/README.md", "docs/developer/README.md"
        )
        val CONTEXT_JSON = Json { encodeDefaults = true }
    }
}

internal fun focusedContextExcerpt(content: String, queryTokens: Set<String>, maxBytes: Int): String {
    require(maxBytes > 0)
    if (content.encodeToByteArray().size <= maxBytes) return content
    val contentTokens = contextTokens(content)
    val boundedQueryTokens = queryTokens.asSequence()
        .sortedWith(compareBy<String> { it.lowercase() !in contentTokens }.thenBy(String::lowercase))
        .take(MAX_LEXICAL_SUMMARY_TOKENS)
        .toSet()
    val lexicalSummary = lexicalMatchSummary(content, boundedQueryTokens, maxBytes / 4)
    val excerptBudget = maxBytes - lexicalSummary.encodeToByteArray().size
    if (excerptBudget <= 0) return lexicalSummary
    val lines = content.split('\n')
    val matches = lines.indices.mapNotNull { index ->
        val lineTokens = contextTokens(lines[index])
        val normalizedLine = lines[index].lowercase()
        val matchedTokens = boundedQueryTokens.filterTo(mutableSetOf()) { token ->
            token in lineTokens || token.lowercase() in normalizedLine
        }
        matchedTokens.size.takeIf { it > 0 }?.let { tokenScore ->
            val declaration = lineTokens.any(SOURCE_DECLARATION_TOKENS::contains)
            ExcerptMatch(
                index,
                tokenScore + if (declaration) DECLARATION_MATCH_BONUS else 0,
                matchedTokens,
                declaration,
            )
        }
    }
    val declarationMatches = matches.filter(ExcerptMatch::declaration)
    val declarationTokenFrequency = declarationMatches
        .flatMap(ExcerptMatch::matchedTokens)
        .groupingBy(String::lowercase)
        .eachCount()
    val reservedDeclarations = declarationMatches.sortedWith(
        compareBy<ExcerptMatch> { match ->
            match.matchedTokens.minOfOrNull { token -> declarationTokenFrequency.getValue(token.lowercase()) } ?: Int.MAX_VALUE
        }.thenByDescending { it.score }.thenBy { it.index }
    ).distinctBy(ExcerptMatch::index)
    val tokenReservedDeclarations = declarationTokenFrequency.keys
        .sortedWith(compareBy<String> { declarationTokenFrequency.getValue(it) }.thenBy(String::lowercase))
        .mapNotNull { token ->
            declarationMatches.filter { token in it.matchedTokens }
                .maxWithOrNull(compareBy<ExcerptMatch> { it.score }.thenByDescending { it.index })
        }
        .distinctBy(ExcerptMatch::index)
    val rankedMatches = (tokenReservedDeclarations + reservedDeclarations + matches.sortedWith(
        compareByDescending<ExcerptMatch> { it.score }.thenBy { it.index }
    )).distinctBy(ExcerptMatch::index)
        .take(MAX_EXCERPT_WINDOWS)
    var selectedBytes = 0
    val windows = rankedMatches.map { match ->
        val contextLines = if (match.declaration) 0 else EXCERPT_CONTEXT_LINES
        (match.index - contextLines).coerceAtLeast(0)..(match.index + contextLines).coerceAtMost(lines.lastIndex)
    }.fold(mutableListOf<IntRange>()) { selected, window ->
        if (selected.none { existing -> window.first <= existing.last && existing.first <= window.last }) {
            val sectionBytes = excerptSection(lines, window).encodeToByteArray().size
            if (selectedBytes + sectionBytes <= excerptBudget) {
                selected += window
                selectedBytes += sectionBytes
            }
        }
        selected
    }
    val excerpt = StringBuilder(lexicalSummary)
    windows.sortedBy { it.first }.forEach { window -> excerpt.append(excerptSection(lines, window)) }
    return excerpt.toString().takeIf { it.length > lexicalSummary.length } ?: buildString {
        append(lexicalSummary)
        var bytes = 0
        for (line in lines) {
            val lineBytes = line.encodeToByteArray().size + 1
            if (bytes + lineBytes > excerptBudget) break
            append(line).append('\n')
            bytes += lineBytes
        }
    }
}

internal fun repositoryContextAdequacyDiagnostic(context: CodingRepositoryContext): String? {
    for (file in context.files) {
        if (sha256Utf8(file.content) == file.contentHash) continue
        if (file.content.isBlank()) return "SOURCE_EVIDENCE_EMPTY: ${file.path}."
        if (file.path.endsWith(".kt") || file.path.endsWith(".kts")) {
            if (!hasCompleteKotlinEvidence(file.content, file.path.endsWith(".kts"))) {
                return "SOURCE_EVIDENCE_INADEQUATE: ${file.path} contains no complete Kotlin declaration or script statement; headers and partial bodies cannot establish behavior."
            }
        } else if (file.path.substringAfterLast('.') in setOf("java", "js", "jsx", "ts", "tsx", "py", "rs", "go", "c", "cpp", "h")) {
            return "SOURCE_EVIDENCE_UNSUPPORTED: ${file.path} requires complete source or a supported declaration parser."
        }
    }
    return null
}

internal fun contextFileExcerpt(file: CodingContextFile, queryTokens: Set<String>, maxBytes: Int): String =
    if (file.path.endsWith(".kt") || file.path.endsWith(".kts")) {
        kotlinContextExcerpt(file.content, queryTokens, maxBytes, file.path.endsWith(".kts"), sha256Utf8(file.content) != file.contentHash)
    } else focusedContextExcerpt(file.content, queryTokens, maxBytes)

internal fun kotlinContextExcerpt(content: String, queryTokens: Set<String>, maxBytes: Int, script: Boolean = false, existingExcerpt: Boolean = false): String {
    require(maxBytes > 0)
    if (content.encodeToByteArray().size <= maxBytes) return content
    return synchronized(kotlinContextLock) {
        val file = kotlinContextFactory.createFile(if (script) "Context.kts" else "Context.kt", content)
        val declarations = PsiTreeUtil.collectElementsOfType(file, KtDeclaration::class.java)
            .filter { declaration ->
                completeKotlinEvidence(declaration) || declaration is KtClassOrObject && declaration.body == null &&
                    declaration !is org.jetbrains.kotlin.psi.KtEnumEntry &&
                    PsiTreeUtil.findChildOfType(declaration, PsiErrorElement::class.java) == null
            }
            .sortedWith(compareBy<KtDeclaration> { it !is KtClassOrObject || it.body != null }.thenByDescending { declaration ->
                val text = declaration.text.lowercase()
                queryTokens.count { it.lowercase() in text }
            }.thenBy { it.textRange.startOffset })
        val selected = mutableListOf<IntRange>()
        var selectedBytes = 0
        for (declaration in declarations) {
            val range = kotlinDeclarationSourceStart(declaration, existingExcerpt) until declaration.textRange.endOffset
            if (selected.any { range.first <= it.last && it.first <= range.last }) continue
            val section = kotlinEvidenceSection(content, range, existingExcerpt)
            val bytes = section.encodeToByteArray().size
            if (selectedBytes + bytes <= maxBytes) {
                selected += range
                selectedBytes += bytes
            }
        }
        selected.sortedBy { it.first }.joinToString("") { kotlinEvidenceSection(content, it, existingExcerpt) }
    }
}

private fun kotlinDeclarationSourceStart(declaration: KtDeclaration, existingExcerpt: Boolean): Int {
    val marker = if (existingExcerpt && declaration.firstChild is PsiComment) {
        KOTLIN_SOURCE_LINE_MARKER.matchAt(declaration.text, 0)
    } else null
    return declaration.textRange.startOffset + (marker?.value?.length ?: 0)
}

private fun kotlinEvidenceSection(content: String, range: IntRange, existingExcerpt: Boolean): String {
    val localLine = content.take(range.first).count { it == '\n' } + 1
    val origin = if (existingExcerpt) KOTLIN_SOURCE_LINE_MARKER.findAll(content.take(range.first)).lastOrNull() else null
    val firstLine = if (origin == null) localLine else {
        origin.groupValues[1].toInt() + localLine - content.take(origin.range.last + 1).count { it == '\n' } - 1
    }
    val lastLine = firstLine + content.substring(range).count { it == '\n' }
    return "// Orchard source lines $firstLine-$lastLine\n${content.substring(range)}\n"
}

private fun hasCompleteKotlinEvidence(content: String, script: Boolean): Boolean = synchronized(kotlinContextLock) {
    val file = kotlinContextFactory.createFile(if (script) "Context.kts" else "Context.kt", content)
    PsiTreeUtil.collectElementsOfType(file, KtDeclaration::class.java).any(::completeKotlinEvidence)
}

@Serializable
@SerialName("com.orchard.backend.agent.KotlinScriptLineError")
data class KotlinScriptLineError(val line: Int, val column: Int, val sourceLine: String, val message: String)

internal fun kotlinScriptSyntaxError(content: String): KotlinScriptLineError? = synchronized(kotlinContextLock) {
    val normalized = content.replace("\r\n", "\n").replace('\r', '\n')
    val file = kotlinContextFactory.createFile("Build.gradle.kts", normalized)
    val error = PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java) ?: return@synchronized null
    val offset = error.textOffset
    val start = normalized.lastIndexOf('\n', offset - 1) + 1
    val end = normalized.indexOf('\n', offset).takeIf { it >= 0 } ?: normalized.length
    KotlinScriptLineError(
        line = normalized.take(start).count { it == '\n' } + 1,
        column = offset - start + 1,
        sourceLine = normalized.substring(start, end),
        message = error.errorDescription,
    )
}

internal fun repositoryEvidenceAnchors(context: CodingRepositoryContext, requiredPaths: Set<String>): Map<String, Set<String>> =
    context.files.filter { it.path in requiredPaths && (it.path.endsWith(".kt") || it.path.endsWith(".kts")) }.associate { source ->
        source.path to synchronized(kotlinContextLock) {
            val parsed = kotlinContextFactory.createFile(if (source.path.endsWith(".kts")) "Context.kts" else "Context.kt", source.content)
            val existingExcerpt = sha256Utf8(source.content) != source.contentHash
            PsiTreeUtil.collectElementsOfType(parsed, KtDeclaration::class.java)
                .filter { completeKotlinEvidence(it) && (it !is KtClassOrObject || PsiTreeUtil.collectElementsOfType(it, KtNamedFunction::class.java).isEmpty()) }
                .mapTo(hashSetOf()) { declaration ->
                    sha256Utf8(source.content.substring(kotlinDeclarationSourceStart(declaration, existingExcerpt), declaration.textRange.endOffset))
                }
        }
    }

internal fun repositoryEvidenceRetentionDiagnostic(anchors: Map<String, Set<String>>, candidate: CodingRepositoryContext): String? {
    val retained = repositoryEvidenceAnchors(candidate, anchors.keys)
    val lost = anchors.filter { (path, required) -> !retained[path].orEmpty().containsAll(required) }
    return if (lost.isEmpty()) null else "SOURCE_EVIDENCE_RELATIONSHIP_LOST: complete declaration evidence removed from ${lost.keys.sorted().joinToString()}."
}

private fun completeKotlinEvidence(declaration: KtDeclaration): Boolean {
    if (declaration is org.jetbrains.kotlin.psi.KtEnumEntry) return false
    if (PsiTreeUtil.findChildOfType(declaration, PsiErrorElement::class.java) != null) return false
    return when (declaration) {
        is KtNamedFunction -> declaration.bodyExpression != null
        is KtProperty -> declaration.initializer != null || declaration.accessors.any { it.bodyExpression != null }
        is KtClassOrObject -> declaration.body != null || declaration is org.jetbrains.kotlin.psi.KtClass && declaration.primaryConstructor != null
        is KtScriptInitializer -> true
        is KtTypeAlias -> true
        else -> false
    }
}

private val kotlinContextLock = Any()
private val KOTLIN_SOURCE_LINE_MARKER = Regex("(?m)^// Orchard source lines (\\d+)-\\d+\\n")
private val kotlinContextFactory by lazy {
    val environment = KotlinCoreEnvironment.createForProduction(
        Disposer.newDisposable("orchard-context-parser"),
        CompilerConfiguration(),
        EnvironmentConfigFiles.JVM_CONFIG_FILES,
    )
    KtPsiFactory(environment.project, false)
}

internal fun planContextFileBudgets(sourceBytes: List<Int>, totalBytes: Int, minimumBytes: Int): List<Int> {
    require(sourceBytes.isNotEmpty() && minimumBytes > 0 && totalBytes >= minimumBytes * sourceBytes.size)
    val budgets = MutableList(sourceBytes.size) { minimumBytes }
    var remaining = totalBytes - minimumBytes * sourceBytes.size
    val unresolved = sourceBytes.indices.sortedBy(sourceBytes::get).toMutableList()
    while (unresolved.isNotEmpty()) {
        val index = unresolved.first()
        val desired = (sourceBytes[index] - minimumBytes).coerceAtLeast(0)
        if (desired > remaining) break
        budgets[index] += desired
        remaining -= desired
        unresolved.removeAt(0)
    }
    if (remaining > 0 && unresolved.isNotEmpty()) {
        unresolved.forEachIndexed { position, index ->
            val allocation = minOf(
                sourceBytes[index] - budgets[index],
                remaining / (unresolved.size - position),
            )
            budgets[index] += allocation
            remaining -= allocation
        }
    }
    return budgets
}

private fun lexicalMatchSummary(content: String, queryTokens: Set<String>, maxBytes: Int): String {
    if (maxBytes <= 0 || queryTokens.isEmpty()) return ""
    val summaryTokens = queryTokens.asSequence().sorted().take(MAX_LEXICAL_SUMMARY_TOKENS).toSet()
    val counts = summaryTokens.associateWith { 0 }.toMutableMap()
    var tokenStart = -1
    content.forEachIndexed { index, character ->
        if (character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9' || character == '_') {
            if (tokenStart < 0) tokenStart = index
        } else if (tokenStart >= 0) {
            val token = content.substring(tokenStart, index).lowercase()
            counts[token]?.let { counts[token] = it + 1 }
            tokenStart = -1
        }
    }
    if (tokenStart >= 0) {
        val token = content.substring(tokenStart).lowercase()
        counts[token]?.let { counts[token] = it + 1 }
    }
    val entries = summaryTokens.asSequence()
        .map { token -> token to counts.getValue(token) }
        .sortedWith(compareBy<Pair<String, Int>> { it.second == 0 }.thenBy { it.first })
        .map { (token, count) -> "$token=$count" }
        .toList()
    val summary = StringBuilder("[Orchard lexical query counts: ")
    for ((index, entry) in entries.withIndex()) {
        val separator = if (index == 0) "" else ", "
        val addition = "$separator$entry"
        if ((summary.length + addition.length + 2) > maxBytes) break
        summary.append(addition)
    }
    if (summary.length == "[Orchard lexical query counts: ".length) return ""
    return summary.append("]\n").toString()
}

internal fun matchedSourceDeclarations(content: String, queryTokens: Set<String>): List<String> {
    val matches = content.lineSequence().mapIndexedNotNull { index, line ->
        val lower = line.lowercase()
        val lineTokens = contextTokens(lower)
        if (lineTokens.none(SOURCE_DECLARATION_TOKENS::contains)) return@mapIndexedNotNull null
        val matchedTokens = queryTokens.filterTo(mutableSetOf()) { token ->
            token in lineTokens || token.lowercase() in lower
        }
        matchedTokens.size.takeIf { it > 0 }?.let {
            SourceDeclarationMatch(index, line.trim().take(MAX_DECLARATION_CHARS), matchedTokens)
        }
    }.toList()
    val tokenFrequency = matches.flatMap(SourceDeclarationMatch::matchedTokens)
        .groupingBy(String::lowercase)
        .eachCount()
    val reservedByToken = tokenFrequency.keys
        .sortedWith(compareBy<String> { tokenFrequency.getValue(it) }.thenBy(String::lowercase))
        .mapNotNull { token ->
            matches.filter { token in it.matchedTokens }
                .maxWithOrNull(compareBy<SourceDeclarationMatch> { it.matchedTokens.size }.thenByDescending { it.index })
        }
    val reservedDeclarations = matches.sortedWith(
        compareBy<SourceDeclarationMatch> { match ->
            match.matchedTokens.minOfOrNull { token -> tokenFrequency.getValue(token.lowercase()) } ?: Int.MAX_VALUE
        }.thenByDescending { it.matchedTokens.size }.thenBy { it.index }
    )
    return (reservedByToken + reservedDeclarations + matches.sortedWith(
        compareByDescending<SourceDeclarationMatch> { it.matchedTokens.size }.thenBy { it.index }
    )).distinctBy(SourceDeclarationMatch::index)
        .take(MAX_MATCHED_DECLARATIONS)
        .map(SourceDeclarationMatch::line)
}

private fun excerptSection(lines: List<String>, window: IntRange): String = buildString {
    append("[Orchard excerpt lines ${window.first + 1}-${window.last + 1} of ${lines.size}]\n")
    window.forEach { index -> append(lines[index]).append('\n') }
}

private const val MAX_EXCERPT_WINDOWS = 64
private const val EXCERPT_CONTEXT_LINES = 3
private const val DECLARATION_MATCH_BONUS = 2
private const val MAX_LEXICAL_SUMMARY_TOKENS = 128
private const val MAX_MATCHED_DECLARATIONS = 64
private const val MAX_DECLARATION_CHARS = 512
private val SOURCE_DECLARATION_TOKENS = setOf("class", "interface", "object", "fun", "val", "var", "typealias")
private val SOURCE_OWNER_DECLARATION_TOKENS = setOf("class", "interface", "object", "fun", "typealias")
private data class ExcerptMatch(
    val index: Int,
    val score: Int,
    val matchedTokens: Set<String>,
    val declaration: Boolean,
)
private data class SourceDeclarationMatch(
    val index: Int,
    val line: String,
    val matchedTokens: Set<String>,
)

internal fun contextTokens(value: String): Set<String> {
    val tokens = linkedSetOf<String>()
    var start = -1
    fun add(end: Int) {
        if (start >= 0 && end - start >= 3) {
            tokens += value.substring(start, end).lowercase()
        }
        start = -1
    }
    value.forEachIndexed { index, character ->
        if (character in 'A'..'Z' || character in 'a'..'z' || character in '0'..'9' || character == '_') {
            if (start < 0) start = index
        } else {
            add(index)
        }
    }
    add(value.length)
    return tokens
}
