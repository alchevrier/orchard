@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.orchard.backend.attention

import com.orchard.backend.workspace.EvidenceRecord
import com.orchard.backend.workspace.AcceptanceCriterion
import com.orchard.backend.workspace.AcceptanceContract
import com.orchard.backend.workspace.CRITERION_AUTOMATED
import com.orchard.backend.workspace.DefaultDeliveryWorkflow
import com.orchard.backend.workspace.WorkDefinitionManifest
import com.orchard.backend.workspace.admittedAcceptanceVerifications
import com.orchard.backend.workspace.WorkflowEvent
import com.orchard.backend.workspace.GENESIS_READY
import com.orchard.backend.workspace.ProjectGenesisRevision
import com.orchard.backend.ledger.loadRecoverableJsonl
import com.orchard.backend.workspace.stagedPlanHash
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Instant
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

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

@Serializable
internal data class ObservedOutcomeCheck(
    val statement: String,
    val evidenceIds: List<Long>,
    val decision: CapabilityDecision,
)

/** Resolve only the admitted check, not the adequacy of that check or the dependency's necessity. */
internal fun com.orchard.backend.workspace.WorkflowRunView.observedOutcomeChecks(
    planHash: String?, revision: String,
): List<ObservedOutcomeCheck> {
    val contract = purposeContract?.takeIf {
        planHash != null && it.hash == context.purposeContractHash && it.projectId == context.projectId
    } ?: return emptyList()
    val records = evidence.filter { it.revision == revision }.associateBy { it.evidenceId }
    return purposeObservations.filter { it.contractHash == contract.hash && it.planHash == planHash }
        .groupBy { it.claimId }.mapNotNull { (id, captures) ->
            val claim = contract.claims.singleOrNull { it.claimId == id } ?: return@mapNotNull null
            val checks = captures.mapNotNull { records[it.evidenceId] }.filter {
                it.kind == claim.verificationKind && it.command == claim.verificationMethod
            }.distinctBy { it.evidenceId }
            if (checks.isEmpty()) return@mapNotNull null
            val result = when {
                checks.all { it.passed && it.exitCode == 0 } -> CapabilityDecision.SUPPORTED
                checks.all { !it.passed && it.exitCode != 0 } -> CapabilityDecision.CONTRADICTED
                else -> CapabilityDecision.UNRESOLVED
            }
            ObservedOutcomeCheck(claim.statement, checks.map { it.evidenceId }.sorted(), result)
        }.distinct()
}

@Serializable
data class PurposeClaimState(
    val claimId: String,
    val state: String,
    val evidenceIds: List<Long> = emptyList(),
    val missingSkillIds: List<String> = emptyList(),
)

@Serializable
data class PurposeSkillExecution(
    val skillId: String,
    val skillVersion: Int,
    val contractHash: String,
    val claimId: String,
    val inputHash: String,
    val outputHash: String,
    val schemaValid: Boolean,
)

@Serializable
data class ProjectCompletionAssessment(
    val done: Boolean,
    val targetRevision: String,
    val claimStates: List<PurposeClaimState>,
    val diagnostics: List<String>,
)

@Serializable
data class ProjectCompletionAuthorityEvent(
    val eventId: Long,
    val contract: ProjectCompletionContract? = null,
    val evidenceLink: PurposeEvidenceLink? = null,
    val acceptance: PurposeClaimAcceptance? = null,
    val recordedAt: String = Instant.now().toString(),
)

interface ProjectCompletionAuthorityStore {
    fun load(): List<ProjectCompletionAuthorityEvent>
    fun appendNext(create: (eventId: Long, previous: List<ProjectCompletionAuthorityEvent>) -> ProjectCompletionAuthorityEvent): ProjectCompletionAuthorityEvent
}

class TransientProjectCompletionAuthorityStore : ProjectCompletionAuthorityStore {
    private val events = mutableListOf<ProjectCompletionAuthorityEvent>()

    @Synchronized
    override fun load(): List<ProjectCompletionAuthorityEvent> = events.toList()

    @Synchronized
    override fun appendNext(
        create: (eventId: Long, previous: List<ProjectCompletionAuthorityEvent>) -> ProjectCompletionAuthorityEvent,
    ): ProjectCompletionAuthorityEvent {
        val event = create(events.size + 1L, events.toList())
        validateProjectCompletionEvent(event, events)
        events += event
        return event
    }
}

class FileProjectCompletionAuthorityStore(private val directory: Path) : ProjectCompletionAuthorityStore {
    private val path = directory.resolve("project-completion-authority.jsonl")
    private val lockPath = directory.resolve("project-completion-authority.lock")
    private val json = Json { encodeDefaults = true }

    @Synchronized
    override fun load(): List<ProjectCompletionAuthorityEvent> {
        Files.createDirectories(directory)
        return FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { lock ->
            lock.lock().use { loadUnlocked() }
        }
    }

    @Synchronized
    override fun appendNext(
        create: (eventId: Long, previous: List<ProjectCompletionAuthorityEvent>) -> ProjectCompletionAuthorityEvent,
    ): ProjectCompletionAuthorityEvent {
        Files.createDirectories(directory)
        return FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { lock ->
            lock.lock().use {
                val events = loadUnlocked()
                val event = create(events.size + 1L, events)
                validateProjectCompletionEvent(event, events)
                val payload = json.encodeToString(event)
                val line = json.encodeToString(ProjectCompletionEnvelope(value = event, checksum = stagedPlanHash(payload))) + "\n"
                FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND).use { channel ->
                    val bytes = ByteBuffer.wrap(line.toByteArray(Charsets.UTF_8))
                    while (bytes.hasRemaining()) channel.write(bytes)
                    channel.force(true)
                }
                FileChannel.open(directory, StandardOpenOption.READ).use { it.force(true) }
                event
            }
        }
    }

    private fun loadUnlocked(): List<ProjectCompletionAuthorityEvent> = mutableListOf<ProjectCompletionAuthorityEvent>().also { events ->
        loadRecoverableJsonl(path, "project-completion-authority") { line, recordNumber ->
            val envelope = json.decodeFromString<ProjectCompletionEnvelope>(line)
            require(envelope.version == PROJECT_COMPLETION_STORE_VERSION) { "Unsupported project completion authority format ${envelope.version}." }
            require(envelope.checksum == stagedPlanHash(json.encodeToString(envelope.value))) {
                "Checksum mismatch in project completion authority event $recordNumber."
            }
            validateProjectCompletionEvent(envelope.value, events)
            events += envelope.value
            envelope.value
        }
    }
}

class ProjectCompletionAuthorityService(
    private val store: ProjectCompletionAuthorityStore = TransientProjectCompletionAuthorityStore(),
) {
    fun events(): List<ProjectCompletionAuthorityEvent> = store.load()

    private val contracts = mutableMapOf<String, ProjectCompletionContract>()

    @Synchronized
    internal fun contract(hash: String): ProjectCompletionContract = contracts.getOrPut(hash) {
        store.load().mapNotNull { it.contract }.single { it.hash == hash }
    }

    @Synchronized
    internal fun ensureDeliveryContract(
        genesis: ProjectGenesisRevision, manifest: WorkDefinitionManifest, design: AcceptanceContract?,
    ): ProjectCompletionContract {
        val contract = compileDeliveryContract(genesis, manifest, design)
        val existing = store.load().mapNotNull { it.contract }.firstOrNull { it.hash == contract.hash }
        if (existing == null) store.appendNext { id, _ -> ProjectCompletionAuthorityEvent(id, contract = contract) }
        contracts[contract.hash] = contract
        return contract
    }

    fun recordContract(genesis: ProjectGenesisRevision, claims: List<PurposeClaimDefinition>): ProjectCompletionContract =
        requireNotNull(store.appendNext { eventId, previous ->
            val contract = compileProjectCompletionContract(genesis, claims)
            require(previous.mapNotNull { it.contract }.none {
                it.projectId == contract.projectId && it.genesisHash == contract.genesisHash && it.deliveryBasis == null
            }) { "Project completion contract already exists for this purpose revision." }
            ProjectCompletionAuthorityEvent(eventId, contract = contract)
        }.contract)

    fun linkEvidence(
        contractHash: String, claimId: String, evidenceId: Long, observationBoundary: String,
        absenceEvidenceId: Long? = null,
    ): PurposeEvidenceLink =
        requireNotNull(store.appendNext { eventId, _ ->
            ProjectCompletionAuthorityEvent(
                eventId,
                evidenceLink = PurposeEvidenceLink(claimId, contractHash, evidenceId, observationBoundary, absenceEvidenceId),
            )
        }.evidenceLink)

    fun recordAcceptance(
        contractHash: String,
        claimId: String,
        targetRevision: String,
        accepted: Boolean,
        authority: String,
    ): PurposeClaimAcceptance = requireNotNull(store.appendNext { eventId, _ ->
        ProjectCompletionAuthorityEvent(
            eventId,
            acceptance = PurposeClaimAcceptance(claimId, contractHash, targetRevision, accepted, authority),
        )
    }.acceptance)

    @Synchronized
    internal fun review(
        runId: Long, review: PurposeReview, records: List<WorkflowEvent>,
        transition: (OutcomeChallenge, List<OutcomeChallenge>, List<OutcomeChallenge>) -> AttentionTransition?,
    ): PurposeClaimAcceptance {
        val pair = records.asReversed().firstNotNullOfOrNull { event ->
            event.purposeObservations.singleOrNull { it.contractHash == review.contractHash && it.claimId == review.claimId }
        }?.pair
        require(pair != null && pair.evidenceId == review.evidenceId && pair.absenceEvidenceId == review.absenceEvidenceId) {
            "Review requires the latest observed pair."
        }
        val selected = records.filter { it.eventId == pair.evidenceId || it.eventId == pair.absenceEvidenceId }
        require(selected.size == 2 && selected.all {
            it.runId == runId && it.evidence?.revision == review.revision && it.evidence.passed && it.evidence.exitCode == 0
        }) { "Both controls must pass on the reviewed run and revision." }
        val contract = contract(review.contractHash)
        val claim = contract.claims.single { it.claimId == review.claimId }
        val acceptance = PurposeClaimAcceptance(review.claimId, review.contractHash, review.revision,
            review.accepted, review.authority.trim(), pair, runId)
        val history = store.load()
        history.mapNotNull { it.acceptance }.lastOrNull { it.pair == pair }?.let {
            require(it.copy(objective = null, transition = null) == acceptance) { "This evidence pair was already reviewed." }
            return it
        }
        return requireNotNull(store.appendNext { id, previous ->
            val event = ProjectCompletionAuthorityEvent(id, acceptance = acceptance)
            val before = dependencyChallenges(contract, review.revision, records, previous)
            val challenges = dependencyChallenges(contract, review.revision, records, previous + event)
            val current = requireNotNull(challenges.singleOrNull { it.claim.method == "${contract.hash}:${claim.claimId}" }) {
                "The observations no longer match the contract."
            }
            val change = transition(current, before, challenges)
            event.copy(acceptance = acceptance.copy(objective = change?.objective, transition = change))
        }.acceptance)
    }

    fun assess(
        contractHash: String,
        targetRevision: String,
        evidence: List<EvidenceRecord>,
        implementedClaimIds: Set<String> = emptySet(),
        skillExecutions: List<PurposeSkillExecution> = emptyList(),
    ): ProjectCompletionAssessment {
        val events = store.load()
        val contract = requireNotNull(events.mapNotNull { it.contract }.singleOrNull { it.hash == contractHash }) {
            "Project completion contract does not exist."
        }
        return assessProjectCompletion(
            contract,
            targetRevision,
            evidence,
            events.mapNotNull { it.evidenceLink }.filter { it.contractHash == contractHash },
            events.mapNotNull { it.acceptance }.filter { it.contractHash == contractHash },
            implementedClaimIds,
            skillExecutions,
        )
    }

    internal fun observe(
        projectId: Int, genesisHash: String, runId: Long, evidence: EvidenceRecord, prior: List<WorkflowEvent>,
        planHash: String? = null, deliveryHash: String? = null,
        transition: (OutcomeChallenge, List<OutcomeChallenge>, List<OutcomeChallenge>) -> AttentionTransition?,
    ): List<PurposeObservation> {
        val events = store.load()
        val applicable = events.mapNotNull { it.contract }.filter {
            it.projectId == projectId && it.genesisHash == genesisHash &&
                (it.deliveryBasis == null || it.hash == deliveryHash)
        }
        val records = prior.filter { event ->
            event.runId == runId && event.evidence?.revision == evidence.revision &&
                event.purposeObservations.any { it.planHash == planHash }
        }
        val captures = applicable.flatMap { contract -> contract.claims.mapNotNull { claim ->
            val control = claim.dependencyControl ?: return@mapNotNull null
            fun EvidenceRecord.outcome() = kind == claim.verificationKind && command == claim.verificationMethod
            fun EvidenceRecord.absence() = kind == control.absenceKind && command == control.absenceMethod
            if (!evidence.outcome() && !evidence.absence()) return@mapNotNull null
            val other = records.asReversed().firstNotNullOfOrNull { event ->
                event.evidence?.takeIf { record ->
                    event.purposeObservations.any { it.contractHash == contract.hash && it.claimId == claim.claimId &&
                            it.evidenceId == record.evidenceId && it.planHash == planHash } &&
                        (if (evidence.outcome()) record.absence() else record.outcome())
                }
            }
            val pair = other?.let {
                val outcome = if (evidence.outcome()) evidence else it
                val absence = if (evidence.absence()) evidence else it
                PurposeEvidenceLink(claim.claimId, contract.hash, outcome.evidenceId, claim.observationBoundary, absence.evidenceId)
            }
            val nextCheck = when {
                !evidence.passed -> evidence.command
                other != null && !other.passed -> other.command
                pair != null -> null
                evidence.outcome() -> control.absenceMethod
                else -> claim.verificationMethod
            }
            PurposeObservation(contract.hash, claim.claimId, evidence.evidenceId, events.last().eventId, pair,
                null, nextCheck, planHash)
        } }
        if (captures.isEmpty()) return emptyList()
        // A shared check can affect several criteria. Evaluate the whole event, never a partial pair set.
        val pending = WorkflowEvent(evidence.evidenceId, runId, evidence, purposeObservations = captures)
        return captures.groupBy { it.contractHash }.flatMap { (hash, observations) ->
            val contract = applicable.single { it.hash == hash }
            val before = dependencyChallenges(contract, evidence.revision, records, events)
            val after = dependencyChallenges(contract, evidence.revision, records + pending, events)
            observations.map { capture ->
                val trigger = after.single { it.claim.method == "$hash:${capture.claimId}" }
                val change = transition(trigger, before, after)
                capture.copy(objective = change?.objective, transition = change)
            }
        }
    }

    internal fun dependencyChallenges(
        projectId: Int, genesisHash: String, revision: String, evidence: List<WorkflowEvent>,
    ): List<OutcomeChallenge> {
        val events = store.load()
        return events.mapNotNull { it.contract }.filter {
            it.projectId == projectId && it.genesisHash == genesisHash
        }.flatMap { contract -> dependencyChallenges(contract, revision, evidence, events) }
    }

    private fun dependencyChallenges(
        contract: ProjectCompletionContract, revision: String, evidence: List<WorkflowEvent>,
        events: List<ProjectCompletionAuthorityEvent>,
    ): List<OutcomeChallenge> {
        val records = evidence.filter { it.evidence?.revision == revision }
        val linked = events.mapNotNull { event -> event.evidenceLink?.let { event.eventId to it } } +
            records.flatMap { event -> event.purposeObservations.mapNotNull { capture ->
                capture.pair?.let { capture.authorityThrough to it }
            } }
        val links = linked.map { it.second }.filter { it.contractHash == contract.hash }
        val acceptances = events.mapNotNull { it.acceptance }.filter { review ->
            review.contractHash == contract.hash && review.targetRevision == revision &&
                (review.pair == null || records.any { record -> record.runId == review.runId &&
                    record.purposeObservations.any { it.pair == review.pair } })
        }
        val byId = records.associateBy { requireNotNull(it.evidence).evidenceId }
        val assessment = assessProjectCompletion(contract, revision, records.mapNotNull { it.evidence }, links, acceptances)
        return contract.claims.mapNotNull { claim ->
            val control = claim.dependencyControl ?: return@mapNotNull null
            val pairs = linked.mapNotNull pair@{ (through, captured) ->
                val link = captured.takeIf {
                    it.contractHash == contract.hash && it.claimId == claim.claimId &&
                        it.observationBoundary == claim.observationBoundary && it.absenceEvidenceId != null
                } ?: return@pair null
                val outcome = byId[link.evidenceId] ?: return@pair null
                val absence = byId[link.absenceEvidenceId] ?: return@pair null
                val check = requireNotNull(outcome.evidence)
                val omitted = requireNotNull(absence.evidence)
                if (outcome.runId != absence.runId || check.kind != claim.verificationKind ||
                    check.command != claim.verificationMethod || omitted.kind != control.absenceKind ||
                    omitted.command != control.absenceMethod) return@pair null
                through to listOf(check, omitted)
            }
            val pending = records.filter { event ->
                event.purposeObservations.any { it.contractHash == contract.hash && it.claimId == claim.claimId &&
                    it.evidenceId == event.evidence?.evidenceId && it.pair == null }
            }
            if (pairs.isEmpty() && pending.isEmpty()) return@mapNotNull null
            val state = assessment.claimStates.single { it.claimId == claim.claimId }
            val observations = (pairs.flatMap { it.second } + pending.mapNotNull { it.evidence }).distinctBy { it.evidenceId }
            val lastPair = pairs.distinctBy { it.second }.maxOfOrNull { it.first }
            val reviewed = events.any { event ->
                lastPair != null && event.eventId > lastPair && event.acceptance?.let {
                    it in acceptances && it.claimId == claim.claimId && it.accepted
                } == true
            }
            val verified = reviewed && state.state == PURPOSE_CLAIM_ACCEPTED &&
                acceptances.none { it.claimId == claim.claimId && !it.accepted } &&
                state.evidenceIds.all { byId[it]?.evidence?.passed == true } &&
                observations.all { it.passed && it.exitCode == 0 }
            OutcomeChallenge(
                AcceptanceCriterion(claim.statement, claim.verificationMethod),
                AttentionClaim(control.capability, AttentionCondition.NECESSARY, claim.observationBoundary,
                    "${contract.hash}:${claim.claimId}", revision),
                observations.map { "evidence:${it.evidenceId}:${it.outputHash}" }.sorted(),
                if (verified) CapabilityDecision.CONTRADICTED else CapabilityDecision.UNRESOLVED,
                pairs.mapTo(mutableSetOf()) { byId.getValue(it.second.first().evidenceId).runId }
                    .filterTo(mutableSetOf()) { id -> acceptances.any {
                        it.claimId == claim.claimId && it.accepted && (it.runId == null || it.runId == id)
                    } },
            )
        }
    }
}

internal data class OutcomeChallenge(
    val criterion: AcceptanceCriterion,
    val claim: AttentionClaim,
    val references: List<String>,
    val decision: CapabilityDecision,
    val runIds: Set<Long>,
) {
    fun matches(capability: String, admitted: AcceptanceCriterion): Boolean =
        claim.capability == capability && criterion == admitted
}

internal fun List<OutcomeChallenge>.outcomeEdges(
    requirement: AttentionRequirement, admitted: List<AcceptanceCriterion>,
): List<Pair<AttentionRequirement, AttentionEvidence?>> {
    if (requirement.claim.condition != AttentionCondition.NECESSARY || isEmpty()) return emptyList()
    val coverage = requirement.criterionIndexes.associateWith { index ->
        filter { it.matches(requirement.claim.capability, admitted[index]) }
    }
    val matched = coverage.values.flatten()
    if (matched.isEmpty()) return emptyList()
    // Independent successes from different runs need not describe one working alternative.
    val commonRuns = matched.map { it.runIds }.reduce { shared, runs -> shared intersect runs }
    val missing = coverage.entries.firstOrNull { (_, checks) ->
        checks.isEmpty() || checks.any { it.decision != CapabilityDecision.CONTRADICTED }
    }?.key
    val complete = missing == null && commonRuns.isNotEmpty()
    val purpose = when {
        missing != null -> admitted[missing].description
        !complete -> "Verify all affected criteria together without ${requirement.claim.capability}."
        coverage.size == 1 -> admitted[coverage.keys.single()].description
        else -> requirement.purpose
    }
    val basis = matched.map { it.claim }.distinct().sortedBy { it.method }
    val claim = requirement.claim.copy(
        scope = basis.map { it.scope }.distinct().singleOrNull() ?: requirement.claim.scope,
        method = "outcome:${stagedPlanHash(Json.encodeToString(basis))}:${coverage.keys.joinToString(",")}",
    )
    val outcome = requirement.copy(claim = claim, purpose = purpose,
        criterionIndexes = missing?.let { listOf(it) } ?: requirement.criterionIndexes)
    val decision = if (complete) CapabilityDecision.CONTRADICTED else CapabilityDecision.UNRESOLVED
    return matched.flatMap { it.references }.distinct().map { reference ->
        outcome to AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL, reference, decision))
    }
}

internal fun compileDeliveryContract(
    genesis: ProjectGenesisRevision, manifest: WorkDefinitionManifest, design: AcceptanceContract?,
): ProjectCompletionContract {
    val definition = manifest.definition
    val delivery = requireNotNull(definition.greenfieldDelivery)
    require(delivery.basis.genesisHash == genesis.hash && genesis.admitted)
    val criteria = definition.acceptanceCriteria
    val checks = design?.criteria.orEmpty().filter { it.gate == CRITERION_AUTOMATED }
    val commands = admittedAcceptanceVerifications(criteria.map { it.verification })
    val claims = criteria.flatMapIndexed { index, criterion ->
        val exact = checks.singleOrNull { it.description == criterion.description &&
            it.verification == criterion.verification && it.verifiesAbsenceOf == null }
        val kind = exact?.let { DefaultDeliveryWorkflow.criterionEvidenceKind(it.criterionId) } ?: "ACCEPTANCE"
        val capabilities = delivery.files.filter { it.criterionIndexes.isEmpty() || index in it.criterionIndexes }
            .flatMap { it.compilePackages }.distinct().sorted()
        val outcome = (genesis.experience.primaryJourney + genesis.experience.accessibility)
            .firstOrNull { it == criterion.description } ?: genesis.experience.productPromise.trim()
        val base = PurposeClaimDefinition("criterion-$index", outcome,
            criterion.description, kind, criterion.verification, "delivery:${manifest.hash}:$index")
        if (capabilities.isEmpty()) listOf(base) else capabilities.map { capability ->
            val absence = checks.singleOrNull { it.verifiesAbsenceOf == capability &&
                it.verification != criterion.verification }
            val control = if (absence != null && (exact != null || commands.singleOrNull() == criterion.verification)) {
                PurposeDependencyControl(capability, DefaultDeliveryWorkflow.criterionEvidenceKind(absence.criterionId),
                    absence.verification)
            } else null
            base.copy(claimId = "${base.claimId}:$capability", dependencyControl = control,
                unverifiedCapability = capability.takeIf { control == null })
        }
    }
    val draft = compileProjectCompletionContract(genesis, claims).copy(
        deliveryBasis = stagedPlanHash("${manifest.hash}:${design?.hash.orEmpty()}"))
    return draft.copy(hash = projectCompletionContractHash(draft))
}

fun compileProjectCompletionContract(
    genesis: ProjectGenesisRevision,
    claims: List<PurposeClaimDefinition>,
): ProjectCompletionContract {
    require(genesis.phase == GENESIS_READY && genesis.admitted) { "Project purpose must be admitted before completion compilation." }
    require(genesis.productIntent.isNotBlank() && genesis.experience.productPromise.isNotBlank()) {
        "Admitted project purpose is incomplete."
    }
    require(claims.isNotEmpty() && claims.all { claim ->
        claim.claimId.isNotBlank() && claim.outcome.isNotBlank() && claim.statement.isNotBlank() &&
            claim.verificationKind.isNotBlank() && claim.verificationMethod.isNotBlank() && claim.observationBoundary.isNotBlank()
            && claim.requiredSkillIds.all(String::isNotBlank) && claim.requiredSkillIds.distinct().size == claim.requiredSkillIds.size
    }) { "Project completion claims are incomplete." }
    require(claims.map { it.claimId }.distinct().size == claims.size) { "Project completion claim IDs must be unique." }
    claims.forEach { claim ->
        claim.dependencyControl?.let { control ->
            require(control.capability.isNotBlank() && control.absenceKind.isNotBlank() &&
                control.absenceMethod.isNotBlank() && control.absenceMethod != claim.verificationMethod) {
                "A dependency control needs a distinct check establishing absence."
            }
        }
    }
    val admittedOutcomes = (listOf(genesis.experience.productPromise) + genesis.experience.primaryJourney +
        genesis.experience.accessibility).map(String::trim).filter(String::isNotEmpty).distinct()
    require(claims.all { it.outcome in admittedOutcomes }) { "Project completion claim does not trace to an admitted outcome." }
    val draft = ProjectCompletionContract(
        projectId = genesis.projectId,
        genesisId = genesis.genesisId,
        genesisRevision = genesis.revision,
        genesisHash = genesis.hash,
        purpose = genesis.productIntent,
        intendedOutcomes = admittedOutcomes,
        claims = claims.sortedBy { it.claimId },
        nonGoals = genesis.experience.mustNotFeelLike.distinct(),
    )
    return draft.copy(hash = projectCompletionContractHash(draft))
}

fun assessProjectCompletion(
    contract: ProjectCompletionContract,
    targetRevision: String,
    evidence: List<EvidenceRecord>,
    evidenceLinks: List<PurposeEvidenceLink>,
    acceptances: List<PurposeClaimAcceptance>,
    implementedClaimIds: Set<String> = emptySet(),
    skillExecutions: List<PurposeSkillExecution> = emptyList(),
): ProjectCompletionAssessment {
    val diagnostics = mutableListOf<String>()
    if (contract.deliveryBasis != null) diagnostics += "A delivery control assessment cannot establish project completion."
    if (contract.hash != projectCompletionContractHash(contract)) diagnostics += "Project completion contract hash is invalid."
    val evidenceById = evidence.associateBy { it.evidenceId }
    val claimStates = contract.claims.map { claim ->
        val matchingEvidence = evidenceLinks.filter { link ->
            link.claimId == claim.claimId && link.contractHash == contract.hash &&
                link.observationBoundary == claim.observationBoundary
        }.mapNotNull { evidenceById[it.evidenceId] }.filter {
            it.kind == claim.verificationKind && it.command == claim.verificationMethod && it.revision == targetRevision
        }
        val passingEvidence = matchingEvidence.filter { it.passed }
        val satisfiedSkillIds = skillExecutions.filter {
            it.contractHash == contract.hash && it.claimId == claim.claimId && it.skillVersion > 0 &&
                it.inputHash.matches(SHA256) && it.outputHash.matches(SHA256) && it.schemaValid
        }.mapTo(hashSetOf()) { it.skillId }
        val missingSkillIds = claim.requiredSkillIds.filter { it !in satisfiedSkillIds }.sorted()
        val accepted = acceptances.any {
            it.claimId == claim.claimId && it.contractHash == contract.hash &&
                it.targetRevision == targetRevision && it.accepted && it.authority.isNotBlank()
        }
        val state = when {
            passingEvidence.isNotEmpty() && accepted && missingSkillIds.isEmpty() -> PURPOSE_CLAIM_ACCEPTED
            passingEvidence.isNotEmpty() -> PURPOSE_CLAIM_EVIDENCE_PASSED
            matchingEvidence.isNotEmpty() -> PURPOSE_CLAIM_EVIDENCE_FAILED
            claim.claimId in implementedClaimIds -> PURPOSE_CLAIM_IMPLEMENTED_UNVERIFIED
            else -> PURPOSE_CLAIM_DEFINED
        }
        if (missingSkillIds.isNotEmpty()) diagnostics += "Purpose-linked claim ${claim.claimId} lacks required skills: ${missingSkillIds.joinToString()}."
        if (state != PURPOSE_CLAIM_ACCEPTED) diagnostics += "Purpose-linked claim ${claim.claimId} is $state."
        PurposeClaimState(claim.claimId, state, matchingEvidence.map { it.evidenceId }.sorted(), missingSkillIds)
    }
    return ProjectCompletionAssessment(
        done = diagnostics.isEmpty() && claimStates.isNotEmpty(),
        targetRevision = targetRevision,
        claimStates = claimStates,
        diagnostics = diagnostics,
    )
}

fun projectCompletionContractHash(contract: ProjectCompletionContract): String = stagedPlanHash(
    purposeJson.encodeToString(contract.copy(hash = "")),
)

private val purposeJson = Json { encodeDefaults = true }
private const val PROJECT_COMPLETION_STORE_VERSION = 1
private val SHA256 = Regex("[0-9a-f]{64}")

@Serializable
private data class ProjectCompletionEnvelope(
    val version: Int = PROJECT_COMPLETION_STORE_VERSION,
    val value: ProjectCompletionAuthorityEvent,
    val checksum: String,
)

private fun validateProjectCompletionEvent(
    event: ProjectCompletionAuthorityEvent,
    previous: List<ProjectCompletionAuthorityEvent>,
) {
    require(event.eventId == previous.size + 1L && event.recordedAt.isNotBlank()) {
        "Project completion authority event identity is invalid."
    }
    require(listOfNotNull(event.contract, event.evidenceLink, event.acceptance).size == 1) {
        "Project completion authority event must contain exactly one record."
    }
    event.contract?.let { contract ->
        require(contract.hash == projectCompletionContractHash(contract)) { "Project completion contract hash is invalid." }
    }
    event.evidenceLink?.let { link ->
        val contract = previous.mapNotNull { it.contract }.singleOrNull { it.hash == link.contractHash }
        require(contract != null && contract.claims.any { it.claimId == link.claimId } &&
            link.evidenceId > 0 && link.observationBoundary.isNotBlank()
        ) { "Purpose evidence link authority is invalid." }
        link.absenceEvidenceId?.let { id ->
            require(id > 0 && id != link.evidenceId && contract.claims.any {
                it.claimId == link.claimId && it.dependencyControl != null && it.observationBoundary == link.observationBoundary
            }) { "A dependency control requires separate evidence at its admitted boundary." }
        }
    }
    event.acceptance?.let { acceptance ->
        val contract = previous.mapNotNull { it.contract }.singleOrNull { it.hash == acceptance.contractHash }
        require(contract != null && contract.claims.any { it.claimId == acceptance.claimId } &&
            acceptance.targetRevision.matches(Regex("[0-9a-f]{40}")) && acceptance.authority.isNotBlank()
        ) { "Purpose claim acceptance authority is invalid." }
    }
}