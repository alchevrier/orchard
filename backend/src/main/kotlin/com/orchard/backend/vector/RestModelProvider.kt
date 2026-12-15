package com.orchard.backend.vector

import com.orchard.backend.attention.GreenfieldBuildCheck
import com.orchard.backend.resource.ModelResourceDemand
import com.orchard.backend.workspace.WorkspaceStore
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.currentCoroutineContext
import java.net.HttpURLConnection
import java.net.URI
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import io.ktor.utils.io.readAvailable

@Serializable
data class ModelProviderAuditEvent(
    val eventId: Long,
    val endpointId: String,
    val bindingId: String,
    val model: String,
    val phase: String,
    val elapsedMillis: Long,
    val promptHash: String? = null,
    val promptTokens: Int,
    val contextWindowTokens: Int,
    val maxOutputTokens: Int? = null,
    val structured: Boolean? = null,
    val responseBodyBytes: Int? = null,
    val streamFrames: Int? = null,
    val promptEvalCount: Int? = null,
    val evalCount: Int? = null,
    val done: Boolean? = null,
    val diagnostic: String = "",
    val recordedAt: String = Instant.now().toString(),
)

object ModelProviderAuditLog {
    private const val MAX_EVENTS = 256
    private val nextEventId = AtomicLong(1)
    private val events = ArrayDeque<ModelProviderAuditEvent>()

    @Synchronized
    fun record(event: ModelProviderAuditEvent) {
        events += event.copy(eventId = nextEventId.getAndIncrement())
        while (events.size > MAX_EVENTS) events.removeFirst()
    }

    @Synchronized
    fun recent(limit: Int = 100): List<ModelProviderAuditEvent> = events.takeLast(limit.coerceIn(1, MAX_EVENTS))

    @Synchronized
    fun clear() {
        events.clear()
        nextEventId.set(1)
    }
}

@Serializable
data class ModelEndpointInspection(
    val endpointId: String,
    val reachable: Boolean,
    val discoveredModels: List<String> = emptyList(),
    val diagnostic: String = "",
)

fun interface CredentialResolver {
    fun resolve(reference: String): String?
}

object EnvironmentCredentialResolver : CredentialResolver {
    override fun resolve(reference: String): String? = reference.takeIf { it.startsWith("env:") }
        ?.removePrefix("env:")
        ?.let(System::getenv)
        ?.takeIf(String::isNotBlank)
}

class CatalogModelProvider(
    private val endpoint: ModelEndpointDefinition,
    private val binding: CatalogModelBinding,
    private val providerPolicy: String = if (endpoint.locality == PROVIDER_LOCALITY_LOCAL) PROVIDER_POLICY_LOCAL_ONLY else PROVIDER_POLICY_CLOUD_ALLOWED,
    private val credentialResolver: CredentialResolver = EnvironmentCredentialResolver,
    engine: HttpClientEngine? = null,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val providerDiagnosticsEnabled: Boolean = System.getenv("ORCHARD_PROVIDER_DIAGNOSTICS") == "1",
    private val diagnosticSink: (String) -> Unit = ::println,
    private val nanoTime: () -> Long = System::nanoTime,
    private val ollamaResidentProbe: (String, String) -> Int? = ::probeOllamaResidentContextTokens,
) : ModelProvider {
    private val client = if (engine == null) HttpClient(CIO) { configure() } else HttpClient(engine) { configure() }
    private val triagePrompt = loadPrompt("architect_phase0_triage.md")
    private val planningPrompt = loadPrompt("architect_phase2_planning.md")
    private val inputFormatDate = java.time.LocalDate.now(java.time.Clock.systemUTC()).toString()
    @Volatile
    private var ollamaResidentUntilNanos = 0L
    @Volatile
    private var ollamaProbeUntilNanos = 0L
    @Volatile
    private var ollamaResidentContextTokens = 0

    init {
        validateModelProviderCatalog(
            ModelProviderCatalog(
                policy = if (endpoint.locality == PROVIDER_LOCALITY_LOCAL) PROVIDER_POLICY_LOCAL_ONLY else PROVIDER_POLICY_CLOUD_ALLOWED,
                endpoints = listOf(endpoint),
                bindings = listOf(binding),
            )
        )
        require(endpoint.enabled && binding.endpointId == endpoint.endpointId) { "Catalog model provider authority is invalid" }
    }

    override suspend fun triage(prompt: String): String = generate("$triagePrompt\nUser request:\n$prompt", null, ARCHITECT_CONTEXT).text

    override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspace: WorkspaceStore): String {
        val workspaceText = buildString {
            repeat(workspace.entityCount) { index ->
                val entity = workspace.entityAt(index)
                append("[${entity.type} id=${entity.id} parent=${entity.parentId} title=${entity.title}] ")
            }
        }
        return generate(
            "$planningPrompt\nFirst-pass actionTypeId=$actionType, entityTypeId=$entityType.\nWorkspace: $workspaceText\nUser request:\n$prompt",
            null,
            ARCHITECT_CONTEXT,
        ).text
    }

    override suspend fun proposeWorkDefinition(prompt: String): String = generate(prompt, null, ARCHITECT_CONTEXT).text

    override suspend fun executeWorkDefinition(prompt: String, maxOutputTokens: Int): ModelGeneration =
        generate(prompt, maxOutputTokens, binding.contextWindowTokens)

    override suspend fun executeWorkDefinition(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeApiDiscovery(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens, nativeSchema = apiDiscoverySchema())

    override suspend fun executeGreenfieldFilePlan(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens, ModelOutputContract.GREENFIELD_FILE_PLAN)

    override suspend fun executeGreenfieldFilePlan(
        prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, compilePackages: List<String>?,
    ): ModelGeneration = generate(prompt, maxOutputTokens, contextWindowTokens, ModelOutputContract.GREENFIELD_FILE_PLAN,
        nativeSchema = ModelOutputContract.GREENFIELD_FILE_PLAN.filePlanSchema(compilePackages))

    override suspend fun executeGreenfieldBuild(
        prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, allowedPaths: Set<String>, repair: Boolean,
        availableChecks: Set<GreenfieldBuildCheck>, requiredCheck: GreenfieldBuildCheck?, lineCorrection: Boolean,
    ): ModelGeneration = generate(prompt, maxOutputTokens, contextWindowTokens, ModelOutputContract.GREENFIELD_BUILD,
        nativeSchema = ModelOutputContract.GREENFIELD_BUILD.greenfieldBuildSchema(allowedPaths, repair, availableChecks, requiredCheck, lineCorrection))

    override suspend fun executeGenesisProposal(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, outputDomain: GenesisProposalOutputDomain): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens, ModelOutputContract.GENESIS_PROPOSAL, genesisOutputDomain = outputDomain)

    override suspend fun executeCircuitSynthesis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeRepositoryAnalysis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens, ModelOutputContract.REPOSITORY_ANALYSIS_CANDIDATE)

    override suspend fun executeRepositoryAnalysis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, outputDomain: RepositoryAnalysisOutputDomain): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens, ModelOutputContract.REPOSITORY_ANALYSIS_CANDIDATE, outputDomain)

    override suspend fun executeCodingPatch(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeCodingPatch(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, contract: ModelOutputContract): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens, contract)

    override suspend fun executeGreenfieldCodingPatch(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, requiredPaths: Set<String>): ModelGeneration =
        generate(prompt, maxOutputTokens, contextWindowTokens, ModelOutputContract.GREENFIELD_CODING_TOOL_BATCH, requiredCodingPaths = requiredPaths)

    override fun modelIdentity(): String = binding.model

    override fun bindingProfile(): ModelBindingProfile = ModelBindingProfile(
        bindingId = binding.bindingId,
        provider = endpoint.endpointId,
        model = binding.model,
        contextWindowTokens = binding.contextWindowTokens,
        capabilities = binding.capabilities,
        configuration = effectiveInputConfiguration() + mapOf(
            "protocol" to endpoint.protocol,
            "locality" to endpoint.locality,
            "providerPolicy" to providerPolicy,
        ),
        modelDigest = binding.modelDigest,
    )

    private fun generationBindingProfile(contract: ModelOutputContract, domain: GenesisProposalOutputDomain?): ModelBindingProfile {
        val profile = bindingProfile()
        return if (contract in GREENFIELD_FINAL_CONTRACTS ||
            contract == ModelOutputContract.GENESIS_PROPOSAL &&
            domain?.outputMode?.usesFinalChannel == true) {
            profile.withGptOssFinalChannel()
        } else profile
    }

    private fun effectiveInputConfiguration(): Map<String, String> {
        if (endpoint.protocol != PROVIDER_PROTOCOL_OLLAMA_NATIVE || binding.model !in setOf("gpt-oss:120b", "gpt-oss:20b")) return binding.configuration
        val format = binding.configuration["input.format"] ?: MODEL_INPUT_FORMAT_GPT_OSS_HARMONY
        if (format != MODEL_INPUT_FORMAT_GPT_OSS_HARMONY) return binding.configuration
        return mapOf("input.format" to format, "input.format.date" to inputFormatDate) + binding.configuration
    }

    override fun resourceDemand(profile: ModelExecutionProfile): ModelResourceDemand =
        resourceDemand(profile, profile.inputBudgetTokens)

    override fun resourceDemand(profile: ModelExecutionProfile, inputTokens: Int): ModelResourceDemand = if (endpoint.locality == PROVIDER_LOCALITY_LOCAL) {
        require(inputTokens in 0..profile.inputBudgetTokens) { "Model input token demand exceeds the execution profile" }
        val requiredContextTokens = inputTokens + profile.outputBudgetTokens
        val residentContextTokens = ollamaResidentContextTokens()
        val residentDemand = if (residentContextTokens == null) binding.residentMemoryBytes else 0
        val incrementalContextTokens = (requiredContextTokens - (residentContextTokens ?: 0)).coerceAtLeast(0)
        ModelResourceDemand(
            residentDemand + incrementalContextTokens.toLong() * KV_CACHE_BYTES_PER_TOKEN,
            binding.cpuUnits,
        )
    } else {
        ModelResourceDemand(0, 1)
    }

    override fun architectResourceDemand(): ModelResourceDemand = resourceDemand(
        ModelExecutionProfile("architect-chat", 1, "ARCHITECT_CHAT", ARCHITECT_CONTEXT, 2_048, binding.capabilities)
    )

    suspend fun inspect(): ModelEndpointInspection = runCatching {
        val response = when (endpoint.protocol) {
            PROVIDER_PROTOCOL_OLLAMA_NATIVE -> client.get(url("/api/tags")) { authorize() }
            PROVIDER_PROTOCOL_OPENAI_COMPATIBLE -> client.get(url("/v1/models")) { authorize() }
            else -> error("Unsupported provider protocol ${endpoint.protocol}")
        }
        val body = response.bodyAsText()
        check(response.status.isSuccess()) { "HTTP ${response.status.value}" }
        check(body.encodeToByteArray().size <= MAX_DISCOVERY_BYTES) { "Discovery response exceeded limit" }
        val models = when (endpoint.protocol) {
            PROVIDER_PROTOCOL_OLLAMA_NATIVE -> json.decodeFromString<OllamaModelsResponse>(body).models.map { it.name }
            else -> json.decodeFromString<OpenAiModelsResponse>(body).data.map { it.id }
        }.distinct().sorted()
        ModelEndpointInspection(endpoint.endpointId, true, models)
    }.getOrElse { error ->
        ModelEndpointInspection(endpoint.endpointId, false, diagnostic = error.message.orEmpty().take(512))
    }

    private suspend fun generate(prompt: String, maxOutputTokens: Int?, contextWindowTokens: Int, contract: ModelOutputContract = ModelOutputContract.JSON_OBJECT, outputDomain: RepositoryAnalysisOutputDomain? = null, genesisOutputDomain: GenesisProposalOutputDomain? = null, requiredCodingPaths: Set<String>? = null, nativeSchema: JsonObject? = null): ModelGeneration {
        require(contextWindowTokens <= binding.contextWindowTokens) { "Requested context exceeds binding capacity" }
        if (endpoint.protocol == PROVIDER_PROTOCOL_OLLAMA_NATIVE) {
            val structured = generateOllama(prompt, maxOutputTokens, contextWindowTokens, structured = true, contract = contract, outputDomain = outputDomain, genesisOutputDomain = genesisOutputDomain, requiredCodingPaths = requiredCodingPaths, nativeSchema = nativeSchema)
            val completed = if (nativeSchema == null && contract != ModelOutputContract.GENESIS_PROPOSAL && contract !in GREENFIELD_FINAL_CONTRACTS &&
                (structured.done != true || !isJsonObject(structured.response))) {
                generateOllama(prompt, maxOutputTokens, contextWindowTokens, structured = false, contract = contract, outputDomain = outputDomain, genesisOutputDomain = genesisOutputDomain)
            } else {
                structured
            }
            check(completed.response.isNotBlank() && completed.done == true) {
                "Provider ${endpoint.endpointId} did not complete ${contract.versionedId} generation " +
                    "(structuredDone=${structured.done}, completedDone=${completed.done})"
            }
            return ModelGeneration(
                completed.response,
                completed.promptEvalCount ?: accountModelInput(prompt, generationBindingProfile(contract, genesisOutputDomain)).totalTokens,
                completed.evalCount ?: accountModelOutput(completed.response, bindingProfile()).totalTokens,
            )
        }
        val trace = currentCoroutineContext()[ModelBoundaryTrace]
        val requestId = UUID.randomUUID().toString()
        val traceDetails = mapOf(
            "requestId" to requestId, "endpointId" to endpoint.endpointId, "bindingId" to binding.bindingId,
            "protocol" to endpoint.protocol, "logicalPromptHash" to providerPromptHash(prompt),
        )
        val requestBody = json.encodeToString(OpenAiChatRequest(
            model = binding.model,
            messages = listOf(OpenAiMessage("user", prompt)),
            maxTokens = maxOutputTokens,
            temperature = binding.configuration["temperature"]?.toDoubleOrNull() ?: 0.0,
        ))
        trace?.record("PROVIDER_REQUEST", requestBody, traceDetails)
        val response = when (endpoint.protocol) {
            PROVIDER_PROTOCOL_OPENAI_COMPATIBLE -> client.post(url("/v1/chat/completions")) {
                authorize()
                header(HttpHeaders.ContentType, ContentType.Application.Json)
                setBody(requestBody)
            }
            else -> error("Unsupported provider protocol ${endpoint.protocol}")
        }
        val body = response.bodyAsText()
        trace?.record("PROVIDER_RESPONSE", body, traceDetails + ("httpStatus" to response.status.value.toString()))
        check(response.status.isSuccess()) { "Provider ${endpoint.endpointId} returned HTTP ${response.status.value}: ${body.take(512)}" }
        check(body.encodeToByteArray().size <= MAX_RESPONSE_BYTES) { "Provider response exceeded $MAX_RESPONSE_BYTES bytes" }
        return json.decodeFromString<OpenAiChatResponse>(body).let { decoded ->
            val completion = decoded.choices.singleOrNull()
                ?: error("Provider returned no single completion")
            check(completion.finishReason in OPENAI_TERMINAL_FINISH_REASONS) {
                "Provider ${endpoint.endpointId} returned a nonterminal completion (${completion.finishReason})"
            }
            val text = completion.message.content
                ?: error("Provider returned no single completion")
            ModelGeneration(text, decoded.usage?.promptTokens ?: accountModelInput(prompt, bindingProfile()).totalTokens, decoded.usage?.completionTokens ?: accountModelOutput(text, bindingProfile()).totalTokens)
        }
    }

    private suspend fun generateOllama(
        prompt: String,
        maxOutputTokens: Int?,
        contextWindowTokens: Int,
        structured: Boolean,
        contract: ModelOutputContract,
        outputDomain: RepositoryAnalysisOutputDomain?,
        genesisOutputDomain: GenesisProposalOutputDomain?,
        requiredCodingPaths: Set<String>? = null,
        nativeSchema: JsonObject? = null,
    ): OllamaCatalogResponse {
        val startedAt = nanoTime()
        val generationProfile = generationBindingProfile(contract, genesisOutputDomain)
        val formattedInput = formatModelInput(prompt, generationProfile)
        val wirePrompt = formattedInput?.prompt ?: prompt
        val promptHash = providerPromptHash(wirePrompt)
        val promptTokens = accountModelInput(prompt, generationProfile).totalTokens
        val think = ollamaThinkControl(structured, contract)
        val options = OllamaCatalogOptions(
            temperature = binding.configuration["temperature"]?.toDoubleOrNull() ?: 0.0,
            seed = binding.configuration["seed"]?.toIntOrNull() ?: 42,
            numPredict = maxOutputTokens,
            numContext = contextWindowTokens,
            numThread = binding.cpuUnits,
        )
        val trace = currentCoroutineContext()[ModelBoundaryTrace]
        val traceDetails = mapOf(
            "requestId" to UUID.randomUUID().toString(), "endpointId" to endpoint.endpointId,
            "bindingId" to binding.bindingId, "protocol" to endpoint.protocol,
            "structured" to structured.toString(), "contract" to contract.versionedId,
            "logicalPromptHash" to providerPromptHash(prompt), "wirePromptHash" to promptHash,
        )
        val requestBody = if (structured) json.encodeToString(OllamaCatalogRequest(
            binding.model, wirePrompt, format = nativeSchema ?: ollamaResponseFormat(contract, outputDomain, genesisOutputDomain, requiredCodingPaths),
            think = think, options = options, raw = formattedInput != null,
        )) else json.encodeToString(OllamaCatalogPlainRequest(
            binding.model, wirePrompt, think = think, options = options, raw = formattedInput != null,
        ))
        trace?.record("PROVIDER_REQUEST", requestBody, traceDetails)
        recordProviderAudit("REQUEST_STARTED", startedAt, promptHash, promptTokens, contextWindowTokens, maxOutputTokens, structured)
        val response = try {
            client.post(url("/api/generate")) {
                authorize()
                header(HttpHeaders.ContentType, ContentType.Application.Json)
                setBody(requestBody)
            }
        } catch (error: Exception) {
            recordProviderAudit(
                "REQUEST_FAILED",
                startedAt,
                promptHash,
                promptTokens,
                contextWindowTokens,
                maxOutputTokens,
                structured,
                diagnostic = error.message.orEmpty().take(512),
            )
            throw error
        }
        recordProviderAudit(
            "RESPONSE_HEADERS_RECEIVED",
            startedAt,
            promptHash,
            promptTokens,
            contextWindowTokens,
            maxOutputTokens,
            structured,
            diagnostic = "HTTP ${response.status.value}",
        )
        val body = response.bodyAsOllamaStream { line, frames, bytes ->
            val decoded = runCatching { json.decodeFromString<OllamaCatalogResponse>(line) }.getOrNull()
            recordProviderAudit(
                if (decoded?.done == true) "STREAM_TERMINAL_FRAME" else "STREAM_FRAME",
                startedAt,
                promptHash,
                promptTokens,
                contextWindowTokens,
                maxOutputTokens,
                structured,
                responseBodyBytes = bytes,
                streamFrames = frames,
                promptEvalCount = decoded?.promptEvalCount,
                evalCount = decoded?.evalCount,
                done = decoded?.done,
            )
        }
        trace?.record("PROVIDER_RESPONSE", body, traceDetails + mapOf(
            "httpStatus" to response.status.value.toString(), "framing" to "UTF8_BODY",
        ))
        check(response.status.isSuccess()) { "Provider ${endpoint.endpointId} returned HTTP ${response.status.value}: ${body.take(512)}" }
        val streamed = runCatching { reconcileOllamaStream(body, json) }.getOrElse { error ->
            recordProviderAudit(
                "STREAM_RECONCILE_FAILED",
                startedAt,
                promptHash,
                promptTokens,
                contextWindowTokens,
                maxOutputTokens,
                structured,
                responseBodyBytes = body.encodeToByteArray().size,
                diagnostic = error.message.orEmpty().take(512),
            )
            return OllamaCatalogResponse(
                response = "",
                done = false,
                doneReason = error.message.orEmpty().take(512),
            )
        }
        check(body.encodeToByteArray().size <= MAX_RESPONSE_BYTES) { "Provider response exceeded $MAX_RESPONSE_BYTES bytes" }
        recordProviderAudit(
            "STREAM_RECONCILED",
            startedAt,
            promptHash,
            promptTokens,
            contextWindowTokens,
            maxOutputTokens,
            structured,
            responseBodyBytes = body.encodeToByteArray().size,
            promptEvalCount = streamed.promptEvalCount,
            evalCount = streamed.evalCount,
            done = true,
        )
        return OllamaCatalogResponse(
            response = streamed.response,
            thinking = streamed.thinking,
            done = true,
            promptEvalCount = streamed.promptEvalCount,
            evalCount = streamed.evalCount,
        ).also { decoded ->
            ollamaResidentContextTokens = contextWindowTokens
            ollamaResidentUntilNanos = nanoTime() + OLLAMA_RESIDENCY_WINDOW_NANOS
            if (providerDiagnosticsEnabled) {
                diagnosticSink(
                    "ORCHARD_PROVIDER_DIAGNOSTIC " + json.encodeToString(
                        OllamaAttemptDiagnostic(
                            endpointId = endpoint.endpointId,
                            model = binding.model,
                            httpStatus = response.status.value,
                            responseBodyBytes = body.encodeToByteArray().size,
                            responseLength = decoded.response.length,
                            thinkingLength = decoded.thinking.orEmpty().length,
                            done = decoded.done,
                            doneReason = decoded.doneReason,
                            promptEvalCount = decoded.promptEvalCount,
                            evalCount = decoded.evalCount,
                            numContext = contextWindowTokens,
                            numPredict = maxOutputTokens,
                            formatPresent = structured,
                            think = think,
                        )
                    )
                )
            }
        }
    }

    private fun recordProviderAudit(
        phase: String,
        startedAt: Long,
        promptHash: String,
        promptTokens: Int,
        contextWindowTokens: Int,
        maxOutputTokens: Int?,
        structured: Boolean,
        responseBodyBytes: Int? = null,
        streamFrames: Int? = null,
        promptEvalCount: Int? = null,
        evalCount: Int? = null,
        done: Boolean? = null,
        diagnostic: String = "",
    ) {
        ModelProviderAuditLog.record(
            ModelProviderAuditEvent(
                eventId = 0,
                endpointId = endpoint.endpointId,
                bindingId = binding.bindingId,
                model = binding.model,
                phase = phase,
                elapsedMillis = (nanoTime() - startedAt) / 1_000_000,
                promptHash = promptHash,
                promptTokens = promptTokens,
                contextWindowTokens = contextWindowTokens,
                maxOutputTokens = maxOutputTokens,
                structured = structured,
                responseBodyBytes = responseBodyBytes,
                streamFrames = streamFrames,
                promptEvalCount = promptEvalCount,
                evalCount = evalCount,
                done = done,
                diagnostic = diagnostic,
            )
        )
    }

    private fun providerPromptHash(prompt: String): String = MessageDigest.getInstance("SHA-256")
        .digest(prompt.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun HttpClientConfig<*>.configure() {
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 900_000
            socketTimeoutMillis = 900_000
        }
        install(HttpRedirect) { checkHttpMethod = true; allowHttpsDowngrade = false }
        followRedirects = false
    }

    private fun io.ktor.client.request.HttpRequestBuilder.authorize() {
        endpoint.credentialReference?.let { reference ->
            val credential = credentialResolver.resolve(reference)
                ?: error("Credential reference $reference is unavailable")
            header(HttpHeaders.Authorization, "Bearer $credential")
        }
    }

    private fun url(path: String): String = endpoint.baseUrl.trimEnd('/') + path

    private fun isJsonObject(value: String): Boolean = runCatching { json.parseToJsonElement(value) is JsonObject }
        .getOrDefault(false)

    private fun ollamaThinkControl(structured: Boolean, contract: ModelOutputContract): JsonPrimitive = if (
        binding.model.substringBefore(':').equals("gpt-oss", ignoreCase = true) &&
        (!structured || contract == ModelOutputContract.GENESIS_PROPOSAL || contract in GREENFIELD_FINAL_CONTRACTS)
    ) {
        JsonPrimitive("low")
    } else {
        JsonPrimitive(false)
    }

    private fun ollamaResidentContextTokens(): Int? {
        val residentUntil = ollamaResidentUntilNanos
        if (endpoint.protocol != PROVIDER_PROTOCOL_OLLAMA_NATIVE) return null
        val now = nanoTime()
        if (residentUntil != 0L && residentUntil - now > 0) return ollamaResidentContextTokens
        if (ollamaProbeUntilNanos - now > 0) return ollamaResidentContextTokens.takeIf { it > 0 }
        val residentContextTokens = ollamaResidentProbe(endpoint.baseUrl, binding.model) ?: 0
        ollamaResidentContextTokens = residentContextTokens
        ollamaProbeUntilNanos = now + OLLAMA_RESIDENCY_PROBE_WINDOW_NANOS
        return residentContextTokens.takeIf { it > 0 }
    }

    private fun loadPrompt(name: String): String = requireNotNull(
        CatalogModelProvider::class.java.getResourceAsStream("/default-system-prompts/$name")
    ).bufferedReader().use { it.readText() }

    override fun close() = client.close()

    private companion object {
        const val ARCHITECT_CONTEXT = 8_192
        const val MAX_DISCOVERY_BYTES = 512 * 1024
        const val KV_CACHE_BYTES_PER_TOKEN = 393_216L
        val GREENFIELD_FINAL_CONTRACTS = setOf(
            ModelOutputContract.GREENFIELD_BUILD, ModelOutputContract.GREENFIELD_FILE_PLAN, ModelOutputContract.GREENFIELD_CODING_TOOL_BATCH,
        )
        val OPENAI_TERMINAL_FINISH_REASONS = setOf("stop")
        val OLLAMA_RESIDENCY_WINDOW_NANOS = Duration.ofMinutes(4).toNanos()
        val OLLAMA_RESIDENCY_PROBE_WINDOW_NANOS = Duration.ofSeconds(5).toNanos()
    }
}

private fun probeOllamaResidentContextTokens(baseUrl: String, model: String): Int? = runCatching {
    val connection = URI.create(baseUrl.trimEnd('/') + "/api/ps").toURL().openConnection() as HttpURLConnection
    connection.requestMethod = "GET"
    connection.connectTimeout = OLLAMA_RESIDENCY_PROBE_TIMEOUT_MILLIS
    connection.readTimeout = OLLAMA_RESIDENCY_PROBE_TIMEOUT_MILLIS
    try {
        if (connection.responseCode !in 200..299) return@runCatching null
        val response = residencyJson.decodeFromString<OllamaModelsResponse>(
            connection.inputStream.bufferedReader().use { it.readText() }
        )
        response.models.firstOrNull { it.name == model || it.name.substringBefore('@') == model }?.contextLength
    } finally {
        connection.disconnect()
    }
}.getOrNull()

class ModelProviderRegistry(
    private val store: ModelProviderCatalogStore,
    private val credentialResolver: CredentialResolver = EnvironmentCredentialResolver,
) : ModelProvider {
    @Volatile
    private var activeProviders = build(store.load())
    private val providerView = object : AbstractList<ModelProvider>() {
        override val size: Int
            get() = activeProviders.size

        override fun get(index: Int): ModelProvider = activeProviders[index]

        override fun iterator(): Iterator<ModelProvider> = activeProviders.iterator()
    }

    @Synchronized
    fun catalog(): ModelProviderCatalog = store.load()

    @Synchronized
    fun providers(): List<ModelProvider> = providerView

    @Synchronized
    fun update(catalog: ModelProviderCatalog) {
        validateModelProviderCatalog(catalog)
        val replacement = build(catalog)
        store.save(catalog)
        val previous = activeProviders
        activeProviders = replacement
        previous.forEach(ModelProvider::close)
    }

    suspend fun inspect(): List<ModelEndpointInspection> = activeProviders
        .filterIsInstance<CatalogModelProvider>()
        .distinctBy { it.bindingProfile().provider }
        .map { it.inspect() }

    private fun build(catalog: ModelProviderCatalog): List<ModelProvider> {
        val endpoints = catalog.endpoints.filter { it.enabled }.associateBy { it.endpointId }
        return catalog.bindings.mapNotNull { binding ->
            endpoints[binding.endpointId]?.let { CatalogModelProvider(it, binding, catalog.policy, credentialResolver) }
        }
    }

    override suspend fun triage(prompt: String): String = primary().triage(prompt)

    override suspend fun plan(prompt: String, actionType: Int, entityType: Int, workspace: WorkspaceStore): String =
        primary().plan(prompt, actionType, entityType, workspace)

    override suspend fun proposeWorkDefinition(prompt: String): String = primary().proposeWorkDefinition(prompt)

    override suspend fun executeWorkDefinition(prompt: String, maxOutputTokens: Int): ModelGeneration =
        primary().executeWorkDefinition(prompt, maxOutputTokens)

    override suspend fun executeWorkDefinition(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        primary().executeWorkDefinition(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeApiDiscovery(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        primary().executeApiDiscovery(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeGreenfieldFilePlan(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        primary().executeGreenfieldFilePlan(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeGreenfieldFilePlan(
        prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, compilePackages: List<String>?,
    ): ModelGeneration = primary().executeGreenfieldFilePlan(prompt, maxOutputTokens, contextWindowTokens, compilePackages)

    override suspend fun executeGreenfieldBuild(
        prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, allowedPaths: Set<String>, repair: Boolean,
        availableChecks: Set<GreenfieldBuildCheck>, requiredCheck: GreenfieldBuildCheck?, lineCorrection: Boolean,
    ): ModelGeneration = primary().executeGreenfieldBuild(
        prompt, maxOutputTokens, contextWindowTokens, allowedPaths, repair, availableChecks, requiredCheck, lineCorrection,
    )

    override suspend fun executeGenesisProposal(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, outputDomain: GenesisProposalOutputDomain): ModelGeneration =
        primary().executeGenesisProposal(prompt, maxOutputTokens, contextWindowTokens, outputDomain)

    override suspend fun executeCircuitSynthesis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        primary().executeCircuitSynthesis(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeRepositoryAnalysis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        primary().executeRepositoryAnalysis(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeRepositoryAnalysis(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, outputDomain: RepositoryAnalysisOutputDomain): ModelGeneration =
        primary().executeRepositoryAnalysis(prompt, maxOutputTokens, contextWindowTokens, outputDomain)

    override suspend fun executeCodingPatch(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int): ModelGeneration =
        primary().executeCodingPatch(prompt, maxOutputTokens, contextWindowTokens)

    override suspend fun executeCodingPatch(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, contract: ModelOutputContract): ModelGeneration =
        primary().executeCodingPatch(prompt, maxOutputTokens, contextWindowTokens, contract)

    override suspend fun executeGreenfieldCodingPatch(prompt: String, maxOutputTokens: Int, contextWindowTokens: Int, requiredPaths: Set<String>): ModelGeneration =
        primary().executeGreenfieldCodingPatch(prompt, maxOutputTokens, contextWindowTokens, requiredPaths)

    override fun modelIdentity(): String = primary().modelIdentity()

    override fun bindingProfile(): ModelBindingProfile = primary().bindingProfile()

    override fun resourceDemand(profile: ModelExecutionProfile): ModelResourceDemand = primary().resourceDemand(profile)

    override fun resourceDemand(profile: ModelExecutionProfile, inputTokens: Int): ModelResourceDemand =
        primary().resourceDemand(profile, inputTokens)

    override fun architectResourceDemand(): ModelResourceDemand = primary().architectResourceDemand()

    @Synchronized
    private fun primary(): ModelProvider = activeProviders.firstOrNull() ?: error("No enabled model provider binding is configured")

    @Synchronized
    override fun close() = activeProviders.forEach(ModelProvider::close)
}

private fun ollamaResponseFormat(contract: ModelOutputContract, outputDomain: RepositoryAnalysisOutputDomain? = null, genesisOutputDomain: GenesisProposalOutputDomain? = null, requiredCodingPaths: Set<String>? = null): JsonElement = if (contract == ModelOutputContract.GENESIS_PROPOSAL) {
    val domain = requireNotNull(genesisOutputDomain)
    if (domain.outputMode in setOf(GenesisOutputMode.JSON_OBJECT, GenesisOutputMode.JSON_OBJECT_FINAL)) JsonPrimitive("json") else contract.genesisSchemaFor(domain)
} else if (contract in setOf(ModelOutputContract.REPOSITORY_ANALYSIS_CANDIDATE, ModelOutputContract.GREENFIELD_FILE_PLAN)) {
    requireNotNull(contract.schemaFor(outputDomain))
} else if (contract in setOf(ModelOutputContract.BOUNDED_CODING_TOOL_BATCH, ModelOutputContract.GREENFIELD_CODING_TOOL_BATCH, ModelOutputContract.BOUNDED_LITERAL_REPLACEMENTS)) {
    val requiresLiteralReplacements = contract == ModelOutputContract.BOUNDED_LITERAL_REPLACEMENTS
    val maxOperations = contract.arrayLimits.getValue("operations")
    val pinnedPaths = if (contract == ModelOutputContract.GREENFIELD_CODING_TOOL_BATCH) {
        requireNotNull(requiredCodingPaths).also { require(it.size in 1..maxOperations) { "Invalid greenfield coding scope." } }
    } else null
    buildJsonObject {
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
} else {
    JsonPrimitive("json")
}

@Serializable
private data class OllamaCatalogRequest(
    val model: String,
    val prompt: String,
    val stream: Boolean = true,
    val format: JsonElement = JsonPrimitive("json"),
    val think: JsonElement = JsonPrimitive(false),
    val options: OllamaCatalogOptions,
    val raw: Boolean = false,
)

@Serializable
private data class OllamaCatalogPlainRequest(
    val model: String,
    val prompt: String,
    val stream: Boolean = true,
    val think: JsonElement = JsonPrimitive(false),
    val options: OllamaCatalogOptions,
    val raw: Boolean = false,
)

@Serializable
private data class OllamaCatalogOptions(
    val temperature: Double,
    val seed: Int,
    @SerialName("num_predict") val numPredict: Int? = null,
    @SerialName("num_ctx") val numContext: Int,
    @SerialName("num_thread") val numThread: Int,
)

@Serializable
private data class OllamaCatalogResponse(
    val response: String,
    val thinking: String? = null,
    val done: Boolean? = null,
    @SerialName("done_reason") val doneReason: String? = null,
    @SerialName("prompt_eval_count") val promptEvalCount: Int? = null,
    @SerialName("eval_count") val evalCount: Int? = null,
)

@Serializable
private data class OllamaAttemptDiagnostic(
    val endpointId: String,
    val model: String,
    val httpStatus: Int,
    val responseBodyBytes: Int,
    val responseLength: Int,
    val thinkingLength: Int,
    val done: Boolean? = null,
    val doneReason: String? = null,
    val promptEvalCount: Int? = null,
    val evalCount: Int? = null,
    val numContext: Int,
    val numPredict: Int? = null,
    val formatPresent: Boolean,
    val think: JsonElement,
)

private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024

private suspend fun io.ktor.client.statement.HttpResponse.bodyAsOllamaStream(
    onLine: (line: String, frames: Int, bytes: Int) -> Unit = { _, _, _ -> },
): String {
    val channel = bodyAsChannel()
    val body = ByteArrayOutputStream()
    val line = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var frames = 0
    var bytes = 0
    while (true) {
        val count = channel.readAvailable(buffer)
        if (count < 0) break
        if (count == 0) {
            if (!channel.awaitContent()) break
            continue
        }
        check(bytes + count <= MAX_RESPONSE_BYTES) { "Provider response exceeded $MAX_RESPONSE_BYTES bytes" }
        body.write(buffer, 0, count)
        for (index in 0 until count) {
            bytes++
            if (buffer[index] == '\n'.code.toByte()) {
                onLine(line.toString(Charsets.UTF_8).removeSuffix("\r"), ++frames, bytes)
                line.reset()
            } else {
                line.write(buffer[index].toInt())
            }
        }
    }
    if (line.size() > 0) onLine(line.toString(Charsets.UTF_8), ++frames, bytes)
    return body.toString(Charsets.UTF_8)
}

@Serializable
private data class OllamaModelsResponse(val models: List<OllamaModel>)

@Serializable
private data class OllamaModel(
    val name: String,
    @SerialName("context_length") val contextLength: Int = 0,
)

private val residencyJson = Json { ignoreUnknownKeys = true }
private const val OLLAMA_RESIDENCY_PROBE_TIMEOUT_MILLIS = 500

@Serializable
private data class OpenAiChatRequest(
    val model: String,
    val messages: List<OpenAiMessage>,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    val temperature: Double,
    @SerialName("response_format") val responseFormat: OpenAiResponseFormat = OpenAiResponseFormat(),
)

@Serializable
private data class OpenAiResponseFormat(val type: String = "json_object")

@Serializable
private data class OpenAiMessage(val role: String, val content: String)

@Serializable
private data class OpenAiChatResponse(
    val choices: List<OpenAiChoice>,
    val usage: OpenAiUsage? = null,
)

@Serializable
private data class OpenAiChoice(
    val message: OpenAiMessage,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
private data class OpenAiUsage(
    @SerialName("prompt_tokens") val promptTokens: Int,
    @SerialName("completion_tokens") val completionTokens: Int,
)

@Serializable
private data class OpenAiModelsResponse(val data: List<OpenAiModel>)

@Serializable
private data class OpenAiModel(val id: String)