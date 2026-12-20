package com.orchard.backend.conversation

import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.ModelResponseFormat
import com.orchard.backend.vector.ModelOutputContract
import com.orchard.backend.vector.serializedOutputSchema
import com.orchard.backend.attention.GreenfieldBuildCheck
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject

internal suspend fun ModelProvider.executeGreenfieldBuild(
    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, allowedPaths: Set<String>, repair: Boolean = false,
    availableChecks: Set<GreenfieldBuildCheck> = emptySet(), requiredCheck: GreenfieldBuildCheck? = null, lineCorrection: Boolean = false,
) = executeStructured(prompt, maxOutputTokens, contextWindowTokens, ModelResponseFormat(
    ModelOutputContract.GREENFIELD_BUILD.versionedId,
    greenfieldBuildSchema(allowedPaths, repair, availableChecks, requiredCheck, lineCorrection),
    allowPlainRetry = false, finalChannel = true, lowReasoning = true,
))

internal fun greenfieldBuildSchema(
    allowedPaths: Set<String>, repair: Boolean, availableChecks: Set<GreenfieldBuildCheck>,
    requiredCheck: GreenfieldBuildCheck?, lineCorrection: Boolean = false,
): JsonObject {
    require(allowedPaths.isNotEmpty())
    if (lineCorrection) return buildJsonObject {
        put("oneOf", JsonArray(listOf(
            requireNotNull(serializedOutputSchema(GreenfieldBuildResponse.SyntaxLine.serializer().descriptor)),
            requireNotNull(serializedOutputSchema(GreenfieldBuildResponse.LineRepairBlocked.serializer().descriptor)),
        )))
    }
    fun hypothesisSchema(check: GreenfieldBuildCheck): JsonObject {
        val descriptor = when (check) {
            GreenfieldBuildCheck.ACTIVE_COMPILER -> GreenfieldBuildHypothesisDraft.serializer().descriptor
            GreenfieldBuildCheck.GRADLE_PLUGIN_COMPATIBILITY -> GreenfieldGradlePluginCompatibilityDraft.serializer().descriptor
        }
        return requireNotNull(serializedOutputSchema(descriptor))
    }
    if (requiredCheck != null) {
        require(requiredCheck in availableChecks)
        return hypothesisSchema(requiredCheck)
    }
    val schema = serializedOutputSchema(GreenfieldBuildDraft.serializer().descriptor, ModelOutputContract.GREENFIELD_BUILD.arrayLimits)
    val files = schema.getValue("properties").jsonObject.getValue("files").jsonObject
    val items = files.getValue("items").jsonObject
    val fields = items.getValue("properties").jsonObject.toMutableMap()
    fields["path"] = JsonObject(fields.getValue("path").jsonObject +
        ("enum" to JsonArray(allowedPaths.sorted().map(::JsonPrimitive))))
    if (repair) {
        fields["content"] = JsonObject(fields.getValue("content").jsonObject +
            ("type" to JsonArray(listOf(JsonPrimitive("string"), JsonPrimitive("null")))))
    }
    val boundedFiles = JsonObject(files + mapOf(
        "minItems" to JsonPrimitive(1),
        "items" to JsonObject(items + ("properties" to JsonObject(fields))),
    ))
    val fileSchema = JsonObject(schema + ("properties" to JsonObject(mapOf("files" to boundedFiles))))
    if (availableChecks.isEmpty()) return fileSchema
    val hypothesisSchemas = GreenfieldBuildCheck.entries.filter(availableChecks::contains).map(::hypothesisSchema)
    return buildJsonObject { put("oneOf", JsonArray(listOf(fileSchema) + hypothesisSchemas)) }
}
