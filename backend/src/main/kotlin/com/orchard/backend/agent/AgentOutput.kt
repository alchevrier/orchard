package com.orchard.backend.agent

import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.ModelResponseFormat
import com.orchard.backend.vector.ModelOutputContract
import com.orchard.backend.vector.serializedOutputSchema
import com.orchard.backend.vector.pinnedEvidenceArraySchema
import com.orchard.backend.vector.GenesisProposalOutputDomain
import com.orchard.backend.vector.GenesisOutputMode
import com.orchard.backend.vector.usesFinalChannel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal suspend fun ModelProvider.executeGenesisProposal(
    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, outputDomain: GenesisProposalOutputDomain,
) = executeStructured(prompt, maxOutputTokens, contextWindowTokens, ModelResponseFormat(
    ModelOutputContract.GENESIS_PROPOSAL.versionedId,
    when (outputDomain.outputMode) {
        GenesisOutputMode.JSON_OBJECT, GenesisOutputMode.JSON_OBJECT_FINAL -> null
        GenesisOutputMode.NATIVE_SCHEMA, GenesisOutputMode.NATIVE_SCHEMA_FINAL -> genesisSchemaFor(outputDomain)
    },
    allowPlainRetry = false, finalChannel = outputDomain.outputMode.usesFinalChannel, lowReasoning = true,
))

internal suspend fun ModelProvider.executeApiDiscovery(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int) =
    executeStructured(prompt, maxOutputTokens, contextWindowTokens, ModelResponseFormat(
        ModelResponseFormat.JSON.versionedId, apiDiscoverySchema(), allowPlainRetry = false,
    ))

internal suspend fun ModelProvider.executeGreenfieldFilePlan(
    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, compilePackages: List<String>? = null,
) = executeStructured(prompt, maxOutputTokens, contextWindowTokens, ModelResponseFormat(
    ModelOutputContract.GREENFIELD_FILE_PLAN.versionedId, filePlanSchema(compilePackages),
    allowPlainRetry = false, finalChannel = true, lowReasoning = true,
))

internal suspend fun ModelProvider.executeCodingPatch(
    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, contract: ModelOutputContract = ModelOutputContract.JSON_OBJECT,
) = executeStructured(prompt, maxOutputTokens, contextWindowTokens, when (contract) {
    ModelOutputContract.JSON_OBJECT -> ModelResponseFormat.JSON
    ModelOutputContract.BOUNDED_CODING_TOOL_BATCH, ModelOutputContract.BOUNDED_LITERAL_REPLACEMENTS ->
        ModelResponseFormat(contract.versionedId, codingSchema(contract), allowPlainRetry = true)
    else -> error("Unsupported coding contract: $contract")
})

internal suspend fun ModelProvider.executeGreenfieldCodingPatch(
    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, requiredPaths: Set<String>,
) = executeStructured(prompt, maxOutputTokens, contextWindowTokens, ModelResponseFormat(
    ModelOutputContract.GREENFIELD_CODING_TOOL_BATCH.versionedId,
    codingSchema(ModelOutputContract.GREENFIELD_CODING_TOOL_BATCH, requiredPaths),
    allowPlainRetry = false, finalChannel = true, lowReasoning = true,
))

private fun apiDiscoverySchema() = serializedOutputSchema(
    ApiDiscovery.serializer().descriptor, mapOf("candidates" to 3, "parameters" to 6),
)

private fun filePlanSchema(packages: List<String>?): JsonObject {
    val schema = serializedOutputSchema(GreenfieldFilePlanOutput.serializer().descriptor, ModelOutputContract.GREENFIELD_FILE_PLAN.arrayLimits)
    if (packages == null) return schema
    val properties = schema.getValue("properties").jsonObject
    val files = properties.getValue("files").jsonObject
    val item = files.getValue("items").jsonObject
    val fields = item.getValue("properties").jsonObject
    val available = fields.getValue("compilePackages").jsonObject
    val constrained = if (packages.isEmpty()) JsonObject(available + ("maxItems" to JsonPrimitive(0))) else {
        val names = available.getValue("items").jsonObject
        JsonObject(available + ("items" to JsonObject(names + ("enum" to JsonArray(packages.map(::JsonPrimitive))))))
    }
    val file = JsonObject(item + ("properties" to JsonObject(fields + ("compilePackages" to constrained))) +
        ("required" to JsonArray(fields.keys.map(::JsonPrimitive))))
    return JsonObject(schema + ("properties" to JsonObject(properties + ("files" to JsonObject(files + ("items" to file))))))
}

private fun genesisSchemaFor(domain: GenesisProposalOutputDomain): JsonObject {
    val schema = serializedOutputSchema(GenesisProposalOutput.serializer().descriptor)
    val properties = schema.getValue("properties").jsonObject.toMutableMap()
    val submission = properties.getValue("submission").jsonObject
    val requiredFields = when {
        domain.assessmentOnly -> emptySet()
        domain.phase == "CLASSIFICATION" -> setOf("classification", "productIntent")
        domain.phase == "EXPERIENCE" -> setOf("experience")
        domain.phase == "ARCHITECTURE" -> setOf("components", "decisions", "firstEpicId")
        domain.phase == "BLUEPRINT" -> setOf("blueprint")
        else -> error("Unsupported Genesis proposal phase: ${domain.phase}")
    }
    val submissionProperties = submission.getValue("properties").jsonObject.mapValues { (field, value) ->
        val property = value.jsonObject
        when {
            field in requiredFields -> JsonObject(property + ("type" to requireNotNull(
                (property.getValue("type") as? JsonArray)?.singleOrNull { it.jsonPrimitive.content != "null" },
            )))
            field in setOf("baseRevision", "baseHash") ||
                (!domain.assessmentOnly && domain.phase == "EXPERIENCE" && field == "productIntent") -> property
            else -> buildJsonObject { put("type", "null") }
        }
    }.toMutableMap()
    if (!domain.assessmentOnly && domain.phase == "CLASSIFICATION") {
        val classification = submissionProperties.getValue("classification").jsonObject
        submissionProperties["classification"] = JsonObject(classification + ("enum" to JsonArray(
            listOf("GREENFIELD_LOCAL", "EXISTING_LOCAL", "ORGANIZATION_GOVERNED").map(::JsonPrimitive),
        )))
        val intent = submissionProperties.getValue("productIntent").jsonObject
        submissionProperties["productIntent"] = JsonObject(intent + ("minLength" to JsonPrimitive(1)))
    }
    if (!domain.assessmentOnly && domain.phase == "BLUEPRINT" && domain.allowedGreenfieldToolchains.isNotEmpty()) {
        val blueprint = submissionProperties.getValue("blueprint").jsonObject
        val fields = blueprint.getValue("properties").jsonObject
        val toolchain = fields.getValue("toolchain").jsonObject
        submissionProperties["blueprint"] = JsonObject(blueprint + ("properties" to JsonObject(fields + (
            "toolchain" to JsonObject(toolchain + ("enum" to JsonArray(domain.allowedGreenfieldToolchains.sorted().map(::JsonPrimitive))))
        ))))
    }
    properties["submission"] = JsonObject(submission + mapOf(
        "properties" to JsonObject(submissionProperties),
        "required" to JsonArray((listOf("baseRevision") + requiredFields).map(::JsonPrimitive)),
    ))
    val claims = properties.getValue("repositoryClaims").jsonObject
    val claim = claims.getValue("items").jsonObject
    val claimProperties = claim.getValue("properties").jsonObject.toMutableMap()
    for (field in listOf("support", "defeaters")) {
        claimProperties[field] = pinnedEvidenceArraySchema(claimProperties.getValue(field).jsonObject, domain.evidenceHashes)
    }
    properties["repositoryClaims"] = JsonObject(claims + ("items" to JsonObject(
        claim + ("properties" to JsonObject(claimProperties)),
    )))
    return JsonObject(schema + ("properties" to JsonObject(properties)))
}

private fun codingSchema(contract: ModelOutputContract, requiredCodingPaths: Set<String>? = null): JsonObject {
    val requiresLiteralReplacements = contract == ModelOutputContract.BOUNDED_LITERAL_REPLACEMENTS
    val maxOperations = contract.arrayLimits.getValue("operations")
    val pinnedPaths = if (contract == ModelOutputContract.GREENFIELD_CODING_TOOL_BATCH) {
        requireNotNull(requiredCodingPaths).also { require(it.size in 1..maxOperations) { "Invalid greenfield coding scope." } }
    } else null
    return buildJsonObject {
        put("type", "object")
        put("additionalProperties", false)
        put("required", buildJsonArray {
            add(JsonPrimitive("summary"))
            add(JsonPrimitive("expectedRevision"))
            add(JsonPrimitive("operations"))
        })
        put("properties", buildJsonObject {
            put("summary", buildJsonObject { put("type", "string") })
            put("expectedRevision", buildJsonObject { put("type", "string") })
            put("operations", buildJsonObject {
                put("type", "array")
                put("minItems", pinnedPaths?.size ?: 1)
                put("maxItems", pinnedPaths?.size ?: maxOperations)
                put("items", buildJsonObject {
                    put("type", "object")
                    put("required", buildJsonArray {
                        add(JsonPrimitive("action"))
                        add(JsonPrimitive("path"))
                        if (requiresLiteralReplacements) {
                            add(JsonPrimitive("expectedLiteral"))
                            add(JsonPrimitive("replacement"))
                            add(JsonPrimitive("expectedCount"))
                        }
                    })
                    put("properties", buildJsonObject {
                        put("action", buildJsonObject {
                            put("type", "string")
                            if (requiresLiteralReplacements) {
                                put("enum", buildJsonArray { add(JsonPrimitive("REPLACE_LITERAL")) })
                            }
                        })
                        put("path", buildJsonObject {
                            put("type", "string")
                            if (pinnedPaths != null) put("enum", JsonArray(pinnedPaths.sorted().map(::JsonPrimitive)))
                        })
                        put("content", buildJsonObject { put("type", buildJsonArray { add(JsonPrimitive("string")); add(JsonPrimitive("null")) }) })
                        put("expectedLiteral", buildJsonObject { put("type", buildJsonArray { add(JsonPrimitive("string")); add(JsonPrimitive("null")) }) })
                        put("replacement", buildJsonObject { put("type", buildJsonArray { add(JsonPrimitive("string")); add(JsonPrimitive("null")) }) })
                        put("expectedCount", buildJsonObject { put("type", buildJsonArray { add(JsonPrimitive("integer")); add(JsonPrimitive("null")) }) })
                    })
                })
            })
        })
    }
}
