# Project state (`:project-state`)

Persist workspace history, project definitions, design revisions and archives.

Preserve historical identities during recovery. An updated design must not silently replace the basis of previously admitted work.

## Source entry points

- [WorkspaceRepository.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/WorkspaceRepository.kt)
- [ProjectGenesisStore.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/ProjectGenesisStore.kt)
- [DesignGovernanceStore.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/DesignGovernanceStore.kt)
- [ProjectArchiveStore.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/ProjectArchiveStore.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:command-contracts`](../command-contracts/README.md), [`:ledger-io`](../../infrastructure/ledger-io/README.md).

From the repository root: `./gradlew :project-state:jvmJar`.

[Workspace](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
