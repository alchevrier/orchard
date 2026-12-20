@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.orchard.backend.attention

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

const val PROJECT_COMPLETION_CONTRACT_VERSION = 1
const val PURPOSE_CLAIM_DEFINED = "DEFINED"
const val PURPOSE_CLAIM_IMPLEMENTED_UNVERIFIED = "IMPLEMENTED_UNVERIFIED"
const val PURPOSE_CLAIM_EVIDENCE_FAILED = "EVIDENCE_FAILED"
const val PURPOSE_CLAIM_EVIDENCE_PASSED = "EVIDENCE_PASSED"
const val PURPOSE_CLAIM_ACCEPTED = "ACCEPTED"

@Serializable
data class PurposeDependencyControl(
    val capability: String,
    val absenceKind: String,
    val absenceMethod: String,
)

@Serializable
data class PurposeClaimDefinition(
    val claimId: String,
    val outcome: String,
    val statement: String,
    val verificationKind: String,
    val verificationMethod: String,
    val observationBoundary: String,
    val requiredSkillIds: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val dependencyControl: PurposeDependencyControl? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val unverifiedCapability: String? = null,
)

@Serializable
data class ProjectCompletionContract(
    val formatVersion: Int = PROJECT_COMPLETION_CONTRACT_VERSION,
    val projectId: Int,
    val genesisId: Long,
    val genesisRevision: Int,
    val genesisHash: String,
    val purpose: String,
    val intendedOutcomes: List<String>,
    val claims: List<PurposeClaimDefinition>,
    val nonGoals: List<String>,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val deliveryBasis: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val hash: String = "",
)

@Serializable
data class PurposeReview(
    val contractHash: String,
    val claimId: String,
    val revision: String,
    val evidenceId: Long,
    val absenceEvidenceId: Long,
    val accepted: Boolean,
    val authority: String,
)

@Serializable
data class PurposeClaimAcceptance(
    val claimId: String,
    val contractHash: String,
    val targetRevision: String,
    val accepted: Boolean,
    val authority: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val pair: PurposeEvidenceLink? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val runId: Long? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val objective: AttentionObjective? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val transition: AttentionTransition? = null,
)

@Serializable
data class PurposeEvidenceLink(
    val claimId: String,
    val contractHash: String,
    val evidenceId: Long,
    val observationBoundary: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val absenceEvidenceId: Long? = null,
)

@Serializable
data class PurposeObservation(
    val contractHash: String,
    val claimId: String,
    val evidenceId: Long,
    val authorityThrough: Long,
    val pair: PurposeEvidenceLink?,
    val objective: AttentionObjective?,
    val nextCheck: String?,
    val planHash: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val transition: AttentionTransition? = null,
)
