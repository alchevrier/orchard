# Model evidence (`:model-evidence`)

Record model observations, context quality, boundary traces and coding benchmarks.

Use these records to distinguish an input gap from an invalid response or a downstream failure. Provider success does not establish engineering correctness.

## Source entry points

- [ModelExperienceStore.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/ModelExperienceStore.kt)
- [ContextQualityReport.kt](src/jvmMain/kotlin/com/orchard/backend/attention/ContextQualityReport.kt)
- [ModelBoundaryTrace.kt](src/jvmMain/kotlin/com/orchard/backend/vector/ModelBoundaryTrace.kt)
- [CodingBenchmarkStore.kt](src/jvmMain/kotlin/com/orchard/backend/vector/CodingBenchmarkStore.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:attention-core`](../../cognition/attention-core/README.md), [`:ledger-io`](../../infrastructure/ledger-io/README.md), [`:machine-resources`](../../governance/machine-resources/README.md), [`:model-policy`](../../infrastructure/model-policy/README.md).

From the repository root: `./gradlew :model-evidence:jvmTest`.

[Knowledge](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
