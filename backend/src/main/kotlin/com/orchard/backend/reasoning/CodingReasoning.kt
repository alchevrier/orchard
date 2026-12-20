package com.orchard.backend.reasoning

import com.orchard.backend.agent.AssignedEdit
import com.orchard.backend.agent.BoundedCodingToolBatch
import com.orchard.backend.agent.CodingAssignment
import com.orchard.backend.agent.CodingObligation
import com.orchard.backend.agent.CodingRepositoryContext
import com.orchard.backend.attention.ATTENTION_DISPOSITION_ACTIONABLE
import com.orchard.backend.attention.AttentionEvaluation
import com.orchard.backend.attention.AttentionFrame
import com.orchard.backend.attention.AttentionProposedOperation
import com.orchard.backend.attention.VerifiedCodingScope
import com.orchard.backend.attention.assignment
import com.orchard.backend.attention.attentionOperationDiagnostic
import com.orchard.backend.attention.codingAttentionContextQuery
import com.orchard.backend.attention.codingContextQualityReport
import com.orchard.backend.report.codingEvidence
import com.orchard.backend.vector.ModelTokenAccounting
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

internal class CodingBrief private constructor(
    private val scope: VerifiedCodingScope,
    val assignment: CodingAssignment,
) {
    private val frame = scope.frame
    val frameHash = frame.hash
    val activeOrders = frame.slice.activeOperationOrders
    val ownershipPaths = frame.ownershipPaths
    val query = codingAttentionContextQuery(frame)
    val report = codingEvidence(frame, assignment.edits.mapTo(mutableSetOf()) { it.path })
    val runtimeObligations = requireNotNull(frame.outcome).let { outcome ->
        outcome.runtimeIndexes.map { outcome.open[it] }.distinct()
    }

    fun current(evaluation: AttentionEvaluation?) = evaluation?.project(activeOrders) == frame.dependencies

    fun contextPaths(revision: String) = scope.paths(revision)

    fun contextDiagnostic(context: CodingRepositoryContext, revision: String) = scope.diagnostic(context, revision)

    fun operationDiagnostic(batch: BoundedCodingToolBatch) =
        attentionOperationDiagnostic(frame, batch.operations.map { AttentionProposedOperation(it.action, it.path) })

    fun qualityReport(json: Json, context: CodingRepositoryContext, accounting: ModelTokenAccounting, allowance: Int) =
        codingContextQualityReport(json.encodeToJsonElement(AttentionFrame.serializer(), frame).jsonObject, context, accounting, allowance)

    companion object {
        fun prepare(scope: VerifiedCodingScope, revisionPaths: List<String>?): CodingBrief {
            val frame = scope.frame
            val outcome = requireNotNull(frame.outcome)
            val task = requireNotNull(outcome.assignment(coding = true)) { "No supported coding assignment remains in Attention." }
            fun obligation(index: Int) = outcome.open[index].let { CodingObligation(it.subject, it.prediction, it.support, it.refutation) }
            val edits = frame.correlations.filter { it.disposition == ATTENTION_DISPOSITION_ACTIONABLE }.flatMap { correlation ->
                correlation.ownerPaths.filter { revisionPaths == null || it in revisionPaths }.map { path ->
                    AssignedEdit(path, correlation.allowedActions, correlation.scope.text, correlation.expectedBehavior,
                        correlation.verificationCriteria, correlation.evidencePaths)
                }
            }
            require(edits.isNotEmpty()) { "No actionable coding paths remain." }
            return CodingBrief(scope, CodingAssignment(
                task.question, frame.objective.text, frame.objective.sourceHash, edits,
                frame.constraints, frame.invariants, frame.nonGoals, frame.escalationConditions,
                task.openIndexes.map(::obligation), outcome.runtimeIndexes.map(::obligation),
            ))
        }
    }
}
