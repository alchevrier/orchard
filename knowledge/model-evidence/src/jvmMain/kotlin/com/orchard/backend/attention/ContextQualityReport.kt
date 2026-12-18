package com.orchard.backend.attention

import com.orchard.backend.ledger.sha256Utf8
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Serializable
enum class ContextQualityStatus { PASS, FAIL, UNKNOWN, NOT_ATTEMPTED }

@Serializable
data class ContextTransformation(
    val stage: String,
    val sourceBytes: Int,
    val sourcePaths: List<String>,
    val fits: Boolean,
    val adequate: Boolean,
    val diagnostic: String? = null,
)

@Serializable
data class ContextEvidenceReport(
    val reference: String,
    val path: String,
    val sourceHash: String,
    val excerptHash: String,
    val excerptBytes: Int,
    val originalLineRanges: List<String>,
    val role: String,
    val inclusionReason: String,
    val supportedScopes: List<String>,
    val required: Boolean,
    val declarationHashes: Set<String>,
)

@Serializable
data class ContextQualityReport(
    val formatVersion: Int = 1,
    val policy: String = "attention-context-quality-v1",
    val stage: String,
    val repositoryRevision: String,
    val frameHash: String,
    val validity: ContextQualityStatus,
    val relevance: ContextQualityStatus,
    val adequacy: ContextQualityStatus,
    val capacity: ContextQualityStatus,
    val downstream: ContextQualityStatus = ContextQualityStatus.NOT_ATTEMPTED,
    val accounting: com.orchard.backend.vector.ModelTokenAccounting?,
    val inputAllowanceTokens: Int,
    val evidence: List<ContextEvidenceReport>,
    val missingPaths: List<String>,
    val deferredPaths: List<String>,
    val unresolvedScopeIds: List<String>,
    val diagnostics: List<String>,
    val transformations: List<ContextTransformation>,
    val references: CanonicalAttentionProjection?,
)

@Serializable
data class CanonicalAttentionProjection(
    val formatVersion: Int = 1,
    val frame: JsonObject,
    val sources: Map<String, JsonObject>,
    val authorities: Map<String, JsonObject>,
    val hashes: Map<String, String>,
)

fun contextQualityReportHash(report: ContextQualityReport): String = sha256Utf8(Json.encodeToString(report))
