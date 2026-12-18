package com.orchard.backend.agent

import com.orchard.backend.analysis.ExecutableWorkPackage
import com.orchard.backend.attention.OutcomeHypothesis
import com.orchard.backend.attention.compileRuntimeAttention
import com.orchard.backend.workspace.EvidenceRecord

fun newCandidatePullRequest(
    pullRequestId: Long,
    packageAuthority: ExecutableWorkPackage,
    candidate: CodingCandidate,
    evidence: List<EvidenceRecord>,
    deviations: List<String> = emptyList(),
    parentPullRequestId: Long? = null,
    runtimeObligations: List<OutcomeHypothesis> = emptyList(),
    protectedFilesHash: String? = null,
): CandidatePullRequest {
    val draft = CandidatePullRequest(
        pullRequestId = pullRequestId,
        parentPullRequestId = parentPullRequestId,
        runId = packageAuthority.runId,
        workPackageId = packageAuthority.packageId,
        workPackageHash = packageAuthority.hash,
        baseRevision = packageAuthority.repositoryRevision,
        candidateRevision = candidate.revision,
        changedPaths = candidate.changedPaths.sorted(),
        implementationClaims = packageAuthority.expectedBehavior,
        checks = packageAuthority.checks.map { it.command },
        evidence = evidence.filter { it.revision == candidate.revision }.map {
            CandidatePullRequestEvidence(it.kind, it.command, it.passed, it.outputHash, it.summary)
        },
        deviations = deviations,
        runtimeObligations = runtimeObligations,
        protectedFilesHash = protectedFilesHash,
        hash = "",
    )
    return draft.copy(hash = candidatePullRequestHash(draft))
}

internal fun CandidatePullRequest.runtimeReviewQuestion(): String? {
    if (runtimeObligations.isEmpty()) return null
    val runtime = compileRuntimeAttention(candidateRevision, runtimeObligations)
    if (runtime.outstanding.isEmpty()) return null
    return "Which candidate effects conflict with runtimeObligations? Inspect support and counterexamples. " +
        "Artifact-bound allow, deny and failure evidence is absent; review cannot certify deployment."
}
