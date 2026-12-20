# Workspace

Keep the project, its documents and its Git checkout identifiable across manual work, delegation and recovery.

A worktree identifies where an operation can occur, not whether it is permitted. The backend still coordinates onboarding, snapshots and replay. Keep delivery plans and execution attempts with Autopilot.

## Modules

- [`:command-contracts`](command-contracts/README.md) - Define document identifiers, intent and conversation command references.
- [`:local-repositories`](local-repositories/README.md) - Record repository bindings and manage the worktrees reserved for local work.
- [`:project-state`](project-state/README.md) - Persist workspace history, project definitions, design revisions and archives.

[Target architecture](../docs/developer/target-architecture.md) | [Current module map](../docs/developer/architecture.md#module-boundaries)
