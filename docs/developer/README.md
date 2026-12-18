# Orchard Developer Documentation

This documentation covers the current Kotlin codebase and the Milestone 10.2 conductor implementation.

## Reading Order

1. [Architecture](architecture.md) for process, module, and authority boundaries.
2. [Development](development.md) for prerequisites, commands, and test strategy.
3. [Persistence and Recovery](persistence.md) before changing a store or serialized model.
4. [API Reference](api-reference.md) before changing backend routes or the desktop client.
5. [Extension Points](extension-points.md) before adding providers, profiles, prompts, policies, workflow authorities, or projections.
6. [Conversation Conductor](conversation-conductor.md) before changing conversation authority, capabilities, recovery, or multi-objective scheduling.

Use [ADRs](../adrs/) for rationale and the [Roadmap](../../ROADMAP.md) for intended sequencing. This guide describes delivered behavior; neither it nor the roadmap authorizes a runtime transition.

## Repository Map

Use the [eight MVP domains](../../ROADMAP.md#mvp-architecture-and-consolidation-rules) and [module ownership table](architecture.md#module-boundaries) before choosing a location. The backend still hosts the integrated services.

[Proposed ADR 058](../adrs/058-reasoning-and-bounded-inference.md#existing-implementation-and-migration) maps existing decision logic to Attention, Reasoning and bounded inference. It describes responsibilities, not a new service.

```text
backend/
  src/main/kotlin/com/orchard/backend/
    OrchardApplication.kt       composition root, routes, workers
    agent/                      coding worker and repository gateway
    analysis/                   repository relationships and execution plans
    attention/                  domain obligations, evidence adapters and model context
    reasoning/                  repository analysis scope, assignments and model envelopes
    company/                    staffing, company circuit, audit, promotion
    conversation/               conductor and project setup
    config/                     local path model
    pilot/                      operator status and permitted actions
    report/                     project and repository reporting
    standards/                  conformance scans, campaigns and resolution
    vector/                     inference adapters and output schemas
    workspace/                  live snapshots, admission, workflow coordination and recovery
  src/main/resources/default-system-prompts/
  src/test/kotlin/
workspace/                      command-contracts, local-repositories, project-state
engineering/                    toolchain-policy, jvm-test-evidence
cognition/                      attention-core
knowledge/                      model-evidence, repository-evidence
autopilot/                      conversation-authority, delivery-planning, execution-history, project-reports
governance/                     company-authority, standards-authority, machine-resources
infrastructure/                 ledger-io, model-policy
workbench/frontend/
  src/desktopMain/kotlin/
    Main.kt
    com/orchard/frontend/
      network/                  typed Ktor client and DTOs
      ui/                       Compose projections and commands
  src/desktopTest/kotlin/
docs/
  adrs/                         accepted architecture decisions
  user-guide/                   operator documentation
  developer/                    implementation documentation
```

## Core Engineering Rules

- Treat model output as untrusted candidate data.
- Validate deterministically before admission or mutation.
- Pin decisions to IDs, revisions, hashes, and repository evidence.
- Keep coding, independent audit, company acceptance, and promotion separate.
- Preserve append-only or revisioned history.
- Use canonical local paths and reject unsafe traversal.
- Keep network services on loopback unless a later admitted architecture changes that boundary.
- Update the relevant guide and ADR/roadmap surfaces in the same change.

## Source of Truth

When documentation becomes stale, use this order:

1. executable tests and implementation;
2. accepted ADRs and serialized compatibility constraints;
3. this developer guide;
4. root README summaries.

Fix stale documentation as part of the behavior change rather than retaining two competing descriptions.
