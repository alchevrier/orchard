package com.orchard.backend.vector

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OllamaRequestTest {
    @Test
    fun streamingJsonSettingsAreAlwaysSerialized() {
        val request = OllamaGenerateRequest(
            model = "phi3:mini",
            prompt = "test",
            stream = true,
            format = "json",
            think = false,
            options = OllamaOptions(temperature = 0, seed = 42),
        )

        val payload = Json.encodeToString(request)

        assertTrue("\"stream\":true" in payload)
        assertTrue("\"format\":\"json\"" in payload)
        assertTrue("\"think\":false" in payload)
    }

    @Test
    fun ollamaStreamReconcilesOnlyAfterTerminalFrame() {
        val response = reconcileOllamaStream(
            "{\"response\":\"{\\\"disposition\\\":\",\"done\":false}\n" +
                "{\"response\":\"\\\"ACCEPTED\\\"}\",\"done\":true,\"prompt_eval_count\":10,\"eval_count\":5}\n",
            Json { ignoreUnknownKeys = true },
        )

        assertEquals("{\"disposition\":\"ACCEPTED\"}", response.response)
        assertEquals(10, response.promptEvalCount)
        assertEquals(5, response.evalCount)
    }

    @Test
    fun incompleteOllamaStreamIsNotReconciled() {
        assertFailsWith<IllegalStateException> {
            reconcileOllamaStream(
                "{\"response\":\"partial\",\"done\":false}\n",
                Json { ignoreUnknownKeys = true },
            )
        }
    }

    @Test
    fun ollamaOptionsSerializeRequestedContextCapacity() {
        val options = OllamaOptions(
            temperature = 0,
            seed = 42,
            numPredict = 2_000,
            numContext = 131_072,
            numThread = 1,
        )

        val payload = Json.encodeToString(options)

        assertTrue("\"num_predict\":2000" in payload)
        assertTrue("\"num_ctx\":131072" in payload)
        assertTrue("\"num_thread\":1" in payload)
    }

    @Test
    fun routesProvenProfileByReliabilityAndHumanSatisfaction() {
        fun provider(id: String) = object : ModelProvider {
            override suspend fun triage(prompt: String): String = error("unused")
            override suspend fun plan(
                prompt: String,
                actionType: Int,
                entityType: Int,
                workspaceText: String,
            ): String = error("unused")
            override fun bindingProfile() = ModelBindingProfile(
                id,
                "test",
                id,
                14_000,
                setOf(MODEL_CAPABILITY_STRICT_JSON),
            )
        }
        val lowerSatisfaction = provider("lower-satisfaction")
        val preferred = provider("preferred")

        val selected = ModelProfileResolver.resolve(
            DefaultModelExecutionProfiles.boundedDefinitionReasoning,
            listOf(lowerSatisfaction, preferred),
            listOf(
                ModelBindingEvidence(modelBindingFingerprint(lowerSatisfaction.bindingProfile()), 12_000, 2_000, 10, 1.0, 1, 2, 7, 500),
                ModelBindingEvidence(modelBindingFingerprint(preferred.bindingProfile()), 12_000, 2_000, 10, 1.0, 7, 2, 1, 900),
            ),
        )

        assertEquals("preferred", selected.bindingProfile().bindingId)
    }
}
