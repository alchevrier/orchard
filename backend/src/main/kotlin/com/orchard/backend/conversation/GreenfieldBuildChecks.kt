package com.orchard.backend.conversation

import com.orchard.backend.engineering.GradleScriptLineIssue
import com.orchard.backend.engineering.gradleApiLinkageFailure
import com.orchard.backend.agent.isUnresolvedFileTreeIsNotEmpty
import com.orchard.backend.engineering.kotlinScriptSyntaxError
import com.orchard.backend.agent.locateGradleScriptErrors
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.CapabilityObservation
import com.orchard.backend.attention.CapabilityQuestion
import com.orchard.backend.attention.GreenfieldBuildAttentionFrame
import com.orchard.backend.attention.ProbeProposal
import com.orchard.backend.attention.activeJavaCompilerMajor
import com.orchard.backend.attention.evaluate
import com.orchard.backend.workspace.stagedPlanHash
import com.orchard.backend.workspace.GreenfieldBuildReceipt
import com.orchard.backend.workspace.GreenfieldBuildBasis
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val BUILD_FEEDBACK_APPROVED = "GREENFIELD_BUILD_FEEDBACK_CONTINUATION"

internal enum class GreenfieldBuildFeedbackKind(val priorAttempts: Int, val approvalType: String) {
    CONTINUATION(MAX_GREENFIELD_BUILD_ATTEMPTS, BUILD_FEEDBACK_APPROVED),
    API_RECOVERY(MAX_GREENFIELD_BUILD_ATTEMPTS + 1, "GREENFIELD_BUILD_API_RECOVERY");

    fun acceptsBasis(basis: GreenfieldBuildBasis): Boolean =
        basis.receipts.size == priorAttempts && (this != API_RECOVERY ||
            (basis.latest?.gradleCompileEvidence != null && basis.receipts.none { it.gradleCompileEvidence?.scriptApiEvidence != null }))
}

enum class GreenfieldBuildHypothesisOutcome { SUPPORTED, REFUTED, UNKNOWN }

private fun CapabilityDecision.toBuildOutcome() = when (this) {
    CapabilityDecision.SUPPORTED -> GreenfieldBuildHypothesisOutcome.SUPPORTED
    CapabilityDecision.CONTRADICTED -> GreenfieldBuildHypothesisOutcome.REFUTED
    CapabilityDecision.UNRESOLVED -> GreenfieldBuildHypothesisOutcome.UNKNOWN
}

@Serializable
sealed class GreenfieldBuildHypothesisObservation {
    abstract val frameHash: String
    abstract val outcome: GreenfieldBuildHypothesisOutcome

    internal val hash: String get() = stagedPlanHash(Json.encodeToString<GreenfieldBuildHypothesisObservation>(this))
    internal abstract fun summary(): String

    @Serializable
    @SerialName("activeCompiler")
    data class ActiveCompiler(
        override val frameHash: String,
        val requestedCompilerMajor: Int,
        val observedCompilerMajor: Int?,
        override val outcome: GreenfieldBuildHypothesisOutcome,
    ) : GreenfieldBuildHypothesisObservation() {
        override fun summary(): String =
            "Active JDK $requestedCompilerMajor compiler hypothesis: $outcome. " +
                (observedCompilerMajor?.let { "Orchard's JVM provides a Java $it compiler." }
                    ?: "Orchard's JVM does not expose a system Java compiler.") +
                " Other JDK installations and Gradle's selected toolchain were not checked."
    }

    @Serializable
    @SerialName("gradleLinkage")
    data class GradleLinkage(
        override val frameHash: String,
        val receiptHash: String,
        val gradleVersion: String,
        val task: String,
        val missingApi: String,
    ) : GreenfieldBuildHypothesisObservation() {
        override val outcome: GreenfieldBuildHypothesisOutcome get() = GreenfieldBuildHypothesisOutcome.UNKNOWN
        override fun summary(): String =
            "Gradle $gradleVersion task $task reported a missing API: $missingApi. " +
                "The calling plugin is unknown. Source: receipt:$receiptHash."
    }

    @Serializable
    @SerialName("gradlePluginCompatibility")
    data class GradlePluginCompatibility(
        override val frameHash: String,
        val pluginId: String,
        val pluginVersion: String,
        val gradleVersion: String,
        val approvedJdkMajor: Int,
        override val outcome: GreenfieldBuildHypothesisOutcome,
        val diagnostic: String,
        val source: String? = null,
        val publicResearch: SpringBootBuildResearch? = null,
    ) : GreenfieldBuildHypothesisObservation() {
        override fun summary(): String =
            "$pluginId $pluginVersion compatibility with Gradle $gradleVersion and approved JDK $approvedJdkMajor: " +
                "$outcome. $diagnostic" + source?.let { " Source: $it" }.orEmpty() +
                publicResearch?.let { research ->
                    " Public research: ${research.diagnostic}" +
                        research.sources.joinToString("") { " Source: ${it.url} (SHA-256 ${it.contentHash})." }
                }.orEmpty()
    }
}

internal fun testGreenfieldBuildHypothesis(
    frame: GreenfieldBuildAttentionFrame,
    request: GreenfieldBuildResponse.Hypothesis,
): GreenfieldBuildHypothesisObservation {
    require(request.check in frame.activeBuild.hypothesisChecks && request.validationError() == null)
    return when (request) {
        is GreenfieldBuildResponse.TestHypothesis -> {
            val probe = ProbeProposal(
                CapabilityQuestion(frame.activeBuild.claimId, "compiler-major", "orchard-jvm", request.activeCompilerMajor),
                "system-java-compiler-v1", mapOf("runtime" to Runtime.version().toString()),
            )
            val observed = activeJavaCompilerMajor()
            val evidence = CapabilityObservation(probe, "ToolProvider.getSystemJavaCompiler", observed)
            GreenfieldBuildHypothesisObservation.ActiveCompiler(
                frame.hash, request.activeCompilerMajor, observed, probe.evaluate(evidence).toBuildOutcome(),
            )
        }
        is GreenfieldBuildResponse.CheckGradlePluginCompatibility -> checkGradlePluginCompatibility(frame, request)
    }
}

internal fun GreenfieldBuildAttentionFrame.gradleLinkage(): GreenfieldBuildHypothesisObservation.GradleLinkage? {
    val failure = activeBuild.failedEvidence ?: return null
    val gradle = failure.gradleCompileEvidence ?: return null
    val (task, method) = gradleApiLinkageFailure(failure.diagnostic) ?: return null
    return GreenfieldBuildHypothesisObservation.GradleLinkage(hash, failure.receiptHash, gradle.gradleVersion, task, method)
}

private fun checkGradlePluginCompatibility(
    frame: GreenfieldBuildAttentionFrame,
    request: GreenfieldBuildResponse.CheckGradlePluginCompatibility,
): GreenfieldBuildHypothesisObservation.GradlePluginCompatibility {
    val build = frame.activeBuild
    val failure = requireNotNull(build.failedEvidence)
    val gradleVersion = requireNotNull(failure.gradleCompileEvidence).gradleVersion
    val approvedJdk = requireNotNull(build.javaPrerequisite).approvedLtsMajor
    val linkage = frame.gradleLinkage()
    return GreenfieldBuildHypothesisObservation.GradlePluginCompatibility(
        frame.hash, request.pluginId, request.pluginVersion, gradleVersion, approvedJdk,
        GreenfieldBuildHypothesisOutcome.UNKNOWN,
        linkage?.summary() ?: "The failed build does not establish compatibility of the requested plugin release.",
        "receipt:${failure.receiptHash}",
    )
}

internal fun GradleScriptLineIssue.replaceLine(files: List<GreenfieldBuildFile>, replacement: String): List<GreenfieldBuildFile> = files.map { file ->
    if (file.path != path) file else {
        val start = LINE_ENDING.findAll(file.content).take(error.line - 1).lastOrNull()?.range?.endInclusive?.plus(1) ?: 0
        check(file.content.lineSequence().elementAtOrNull(error.line - 1) == error.sourceLine) {
            "The Gradle repair line no longer matches $diagnostic."
        }
        file.copy(content = file.content.replaceRange(start, start + error.sourceLine.length, replacement))
    }
}

internal fun gradleDraftSyntaxIssue(files: List<GreenfieldBuildFile>): GradleScriptLineIssue? =
    files.firstNotNullOfOrNull { file ->
        if (!file.path.endsWith(".gradle.kts")) null
        else kotlinScriptSyntaxError(file.content)?.let { GradleScriptLineIssue(file.path, it) }
    }

private val LINE_ENDING = Regex("\\r\\n|\\r|\\n")

@Serializable
data class GradleFeedbackWindow(val path: String, val firstLine: Int, val lines: List<String>, val diagnostics: List<String>) {
    internal fun apply(files: List<GreenfieldBuildFile>, edits: List<GreenfieldBuildFile>): List<GreenfieldBuildFile>? {
        val edit = edits.singleOrNull()?.takeIf { it.path == path } ?: return null
        val replacement = edit.content.lines()
        if (replacement.size != lines.size || replacement == lines) return null
        val file = files.singleOrNull { it.path == path } ?: return null
        if (file.content.lineSequence().drop(firstLine - 1).take(lines.size).toList() != lines) return null
        val boundaries = LINE_ENDING.findAll(file.content).take(firstLine - 1 + lines.size - 1).toList()
        val start = boundaries.getOrNull(firstLine - 2)?.range?.endInclusive?.plus(1) ?: 0
        val separators = boundaries.drop(firstLine - 1).map { it.value }
        val end = start + lines.sumOf { it.length } + separators.sumOf { it.length }
        val output = buildString {
            replacement.forEachIndexed { index, text ->
                if (index > 0) append(separators[index - 1])
                append(text)
            }
        }
        return files.map { if (it.path == path) it.copy(content = it.content.replaceRange(start, end, output)) else it }
    }
}

internal fun gradleFeedbackWindow(
    receipt: GreenfieldBuildReceipt, workspacePath: String, editedFiles: List<GreenfieldBuildFile>,
    requireMissingFileTreeApi: Boolean = false,
): GradleFeedbackWindow? {
    val issues = locateGradleScriptErrors(receipt.diagnostic, workspacePath, editedFiles.associate { it.path to it.content }) ?: return null
    if (requireMissingFileTreeApi && issues.none { it.isUnresolvedFileTreeIsNotEmpty() }) return null
    val path = issues.map { it.path }.distinct().singleOrNull() ?: return null
    val lines = issues.map { it.error.line }.distinct().sorted()
    if (lines.size !in 1..3 || lines.last() - lines.first() + 1 != lines.size) return null
    return GradleFeedbackWindow(path, lines.first(), lines.map { line -> issues.first { it.error.line == line }.error.sourceLine },
        issues.map { it.diagnostic }.distinct())
}

internal fun greenfieldFeedbackHash(
    frame: GreenfieldBuildAttentionFrame, kind: GreenfieldBuildFeedbackKind = GreenfieldBuildFeedbackKind.CONTINUATION,
): String = stagedPlanHash(when (kind) {
    GreenfieldBuildFeedbackKind.CONTINUATION -> "greenfield-build-feedback-v1:${frame.hash}"
    GreenfieldBuildFeedbackKind.API_RECOVERY -> "greenfield-build-api-recovery-v1:${frame.hash}"
})
