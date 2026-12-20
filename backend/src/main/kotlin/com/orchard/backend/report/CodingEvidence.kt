package com.orchard.backend.report

import com.orchard.backend.agent.CodingCitation
import com.orchard.backend.agent.CodingReport
import com.orchard.backend.agent.PrerequisiteReport
import com.orchard.backend.attention.AttentionFrame

internal fun codingEvidence(frame: AttentionFrame, assignedPaths: Set<String>): CodingReport {
    val outcome = requireNotNull(frame.outcome)
    val environment = outcome.environment
    val citations = frame.correlations.flatMap { it.evidence }.distinct()
    return CodingReport(
        projectPurpose = frame.projectPurpose?.text,
        audience = outcome.audience,
        readOnlyPaths = (frame.correlations.flatMap { it.ownerPaths } + citations.map { it.path }).distinct() - assignedPaths,
        citations = citations.map { CodingCitation(it.path, it.symbol, it.observation, it.contentHash) },
        environment = mapOf(
            "hostPlatform" to environment.hostPlatform,
            "workerAccess" to environment.workerAccess,
            "workerAccessHash" to requireNotNull(environment.workerAccessHash),
            "deliveredRuntime" to environment.deliveredRuntime,
        ),
        failedCheck = frame.failedCheck?.text,
        compileCapabilities = frame.compileCapabilities?.text,
        prerequisites = frame.dependencies.flatMap { it.prerequisites }.map { dependency ->
            val requirement = dependency.requirement
            PrerequisiteReport(
                requirement.claim.capability, requirement.claim.condition.name, requirement.claim.scope,
                requirement.purpose, requirement.lossIfOmitted,
                dependency.evidence.map { "${it.kind}:${it.reference}:${it.decision}" },
            )
        }.distinct(),
    )
}
