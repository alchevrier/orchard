# Execution history (`:execution-history`)

Record workflow events, worker claims, attempts, correction dispatch and persistence stops.

Recover from recorded events without recreating consumed retries. Keep worker evidence and its purpose observations together; independent acceptance belongs to Governance.

## Source entry points

- [WorkflowMemoryStore.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/WorkflowMemoryStore.kt)
- [CodingWorkerStore.kt](src/jvmMain/kotlin/com/orchard/backend/agent/CodingWorkerStore.kt)
- [CodingWorkerAttemptStore.kt](src/jvmMain/kotlin/com/orchard/backend/agent/CodingWorkerAttemptStore.kt)
- [ResourceBoundedPersistence.kt](src/jvmMain/kotlin/com/orchard/backend/attention/ResourceBoundedPersistence.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:attention-core`](../../cognition/attention-core/README.md), [`:command-contracts`](../../workspace/command-contracts/README.md), [`:company-authority`](../../governance/company-authority/README.md), [`:delivery-planning`](../delivery-planning/README.md), [`:ledger-io`](../../infrastructure/ledger-io/README.md), [`:local-repositories`](../../workspace/local-repositories/README.md), [`:project-state`](../../workspace/project-state/README.md).

From the repository root: `./gradlew :execution-history:jvmTest`.

[Autopilot](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
