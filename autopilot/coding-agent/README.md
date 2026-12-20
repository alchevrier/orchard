# Bounded coding agent (`:coding-agent`)

Build a model request from an assignment, evidence report and pinned source context, then decode candidate operations.

Do not pass the Attention graph or a mutable workspace to the agent. Backend coordination checks authority, validates the candidate and applies permitted edits.

## Source entry points

- [CodingContracts.kt](src/jvmMain/kotlin/com/orchard/backend/agent/CodingContracts.kt)
- [CodingAgent.kt](src/jvmMain/kotlin/com/orchard/backend/agent/CodingAgent.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:ledger-io`](../../infrastructure/ledger-io/README.md).

From the repository root: `./gradlew :coding-agent:jvmJar`.

[Autopilot](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
