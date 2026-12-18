package com.orchard.backend.agent

import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JvmTestEvidenceTest {
    @Test
    fun `unit reports cannot satisfy missing integration tasks or entirely skipped suites`() {
        val root = createTempDirectory("orchard-test-report-scope-")
        try {
            val unit = root.resolve("app/build/test-results/test/TEST-Unit.xml")
            Files.createDirectories(unit.parent)
            Files.writeString(unit, """<testsuite tests="1"><testcase name="unit"/></testsuite>""")
            val collector = JvmTestEvidenceCollector()
            fun diagnostic(vararg tasks: String): String? {
                val command = VerificationCommand("./gradlew", tasks.toList())
                val evidence = collector.collect(root, command, 0, "candidate")
                return jvmTestEvidenceDiagnostic("ACCEPTANCE", VerificationObservation(command.canonical(), 0, "hash", "", evidence))
            }
            assertEquals(null, diagnostic(":app:test"))
            assertTrue(requireNotNull(diagnostic(":other:test")).contains("no tests"))
            assertTrue(requireNotNull(diagnostic(":app:test", ":app:integrationTest")).contains("integrationTest"))
            val integration = root.resolve("app/build/test-results/integrationTest/TEST-Integration.xml")
            Files.createDirectories(integration.parent)
            Files.writeString(integration, """<testsuite tests="1" skipped="1"><testcase name="skipped"><skipped/></testcase></testsuite>""")
            assertTrue(requireNotNull(diagnostic(":app:integrationTest")).contains("no tests"))
            Files.writeString(integration, """<testsuite tests="1"><testcase name="integration"/></testsuite>""")
            assertEquals(null, diagnostic(":app:test", ":app:integrationTest"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `cached report trust is pinned to candidate revision and lost after restart`() {
        val root = createTempDirectory("orchard-test-report-freshness-")
        try {
            val report = root.resolve("build/test-results/test/TEST-Example.xml")
            Files.createDirectories(report.parent)
            Files.writeString(report, """<testsuite tests="1"><testcase name="works"/></testsuite>""")
            Files.setLastModifiedTime(report, FileTime.fromMillis(2_000))
            val collector = JvmTestEvidenceCollector()
            val command = VerificationCommand("./gradlew", listOf("test"))
            assertEquals(false, collector.collect(root, command, 3_000, "candidate-a")?.verifiedForRevision)
            assertEquals(true, collector.collect(root, command, 1_000, "candidate-a")?.verifiedForRevision)
            assertEquals(true, collector.collect(root, command, 3_000, "candidate-a")?.verifiedForRevision)
            assertEquals(false, collector.collect(root, command, 3_000, "candidate-b")?.verifiedForRevision)
            assertEquals(false, JvmTestEvidenceCollector().collect(root, command, 3_000, "candidate-a")?.verifiedForRevision)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `both admitted Gradle suites must execute in the owning module even when they share one task`() {
        val root = createTempDirectory("orchard-gradle-suite-ownership-")
        try {
            val unit = GradleTestSuite(":app:test", "example.ControllerTest")
            val integration = GradleTestSuite(":app:test", "example.ContentIntegrationTest")
            val required = setOf(unit, integration)
            val command = VerificationCommand("./gradlew", listOf("check"))
            fun writeReport(module: String, suite: GradleTestSuite, skipped: Boolean = false) {
                val report = root.resolve("${module}build/test-results/test/TEST-${suite.className}.xml")
                Files.createDirectories(report.parent)
                Files.writeString(report, """<testsuite name="${suite.className}" tests="1" skipped="${if (skipped) 1 else 0}"><testcase name="verifies">${if (skipped) "<skipped/>" else ""}</testcase></testsuite>""")
                Files.setLastModifiedTime(report, FileTime.fromMillis(2_000))
            }
            fun diagnostic(startedAt: Long = 1_000): String? {
                val evidence = JvmTestEvidenceCollector().collect(root, command, startedAt, "candidate")
                return gradleTestSuiteDiagnostic(required, listOf(VerificationObservation(command.canonical(), 0, "hash", "", evidence)))
            }
            writeReport("app/", unit)
            writeReport("", integration)
            val wrongModule = requireNotNull(diagnostic())
            assertTrue(":app:test (${integration.className})" in wrongModule)
            assertTrue(unit.className !in wrongModule)
            writeReport("app/", integration, skipped = true)
            assertTrue(integration.className in requireNotNull(diagnostic()))
            writeReport("app/", integration)
            assertEquals(null, diagnostic())
            assertTrue(integration.className in requireNotNull(diagnostic(startedAt = 3_000)))
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
