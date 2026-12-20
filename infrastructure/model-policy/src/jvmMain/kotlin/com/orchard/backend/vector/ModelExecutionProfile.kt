package com.orchard.backend.vector

import com.knuddels.jtokkit.Encodings
import com.knuddels.jtokkit.api.EncodingType
import com.orchard.backend.ledger.sha256Utf8
import kotlinx.serialization.Serializable
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

const val MODEL_CAPABILITY_STRICT_JSON = "STRICT_JSON"

abstract class ModelTraceSink : AbstractCoroutineContextElement(Key) {
    abstract fun record(stage: String, payload: String, details: Map<String, String> = emptyMap())

    companion object Key : CoroutineContext.Key<ModelTraceSink>
}

@Serializable
data class ModelExecutionProfile(
    val id: String,
    val version: Int,
    val reasoningClass: String,
    val inputBudgetTokens: Int,
    val outputBudgetTokens: Int,
    val requiredCapabilities: Set<String>,
)

@Serializable
data class ModelBindingProfile(
    val bindingId: String,
    val provider: String,
    val model: String,
    val contextWindowTokens: Int,
    val capabilities: Set<String>,
    val configuration: Map<String, String> = emptyMap(),
    val modelDigest: String? = null,
)

data class ModelGeneration(
    val text: String,
    val promptTokens: Int,
    val completionTokens: Int,
)

data class ModelBindingEvidence(
    val bindingFingerprint: String,
    val inputBudgetTokens: Int,
    val outputBudgetTokens: Int,
    val sampleCount: Int,
    val schemaValidityRate: Double,
    val acceptedUnchangedCount: Int,
    val acceptedAfterEditCount: Int,
    val revisionRequestedCount: Int,
    val medianLatencyMillis: Long,
) {
    val satisfactionCount: Int
        get() = acceptedUnchangedCount + acceptedAfterEditCount + revisionRequestedCount
    val acceptanceRate: Double
        get() = if (satisfactionCount == 0) 0.0
        else (acceptedUnchangedCount + acceptedAfterEditCount).toDouble() / satisfactionCount
    val unchangedAcceptanceRate: Double
        get() = if (satisfactionCount == 0) 0.0 else acceptedUnchangedCount.toDouble() / satisfactionCount
}

object DefaultModelExecutionProfiles {
    val boundedConversationConductor = ModelExecutionProfile(
        id = "bounded-conversation-conductor-v1",
        version = 1,
        reasoningClass = "BOUNDED_CONVERSATION_CONDUCTOR",
        inputBudgetTokens = 48_000,
        outputBudgetTokens = 4_000,
        requiredCapabilities = setOf(MODEL_CAPABILITY_STRICT_JSON),
    )

    val boundedDefinitionReasoning = ModelExecutionProfile(
        id = "bounded-definition-reasoning-v1",
        version = 1,
        reasoningClass = "BOUNDED_DEFINITION",
        inputBudgetTokens = 12_000,
        outputBudgetTokens = 2_000,
        requiredCapabilities = setOf(MODEL_CAPABILITY_STRICT_JSON),
    )

    val boundedCircuitSynthesis = ModelExecutionProfile(
        id = "bounded-circuit-synthesis-v1",
        version = 1,
        reasoningClass = "BOUNDED_CIRCUIT_SYNTHESIS",
        inputBudgetTokens = 12_000,
        outputBudgetTokens = 3_000,
        requiredCapabilities = setOf(MODEL_CAPABILITY_STRICT_JSON),
    )

    val boundedCodingPatch = ModelExecutionProfile(
        id = "bounded-coding-patch-v1",
        version = 1,
        reasoningClass = "BOUNDED_CODING_PATCH",
        inputBudgetTokens = 24_000,
        outputBudgetTokens = 8_000,
        requiredCapabilities = setOf(MODEL_CAPABILITY_STRICT_JSON),
    )

    val broadRepositoryAnalysis = ModelExecutionProfile(
        id = "broad-repository-analysis-v1",
        version = 1,
        reasoningClass = "BROAD_REPOSITORY_ANALYSIS",
        inputBudgetTokens = 88_000,
        outputBudgetTokens = 8_000,
        requiredCapabilities = setOf(MODEL_CAPABILITY_STRICT_JSON),
    )

    val boundedIndependentAudit = ModelExecutionProfile(
        id = "bounded-independent-audit-v1",
        version = 1,
        reasoningClass = "BOUNDED_INDEPENDENT_AUDIT",
        inputBudgetTokens = 64_000,
        outputBudgetTokens = 4_000,
        requiredCapabilities = setOf(MODEL_CAPABILITY_STRICT_JSON),
    )

    fun resolve(id: String): ModelExecutionProfile = when (id) {
        boundedConversationConductor.id -> boundedConversationConductor
        boundedDefinitionReasoning.id -> boundedDefinitionReasoning
        boundedCircuitSynthesis.id -> boundedCircuitSynthesis
        boundedCodingPatch.id -> boundedCodingPatch
        broadRepositoryAnalysis.id -> broadRepositoryAnalysis
        boundedIndependentAudit.id -> boundedIndependentAudit
        else -> throw IllegalArgumentException("Unknown model execution profile $id")
    }

    fun all(): List<ModelExecutionProfile> = listOf(
        boundedConversationConductor,
        boundedDefinitionReasoning,
        boundedCircuitSynthesis,
        broadRepositoryAnalysis,
        boundedCodingPatch,
        boundedIndependentAudit,
    )
}

fun effectiveModelExecutionProfile(
    defaultProfile: ModelExecutionProfile,
    override: ModelProfileOverride?,
): ModelExecutionProfile = if (override == null) defaultProfile else defaultProfile.copy(
    inputBudgetTokens = override.inputBudgetTokens,
    outputBudgetTokens = override.outputBudgetTokens,
)

fun estimateModelTokens(value: String): Int = value.encodeToByteArray().size

const val MODEL_TOKEN_COUNT_TOKENIZER = "TOKENIZER_WITH_OVERHEAD_RESERVE"
const val MODEL_TOKEN_COUNT_BYTE_FALLBACK = "UTF8_BYTE_UPPER_BOUND"
const val MODEL_PROVIDER_OVERHEAD_RESERVE_TOKENS = 0
const val MODEL_TOKEN_COUNT_UNVERIFIED_FORMAT = "UNVERIFIED_PROVIDER_TEMPLATE"
const val MODEL_INPUT_FORMAT_GPT_OSS_HARMONY = "gpt-oss-harmony-v1"
const val MODEL_INPUT_FORMAT_GPT_OSS_HARMONY_FINAL = "gpt-oss-harmony-final-v2"
const val MODEL_TOKEN_COUNT_FORMATTED_UPPER_BOUND = "FORMATTED_INPUT_TOKEN_UPPER_BOUND"
private const val GPT_OSS_OPTIONAL_BOUNDARY_TOKENS = 2

fun ModelBindingProfile.withGptOssFinalChannel(): ModelBindingProfile =
    if (configuration["input.format"] == MODEL_INPUT_FORMAT_GPT_OSS_HARMONY) {
        copy(configuration = configuration + ("input.format" to MODEL_INPUT_FORMAT_GPT_OSS_HARMONY_FINAL))
    } else this

data class FormattedModelInput internal constructor(val prompt: String, val providerFormat: String)

fun formatModelInput(value: String, binding: ModelBindingProfile): FormattedModelInput? {
    val protocol = binding.configuration["protocol"]
    if (protocol == null || protocol == "OLLAMA_NATIVE" && binding.configuration["input.format"] == "raw") {
        return FormattedModelInput(value, "raw-input-v1")
    }
    val format = binding.configuration["input.format"] ?: return null
    if (protocol != "OLLAMA_NATIVE" || format !in setOf(MODEL_INPUT_FORMAT_GPT_OSS_HARMONY, MODEL_INPUT_FORMAT_GPT_OSS_HARMONY_FINAL) ||
        binding.model !in setOf("gpt-oss:120b", "gpt-oss:20b")) return null
    val date = binding.configuration["input.format.date"]?.let {
        runCatching { java.time.LocalDate.parse(it).toString() }.getOrNull()
    } ?: return null
    return FormattedModelInput(
        "<|start|>system<|message|>You are ChatGPT, a large language model trained by OpenAI.\n" +
            "Knowledge cutoff: 2024-06\nCurrent date: $date\n\nReasoning: low\n\n" +
            "# Valid channels: analysis, commentary, final. Channel must be included for every message.<|end|>" +
            "<|start|>user<|message|>$value<|end|><|start|>assistant" +
            if (format == MODEL_INPUT_FORMAT_GPT_OSS_HARMONY_FINAL) "<|channel|>final<|message|>" else "",
        format,
    )
}

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class ModelTokenAccounting(
    val contentBytes: Int,
    val contentTokens: Int,
    val providerOverheadTokens: Int,
    val totalTokens: Int,
    val method: String,
    val tokenizerId: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val providerFormat: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val capacityEstablished: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val serializedInputBytes: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val serializedInputHash: String? = null,
)

fun accountModelInput(value: String, binding: ModelBindingProfile): ModelTokenAccounting {
    val content = accountModelText(value, binding, 0)
    val formatted = formatModelInput(value, binding)
    if (formatted != null && formatted.providerFormat in setOf(MODEL_INPUT_FORMAT_GPT_OSS_HARMONY, MODEL_INPUT_FORMAT_GPT_OSS_HARMONY_FINAL)) {
        val rendered = accountModelText(formatted.prompt, binding, 0)
        val bytes = formatted.prompt.encodeToByteArray().size
        val total = if (rendered.method == MODEL_TOKEN_COUNT_BYTE_FALLBACK) bytes else rendered.totalTokens
        val boundedTotal = (maxOf(total, content.totalTokens).toLong() + GPT_OSS_OPTIONAL_BOUNDARY_TOKENS).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return content.copy(
            providerOverheadTokens = boundedTotal - content.totalTokens,
            totalTokens = boundedTotal,
            method = if (rendered.method == MODEL_TOKEN_COUNT_BYTE_FALLBACK) MODEL_TOKEN_COUNT_BYTE_FALLBACK else MODEL_TOKEN_COUNT_FORMATTED_UPPER_BOUND,
            providerFormat = formatted.providerFormat,
            capacityEstablished = true,
            serializedInputBytes = bytes,
            serializedInputHash = sha256Utf8(formatted.prompt),
        )
    }
    return content.copy(
        method = if (formatted != null) content.method else MODEL_TOKEN_COUNT_UNVERIFIED_FORMAT,
        providerFormat = formatted?.providerFormat ?: "unverified-provider-template-v1",
        capacityEstablished = formatted != null,
        serializedInputBytes = formatted?.prompt?.encodeToByteArray()?.size,
        serializedInputHash = formatted?.prompt?.let { sha256Utf8(it) },
    )
}

fun accountModelOutput(value: String, binding: ModelBindingProfile): ModelTokenAccounting =
    accountModelText(value, binding, 0)

private fun accountModelText(value: String, binding: ModelBindingProfile, overheadTokens: Int): ModelTokenAccounting {
    val declaredEncoding = if (binding.configuration["tokenizer.model"]?.let { it != binding.model } == true) null else binding.configuration["tokenizer.encoding"] ?: when {
        binding.model.startsWith("gpt-oss") || binding.model.startsWith("gpt-4o") || binding.model.startsWith("gpt-4.1") -> "o200k_base"
        binding.model.startsWith("gpt-3.5-turbo") || binding.model.startsWith("gpt-4-turbo") -> "cl100k_base"
        else -> null
    }
    val encodingType = when (declaredEncoding) {
        "o200k_base" -> EncodingType.O200K_BASE
        "cl100k_base" -> EncodingType.CL100K_BASE
        else -> null
    }
    val bytes = value.encodeToByteArray().size
    val tokens = encodingType?.let { modelEncodingRegistry.getEncoding(it).countTokensOrdinary(value) } ?: bytes
    return ModelTokenAccounting(
        contentBytes = bytes,
        contentTokens = tokens,
        providerOverheadTokens = overheadTokens,
        totalTokens = (tokens.toLong() + overheadTokens).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        method = if (encodingType == null) MODEL_TOKEN_COUNT_BYTE_FALLBACK else MODEL_TOKEN_COUNT_TOKENIZER,
        tokenizerId = encodingType?.let { "jtokkit:1.1.0:$declaredEncoding" },
    )
}

private val modelEncodingRegistry by lazy { Encodings.newDefaultEncodingRegistry() }

fun modelBindingFingerprint(binding: ModelBindingProfile): String {
    val canonical = buildString {
        append(binding.bindingId).append('\n')
        append(binding.provider).append('\n')
        append(binding.model).append('\n')
        append(binding.modelDigest.orEmpty()).append('\n')
        append(binding.contextWindowTokens).append('\n')
        binding.capabilities.sorted().forEach { append(it).append('\n') }
        binding.configuration.toSortedMap().forEach { (key, value) -> append(key).append('=').append(value).append('\n') }
    }
    return sha256Utf8(canonical)
}
