# Orchard target architecture

The [MVP](../../ROADMAP.md#mvp-architecture-and-consolidation-rules) is to develop Orchard in Orchard, securely and locally, without VS Code or required remote inference. A developer should be able to start a change, delegate part of it, interrupt the work and finish it manually without changing repositories, losing evidence or bypassing review.

This is a design target, not an acceptance report. See the [current module map](architecture.md#module-boundaries) and [workflow gaps](architecture.md#mvp-gaps-by-user-workflow) for what exists today.

## One workspace, two ways to work

The arrows show information and requests, not imports, processes or grants of authority.

```mermaid
flowchart TD
    W[Workbench] -->|delegate or supervise| A[Autopilot]
    W -->|manual request| G[Governance]
    A -->|proposed operation| G
    S[Workspace] -->|project and revision| C[Cognition]
    K[Knowledge] -->|observations and gaps| C
    C -->|recommended next step| A
    G -->|authorized scope| E[Engineering]
    E -->|bounded reads and edits| S
    E -->|verification observations| K
    K -->|evidence for independent review| G
    A -->|progress and decisions needed| W
    A -->|authorized inference request| I[Infrastructure]
    I -->|untrusted candidate| A
```

The [backend](../../backend/README.md) assembles the eight domains. It is not a ninth domain. Keep library dependencies one-way, with no library depending on the backend. The desktop uses the application API, not direct access to backend stores. A domain directory is an ownership boundary, not a requirement for another service.

## Where decisions belong

| Question | Owner |
| --- | --- |
| What can I inspect, edit or supervise? | [Workbench](../../workbench/README.md) presents the project and requests actions. |
| Which project, checkout and revision are we working on? | [Workspace](../../workspace/README.md) supplies identity, state and history. |
| How do we inspect, change or test it? | [Engineering](../../engineering/README.md) executes bounded operations and reports observations. |
| What matters and what should happen next? | [Cognition](../../cognition/README.md) tracks dependencies and recommends a move. |
| What do we know, and does it still apply? | [Knowledge](../../knowledge/README.md) retains evidence, provenance and limits. |
| Who is doing the work, and when must it stop? | [Autopilot](../../autopilot/README.md) coordinates admitted work under staffing and resource limits. |
| What is permitted, and what counts as acceptance? | [Governance](../../governance/README.md) enforces policy and independent decisions. |
| How do we persist records and reach a model? | [Infrastructure](../../infrastructure/README.md) supplies storage and provider adapters. |

## Example: change a repository and verify it

1. **Establish the basis.** Open the bound repository and select a revision. Keep the requested outcome separate from what the current source appears to do.
2. **Choose the next step.** A developer can request a known check directly. For delegated work, Attention identifies relevant constraints and evidence. Reasoning may recommend a check, a question, a plan revision or a stop. A known procedure does not need a model.
3. **Resolve only the gap.** For example, ask Analysis which consumers depend on a changed interface. Supply pinned references and scope. Analysis returns findings or missing evidence. An agent receives an assignment from Reasoning and facts from Reporting, not the Attention graph. Model output remains a candidate. These boundaries are the target of [proposed ADR 058](../adrs/058-reasoning-and-bounded-inference.md).
4. **Apply within authority.** Validate the candidate and recheck the revision, permissions, policy and available resources before acting. Manual and delegated edits use the same safeguards. Remote inference requires explicit permission.
5. **Verify and review.** Record what actually ran against the candidate revision. A passing check is not independent audit, acceptance or promotion. Keep those decisions separate and attributable.
6. **Resume or revise.** On interruption, recover the recorded state and recheck its basis. New evidence can reopen dependent decisions without erasing history or renewing retry budgets. See [ADR 057](../adrs/057-evidence-driven-replanning-and-research.md).

## How to demonstrate the target

Use Orchard's desktop to inspect and edit Orchard itself, delegate a bounded change locally, interrupt and resume it, review the diff, run checks, diagnose a failure, and promote a verified revision locally. Build and run that revision and continue working in it. Record the evidence for the same change throughout. A module test, a scripted provider or a successful backend request alone cannot demonstrate this workflow.
