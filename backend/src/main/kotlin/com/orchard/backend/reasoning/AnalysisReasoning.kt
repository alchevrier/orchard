package com.orchard.backend.reasoning

import com.orchard.backend.agent.CodingRepositoryContext
import com.orchard.backend.analysis.RepositoryRelationship
import com.orchard.backend.analysis.endpointPaths
import com.orchard.backend.analysis.quotedRepositoryPaths
import com.orchard.backend.attention.AnalysisAttentionFrame
import com.orchard.backend.attention.AttentionCondition
import com.orchard.backend.attention.AttentionEvaluation
import com.orchard.backend.attention.CanonicalAttentionProjection
import com.orchard.backend.attention.ContextTransformation
import com.orchard.backend.attention.ModelAssignment
import com.orchard.backend.attention.analysisAttentionCandidateDiagnostic
import com.orchard.backend.attention.assignment
import com.orchard.backend.attention.bindRepositoryAnalysisAttentionContext
import com.orchard.backend.attention.canonicalAttentionProjection
import com.orchard.backend.attention.compileAnalysisOutputDomain
import com.orchard.backend.attention.compileContextQualityReport
import com.orchard.backend.attention.compileOutcomeAttention
import com.orchard.backend.attention.compileRelationshipAttention
import com.orchard.backend.attention.compileRepositoryAnalysisAttentionFrame
import com.orchard.backend.vector.ModelTokenAccounting
import com.orchard.backend.workspace.DesignRevision
import com.orchard.backend.workspace.ProjectGenesisRevision
import com.orchard.backend.workspace.WorkDefinitionManifest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

@Serializable
@SerialName("com.orchard.backend.analysis.RepositoryAnalysisTaskContext")
internal data class RepositoryAnalysisTaskContext(
    val runId: Long,
    val title: String,
    val content: String,
    val requestedOutcome: String,
    val currentBehavior: String,
    val requiredBehavior: String,
    val nonGoals: List<String>,
    val constraints: List<String>,
    val reproduction: String,
    val regressionCriterion: String,
    val recalledEvidence: List<String>,
)

@Serializable
@SerialName("com.orchard.backend.analysis.RepositoryForbiddenLiteralFact")
internal data class RepositoryForbiddenLiteralFact(
    val path: String,
    val literal: String,
    val count: Int,
)

@Serializable
@SerialName("com.orchard.backend.analysis.RepositoryAnalysisEnvelope")
private data class RepositoryAnalysisEnvelope(
    val executionProfileId: String,
    val baseRevision: String,
    val attention: CanonicalAttentionProjection,
    val task: RepositoryAnalysisTaskContext,
    val repositoryContext: CodingRepositoryContext,
    val allowedDispositions: List<String>,
    val requiredOutputSchema: String,
    val forbiddenLiteralFacts: List<RepositoryForbiddenLiteralFact>,
    val priorRejectedAnalysisDiagnostic: String?,
    val priorRejectedCodingPlanDiagnostic: String?,
    val requiredAcceptanceCriteria: List<String>,
    val requiredVerificationCommands: List<String>,
    val relationshipAssignment: RelationshipAssignment? = null,
    val assignment: ModelAssignment,
)

@Serializable
@SerialName("com.orchard.backend.attention.RelationshipAssignment")
internal data class RelationshipAssignment(
    val observations: List<RepositoryRelationship>,
    val question: String = "For each observation, what constraint, if any, follows for its scope and the requested outcome? Cite supplied sources. A quoted path or graph relation alone proves neither dependency nor behavior. Leave unsupported conclusions open.",
) {
    fun retainedBy(context: CodingRepositoryContext): Boolean {
        val files = context.files.associateBy { it.path }
        return observations.all { observation ->
            val source = files[observation.source] ?: return@all false
            observation.target in files && (observation.graphRelation != null ||
                observation.target in source.content.quotedRepositoryPaths())
        }
    }
}

internal sealed interface RelationshipStep {
    data class Clarify(val diagnostic: String) : RelationshipStep
    data class Inspect(val revision: String, val paths: List<String>) : RelationshipStep
}

internal class RelationshipReview(
    val evaluation: AttentionEvaluation,
    relationships: List<RepositoryRelationship>,
) : RelationshipStep {
    private val requirement = evaluation.nextObjective()?.requirement
    val missingEvidence = requirement?.takeIf { it.claim.condition == AttentionCondition.AVAILABLE }
    val assignment = if (requirement?.claim?.condition == AttentionCondition.APPLICABLE) {
        RelationshipAssignment(relationships)
    } else null

    fun diagnostic(revision: String) = missingEvidence?.let {
        "INVESTIGATE: establish both pinned sources for '${it.claim.capability}' " +
            "in ${it.claim.scope} at $revision before inferring impact on ${it.purpose}."
    }
}

internal fun relationshipStep(
    frame: AnalysisAttentionFrame,
    relationships: List<RepositoryRelationship>,
    context: CodingRepositoryContext,
    pinnedRevision: String?,
    analysisPaths: Set<String>,
    limit: Int,
): RelationshipStep {
    if (analysisPaths.size > limit || relationships.size > limit) {
        return RelationshipStep.Clarify(
            "INVESTIGATE: narrow the scope of ${relationships.size} source references across ${analysisPaths.size} paths " +
                "before analysis. Which paths are required for the outcome? Limit: $limit.")
    }
    // Only a plan read at this revision can supply both endpoints. Worktree text is not a receipt.
    if (pinnedRevision == frame.repositoryRevision) {
        val review = RelationshipReview(compileRelationshipAttention(frame, relationships, context, context), relationships)
        if (review.assignment != null) return review
    }
    return RelationshipStep.Inspect(frame.repositoryRevision, relationships.endpointPaths())
}

internal class AnalysisReasoning(
    profile: String,
    revision: String,
    private val definition: WorkDefinitionManifest,
    sourceScopeIndexes: Set<Int>,
) {
    private val frame = compileRepositoryAnalysisAttentionFrame(profile, revision, definition, sourceScopeIndexes)
    val roots = frame.correlations.flatMap { it.coordinatePaths }.toSet()
    val query = listOf(frame.objective.text) + frame.correlations.map { it.scope.text }

    fun relatedPaths(select: (String, List<String>) -> List<String>) = frame.correlations.associate {
        it.scope.id to select(it.scope.text, it.coordinatePaths)
    }

    fun failedReport(json: Json, context: CodingRepositoryContext, required: Set<String>, allowance: Int) =
        compileContextQualityReport(
            json.encodeToJsonElement(AnalysisAttentionFrame.serializer(), bindRepositoryAnalysisAttentionContext(
                frame, emptyMap(), context.files.mapTo(hashSetOf()) { it.path },
            )).jsonObject, context, required, null, allowance,
        )

    inner class Bound(
        context: CodingRepositoryContext,
        private val selected: Map<String, List<String>>,
        private val related: Map<String, List<String>>,
    ) {
        private val bound = bindRepositoryAnalysisAttentionContext(frame, selected, context.files.mapTo(hashSetOf()) { it.path }, related)
        val evidenceByScope = bound.correlations.associate { it.scope.id to it.evidencePaths }

        fun nextRelationshipStep(
            relationships: List<RepositoryRelationship>,
            context: CodingRepositoryContext,
            pinnedRevision: String?,
            analysisPaths: Set<String>,
            limit: Int,
        ) = relationshipStep(bound, relationships, context, pinnedRevision, analysisPaths, limit)

        fun reviewRelationships(
            relationships: List<RepositoryRelationship>,
            context: CodingRepositoryContext,
            pinned: CodingRepositoryContext,
        ) = RelationshipReview(compileRelationshipAttention(bound, relationships, context, pinned), relationships)

        fun propose(
            anchors: Set<String>,
            genesis: ProjectGenesisRevision?,
            design: DesignRevision?,
            review: RelationshipReview?,
        ): AnalysisBrief? {
            if (review?.missingEvidence != null) return null
            val outcome = compileOutcomeAttention(
                definition.hash, frame.repositoryRevision, definition.definition.acceptanceCriteria.map { it.description },
                anchors, genesis, design,
            )
            val assignment = outcome.assignment(coding = false, relationships = review?.assignment != null) ?: return null
            return AnalysisBrief(bound.copy(outcome = outcome), selected, related, assignment, review?.assignment)
        }
    }
}

internal class AnalysisBrief(
    private val frame: AnalysisAttentionFrame,
    private val selected: Map<String, List<String>>,
    private val related: Map<String, List<String>>,
    private val assignment: ModelAssignment,
    val relationshipAssignment: RelationshipAssignment?,
) {
    private fun bind(context: CodingRepositoryContext) = bindRepositoryAnalysisAttentionContext(
        frame, selected, context.files.mapTo(hashSetOf()) { it.path }, related,
    )

    private fun encoded(json: Json, context: CodingRepositoryContext) =
        json.encodeToJsonElement(AnalysisAttentionFrame.serializer(), bind(context)).jsonObject

    fun encodeEnvelope(
        json: Json,
        profileId: String,
        task: RepositoryAnalysisTaskContext,
        context: CodingRepositoryContext,
        dispositions: List<String>,
        schema: String,
        facts: List<RepositoryForbiddenLiteralFact>,
        analysisDiagnostic: String?,
        codingDiagnostic: String?,
        criteria: List<String>,
        commands: List<String>,
    ): String = json.encodeToString(RepositoryAnalysisEnvelope(
        profileId, frame.repositoryRevision, canonicalAttentionProjection(encoded(json, context), context),
        task, context, dispositions, schema, facts, analysisDiagnostic, codingDiagnostic, criteria, commands,
        relationshipAssignment, assignment,
    ))

    fun outputDomain(context: CodingRepositoryContext) = compileAnalysisOutputDomain(bind(context), context)

    fun diagnostic(context: CodingRepositoryContext, sources: List<String>, evidence: List<String>) =
        analysisAttentionCandidateDiagnostic(bind(context), sources, evidence)

    fun qualityReport(
        json: Json, context: CodingRepositoryContext, paths: Set<String>, accounting: ModelTokenAccounting,
        allowance: Int, anchors: Map<String, Set<String>>, transformations: List<ContextTransformation>,
    ) = compileContextQualityReport(encoded(json, context), context, paths, accounting, allowance, anchors, transformations)
}
