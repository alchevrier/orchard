# Machine resources (`:machine-resources`)

Apply machine usage policy and manage resource admission for local operations.

A resource lease permits use of capacity, not a repository edit. Callers must release the lease when work ends or is interrupted.

## Source entry points

- [MachineUsagePolicyStore.kt](src/jvmMain/kotlin/com/orchard/backend/resource/MachineUsagePolicyStore.kt)
- [MachineResourceControl.kt](src/jvmMain/kotlin/com/orchard/backend/resource/MachineResourceControl.kt)

[Direct Orchard dependencies](build.gradle.kts): none.

From the repository root: `./gradlew :machine-resources:jvmTest`.

[Governance](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
