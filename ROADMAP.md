# Orchard Roadmap

## Roadmap Metadata

| Field | Value |
| --- | --- |
| Roadmap ID | `ORCHARD-ROADMAP` |
| Version | `12` |
| Status | `ACTIVE` |
| Updated | `2026-12-21` |
| Delivered baseline | Milestone 10.1 |
| Next milestone | `10.2.2` PR-Centered Multi-Actor Corrective Delivery |
| Canonical path | `ROADMAP.md` |

## How To Use This Roadmap

This file is Orchard's canonical statement of intended product direction. It is deliberately tracked at the repository root and treated as a foundation file by repository context collection so Architect, analysis, coding, audit, and conformance workflows can recover the plan in later sessions.

The roadmap is planning context, not execution authority. A milestone marked `NEXT` or `PLANNED` does not authorize repository mutation, bypass product genesis, admit a design, accept a plan, grant an exception, or change policy. Existing admitted runtime records and accepted ADRs remain authoritative for execution and architecture.

Authority precedence is:

1. Admitted runtime authority and revision-pinned evidence.
2. Accepted ADRs and non-bypassable integrity invariants.
3. This roadmap for sequence, intent, dependencies, and boundaries.
4. [User and developer documentation](docs/README.md) for current operation and implementation.
5. README summaries and conversational context.

Use these stable states:

- `COMPLETE`: delivered, validated, documented, committed, and included in the delivered baseline.
- `IN_PROGRESS`: implementation is admitted and underway, but one or more exit-evidence gates remain open.
- `NEXT`: the single preferred milestone to design and implement next.
- `PLANNED`: dependency-ordered work with an agreed problem and outcome, but not yet admitted for implementation.
- `CANDIDATE`: valuable direction that still needs architectural discovery or sequencing.
- `DEFERRED`: intentionally postponed with a stated reason.
- `SUPERSEDED`: replaced by another milestone or decision; retain the entry and link its replacement.

## North Star

Orchard is a local-first autonomous software company that can understand a repository, turn intent and policy into bounded delivery work, execute through evidence-producing controls, verify promoted outcomes, learn from failure, and preserve enough authority and provenance to explain every decision later.

**MVP focus:** demonstrate the daily development workflow locally in Orchard, including secure, supervised autopilot and independent verification, without relying on VS Code or a remote model. **DEFERRED:** [background synthesis, challenge-driven recollection and cross-project transfer](docs/research/learning-from-engineering-experience.md) are research questions to revisit after MVP acceptance, not additional MVP gates. Existing ADR obligations and live acceptance criteria remain in force.

The target product presents that company through three immediately useful surfaces: repository-first onboarding, an inbox-style interface for following and driving individual tickets, and a Jira-like project view for understanding the whole body of work. Architecture maps, UML and workflow projections, documentation and ADR conversations, correlation graphs, and generalized self-healing amplify these core surfaces after they are usable.

The product moat is not the number of agents or generated artifacts. It is the closed institutional loop:

```text
Intent and policy
  -> revision-pinned repository understanding
  -> admitted design and work
  -> bounded implementation
  -> verification and independent audit
  -> local promotion
  -> follow-up evidence
  -> closure, remediation, or governed escalation
```

### MVP architecture and consolidation rules

**Acceptance question:** can the owner develop Orchard in Orchard, securely and locally, without VS Code or remote inference? Demonstrate the same repository, history and verification path for manual work and supervised autopilot. A module, endpoint, screen or passing fixture alone is not that demonstration.

The five product requirements are a daily development workbench, local sovereignty, security for Orchard and its output, interruptible autopilot, and deliberate knowledge maintenance. A newer technique is not automatically better: check relevance, applicability, necessity and evidence before adoption. External research is optional and explicitly authorized.

These are the eight ownership domains, not a target number of Gradle projects:

| Domain | Owns |
| --- | --- |
| Workbench | Human interaction: onboarding, Inbox, board, navigation, editing, review and diagnostics |
| Workspace | Project identity, source files, repository bindings, revisions and isolated environments |
| Engineering | Shared analysis, editing, build, execution, test and debugging tools |
| Cognition | Attention, reasoning over dependencies and selection of unresolved questions |
| Knowledge | Revision-bound observations, research, experiments, reuse and selective invalidation |
| Autopilot | Objectives, conversations, planning, dispatch, supervision, recovery and reporting |
| Governance | Authority, security, standards, resource limits, verification requirements, independent audit and promotion decisions |
| Infrastructure | Local model providers, storage mechanisms, OS and external adapters |

The backend assembles these domains; it is not a ninth domain. Manual and autonomous work must share tools and controls. Engineering produces evidence; Governance decides what it proves. Cognition selects questions, not permissions. See the [current module map and gaps](docs/developer/architecture.md#module-boundaries).

During consolidation:

1. Inventory and classify existing code by domain and MVP requirement before moving it. Record gaps separately; do not add product features or speculative mechanisms.
2. Prefer existing modules. Extract only cohesive responsibilities with a narrow contract and one-way dependencies. Merge or remove redundant code only after checking consumers, persistence, resources and acceptance obligations.
3. Preserve behavior, security, historical replay and live acceptance gates. Verify affected workflows and dependency direction; report controlled tests separately from live delivery.
4. Keep background synthesis, challenge-driven recollection and cross-project transfer in [deferred research](docs/research/learning-from-engineering-experience.md). Do not add placeholder modules for them.

## Immediate Product Priority

Orchard must first make the existing company understandable and operable without requiring the user to reconstruct state across setup forms, chat, logs, and isolated authority panels.

The priority order is:

1. **Repository-first onboarding**
  - Connect or clone the repository and open the project workspace immediately.
  - Derive a revision-pinned baseline of the repository's apparent intent, design, implementation, techniques, tests, reports, and evidence in the background.
  - Deliver the baseline progressively through report items instead of blocking entry behind a multi-step setup wizard.
  - Let the user confirm or correct inferred current intent and define the first desired outcome from the project workspace. Repository evidence cannot invent future human intent.
2. **Inbox-style project operation**
  - Make reports and ticket updates arrive as concise, threaded messages while Orchard works.
  - Render each report item's or ticket's one canonical conversation inside its Inbox content so the user can question, correct, prioritize, pause, approve, or request follow-up work without leaving the Inbox.
  - Make a user-started project conversation one new Inbox item backed by a durable report envelope and one canonical conversation.
  - Let users subscribe to meaningful changes for a ticket, outcome, capability, repository area, or later map selection without exposing a noisy internal event stream.
  - Bind every update to exact authority, repository revision, evidence, and downstream work so a reply has governed consequences rather than becoming detached chat history.
3. **Jira-like project overview**
  - Keep the project board as the portfolio-level view of outcomes, epics, stories, tasks, bugs, dependencies, state, and blocked decisions.
  - Make the board and inbox complementary projections of the same durable ticket authority. The board organizes all work; the inbox is where individual work is followed and driven.
  - Preserve direct navigation between the project overview and the canonical thread for any ticket or report item.

Later visual and autonomous capabilities must reuse this shared authority rather than create parallel truth. Maps explain how work and evidence connect; documents and ADRs explain why; self-healing repairs discrepancies without silently changing human intent.

## Non-Negotiable Invariants

Every roadmap milestone must preserve these constraints:

- Model output is candidate data until deterministic validation and the required admission authority accept it.
- Repository evidence, standards, prompts, plans, and decisions are pinned to immutable hashes or revisions.
- Coding cannot approve itself; verification, independent audit, acceptance, and promotion remain separate authorities.
- A completed task is not proof of repository-level outcome or conformance.
- Historical authority is append-only or revisioned; recovery never rewrites prior truth.
- Explicit exceptions narrow policy for a declared scope and duration; they never erase inherited policy silently.
- Local-first is the default. Remote inference and remote control require explicit policy and attributable authority.
- Orchard does not push a remote repository unless a future accepted decision introduces that authority.

## Delivery Sequence

### Milestone 10.1: Scoped Standards Overlays and Exception Authority

- State: `COMPLETE`
- Depends on: `9.8`, `9.9`, `10.0`
- Governing ADRs: ADR 040, ADR 041, ADR 042, ADR 043.

Goal: make effective engineering policy composable by scope and make `EXCEPTION_ACTIVE` a truthful, evidence-backed conformance disposition.

Why now: Milestone 10.0 can admit an `EXCEPTION_REQUEST`, and Milestone 9.8 recognizes active exceptions, but Orchard has no authority that can grant, scope, expire, revoke, or evaluate one.

Deliverables:

- Immutable organization, project, module, and work-item standard overlay records.
- A deterministic effective-standard resolver with explicit precedence and conflict reporting.
- Mandatory floors that child scopes may tighten but cannot weaken.
- Exception proposals and explicit admissions pinned to standard and repository revisions.
- Required exception scope, practice IDs, rationale, compensating controls, grantor, activation, expiry, review conditions, and revocation state.
- Routing from admitted Milestone 10.0 `EXCEPTION_REQUEST` decisions into candidate exception proposals without automatic grant.
- Conformance scans that emit `EXCEPTION_ACTIVE` only for an admitted, applicable, unexpired exception.
- Expiry, revocation, or scope drift that removes exception coverage and triggers new conformance attention.
- Cockpit projection of inherited policy, effective requirements, conflicts, exceptions, and expiry.

Exit evidence:

- Precedence and mandatory-floor tests cover every supported scope.
- Scope leakage, stale request, expiry, revocation, replay, and conflicting-overlay tests pass.
- A real scan proves that an applicable exception changes only its declared practices and scope.
- A follow-up scan proves that expired or revoked authority can no longer close a campaign.
- Full backend/frontend build, clean diagnostics, ADR, README update, and committed milestone.

Non-goals:

- Cryptographic identity, organizational login, quorum, and signatures.
- Fetching external policy repositories.
- Automatic legal or regulatory compliance claims.

### Milestone 10.2: Durable Multi-Objective Conversational Conductor

- State: `IN_PROGRESS`
- Depends on: `9.4`, `9.5`, `9.6`, `9.7`, `10.1`, `10.2.1`, `10.2.3`
- Governing ADRs: ADR 010, ADR 011, ADR 038 through ADR 047; ADR 044, ADR 045, and ADR 047 must be accepted before completion.

Goal: deliver the first complete Orchard operating experience: repository-first entry into a project, an inbox-style interface for following and driving ticket work, and a Jira-like project overview, all backed by the durable multi-objective conductor from discussion through local promotion.

Why now: Orchard already owns the individual company authorities and much of the durable conductor, but the user still encounters setup ceremony, conversational state, project state, and delivery evidence as separate experiences. The shortest path to immediate value is to enter the project from repository evidence, communicate meaningful progress through report and ticket threads, and retain the board as the whole-project control surface.

Product contract:

- One chronological conversation may contain several explicitly identified objective lanes.
- The operator can discuss, investigate, propose, admit, start, pause, resume, reprioritize, redirect, cancel, and inspect work from the inbox thread attached to the relevant ticket or report item.
- Each conversation is an independent durable Inbox item that may begin without project scope and later correlate with multiple projects, topics, tickets, reports, documents, or repository revisions.
- People may communicate chaotically across overlapping threads; Orchard compiles admitted consequences into ordered project-management, documentation, codebase, and governance projections without treating transcript text as authority.
- The project board shows all outcomes and tickets, while the inbox exposes subscribed changes, decisions, evidence, and conversations for individual work. Both project the same durable authority.
- Repository onboarding opens the project immediately and compiles its baseline asynchronously. Only future intent and genuine authority choices require user input.
- Conversation records prove what was said and correlated; existing domain records remain authoritative for product, work, code, evidence, audit, policy, and promotion.
- Model interpretation remains candidate data. Read-only discussion and inspection may run directly, while mutation requires an exact valid user admission.
- The user experiences durable report and ticket threads, but every model call receives a bounded reconstruction rather than an unbounded transcript.
- Independent objectives may progress concurrently under resource and repository policy; commands within one objective remain ordered.

Delivery slices:

1. **Conversation ledger and projection**
  - Checksummed append-only conversations, messages, immutable objective revisions, command proposals, admissions, and downstream correlations.
  - Stable IDs, content hashes, per-conversation sequence, client idempotency keys, recoverable replay, and typed APIs.
  - Objective states for candidate, awaiting admission, ready, active, paused, blocked, completed, cancelled, and superseded work.
2. **Interpretation and bounded context compiler**
  - A provider-neutral conversation profile with strict speech acts for discussion, inspection, objective formation, domain action, admission, control, status, and clarification.
  - Deterministic validation of every referenced conversation, message, objective, project, repository, proposal, and authority record.
  - Source-linked objective summaries, recent relevant dialogue, unresolved questions, current authority, and revision-pinned evidence compiled within the selected model budget.
  - Full model provenance, token usage, latency, prompt/output hashes, and provider-policy enforcement for every conversational inference.
3. **Typed domain-action adapters**
  - A closed capability registry declaring typed payload, read/mutation class, owning service, admission rule, allowed objective states, result type, and idempotency strategy.
  - Conductor adapters for genesis, work definition, staged planning, workflow start/cancel, repository analysis, coding progression, audit, promotion, standards, campaigns, and resolution.
  - Stable command IDs persisted as optional source references in downstream authority, or authority-specific deterministic adoption keys where extension is impossible.
  - Dispatch-intent records before service invocation and exact downstream ID/hash correlation afterward; recovery never matches by title, timestamp, or generated prose.
  - No direct store mutation and no duplicate conversational version of downstream authority.
  - Restart reconciliation when a domain mutation succeeds before conversational correlation is appended.
4. **Multi-objective scheduling and recovery**
  - Objective-scoped locks, acyclic dependencies, priority, resource admission, and independent-lane concurrency without a global chat mutex.
  - Run/case-scoped selection for analysis, coding, audit, and resolution workers where current service-wide mutexes prevent independent progress.
  - Destination-repository serialization and ancestry revalidation for promotion even when upstream worktrees execute concurrently.
  - Safe pause, resume, redirect, and cancellation semantics that preserve completed evidence and revalidate stale repository or policy authority.
  - Monotonic activity projection from asynchronous workers into the originating objective and conversation.
5. **Project inbox, ticket threads, and board**
  - An inbox-style desktop projection with unread, action-required, subscribed, blocked, and completed report updates while Orchard works asynchronously.
  - One canonical thread per independent conversation, with optional many-to-many correlation to tickets, reports, projects, documents, and repository evidence.
  - The canonical transcript, composer, objective controls, and command admissions embedded in the selected Inbox item, with board links selecting the same conversation there.
  - Every new conversation represented by one cross-project Inbox envelope and one canonical thread rather than a parallel global chat entry; later correlation never moves, merges, or replaces that thread.
  - User-created report scopes over a ticket, outcome, capability, or repository area, with subscriptions to meaningful revision-bound changes and configurable completion or continuation behavior.
  - A Jira-like project board for outcomes, epics, stories, tasks, bugs, dependencies, workflow state, and blocked authority, with direct navigation to each canonical thread.
  - Inline questioning, correction, control, review, and admission of exact proposed actions plus links into detailed authority and evidence projections.
  - Report updates are durable deltas over authoritative state, not rewritten summaries or a duplicate source of ticket truth.
  - Cursor-based refresh is sufficient initially; transport streaming is not required for correctness.
6. **Repository-first onboarding and model gate**
  - Accept either an absolute local Git folder or a credential-free HTTP(S) Git URL through one admitted `ONBOARD_REPOSITORY` command.
  - Clone URLs only into deterministic Orchard-managed storage with prompts, submodules, and LFS smudging disabled; never execute repository code during onboarding.
  - Create or select the project, bind the canonical repository, preserve exact command identity, and recover retries without duplicate projects or clones.
  - Open the project workspace after binding rather than requiring architecture, repository shape, sizing, or verification authority during onboarding.
  - Compile a revision-pinned baseline report of inferred current intent, design, code, techniques, tests, existing reports, and evidence as background work, with explicit supported, contradicted, unestablished, and stale findings.
  - Ask the user to confirm or correct inferred current intent and define the first desired outcome from the project workspace; defer unresolved implementation details into governed design and delivery.
  - Inspect installed model endpoints and bindings, register environment-referenced local or remote providers, and assign compatible bindings independently to conversation, definition, design synthesis, repository analysis, coding, and audit profiles.
  - Treat model installation or download as explicit machine setup; onboarding registers and verifies models but does not run package managers or `ollama pull`.
7. **Orchard-on-Orchard replacement proof**
  - Resume only after Milestone 10.2.1 replaces the falsified one-shot exact-replacement execution model.
  - Use one conversation to deliver three consecutive Orchard changes: a bounded defect, a cross-backend/frontend contract, and an authority change with persistence compatibility, tests, and an ADR.
  - Each change passes through design, an adequate executable work package, persistent coding and repair, verification, a candidate PR, independent audit, acceptance, and local promotion.
  - Conversation, explicit admission, provider configuration, and inspection are allowed; repository source edits outside Orchard's admitted coding worktrees are not.
  - Report human interventions, failed attempts, elapsed time, model/provider usage, tokens, peak memory, final promoted evidence, and any attempted bypass.

Exit evidence:

- Duplicate message delivery produces one durable message and at most one command or downstream action.
- Discussion cannot mutate authority, and model output cannot admit its own objective or action.
- Malformed, invented, ambiguous, stale, and cross-project references fail closed with a conversational clarification or diagnostic.
- Two independent objectives progress concurrently while one can be paused, redirected, or blocked without affecting the other.
- No hidden conversation-wide or worker-wide mutex serializes independent eligible objectives; same-destination promotion remains safely ordered.
- Objective dependencies remain acyclic and survive restart with exact state and priority.
- A crash between downstream mutation and correlation recovers without duplicate workspace entities, workflow runs, coding work, or promotion.
- Every mutating capability persists or deterministically resolves its source command identity; ambiguous adoption fails closed.
- A transcript larger than the selected model context remains operable through bounded, source-linked reconstruction.
- A compatible cloud-provider change preserves conversation, objective, and authority continuity.
- One conversation can plan one objective, execute another, observe an audit, and resolve a blocked objective without context leakage.
- Backend and desktop restart restore exact chronology, objective state, admissions, and correlated activity.
- Local-folder and URL onboarding produce one canonical bound project after retry or restart, reject credential-bearing URLs, and execute no repository-owned code.
- A newly bound project opens without a multi-step design wizard, produces a revision-pinned baseline report asynchronously, and lets the user define the first desired outcome from the project workspace.
- A user can create a report scope, subscribe to it, receive a meaningful evidence-backed delta, reply from its canonical thread, and observe the admitted consequence on the same ticket and project board after restart.
- The inbox and Jira-like board preserve one ticket identity and state; neither projection can drift from or silently overwrite the other.
- Workload-specific model assignments survive restart, reject incompatible context/capability budgets, and persist only credential references rather than secrets.
- After Milestone 10.2.1, the three defined Orchard-on-Orchard proof changes reach local promotion with no source edits outside Orchard worktrees and no bypass of the conductor or existing governance gates.
- Full backend/frontend build, clean diagnostics, compatibility tests, ADR acceptance, user/developer documentation, and committed milestone.

Non-goals:

- Treating the full transcript as one infinite model prompt.
- Letting chat records replace product, repository, evidence, audit, standards, or promotion authority.
- Unrestricted shell execution, silent mutation from ambiguous language, or model-authored admission.
- Remote multi-client control, cryptographic identity, quorum, signatures, or automatic Git push.
- Voice/mobile clients, distributed agent swarms, and automatic budget increases.
- Requiring the future symbol-aware evidence graph before the conductor can use existing revision-pinned repository analysis.
- Full architecture, UML, workflow, ADR, documentation, and evidence-map generation. These supercharge the core project experience after repository-first onboarding, inbox threads, subscriptions, and the board are proven.

Implementation evidence recorded on 2026-07-18:

- Durable ledger, strict bounded interpretation, typed APIs, exact admission/correlation/reconciliation, source-linked summaries, and the persistent desktop conductor are implemented.
- Analysis, coding, audit, and campaign-resolution work use run/case-scoped execution; coding claims and generated IDs are allocated atomically in durable stores.
- Objective state and dependencies are revalidated at dispatch, and paused/dependent correlated runs are filtered and priority-ordered before production worker scheduling.
- Conversational model provenance is structured and checksum-covered; capability descriptors expose ownership, admission, projected result, and idempotency contracts.
- Conversation, coding-worker, company-circuit, desktop-client, compatibility, and full Gradle build validation pass with no editor diagnostics.
- At that date, the remaining gate for the original conductor scope was to initialize admitted Orchard-on-Orchard authority and record the three required locally promoted changes, including intervention, provider/token, elapsed-time, failure, evidence, and bypass reports. ADR 044 remains `Proposed` until this proof succeeds.

Onboarding-gate evidence recorded on 2026-07-19:

- The conductor exposes admitted repository onboarding from absolute local folders or credential-free HTTP(S) Git URLs, with exact project command references and deterministic managed clone destinations.
- Managed cloning disables terminal prompts, submodule recursion, and LFS smudging and does not execute repository build or setup code.
- The conductor can inspect model configuration, register validated endpoint/binding pairs, and assign compatible bindings per execution profile without persisting credential values.
- Focused tests cover canonical local onboarding, restart idempotency, real HTTP Git cloning, embedded-credential rejection, model registration, compatible coding assignment, and incompatible-budget rejection.
- At that date, the remaining gate for the original onboarding scope was to run the three required Orchard-on-Orchard changes through the newly onboarded authority and record the proof report.
- These records prove the technical repository and model gate only. They do not claim completion of the Version 5 direct-to-project onboarding, baseline reports, subscriptions, canonical ticket threads, inbox, or board experience.

Execution-model experiment recorded on 2026-07-26:

- Orchard attempted a bounded two-file typography change through revision-pinned repository analysis, coding, verification, evidence, audit, acceptance, and promotion authority.
- Deterministic governance correctly rejected ambiguous or fabricated anchors, missing operations, cosmetic changes, tautological tests, partial semantic changes, and compile failures; no rejected candidate reached promotion.
- The 120B coding binding repeatedly failed to express the simple implementation through one-shot exact-text replacement proposals. Near-complete candidates were reverted and the repository was replanned instead of repairing local compile or test defects on the same candidate.
- This falsifies the current design assumption that additional context, exact replacement diagnostics, and bounded retries make one-shot model-authored patch serialization a viable general coding interface.
- The replacement proof is paused. Its durable attempts and retained candidates remain experiment evidence, and the backend dispatcher was stopped cleanly with the isolated worktree clean.
- Completion of Milestone 10.2 now depends on Milestone 10.2.1 and a successful replay using a materially smaller local coding model.

### Milestone 10.2.1: Executable Work Packages and Persistent Coding

- State: `DONE`
- Depends on: `9.4`, `9.5`, `9.6`, `9.7`, `10.1`
- Unblocks: `10.2`
- Governing ADR: ADR 046 (proposed until the replacement runtime and replay evidence are complete)

Goal: replace speculative one-shot patch generation with an engineering loop in which approved design becomes an adequate executable work package, a coding worker implements and repairs one persistent candidate, and independent analysis reviews the resulting PR against code, design, and intent.

Operating model:

- Principal authority owns need, intent, desired outcomes, and constraints.
- Senior design authority converts intent into a technical solution using the architecture bank and identifies ownership boundaries, risks, invariants, and verification strategy.
- Repository knowledge supports reuse and implementation discovery without pretending the design already knows every final changed file.
- A deterministic work-package compiler and independent adequacy verifier prove that a coding assignment is actionable before coding begins.
- The coding worker explores within admitted boundaries, proposes the actual file scope, writes code and tests, compiles, runs focused checks, and repairs the same isolated candidate until it passes or reports a genuine design blocker.
- A candidate PR freezes the actual diff, claims, tests, evidence, and deviations. Independent analysis then verifies that the claims match the code and that the implementation matches the admitted intent and design.

Deliverables:

1. **Versioned executable work package**
  - Pin intent revision, admitted design, repository revision, ownership boundary, allowed actions, constraints, invariants, expected behavior, verification strategy, and escalation conditions.
  - Include full editable source for bounded files or stable symbol-scoped source for larger files, plus relevant APIs, imports, repository conventions, and neighboring examples.
  - Distinguish likely design paths from the final implementation scope discovered by the coder.
2. **Independent package adequacy verification**
  - Reject missing behavior, contradictory constraints, unavailable APIs, insufficient source, unverifiable outcomes, and assignments that require the coder to make an architectural decision.
  - Answer whether a competent bounded coder can execute the package without rediscovering intent or design.
3. **Bounded coding tool protocol**
  - Replace model-authored exact old-text anchors with trusted operations such as bounded file rewrite, symbol replacement, class-member insertion, deterministic literal replacement with expected cardinality, file creation, deletion, source reads, and named checks.
  - Validate revision, path authority, syntax boundaries, operation cardinality, and resulting diff transactionally.
4. **Persistent candidate repair loop**
  - Preserve one isolated branch and candidate lineage across compile, test, lint, and semantic failures.
  - Return focused diagnostics and relevant source to the coding worker, checkpoint valid progress, and reserve repository reanalysis for stale authority or genuine design/scope defects.
  - Revert only when the package is abandoned, superseded, or proven invalid.
5. **PR-centered independent review**
  - Produce a local candidate PR artifact containing the actual diff, changed paths, implementation claims, tests, commands, evidence, and declared deviations.
  - Review claim truthfulness separately from intent and design alignment.
  - Preserve independent verification, architecture audit, quality audit, company acceptance, and controlled local promotion.
6. **Hardware and model degradation baseline**
  - Define supported 16, 32, 64, and 128 GiB profiles rather than treating a 64 GB model as the minimum viable coder.
  - Benchmark small, medium, and large coding bindings on the same fixed task suite and record completion, repair count, fabricated references, scope violations, changed lines, time, tokens, and peak memory.
  - Compare minimal tooling with the full Orchard architecture to measure what the system contributes beyond raw model capability.

Exit evidence:

- Replay the bounded typography task with no model-authored exact-text anchors and no repository reanalysis for local compile or test defects.
- A materially smaller local coding model changes exactly the required files, writes substantive production-bound tests, repairs at least one injected compile failure on the same candidate lineage, and reaches a reviewable PR.
- The coder may refine exact changed paths within the admitted ownership boundary; out-of-bound changes fail closed or escalate to design authority.
- Package adequacy tests reject missing source, unavailable imports or helpers, contradictory requirements, unverifiable outcomes, and hidden design decisions before coding starts.
- Deterministic tool tests cover stale revisions, ambiguous symbols, unexpected replacement cardinality, unauthorized paths, malformed source, partial application, restart recovery, and transactional rollback.

Implementation evidence recorded on 2026-07-26:

- Versioned executable work packages, deterministic adequacy admission, locked JSONL persistence, and package-pinned coding claims are implemented.
- Package-backed coding emits bounded tool batches rather than exact-text patch anchors. Trusted source reads, rewrites, creation, deletion, cardinality-checked literal replacement, and named checks fail closed at the package boundary.
- Verification and audit failures preserve and repair the current candidate lineage without repository reanalysis. The governed company scenario reaches audit, acceptance, and promotion through this persistent loop.
- Candidate PR artifacts freeze claims, paths, checks, evidence, and deviations; independent audit receives the PR with separate claim-truthfulness and intent/design review questions.
- The deterministic typography replay removes all six Serif uses present in the production source, injects a failing check, and repairs it on a direct descendant commit under one package.
- Durable benchmark records and the required small/large by minimal/full matrix are implemented for 16, 32, 64, and 128 GiB hardware profiles.
- The real `qwen3-coder:30b` replay completed on 2026-07-26 through Ollama 0.32.4's local llama.cpp-compatible runner endpoint. The model removed all six Serif references, added a production-source-bound test, received and repaired one injected unresolved-symbol failure, and produced passing frontend and full-build evidence on direct descendant commit `650215a4cb5033d95f76e1bff195a11af25590bb` of failed candidate `7fa08722b02d29e3d845478638d2ef0926e16f0e`.
- The candidate changed exactly the two admitted files, with 12 additions and 6 deletions. Accepted and corrective runner calls recorded 1,070 input tokens and 1,093 output tokens; the installed model artifact is 18 GB. Early malformed schema and source operations were rejected before mutation.
- Ollama 0.32.4's `/api/generate` and `/api/chat` proxy paths canceled this operation-shaped response after 72 generated tokens while the underlying local runner completed normally. The replay used Orchard's supported local compatible-provider boundary; provider conformance must retain a regression for this proxy behavior.
- The typography candidate was model-authored and validated through the bounded protocol in an isolated worktree, then promoted by the supervising developer. It does not claim that production Orchard performed package admission, audit, acceptance, and promotion for that run.
- PR analysis proves both that implementation claims match the actual code and that the result satisfies the pinned intent and design.
- Verification, independent audit, acceptance, and promotion remain separate from coding authority and reject self-approval.
- The benchmark reports quality degradation across model and hardware tiers and demonstrates measurable architectural compensation for smaller models.
- Full backend/frontend build, clean diagnostics, accepted ADR, updated user/developer documentation, and committed milestone.

Non-goals:

- Guaranteeing that every task succeeds on the smallest supported model.
- Allowing the coding worker to alter intent, weaken design constraints, approve its own package, or accept its own implementation.
- Unrestricted shell access or mutation outside admitted worktrees and ownership boundaries.
- Remote Git hosting integration; the first PR artifact and promotion remain local and revision-pinned.

### Milestone 10.2.2: PR-Centered Multi-Actor Corrective Delivery

- State: `NEXT`
- Depends on: `10.2.1`
- Unblocks: `10.2.3`
- Governing ADRs: ADR 004, ADR 036, ADR 046, and ADR 047.

Goal: make the local candidate PR the durable unit of implementation, independent review, correction, and downstream design reconciliation. Separate evidence, ownership, and operation authority before coding; preserve rejected candidates as immutable evidence; and compile focused successors from typed findings rather than repeatedly discarding useful work.

Deliverables:

1. **Compiled implementation authority**
  - Persist distinct revision-pinned evidence, ownership, and operation artifacts for every executable work package.
  - Compile package authority deterministically from admitted design, acceptance contract, repository evidence, ownership, and allowed actions.
  - Represent read-only compliant evidence explicitly so a cited source is never mistaken for a required code change or silently omitted from scope coverage.
2. **Candidate PR correction lineage**
  - Extend candidate PR records with parent lineage, terminal disposition, unresolved findings, and exact correction authority.
  - Keep rejected candidates immutable and inspectable; generate a bounded successor package for ordinary compile, test, verification, and review repairs.
  - Route stale authority, missing scope, and design contradiction to their owning authority instead of retrying coding under invalid premises.
3. **Separated review and design reconciliation**
  - Produce independent typed code-review, intent-review, design-review, and integration-review findings with evidence, requirement/invariant links, severity, and correction targets.
  - Build a revision-pinned dependency graph from design through package, candidate, finding, acceptance, and promotion.
  - Reconcile downstream candidates and packages after an admitted design successor without rewriting historical evidence or permitting obsolete promotion.
4. **Self-contained integration and actor conversation**
  - Start an isolated Orchard integration runtime with temporary storage, disposable repositories, ephemeral ports, deterministic time/model boundaries, real public APIs, restart exercise, and clean shutdown.
  - Project bounded specialist findings into the canonical conversation associated with the design, package, or candidate PR; conversation remains a projection over referenced authority.
  - Persist outcome-backed episodic learning and model/profile measurements without allowing conversation or model output to revise policy or acceptance rules.
5. **Resource-aware pipeline admission**
  - Schedule deterministic collection, compilation, and validation without model admission where possible.
  - Let independent work items pipeline on capable machines while constrained profiles serialize model stages and resume from the first invalid durable artifact.

Exit evidence:

- A candidate with an injected compile, test, code-review, and intent-review defect remains one inspectable lineage and receives bounded successors without broad repository reanalysis.
- A cited production source is deterministically classified as compliant read-only evidence or a required implementation owner before package admission.
- A design successor invalidates only dependent packages and candidates; unaffected candidates retain their promotion eligibility.
- A self-contained integration scenario starts a fresh Orchard runtime, uses public APIs and typed clients, survives a required restart, and shuts down with no user-specific external service prerequisite.
- Code, intent, design, and integration review findings remain distinguishable, evidence-linked, replay-safe, and cannot self-approve or promote a candidate.
- Full backend/frontend build, compatibility/replay coverage, ADR acceptance, developer and user documentation, and a committed milestone.

Non-goals:

- Replacing existing immutable evidence, audit, acceptance, or controlled promotion authority.
- Treating group conversation as a mutable authority graph or autonomous policy update mechanism.
- Requiring a live local model service for every integration test.

### Milestone 10.2.3: Orchard-Executed Governed Delivery

- State: `PLANNED`
- Depends on: `10.2.2`
- Unblocks: `10.2`
- Governing ADRs: ADR 036, ADR 046, and ADR 047.

Goal: execute one meaningful inbox-originated product change entirely through production Orchard, from admitted intent and design through package-backed coding, persistent repair, candidate PR review, independent audit, acceptance, and controlled local promotion.

Proof target: implement the existing Milestone 10.2 independent-conversation contract. Starting a conversation creates an unscoped cross-project Inbox item; admitted downstream work is aggregated into project-management, documentation, codebase, and governance views while the canonical conversation remains independent and immutable.

Exit evidence:

- A real project inbox work item starts the production analysis and package-backed coding path with a configured materially smaller local model.
- Multiple independent conversations can correlate with one authoritative work item, and one conversation can correlate with multiple domain records, without transcript merging or duplicated domain authority.
- Discussion alone changes no consolidated view; only an exact admitted action updates the owning domain and its projections.
- Orchard applies bounded operations only inside the admitted ownership boundary and retains one candidate lineage across an injected compile or test failure.
- Durable package, execution, candidate PR, evidence, audit, acceptance, and promotion records survive restart and are inspectable from the correlated inbox thread.
- Independent review separately proves candidate-PR claim truthfulness and intent/design alignment before acceptance.
- Accepted audit results invoke guarded local promotion without a manual promotion API call; stale, incomplete, or violating evidence fails closed.
- No supervising developer or external coding assistant authors, applies, repairs, approves, or promotes source during the proof run.

The small/large by minimal/full benchmark matrix continues as non-blocking measurement work. It informs supported hardware and model recommendations but does not block this MVP production proof.

### Milestone 10.2.4: Governed Autopilot and Outcome Experience Feedback

- State: `PLANNED`
- Depends on: `10.2.3`
- Governing ADRs: ADR 036, ADR 046, and ADR 047; a dedicated autopilot decision is required before admission.

Goal: let an operator explicitly delegate bounded delivery progression to Orchard while retaining evidence gates, stop conditions, and an auditable post-outcome feedback loop for work that was reported complete but proves incomplete in use.

Deliverables:

1. **Explicit autopilot policy**
  - Versioned project-scoped policy defining eligible work types, repository/module scope, risk ceiling, model/resource budgets, retry limits, required review/audit gates, notification level, and whether local promotion is delegated.
  - Default-deny policy: no remote push, exception grant, policy mutation, design admission, escalation resolution, or promotion outside the policy's exact delegated scope.
  - Deterministic stop conditions for design revision, clarification, escalation, audit violation, failed integration evidence, policy exception, stale authority, model/resource anomaly, or budget exhaustion.
2. **Evidence-gated autonomous progression**
  - Autopilot may advance only already-governed transitions whose exact evidence gates conform; it does not make model output authoritative.
  - Ticket reports and canonical conversations project the active policy, current stage, consumed budget, evidence, stop reason, and any automatic local promotion.
3. **Outcome experience reports**
  - Users can report `UNMET_CLAIM`, `REGRESSION`, `PARTIAL_OUTCOME`, `USABILITY_GAP`, `FALSE_POSITIVE_EVIDENCE`, or `NEW_REQUEST` against an accepted or promoted outcome.
  - Each report pins the candidate, work-package, design, review, audit, acceptance, and promotion authority available at submission, plus reproduction steps and optional evidence references.
  - Experience reports never rewrite historical acceptance; deterministic triage creates a corrective work item, review/integration attention, report-projection defect, or new outcome as appropriate.
4. **Retrieval-only learning and process measurement**
  - Derive recurring blind spots, verification gaps, reviewer/model-profile performance, and repository conventions from accepted outcomes and later experience evidence.
  - Inject bounded advisory learning into future design, package, review, and integration envelopes without allowing it to modify policy, design, acceptance, routing, or promotion.

Exit evidence:

- A policy outside its declared scope, risk ceiling, budget, or delegated transition fails closed and projects an actionable stop reason.
- An eligible low-risk ticket advances from admitted work through all required independent gates and local promotion without per-step user interaction.
- Clarification, escalation, design revision, failed audit, stale evidence, and resource/budget denial stop autopilot before the affected authority advances.
- A user experience report survives restart, preserves original decision history, creates the correct governed follow-up classification, and contributes only retrieval-only learning.
- The canonical ticket report explains both autonomous completion and any later unmet claim without presenting a revised narrative as historical truth.

Non-goals:

- Silent delegation inferred from conversational language.
- Automatic remote push, policy amendment, exception grant, escalation resolution, or broad model-budget increase.
- Treating user feedback or learned patterns as direct acceptance, design, or promotion authority.

### Milestone 10.2.5: Purpose-Driven Attention and Evidence-Bounded Completion

- State: `PLANNED`
- Depends on: `10.2.3`, `10.2.4`
- Governing ADRs: ADR 048, ADR 049, ADR 050, and ADR 051.

Goal: make admitted project purpose the root of delivery authority, compile role-specific Attention and required skills from purpose-linked claims, and let production Orchard stop, repair, or complete work only from revision-bound evidence within explicit time and resource budgets.

Deliverables:

1. **Durable purpose and completion authority**
  - Persist versioned project completion contracts compiled from admitted Genesis purpose, intended outcomes, cross-cutting obligations, non-goals, and acceptance authority.
  - Give every observable outcome claim a stable identity, required observation boundary, verification method, and invalidation dependencies.
  - Project `DEFINED`, `PLANNED`, `IMPLEMENTED_UNVERIFIED`, `EVIDENCE_RUNNING`, `EVIDENCE_FAILED`, `EVIDENCE_PASSED`, and `ACCEPTED` separately.
2. **Role-specific Attention compilation**
  - Compile purpose-rooted design, planning, coding, testing, review, repair, security, and operational projections from one shared authority graph.
  - Preserve forward claim-to-evidence coverage and reverse action-to-purpose traceability without sending every role the complete graph.
  - Distinguish compliant evidence-only owners from actionable owners so relevant existing code is not automatically scheduled for modification.
3. **Required skill authority**
  - Register versioned skills with purpose-linked capability, required authoritative inputs, allowed tools, output schema, validation, evidence type, budget, and escalation behavior.
  - Deterministically require applicable skills before model invocation and block claim acceptance when required skill execution is absent or invalid.
  - Keep skills replaceable without allowing them to define purpose, grant permission, or self-certify evidence.
4. **Claim-bound evidence and focused repair**
  - Bind every evidence record to the exact claim, completion contract, observation boundary, verification method, and candidate or release revision.
  - Compile failed observations into the smallest repair Attention frame containing the unresolved claim, failure class, responsible owner, permitted correction, and method to rerun.
  - Initial greenfield slice: build preparation and repair compile the failed scaffold claim and its deferred delivery obligations into one frame. The passing scaffold receipt does not satisfy application claims.
  - Prevent test source, passing unrelated checks, model summaries, or candidate claims from substituting for purpose-linked evidence.
5. **Resource-bounded persistence and stop authority**
  - Persist attempt bases, cumulative token and inference usage, wall-clock and queue time, model and skill identities, failure classes, evidence gain, and remaining budget.
  - Require materially new authority, evidence, method, or falsifiable hypothesis before a successor inference is admitted.
  - Project typed stop outcomes including resource deferral, deadline or budget exhaustion, recurrent failure, capability limit, required skill, architecture revision, human decision, policy block, and abandonment.
6. **Orchard-executed implementation and benchmark**
  - Use production Orchard to implement one bounded slice of this milestone from admitted purpose through candidate PR, evidence, independent review, acceptance, and local promotion.
  - Persist a fixed Attention planning benchmark derived from Milestone 10.2.2 candidate correction lineage and run identical flattened-versus-correlated conditions across supported local model tiers.
  - Record raw outputs, field-level deterministic normalization, graph score, model and frame fingerprints, tokens, latency, retries, stop decisions, and evidence outcomes.

Exit evidence:

- A project cannot become complete because code exists, tickets close, tests pass, or a model says `done`; every required purpose-linked claim has accepted evidence at the exact target state.
- Evidence at the wrong method, claim, observation boundary, contract revision, or repository revision cannot satisfy completion.
- A required skill cannot be skipped, widened, or replaced by model prose, and its validated execution survives restart.
- Repeating a materially equivalent failed inference without new evidence reaches a durable stop before another model call; restart does not reset attempts, budget, or elapsed deadline.
- A failed integration observation produces a claim-focused repair frame and does not reopen unrelated accepted claims or evidence-only owners.
- In the fixed Milestone 10.2.2 planning benchmark, the Attention condition preserves evidence-only versus actionable authority and exact verification methods with materially fewer unrepairable graph defects than flattened context.
- Production Orchard authors, verifies, reviews, accepts, and locally promotes one milestone slice without an external coding assistant changing source or declaring completion.
- Full backend/frontend build, compatibility and replay coverage, user/operator projections, accepted ADRs, documentation, and committed benchmark evidence.

Non-goals:

- Claiming that Attention makes model output correct without external evidence.
- One universal completion checklist for every project type.
- Unlimited autonomous retries because inference is local.
- Allowing skills, models, tests, or conversations to define project purpose or accept their own output.
- Requiring every role to receive the complete project authority graph.

### Milestone 10.2.6: Evidence-Driven Replanning and Research

- State: `IN_PROGRESS`
- Depends on: `10.2.5`
- Accepted decision: [ADR 057](docs/adrs/057-evidence-driven-replanning-and-research.md)
- [Decision map and implementation trace](docs/adrs/057-evidence-driven-replanning-and-research.md#relationship-to-existing-adrs): how purpose, evidence, Attention, work-package authority, retry limits, and acceptance connect.

Goal: research consequential uncertainties before planning, verify assumptions before coding, and revise only the affected parts of the plan when new evidence contradicts them.

#### MVP execution phases and resume point

**Resume Phase 1.1 intake integration first; Phase 1.2 remains in progress, working tree based on `b2e4491`.** This is the implementation order for local self-hosting, not a change to milestone states or execution authority. Follow [ADR 057](docs/adrs/057-evidence-driven-replanning-and-research.md) and the proposed [ADR 058](docs/adrs/058-reasoning-and-bounded-inference.md). Attention determines relevance; Reasoning proposes the next move. Knowledge retains verified evidence, Engineering executes authorized operations and Governance controls authority. The model is a replaceable inference processor.

1. **Reasoning:** 1.1 decision loop (implemented downstream, intake integration reopened); **1.2 knowledge acquisition**; 1.3 bounded inference; 1.4 evidence-driven feedback loop; 1.5 security and simplicity; 1.6 independent reasoning validation. Security and simplicity apply throughout.
2. **Autonomous delivery:** restart Project 53 from the original requirements only. Preserve history, but exclude previous solutions and reasoning from the fresh attempt. Keep ADR 057's run 36 recovery and independent prevention gates distinct; a fresh start does not satisfy either by itself or renew a retry budget.
3. **Daily development Workbench.**
4. **Complete supervised Autopilot.**
5. **Self-hosting acceptance:** develop Orchard inside Orchard securely and locally, without VS Code or required remote inference.

**1.2 controlled checkpoint (2026-12-21):**

- [Verification Attention](backend/src/main/kotlin/com/orchard/backend/attention/VerificationAttention.kt) derives a bounded request for the missing check from the admitted outcome and pinned source anchors. Verification working directories such as `.` are not source dependencies. Missing anchors block procedure lookup.
- **Attention feedback:** each observed check depends on its own authorized method. Pinned anchors, candidate references and historical leads remain unresolved facts on the missing method. The blocked worker returns the Attention objective, references and suspended orders. Admission retires the method question, not the check. The worker records the basis of single-command checks with their evidence and reevaluates the graph before reuse and after recording. Controlled ledger replay retains BUILD when only TEST changes; a missing binding cannot satisfy an observation. This does not establish independent acceptance or cover aggregate commands.
- [Company circuit](backend/src/test/kotlin/com/orchard/backend/company/CompanyCircuitTest.kt) traces a local candidate by profile hash through explicit fixture policy selection, execution, independent promotion recheck and restart. Promotion checks worker policy commands before starting and again before each policy invocation. Withdrawing a required command blocks rechecks without writing a receipt.
- [Knowledge](knowledge/repository-evidence/src/jvmMain/kotlin/com/orchard/backend/knowledge/VerificationHistory.kt) prioritizes a promoted receipt and command indexes among current local candidates only for the same project, revision, contract requirement and versioned profile fingerprint. Replacing a command under the same profile ID and version, or removing the profile, excludes the old reference without deleting history. Legacy receipts without bindings do not match. Recall proposes review, not execution or proof for another run.
- [Engineering](backend/src/main/kotlin/com/orchard/backend/engineering/RepositoryReader.kt) now checks pinned Git metadata when no policy candidate matches. It looks for executables named after the missing check beside the source anchors and in their ancestor directories. At most three path and blob references reach review. A matching name and executable bit do not prove behavior or permit execution.
- [Controlled AWK slice](backend/src/test/kotlin/com/orchard/backend/agent/CodingWorkerTest.kt): without a profile, Attention identifies BUILD and Engineering finds the tracked executable without running it or asking a model. The fixture operator [pins the reviewed blob](docs/developer/extension-points.md#add-a-toolchain-policy-pack). Engineering rejects changed bytes before launch. A scripted edit then goes through the worker, which runs the checks and records the source and verification basis. Reopening the workspace and replaying the receipts requires no rediscovery. Removing execute permission reopens only BUILD and its observation; restoring it makes the unchanged receipts applicable again. The same executable rejects invalid AWK syntax in a separate fixture control.
- [Input omission control](backend/src/main/kotlin/com/orchard/backend/engineering/ProcedureTrial.kt): under explicit local policy, Reasoning selects the single changed input in admitted scope. Engineering runs the same pinned command in disposable directories with and without that input. The AWK worker records both output hashes, exit codes, input blob and runtime fingerprint with the ordinary receipt. A separate always-successful command blocks before a passing receipt or automatic coding retry. This establishes sensitivity to absence, not correctness for arbitrary input.
- Applicability covers the selected command, pinned Git mode and blob, worktree bytes, execute access and host platform. For opted-in trials it includes the direct interpreter and declared runtime binaries. A substituted runtime fingerprint in controlled replay reopens BUILD and its observation while retaining TEST. The promotion circuit separately rejects removal of a recorded pin even when command text is unchanged.

**Isolated intake rehearsal (2026-12-21):** local inference received only Project 53's opening message (conversation 19, message 406; all 2,787 characters matched) in a fresh Orchard home. The proposed objective omitted explicit migration, HTTP, root-build and execution-evidence obligations and named Gradle where the request allowed a supported JVM build tool. Intake offered admission or refinement without surfacing these gaps. Stopped before admission; no delivery or knowledge acquisition demonstrated. The normal workspace was restored with run 36 still evidence-blocked. Check source-to-objective coverage before relying on the proposal to drive Attention; do not coach the benchmark or reuse rehearsal state.

**1.1 first intake connection:** [description-only intake](docs/developer/api-reference.md) now derives a bounded proposal assignment from tentative source passages before inference. The same Attention graph checks literal carry-forward against the proposed outcome and constraints after inference and on refinement. Open passages prompt explicit review, not automatic admission or a semantic rejection. Offline replay of the saved proposal returned `INVESTIGATE` for 28 of 28 passages. This is not 28 proven omissions or a new live inference run. Next: distinguish paraphrases, superseded instructions and real gaps, trace obligations into planning and derive knowledge questions before relying on a summary. No autonomous planning or live acceptance demonstrated.

**1.1 planning connection:** Attention checks source coverage before questioning proposal fields without literal support. After admission, setup reconstructs the original and successful revision sources and forwards unresolved questions to Genesis and first-slice planning, not into admitted product intent. File planning also asks which acceptance checks cover unmatched admitted intent passages. These assignments are questions, not proof, new scope or a verification receipt. Next: validate the proposed relationships against independent evidence and rehearse the connected path locally before claiming autonomous planning.

**1.1 isolated rerun (2026-12-21):** one local `PROJECT_INTAKE` submission matched all 2,787 characters of message 406. The model returned `CLARIFY` with `question` instead of `response`. Strict decoding rejected it as `MODEL_UNAVAILABLE`; pilot status was `BLOCKED` with no objective, command or authorized action. No hints, retries or admissions. The normal workspace was restored. Resolve clarification response handling and distinguish invalid output from provider unavailability before evaluating downstream planning live.

**1.1 correction (current):** explicit project intake now preserves the recorded request without inference. [Reasoning](cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/Reasoning.kt) evaluates the registered creation procedure and exact admission before recommending a metadata proposal. Creation and verification remain separate dependencies. Refinement questions survive replay; invalid output is not provider unavailability. Controlled in-memory replay of the failed rehearsal's 2,787-character input preserved the exact outcome, indexed 28 passages for later checks and stopped at admission with no inference, commands or workspace entities. These are not 28 understood requirements. **Next:** demonstrate semantic decomposition, relevant Knowledge retrieval and independent evidence for proposed checks. The intake dependency plan is not a delivery plan. No new live acceptance or Phase 1.3 authorization.

**1.1.1 — Intent and obligation formation (in progress).** Greenfield Attention begins with the user's requirements, not repository files. The [intake pilot](docs/developer/api-reference.md) recommends a separate, revision-bound analysis of the request and successful clarifications before admission. [Reasoning](cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/Reasoning.kt) distinguishes an available interpretation from a verified obligation. [Clause validation](backend/src/main/kotlin/com/orchard/backend/conversation/RequirementAnalysis.kt) rejects missing, rearranged, altered or invented wording. Candidates and uncertainty questions remain reviewable; they cannot change scope or authorize work. Controlled tests exercise a mixed request, failure, restart and revision invalidation. **Not accepted:** independently check semantic labels, missing decisions, contradictions and compound requirements on unfamiliar live inputs. Exact quotations alone do not demonstrate comprehension.

**1.1.1 live result (2026-12-21): failed.** An isolated, requirements-only museum loan request had an independent key fixed before inference: 10 passages, 11 clauses, 10 roles and 3 uncertainty questions. Orchard preserved the request, identified 10 passages and recommended analysis. One local attempt returned `INVALID_MODEL_OUTPUT` before clause validation. Zero usable obligations or questions; semantic accuracy is unmeasured. The failure record retained neither the specific decoding cause nor model provenance. No retry, coaching, admission or project creation. Next: preserve safe failure-stage and contract diagnostics with provenance, then verify the actual provider-to-decoder contract before another independent evaluation.

**1.1.1b observability (2026-12-22): live diagnosis demonstrated, semantic formation still blocked.** 32 focused tests passed, including file-backed rejection replay. In a fresh isolated home with the identical input, prompt rules and frozen evaluation key, local Ollama `gpt-oss:120b` returned JSON missing the required `role` on the sixth output clause (`RequirementAnalysis/v1 MISSING_FIELD at clauses[5].role`). Ledger and projection retained the diagnosis and generation provenance (421 input / 240 output tokens, 6,426 ms). This identifies the new rejection, not the earlier lost response. All 10 passages preserved; no accepted obligations, retry, coaching, admission or commands. Semantic accuracy remains unmeasured. Next (1.1.1c): constrain generation with the provider-supported requirement schema while keeping independent strict validation. Then evaluate recovery, semantic quality and generalization before 1.1.2.

**1.1.1c format enforcement (2026-12-22): controlled only.** Requirement analysis now sends the serializer-derived schema through structured generation without plain retries. 72 focused tests passed, including inspection of the Ollama request with simulated transport, independent rejection of a missing role and refusal to dispatch via a JSON-only adapter. No change to the benchmark, prompt or admission rules. Next: restart with the new build and repeat the isolated museum evaluation against the frozen key. Live schema compliance and semantic accuracy remain unproven.

**1.1.1c live repeat (2026-12-22): decoded, then rejected.** Same original input, prompt hash and local `gpt-oss:120b`, fresh home, one attempt (421 input / 337 output tokens, 8,021 ms). Strict decoding passed. `Invalid uncertainty question in requirement 4` refers to the visitor-name prohibition. The diagnostic does not distinguish a missing/blank required question from a question supplied for a role that forbids one. No accepted obligations; semantic accuracy remains unmeasured. No coaching, retry, admission or commands. Next: distinguish those validation branches safely and enforce the role/question relationship without weakening independent checks.

**1.1.1c conditional contract (2026-12-23): controlled implementation, live acceptance still blocked.** `RequirementAnalysis/v2` uses disjoint schema branches for roles that require a nonempty question and roles that permit only an absent or null question; independent validation rejects blank questions and distinguishes missing from unexpected questions. 74 focused authority, provider and intake tests passed. One uncoached local museum attempt in a fresh home used the original input and prompt hash (421 input / 359 output tokens, 8,396 ms). Decoding passed and validation advanced beyond the previous requirement-4 failure, but rejected incomplete coverage of requirement 7 (the barcode assumption). The receipt does not establish whether wording was partly or entirely missing. No candidate obligations, retry, admission or commands; semantic accuracy remains unmeasured. Phase 1.1.1c is not accepted. Investigate complete coverage and improve diagnosis before another authorized evaluation.

**1.1.1c traced repeat (2026-12-23): generation error identified, still not accepted.** An opt-in private local trace captured the actual provider request, schema and reconciled public output without collecting raw provider response streams. 79 focused tests passed. In one fresh, uncoached museum attempt, the wire request contained all ten original passages and the two-branch schema. The output covered passages 0–6, then returned two out-of-order passage-1 clauses, an altered passage-8 quote with a blank question, and no passage-7 or passage-9 clause. It did not split the original compound passage in place. The response hash matches the prior v2 live attempt. Orchard rejected it at passage 7, preserving the original objective and authorizing no commands. No retry or admission. Output format alone did not secure complete, correctly attributed semantic obligations; the independent acceptance remains open. Next: determine an evidence-driven correction to bounded assignment or generation, without hardcoding the benchmark, and independently validate the result.

**1.1.1 baseline connection (2026-12-23): applicability questions only.** Intake Attention now evaluates the existing five enabled built-in practices as unresolved questions against the current objective and a content-hashed catalog reference; it does not assert a practice applies, link it to specific passages, or adopt policy. 83 focused tests passed. In a fresh isolated live intake Orchard preserved all ten museum passages, projected all five questions as `INVESTIGATE` with no evidence, and created no commands or model activity. The unchanged failing classification call was not repeated. The built-in catalog is not a comprehensive general engineering concept base, and its content hash is not a historical project-standard revision. Semantic requirement-to-concept mapping, applicability decisions, effective scoped policy integration and maintained external source updates remain open; see milestone 10.4 for planned source synchronization. This does not complete 1.1.1.

**1.1.1 semantic candidates (2026-12-23): controlled implementation, live acceptance failed.** `RequirementAnalysis/v3` can retain model-proposed engineering concepts against exact user clauses and suggest links to existing built-in practices. The receipt pins the source objective, catalog and each referenced practice; changed or removed practices become stale while unrelated links and candidate source interpretations survive. Practice applicability remains `INVESTIGATE`, not verified policy. When candidates exist, the subsequent setup planning assignment asks what would support or refute them; they cannot change scope or grant authority. 59 focused Attention, ledger, intake, pilot and planning tests passed, including historic serialization, restart, invalid references and selective staleness.

One isolated, uncoached local museum evaluation against the unchanged frozen key used `gpt-oss:120b` (742 input / 280 output tokens). Its decoded output contained four clauses for ten passages, with fabricated garbled wording in passages 2 and 3. Orchard rejected it at passage 2; no candidate clauses, concepts, commands, admission or retry resulted. The trace is private local evidence, not semantic acceptance. Combining classification and concept mapping in one broad assignment has not solved bounded inference; the built-in catalog is not a comprehensive engineering-concept baseline. **Next:** derive smaller source-scoped assignments and explicit cost/retry limits from Attention, preserve attribution and partial progress safely, and independently evaluate semantic completeness and applicability without supplying the answer. Do not advance to 1.1.2 or Phase 1.3 on controlled tests alone.

**1.1.1 single-passage probe (2026-12-23): failed.** In a separate isolated home, one uncoached `gpt-oss:120b` call analyzed only the original sentence “Record each loan; show overdue loans first.” (624 input / 148 output tokens). The decoded response gave one `AMBIGUITY` clause whose quote substituted a regex-like fragment for the original wording, a garbled question and no concepts. Orchard rejected it; no clauses, commands, admission or retry resulted. This is a standalone one-passage intake, not an implemented incremental multi-passage workflow. One smaller input alone did not resolve this failure. Inspect the provider request, schema and generation path before attributing the cause or attempting another changed evaluation.

**1.1.1 request-path inspection (2026-12-23): hypothesis, not a root cause.** The trace confirms the exact passage and v3 schema reached Ollama with `raw=true`, `think=false`, temperature 0 and seed 42. The bad output conforms to the sent schema's structural constraints: its `quote` is simply a string, and source matching is independently enforced after generation. The request's Harmony prefix ends at `<|start|>assistant`; the existing Genesis and build contracts instead opt into explicit final-channel framing. That difference is a testable provider/contract hypothesis, not proof it caused the failure: the v2 trace also used the incomplete header, and the v2/v3 prompts and schemas differ. Raw response frames were deliberately not retained, so this trace cannot independently attribute corruption to generation versus stream reconciliation or establish the terminal stop reason. No new model call or retry was performed. Compare narrowly controlled framing and schema variants under explicit authority, then assess complete source attribution and semantics; do not treat schema validity as comprehension.

**1.1.1 final-channel comparison (2026-12-23): source attribution improved in one case; semantics remain open.** One explicitly authorized isolated `gpt-oss:120b` call repeated the single-passage probe with the assistant final-channel header. The private traces confirm identical logical prompt, schema, model name and other wire request fields; the sole wire difference was the appended channel header. The response (627 input / 128 output tokens) quoted the whole passage exactly and proposed two concepts; Orchard recorded one candidate clause and no command. The first proposed concept, audit logging, is not established by a request to record loans; the second identifies overdue-first ordering. Both actions remained in one clause and were not separately tracked. This is one controlled comparison, not proof of cause, general reliability or semantic acceptance. The experimental setting was restored afterward. Evaluate framing across independent inputs and determine how to separate action tracking, concept applicability and verification before changing provider defaults.

**1.1.1 full-request final-channel comparison (2026-12-23): structurally accepted, semantic gate still open.** One explicitly authorized isolated `gpt-oss:120b` call repeated the original ten-passage museum request. Trace comparison confirms the same logical prompt, schema, model name and other wire request fields as the earlier v3 failure; only the final-channel header was appended. The result (745 input / 850 output tokens) reproduced all ten passages exactly, identified the three stated uncertainties and proposed ten concepts; Orchard recorded ten candidate clauses and no commands. Both behaviors in passage 1 remained in one clause. As the user clarified, missing the frozen key's eleven-clause count does not itself establish a semantic failure: the issue is whether both actions and their qualifiers can be separately tracked and verified. That was not demonstrated. The barcode question shifts from validating the stated assumption toward enforcement; candidate practice links remain unverified. These two framing comparisons are encouraging but do not establish general model reliability or semantic correctness. The experimental flag was restored afterward; independent inputs and action-level evidence remain required.

**1.1.1 requirement framing default (2026-12-23):** Requirement analysis now selects the existing explicit final-channel formatter for GPT-OSS's default Harmony binding. Explicit input formats and other model workflows remain unchanged. 31 focused conversation and provider tests passed, including the actual schema request and explicit-format override. The controlled comparisons above support this targeted default; they do not establish independent semantic acceptance.

**1.1.1 action relationships (2026-12-23): controlled implementation.** `RequirementAnalysis/v4` retains separate candidate actions within an unchanged source clause, exact qualifier quotes with proposed relationships, and question-to-action references across passages. Attention exposes these as unresolved, non-mandatory candidate dependencies; planning receives them as untrusted data and asks about separate evidence. 62 focused tests passed for receipt and source attribution, invalid references, revision invalidation, historical replay, pilot and planning. Empty lists do not establish semantic completeness, candidate links do not answer questions, and independent action verification is not implemented. Live model discovery and the Phase 1.1.1 acceptance gate remain open.

**1.1.1 action relationships live probe (2026-12-23): rejected; semantic gate open.** One local `gpt-oss:120b` call analyzed the same ten passages without an admitted objective or project. The initial validator rejected a prohibition whose exact qualifier preceded its action rather than falling inside the action span. That was an implementation constraint, not evidence that the source wording was wrong; validation now permits qualifiers elsewhere in the same clause. The generated uncertainty links also pointed to actions in the uncertainty passages themselves rather than demonstrating the relevant cross-passage link. No candidate analysis or command was recorded, and there was no retry. Controlled tests after the correction do not establish live discovery, correct links or independent semantic acceptance.

**1.2 next:** demonstrate selective re-verification after a real dependency change under fresh authority, not just invalidation or restoring the old conditions. Keep the same slice. The policy still declares runtime tools, the fixture supplies the behavioral oracle and edit, and the worker receipt is not a reusable cross-run Knowledge procedure. Independent behavioral adequacy and end-to-end acceptance remain open.

**Exit gate:** demonstrate the complete loop on one unfamiliar technology without a supplied solution or benchmark-specific rules. Derive the gap, discover a candidate, independently verify what it proves under explicit authority, retain the procedure with source, method and environment conditions, then reuse applicable evidence after restart without redundant discovery. Change one relevant input and show stale knowledge is excluded while unrelated evidence and history survive. Confirm this evidence before starting 1.3. Controlled checks do not close live gates.

#### Frozen delivery sequence (2026-12-15)

Scope is fixed to [ADR 057 acceptance evidence](docs/adrs/057-evidence-driven-replanning-and-research.md#acceptance-evidence). The slices below order the work; passing a fixture does not close a live criterion.

**Priority 1, Sequence 1 remains open.** [Attention must derive the question and model assignment](docs/adrs/057-evidence-driven-replanning-and-research.md#governing-invariant-attention-drives-decisions-and-model-scope) from the admitted outcome, pinned context and applicable evidence. Controlled tests cover verification procedures, scoped source relationships, pre-inference stops, plan replay and selective reopening. Steps 1.8–1.13 now project criterion, protection and simplicity hypotheses into analysis and coding, infer potential impact through shared requirements without source links, and reject surplus package authority. Independent semantic verification, deeper environmental reasoning and integrated unfamiliar-context acceptance remain open.

**Standing acceptance gate, starting in Priority 1:** [Security and simplicity](docs/adrs/057-evidence-driven-replanning-and-research.md#security-and-simplicity-are-default-attention-obligations) apply to Orchard itself and every project through maintenance. Demonstrate that Attention derives protections without a published advisory, coding and review account for OS and runtime assumptions, and unnecessary authority is rejected. Independently replay a permissions-only change and an advisory-only update after delivery; only affected decisions should reopen. This gate remains open.

**Step 1.14 (partial):** controlled local worker tests distinguish host, active filesystem permissions and unverified runtime. Permission-only changes propagate to dependent edits and stop stale inference. Candidate review carries unresolved runtime obligations. Controlled evidence tests bind allow, deny and failure observations to a revision, artifact, instance, policy and relevant environment. No deployed observer or continuous reevaluation yet.

**Step 1.15 (partial):** analysis and planned coding assignments separate open hypotheses from runtime constraints. Pinned Git evidence retires the read-only preservation question and the worker rechecks the candidate. Company audit distinguishes trusted criterion check results from questions about check adequacy. Automated candidate review rechecks pending authority after resource admission. General behavioral proof and retirement of arbitrary resolved hypotheses remain open.

**Shared resolution:** outcome, verification-method and runtime controls use the same hypothesis matcher. Controlled unfamiliar-context tests demonstrate selective reopening, retained consumer evidence and policy reload. Independent discovery, execution and retention of a previously unknown procedure remain unproven prerequisites for live validation.

| Slice | Scope | Evidence gate |
| --- | --- | --- |
| 1. Close the feedback loop (in progress) | [Attention dependency graph](docs/adrs/057-evidence-driven-replanning-and-research.md#propose-and-challenge-the-dependency-graph), requirement versus choice and bounded planner recovery. [Target-scoped evidence selection](docs/adrs/057-evidence-driven-replanning-and-research.md#define-the-capability-contract-before-the-first-adapter) separates build tool, language and runtime, with mixed-language and non-JVM fixtures. Controlled workers cover paired checks, immediate transitions, pilot review and stale retry rejection. With scripted proposals, isolated successors pass Gradle/JUnit after API correction and single- or multi-file simplification. Revised Java sources compile without the challenged provider jars. | Generalize discovery and verification execution beyond the Gradle Java adapter. Demonstrate live collection and linking of real outcome controls. Replay local, research and verified discovery evidence. Suspend affected dependents, preserve unrelated Attention and checks, reject stale dispatch, and reconcile historical gaps without rewriting history or renewing authority. |
| 2. Procedural knowledge and research | Gradle/JDK API and release checks, local memory and retrieval coverage, policy-bound external research. | Real toolchain probes, changed inputs, obsolete sources and denied research. |
| 3. Attention and authority | Scoped objectives, stale instruction removal, successor admission and cumulative budgets across roles and modes. | Trace the actual worker input and prove stale work cannot dispatch or weaken acceptance. |
| 4. Diagnostics and measurement | Decision summaries, scorecards, trace levels, intervention attribution, deterministic/LLM/human decision shares, avoided inference, time and token costs. | Matched runs and pilot sessions with explicit denominators; unknown attribution is not zero. |
| 5. Deployment-aware delivery | Audience, trust boundaries, defensive tests, local Podman and operational handoff. | Compare local and shared intent, verify allow/deny/failure paths and require separate release authority. |
| 6. Live acceptance | Project 53 successor from run 36 and independent fresh-plan prevention. | All 15 ADR criteria, including same-revision checks and artifact-linked runtime evidence. |

Collect live evidence per slice where authorized. Label read-only replay, controlled fixtures and live delivery separately. Do not spend a Project 53 coding retry as a substitute for missing prerequisites.

**[Live acceptance gates](docs/adrs/057-evidence-driven-replanning-and-research.md#live-acceptance-gates)** — attach persisted run and evidence references here before checking either box.

- [ ] **Project 53 recovery:** run 36, failed evidence 414 and 416. Proposal 30 came from the earlier specialized approach. Successor delivery and same-revision application checks remain unverified.
- [ ] **Project 53 security acceptance:** trace the intended deployment, HTTP and database boundaries, build dependencies and runtime privileges to a proportionate threat model. Require positive, denial and failure-path evidence linked to the delivered revision and runtime. Functional success alone does not close this gate.
- [ ] **Independent prevention:** no qualifying run recorded. Demonstrate generic discovery, necessity across all projected criteria, selective invalidation and verified delivery without a supplied solution. Priority 1 remains live-unverified until that decision trace is available.

Deliverables:

1. Define the ecosystem-neutral capability contract before implementing adapters: question, probe proposal, observation, and decision. Keep evidence reuse, planning, Attention, and retry authority in Orchard.
   - Establish product deployment intent in plain language before stack selection. Derive trust boundaries, least-privilege coding rules, defensive tests, and recovery needs from audience, access, and data lifetime.
2. Separate requirements from implementation choices. During Attention compilation, explain whether to reuse local evidence, probe, research, or replan. Compare target releases with actual source coverage, not just retrieval dates or model cutoffs.
3. Have the planner map outcomes, implementation choices, prerequisites, and checks. Challenge consequential dependencies with alternatives and observations that could disprove them before plan admission.
4. Implement Gradle as the reference adapter. Link wrapper, daemon JVM, plugin and DSL capabilities to the selected compiler, Java release, and test and application runtimes. Inspect dependencies, API signatures, and test wiring locally before bounded, opt-in public research.
5. Reevaluate affected claims whenever evidence arrives. Supersede stale assignments and derive the next worker objective, scope, and success check from remaining obligations. Refresh Attention before dispatch without changing the product objective.
6. Admit scoped successor plans, retain cumulative budgets and stop decisions, and expose the same decision through pilot and autonomous operation.
7. Link delivered Attention and the model's concise decision summary to the actual proposal, verification receipts, and Orchard's next decision. Report required approvals separately from human and external-assistant rescues.
8. Extend the ADR 052 pilot surface with a compact, evidence-derived scorecard for planning, Attention, execution, and recovery. Link each signal to selectable decision and diagnostic views so a pilot can investigate without ingesting the full history.

Exit evidence:

- Gradle and a minimal non-JVM fixture pass the same capability contract tests without ecosystem-specific changes to planning, Attention, or retry decisions.
- Changing a product from local-only to shared use refreshes security and operational requirements. Executed tests demonstrate permitted behavior, denial without side effects, and safe failure at applicable boundaries, including model-driven actions.
- A nontechnical user can tell what is built, verified, or deployed, who can access it, and how to start, stop, and recover it. Publishing requires separate authority and evidence from the running target.
- A fresh plan exposes its dependency graph and detects unsupported dependencies and unwired test sources before coding, without relying on a previous failure or repeating applicable research.
- A pinned Gradle probe corrects obsolete usage and distinguishes compiler capabilities from target-release APIs. Changing the toolchain invalidates dependent guidance.
- Replay proves that new evidence redirects work to the right role or check, duplicate observations do not duplicate assignments, stale plans cannot execute, and research cannot widen authority.
- Matched runs show fewer corrective interventions for the same verified outcome. Trace evidence distinguishes missing inputs, contradicted instructions, and failed proposals without relying on private model reasoning.
- Matched pilot sessions demonstrate lower cumulative input cost with compact reads and targeted expansion, without losing authority, blockers, or stop conditions.
- Project 53 demonstrates a live evidence-driven successor from run 36 through build, in-process H2 migration checks, unit and integration tests, and coverage on one final revision. Trace its artifact to a local Podman image and verify the running container and HTTP behavior with Podman and `curl`.

### Milestone 10.3: Identity, Delegation, Quorum, and Signed Decisions

- State: `PLANNED`
- Depends on: `10.1`

Goal: replace caller-asserted actor strings with verifiable local authority for sensitive policy and acceptance decisions.

Deliverables:

- Durable human and service identities with local credential boundaries.
- Named roles, scoped delegation, expiry, and revocation.
- Policy-selectable quorum and segregation-of-duties rules.
- Signed admissions for standards, exceptions, promotions, and organizational policy changes.
- Historical verification that remains valid after role or delegation changes.
- Authentication and authorization on mutation APIs without exposing secrets to model context or persistence.

Exit evidence:

- Forged identity, expired delegation, insufficient quorum, self-approval, replay, and revoked signer tests fail closed.
- Existing local single-user projects have an explicit migration path.

Non-goals:

- General internet identity federation.
- Remote policy synchronization.

### Milestone 10.4: Verified Policy Sources and Deterministic Composition

- State: `PLANNED`
- Depends on: `10.1`, `10.3`

Goal: let organizations and communities publish reusable policy while preserving source identity, freshness, composition, and local inspectability.

Deliverables:

- Allowlisted Git policy sources with pinned revisions, manifests, signatures, and freshness limits.
- An open policy-pack format for standards, assurance packs, inspectors, and acceptance templates.
- Deterministic source synchronization and composition into effective scoped policy.
- Onboarding attestations for mandatory sources.
- Impact analysis when a source revision changes, with migration, re-attestation, remediation, or suspension decisions.
- Source-bound disposable RAG indexes that cannot become policy authority.

Exit evidence:

- Stale, missing, unsigned, conflicting, and unauthorized sources fail closed.
- In-flight work retains its pinned policy while new work adopts an admitted source revision.

Non-goals:

- Treating retrieval output as policy.
- Silent policy updates from arbitrary public repositories.

### Milestone 10.5: Resolution Action Executors and Policy Migration

- State: `PLANNED`
- Depends on: `10.1`, `10.4`

Goal: execute admitted non-delivery resolution decisions through specialized authorities instead of leaving them as durable requests.

Deliverables:

- `RESCAN` decisions schedule one revision-pinned conformance scan idempotently.
- `STANDARD_CLARIFICATION` decisions produce candidate successor standard revisions with impact analysis and explicit admission.
- Exception decisions link to the scoped exception authority from Milestone 10.1.
- Policy changes identify affected campaigns, work definitions, designs, and in-flight runs.
- Migration decisions preserve historical acceptance context and never retroactively authorize completed work.
- Revisioned supersession for previously admitted resolution decisions.

Exit evidence:

- Duplicate scheduling, stale decisions, policy drift, supersession, and restart recovery tests pass.
- No non-delivery resolution action can mutate its target authority directly.

## Product Evolution Arc

### Milestone 11.0: Conversational Product Successor Revisions

- State: `PLANNED`
- Depends on: `10.5`

Goal: let an admitted product evolve through a conversational successor revision with deterministic downstream invalidation.

Deliverables:

- Candidate genesis successor revisions pinned to the current admitted revision.
- Impact analysis across experience, architecture, blueprint, designs, plans, campaigns, and repository state.
- Explicit preserve, supersede, migrate, cancel, or re-attest decisions for affected authority.
- No silent mutation of in-flight work.

### Milestone 11.1: Repository ADR Export and Correlation

- State: `PLANNED`
- Depends on: `11.0`

Goal: export admitted architectural decisions into repository Markdown while retaining Orchard identity and correlation.

Deliverables:

- Deterministic ADR rendering with stable Orchard authority IDs and hashes.
- Safe updates through successor ADRs rather than rewriting historical decisions.
- Bidirectional correlation among repository ADRs, designs, implementation evidence, and conformance findings.

### Milestone 11.2: Portfolio and Roadmap Governance

- State: `CANDIDATE`
- Depends on: `11.0`

Goal: evolve this repository roadmap from retrieval context into admitted portfolio authority with priorities, capacity, dependencies, and outcome review.

Candidate scope:

- Parse a versioned roadmap schema into candidate portfolio records.
- Require explicit admission before roadmap items create product or delivery work.
- Record milestone forecasts versus actual evidence without treating estimates as guarantees.
- Update roadmap status from promoted evidence rather than model assertion.

## Repository Intelligence Arc

### Milestone 12.0: Symbol-Aware Repository Evidence Graph

- State: `IN_PROGRESS`
- Depends on: `11.1`

Goal: replace bounded lexical file selection as the primary navigation mechanism with source-aware, revision-pinned evidence relationships.

Deliverables:

- Complete content-addressed import of every Git-tracked artifact with explicit coverage and a durable project graph projection. **Implemented foundation.**
- Correlation of repository modules, declarations, imports, tests, ADR path references, build dependencies, and current Orchard project/work/design/workflow/evidence authority. **Implemented deterministic foundation.**
- Typed diagnoses for partial, conflicting, and missing repository evidence, with revision-pinned governed remediation prompts for architecture, decisions, tests and test methodology, and delivery evidence. **Implemented baseline workflow.**
- Immutable repository intelligence manifests keyed by repository, commit, extractor version, and policy version, with compatibility checks against current Orchard authority. **Implemented by ADR 054.**
- Durable manifest lifecycle and trace projections covering extraction, ensure/reuse, graph query, and bounded context compilation. **Implemented by ADR 054.**
- Graph-local repository-analysis context compiled from exact accepted scope anchors and pinned source bytes; missing anchors fail closed rather than widening to selector-wide model context. **Implemented by ADR 054.**
- Pilot-visible deterministic manifest ensure and run-scoped analysis retry actions, so an operator can build required intelligence and diagnose admission without guessing from broad logs. **Implemented by ADRs 052, 053, and 054.**
- Language-server or parser-backed symbols, definitions, references, modules, tests, and configuration relationships.
- Content-addressed evidence nodes tied to exact repository revisions.
- Deterministic fallback for unsupported languages.
- Retrieval explanations showing why every file or symbol entered model context.

Implementation evidence recorded on 2026-09-24:

- The self-hosting Inbox delivery run exposed a context-budget failure caused by broad selector-derived repository context. The resulting commit-pinned manifest (`READY` only), graph-local query, provenance, lifecycle, and trace mechanisms are committed and tested.
- A live piloted run confirmed that Orchard builds or reuses intelligence for the exact reserved commit before model admission. When the work definition lacks exact path anchors, it returns an inspectable deterministic `CONTEXT_UNAVAILABLE` result without dispatching model inference or admitting irrelevant files.
- This advances Milestone 12.0 but does not complete it: the current extractor remains conservative and file-oriented for supported constructs; parser/language-server-backed symbols, complete source relationships, and the remaining retrieval work are still open.

### Milestone 12.1: Source-Bound Semantic Retrieval

- State: `PLANNED`
- Depends on: `12.0`

Goal: add semantic recall without allowing embeddings or generated summaries to replace source authority.

Deliverables:

- Disposable vector indexes keyed by repository revision and source content hash.
- Hybrid lexical, symbol, and semantic ranking.
- Citation verification against original tracked files before model use or admission.
- Index invalidation and rebuild after repository or policy revision changes.

### Milestone 12.2: Evidence-Derived Organizational Learning

- State: `CANDIDATE`
- Depends on: `12.1`, `10.4`

Goal: derive reusable practices from accepted outcomes while keeping learned guidance separate from policy until admitted.

Candidate scope:

- Distill recurring accepted patterns, failures, and review corrections into candidate practices.
- Compare [ADR 057 scorecards and Attention traces](docs/adrs/057-evidence-driven-replanning-and-research.md#preserve-the-basis-for-later-diagnosis) across comparable attempts. Explain what worked or failed using the evidence available at each decision, separate later findings from original inputs, and flag unproven causes.
- Track provenance from every candidate lesson to completed episodes and evidence.
- Require explicit standards or policy-pack admission before learned guidance becomes enforceable.

### Milestone 12.3: Live Correlated Product Map and Conversational Knowledge

- State: `PLANNED`
- Depends on: `11.1`, `12.1`

Goal: generate live architecture, UML, workflow, documentation, ADR, ticket, and evidence projections over one revision-bound correlation model, and let the user converse from any projected object.

Deliverables:

- A shared artifact and derivation graph spanning intent, design authority, work, code, configuration, techniques, tests, reports, and runtime evidence.
- Jira-like work, architecture, component, sequence, workflow, ADR-impact, and intent-to-evidence views generated as queries over shared authority rather than independent documents.
- Stable links from every projected node and relationship to repository evidence, authority revisions, tickets, reports, and canonical conversation threads.
- User-created report scopes from selected map paths with subscriptions that emit meaningful revision-bound deltas into the project inbox.
- Conversational successor proposals for documentation and ADRs with explicit impact analysis and admission before authority changes.
- Deterministic invalidation of affected projections and evidence after an admitted intent, ADR, design, code, test, or repository revision changes.

Exit evidence:

- One admitted ADR revision identifies affected design, tickets, code, tests, reports, and map relationships without rewriting prior history.
- One report subscription follows a selected end-to-end capability path and emits only relevant changes when its evidence or integration state changes.
- Board, inbox, document, architecture, and evidence projections resolve to the same underlying authority IDs and repository revisions after restart.

### Milestone 12.4: Generalized Correlation Repair and Self-Healing

- State: `CANDIDATE`
- Depends on: `9.9`, `12.3`

Goal: detect and repair missing, stale, contradictory, or disconnected derivation relationships across the product while preserving human intent and admission boundaries.

Candidate scope:

- Classify missing artifacts, missing derivations, inadequate coverage, contradictions, disconnected implementations, stale evidence, and unproven reports.
- Find the earliest invalid point in a derivation chain, invalidate dependent projections, and select the narrowest governed repair technique.
- Re-run downstream implementation, verification, audit, reporting, and map compilation after repair.
- Escalate only when a repair would change human intent, policy, architecture authority, or another explicitly protected decision.
- Publish repair progress and evidence through the affected ticket threads and report subscriptions.

## Operational Scale Arc

### Milestone 13.0: Storage Lifecycle and Workspace Capacity

- State: `PLANNED`
- Depends on: `11.0`

Goal: remove the current 32-entity product limit without weakening replay, inspectability, or recovery.

Deliverables:

- Governed archival and retention for worktrees, branches, evidence, model executions, and completed workspace entities.
- Capacity-safe pagination or partitioning of active workspace authority.
- Rehydration and audit access to archived records.
- Storage budgets and deterministic cleanup policy.

### Milestone 13.1: Cost, Latency, and Resource Accountability

- State: `PLANNED`
- Depends on: `13.0`

Goal: make campaign and company resource consumption first-class evidence for planning and governance.

Deliverables:

- Per-model, per-role, per-campaign token, latency, memory, and optional monetary accounting.
- User-delegated budgets and fail-closed admission when exhausted.
- Outcome-linked efficiency metrics that do not reward bypassing quality gates.

### Milestone 13.2: Self-Hosted Organizational Control Plane and Remote Runners

- State: `CANDIDATE`
- Depends on: `10.2`, `10.3`, `13.0`, `13.1`

Goal: let an organization host Orchard on its own servers as the shared engineering control plane through which authenticated teams pilot projects, objectives, models, policy, evidence, audit, acceptance, and promotion without surrendering repository or model custody.

Candidate scope:

- A self-hosted organization deployment with durable conversation, objective, policy, admission, evidence-correlation, audit, and acceptance authority shared across teams and repositories.
- Organization, team, project, and repository tenancy derived from Milestone 10.3 identities, roles, scoped delegation, quorum, revocation, and signed decisions.
- Authenticated web, desktop, API, and automation clients with optimistic concurrency, leases, conflict projection, monotonic event cursors, and complete actor attribution.
- Organization-managed runners that connect outbound to the control plane, advertise repository, toolchain, model, and resource capabilities, and execute leased work near private source and local inference.
- Signed runner evidence, heartbeats, cancellation, bounded retry, reconnect adoption, and duplicate-safe completion when either runner or control plane restarts.
- Explicit per-project custody policy selecting local runner, organization-hosted runner, or admitted managed execution for repository access, model inference, artifacts, and optional remote Git publication.
- Short-lived repository and service credentials resolved only at the execution boundary; secret values never enter conversation context, model prompts, authority records, or hosted logs.
- Tenant-isolated transactional authority storage and immutable artifact retention that preserve Orchard's append-only semantics while supporting backup, disaster recovery, audit, and governed lifecycle policy.
- Complete export of conversations, authority records, policy, evidence manifests, and cryptographic verification material so an organization can migrate or return to standalone operation without losing history.
- Deployment and upgrade procedures for one organization to operate Orchard on its own infrastructure without requiring an Orchard-operated cloud service.

Exit evidence:

- Two authenticated users from separate teams can conduct independent objectives concurrently while unauthorized cross-team reads, admissions, mutations, and evidence access fail closed.
- An organization-managed runner completes one repository workflow through analysis, coding, verification, independent audit, acceptance, and promotion without exposing source or secret values to the control plane.
- Runner disconnect, duplicate delivery, lease expiry, control-plane restart, and stale completion recover without duplicate repository mutation or authority records.
- Organization policy and quorum requirements are enforced identically through web, desktop, API, and automation clients.
- A complete authority export can be verified and restored into a clean self-hosted deployment with chronology, signatures, correlations, and terminal project state intact.

Non-goals:

- Requiring a public Orchard SaaS or Orchard-operated infrastructure.
- General internet identity federation beyond explicitly admitted organization providers.
- Silent remote Git publication, unrestricted inbound access to runner networks, or transfer of private source into model context without explicit custody policy.
- Distributed agent swarms whose coordination is not justified by admitted objectives and resource accountability.

## Deferred Directions

These directions are intentionally not scheduled:

- Automatic remote Git push: deferred until identity, review, and remote publication authority exist.
- Autonomous legal or regulatory compliance claims: Orchard may enforce technical controls but cannot manufacture legal authority.
- Silent model self-training from private repositories: deferred until provenance, consent, evaluation, rollback, and model-governance boundaries are designed.
- Unbounded autonomous retries: rejected in favor of evidence-backed resolution and explicit resource policy.
- Distributed agent swarms: deferred until repository understanding, authority composition, and operational accountability justify the coordination cost.

## Completed Baseline

See the [milestone history](docs/milestone-history.md) for detailed delivery notes. The current architectural line is:

| Milestone | Outcome | State |
| --- | --- | --- |
| 9.4 | Guided Product Genesis | `COMPLETE` |
| 9.5 | Local Autonomous Company | `COMPLETE` |
| 9.6 | Repository Analysis and Execution-Plan Compilation | `COMPLETE` |
| 9.7 | Provider-Neutral Model Runtime | `COMPLETE` |
| 9.8 | Engineering Standards and Conformance Compiler | `COMPLETE` |
| 9.9 | Closed-Loop Conformance Remediation | `COMPLETE` |
| 10.0 | Campaign Resolution and Successor Governance | `COMPLETE` |
| 10.1 | Scoped Standards Overlays and Exception Authority | `COMPLETE` |

Earlier milestones established the workspace, deterministic workflows, durable evidence, work definitions, staged circuits, requirement authority, contract-compiled gates, governed coding, toolchain policy, and product/company foundations required by this line.

## Roadmap Update Protocol

Update this file in the same change that alters roadmap intent.

1. Keep exactly one milestone in state `NEXT`.
2. Update `Version`, `Updated`, `Delivered baseline`, and `Next milestone` when the delivered baseline changes.
3. Mark a milestone `COMPLETE` only after implementation, focused tests, full build, documentation, and commit are complete.
4. Add or update an ADR when sequencing introduces a new authority boundary or changes an accepted architectural decision.
5. Move displaced work to `DEFERRED` or `SUPERSEDED`; do not delete it and erase the decision trail.
6. Keep milestone IDs stable. If scope changes materially, explain the change in the roadmap log.
7. Keep README project status concise and link here for future direction.
8. Treat Git history as the immutable record of prior roadmap versions; the log below summarizes meaningful planning changes.

## Roadmap Log

| Date | Version | Change |
| --- | --- | --- |
| 2026-12-21 | 12 | Recorded the MVP execution phases, Phase 1.2 controlled evidence and requirements-only Project 53 restart. Existing live gates remain open. |
| 2026-12-19 | 11 | Pinned the local self-hosting MVP, eight ownership domains and consolidation rules. No change to milestone order, acceptance gates or execution authority. |
| 2026-12-15 | 10 | Accepted ADR 057 and started Milestone 10.2.6 for evidence-driven replanning and research. The delivered baseline and sole `NEXT` milestone are unchanged. |
| 2026-09-25 | 9 | Recorded the delivered commit-pinned repository intelligence manifest, lifecycle/tracing, graph-local context compilation, and pilot admission controls under Milestone 12.0. Preserved 10.2.2 as the sole `NEXT` milestone and left 12.0 `IN_PROGRESS` pending parser-backed symbols and remaining retrieval capabilities. |
| 2026-07-21 | 5 | Reprioritized Milestone 10.2 around repository-first onboarding, an inbox-style report and ticket interface, and the Jira-like project overview; sequenced live visual correlation, conversational ADRs and documentation, and generalized self-healing as later product multipliers. |
| 2026-07-19 | 4 | Expanded Milestone 13.2 from remote Architect access into a self-hosted organizational control plane with authenticated multi-client use, organization-managed runners, source custody, recovery, and authority export. |
| 2026-07-18 | 3 | Prioritized a durable multi-objective conversational conductor as Milestone 10.2 and moved identity and later policy work behind the workflow-replacement proof. |
| 2026-07-18 | 2 | Completed scoped standards overlays and exception authority; selected identity, delegation, quorum, and signed decisions as Milestone 10.2. |
| 2026-07-18 | 1 | Established the canonical roadmap after Milestone 10.0; selected scoped standards overlays and exception authority as Milestone 10.1. |
