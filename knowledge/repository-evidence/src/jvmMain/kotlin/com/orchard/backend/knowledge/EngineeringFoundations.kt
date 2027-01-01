package com.orchard.backend.knowledge

/** General engineering knowledge for interpreting requirements, not project facts or mandatory practices. */
fun engineeringFoundations(): Map<String, String> = mapOf(
    "Persistence" to "State outlives an operation or process. Which changes must survive which interruptions?",
    "Filesystem" to "Paths, ownership, replacement and deletion affect stored files. What may be read or changed, and where?",
    "Trust boundaries" to "Assets can cross users, processes or devices. Who controls each input, and whose privileges apply to its effects?",
    "Authentication" to "Identity claims need evidence when access depends on identity. What establishes and ends trust in the caller?",
    "Permissions" to "Grant only necessary operations on each resource. Which OS, runtime or service enforces access, including after revocation?",
    "Input validation" to "External data is untrusted. What values and sizes are valid, and what must remain unchanged on rejection?",
    "Data protection" to "Stored, transmitted and copied data can have different readers. Who may read or modify each copy?",
    "Secret management" to "Credentials and keys have a lifecycle. If needed, how are they provisioned, confined, rotated and revoked?",
    "Security logging" to "Accountability and confidentiality both matter. Which events need evidence, and what must never be logged?",
    "User management" to "Identity, provisioning, role changes and revocation are distinct. Who manages identities, if needed?",
    "API contracts" to "Callers depend on inputs, outputs, failures and compatibility. What must callers observe on failure or retry?",
    "Data modeling" to "Entities have identity, attributes and relationships. What distinguishes two instances over time?",
    "Data lifecycle" to "Creation, use, retention and disposal can have different rules. When does each rule take effect?",
    "Privacy" to "Data can cross boundaries through normal operations, diagnostics or backups. Which flows are permitted?",
    "Integrity" to "Invariants constrain valid state changes. What must remain true after an interrupted or conflicting update?",
    "Concurrency" to "Overlapping operations may conflict. What outcome should concurrent participants observe?",
    "Retrieval and ordering" to "Selection, ranking and tie handling are distinct. What determines membership and relative order?",
    "Performance" to "A measurable bound depends on workload, environment and observation point. Under which conditions must it hold?",
    "Compatibility" to "Deployment depends on target environments and available facilities. Which environments must work?",
    "Recovery" to "Failures can leave partial state. What loss or interruption is acceptable and how is service restored?",
    "Verification" to "An observable result needs a starting state, stimulus and success criterion. What observation would refute it?",
)

private val fileInput = Regex("""^(?:import|read|load|open)\b[^.;!?]*\bfiles?\b""", RegexOption.IGNORE_CASE)
private val fileOutput = Regex("""^(?:save|write|export)\b[^.;!?]*\bfiles?\b""", RegexOption.IGNORE_CASE)
private val fileScope = Regex(
    """\b(?:read-only|(?:operator|user)-selected|selected by (?:the )?(?:operator|user))\b""", RegexOption.IGNORE_CASE,
)
private val restartBoundary = Regex("""\b(?:after|on)\s+(?:reopen(?:ing)?|restart(?:ing)?)\b""", RegexOption.IGNORE_CASE)
private val diagnosticSurface = Regex("""\b(?:diagnostic(?:\s+logs?)?|crash\s+reports?)\b""", RegexOption.IGNORE_CASE)
private const val DIAGNOSTIC_DESTINATION = """(?:diagnostic\s+logs?|diagnostics|crash\s+reports?)"""
private val diagnosticExclusion = Regex(
    """^keep\s+[^.;!?]+?\s+out of\s+(?:the\s+)?$DIAGNOSTIC_DESTINATION\b""", RegexOption.IGNORE_CASE,
)
private val diagnosticContentRestriction = Regex(
    """^(?:the\s+)?$DIAGNOSTIC_DESTINATION\s+(?:must|shall)\s+not\s+(?:contain|include|record|expose|store)\s+\S""",
    RegexOption.IGNORE_CASE,
)
private val nondisclosure = Regex("""^(?:never|do not|must not)\s+(?:expose|disclose|share|publish|reveal)\b""", RegexOption.IGNORE_CASE)
private val prohibition = Regex("""^(?:never|do not|must not)\b""", RegexOption.IGNORE_CASE)
private val unchangedStateAssertion = Regex(
    """^(?!.*\b(?:if|when|unless|until|before|while)\b)[\p{L}\p{N}][\p{L}\p{N} '\u2019_-]*\s+(?:must|shall)\s+(?:be|remain|stay)\s+unchanged[.!]?$""",
    RegexOption.IGNORE_CASE,
)

fun isRestartAcceptanceObservation(source: String): Boolean =
    restartBoundary.find(source)?.range?.first == 0 &&
        unchangedStateAssertion.matches(source.substringAfter(',', "").trimStart())

data class RequirementEngineeringCheck(val concern: String, val basis: String, val question: String)

fun requirementEngineeringChecks(source: String): List<RequirementEngineeringCheck> = buildList {
    val readsFile = fileInput.containsMatchIn(source)
    val writesFile = fileOutput.containsMatchIn(source)
    if (readsFile) add(RequirementEngineeringCheck("Input validation", "The source specifies a file input.",
        "How will we verify safe handling of invalid input files?"))
    if (writesFile) add(RequirementEngineeringCheck("Integrity", "The source specifies a file write.",
        "How will we verify what remains on disk if writing the file fails or is interrupted?"))
    if ((readsFile || writesFile) && fileScope.containsMatchIn(source)) add(RequirementEngineeringCheck(
        "Permissions", "The source limits file selection or access.",
        "How will we verify the operation stays within the stated file access scope?",
    ))
    if (restartBoundary.containsMatchIn(source) && !prohibition.containsMatchIn(source)) add(RequirementEngineeringCheck(
        "Persistence", "The source describes behavior across a restart or reopen.",
        "How will we verify the stated behavior across that boundary?",
    ))
    if ((prohibition.containsMatchIn(source) && diagnosticSurface.containsMatchIn(source)) ||
        diagnosticExclusion.containsMatchIn(source) || diagnosticContentRestriction.containsMatchIn(source)) add(RequirementEngineeringCheck(
        "Security logging", "The source restricts what may appear in diagnostics.",
        "How will we verify that failure diagnostics honor this nondisclosure requirement?",
    )) else if (nondisclosure.containsMatchIn(source)) add(RequirementEngineeringCheck(
        "Privacy", "The source explicitly prohibits disclosure.",
        "How will we verify that the stated disclosure restriction holds?",
    ))
}
