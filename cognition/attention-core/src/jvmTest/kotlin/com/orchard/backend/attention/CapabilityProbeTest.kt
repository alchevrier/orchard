package com.orchard.backend.attention

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import java.time.LocalDate

private data class VersionedGuide<T : Any>(
    val observation: CapabilityObservation<T>,
    val coveredVersion: String,
    val published: LocalDate,
)

/** A guide's publication and stated coverage matter; indexing it later does not extend coverage. */
private fun <T : Any> ProbeProposal<T>.selectEvidence(
    local: CapabilityObservation<T>?,
    guides: List<VersionedGuide<T>>,
    targetVersion: String,
    released: LocalDate?,
): CapabilityObservation<T>? {
    if (evaluate(local) != CapabilityDecision.UNRESOLVED) return local
    val applicable = guides.filter {
        targetVersion.isNotBlank() && it.coveredVersion == targetVersion &&
            (released == null || !it.published.isBefore(released)) &&
            evaluate(it.observation) != CapabilityDecision.UNRESOLVED
    }
    if (applicable.map { it.observation.measured }.distinct().size != 1) return null
    return applicable.maxByOrNull { it.published }?.observation
}

class CapabilityProbeTest {
    @Test
    fun `release coverage and direct observations take precedence over index freshness`() {
        val probe = ProbeProposal(CapabilityQuestion("plugin", "compatible", "wrapper", true), "v1", mapOf("gradle" to "9"))
        val release = LocalDate.parse("2025-08-01")
        val guide = VersionedGuide(CapabilityObservation(probe, "publisher", true), "9", release)
        fun select(vararg guides: VersionedGuide<Boolean>) = probe.selectEvidence(null, guides.toList(), "9", release)
        assertNull(select(guide.copy(published = release.minusDays(1)), guide.copy(coveredVersion = "8")))
        assertEquals(guide.observation, select(guide))
        val contradiction = guide.observation.copy(source = "pinned-runtime", measured = false)
        assertNull(select(guide, guide.copy(observation = contradiction)))
        assertEquals(contradiction, probe.selectEvidence(contradiction, listOf(guide), "9", release))
    }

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
