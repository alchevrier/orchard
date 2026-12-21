package com.orchard.backend.agent

import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToolchainPolicyCatalogTest {
    @Test
    fun `only a repository executable can be pinned to a full blob identity`() {
        val command = VerificationCommand("./tools/check", executableBlob = "1".repeat(40))
        command.validateStructure()
        assertFailsWith<IllegalArgumentException> { command.copy(executable = "check").validateStructure() }
        assertFailsWith<IllegalArgumentException> { command.copy(executableBlob = "HEAD").validateStructure() }
        val trial = command.copy(inputOmissionTrial = InputOmissionPolicy(listOf("runtime")))
        assertFailsWith<IllegalArgumentException> { trial.copy(executableBlob = null).validateStructure() }
        assertFailsWith<IllegalArgumentException> { trial.copy(arguments = listOf("extra")).validateStructure() }
        assertFailsWith<IllegalArgumentException> { trial.copy(inputOmissionTrial = InputOmissionPolicy(listOf("../tool"))).validateStructure() }
    }

    @Test
    fun `method discovery considers only matching profiles without merging commands or using a stale selection`() {
        val repository = createTempDirectory("orchard-methods-")
        Files.createFile(repository.resolve("project.marker"))
        fun profile(id: String, kind: String, marker: String = "project.marker") =
            ToolchainProfile(id, allFiles = listOf(marker), commands = mapOf(kind to VerificationCommand("verify")))
        val catalog = FileToolchainPolicyCatalog(builtInPack = ToolchainPolicyPack(1, "local", 2, listOf(
            profile("active", "BUILD"), profile("elsewhere", "TEST", "other.marker"),
            profile("checks", "TEST"), profile("other", "ACCEPTANCE"),
            profile("new", "TEST", "new.marker").copy(priority = 1),
        )))
        val selected = requireNotNull(catalog.resolve(repository))
        val source = catalog.methodSources(repository, selected, "TEST").single()
        assertTrue(source.startsWith("local@2/checks:TEST#"))
        assertEquals(setOf("BUILD"), selected.commands.keys)
        Files.createFile(repository.resolve("new.marker"))
        assertFailsWith<IllegalStateException> { catalog.methodSources(repository, selected, "TEST") }
    }

    @Test
    fun `external toolchain pack validation rejects repository escape detectors`() {
        val repository = createTempDirectory("orchard-policy-repository-")
        val policyDirectory = createTempDirectory("orchard-invalid-toolchain-packs-")
        Files.writeString(
                policyDirectory.resolve("invalid.json"),
                """
                {
                    "schemaVersion": 1,
                    "packId": "community.invalid",
                    "packVersion": 1,
                    "profiles": [{
                        "id": "escape",
                        "allFiles": ["../outside"],
                        "commands": {
                            "BUILD": { "executable": "./verify", "arguments": ["build"] }
                        }
                    }]
                }
                """.trimIndent(),
        )

        assertFailsWith<IllegalArgumentException> {
                FileToolchainPolicyCatalog(policyDirectory).resolve(repository)
        }
    }

    @Test
    fun `external toolchain pack wins an equal-priority match explicitly`() {
        val repository = createTempDirectory("orchard-policy-repository-")
        val gradle = repository.resolve("gradlew")
        Files.writeString(gradle, "#!/bin/sh\nexit 0\n")
        gradle.toFile().setExecutable(true)
        val policyDirectory = createTempDirectory("orchard-priority-toolchain-packs-")
        Files.writeString(
                policyDirectory.resolve("override.json"),
                """
                {
                    "schemaVersion": 1,
                    "packId": "community.gradle-policy",
                    "packVersion": 1,
                    "profiles": [{
                        "id": "gradle-wrapper",
                        "priority": 100,
                        "allFiles": ["gradlew"],
                        "commands": {
                            "BUILD": { "executable": "./gradlew", "arguments": ["community-build"] }
                        }
                    }]
                }
                """.trimIndent(),
        )

        val policy = requireNotNull(FileToolchainPolicyCatalog(policyDirectory).resolve(repository))

        assertEquals("community.gradle-policy", policy.packId)
        assertEquals(listOf("community-build"), policy.commands.getValue("BUILD").arguments)
    }

    @Test
    fun `external toolchain pack file size is bounded before decoding`() {
        val repository = createTempDirectory("orchard-policy-repository-")
        val policyDirectory = createTempDirectory("orchard-oversized-toolchain-packs-")
        Files.writeString(policyDirectory.resolve("oversized.json"), " ".repeat(256 * 1024 + 1))

        assertFailsWith<IllegalArgumentException> {
                FileToolchainPolicyCatalog(policyDirectory).resolve(repository)
        }
    }

    @Test
    fun `malformed hot-loaded pack is distinct from a valid catalog with no match`() {
        val repository = createTempDirectory("orchard-policy-repository-")
        val policyDirectory = createTempDirectory("orchard-malformed-toolchain-packs-")
        val catalog = FileToolchainPolicyCatalog(policyDirectory)
        assertNull(catalog.resolve(repository))
        Files.writeString(policyDirectory.resolve("partial.json"), "{\"schemaVersion\":1")

        assertFailsWith<IllegalStateException> {
            catalog.resolve(repository)
        }
    }
}
