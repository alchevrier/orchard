package com.orchard.backend.analysis

import com.orchard.backend.vector.ModelProvider
import com.orchard.backend.vector.ModelResponseFormat
import com.orchard.backend.vector.ModelOutputContract
import com.orchard.backend.vector.serializedOutputSchema
import com.orchard.backend.vector.pinnedEvidenceArraySchema
import com.orchard.backend.vector.RepositoryAnalysisOutputDomain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

internal suspend fun ModelProvider.executeRepositoryAnalysis(
    prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, outputDomain: RepositoryAnalysisOutputDomain? = null,
) = executeStructured(prompt, maxOutputTokens, contextWindowTokens, ModelResponseFormat(
    ModelOutputContract.REPOSITORY_ANALYSIS_CANDIDATE.versionedId, analysisSchema(outputDomain), allowPlainRetry = true,
))

internal fun analysisInstruction(outputDomain: RepositoryAnalysisOutputDomain? = null) =
    ModelOutputContract.REPOSITORY_ANALYSIS_CANDIDATE.instructionPrefix +
        "Return JSON matching ${analysisSchema(outputDomain)}. Each evidence contentHash must be copied from that path's pinned repository source hash, not its excerpt hash. Admitted ownership and action limits still apply."

private fun analysisSchema(outputDomain: RepositoryAnalysisOutputDomain?): JsonObject {
    val schema = serializedOutputSchema(RepositoryAnalysisCandidate.serializer().descriptor, ModelOutputContract.REPOSITORY_ANALYSIS_CANDIDATE.arrayLimits)
    val properties = schema.getValue("properties").jsonObject.toMutableMap()
    val questions = properties.getValue("unresolvedQuestions").jsonObject
    properties["unresolvedQuestions"] = JsonObject(questions + ("items" to JsonObject(
        questions.getValue("items").jsonObject + ("minLength" to JsonPrimitive(1)),
    )))
    if (outputDomain == null) return JsonObject(schema + ("properties" to JsonObject(properties)))
    val sources = properties.getValue("sourcePaths").jsonObject
    properties["sourcePaths"] = if (outputDomain.sourcePaths.isEmpty()) JsonObject(sources + ("maxItems" to JsonPrimitive(0))) else {
        JsonObject(sources + ("items" to JsonObject(sources.getValue("items").jsonObject + ("enum" to JsonArray(outputDomain.sourcePaths.sorted().map(::JsonPrimitive))))))
    }
    val evidence = properties.getValue("evidence").jsonObject
    properties["evidence"] = pinnedEvidenceArraySchema(evidence, outputDomain.evidenceHashes)
    return JsonObject(schema + ("properties" to JsonObject(properties)))
}
