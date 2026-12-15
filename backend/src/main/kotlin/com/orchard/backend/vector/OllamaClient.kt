package com.orchard.backend.vector

import com.orchard.backend.attention.GreenfieldBuildCheck
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.resource.ModelResourceDemand
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import io.ktor.utils.io.readUTF8Line

interface ModelProvider : AutoCloseable {
    suspend fun triage(prompt: String): String
    suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspace: WorkspaceStore): String
    suspend fun proposeWorkDefinition(prompt: String): String = error("Work-definition proposals are unsupported")
    fun modelIdentity(): String = "unknown"
    fun bindingProfile(): ModelBindingProfile = ModelBindingProfile(
        bindingId = modelIdentity(),
        provider = "unknown",
        model = modelIdentity(),
        contextWindowTokens = 8_192,
        capabilities = setOf(MODEL_CAPABILITY_STRICT_JSON),
    )
    suspend fun executeWorkDefinition(prompt: String, maxOutputTokens: Int): ModelGeneration {
        val output = proposeWorkDefinition(prompt)
        return ModelGeneration(output, accountModelInput(prompt, bindingProfile()).totalTokens, accountModelOutput(output, bindingProfile()).totalTokens)
    }
    suspend fun executeWorkDefinition(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        executeWorkDefinition(prompt, maxOutputTokens)
    suspend fun executeApiDiscovery(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        executeWorkDefinition(prompt, maxOutputTokens, contextWindowTokens)

    suspend fun executeGreenfieldFilePlan(
        prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, compilePackages: List<String>?,
    ): ModelGeneration = executeGreenfieldFilePlan(prompt, maxOutputTokens, contextWindowTokens)

    suspend fun executeGreenfieldFilePlan(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        executeWorkDefinition(prompt, maxOutputTokens, contextWindowTokens)
    suspend fun executeGreenfieldBuild(
        prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, allowedPaths: Set<String>, repair: Boolean = false,
        availableChecks: Set<GreenfieldBuildCheck> = emptySet(), requiredCheck: GreenfieldBuildCheck? = null, lineCorrection: Boolean = false,
    ): ModelGeneration = executeWorkDefinition(prompt, maxOutputTokens, contextWindowTokens)
    suspend fun executeGenesisProposal(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, outputDomain: GenesisProposalOutputDomain): ModelGeneration =
        executeWorkDefinition(prompt, maxOutputTokens, contextWindowTokens)
    suspend fun executeCircuitSynthesis(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
    ): ModelGeneration = executeWorkDefinition(prompt, maxOutputTokens, contextWindowTokens)
    suspend fun executeRepositoryAnalysis(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
    ): ModelGeneration = executeWorkDefinition(prompt, maxOutputTokens, contextWindowTokens)
    suspend fun executeRepositoryAnalysis(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
        outputDomain: RepositoryAnalysisOutputDomain,
    ): ModelGeneration = executeRepositoryAnalysis(prompt, maxOutputTokens, contextWindowTokens)
    suspend fun executeCodingPatch(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
    ): ModelGeneration = executeWorkDefinition(prompt, maxOutputTokens, contextWindowTokens)
    suspend fun executeCodingPatch(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
        contract: ModelOutputContract,
    ): ModelGeneration = executeCodingPatch(prompt, maxOutputTokens, contextWindowTokens)
    suspend fun executeGreenfieldCodingPatch(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
        requiredPaths: Set<String>,
    ): ModelGeneration = executeCodingPatch(prompt, maxOutputTokens, contextWindowTokens, ModelOutputContract.GREENFIELD_CODING_TOOL_BATCH)
    suspend fun executeConversation(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
    ): ModelGeneration = executeWorkDefinition(prompt, maxOutputTokens, contextWindowTokens)
    fun resourceDemand(profile: ModelExecutionProfile): ModelResourceDemand = ModelResourceDemand(0, 1)
    fun resourceDemand(profile: ModelExecutionProfile, inputTokens: Int): ModelResourceDemand = resourceDemand(profile)
    fun architectResourceDemand(): ModelResourceDemand = ModelResourceDemand(0, 1)
    override fun close() = Unit
}

class OllamaClient(
    private val endpoint: String = "http://127.0.0.1:11434/api/generate",
    private val json: Json = Json { ignoreUnknownKeys = true },
) : ModelProvider {
    private val client = HttpClient(CIO) {
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 900_000
            socketTimeoutMillis = 900_000
        }
    }
    private val triagePrompt = loadArchitectPrompt("architect_phase0_triage.md")
    private val planningPrompt = loadArchitectPrompt("architect_phase2_planning.md")

    override suspend fun triage(prompt: String): String = generate("$triagePrompt\nUser request:\n$prompt").text

    override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspace: WorkspaceStore): String {
        val workspaceText = buildString {
            repeat(workspace.entityCount) { index ->
                val entity = workspace.entityAt(index)
                append("[${entity.type} id=${entity.id} parent=${entity.parentId} title=${entity.title}] ")
            }
        }
        return generate(
            "$planningPrompt\nFirst-pass actionTypeId=$actionType, entityTypeId=$entityType.\n" +
                "Workspace: $workspaceText\nUser request:\n$prompt"
        ).text
    }

    override suspend fun proposeWorkDefinition(prompt: String): String = generate(prompt).text

    override suspend fun executeWorkDefinition(prompt: String, maxOutputTokens: Int): ModelGeneration =
        generate(prompt, maxOutputTokens, CONTEXT_WINDOW_TOKENS)

    override suspend fun executeWorkDefinition(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
    ): ModelGeneration = generate(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeCircuitSynthesis(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
    ): ModelGeneration = generate(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeRepositoryAnalysis(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
    ): ModelGeneration = generate(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeCodingPatch(
        prompt: String,
        maxOutputTokens: Int,
        contextWindowTokens: Int,
    ): ModelGeneration = generate(prompt, maxOutputTokens, contextWindowTokens)

    override fun resourceDemand(profile: ModelExecutionProfile): ModelResourceDemand =
        resourceDemand(profile, profile.inputBudgetTokens)

    override fun resourceDemand(profile: ModelExecutionProfile, inputTokens: Int): ModelResourceDemand = ModelResourceDemand(
        memoryBytes = MODEL_RESIDENT_MEMORY_BYTES +
            (inputTokens + profile.outputBudgetTokens).toLong() * KV_CACHE_BYTES_PER_TOKEN,
        cpuUnits = MODEL_CPU_UNITS,
    )

    override fun architectResourceDemand(): ModelResourceDemand = ModelResourceDemand(
        memoryBytes = MODEL_RESIDENT_MEMORY_BYTES +
            DEFAULT_ARCHITECT_CONTEXT_TOKENS.toLong() * KV_CACHE_BYTES_PER_TOKEN,
        cpuUnits = MODEL_CPU_UNITS,
    )

    override fun modelIdentity(): String = MODEL

    override fun bindingProfile(): ModelBindingProfile = ModelBindingProfile(
        bindingId = "ollama:$MODEL:json:t0:s42",
        provider = "ollama",
        model = MODEL,
        contextWindowTokens = CONTEXT_WINDOW_TOKENS,
        capabilities = setOf(MODEL_CAPABILITY_STRICT_JSON),
        configuration = mapOf(
            "format" to "json",
            "temperature" to "0",
            "seed" to "42",
            "num_thread" to MODEL_CPU_UNITS.toString(),
        ),
    )

    private suspend fun generate(
        prompt: String,
        maxOutputTokens: Int? = null,
        contextWindowTokens: Int = DEFAULT_ARCHITECT_CONTEXT_TOKENS,
    ): ModelGeneration {
        val response = client.post(endpoint) {
            headers.append(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(
                OllamaGenerateRequest(
                    model = MODEL,
                    prompt = prompt,
                    stream = true,
                    format = "json",
                    think = false,
                    options = OllamaOptions(
                        temperature = 0,
                        seed = 42,
                        numPredict = maxOutputTokens,
                        numContext = contextWindowTokens,
                        numThread = MODEL_CPU_UNITS,
                    ),
                )
            )
        }
        val body = response.bodyAsOllamaStream()
        check(response.status.isSuccess()) { "Ollama returned HTTP ${response.status.value}: ${body.take(512)}" }
        val decoded = reconcileOllamaStream(body, json)
        check(decoded.response.isNotBlank()) {
            if (decoded.thinking.isNullOrBlank()) "Ollama returned an empty structured response"
            else "Ollama exhausted the generation in thinking without a structured response"
        }
        return ModelGeneration(
            text = decoded.response,
            promptTokens = decoded.promptEvalCount ?: accountModelInput(prompt, bindingProfile()).totalTokens,
            completionTokens = decoded.evalCount ?: accountModelOutput(decoded.response, bindingProfile()).totalTokens,
        )
    }

    override fun close() {
        client.close()
    }

    private fun loadArchitectPrompt(name: String): String {
        val stream = requireNotNull(OllamaClient::class.java.getResourceAsStream("/default-system-prompts/$name")) {
            "Missing Architect prompt resource: $name"
        }
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 512 * 1024
        const val MODEL = "phi3:mini"
        const val CONTEXT_WINDOW_TOKENS = 131_072
        const val DEFAULT_ARCHITECT_CONTEXT_TOKENS = 8_192
        const val MODEL_RESIDENT_MEMORY_BYTES = 2_400_000_000L
        const val KV_CACHE_BYTES_PER_TOKEN = 393_216L
        const val MODEL_CPU_UNITS = 1
    }
}

@Serializable
internal data class OllamaGenerateRequest(
    val model: String,
    val prompt: String,
    val stream: Boolean,
    val format: String,
    val think: Boolean,
    val options: OllamaOptions,
)

@Serializable
internal data class OllamaOptions(
    val temperature: Int,
    val seed: Int,
    @SerialName("num_predict") val numPredict: Int? = null,
    @SerialName("num_ctx") val numContext: Int? = null,
    @SerialName("num_thread") val numThread: Int? = null,
)

@Serializable
private data class OllamaGenerateResponse(
    val response: String,
    val thinking: String? = null,
    @SerialName("prompt_eval_count") val promptEvalCount: Int? = null,
    @SerialName("eval_count") val evalCount: Int? = null,
)

internal data class OllamaStreamResponse(
    val response: String,
    val thinking: String?,
    val promptEvalCount: Int?,
    val evalCount: Int?,
)

internal fun reconcileOllamaStream(body: String, json: Json): OllamaStreamResponse {
    var response = ""
    var thinking = ""
    var promptEvalCount: Int? = null
    var evalCount: Int? = null
    var done = false
    body.lineSequence().filter(String::isNotBlank).forEach { line ->
        val frame = json.parseToJsonElement(line).jsonObject
        response += frame["response"]?.jsonPrimitive?.contentOrNull.orEmpty()
        thinking += frame["thinking"]?.jsonPrimitive?.contentOrNull.orEmpty()
        promptEvalCount = frame["prompt_eval_count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: promptEvalCount
        evalCount = frame["eval_count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: evalCount
        done = frame["done"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: done
    }
    check(done) { "Ollama stream ended without a terminal done frame" }
    return OllamaStreamResponse(response, thinking.ifBlank { null }, promptEvalCount, evalCount)
}

private suspend fun io.ktor.client.statement.HttpResponse.bodyAsOllamaStream(): String = buildString {
    val channel = bodyAsChannel()
    while (!channel.isClosedForRead) {
        channel.readUTF8Line()?.let {
            append(it)
            append('\n')
        }
    }
}