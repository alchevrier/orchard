package com.orchard.backend.attention

import kotlin.test.Test
import kotlin.test.assertEquals

class CapabilityDecisionTest {
    @Test
    fun `local probes distinguish a measured contradiction from missing or stale evidence`() {
        val probes = listOf(
            ProbeProposal(CapabilityQuestion("build", "plugin-compatible", "example.plugin", true),
                "gradle-plugin-conflicts-v1", mapOf("gradle" to "9.3", "plugin" to "1.0")),
            ProbeProposal(CapabilityQuestion("build", "module-importable", "example", true),
                "python-import-fixture-v1", mapOf("python" to "3.13")),
        )
        for (probe in probes) {
            val observed = CapabilityObservation(probe, "fixture-result", true)
            assertEquals(CapabilityDecision.SUPPORTED, probe.evaluate(observed))
            assertEquals(CapabilityDecision.CONTRADICTED, probe.evaluate(observed.copy(measured = false)))
            assertEquals(CapabilityDecision.UNRESOLVED, probe.evaluate(null))
            assertEquals(CapabilityDecision.UNRESOLVED, probe.evaluate(observed.copy(measured = null)))
            assertEquals(CapabilityDecision.UNRESOLVED, probe.evaluate(observed.copy(source = "")))
            val changed = probe.copy(environment = probe.environment + ("dependency-lock" to "new"))
            assertEquals(CapabilityDecision.UNRESOLVED, changed.evaluate(observed))
            assertEquals(CapabilityDecision.UNRESOLVED, probe.copy(method = "successor-v2").evaluate(observed))
            assertEquals(CapabilityDecision.UNRESOLVED, probe.copy(question = probe.question.copy(scope = "other")).evaluate(observed))
        }
    }
}
