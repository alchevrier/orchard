# Delivery planning (`:delivery-planning`)

Represent work definitions, workflow steps, staged delivery, initial file plans and repository execution plans.

Bind plan revisions to their evidence and admitted scope. Keep the original plan available when a successor is proposed; execution attempts belong in execution history.

## Source entry points

- [WorkDefinitionStore.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/WorkDefinitionStore.kt)
- [DeliveryWorkflow.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/DeliveryWorkflow.kt)
- [GreenfieldDeliveryPlan.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/GreenfieldDeliveryPlan.kt)
- [RepositoryExecutionPlanStore.kt](src/jvmMain/kotlin/com/orchard/backend/analysis/RepositoryExecutionPlanStore.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:attention-core`](../../cognition/attention-core/README.md), [`:command-contracts`](../../workspace/command-contracts/README.md), [`:ledger-io`](../../infrastructure/ledger-io/README.md), [`:project-state`](../../workspace/project-state/README.md), [`:repository-evidence`](../../knowledge/repository-evidence/README.md).

From the repository root: `./gradlew :delivery-planning:jvmJar`.

[Autopilot](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
