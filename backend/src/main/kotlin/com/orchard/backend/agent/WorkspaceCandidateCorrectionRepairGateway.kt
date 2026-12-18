package com.orchard.backend.agent

import com.orchard.backend.workspace.RUN_STATE_DONE
import com.orchard.backend.workspace.WorkflowMutationStatus
import com.orchard.backend.workspace.WorkspaceStore

class WorkspaceCandidateCorrectionRepairGateway(private val workspace: WorkspaceStore) : CandidateCorrectionRepairGateway {
    override fun dispatch(correction: CandidatePullRequestCorrection): CandidateCorrectionDispatchOutcome {
        val run = workspace.snapshot(0).workflowRuns.singleOrNull { it.runId == correction.runId }
            ?: return CandidateCorrectionDispatchOutcome.REJECTED
        if (run.state != RUN_STATE_DONE) return CandidateCorrectionDispatchOutcome.DEFERRED
        val reason = "Candidate PR ${correction.pullRequestId} review ${correction.reviewId} requires repair: " +
            correction.findings.joinToString("; ") { it.observation }.take(MAX_REPAIR_REASON_LENGTH)
        return when (workspace.requireAuditRepair(correction.runId, reason).status) {
            WorkflowMutationStatus.RECORDED -> CandidateCorrectionDispatchOutcome.DISPATCHED
            WorkflowMutationStatus.RUN_NOT_FOUND,
            WorkflowMutationStatus.RUN_CLOSED -> CandidateCorrectionDispatchOutcome.REJECTED
            WorkflowMutationStatus.INVALID_RECORD -> CandidateCorrectionDispatchOutcome.DEFERRED
            WorkflowMutationStatus.REVISION_INVALID,
            WorkflowMutationStatus.STORAGE_UNAVAILABLE -> CandidateCorrectionDispatchOutcome.DEFERRED
        }
    }
}

private const val MAX_REPAIR_REASON_LENGTH = 1_000
