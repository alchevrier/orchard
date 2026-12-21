package com.orchard.backend.vector

import kotlinx.serialization.Serializable
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class RepositoryAnalysisOutputDomain(
    val sourcePaths: Set<String>,
    val evidenceHashes: Map<String, String>,
) {
    val evidencePaths: Set<String> get() = evidenceHashes.keys

    init {
        require(evidencePaths.containsAll(sourcePaths)) { "Analysis source choices must be supplied evidence" }
    }
}

@Serializable
enum class GenesisOutputMode { NATIVE_SCHEMA, JSON_OBJECT, NATIVE_SCHEMA_FINAL, JSON_OBJECT_FINAL }

internal val GenesisOutputMode.usesFinalChannel: Boolean
    get() = this == GenesisOutputMode.NATIVE_SCHEMA_FINAL || this == GenesisOutputMode.JSON_OBJECT_FINAL

data class GenesisProposalOutputDomain(
    val phase: String,
    val assessmentOnly: Boolean,
    val evidenceHashes: Map<String, String>,
    val allowedGreenfieldToolchains: Set<String> = emptySet(),
    val outputMode: GenesisOutputMode = GenesisOutputMode.NATIVE_SCHEMA_FINAL,
)

internal const val MAX_GREENFIELD_BUILD_FILES = 12

enum class ModelOutputContract {
    JSON_OBJECT,
    GENESIS_PROPOSAL,
    GREENFIELD_BUILD,
    GREENFIELD_FILE_PLAN,
    REPOSITORY_ANALYSIS_CANDIDATE,
    BOUNDED_CODING_TOOL_BATCH,
    GREENFIELD_CODING_TOOL_BATCH,
    BOUNDED_LITERAL_REPLACEMENTS;

    val versionedId: String
        get() = when (this) {
            JSON_OBJECT -> ModelResponseFormat.JSON.versionedId
            GENESIS_PROPOSAL -> "genesis-proposal-v2"
            GREENFIELD_BUILD -> "greenfield-build-files-v1"
            GREENFIELD_FILE_PLAN -> "greenfield-file-plan-v5"
            REPOSITORY_ANALYSIS_CANDIDATE -> "repository-analysis-candidate-v4"
            BOUNDED_CODING_TOOL_BATCH, GREENFIELD_CODING_TOOL_BATCH -> "bounded-coding-tool-batch-v1"
            BOUNDED_LITERAL_REPLACEMENTS -> "bounded-literal-replacements-v1"
        }

    val arrayLimits: Map<String, Int>
        get() = when (this) {
            REPOSITORY_ANALYSIS_CANDIDATE -> mapOf("evidence" to 3, "reuse" to 2, "preservedInvariants" to 2, "nonGoals" to 2, "sourcePaths" to 12)
            GREENFIELD_BUILD -> mapOf("files" to MAX_GREENFIELD_BUILD_FILES)
            GREENFIELD_FILE_PLAN -> mapOf("files" to com.orchard.backend.workspace.MAX_GREENFIELD_FILES,
                "compilePackages" to com.orchard.backend.workspace.MAX_COMPILE_PACKAGES,
                "alternatives" to com.orchard.backend.workspace.MAX_COMPILE_PACKAGES,
                "justifications" to com.orchard.backend.workspace.MAX_COMPILE_PACKAGES, "parameters" to 6)
            BOUNDED_CODING_TOOL_BATCH, GREENFIELD_CODING_TOOL_BATCH, BOUNDED_LITERAL_REPLACEMENTS -> mapOf("operations" to 12)
            JSON_OBJECT, GENESIS_PROPOSAL -> emptyMap()
        }

    internal val instructionPrefix: String
        get() = "Output contract $versionedId. Maximum array lengths: ${arrayLimits.entries.joinToString { "${it.key}=${it.value}" }}. "

    val instruction: String
        get() = instructionPrefix + when (this) {
            GENESIS_PROPOSAL -> "Return one JSON object matching requiredSubmissionShape and requiredOutputExample in the authoritative envelope. Every repository evidence item requires path, contentHash and observation. Copy source hashes from supplied evidence; phase and authority checks still apply."
            BOUNDED_LITERAL_REPLACEMENTS -> "Every operation must use REPLACE_LITERAL. Admitted ownership and action limits still apply."
            else -> "Admitted ownership and action limits still apply."
        }

    fun diagnostic(output: JsonObject): String? {
        for ((field, limit) in arrayLimits) {
            val values = output[field] as? JsonArray ?: continue
            if (values.size > limit) return "$versionedId: $field has ${values.size} items; at most $limit are allowed."
        }
        if (this == REPOSITORY_ANALYSIS_CANDIDATE && (output["unresolvedQuestions"] as? JsonArray).orEmpty().any {
                it.jsonPrimitive.content.isBlank()
            }) return "$versionedId: unresolvedQuestions contains a blank question; supply a concrete question or an empty array."
        if (this == BOUNDED_LITERAL_REPLACEMENTS && (output["operations"] as? JsonArray).orEmpty().any {
                (it as? JsonObject)?.get("action")?.jsonPrimitive?.content != "REPLACE_LITERAL"
            }) return "$versionedId requires REPLACE_LITERAL operations."
        return null
    }
}

internal fun pinnedEvidenceArraySchema(schema: JsonObject, evidenceHashes: Map<String, String>): JsonObject {
    if (evidenceHashes.isEmpty()) return JsonObject(schema + ("maxItems" to JsonPrimitive(0)))
    val citation = schema.getValue("items").jsonObject
    val fields = citation.getValue("properties").jsonObject
    val choices = evidenceHashes.toSortedMap().map { (path, hash) ->
        JsonObject(citation + ("properties" to JsonObject(fields + mapOf(
            "path" to JsonObject(fields.getValue("path").jsonObject + ("enum" to JsonArray(listOf(JsonPrimitive(path))))),
            "contentHash" to JsonObject(fields.getValue("contentHash").jsonObject + ("enum" to JsonArray(listOf(JsonPrimitive(hash))))),
        ))))
    }
    return JsonObject(schema + ("items" to JsonObject(mapOf("oneOf" to JsonArray(choices)))))
}

@OptIn(ExperimentalSerializationApi::class)
internal fun serializedOutputSchema(descriptor: SerialDescriptor, arrayLimits: Map<String, Int> = emptyMap()): JsonObject = buildJsonObject {
    val type = when (descriptor.kind) {
        PrimitiveKind.STRING, SerialKind.ENUM -> "string"
        PrimitiveKind.INT -> "integer"
        StructureKind.CLASS -> "object"
        StructureKind.LIST -> "array"
        else -> error("Unsupported output contract descriptor: ${descriptor.serialName}")
    }
    put("type", if (descriptor.isNullable) JsonArray(listOf(JsonPrimitive(type), JsonPrimitive("null"))) else JsonPrimitive(type))
    when (descriptor.kind) {
        SerialKind.ENUM -> put("enum", buildJsonArray {
            for (index in 0 until descriptor.elementsCount) add(JsonPrimitive(descriptor.getElementName(index)))
            if (descriptor.isNullable) add(kotlinx.serialization.json.JsonNull)
        })
        StructureKind.CLASS -> {
            put("additionalProperties", false)
            put("required", buildJsonArray {
                for (index in 0 until descriptor.elementsCount) {
                    if (!descriptor.isElementOptional(index)) add(JsonPrimitive(descriptor.getElementName(index)))
                }
            })
            put("properties", buildJsonObject {
                for (index in 0 until descriptor.elementsCount) {
                    val name = descriptor.getElementName(index)
                    val nestedLimits = if ((name == "files" && "compilePackages" in arrayLimits) ||
                        (name in setOf("candidates", "justifications", "check") && "parameters" in arrayLimits)) arrayLimits else emptyMap()
                    val property = serializedOutputSchema(descriptor.getElementDescriptor(index), nestedLimits)
                    put(name, arrayLimits[name]?.let { JsonObject(property + ("maxItems" to JsonPrimitive(it))) } ?: property)
                }
            })
        }
        StructureKind.LIST -> put("items", serializedOutputSchema(descriptor.getElementDescriptor(0), arrayLimits))
        else -> Unit
    }
}
