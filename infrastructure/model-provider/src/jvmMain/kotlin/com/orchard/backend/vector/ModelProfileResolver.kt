package com.orchard.backend.vector

object ModelProfileResolver {
    fun resolve(
        profile: ModelExecutionProfile,
        providers: List<ModelProvider>,
        evidence: List<ModelBindingEvidence> = emptyList(),
    ): ModelProvider {
        val compatible = providers
            .filter { provider ->
                val binding = provider.bindingProfile()
                binding.contextWindowTokens >= profile.inputBudgetTokens + profile.outputBudgetTokens &&
                    binding.capabilities.containsAll(profile.requiredCapabilities)
            }
                    .let(::applyProviderPolicy)
        if (compatible.isEmpty()) throw IllegalStateException("No installed model satisfies execution profile ${profile.id}")
        val proven = compatible.mapNotNull { provider ->
            evidence.singleOrNull {
                it.bindingFingerprint == modelBindingFingerprint(provider.bindingProfile()) &&
                    it.inputBudgetTokens == profile.inputBudgetTokens &&
                    it.outputBudgetTokens == profile.outputBudgetTokens &&
                    it.sampleCount >= MIN_ROUTING_SAMPLES &&
                    it.schemaValidityRate >= MIN_SCHEMA_VALIDITY
            }?.let { provider to it }
        }
        return proven.maxWithOrNull(
            compareBy<Pair<ModelProvider, ModelBindingEvidence>> { it.second.schemaValidityRate }
                .thenBy { it.second.acceptanceRate }
                .thenBy { it.second.unchangedAcceptanceRate }
                .thenByDescending { it.second.medianLatencyMillis }
        )?.first ?: compatible.minBy { it.bindingProfile().contextWindowTokens }
    }

    private const val MIN_ROUTING_SAMPLES = 3
    private const val MIN_SCHEMA_VALIDITY = 0.8

    private fun applyProviderPolicy(providers: List<ModelProvider>): List<ModelProvider> {
        val local = providers.filter { it.bindingProfile().configuration["locality"] == PROVIDER_LOCALITY_LOCAL }
        val requiresLocalPreference = providers.any {
            it.bindingProfile().configuration["providerPolicy"] in setOf(
                PROVIDER_POLICY_LOCAL_PREFERRED,
                PROVIDER_POLICY_CLOUD_ESCALATION_ONLY,
            )
        }
        return if (requiresLocalPreference && local.isNotEmpty()) local else providers
    }
}
