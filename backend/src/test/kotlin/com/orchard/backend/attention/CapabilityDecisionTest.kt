package com.orchard.backend.attention

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import com.orchard.backend.engineering.GradleCapabilities
import com.orchard.backend.engineering.GradleCapabilityReceipt
import com.orchard.backend.engineering.capabilityMethodHash
import com.orchard.backend.engineering.capabilityRuntime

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

    private class Inventory(
        override val target: CapabilityTarget,
        private val available: Set<String>?,
        override val operation: String = DEPENDENCY_AVAILABLE,
    ) : CapabilityAdapter {
        override val method = "fixture-inventory-v1"
        override val scope = "main"
        override val environment = mapOf("lock" to "pinned")
        var reads = 0
        override fun observe(question: CapabilityQuestion<Boolean>): CapabilityObservation<Boolean> {
            reads++
            return CapabilityObservation(ProbeProposal(question, method, environment), "fixture:report",
                available?.contains(requireNotNull(question.subject)))
        }
    }

    @Test
    fun `Gradle and Python inventories share applicability and failure semantics`() {
        val gradle = GradleCapabilityReceipt("build", capabilityMethodHash, capabilityRuntime, "output",
            GradleCapabilities("9.3", "25", "25", 25, 17, "17", "25", listOf("src"), emptyList(),
                emptyList(), listOf("example"), true))
        fun check(inventory: BuildCapabilities, unavailable: BuildCapabilities, path: String) {
            val found = inventory.dependency(path, "example")
            assertEquals(CapabilityDecision.SUPPORTED, found.decision)
            val observed = assertNotNull(found.observation)
            val probe = observed.probe
            assertEquals(CapabilityDecision.CONTRADICTED, inventory.dependency(path, "absent").decision)
            assertEquals(CapabilityDecision.UNRESOLVED, unavailable.dependency(path, "absent").decision)
            assertEquals(CapabilityDecision.UNRESOLVED, probe.copy(environment = mapOf("lock" to "changed")).evaluate(observed))
        }
        check(gradle.capabilities, gradle.copy(observed = gradle.observed.copy(complete = false)).capabilities, "src/App.java")
        val python = BuildTarget("venv", null, mapOf("python" to LanguageToolchain(runtime = ToolIdentity("cpython", "3.13"),
            sourceRoots = setOf("src"), sourceSuffixes = setOf(".py"))))
        fun imports(names: Set<String>?) = BuildCapabilities(python, listOf(Inventory(requireNotNull(python.forLanguage("python")), names)))
        check(imports(setOf("example")), imports(null), "src/app.py")
    }

    @Test
    fun `selection binds build tool language operation and target without borrowing sibling evidence`() {
        val java = LanguageToolchain(ToolIdentity("javac", "21"), "jvm:17", ToolIdentity("jvm", "21"),
            setOf("src"), setOf(".java"))
        val kotlin = java.copy(processor = ToolIdentity("kotlinc", "2"), sourceSuffixes = setOf(".kt"))
        val mixed = BuildTarget("library", ToolIdentity("maven", "3"), mapOf("java" to java, "kotlin" to kotlin))
        val other = mixed.copy(buildTool = ToolIdentity("gradle", "9"))
        val javaReader = Inventory(requireNotNull(mixed.forLanguage("java")), setOf("shared"))
        val kotlinReader = Inventory(requireNotNull(mixed.forLanguage("kotlin")), emptySet())
        val otherReader = Inventory(requireNotNull(other.forLanguage("java")), emptySet())
        val adapters = listOf(otherReader, kotlinReader, javaReader)
        val capabilities = BuildCapabilities(mixed, adapters)
        val path = "src/App.java"
        val evidence = assertNotNull(capabilities.dependency(path, "shared").observation)
        assertEquals(0, kotlinReader.reads)
        assertEquals(0, otherReader.reads)
        assertEquals(CapabilityDecision.CONTRADICTED, capabilities.dependency("src/App.kt", "shared").decision)
        assertEquals(CapabilityDecision.CONTRADICTED, BuildCapabilities(other, adapters).dependency(path, "shared").decision)
        assertEquals(CapabilityDecision.UNRESOLVED, capabilities.assess(path, "java", "call-works", "main", "shared").decision)
        assertEquals(CapabilityDecision.UNRESOLVED, capabilities.dependency("test/App.java", "shared").decision)
        assertEquals(CapabilityDecision.UNRESOLVED, BuildCapabilities(mixed, listOf(javaReader)).dependency("src/App.kt", "shared").decision)
        assertEquals(CapabilityDecision.UNRESOLVED, BuildCapabilities(mixed, adapters + javaReader).dependency(path, "shared").decision)
        for (changed in listOf(mixed.copy(id = "other"), mixed.copy(buildTool = null),
            mixed.copy(languages = mapOf("java" to java.copy(runtime = ToolIdentity("jvm", "22")))))) {
            assertEquals(CapabilityDecision.UNRESOLVED, BuildCapabilities(changed, adapters).dependency(path, "shared").decision)
        }
        assertEquals(1, javaReader.reads)
        val siblingChanged = mixed.copy(languages = mixed.languages + ("kotlin" to kotlin.copy(platform = "native")))
        assertEquals(evidence, BuildCapabilities(siblingChanged, adapters).dependency(path, "shared").observation)
    }

    @Test
    fun `method selection does not promote availability to invocation or reuse a different target report`() {
        val target = BuildTarget("native", ToolIdentity("meson"), mapOf("cpp" to LanguageToolchain(
            processor = ToolIdentity("c++"), sourceRoots = setOf("src"), sourceSuffixes = setOf(".cpp"))))
        val cpp = requireNotNull(target.forLanguage("cpp"))
        val inventory = Inventory(cpp, setOf("widget"))
        val invocation = Inventory(cpp, emptySet(), INVOCATION_SUPPORTED)
        val capabilities = BuildCapabilities(target, listOf(inventory, invocation))
        val path = "src/main.cpp"
        val available = assertNotNull(capabilities.dependency(path, "widget").observation)
        assertEquals(CapabilityDecision.CONTRADICTED,
            capabilities.assessSource(path, INVOCATION_SUPPORTED, "widget").decision)
        assertEquals(CapabilityDecision.UNRESOLVED,
            capabilities.assessSource(path, INVOCATION_WITHOUT_PROVIDER, "widget").decision)
        val changed = target.copy(buildTool = ToolIdentity("make"))
        val stale = object : CapabilityAdapter by inventory {
            override val target = requireNotNull(changed.forLanguage("cpp"))
            override fun observe(question: CapabilityQuestion<Boolean>) = available
        }
        val rejected = BuildCapabilities(changed, listOf(stale)).dependency(path, "widget")
        assertEquals(CapabilityDecision.UNRESOLVED, rejected.decision)
        assertNull(rejected.observation)
        assertNotNull(rejected.diagnostic)
    }
}
