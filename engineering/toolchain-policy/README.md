# Toolchain policy (`:toolchain-policy`)

Describe supported toolchains and the verification command forms allowed by their profiles.

A command matching a policy is not evidence that the tool is installed or that a check passed. Execution and observation happen separately.

## Source entry points

- [ToolchainPolicyPack.kt](src/jvmMain/kotlin/com/orchard/backend/agent/ToolchainPolicyPack.kt)

[Direct Orchard dependencies](build.gradle.kts): none.

From the repository root: `./gradlew :toolchain-policy:jvmTest`.

[Engineering](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
