# API Reference

The backend exposes JSON over one loopback-only Ktor server. The Compose desktop is the primary client; the HTTP surface is not currently versioned as a public remote API.

## Servers

| Server | Base URL | Routes |
| --- | --- | --- |
| Workspace API | `http://127.0.0.1:8085` | `/api/*` |

The server installs `ContentNegotiation` with `kotlinx.serialization`. Decoding ignores unknown JSON keys. Request and response DTOs live beside backend routes and in the frontend typed client; inspect both before changing a contract.

## Workspace and Company

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/workspace` | Active workspace projection; use `?includeArchived=true` for preserved historical project hierarchies, bindings, and runs |
| `POST` | `/api/projects/{projectId}/archive` | Archive a project using `{"actor":"HUMAN"}` after all its workflows complete or are cancelled; preserve source files and history |
| `GET` | `/api/company/state` | Durable company control state |
| `GET` | `/api/company` | Company workspace projection |
| `POST` | `/api/projects/{projectId}/company/start` | Start governed company execution |
| `POST` | `/api/company/runs/{runId}/promotion` | Promote an accepted candidate locally |

Archival returns `201` (`ARCHIVED`), `200` for an already archived project, `404` for an unknown project, `409` for unfinished workflows, and `503` if durable storage fails. It appends checksummed authority to `project-archives.jsonl`; it never deletes source checkouts or rewrites previous records. Archived projects and their descendants, bindings, Genesis, and workflow runs leave the default workspace projection. Workflow starts and repository binding fail closed, and associated nonterminal conversational objectives project to cancelled. `ARCHIVE_PROJECT` exposes the same operation through exact Conductor command admission.

## Genesis, Design, and Repository

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/api/projects/{projectId}/genesis` | Record a genesis revision |
| `POST` | `/api/projects/{projectId}/genesis/first-outcome` | Confirm current product intent and create the first outcome epic in a revision-checked admission state, without inventing architecture or blueprint authority |
| `POST` | `/api/projects/{projectId}/genesis/admission` | Admit an exact genesis revision |
| `POST` | `/api/projects/{projectId}/genesis/proposal` | Generate a candidate genesis phase proposal using the phase-bound `genesis-proposal-v2` output contract; repository evidence requires an allowed path/hash pair and observation |
| `POST` | `/api/projects/{projectId}/design-governance` | Activate project design governance |
| `POST` | `/api/designs` | Record a design requirement revision |
| `POST` | `/api/designs/{designId}/admission` | Admit or reject a design |
| `PUT` | `/api/projects/{projectId}/repository` | Bind a canonical local repository |

Genesis proposal requests accept `{"prompt":"<original requirement>","outputMode":"NATIVE_SCHEMA_FINAL"}`. The default `NATIVE_SCHEMA_FINAL` completes the GPT-OSS assistant header in the final channel before schema-constrained generation; it does not change other model tasks or explicitly configured raw input. `JSON_OBJECT_FINAL` keeps that framing without the native schema. Legacy `NATIVE_SCHEMA` and `JSON_OBJECT` remain available for controlled comparisons. Modes share the phase prompt, resource admission, tracing, and software validation. None admits Genesis or creates a delivery command.

The Architect uses the effective `bounded-definition-reasoning-v1` budgets and compatible binding, including a configured preferred binding. When the input format is known, Orchard accounts for the formatted prompt for the selected mode. Otherwise it retains a conservative UTF-8 byte limit on the prompt, not a verified count of the provider's template. The provider-reported input and output must also fit before a proposal is published. A preflight overflow reports the count, method, and allowance without running inference.

`recoverInvalidOutput` defaults to `false` for direct proposal calls. Setup enables it: a malformed or visibly corrupted candidate permits one recovery using `JSON_OBJECT_FINAL`, with a fresh resource lease and unchanged requirement. Genesis does not also perform the adapter's plain retry. Exhaustion returns `retryable: false`. Setup records exhausted recovery and deterministic input overflow as blocks, including across restart, until the active objective, Genesis, or Architect configuration basis changes. The quality gate detects unexpected model-protocol markers, repeated invisible characters, and unsupported non-text characters. It preserves ordinary Unicode and source-supplied literals; it does not certify semantic correctness.

## Definition, Planning, and Workflow

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/api/work-items/{workItemId}/definitions` | Record a work definition |
| `POST` | `/api/work-items/{workItemId}/definition-proposals` | Generate a definition proposal |
| `POST` | `/api/workflow-runs/{runId}/coordinate-successor` | Deterministically prepare one coordinate-pinned successor task and unaccepted proposal for a legacy run |
| `POST` | `/api/definition-proposals/{proposalId}/feedback` | Add proposal feedback |
| `POST` | `/api/definition-proposals/{proposalId}/accept` | Accept a proposal, optionally with edited definition |
| `POST` | `/api/staged-plans` | Record a staged delivery plan |
| `POST` | `/api/staged-plan-proposals/{scopeId}/generate` | Generate a staged plan proposal |
| `POST` | `/api/staged-plan-proposals/{proposalId}/accept` | Accept a staged plan proposal |
| `POST` | `/api/work-items/{workItemId}/runs` | Start a workflow run |
| `POST` | `/api/workflow-runs/{runId}/evidence` | Submit evidence |
| `POST` | `/api/workflow-runs/{runId}/purpose-reviews` | Review a worker-observed outcome and absence pair |
| `POST` | `/api/workflow-runs/{runId}/attempts` | Record an attempt |
| `POST` | `/api/workflow-runs/{runId}/criterion-judgments` | Submit a human criterion judgment |
| `POST` | `/api/workflow-runs/{runId}/cancel` | Cancel a run |

Work definitions may include `repositoryEvidenceSelectors`. Each selector binds stable `scopeIndexes` to repository-relative `pathGlobs` and optional exact `contentLiterals`. `ALL_MATCHES` requires every matching file; `AFFINE_TEST` selects the matching test path with the strongest common path prefix to its `affinitySelectorId`. Empty selector lists are omitted so historical definition hashes remain unchanged.

Wildcard selectors are discovery input, not admissible delivery authority. Proposal recording automatically attempts deterministic repair against the bound repository's committed intelligence manifest: selectors become exact paths and linked typed coordinates, with `coordinateRepairEvidence` recording revision, manifest versions, node IDs, and source hashes. Repair is atomic and has no fixed path-count cap; empty, incomplete, or unsupported discovery retains the draft with `coordinateRepairDiagnostic` instead of truncating scope. Model context budgets are enforced separately and do not authorize dropping required coordinates. Unrepaired wildcard definitions assess `NEEDS_INVESTIGATION`, never `READY`, and workflow start reassesses historical definitions under the current policy. Repair does not grant acceptance.

For a legacy run lacking coordinate admission, the pilot advertises `prepare-coordinate-successor`. Recovery uses the current committed manifest, uniquely resolved file owners named in scope, and proven import/test/dependency neighbors within selector boundaries to generate exact coordinates. Explicit paths are never discarded; ambiguous owners require clarification. The endpoint creates a separate successor work item and unaccepted proposal carrying `successorOfRunId`, `coordinateRepairRevision`, and `coordinateRepairVersion`. Unresolved repairs are also persisted with diagnostics and questions. An unchanged basis returns the same proposal across restart, and the pilot requests clarification instead of repeating failed repair. A changed repository revision or repair capability version permits a new linked proposal revision on the same successor work item; accepted or started successors are not silently replaced. Historical runs and definitions remain unchanged. Successful repair still requires human acceptance and separate delivery admission. No model call or retry authority is consumed by repair.

Model-backed repository analysis may also require `repositoryCoordinates`. Each coordinate has a stable `coordinateId`, one exact repository-relative `path`, and linked `scopeIndexes`. Coordinates are graph-query roots; they must not contain wildcard syntax. Selectors remain complete-scope validation inventory and do not automatically authorize model context. At workflow start, Orchard ensures a compatible manifest for the pinned revision and persists the admitted coordinate node IDs, source hashes, extractor version, and policy version in the immutable workflow context. A missing, unresolved, ambiguous, unsupported, or stale coordinate returns `422 Unprocessable Entity` and creates no run. Repository analysis and pilot authorization both verify that persisted evidence still matches the compatible manifest. The resulting execution-plan provenance records each resolved coordinate alongside the manifest and graph-context trace.

Unresolved imports marked `REQUIRE_EXPLICIT_CONTEXT` do not make a content-addressed source coordinate unsupported. Their boundary IDs remain visible in graph-context traces; admission does not invent dependency edges or certify complete dependency resolution. Other unsupported boundaries, including reflection and configuration-selected implementations, still block coordinate admission and identify the affected paths.

Analysis plan provenance may include `sourceRelationships` with `scopeId`, `source`, `target` and optional `graphRelation`. These describe scoped observations, not confirmed behavioral dependencies or additional edit permissions. Both paths participate in revision compatibility. Missing or stale pinned sources produce `CONTEXT_UNAVAILABLE` before analysis inference. Restore the evidence and follow the existing analysis retry gate.

Ticket-scoped project report revisions include typed evidence for candidate PRs, independent audits, company acceptance, and local promotion. Each new governed-delivery record changes the report source hash, producing an immutable inbox revision that remains correlated with the ticket's canonical conversation thread.

When the source task belongs to a started staged plan, coordinate recovery creates a corrective bug under the same story rather than adding an ordinary task to the frozen plan. The bug records the blocked-run reproduction, original regression outcome, and successor lineage. The admitted plan and source run remain unchanged; the correction still requires definition acceptance and its own delivery admission. An accepted source-pinned correction bug with ready coordinate evidence may start outside the frozen circuit in an isolated non-integration-owner workspace. Ordinary tasks and bugs remain circuit-gated; project genesis, design, current repository, and coordinate admission checks still apply to corrections.

## AI Operator Pilot

When a planned coding action lacks an authorized verification procedure, pilot status reports `BLOCKED` with operation `VERIFICATION_INVESTIGATION`. The disallowed coding action identifies the missing method and pinned context. The scheduler and direct worker also withhold dispatch without consuming a coding attempt. Status reevaluates the applicable policy on the next request. Resolving the gap neither passes the check nor renews retry authority.

`ENVIRONMENT_INVESTIGATION` withholds planned coding when worker filesystem access cannot be established. The diagnostic names the operation, relative path, revision and missing prerequisite. Pilot and scheduler preview only; paths awaiting failed-candidate restoration are checked by the worker after restoration. A preflight stop creates no claim. A later change detected after a claim blocks that execution under existing retry rules. Worker access is not deployment evidence.

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/pilot/status` | Compact deterministic projection of the active objective, run, operation, model phase, evidence gaps, resources, and admitted next actions |
| `GET` | `/api/pilot/intake` | Advertise how to open a new project intake, or follow one exact conversation with `?conversationId=<id>` before a project exists |
| `GET` | `/api/pilot/state-atlas` | Machine-readable map of Orchard states, legal transitions, authorities, evidence gates, resource predicates, and operator meanings |

The pilot status does not invoke a model and does not create authority. It composes existing Orchard projections so a human or AI operator can determine what is happening and what may happen next without reading implementation code. Provider activity is correlated to repository analysis by prompt hash and excludes prompt and response content.

Use `GET /api/pilot/status?projectId=<id>` (or `pilot.py status --project-id <id>`) to select a project without changing workspace focus or touching another project's run. The response echoes `projectScopeId` and selects objectives and runs only from that project. If it has no eligible setup or run, the projection is idle without falling back to another project. Resource counts remain instance-wide. Use the same `--project-id` for preflight before an advertised model-backed action. Omit the parameter to keep the default workspace-wide view.

For a new local project starting from a description, use `pilot.py status --intake` in `PILOTED` mode. Supply the `title` listed in `requiredInputs` and use the advertised `POST /api/conversations` action. Then use `pilot.py status --conversation-id <id>` with the returned ID. The projection echoes `conversationScopeId` and never falls back to another conversation or run. Fill the advertised `content` input with the user's original description. The objective and project metadata proposals are deterministic. Use `pilot.py preflight --conversation-id <id>` immediately before a model-backed refinement. Intake messages can propose but cannot admit.

`PROJECT_INTAKE` requires an empty conversation. The conversation title and recorded description become the proposed title and outcome without model rewriting. `intakePlan` exposes dependencies on the registered creation procedure and exact objective admission, the pending proposal, project binding and future verification. A registered procedure is not evidence that the project can be delivered. `PROJECT_PROPOSAL` requires the current `expectedObjectiveHash` and builds the proposed project from admitted fields, never from model-selected commands. An intervening objective revision invalidates the pending creation command.

For a single independent proposal awaiting admission, `intakeReview.openIndexes` are zero-based across the original request and successful revisions in source order, split at line breaks and sentence-ending punctuation followed by whitespace. The pilot diagnostic points to the first passage not reproduced literally in the outcome or constraints. Compare the source with the proposal: paraphrases and intentional replacements can also be flagged, and an exact match does not establish semantic correctness. Refinement reevaluates coverage; rejected feedback is not an additional requirement.

Before admission, `requirementAttention` is grounded in the original user request and user feedback that produced revisions. Each passage cites the message ID and hash. The pilot recommends `analyze-intake-requirements` (`POST /api/conversation-objectives/{objectiveId}/requirements` with `expectedObjectiveHash`). Run conversation-scoped preflight first. The numbered user passages, current built-in practice catalog and bounded classification task go to inference. No repository, project, selected toolchain or prior implementation is needed.

`requirementAttention.baselineReference` identifies the current built-in engineering-practice catalog by a content hash. `baselineQuestions` exposes each enabled practice as an unresolved applicability question scoped to the current objective revision. `conceptCandidates` links a model-suggested concept to its exact clause, message and analysis receipt; each proposed practice ID must exist in the supplied catalog. These links are unverified, not applicable policy or evidence. The receipt pins the catalog and referenced practice contents. If a practice changes or disappears, its link is listed under `stalePracticeIds` rather than supplied as a current link; unaffected links and candidate source interpretations remain. This current-catalog reference is not an immutable project-standard revision or a substitute for effective scoped policy. No policy admission or command is implied.

Review `requirementAttention.obligations` and the `REQUIREMENT_ANALYSIS` activity's quoted clauses and uncertainty questions. A classification must account for the entire request in order, preserving exact wording and punctuation apart from whitespace between clauses. `actionReview` separately exposes candidate actions, their quoted qualifiers and proposed relationships, source-linked questions and advisory Attention dependencies. A question may refer to an action in another passage; unrelated actions are not made dependent on it. Empty lists do not establish completeness, and these dependencies do not verify an action, answer a question or grant authority. Older concept-only receipts have no action review. This verifies attribution, **not** the meaning or completeness of the labels. Neither a candidate classification nor an open question changes the objective. After failure the pilot does not offer automatic retries. An objective revision needs fresh analysis; previous records remain in history. Human admission and refinement remain available separately.

Requirement analysis requires native schema generation through the Ollama catalog adapter. GPT-OSS bindings using Orchard's default Harmony format select the final channel; explicit input formats are respected, and other model workflows are unchanged. The schema requires `clauses` and each clause's `passage`, `quote`, enumerated `role`, `concepts` and `actions` arrays, which may be empty. Each concept has a name, rationale and list of candidate practice IDs. Each action has an exact source `quote` and a `qualifiers` array; each qualifier has an exact quote within the same clause and a candidate `relationship` description. Assumptions, unspecified decisions and ambiguities require a nonempty `question` and a `questionTargets` array of passage and action-quote references; other roles allow only absent or null questions and targets. Orchard independently validates attribution, candidate bounds, unambiguous target references and known practice IDs and rejects whitespace-only questions. JSON-only adapters stop before dispatch; there is no plain retry.

For a completed generation rejected by budget, decoding or clause validation, inspect the `REQUIREMENT_ANALYSIS_FAILED` activity's `summary` and `modelProvenance`. `RequirementAnalysis/v4` diagnostics distinguish missing or blank questions, invalid action sources and invalid question references without echoing model text. The record includes binding, configuration and content hashes, token counts, budgets, latency and resource decision, not the rejected response. A provider failure before generation may have no such receipt.

`intakeReview.ungroundedFields` identifies proposal fields without literal support in the user's requirements (0 = outcome, 1 = first constraint). Review these as possible assumptions, not contradictions. After admission, setup reconstructs outstanding questions for Genesis and file planning. When source-linked concept or action candidates exist, the planning assignment asks which need support, refutation or separate evidence and supplies them as untrusted data; stale practice links are marked and open questions must not be answered by assumption. File planning separately compares admitted product intent with acceptance criteria. These internal assignments do not change approved scope or authorize any operation.

Review the proposed objective and project command at `GET /api/conversations/{conversationId}`. Each has a separate `HUMAN_AUTHORITY` action: objective admission pins the source message and `expectedObjectiveHash`, and project creation pins the exact `commandHash`. Invalid, ambiguous, or failed proposals are not retried automatically. Intake reports `COMPLETE` only once Orchard correlates creation of a new project and binds the objective. Then switch to `--project-id` for the setup FSM. Intake creates no repository or run.

While an unbound objective awaits admission, `refine-intake-objective` accepts conversational feedback as `content`. Use the advertised message sequence and objective hash after scoped model preflight. The model sees the original description and current objective, and can only propose a new revision or ask for clarification. The revision retains the objective ID and priority, records the feedback as its source, and still requires its own admission. The revised outcome and constraints carry forward into greenfield setup. A `CLARIFY` response with one nonempty `response` or `question` and no action is recorded for the next refinement without changing the objective. Invalid response shapes are rejected (`INVALID_MODEL_OUTPUT`), not reported as provider outages. Do not retry automatically.

When the current coding plan is blocked by unverified provider input accounting, the pilot reports the exact coding attempt and offers compatible local bindings whose input format Orchard can account for. Selecting one preserves the coding budgets and does not consume retry authority. The pilot then offers `POST /api/coding-worker/runs/{runId}/retry` to authorize one successor on the same plan. Coding still checks the fully formatted prompt against the configured budget before inference. Greenfield coding on GPT-OSS uses explicit final-channel framing and a native patch schema pinned to the exact admitted path set and file count. Orchard requires one operation per path and checks each action before application.

For an authorized greenfield coding retry, the latest matching failed check replaces earlier rejection text in active Attention. Orchard keeps the immutable history, binds the check ID, output hash and failed revision to the refreshed frame, and reads diagnostic excerpts from that revision. The admitted plan and file actions still apply against the restored scaffold. New evidence does not grant another attempt.

If two consecutive candidates on the same greenfield plan fail the same build command with the same javac missing package at an admitted path, `compileReview` links the plan, path, package, and failed receipts. Line numbers and hashes may change. The scheduler skips the run and a direct coding tick returns `PLAN_BLOCKED` before restoring files or consuming a retry. Status is `ACTION_REQUIRED` when a review action exists and `BLOCKED` otherwise.

`compileReview.dependencyDecision` summarizes the current prerequisite graph: `RETAIN`, `INVESTIGATE`, `REPLAN` or `OWNER_REVIEW`. `suspendedOrders` includes downstream operations that cannot proceed, not additional files the planner may edit. `RETAIN` only means these prerequisites do not block the existing authority. Use `authorizedActions` for dispatch.

For a prepared single-root Gradle scaffold Orchard inspects the verified build checkout before file planning. The pinned wrapper runs the admitted test entry point with `--offline --dry-run` and a fixed init script. Orchard records the compiler, release, target, daemon and test JVMs, Java source roots, scheduled test roots, and main compile jar hashes and packages. The inspection is keyed by build receipt, probe method and Orchard JVM. This is a snapshot of that resolution, not proof of API signatures, execution or runtime behavior. A non-jar classpath entry makes absence inconclusive. The file planner can declare up to 12 distinct external `compilePackages` per main Java file. Orchard checks these declarations and Java destinations independently; it cannot prove that the planner disclosed every prerequisite. The coding frame references the inspection. Required root test classes need passing JUnit reports for `:test` at the candidate revision.

Dependency evidence is scoped to the build target, source language and operation. A Java inventory cannot verify a Kotlin source even in the same directory. Missing or ambiguous source ownership, unavailable checks and stale evidence yield `UNRESOLVED`, not a missing-package finding. Reading an inventory does not authorize an invocation check or a coding retry.

For older runs, use only advertised actions with their exact `basis`:

- `POST /api/coding-worker/runs/{runId}/compile-inspection` inspects the promoted scaffold, not the failed application checkout. Replaying an applicable inspection reuses the recorded result.
- `POST /api/coding-worker/runs/{runId}/compile-successor` requests a planner proposal for the affected Java instructions. Orchard supplies observed package examples. For bounded inventories (at most 1,024 names and 48,000 name characters) the native Ollama schema limits declarations to observed package names. Independent validation still applies. Orchard preserves the prior definition, checks and unaffected operations. Only one unwired integration test may move to a unique verified test root, preserving its package-relative path, file name and purpose. The model cannot edit the build. A proposal is not permission to start coding.
- File-plan v5 links operations to zero-based `criterionIndexes` (empty means all admitted checks). Each declared package may have one `alternatives` entry with `prerequisite` and `alternative`. Orchard records both decisions, the definition and inspection hashes, path and criterion references. `compileReview.blockedPrerequisite` reports a matching rejected edge when available. Explicit package mentions in admitted requirements are protected; this does not infer all possible framework aliases.
- New or revised files require one `justifications` entry per declared package: `prerequisite`, `criterionIndex`, `purpose`, `lossIfOmitted` (both texts 1–240 characters) and `check` (`path`, `owner`, `operation`, `member`, `parameters`, `result`). Orchard compares compilation with and without provider jars. Evidence applies to that call, not the whole product. Existing proposals without justifications remain reviewable under their original checks.
- `compileReview.dependencyObjective` identifies a blocking source requirement, decision, evidence references and suspended orders. `plannerObjective` separately describes a rejected draft, with orders relative to the draft file list. Neither expands `authorizedActions`.
- A `NECESSARY` objective can cite paired outcome and absence evidence from a purpose contract. Scope identifies the common observation boundary or, for multiple boundaries, the operation path. Partial coverage produces `INVESTIGATE` with the missing criterion; disjoint runs require a joint check. Reviewed coverage of all projected criteria in a common run triggers `REPLAN` for a choice or `OWNER_REVIEW` for an explicit requirement. The pilot cannot create these links or authorize new checks through this projection.
- Workflow runs expose `purposeObservations` when a single worker verification matches a configured purpose control. Each historical entry identifies the triggering `evidenceId`, `contractHash`, `claimId`, authority event position (`authorityThrough`), optional `planHash`, paired evidence (`pair`) and affected graph `objective` when available. `nextCheck` names the missing or failed check, not permission to run it. A null `nextCheck` does not imply acceptance. Posting evidence with a worker-like producer name cannot create an automatic observation.
- For matching operations, `purposeObservations[].transition` compares the graph before and after the entire verification event, including checks shared across criteria. The pilot offers `review-purpose-pair` (`HUMAN_AUTHORITY`) for a current passing pair. It supplies the evidence identifiers and requires `accepted` and `authority` from the reviewer. When no run is active in the requested project, `GET /api/pilot/status?projectId=…` can also surface a pending review on its latest `DONE` run. This does not reopen the run or authorize coding. Unscoped status continues to exclude completed runs.
- New greenfield runs pin `context.purposeContractHash` and expose `purposeContract`. Optional blueprint `absenceChecks` entries contain `capability` and `verification`. Each must designate a distinct `verificationCommands` entry, leaving at least one outcome command. The automated design criterion carries `verifiesAbsenceOf`. Missing independent controls are not inferred from a passing build.
- Submit `contractHash`, `claimId`, `revision`, numeric `evidenceId` (outcome) and `absenceEvidenceId`, boolean `accepted` and nonblank `authority` to the review endpoint. Both checks must have passed on the current pair, run, plan and revision. Success returns the workspace snapshot (200); `purposeReviews` includes the decision and applicable graph transition. Identical replay is idempotent. A stale or conflicting review cannot change delivery gates or grant retry authority.
- Planner `dependencyTransition`, compile review `discoveryTransition` and review `transition` report before/after hashes, changed orders, decision and optional objective. Pilot `dependencyObjective.action` distinguishes `INVESTIGATE`, `RESTORE_CAPABILITY`, `REVISE_IMPLEMENTATION`, `SIMPLIFY` and `OWNER_REVIEW`. These describe next steps, not executable permissions.
- Before a compile successor draft, `discover-compile-alternatives` uses `POST /api/coding-worker/runs/{runId}/compile-successor` with its own `basis` and model preflight. The model ranks up to three typed calls for an affected path, not files, commands or source code. The Java adapter constructs disposable checks for constructors, static methods or instance methods with up to six typed arguments and a result. It uses the pinned compiler, target and classpath offline with annotation processing disabled. No candidate code runs. The response identifies the recorded observations by `reconciliationHash`, not a proposal.
- Only the first ranked passing call on a matching inventory can inform a separate `propose-compile-successor` action. `compiledAlternative` identifies its owner while eligible. Compilation does not prove suitability, runtime wiring or delivery. Missing evidence, exhausted budgets or no passing calls block drafting. Discovery and revision share the original token limits. One further correction requires either a newly contradicted optional package and verified replacement on that path, or a compiler-refuted invocation and the exact independently verified call on the same path and package. Use only the current advertised basis.
- After accepted `SIMPLIFY` evidence, `propose-dependency-successor` (`MODEL_DEFINITION`) uses `POST /api/coding-worker/runs/{runId}/compile-successor` with `{"basis":"<advertised hash>"}`. The hash binds the source run, plan, definition, inspection, `affectedPaths` and reviewed objective (`revisionObjective`); `failedChecks` is empty and `missingPackage` is null. One proposal must remove the optional prerequisite from all declaring files, preserving each file's criterion indexes and unrelated dependencies. No relocation or build changes are permitted. Follow `accept-compile-successor`, `prepare-compile-design`, `admit-compile-design` and `start-compile-successor` only as advertised. The isolated worker restores other files from the reviewed revision and retains the original checks and cumulative budget. `BUILD` evidence includes the candidate main-source compilation without the provider jars; missing paths, changed inventory or unsuccessful compilation block verification.
- A single historical rejected execution with a retained output hash may enter discovery without inferring its lost output. Existing specialized receipts remain readable for audit but cannot authorize new work. Neither restart nor replay resets usage or changes an existing proposal.
- Review the exact proposal hash and unchanged design through the advertised human admission actions. An accepted correction starts in an isolated workspace linked to the failed run. Coding persistence includes the prior run's coding usage and original start time.

`GET /api/pilot/status?projectId=<id>&trace=COMPACT` is the default. `DECISION` adds the expected and observed outcomes, next objective and attempt references for a recurring compile failure. `DIAGNOSTIC` adds recorded prompt, output and Attention hashes plus token counts, latency and schema validity where available. The CLI accepts `status --project-id <id> --trace DIAGNOSTIC`. These are read-only projections, not model calls. A recorded frame hash does not prove which specific instruction the worker saw. No raw prompt or private reasoning is returned.

An ordinary retry cannot cross a recorded persistence stop. In piloted mode, a modular Gradle greenfield plan that exhausted only its attempt limit before exercising module verification can advertise `POST /api/coding-worker/runs/{runId}/feedback-continuation` with the exact `stopHash`. This explicit one-time authority retains the stop and all recorded usage, keeps the same plan and remaining token/time limits, and permits one new candidate plus at most one repair after an observed build or test failure. A failed check is passed back with the candidate revision, verification command, output hash, and diagnostic. Invalid proposals and repeated failures do not authorize a further repair.

After coding stops on a modular Gradle greenfield run, pilot status can include `postRunFeedback`. It recommends an upstream scaffold correction when the last two candidates on the same plan have persisted, nonzero `BUILD` observations for the same command, failed Gradle task, and missing Gradle API. It links the exact evidence IDs, candidate revisions, and output hashes; different failures, a single failed check, or an authorized in-run repair do not trigger this recommendation. The feedback is read-only and does not change the scaffold, admit a successor, or authorize inference. A successor must separately prove build and test-task wiring on the admitted toolchain before coding and still execute and pass the admitted tests after implementation.

### Greenfield Setup FSM

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/conversation-objectives/{objectiveId}/setup` | Read the next setup step, blocker, or pending exact command |
| `POST` | `/api/conversation-objectives/{objectiveId}/continue` | With `{"actor":"HUMAN"}`, propose the software-selected next transition |
| `POST` | `/api/conversation-commands/{commandId}/admission` | Admit the exact proposal using `{"actor":"HUMAN","commandHash":"<hash>"}` |

For an admitted objective bound to an active greenfield project, software selects classification, Experience, creation of a missing first epic, Architecture, Blueprint, Genesis admission, and company startup. Experience, Architecture, and Blueprint invoke the phase-specific Architect using the original requirement. When startup materializes a scaffold and creates a pending first-slice dispatch, Orchard requires `PREPARE_BUILD` before `PLAN_FIRST_SLICE`. Generic conversation interpretation does not choose these transitions. Unbound projects, existing-repository onboarding, and historical delivery runs are not changed by the build gate.

New local scaffolds use a project-specific directory named `<projectId>-<blueprintRootName>`. Startup never adopts an existing directory when materializing an unbound greenfield project. Existing repository bindings are unchanged.

`PREPARE_BUILD` compiles a build Attention frame from the admitted objective, Genesis, first-slice definition, scaffold, and latest failed receipt. The active scaffold claim grants only build edits. It is a prerequisite for deferred delivery, whose admitted components, dependencies, decisions, and acceptance criteria must remain achievable. The frame tells the model to configure the build for those obligations now because the first application slice cannot edit the prepared build files. A repair receives the prior files only if they match the failed receipt. The frame hash is pinned in the build command and rechecked against current authority before execution.

For a new Gradle Java or Kotlin project, Orchard checks that its JVM exposes a release compiler of the approved LTS major (currently 25) before requesting a build draft and again before executing it. If not, setup reports the required and observed compiler and does not install Java or spend a build attempt. This host check alone does not prove which compiler Gradle selects or set the app's bytecode target.

The model proposes `{"files":[{"path":"...","content":"..."}]}`. Orchard selects the workflow transition and supplies the authority. Catalog-backed Ollama uses a native schema constrained to the active build paths and does not retry with plain output. Orchard validates the shape and file constraints independently and records a specific rejection diagnostic. An invalid proposal creates no command or build receipt. Application and application test paths are not allowed.

On the first model turn of a Gradle build proposal, Orchard lists the hypothesis checks available for the frame.

Only an observation for the exact question, method, and environment can support or contradict it. Missing or mismatched observations remain unresolved. The existing build response names are `SUPPORTED`, `REFUTED`, and `UNKNOWN`, respectively.

The model may request one advertised action instead of file edits:

- `{"testHypothesis":{"activeCompilerMajor":25}}` checks whether Orchard's JVM exposes a system compiler of that major. It does not search for other JDKs or observe Gradle's compiler.
- `{"checkGradlePluginCompatibility":{"pluginId":"example.plugin","pluginVersion":"1.2.3"}}` scopes a hypothesis to a failed Gradle build. The receipt alone leaves plugin compatibility `UNKNOWN`. Evidence for a researched replacement is separate from the cause of the original failure.

For a failed Gradle task reporting a missing Gradle API, Orchard checks the current basis and records the receipt, wrapper, task and signature. Without an applicable research target, the `gradleLinkage` observation goes directly to the repair turn. No model turn is needed to guess the caller. This observation consumes no build attempt and authorizes no commands.

Set `ORCHARD_PUBLIC_BUILD_RESEARCH=1` to opt in to a Spring Boot research fallback. It requires a Gradle API linkage failure and a literal Spring Boot plugin version in the failed root build. The model must request the exact declared plugin check before edits. Orchard reads Maven Central plugin metadata and the publisher's tagged system requirements to check the latest stable published release against the pinned Gradle wrapper and approved JDK. It makes at most two bounded HTTPS GETs to fixed public sources, follows no redirects, and sends no prompts, files, or logs. Orchard records source URLs and content hashes, supplies the identified version to the model, and accepts only that version in the follow-up draft. Missing or unsupported evidence stops the research branch instead of licensing a guess. A documented replacement is not a passing build and does not change exact admission requirements.

Before approval, Orchard parses the researched Kotlin Gradle edits for syntax errors. One syntax correction may replace only the reported line. Orchard preserves all other edits and reparses against the same research. A failed correction stops the repair on that basis. Orchard does not infer dependency necessity or test discovery from library names. A syntactically valid alternative can reach admission, but actual Gradle verification and subsequent application checks are still required.

Exact command admission applies the proposal in a separate Git worktree and runs the toolchain policy's `BUILD` command without a shell. Orchard records the candidate revision, command, exit code, output hash, diagnostic, and policy hash. A nonzero exit, tracked changes, or untracked files outside Git ignores block application coding and leave the bound scaffold untouched. A repair receives the failed files and structured observations from the latest check. It proposes only changed edits; `content: null` drops a previous edit without deleting any scaffold file. Orchard preserves omitted edits and rejects previously failed or human-dismissed patches in both manual proposals and the scoped repair loop. It refuses to switch the verification policy. There are at most three build executions per greenfield dispatch and Genesis basis, including prior manual attempts.

For new Gradle build proposals, the Attention frame pins an Orchard-owned compile probe and its required project paths. In the same approved `BUILD` invocation, the probe adds a disposable Java source to each required project's existing main `compileJava` task, requires the pinned wrapper and the selected LTS compiler, and records the emitted class hash. The probe does not add application files, add a new task dependency, or allow Gradle toolchain auto-download. An `assemble` exit of zero without every required compiler observation is not a passing scaffold. Compiler observations are linked to the build receipt's candidate revision, and any failure is returned with the next repair frame. This proves Java compilation for the scaffold, not compilation of the future Kotlin/application sources or any application tests.

When the blueprint admits `./gradlew test` (with or without `--no-daemon`), the same approval also authorizes a dry run of that entry point after a verified compile on the clean candidate. The probe requires the graph to schedule an enabled Gradle `Test` task for each required project and resolves its `testRuntimeClasspath`. Missing tasks, unresolvable test dependencies, or an invalid discovery report block promotion even when `assemble` exits zero. The receipt pins the discovery command and observed tasks to that candidate; it does not claim that any tests executed.

If a failed Gradle invocation reports a script compiler error at one identifiable line in an edited Kotlin build script and the candidate checkout is still verified, the receipt pins the location, source line, and compiler message. On the next authorized proposal Orchard matches the receipt to the previous command and gives the worker that line, not authority to rewrite the surrounding build. The worker can replace only the line or report why it needs a wider edit. Orchard keeps all other edits and requires a new passing Gradle receipt before promotion. Unmatched or multi-line diagnostics retain the existing build repair path. Line repair does not reset or increase the build-attempt budget.

The trusted init script can also record a relevant API signature from the running pinned Gradle before project scripts load. For an unresolved `.asFileTree.isNotEmpty()` call, Orchard supplies `!fileTree.isEmpty` only if that Gradle invocation exposed `FileTree.isEmpty():boolean` and the diagnostic matches the receipt's exact source line. This is repair guidance, not acceptance evidence. An absent observation or an unrelated error does not supply a guessed replacement.

After the ordinary build budget is exhausted, a piloted setup can advertise `propose-greenfield-build-feedback` with an exact `buildFeedbackHash` on the existing setup continuation endpoint. This requires a verified failed checkout and Gradle compiler diagnostics confined to one to three adjacent lines in one previously edited build script. Explicit approval consumes the single continuation for that work item and requests only the replacement excerpt. Exact command admission runs one isolated Gradle build; a passing compile and test-discovery receipt still needs separate promotion. The original receipts and exhausted budget are preserved, and a failed or discarded continuation does not authorize another one.

An older failed continuation with no recorded Gradle API guidance can separately advertise `propose-greenfield-build-api-recovery` if its exact retained receipt diagnoses the supported `FileTree` case. This is not a reset: it requires its own `buildFeedbackHash` and approval, and can be consumed only once. Orchard opens a disposable empty build with the same pinned wrapper to observe the API, without loading the failed project's scripts. Only a verified observation reaches the worker along with the exact failed lines; the old receipt remains unchanged. Exact admission and separate promotion still apply. Builds with previously recorded API guidance are not eligible for this legacy recovery.

The normal continuation still proposes one command for exact admission. When build setup is ready, an operator can instead explicitly authorize the remaining isolated checks by posting the advertised `run-greenfield-build-repair` body to the same continuation endpoint. The exact `buildRepairBasisHash` pins the objective, dispatch, scaffold and latest receipt; pending commands still need separate resolution. One request records the grant, admits each distinct candidate to its own worktree, and feeds the new receipt back without prompting for another approval. The loop will not execute an exact patch a human already dismissed for that scaffold. A rejected draft gets one correction turn with the validation diagnostic.

The advertised body includes `allowVerifiedFeedbackRetry: true`. This authorizes Orchard to spend the existing one-time continuation automatically if the final ordinary attempt reports new verified Gradle API evidence not yet supplied in that loop, and the same exact receipt qualifies for a scoped repair. Orchard records the decision, requests only the scoped edit, and runs its isolated check without another operator action. It neither resets the normal budget nor promotes the result. A repeated observation, absent qualifying evidence, repeated draft rejection or changed authority stops the loop. Omitting the flag keeps the ordinary budget only, and the flag cannot reopen an already-exhausted build. A Git worktree is **not** a filesystem or network sandbox; authorize this action only on a trusted execution host.

This loop does not advance the bound scaffold. On a pass, `PROMOTE_BUILD` proposes a separate exact command pinned to the passing receipt. Only after a clean fast-forward to that candidate does Orchard release application planning. A passing scaffold build is not proof that application tests or migrations have run.

`PLAN_FIRST_SLICE` uses the original requirement and admitted design to nominate up to 12 exact application and test paths. Orchard classifies them as `CREATE` or `MODIFY` and pins the proposal to the original dispatch, admitted Genesis, prior definition, verified scaffold revision, and build receipt. Prepared build files are read-only in the initial application plan. `CREATE` names an absent destination, never repository evidence; `MODIFY` requires editable tracked scaffold bytes admitted through repository coordinates. Accepting the exact proposal hash preserves the admitted scope and checks and releases the existing dispatch. Repository analysis then compiles the plan without another inference. Setup reports `HANDED_OFF` only when the delivery run exists. Scaffold evidence does not prove test execution or application acceptance; the delivery run still needs its own build and passing tests at the implementation revision.

Continuation normally returns `409` with `ADMISSION_REQUIRED`; it does not admit its own command. Repeating continuation while admission is pending returns the existing proposal without another model call. Setup state is derived from existing persisted objectives, Genesis, commands, and workflow runs after restart. Paused objectives, incomplete dependencies, and failed commands on the current setup basis block progression; historical failures on superseded bases do not. Stale first-outcome or Genesis hashes cannot authorize new mutations.

New greenfield projects default to one build target at the repository root, represented as `blueprint.modules: []`. The Architect and first-slice planner preserve that layout unless the requirements or admitted architecture call for separate targets. Source and test directories do not need module entries. Explicit module lists remain supported; existing Genesis records are not rewritten.

For a Gradle greenfield blueprint, entries in the module list other than root source directories (`src` and `test`) designate Gradle project paths. Setup must register them in `settings.gradle.kts`, configure each subproject that owns sources, and place source and test paths under their declared projects. A subproject can use its own build script or be configured by the admitted root `build.gradle.kts`; applying plugins only to the root project does not configure a subproject. The first coding prompt names the pinned wrapper version, project/source ownership, and exact test suites. Plugin versions must work with that wrapper and preserve the admitted Java toolchain.

At the candidate revision, `BUILD` evidence requires the Gradle project report to contain the exact admitted paths, not just similarly named directories or projects. `TEST` evidence for a modular greenfield project also requires passing, revision-linked JUnit reports from the owning subproject for every admitted Java or Kotlin test source under `src/test` or `src/integrationTest`. The package and file name identify the reported class. Unit and integration suites can share `:module:test`; a separate `integrationTest` source set must be wired into the verification lifecycle. Root-only, skipped, or stale reports do not count. These checks do not replace application acceptance.

The pilot advertises the exact path and `requestBody` for continuation, admission, or rejection of a pending proposal. Actions such as `MODEL_GENESIS_PROPOSAL` and `MODEL_GREENFIELD_BUILD` require provider preflight immediately before execution. Greenfield phase prompts declare the available Gradle, Cargo, and Node materializers; Blueprint schemas and domain admission reject unsupported toolchains. Existing-repository Maven support is unchanged. This API does not add a frontend continuation control.

## Repository Analysis and Coding

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/repository-analysis/plans` | List repository execution plans |
| `GET` | `/api/repository-analysis/attempts` | List durable running ownership, terminal analysis blocks, and retry authorizations |
| `POST` | `/api/repository-analysis/tick` | Run one analysis reconciliation tick |
| `POST` | `/api/repository-analysis/runs/{runId}/retry` | Authorize one successor attempt for a blocked analysis run |
| `GET` | `/api/coding-worker/executions` | List coding execution records |
| `GET` | `/api/coding-worker/pull-requests` | List immutable candidate PR review artifacts. Optional `protectedFilesHash` identifies a successful comparison of protected Git entries against the plan base. Optional `runtimeObligations` are unresolved hypotheses, not deployment observations. Missing fields do not imply verification. |
| `GET` | `/api/coding-worker/pull-request-reviews` | List immutable candidate PR reviews; optionally filter with `pullRequestId` |
| `POST` | `/api/coding-worker/pull-request-reviews` | Record one typed code, intent, design, or integration review for an existing candidate PR |
| `GET` | `/api/coding-worker/pull-request-corrections` | List deterministic correction authority compiled from review findings; optionally filter with `pullRequestId` |
| `GET` | `/api/coding-worker/pull-request-dispositions` | List immutable candidate PR lifecycle dispositions; optionally filter with `pullRequestId` |
| `GET` | `/api/coding-worker/pull-request-learning` | List derived terminal candidate outcome episodes; optionally retrieve matching episodes with `query` |
| `POST` | `/api/coding-worker/pull-request-learning/tick` | Derive any unrecorded terminal candidate learning episodes |
| `GET` | `/api/coding-worker/pull-request-correction-dispatches` | List terminal candidate-repair dispatch records |
| `POST` | `/api/coding-worker/pull-request-corrections/tick` | Reconcile one eligible candidate-repair correction into the existing repair workflow |
| `POST` | `/api/coding-worker/pull-request-work-package-recompilations/tick` | Recompile one pinned package correction successor |
| `POST` | `/api/coding-worker/pull-request-design-revisions/tick` | Create one pinned design-revision request |
| `POST` | `/api/coding-worker/pull-request-clarifications/tick` | Dispatch one clarification correction and block its candidate pending response |
| `POST` | `/api/coding-worker/pull-request-escalations/tick` | Dispatch one escalation correction and block its candidate pending governance response |
| `POST` | `/api/coding-worker/pull-request-reviews/automated/tick` | Run one bounded independent automated review actor |
| `POST` | `/api/coding-worker/tick` | Run one coding reconciliation tick |

Deterministic analysis rejection and model failure append a blocked attempt tied to the run and pinned repository revision. Blocked runs are excluded from automatic reconciliation until the retry endpoint appends explicit successor authority; each unsuccessful successor blocks again without deleting prior attempts.

Repository-analysis requests compile an analysis-stage Attention projection from the admitted definition before graph selection. Scope coordinates, selector relationships, and related graph paths govern source selection. The final model envelope includes candidate/evidence-only correlations and explicit deferred or unresolved evidence after compaction. Source-change nominations must trace to supplied candidate evidence, and citations cannot claim evidence absent from the final projection. Analysis grants reasoning permissions, not coding mutation authority; deterministic plan admission remains authoritative.

Company startup preserves every admitted blueprint verification command in the initial work definition and design criteria. Coding and independent acceptance require observed JUnit reports for JVM `TEST`/`REGRESSION_TEST` evidence and explicit test-task acceptance commands. Exit zero alone, empty or entirely skipped suites, missing requested Gradle test tasks, and stale reports do not establish passing test evidence. Report hashes contribute to the observation hash. An unchanged report is reusable only when this gateway already observed it for the same candidate revision; after restart, rerun the admitted tests to establish freshness. These checks establish test execution, not complete behavioral path coverage, and do not change non-JVM verification or build-only evidence.

Coding source collection follows active Attention correlations, read-only citations, and accepted prerequisite owners. Its retrieval query uses active frame behavior and evidence rather than deferred-plan instructions. Final context path binding is checked before inference, while work-package ownership and the existing frame path/action guard continue to bound mutations.

Analysis uses `repositoryContext.files` as the canonical supplied-source path/hash/excerpt table, with scope relationships in `attention.correlations`; redundant required-evidence and scope inventories are not serialized into the model envelope. Analysis and coding recheck source adequacy after compaction. Abbreviated Kotlin must retain complete parsed declarations or script statements, not headers or partial bodies. Complete files, including empty scaffolds, remain admissible; abbreviated unsupported code languages are rejected. These checks do not establish universal semantic sufficiency.

Provider output schemas are selected by explicit `ModelOutputContract` values, not markers embedded in source or prompt text. Analysis uses the candidate contract; coding explicitly chooses its bounded batch, literal-replacement, or generic proposal mode. Service-side strict decoding and mutation authority checks remain mandatory after provider formatting.

The `repository-analysis-candidate-v4` contract constrains each citation to a supplied Attention evidence path paired with that file's pinned full-source hash. The same per-invocation schema appears in instructions and structured provider requests. Unstructured responses still undergo independent path and hash validation; hashes are never silently corrected. A hash rejection records bounded expected/received values and the final supplied-context quality report, without retaining invalid-identity operations as repair authority.

Unresolved questions must be concrete nonblank strings. The wire schema excludes empty strings, and service validation also rejects whitespace-only questions as `INVALID_ANALYSIS` before they can become a spurious architect escalation.

`ORCHARD_MODEL_TRACE_DIR` enables bounded, private local repository-analysis, onboarding and requirement-analysis boundary captures. Requirement traces include the provider request and reconciled public output, but not raw provider response streams. These source-bearing payloads are deliberately excluded from `/api/model-providers/audit-events` and other HTTP projections. See [local model boundary traces](development.md#local-model-boundary-traces) for limits and inspection. Trace capture grants no inference or retry authority.

Context quality and JSON schema validity are independent. A schema-valid coding result denied by the Attention action guard records failed downstream quality, not success. Later execution outcomes not yet established when the model observation is appended remain `UNKNOWN`; final coding results are recorded separately in the coding execution ledger. Failed source compilation persists a blocked analysis attempt and quality report before inference, and restart must preserve that report without rewriting the ledger or granting retry authority.

Analysis attempt `contextSelection` may include `tokenAccounting`, `componentAccounting`, `budgetPolicy`, `minimumEnvelopeAccounting`, `qualityPolicy`, and `evidenceDiagnostics`; model observations may include `inputAccounting`. Accounting reports `contentBytes`, `contentTokens`, `providerOverheadTokens`, `totalTokens`, `method`, and optional `tokenizerId`. Supported binding encodings use ordinary BPE content counts plus a 512-token input reserve, not exact provider-template measurement. Unsupported encodings use an explicitly labeled `UTF8_BYTE_UPPER_BOUND` fallback. Component counts are attribution estimates and need not sum to the full prompt count. Ordinary analysis retains its named 70% allocation; source-byte guards and user aperture overrides remain separate.

Required-path absence and inadequate source are reported as `CONTEXT_UNAVAILABLE`, with source diagnostics such as `SOURCE_EVIDENCE_EMPTY`, `SOURCE_EVIDENCE_INADEQUATE`, and `SOURCE_EVIDENCE_UNSUPPORTED`. If analysis compaction cannot fit complete required evidence while metadata fits, it reports inadequacy rather than generic overflow. A tokenizer-counted metadata baseline exceeding the allowance reports `CONTEXT_BUDGET_EXCEEDED`; byte-fallback uncertainty instead reports that capacity could not be established. Historical records omit absent new accounting fields and are not rewritten. See [ADR 056](../adrs/056-quality-governed-model-context-compilation.md) for policy limits and parser compatibility warnings.

A terminal coding block tied to the exact current plan ID and hash makes repository analysis eligible to produce a successor plan on the same pinned repository revision. The coding rejection diagnostic is included in the authoritative analysis envelope. Retry authorization on the blocked plan suppresses reanalysis until that authorized coding attempt reaches a terminal outcome.

Candidate PR successors carry an optional immutable `parentPullRequestId`, creating a repair lineage without changing prior candidate records. A review submission pins the exact candidate PR hash and has one of `CODE`, `INTENT`, `DESIGN`, or `INTEGRATION` kinds. Findings identify their criterion, observation, severity, evidence hashes, and correction target.

Orchard deterministically compiles each review into one immutable correction artifact per target and reconciles interrupted compilation on restart. Candidate repair, work-package recompilation, design revision, clarification, and escalation each have target-specific dispatchers. Clarification and escalation append a terminal dispatch while blocking the candidate pending an explicit response; neither becomes a coding retry. Automated reviewers use distinct bounded envelopes for code, intent, design, and integration review, submit only through the typed review service, and cannot admit, accept, or promote.

Candidate lifecycle disposition is separately append-only: a frozen candidate begins `REVIEW_REQUIRED`; a nonconforming review records `REPAIR_REQUIRED`; all four conforming independent reviews record `ACCEPTED`; and freezing a parent-linked successor records the parent as `SUPERSEDED`. An independent audit violation may subsequently record `BLOCKED`, preventing stale review acceptance from reaching promotion. Derived outcome-learning episodes pin the candidate, review, correction, and disposition hashes and remain retrieval-only.

## Standards, Campaigns, and Resolution

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/projects/{projectId}/engineering-standards` | Get standards and scan projection |
| `PUT` | `/api/projects/{projectId}/engineering-standards` | Save a new standards revision |
| `GET` | `/api/projects/{projectId}/standards-policy` | Get effective policy, overlays, and exception lifecycle |
| `POST` | `/api/projects/{projectId}/standards-overlays` | Append an immutable scoped overlay revision |
| `POST` | `/api/projects/{projectId}/standards-exception-proposals` | Propose an evidence-bound scoped exception |
| `POST` | `/api/standards-exception-proposals/{proposalId}/admission` | Admit an exact exception proposal and time window |
| `POST` | `/api/standards-exception-admissions/{admissionId}/revocation` | Revoke admitted exception authority |
| `POST` | `/api/projects/{projectId}/conformance-scans` | Scan a clean repository revision under effective policy |
| `POST` | `/api/conformance-scans/{scanId}/admission` | Admit candidate remediation backlog |
| `GET` | `/api/projects/{projectId}/remediation-campaigns` | List campaign projections |
| `POST` | `/api/remediation-campaigns/tick` | Run campaign/resolution reconciliation |
| `GET` | `/api/projects/{projectId}/campaign-resolutions` | List resolution cases and decisions |
| `POST` | `/api/campaign-resolution-cases/{caseId}/proposals` | Generate a resolution proposal |
| `POST` | `/api/campaign-resolution-proposals/{proposalId}/admission` | Admit a resolution decision |

Policy projection and scan routes default to project scope. Supply `modulePath` for a module target, `workItemId` for a work-item target, or both to compose a work item through its module ancestry. Overlay and exception request bodies carry an explicit `StandardPolicyScope`; the backend rejects project leakage and invalid combinations. An organization overlay uses an organization scope with no project ID and becomes applicable across local projects.

Exception admission never changes the proposal's requested scope, practices, policy hash, repository revision, controls, or evidence. Revocation appends a separate record. Read the projected state rather than inferring current effect from the presence of an admission record.

## Models and Resources

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/model-profiles` | List execution profiles and settings |
| `PUT` | `/api/model-profiles/{profileId}` | Update profile settings |
| `GET` | `/api/model-providers` | Get provider catalog and policy |
| `PUT` | `/api/model-providers` | Replace validated provider catalog |
| `GET` | `/api/model-providers/inspection` | Inspect configured endpoints/models |
| `GET` | `/api/machine-resources` | Get capacity, usage, and policy projection |
| `PUT` | `/api/machine-resources/policy` | Update resource admission policy |

## Status Semantics

Routes map domain outcomes instead of returning `200` for every result. Common meanings are:

| Status | Meaning |
| --- | --- |
| `200 OK` | Projection, accepted update, or idempotent successful result |
| `201 Created` | New durable record or completed candidate creation |
| `400 Bad Request` | Request body cannot be decoded |
| `404 Not Found` | Referenced project, work item, run, proposal, or case is absent |
| `409 Conflict` | Stale revision, busy worker, already-decided state, drift, or illegal current-state conflict |
| `422 Unprocessable Entity` | Decoded request violates a domain invariant |
| `429 Too Many Requests` | Resource or concurrency admission is blocked |
| `503 Service Unavailable` | Storage, model, telemetry, application, or verification dependency failed |

Read the structured response body for the domain status and diagnostic. Clients must not infer admission or completion from the HTTP class alone.

## Contract Change Checklist

1. Change the owning service result and backend DTO.
2. Update route decoding and status mapping.
3. Update `DesktopNetworkClient` DTOs and method.
4. Update the binder and projection where user-visible.
5. Add backend and frontend client tests.
6. Update this reference and the relevant user workflow.
