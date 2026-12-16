package com.orchard.backend.attention

import com.orchard.backend.analysis.RepositoryExecutionPlan
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.serialization.json.Json
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable
enum class AttentionCondition { AVAILABLE, APPLICABLE, NECESSARY }

@Serializable
enum class AttentionEvidenceKind { LOCAL, RESEARCH, VERIFIED_DISCOVERY }

/** Compare the same obligation and check in one environment. An absent control is not a failed control. */
@Serializable
data class DependencyTrial(
    val withDependency: CapabilityDecision,
    val withoutDependency: CapabilityDecision,
) {
    val necessity: CapabilityDecision get() = when {
        withDependency != CapabilityDecision.SUPPORTED -> CapabilityDecision.UNRESOLVED
        withoutDependency == CapabilityDecision.SUPPORTED -> CapabilityDecision.CONTRADICTED
        withoutDependency == CapabilityDecision.CONTRADICTED -> CapabilityDecision.SUPPORTED
        else -> CapabilityDecision.UNRESOLVED
    }
}

@Serializable
enum class AttentionDecision {
    RETAIN, INVESTIGATE, REPLAN, OWNER_REVIEW;

    companion object {
        fun combine(decisions: Collection<AttentionDecision>): AttentionDecision = when {
            OWNER_REVIEW in decisions -> OWNER_REVIEW
            INVESTIGATE in decisions -> INVESTIGATE
            REPLAN in decisions -> REPLAN
            else -> RETAIN
        }
    }
}

@Serializable
data class AttentionClaim(
    val capability: String,
    val condition: AttentionCondition,
    val scope: String,
    val method: String,
    val environment: String,
)

data class AttentionEvidence(
    val claim: AttentionClaim,
    val fact: AttentionFact,
)

@Serializable
data class AttentionFact(
    val kind: AttentionEvidenceKind,
    val reference: String,
    val decision: CapabilityDecision,
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class AttentionRequirement(
    val order: Int,
    val claim: AttentionClaim,
    val mandatory: Boolean,
    val criterionIndexes: List<Int>,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val purpose: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lossIfOmitted: String? = null,
)

@Serializable
data class AttentionDependency(
    val requirement: AttentionRequirement,
    val evidence: List<AttentionFact>,
    val decision: AttentionDecision,
)

@Serializable
data class AttentionOperation(
    val order: Int,
    val dependsOn: List<Int>,
    val prerequisites: List<AttentionDependency>,
    val decision: AttentionDecision,
)

@Serializable
enum class DependencyAction { INVESTIGATE, RESTORE_CAPABILITY, REVISE_IMPLEMENTATION, SIMPLIFY, OWNER_REVIEW }

@Serializable
data class AttentionObjective(
    val decision: AttentionDecision,
    val requirement: AttentionRequirement,
    val evidenceReferences: List<String>,
    val suspendedOrders: List<Int>,
    val action: DependencyAction = DependencyAction.INVESTIGATE,
)

@Serializable
data class AttentionTransition(
    val beforeHash: String,
    val afterHash: String,
    val changedOrders: List<Int>,
    val decision: AttentionDecision,
    val objective: AttentionObjective?,
)

/** A decision constrains existing authority. RETAIN never grants execution or satisfies a product check. */
internal class AttentionDependencyGraph(
    dependencies: Map<Int, List<Int>>,
    requirements: List<AttentionRequirement>,
) {
    constructor(plan: RepositoryExecutionPlan, requirements: List<AttentionRequirement>) : this(
        plan.content.operations.associate { it.order to it.dependsOnOrders }, requirements,
    ) {
        require(operations.size == plan.content.operations.size) { "Duplicate admitted operation." }
    }

    private val operations = dependencies.toSortedMap()
    private val byOrder = requirements.distinct().groupBy { it.order }

    init {
        val seen = mutableSetOf<Int>()
        for ((order, parents) in operations) {
            require(parents.all { it in seen }) { "Attention requires earlier, admitted prerequisites." }
            seen.add(order)
        }
        require(seen.containsAll(byOrder.keys)) { "Attention prerequisite has no admitted operation." }
        require(requirements.all { edge ->
            val claim = edge.claim
            listOf(claim.capability, claim.scope, claim.method, claim.environment).none { it.isBlank() } &&
                edge.criterionIndexes.all { it >= 0 }
        }) { "Incomplete Attention prerequisite." }
    }

    fun transition(before: List<AttentionEvidence>, after: List<AttentionEvidence>): AttentionTransition =
        evaluate(after).transitionFrom(evaluate(before))

    /** Inputs are the currently applicable observations, not an append-only history or model predictions. */
    fun evaluate(observations: List<AttentionEvidence>): AttentionEvaluation {
        val evidence = observations.filter { it.fact.reference.isNotBlank() }.distinct().groupBy({ it.claim }, { it.fact })
        val evaluated = linkedMapOf<Int, AttentionOperation>()
        for ((order, parents) in operations) {
            val dependencies = byOrder[order].orEmpty().map { requirement ->
                val facts = evidence[requirement.claim].orEmpty().sortedWith(
                    compareBy({ it.kind }, { it.reference }, { it.decision }),
                )
                val result = facts.map { it.decision }.distinct().singleOrNull()
                val decision = when (result) {
                    CapabilityDecision.SUPPORTED -> AttentionDecision.RETAIN
                    CapabilityDecision.CONTRADICTED -> if (requirement.mandatory) AttentionDecision.OWNER_REVIEW
                        else AttentionDecision.REPLAN
                    else -> AttentionDecision.INVESTIGATE
                }
                AttentionDependency(requirement, facts, decision)
            }
            val inherited = parents.map { evaluated.getValue(it).decision }
            val decision = AttentionDecision.combine(inherited + dependencies.map { it.decision })
            evaluated[order] = AttentionOperation(order, parents, dependencies, decision)
        }
        return AttentionEvaluation(evaluated)
    }
}

class AttentionEvaluation internal constructor(private val operations: Map<Int, AttentionOperation>) {
    val decision: AttentionDecision = AttentionDecision.combine(operations.values.map { it.decision })

    internal fun transitionFrom(previous: AttentionEvaluation): AttentionTransition {
        val active = operations.keys
        val prior = previous.project(active)
        return AttentionTransition(stagedPlanHash(Json.encodeToString(prior)),
            stagedPlanHash(Json.encodeToString(project(active))), changesSince(prior, active), decision, nextObjective())
    }

    /** Select a direct cause, never a downstream consumer as an additional edit target. */
    fun nextObjective(): AttentionObjective? {
        if (decision == AttentionDecision.RETAIN) return null
        val cause = operations.values.asSequence().flatMap { it.prerequisites }.first { it.decision == decision }
        val suspended = mutableSetOf(cause.requirement.order)
        for (operation in operations.values) {
            if (operation.dependsOn.any { it in suspended }) suspended.add(operation.order)
        }
        val action = when (decision) {
            AttentionDecision.OWNER_REVIEW -> DependencyAction.OWNER_REVIEW
            AttentionDecision.INVESTIGATE -> DependencyAction.INVESTIGATE
            AttentionDecision.REPLAN -> when (cause.requirement.claim.condition) {
                AttentionCondition.AVAILABLE -> DependencyAction.RESTORE_CAPABILITY
                AttentionCondition.APPLICABLE -> DependencyAction.REVISE_IMPLEMENTATION
                AttentionCondition.NECESSARY -> DependencyAction.SIMPLIFY
            }
            AttentionDecision.RETAIN -> error("Retained operations have no blocking objective.")
        }
        return AttentionObjective(decision, cause.requirement, cause.evidence.map { it.reference }.distinct(), suspended.toList(), action)
    }

    fun project(active: Collection<Int>): List<AttentionOperation> {
        val relevant = active.toMutableSet()
        require(operations.keys.containsAll(relevant)) { "Unknown Attention operation." }
        for (operation in operations.values.toList().asReversed()) {
            if (operation.order in relevant) relevant.addAll(operation.dependsOn)
        }
        return operations.values.filter { it.order in relevant }
    }

    fun changesSince(previous: List<AttentionOperation>, active: Collection<Int>): List<Int> {
        val prior = previous.associateBy { it.order }
        val current = project(active)
        val changed = mutableSetOf<Int>()
        for (operation in current) {
            if (prior[operation.order] != operation || operation.dependsOn.any { it in changed }) {
                changed.add(operation.order)
            }
        }
        return (changed + (prior.keys - current.map { it.order }.toSet())).sorted()
    }
}
