@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.orchard.backend.analysis

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

@Serializable
data class RepositoryIntelligenceManifestKey(
    val repositoryId: Int,
    val commitHash: String,
    val extractorVersion: Int,
    val policyVersion: Int,
)

@Serializable
data class RepositoryIntelligenceContextTrace(
    val graphQuery: String,
    val acceptedScope: List<String>,
    val anchorPaths: List<String>,
    val selectedNodeIds: List<String>,
    val selectedPaths: List<String>,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val omittedPaths: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val unresolvedBoundaryIds: List<String> = emptyList(),
)

@Serializable
data class RepositoryCoordinateResolution(
    val coordinateId: String,
    val path: String,
    val nodeId: String,
    val contentHash: String,
)
