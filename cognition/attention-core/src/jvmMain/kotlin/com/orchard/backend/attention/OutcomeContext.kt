package com.orchard.backend.attention

import kotlinx.serialization.Serializable

@Serializable
data class EnvironmentKnowledge(
    val hostPlatform: String,
    val workerAccess: String,
    val workerAccessHash: String?,
    val deliveredRuntime: String,
)

@Serializable
data class OutcomeAttention(
    val genesisHash: String?,
    val designHash: String?,
    val audience: String?,
    val open: List<OutcomeHypothesis>,
    val authorityBlocker: String?,
    val environment: EnvironmentKnowledge,
    val runtimeIndexes: List<Int>,
    val protectedFilesHash: String? = null,
)
