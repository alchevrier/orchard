package com.orchard.backend.company

import com.orchard.backend.workspace.RUN_STATE_DONE
import com.orchard.backend.workspace.RUN_STATE_EVIDENCE_PENDING
import kotlin.test.Test
import kotlin.test.assertEquals

class PromotionRecoveryTest {
    @Test
    fun `stale promotion recovery admits audit accepted external verification candidates`() {
        assertEquals(true, stalePromotionRecoveryEligible(RUN_STATE_DONE))
        assertEquals(true, stalePromotionRecoveryEligible(RUN_STATE_EVIDENCE_PENDING))
        assertEquals(false, stalePromotionRecoveryEligible("RUNNING"))
    }
}
