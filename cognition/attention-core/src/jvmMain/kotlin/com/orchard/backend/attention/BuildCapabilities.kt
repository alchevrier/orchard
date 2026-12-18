package com.orchard.backend.attention

data class ToolIdentity(val name: String, val version: String? = null) {
    init { require(name.isNotBlank() && version?.isBlank() != true) }
}

data class LanguageToolchain(
    val processor: ToolIdentity? = null,
    val platform: String? = null,
    val runtime: ToolIdentity? = null,
    val sourceRoots: Set<String> = emptySet(),
    val sourceSuffixes: Set<String> = emptySet(),
) {
    fun owns(path: String): Boolean =
        sourceRoots.any { it.isNotBlank() && path.startsWith("$it/") } &&
            sourceSuffixes.any { it.isNotBlank() && path.endsWith(it) } &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." }
}

data class BuildTarget(
    val id: String,
    val buildTool: ToolIdentity?,
    val languages: Map<String, LanguageToolchain>,
) {
    init { require(id.isNotBlank() && languages.keys.none { it.isBlank() }) }

    // Changes to a sibling language must not invalidate an independent observation.
    fun forLanguage(language: String): CapabilityTarget? =
        languages[language]?.let { CapabilityTarget(id, buildTool, language, it) }
}

data class CapabilityTarget internal constructor(
    val id: String,
    val buildTool: ToolIdentity?,
    val language: String,
    val toolchain: LanguageToolchain,
)

/** A versioned reader of existing evidence, not permission to execute a command. */
interface CapabilityAdapter {
    val target: CapabilityTarget
    val operation: String
    val scope: String
    val method: String
    val environment: Map<String, String>
    fun observe(question: CapabilityQuestion<Boolean>): CapabilityObservation<Boolean>?
}

data class CapabilityAssessment internal constructor(
    val decision: CapabilityDecision,
    val observation: CapabilityObservation<Boolean>? = null,
    val diagnostic: String? = null,
)

class BuildCapabilities(
    val target: BuildTarget,
    private val adapters: List<CapabilityAdapter>,
) {
    fun dependency(path: String, name: String): CapabilityAssessment =
        assessSource(path, DEPENDENCY_AVAILABLE, name)

    fun assessSource(path: String, operation: String, subject: String): CapabilityAssessment {
        val language = target.languages.entries.singleOrNull { it.value.owns(path) }?.key
            ?: return CapabilityAssessment(CapabilityDecision.UNRESOLVED,
                diagnostic = "No unique source language for $operation at $path on ${target.id}.")
        return assess(path, language, operation, "main", subject)
    }

    fun assess(
        claimId: String, language: String, operation: String, scope: String, subject: String,
    ): CapabilityAssessment {
        fun unresolved(reason: String) = CapabilityAssessment(CapabilityDecision.UNRESOLVED,
            diagnostic = "$reason: $operation for $subject on ${target.id} ($language, $scope).")
        val selected = target.forLanguage(language) ?: return unresolved("Unverified language")
        val matches = adapters.filter { it.target == selected && it.operation == operation && it.scope == scope }
        if (matches.isEmpty()) return unresolved("No applicable adapter")
        val adapter = matches.singleOrNull() ?: return unresolved("Ambiguous adapters")
        val question = CapabilityQuestion(claimId, operation, scope, true, selected, subject)
        val probe = ProbeProposal(question, adapter.method, adapter.environment)
        if (!probe.complete) return unresolved("Incomplete probe")
        val observation = adapter.observe(question)
        if (observation == null || observation.probe != probe || observation.source.isBlank())
            return unresolved("Missing or inapplicable evidence")
        val decision = probe.evaluate(observation)
        if (decision == CapabilityDecision.UNRESOLVED)
            return unresolved("Inconclusive evidence").copy(observation = observation)
        return CapabilityAssessment(decision, observation)
    }
}

const val DEPENDENCY_AVAILABLE = "dependency-available"
const val INVOCATION_SUPPORTED = "invocation-supported"
const val INVOCATION_WITHOUT_PROVIDER = "invocation-without-provider"
