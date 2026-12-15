package com.orchard.backend.attention

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import java.time.LocalDate
import com.orchard.backend.agent.GradleCapabilities
import com.orchard.backend.agent.GradleCapabilityReceipt
import com.orchard.backend.agent.capabilityMethodHash
import com.orchard.backend.agent.capabilityRuntime

class CapabilityDecisionTest {
    @Test
    fun `API checks reject arbitrary source and out of scope operations before compilation`() {
        val paths = listOf("src/main/java/Client.java")
        val check = com.orchard.backend.agent.JavaApiCheck(paths.single(), "java.net.URI", "STATIC",
            "create", listOf("java.lang.String"), "java.net.URI")
        listOf(check.copy(path = "other"), check.copy(owner = "a.b; class C {}"),
            check.copy(parameters = listOf("int ignored")), check.copy(member = "create()"),
            check.copy(result = "void {}"), check.copy(operation = "EXECUTE")).forEach {
            assertEquals(false, it.validFor(paths))
        }
    }

    private class PythonImports(private val imports: Set<String>?) : CapabilityInventory {
        override val method = "python-import-fixture-v1"
        override val source = "fixture:import-report"
        override val environment = mapOf("python" to "3.13")
        override fun measure(operation: String, scope: String): Boolean? =
            if (scope == "venv" && operation.startsWith("import:")) imports?.contains(operation.removePrefix("import:")) else null
    }

    @Test
    fun `Gradle and Python inventories share applicability and failure semantics`() {
        val gradle = GradleCapabilityReceipt("build", capabilityMethodHash, capabilityRuntime, "output",
            GradleCapabilities("9.3", "25", "25", 25, 17, "17", "25", emptyList(), emptyList(),
                emptyList(), listOf("example"), true))
        fun check(inventory: CapabilityInventory, unavailable: CapabilityInventory, scope: String, operation: String) {
            val question = CapabilityQuestion("file", "$operation:example", scope, true)
            val probe = ProbeProposal(question, inventory.method, inventory.environment)
            val observed = inventory.observe(question)
            assertEquals(CapabilityDecision.SUPPORTED, probe.evaluate(observed))
            val absent = question.copy(operation = "$operation:absent")
            val required = probe.copy(question = absent)
            assertEquals(CapabilityDecision.CONTRADICTED, required.evaluate(inventory.observe(absent)))
            assertEquals(CapabilityDecision.UNRESOLVED, required.evaluate(unavailable.observe(absent)))
            assertEquals(CapabilityDecision.UNRESOLVED, probe.copy(environment = mapOf("lock" to "changed")).evaluate(observed))
        }
        check(gradle, gradle.copy(observed = gradle.observed.copy(complete = false)), ":compileJava", "package")
        check(PythonImports(setOf("example")), PythonImports(null), "venv", "import")
    }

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
