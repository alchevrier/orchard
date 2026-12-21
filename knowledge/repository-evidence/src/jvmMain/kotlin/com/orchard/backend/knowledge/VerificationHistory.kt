package com.orchard.backend.knowledge

import com.orchard.backend.company.CompanyControlStore

/** Retrieve a procedure reference, never a command to execute or evidence for the current run. */
class VerificationHistory(private val store: CompanyControlStore) {
    fun methodSource(projectId: Int, revision: String, sourcesByHash: Map<String, String>): String? {
        val events = store.loadEvents()
        for (index in events.indices.reversed()) {
            val promotion = events[index].promotion ?: continue
            if (promotion.projectId != projectId || promotion.candidateRevision != revision ||
                promotion.destinationRevision != revision) continue
            val acceptance = events.firstOrNull { it.eventId == promotion.acceptanceId }?.acceptance ?: continue
            if (acceptance.projectId != projectId || acceptance.runId != promotion.runId ||
                acceptance.candidateRevision != revision) continue
            // Promotion appends its successful recheck immediately before the promotion record.
            val preceding = events.getOrNull(index - 1) ?: continue
            val receipt = preceding.promotionVerification ?: continue
            if (receipt.projectId != projectId || receipt.runId != promotion.runId ||
                receipt.acceptanceId != acceptance.acceptanceId || receipt.candidateRevision != revision) continue
            val hashes = preceding.verificationRequirementHashes
            val match = hashes.firstOrNull { it in sourcesByHash } ?: continue
            val indexes = hashes.indices.filter { hashes[it] == match }
            return "${sourcesByHash.getValue(match)} from promotion-verification:${receipt.verificationId}#${receipt.hash} " +
                "command indexes $indexes"
        }
        return null
    }
}
