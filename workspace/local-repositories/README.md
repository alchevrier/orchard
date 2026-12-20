# Local repositories (`:local-repositories`)

Record repository bindings and manage the worktrees reserved for local work.

Distinguish the bound repository from a reserved checkout. Consumers must recheck the current revision before applying a candidate.

## Source entry points

- [RepositoryBindingStore.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/RepositoryBindingStore.kt)

[Direct Orchard dependencies](build.gradle.kts): none.

From the repository root: `./gradlew :local-repositories:jvmTest`.

[Workspace](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
