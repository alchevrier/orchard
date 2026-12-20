# JVM test evidence (`:jvm-test-evidence`)

Collect JVM test report observations and diagnose missing or inadequate suite evidence.

Check that the required suites actually ran. A successful Gradle exit alone does not establish test execution or product acceptance.

## Source entry points

- [JvmTestEvidence.kt](src/jvmMain/kotlin/com/orchard/backend/agent/JvmTestEvidence.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:ledger-io`](../../infrastructure/ledger-io/README.md), [`:toolchain-policy`](../toolchain-policy/README.md).

From the repository root: `./gradlew :jvm-test-evidence:jvmTest`.

[Engineering](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
