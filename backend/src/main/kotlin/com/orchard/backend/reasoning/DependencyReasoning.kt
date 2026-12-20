package com.orchard.backend.reasoning

import com.orchard.backend.agent.JavaApiCheck
import com.orchard.backend.attention.AttentionClaim
import com.orchard.backend.attention.AttentionCondition
import com.orchard.backend.attention.AttentionDecision
import com.orchard.backend.attention.AttentionDependencyGraph
import com.orchard.backend.attention.AttentionEvaluation
import com.orchard.backend.attention.AttentionEvidence
import com.orchard.backend.attention.AttentionEvidenceKind
import com.orchard.backend.attention.AttentionFact
import com.orchard.backend.attention.AttentionRequirement
import com.orchard.backend.attention.AttentionTransition
import com.orchard.backend.attention.BuildCapabilities
import com.orchard.backend.attention.CapabilityDecision
import com.orchard.backend.attention.DependencyTrial
import com.orchard.backend.attention.INVOCATION_SUPPORTED
import com.orchard.backend.attention.INVOCATION_WITHOUT_PROVIDER
import com.orchard.backend.attention.OutcomeChallenge
import com.orchard.backend.attention.outcomeEdges
import com.orchard.backend.engineering.DependencyObservation
import com.orchard.backend.engineering.GradleCapabilityReceipt
import com.orchard.backend.engineering.apiMethodHash
import com.orchard.backend.engineering.omissionMethodHash
import com.orchard.backend.workspace.AcceptanceCriterion
import com.orchard.backend.workspace.CompileSuccessor
import com.orchard.backend.workspace.DependencyJustification
import com.orchard.backend.workspace.GreenfieldFileOperation
import com.orchard.backend.workspace.WorkDefinitionSubmission
import com.orchard.backend.workspace.capabilityCriteria
import com.orchard.backend.workspace.requiresPackage
import com.orchard.backend.workspace.stagedPlanHash
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun DependencyJustification.requirements(
    order: Int, mandatory: Boolean, receipt: GradleCapabilityReceipt,
    capabilities: BuildCapabilities,
    criteria: List<Int>, admitted: List<AcceptanceCriterion>, challenges: List<OutcomeChallenge>,
): List<Pair<AttentionRequirement, AttentionEvidence?>> {
    val subject = check.subject(prerequisite)
    val baseline = capabilities.assessSource(check.path, INVOCATION_SUPPORTED, subject)
    val control = capabilities.assessSource(check.path, INVOCATION_WITHOUT_PROVIDER, subject)
    val source = baseline.observation?.source?.takeIf { it == control.observation?.source }
    val trial = source?.let { DependencyTrial(baseline.decision, control.decision) }
    fun edge(condition: AttentionCondition, decision: CapabilityDecision?): Pair<AttentionRequirement, AttentionEvidence?> {
        val claim = AttentionClaim(prerequisite, condition, check.path, omissionMethodHash,
            stagedPlanHash("${receipt.hash}:${Json.encodeToString(check)}"))
        val requirement = AttentionRequirement(order, claim, mandatory, listOf(criterionIndex), purpose, lossIfOmitted)
        val evidence = if (source == null || decision == null) null else
            AttentionEvidence(claim, AttentionFact(AttentionEvidenceKind.LOCAL, source, decision))
        return requirement to evidence
    }
    val implementation = edge(AttentionCondition.NECESSARY, null).first
    val alternatives = challenges.outcomeEdges(implementation.copy(criterionIndexes = criteria), admitted)
    if (alternatives.isNotEmpty() && trial == null) return alternatives
    val applicable = edge(AttentionCondition.APPLICABLE, trial?.withDependency)
    if (trial?.withDependency != CapabilityDecision.SUPPORTED) return listOf(applicable) + alternatives
    // Removing a provider jar can also remove other packages. Only credit a direct type reference.
    val referencesPackage = (check.parameters + check.owner + check.result).any { it.substringBeforeLast('.', "") == prerequisite }
    val necessity = if (!referencesPackage && trial.necessity == CapabilityDecision.SUPPORTED)
        CapabilityDecision.UNRESOLVED else trial.necessity
    return listOf(applicable, edge(AttentionCondition.NECESSARY, necessity)) + alternatives
}

internal fun evaluateJustifications(
    files: List<GreenfieldFileOperation>, definition: WorkDefinitionSubmission, intent: String,
    receipt: GradleCapabilityReceipt, observations: List<DependencyObservation>,
    challenges: List<OutcomeChallenge>,
): AttentionEvaluation {
    val capabilities = receipt.capabilitiesFor(observations)
    val edges = files.flatMapIndexed { index, file ->
        file.justifications.flatMap { reason ->
            reason.requirements(index + 1, definition.requiresPackage(reason.prerequisite) ||
                intent.contains(reason.prerequisite, true), receipt, capabilities,
                definition.capabilityCriteria(files.filter { reason.prerequisite in it.compilePackages }),
                definition.acceptanceCriteria, challenges)
        }
    }
    return AttentionDependencyGraph(files.indices.associate { it + 1 to emptyList<Int>() }, edges.map { it.first })
        .evaluate(edges.mapNotNull { it.second })
}

internal fun CompileSuccessor.missingDependencyConfirmed(capabilities: BuildCapabilities): Boolean {
    val prerequisite = missingPackage ?: return false
    return affectedPaths.isNotEmpty() && affectedPaths.all {
        capabilities.dependency(it, prerequisite).decision == CapabilityDecision.CONTRADICTED
    }
}

@Serializable
@SerialName("com.orchard.backend.workspace.PlanningReconciliation")
internal data class PlanningReconciliation(
    val basis: String,
    val executionId: Long,
    val inspectionHash: String,
    val candidateType: String,
    val probe: GradleCapabilityReceipt,
    val checks: List<JavaApiCheck> = emptyList(),
    val outcomes: List<CapabilityDecision> = emptyList(),
    val transition: AttentionTransition? = null,
) {
    val hash: String get() = stagedPlanHash(Json.encodeToString(this))
    val verified: JavaApiCheck? get() = checks.getOrNull(outcomes.indexOf(CapabilityDecision.SUPPORTED))
    fun supportedBy(receipt: GradleCapabilityReceipt): Boolean =
        (transition == null || transition.decision == AttentionDecision.RETAIN) &&
        inspectionHash == receipt.hash && probe.methodHash == apiMethodHash &&
            probe.buildHash == receipt.buildHash && probe.runtime == receipt.runtime &&
            probe.observed == receipt.observed && checks.size == outcomes.size &&
            verified != null && verified?.owner == candidateType

    fun evaluated(
        definition: WorkDefinitionSubmission, receipt: GradleCapabilityReceipt, successor: CompileSuccessor,
    ): PlanningReconciliation {
        val files = requireNotNull(definition.greenfieldDelivery).files
        val selected = verified ?: checks.first()
        val order = files.indexOfFirst { it.path == selected.path } + 1
        val file = files[order - 1]
        val claim = AttentionClaim("alternative:${successor.missingPackage}",
            AttentionCondition.APPLICABLE, file.path, apiMethodHash, receipt.hash)
        val requirement = AttentionRequirement(order, claim, false,
            file.criterionIndexes.ifEmpty { definition.acceptanceCriteria.indices.toList() }, file.purpose)
        val graph = AttentionDependencyGraph(files.indices.associate { it + 1 to emptyList<Int>() }, listOf(requirement))
        val decision = when {
            probe.observed != receipt.observed || probe.runtime != receipt.runtime || probe.buildHash != receipt.buildHash ||
                probe.methodHash != apiMethodHash -> CapabilityDecision.UNRESOLVED
            verified != null -> CapabilityDecision.SUPPORTED
            CapabilityDecision.UNRESOLVED in outcomes -> CapabilityDecision.UNRESOLVED
            else -> CapabilityDecision.CONTRADICTED
        }
        val fact = AttentionFact(AttentionEvidenceKind.VERIFIED_DISCOVERY, probe.hash, decision)
        return copy(transition = graph.transition(emptyList(), listOf(AttentionEvidence(claim, fact))))
    }
}
