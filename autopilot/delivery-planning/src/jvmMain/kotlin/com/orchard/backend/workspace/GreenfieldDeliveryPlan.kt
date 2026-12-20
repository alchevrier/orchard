package com.orchard.backend.workspace

import com.orchard.backend.agent.JavaApiCheck
import com.orchard.backend.attention.AttentionObjective
import java.nio.file.Path
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

fun WorkDefinitionSubmission.capabilityCriteria(files: List<GreenfieldFileOperation>): List<Int> =
    files.flatMap { it.criterionIndexes.ifEmpty { acceptanceCriteria.indices.toList() } }.distinct().sorted()

fun WorkDefinitionSubmission.requiresPackage(name: String): Boolean =
    (listOf(requestedOutcome, requiredBehavior, regressionCriterion) + constraints + scope +
        acceptanceCriteria.flatMap { listOf(it.description, it.verification) })
        .any { it.contains(name, ignoreCase = true) }

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GreenfieldDeliveryBasis(
    val dispatchId: Long,
    val genesisHash: String,
    val definitionHash: String,
    val repositoryRevision: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val buildReceiptHash: String? = null,
)

@Serializable
data class PackageAlternative(val prerequisite: String, val alternative: String)

@Serializable
data class DependencyJustification(
    val prerequisite: String,
    val criterionIndex: Int,
    val purpose: String,
    val lossIfOmitted: String,
    val check: JavaApiCheck,
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GreenfieldFileOperation(
    val path: String,
    val action: GreenfieldFileAction,
    val purpose: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val compilePackages: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val alternatives: List<PackageAlternative> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val criterionIndexes: List<Int> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val justifications: List<DependencyJustification> = emptyList(),
)

@Serializable
enum class GreenfieldFileAction { CREATE, MODIFY }

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GreenfieldDeliveryPlan(
    val basis: GreenfieldDeliveryBasis,
    val files: List<GreenfieldFileOperation>,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val successor: CompileSuccessor? = null,
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class CompileSuccessor(
    val sourceRunId: Long,
    val sourcePlanHash: String,
    val sourceDefinitionHash: String,
    val failedChecks: List<Long>,
    val inspectionHash: String,
    val missingPackage: String?,
    val affectedPaths: List<String>,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val revisionObjective: AttentionObjective? = null,
) {
    val basisHash: String get() = stagedPlanHash(Json.encodeToString(this))
}
