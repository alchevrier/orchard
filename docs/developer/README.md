# Developing Orchard

**The MVP is to develop Orchard in Orchard, securely and locally, without VS Code or remote inference.** A developer and supervised Autopilot must use the same repository, tools, evidence and safeguards.

Start with the [MVP and consolidation rules](../../ROADMAP.md#mvp-architecture-and-consolidation-rules). Check the [workflow gaps](architecture.md#mvp-gaps-by-user-workflow) before treating a backend capability as a working desktop feature. For example, a worker can read pinned source today, but a developer still needs a way to browse that source and see its revision.

## Repository Map

See the [target architecture](target-architecture.md) for the intended flow from a request to a verified change. Each domain README links to its modules and their source entry points.

Choose the domain that owns the behavior. The [module map](architecture.md#module-boundaries) describes what has moved and what remains in the [backend](../../backend/), which assembles the application.

| Domain | Responsibility |
| --- | --- |
| [Workbench](../../workbench/) | Let people navigate, edit, review and supervise work. |
| [Workspace](../../workspace/) | Maintain project identity, repository bindings, revisions and isolated worktrees. |
| [Engineering](../../engineering/) | Provide shared analysis, editing, build, test and debugging capabilities. |
| [Cognition](../../cognition/) | Keep relevant constraints and evidence in view and propose what to do next. |
| [Knowledge](../../knowledge/) | Retain verified findings and track when they need rechecking. |
| [Autopilot](../../autopilot/) | Coordinate delegated objectives, dispatch, interruption, recovery and reporting. |
| [Governance](../../governance/) | Enforce permissions, security, resource limits, independent review and acceptance. |
| [Infrastructure](../../infrastructure/) | Connect local models, storage and operating-system services. |

[Proposed ADR 058](../adrs/058-reasoning-and-bounded-inference.md) distinguishes Attention (what matters), Reasoning (what to do next and why) and inference (what to ask a model). These are responsibilities, not three new services.

## Reading Order

1. [Architecture](architecture.md) and [Development](development.md) — understand boundaries, run Orchard and select tests.
2. [Persistence and Recovery](persistence.md) — before changing stores, serialized records or replay.
3. [API Reference](api-reference.md) — before changing routes or desktop clients.
4. [Extension Points](extension-points.md) and [Conversation Conductor](conversation-conductor.md) — before changing providers, policies, commands or scheduling.

## Core Engineering Rules

- During consolidation, classify existing behavior before moving it. Prefer existing modules and one-way dependencies. No library depends on the backend.
- Treat model output as an untrusted proposal. Validate it and check authority before mutation. Keep coding, verification, independent audit, acceptance and promotion separate.
- Pin evidence to IDs, revisions and hashes. Preserve append-only or revisioned history and restart compatibility.
- Use canonical local paths, reject unsafe traversal and keep services on loopback.
- Test the affected workflow and update its guide. Distinguish controlled tests from live self-hosting evidence.

## Source of Truth

Use [the documentation authority order](../README.md) to resolve conflicts. The [roadmap](../../ROADMAP.md) sets direction; it does not authorize runtime actions.
