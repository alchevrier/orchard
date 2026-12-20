package com.orchard.backend.agent

import com.orchard.backend.ledger.sha256Utf8
import kotlinx.serialization.Serializable

@Serializable
data class CodingContextFile(
    val path: String,
    val content: String,
    val contentHash: String = sha256Utf8(content),
    val matchedDeclarations: List<String> = emptyList(),
    val matchedEvidenceSelectorIds: List<String> = emptyList(),
)

@Serializable
data class CodingRepositoryContext(
    val files: List<CodingContextFile>,
    val omittedFileCount: Int,
)

@Serializable
data class CodingAssignment(
    val question: String,
    val objective: String,
    val definitionHash: String,
    val edits: List<AssignedEdit>,
    val constraints: List<String>,
    val invariants: List<String>,
    val nonGoals: List<String>,
    val escalationConditions: List<String>,
    val obligations: List<CodingObligation>,
    val runtimeConstraints: List<CodingObligation>,
)

@Serializable
data class AssignedEdit(
    val path: String,
    val allowedActions: List<String>,
    val scope: String,
    val expectedBehavior: List<String>,
    val verificationCriteria: List<String>,
    val evidencePaths: List<String>,
)

@Serializable
data class CodingObligation(val subject: String, val prediction: String, val support: String, val refutation: String)

@Serializable
data class CodingReport(
    val projectPurpose: String?,
    val audience: String?,
    val readOnlyPaths: List<String>,
    val citations: List<CodingCitation>,
    val environment: Map<String, String>,
    val failedCheck: String?,
    val compileCapabilities: String?,
    val prerequisites: List<PrerequisiteReport>,
)

@Serializable
data class CodingCitation(val path: String, val symbol: String?, val observation: String, val contentHash: String)

@Serializable
data class PrerequisiteReport(
    val capability: String,
    val condition: String,
    val scope: String,
    val purpose: String?,
    val lossIfOmitted: String?,
    val observations: List<String>,
)

const val BOUNDED_TOOL_CREATE_FILE = "CREATE_FILE"
const val BOUNDED_TOOL_DELETE_FILE = "DELETE_FILE"
const val BOUNDED_TOOL_REPLACE_LITERAL = "REPLACE_LITERAL"
const val BOUNDED_TOOL_REWRITE_FILE = "REWRITE_FILE"

@Serializable
data class BoundedCodingToolOperation(
    val action: String,
    val path: String,
    val content: String? = null,
    val expectedLiteral: String? = null,
    val replacement: String? = null,
    val expectedCount: Int? = null,
)

@Serializable
data class BoundedCodingToolBatch(
    val summary: String,
    val expectedRevision: String,
    val operations: List<BoundedCodingToolOperation>,
)
