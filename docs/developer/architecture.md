# Architecture

This page describes the current implementation. Compare it with the [target architecture](target-architecture.md) for the MVP.

## Runtime Shape

Orchard is a local desktop application with one backend process and one Compose Desktop process.

```mermaid
flowchart LR
    UI[Compose Desktop] -->|typed HTTP| W[Workspace API :8085]
    W --> S[Governed services]
    S --> P[File authorities under ~/.orchard]
    S --> G[Bound Git repositories and worktrees]
    S --> M[Ollama or OpenAI-compatible providers]
```

`OrchardApplication.kt` is the backend composition root. It initializes paths, constructs file-backed stores, composes services, launches periodic workers, and starts one loopback-only Ktor Netty server.

## Module Boundaries

### MVP inventory

The [MVP and consolidation rules](../../ROADMAP.md#mvp-architecture-and-consolidation-rules) define the target. This table maps current code, not acceptance status. [Gradle settings](../../settings.gradle.kts) group modules by directory while retaining flat task names. Domain directories do not add Gradle projects or running services.

| Domain | Existing modules | Boundary and remaining backend work |
| --- | --- | --- |
| [Workbench](../../workbench/) | `:frontend` | Desktop UI and typed HTTP client. No backend or library dependencies. |
| [Workspace](../../workspace/) | `:command-contracts`, `:local-repositories`, `:project-state` | Document identifiers, intent, correlation references, bindings, worktrees, the workspace journal, archives, project genesis and design records. The backend coordinates onboarding, snapshots and admission. |
| [Engineering](../../engineering/) | `:toolchain-policy`, `:jvm-test-evidence` | Verification command shapes and observed test reports. Backend [Engineering](../../backend/src/main/kotlin/com/orchard/backend/engineering/) owns repository inspection, source excerpts and shared worktree checks. Backend `agent` and `analysis` still coordinate editing, verification and planning. |
| [Cognition](../../cognition/) | `:attention-core` | Deterministic graph, hypotheses, runtime and capability checks. [Reasoning](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/Reasoning.kt) selects corrective objectives and bounded model assignments from supplied facts. Backend `attention` still adapts plans, collects outcome and environment facts and prepares model context. |
| [Knowledge](../../knowledge/) | `:repository-evidence`, `:model-evidence` | Baseline findings, objective assessments, retrieval-only candidate outcomes, [promotion recheck references](../../knowledge/repository-evidence/src/jvmMain/kotlin/com/orchard/backend/knowledge/VerificationHistory.kt), model observations, context quality, traces and benchmarks. Evidence collection still runs in backend services. |
| [Autopilot](../../autopilot/) | `:conversation-authority`, `:delivery-planning`, `:coding-agent`, `:execution-history`, `:project-reports` | Conversations, work definitions, workflow steps, circuit proposals, staged and greenfield plans, bounded coding requests and candidates, correction dispatch, worker attempts, stop records and reports. Backend services run probes, validate live state and execute work. |
| [Governance](../../governance/) | `:company-authority`, `:standards-authority`, `:machine-resources` | Staffing, candidate reviews, dispositions and correction records, audit, acceptance, standards policy and exceptions, remediation and resource admission. Backend services assemble candidates, run automated reviews and coordinate promotion. |
| [Infrastructure](../../infrastructure/) | `:ledger-io`, `:model-policy`, `:model-provider` | JSONL recovery, checksums, provider settings, profiles, token accounting, routing and provider clients. The backend prepares domain output schemas and validates candidates. |

`:backend` is the application assembly root, not another domain. It depends on all 19 libraries. No library imports the backend. For example, model evidence uses policy, resources and Attention contracts; those libraries do not consume model history. Packages may span modules to preserve serialized identities. Ownership follows the module, not the historical package name.

The Attention library retains `com.orchard.backend.attention`. It evaluates supplied claims and evidence without reading repositories, calling models or granting execution authority. The backend checks admitted operation orders and supplies their dependencies. Conversation code projects the objective into an authority reference and constraints before compiling build context.

Knowledge supplies [engineering foundations and source-triggered verification questions](../../knowledge/repository-evidence/src/jvmMain/kotlin/com/orchard/backend/knowledge/EngineeringFoundations.kt) for intake. These general concerns and review questions are separate from Governance's built-in practices and registered conversation methods. A source-triggered question is not proof of verification or authority.

`:conversation-authority` uses the same literal quote matcher as `:attention-core` so intake validation, ledger replay and candidate projection agree on quote identity. The backend intake adapter supplies exact source text and a token registry for inclusive span selection. It resolves response-local declaration IDs to exact passage/quote pairs in the existing receipt. No provider-local IDs or offsets become persisted authority. Backend intake and ledger replay share selection of the current analysis and requirement-bearing messages for typed question reviews. Cognition uses independently supported source relationships or human confirmation for draft blockers; a model proposal alone stays in review.

The intake adapter scopes assumption confirmations to source text and supplies possible persistence relationships for review. Cognition flags source-backed name overlaps without merging entities. It distinguishes model applicability from draft refinement: a question about a shared model does not suspend every action using it. Review hints are projections, not changes to recorded declarations or evidence of implementation behavior.

[Verification Attention](../../backend/src/main/kotlin/com/orchard/backend/attention/VerificationAttention.kt) separates method authorization from its dependent observation. Reasoning limits lookup to a grounded, unresolved method. Candidate references inform review without satisfying the claim. The backend binds single-command worker receipts to the method, requirement, plan and revision in the existing workflow event. Replay rebuilds the graph from current inputs and matching receipts. Neither an unbound submission nor a historical promotion reference can stand in for the observation. Acceptance remains separate.

For a [policy-pinned executable](extension-points.md#add-a-toolchain-policy-pack), the discovery reference also identifies the reviewed source in the worker receipt. Engineering checks the committed executable and working file; Attention includes the host platform in the method identity. Loss of execute access suspends the method and its observation without erasing history. Promotion preserves the typed pin instead of reconstructing authority from command text.

An opted-in input omission trial adds a separate control to the observation. Reasoning selects an unambiguous changed input from the admitted scope. [Engineering](../../backend/src/main/kotlin/com/orchard/backend/engineering/ProcedureTrial.kt) collects paired observations under current authority. Attention requires both the ordinary receipt and applicable trial evidence on replay. A failed method control blocks investigation for review rather than authorizing a coding correction.

[Agent boundary](../adrs/058-reasoning-and-bounded-inference.md#agent-boundary): the [bounded coding agent](../../autopilot/coding-agent/) depends only on `:ledger-io` for hashing among Orchard libraries. It builds the request from a [Reasoning assignment](../../backend/src/main/kotlin/com/orchard/backend/reasoning/CodingReasoning.kt), [Reporting evidence](../../backend/src/main/kotlin/com/orchard/backend/report/CodingEvidence.kt), pinned source context and execution constraints. It decodes a candidate but cannot apply it.

The backend `agent` package still coordinates execution. The backend keeps the verified Attention frame private, records its projection for audit, checks candidate paths and actions, and rechecks authority before mutation. This separation covers bounded coding, not legacy patch requests, planning or review.

[Proposed analysis boundary](../adrs/058-reasoning-and-bounded-inference.md#analysis-boundary): [Analysis Reasoning](../../backend/src/main/kotlin/com/orchard/backend/reasoning/AnalysisReasoning.kt) consults Attention and supplies scoped paths and a bounded analysis assignment. [Relationship discovery](../../backend/src/main/kotlin/com/orchard/backend/analysis/RepositoryRelationships.kt) uses repository facts rather than an Attention frame. The backend service still coordinates model dispatch and reporting. The existing wire envelope retains its canonical projection.

The machine library retains the `com.orchard.backend.resource` package for compatibility. It has no dependency on Orchard workflows, providers or UI. Callers describe demand, respect admission decisions and release leases. The backend still owns workflow authority and chooses the policy location.

The policy library retains `com.orchard.backend.agent` for compatibility. Matching a profile does not authorize execution or establish success. The backend still owns workspace confinement, admitted command parsing, process execution and evidence capture.

`:delivery-planning` owns repository execution plans, workflow resolution and outcome challenges. `:repository-evidence` supplies plan provenance. `:execution-history` stores workflow runs, events and views. `:company-authority` defines purpose contracts and acceptance records.

The remaining backend packages are **not** independent modules. Workspace still coordinates admission and replay. It checks checkout freshness and stores [Gradle evidence](../../backend/src/main/kotlin/com/orchard/backend/engineering/GradleEvidence.kt); the coding gateway runs probes and [Reasoning](../../backend/src/main/kotlin/com/orchard/backend/reasoning/DependencyReasoning.kt) evaluates dependency claims. The completion authority evaluates observations and reviews. Workspace records observations with worker evidence in one event and reads acceptances scoped to the run.

### Class-level boundary assessment (2026-12-20)

The 21 production JARs contain 1,233 Orchard JVM owners across 150 Kotlin files: 435 backend owners, 204 desktop owners and 594 library owners. This counts named top-level types and Kotlin file facades, folds nested classes and Compose lambdas into their owners, and excludes generated resource accessors. JDK 25 `jdeps --multi-release 25 -verbose:class -filter:none` identified 5,503 distinct direct owner references. All 52 cross-module directions match the declared Gradle dependencies, with no module cycles. This does not measure runtime frequency, HTTP calls, reflection or serialized dependencies. Zero incoming references alone cannot justify deletion.

| Owner | Direct Orchard dependencies | Interpretation |
| --- | ---: | --- |
| `OrchardApplicationKt` | 299 | Expected assembly and HTTP routing; keep wiring outside libraries |
| `WorkspaceStore` | 193 | Workflow state, evidence and projection meet here; guard replay compatibility |
| `CodingWorkerService` | 172 | Coordinates planning, mutation and verification; keep execution separate from policy |
| `RepositoryAnalysisService` | 111 | Produces plans using Engineering's repository reader |

No two backend packages reference each other directly. Eight packages still form one mutually reachable group: `agent`, `analysis`, `attention`, `company`, `conversation`, `reasoning`, `report` and `workspace`. Its 51 overlapping simple cycles include `agent` -> `analysis` -> `company` -> `agent`.

The coding coordinator requests staffing through `CodingStaffing`. Company compiles rules, escalates and assigns implementers. If a required escalation cannot be recorded, coding stops rather than reusing the assignment. Company still uses worker history for audit and the coding gateway for promotion checks.

Engineering owns Gradle scaffold probe identity, compile requirements and linkage diagnostics. Backend Attention uses those facts and ledger hashing without depending on backend `agent`. Execution coordination in `agent` still references Attention; the independent `:coding-agent` does not.

The backend `workspace` package references only `engineering` and `reasoning` among other backend packages. It still consumes shared Attention and planning contracts.

Direct `analysis` to `agent` references within `:backend` fell from nine to zero. The reader and Analysis still use the serializable source records in `:coding-agent`, not the agent prompt builder or backend worker.

Direct backend `agent` to backend `attention` references fell from 23 to 15; the independent `:coding-agent` has none. Direct `analysis` to backend `attention` references remain at zero, but `analysis` to `reasoning` to `attention` to `analysis` is still an indirect cycle. Analysis also references library types through model observation and quality contracts. This is not yet a standalone Analysis module.

### MVP gaps by user workflow

This assessment compares desktop commands with backend capabilities. A visible control or automated test is not proof of end-to-end delivery.

| Workflow | Current evidence | Missing demonstration or surface |
| --- | --- | --- |
| Open a repository and follow a ticket | Onboarding, Inbox, board and canonical threads have desktop paths | Complete a real task from connection to verified local promotion |
| Read and change source manually | Backend collects pinned sources and applies bounded worker edits | No desktop source tree, text search, code editor or save workflow identified |
| Review changes and verify | Candidate review, verification evidence and promotion exist in the backend; desktop supports promotion | No interactive source diff or developer-directed test runner identified |
| Diagnose a failure | Reports and workflow activity explain delivery state | No desktop debugger, breakpoint controls or application log viewer identified |
| Supervise local automation | Model settings, resource limits and objective controls have UI paths; pilot status and actions exist over HTTP | No dedicated desktop pilot client identified; verify local-only operation, interruption and recovery |
| Maintain Orchard with Orchard | Individual engineering and governance paths have controlled tests | A complete self-hosted change without an external editor or remote inference remains unproven |

The first workbench gap to address is read-only navigation from a bound project to a pinned file and its revision. That provides the source context needed for later editing and diff review without granting write access.

### Frontend

The frontend is a projection and command surface. `DesktopNetworkClient` owns typed HTTP integration. `OrchardCircuitBinder` loads state and issues commands. Compose views render backend truth and local edit buffers.

Do not put authoritative transition logic in Compose. A disabled button can improve usability, but the backend must independently validate every request.

## Authority Flow

The principal delivery flow is:

```mermaid
flowchart TD
    Intent[Human intent] --> Candidate[Model or human candidate]
    Candidate --> Validation[Deterministic validation]
    Validation --> Admission[Explicit admission]
    Admission --> Analysis[Revision-pinned repository analysis]
    Analysis --> Coding[Typed coding operations in worktree]
    Coding --> Verify[Admitted verification commands]
    Verify --> Audit[Independent architecture and quality audit]
    Audit --> Accept[Company acceptance]
    Accept --> Promote[Local fast-forward promotion]
    Promote --> Scan[Follow-up repository evidence]
```

Each arrow is a boundary with its own record and failure state. Avoid helper methods that collapse proposal, admission, execution, and acceptance into one mutation.

Candidate PRs pin the actual candidate revision, compiled work package, changed paths, claims, checks, and evidence. Corrective candidates link to their immutable parent PR. Typed candidate reviews are separate append-only records for `CODE`, `INTENT`, `DESIGN`, and `INTEGRATION` authority; each finding identifies evidence and a correction target. Bounded automated reviewer actors receive distinct role envelopes and resource leases, then can only submit those typed reviews. Orchard compiles findings into immutable target-specific correction authority: repair, work-package recompilation, design revision, clarification, and escalation each dispatch independently; no target silently becomes a coding retry.

Candidate lifecycle is also append-only. A candidate begins `REVIEW_REQUIRED`; four conforming independent reviews record `ACCEPTED`; a nonconforming review records `REPAIR_REQUIRED`; an independent audit violation can record `BLOCKED`; and a corrective child marks its immutable parent `SUPERSEDED`. Derived candidate-learning episodes retain terminal outcomes and pinned authority hashes for retrieval, but cannot alter any operational authority.

Standards have a second deterministic flow:

```mermaid
flowchart TD
    Base[Immutable base standard] --> Compose[Scope overlay composition]
    Overlay[Organization to work-item overlays] --> Compose
    Compose --> Effective[Hash-pinned effective standard]
    Request[Exception request] --> Proposal[Evidence-bound proposal]
    Proposal --> Admission[Explicit exception admission]
    Admission --> Active[Scope, policy, Git, time, evidence, revocation checks]
    Effective --> Scan[Repository conformance scan]
    Active --> Scan
    Scan --> Campaign[Policy-aware campaign evaluation]
```

`StandardsPolicyAuthority` owns immutable records and pure composition. `StandardsPolicyService` owns repository-bound lifecycle validation. `EngineeringStandardsService` supplies only deterministic active admissions to the model and rejects unsupported `EXCEPTION_ACTIVE` output. Campaign identity includes policy authority so unchanged Git revisions can be reevaluated after authority changes.

## Background Workers

The backend starts supervised coroutine loops at one-second intervals for:

- eligible circuit dispatch;
- repository analysis;
- governed coding;
- independent audit; and
- remediation campaign, resolution, and exception-request reconciliation.

Manual tick endpoints exist for selected workers and tests. Production correctness must be idempotent because a process can stop after an external mutation but before its corresponding ledger append. Resolution admission, promotion, and campaign reconciliation therefore match durable evidence before creating successors or recording completion.

## Repository Boundary

Orchard binds canonical local Git roots. Dispatched work uses isolated managed worktrees. Repository context collection reads tracked text, ranks evidence by query relevance and foundation weight, and applies bounded byte/file budgets.

The application shares one [repository reader](../../backend/src/main/kotlin/com/orchard/backend/engineering/RepositoryReader.kt) across Genesis, Analysis, coordinate admission, standards, audit and coding. Plan and intelligence reads use the requested Git revision rather than uncommitted file contents. The [coding gateway](../../backend/src/main/kotlin/com/orchard/backend/agent/CodingWorkspaceGateway.kt) delegates inspection to that reader and separately handles edits, commits, recovery and verification. The reader interface exposes none of those operations.

Foundation context includes root governance files such as `README.md`, `ROADMAP.md`, and tracked documentation under `docs/`. Foundation weight improves selection but does not waive context limits or content-hash pinning.

## Model Boundary

Model calls are routed through named execution profiles and provider bindings. Services provide bounded prompts and expect structured JSON. Outputs are decoded into candidate envelopes, checked for shape, IDs, hashes, coverage, and policy, then either returned for explicit admission or used within an already admitted bounded operation.

The [provider library](../../infrastructure/model-provider/) depends only on `:model-policy` and `:machine-resources` among Orchard modules. [Agent](../../backend/src/main/kotlin/com/orchard/backend/agent/AgentOutput.kt), [Analysis](../../backend/src/main/kotlin/com/orchard/backend/analysis/AnalysisOutput.kt) and [build](../../backend/src/main/kotlin/com/orchard/backend/conversation/BuildOutput.kt) adapters prepare the response format from [versioned contracts](../../backend/src/main/kotlin/com/orchard/backend/vector/ModelOutputContract.kt). The provider receives a schema or JSON mode, channel settings and a retry constraint, not domain objects. Knowledge records request and response traces through the model-policy trace interface. The legacy triage and planning prompts still ship with the provider.

Never treat successful JSON decoding as sufficient validation.

## Failure Model

Orchard generally fails closed:

- malformed requests return 4xx responses;
- stale revisions and dirty repositories block mutation;
- model/resource/storage failures do not invent success records;
- committed-prefix ledger corruption stops replay;
- a malformed final JSONL append may be quarantined where the store uses recoverable replay; and
- interrupted operations reconcile from durable repository/workspace evidence.

See [Persistence and Recovery](persistence.md) for store-level rules and [ADRs](../adrs/) for the decisions behind these boundaries.
