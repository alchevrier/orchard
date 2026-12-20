# Model policy (`:model-policy`)

Define provider catalog settings, execution profiles, token budgets and setup recommendations.

Keep configuration separate from live provider execution. A matching profile does not establish availability or permission to use a model.

## Source entry points

- [ModelProviderCatalog.kt](src/jvmMain/kotlin/com/orchard/backend/vector/ModelProviderCatalog.kt)
- [ModelExecutionProfile.kt](src/jvmMain/kotlin/com/orchard/backend/vector/ModelExecutionProfile.kt)
- [ModelProfileSettingsStore.kt](src/jvmMain/kotlin/com/orchard/backend/vector/ModelProfileSettingsStore.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:command-contracts`](../../workspace/command-contracts/README.md), [`:ledger-io`](../ledger-io/README.md).

From the repository root: `./gradlew :model-policy:jvmTest`.

[Infrastructure](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
