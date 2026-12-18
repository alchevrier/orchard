package com.orchard.backend.vector

import com.orchard.backend.agent.DefinitionIntelligenceService
import com.orchard.backend.resource.MachineCapacityMonitor
import com.orchard.backend.resource.MachineCapacitySnapshot
import com.orchard.backend.resource.MachineResourceController
import com.orchard.backend.resource.TransientMachineUsagePolicyStore
import com.orchard.backend.workspace.WorkspaceStore
import com.orchard.backend.workspaceApi
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class ModelSetupApiTest {
    @Test
    fun `setup API recommends for machine capacity and applies every stage in one request`() = testApplication {
        val workspace = WorkspaceStore()
        val registry = ModelProviderRegistry(TransientModelProviderCatalogStore())
        val settings = TransientModelProfileSettingsStore()
        val resources = MachineResourceController(
            TransientMachineUsagePolicyStore(),
            object : MachineCapacityMonitor {
                override fun snapshot() = MachineCapacitySnapshot(32 * GIBIBYTE, 30 * GIBIBYTE, 10, 0.0)
            },
        )
        val intelligence = DefinitionIntelligenceService(workspace, registry.providers(), settings, resources)
        application { workspaceApi(workspace, definitionIntelligence = intelligence, modelProviderRegistry = registry) }

        val recommendations = client.get("/api/model-setup/recommendations")
        assertEquals(HttpStatusCode.OK, recommendations.status)
        val decodedRecommendations = Json.decodeFromString<ModelSetupRecommendations>(recommendations.bodyAsText())
        val expectedPlatform = LocalModelSetupRecommendations.detectPlatform()
        assertEquals(
            expectedPlatform,
            decodedRecommendations.detectedPlatform,
        )
        val expectedPresetPrefix = if (expectedPlatform == MODEL_SETUP_PLATFORM_APPLE_SILICON) "apple-silicon" else "classic-pc"
        assertEquals("$expectedPresetPrefix-32gb", decodedRecommendations.recommendedPresetId)

        val applied = client.post("/api/model-setup/presets/apple-silicon-32gb/apply")
        assertEquals(HttpStatusCode.OK, applied.status)
        val result = Json.decodeFromString<ModelSetupApplication>(applied.bodyAsText())
        assertEquals("apple-silicon-32gb", result.preset.presetId)
        assertEquals(setOf("qwen3:14b", "qwen2.5-coder:14b"), registry.catalog().bindings.map { it.model }.toSet())
        assertEquals(6, result.profiles.size)
        assertTrue(result.profiles.all { it.override?.preferredBindingId in result.preset.catalog.bindings.map { binding -> binding.bindingId } })
        registry.close()
    }

    private companion object {
        const val GIBIBYTE = 1_073_741_824L
    }
}
