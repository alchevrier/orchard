package com.orchard.backend.analysis

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@SerialName("com.orchard.backend.attention.RepositoryRelationship")
data class RepositoryRelationship(
    val scopeId: String,
    val source: String,
    val target: String,
    val graphRelation: String? = null,
)

fun List<RepositoryRelationship>.endpointPaths() = flatMap { listOf(it.source, it.target) }.distinct()

private val quotedPath = Regex("""(["'`])([A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)+)\1""")

fun String.quotedRepositoryPaths(): Sequence<String> = quotedPath.findAll(this).map { it.groupValues[2] }
