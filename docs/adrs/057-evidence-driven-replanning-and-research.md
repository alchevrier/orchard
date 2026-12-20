# ADR 057: Evidence-Driven Replanning and Research

## Status

Accepted

Accepted on 2026-12-15. Implementation is in progress under [Milestone 10.2.6](../../ROADMAP.md#milestone-1026-evidence-driven-replanning-and-research). Acceptance of this decision does not establish delivery or authorize a retry, network access, or a change to an admitted plan.

## Context

Project 53 passed its scaffold build and test discovery. Its initial file plan then prescribed a JPA repository and entity. Two application candidates failed compilation because Spring Data JPA and Jakarta Persistence were unavailable. Refreshing the compiler diagnostic left the worker with the same instruction to use JPA.

The compiler proved that those imports could not resolve in that build. It did not prove why, that adding a dependency was authorized, or that the user required JPA. The user required a service backed by H2 and Liquibase. Orchard must distinguish a required outcome from a proposed means of achieving it.

## Relationship to existing ADRs

ADR 057 defines the decision **between receiving evidence and assigning the next piece of work**. It does not replace the Attention compiler, work-package admission, or acceptance gates. The links below distinguish accepted decisions from related proposals; referring to a proposal does not adopt it.

| Decision point | Accepted foundation | Related proposals | What ADR 057 adds |
| --- | --- | --- | --- |
| What must remain true? | [038: Product Genesis](038-guided-product-genesis.md), [034: Requirement and design authority](034-requirement-authority-and-design-admission.md) | [044: Objective conductor](044-durable-multi-objective-conversational-conductor.md), [050: Purpose and completion](050-purpose-compiled-completion-and-skills.md#claim-and-evidence-semantics) | Distinguish the user's outcome from a planner's implementation choice. Derive a temporary worker objective from an open claim, not a new product requirement. |
| What do we know about this target? | [024: Admission and recall](024-workflow-admission-and-episodic-recall.md), [054: Commit-pinned intelligence](054-commit-pinned-repository-intelligence-manifests.md) | [055: Coordinate admission](055-coordinate-aware-work-definition-admission.md#admission-rules), [056: Context quality](056-quality-governed-model-context-compilation.md) | Check whether retrieved evidence actually covers the selected environment and question. Identify the smallest missing observation. |
| Which check may run? | [037: Toolchain policy](037-declarative-toolchain-policy-packs.md) | [050: Purpose-driven skills](050-purpose-compiled-completion-and-skills.md#purpose-driven-skills), [051: Retry admission](051-resource-bounded-persistence-and-stop-authority.md#retry-admission) | Choose reuse, an authorized local probe, bounded public research, or a stop. A capability question is not permission to execute a command. |
| What changes after a failure? | [046: Executable work packages](046-executable-work-packages-and-persistent-coding.md) | [047: Corrective lineage](047-pr-centered-multi-actor-delivery.md), [048: Frame lifecycle](048-deterministic-attention-compilation.md#lifecycle-and-evidence), [049: Repair limits](049-attention-layer-definition.md#deterministic-compilation-and-repair) | Trace the contradiction to the affected dependency and its owner. Distinguish repair within scope from a successor plan, design, or definition. |
| Who can initiate the next action? | [052: Pilot surface](052-ai-operator-pilot-surface.md), [053: Operation modes](053-piloted-and-autonomous-operation-modes.md) | [051: Persistence and stops](051-resource-bounded-persistence-and-stop-authority.md#attention-and-evidence-integration) | Expose the same evidence-based decision to the pilot and scheduler. Neither a refreshed frame nor a new observation grants another attempt. |
| Is the outcome satisfied? | [035: Acceptance gates](035-contract-compiled-acceptance-gates.md) | [050: Completion discipline](050-purpose-compiled-completion-and-skills.md#completion-state-discipline) | Reevaluate remaining obligations after success as well as failure. Route sufficient evidence to acceptance; never turn research into proof of delivery. |

### Trace through the current implementation

1. **Observe.** [WorkspaceStore](../../backend/src/main/kotlin/com/orchard/backend/workspace/WorkspaceStore.kt) records workflow evidence. The [Gradle scaffold probe](../../backend/src/main/kotlin/com/orchard/backend/agent/GradleScaffoldCompileProbe.kt) and [Spring Boot research](../../backend/src/main/kotlin/com/orchard/backend/conversation/SpringBootBuildResearch.kt) illustrate two different sources: execution on a candidate and published compatibility information.
2. **Focus.** [Scaffold Attention](../../backend/src/main/kotlin/com/orchard/backend/attention/GreenfieldBuildAttention.kt) and [coding Attention](../../backend/src/main/kotlin/com/orchard/backend/attention/AttentionFrame.kt) have distinct inputs. The [dependency graph](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/AttentionDependencyGraph.kt) connects operation orders and their prerequisites to scoped claims, evidence and admitted criterion indexes. A coding frame projects only the active operations and their transitive prerequisites. Dependencies do not widen mutation authority.
3. **Reevaluate (partial, criteria 3, 5, 6 and 12).** The [coding worker](../../backend/src/main/kotlin/com/orchard/backend/agent/CodingWorkerService.kt) evaluates declared packages, repeated compiler findings and verified discovery calls. A contradicted choice suspends its dependents but only the directly contradicted instructions enter the proposed edit scope. Explicit requirement conflicts go to owner review. Missing, stale or conflicting observations require investigation. The scaffold research gate checks publication and target compatibility separately; neither establishes compilation. Keep the existing [persistence decision](../../autopilot/execution-history/src/jvmMain/kotlin/com/orchard/backend/attention/ResourceBoundedPersistence.kt) and [pilot projection](../../backend/src/main/kotlin/com/orchard/backend/pilot/PilotService.kt) as authority, not the graph.
4. **Resume under the right authority.** An ordinary implementation defect stays in the existing package lineage under ADR 046. A changed design goes through admission before [package invalidation](../../backend/src/main/kotlin/com/orchard/backend/agent/WorkPackageDesignInvalidationService.kt). If the pinned work definition itself must change, follow the [successor-definition pattern proposed by ADR 055](055-coordinate-aware-work-definition-admission.md#workflow-and-successor-semantics): admit a new revision and run linked to the original. Do not rewrite the started run's contract.

**Project 53, run 36:** the compiler rejected the JPA imports, but the admitted file definition explicitly requested JPA. Proposal 30 came from the earlier specialized recovery. It is not proof of graph-driven discovery, application delivery or acceptance. The successor must still prove the original H2, Liquibase, and HTTP requirements.

## Decision

### Governing invariant: Attention drives decisions and model scope

**Orchard learns through evidence, reasons through Attention, and uses models to resolve bounded uncertainty.**

[Proposed ADR 058](058-reasoning-and-bounded-inference.md) describes how Reasoning compares possible responses using this graph. It does not change the accepted evidence, admission or retry rules below.

Attention is the dependency graph from which Orchard derives the next objective, not just a way to package context after choosing an action. Every investigation, repair, replan, verification or stop must trace back to an admitted outcome, the relevant project context and the current evidence. Attention determines what is needed; admission, policy and remaining budget determine what is permitted.

1. **Derive the question before selecting a method.** Trace an outcome to the operations and assumptions it depends on. Use pinned project observations to identify what must be true and what would disprove it. A repository file can suggest a tool; it does not establish how to use it. A reader registry describes available methods, not the limits of what Orchard can ask.
2. **Separate known facts from open questions.** Reuse applicable evidence. If an authorized procedure can resolve the gap, execute it without asking a model to rediscover it. If no method is known, retain the question and derive an investigation objective or report the precise blocker. An absent reader is not a contradicted capability.
3. **Define the model's assignment from the gap.** Provide the relevant obligations, verified facts and sources, remaining uncertainty, allowed scope, and what observation would settle it. Ask only for the missing hypothesis, procedure or edit. Do not assume the model knows a particular tool or release. A proposed procedure grants no execution authority and a model answer is not verification.
4. **Reevaluate before dispatch.** Link the observation to its claim, refresh affected dependents and retire obsolete assignments. If the question is resolved, do not repeat the model call. If all required claims are satisfied, route to acceptance rather than inventing more work.

### Security and simplicity are default Attention obligations

Security is a first-class acceptance condition for every project and revision, from Genesis through maintenance. Each Attention Frame must trace applicable security obligations to the project's threat model: assets, actors, trust boundaries, intended deployment and required protections. Carry unresolved obligations forward explicitly. Passing functional checks cannot discharge them.

Derive obligations from first principles even without published advisories. Use CWE categories to inform review and versioned vendor advisories and CVE records as additional evidence, not as a substitute for reasoning. Record source, applicability and freshness. No matching advisory is not proof of safety. New or superseded evidence must reopen affected decisions after delivery without invalidating unrelated knowledge or granting authority to change a deployment.

Assume adaptive, LLM-assisted adversaries. Apply this to Orchard itself, including its knowledge and execution paths, and to the software it designs, codes and reviews. Untrusted material can suggest a question but cannot change the objective, grant permission or certify its own answer. Enforce authority outside the model, including on retries and when reusing knowledge.

Before coding or review, trace each affected operation from its inputs to its effects. Identify who controls each input, whose privileges the operation uses, what it can read or change, and what must remain true on denial or failure. Prefer removing an unnecessary operation, dependency or privilege over adding controls around it. Simplicity never justifies removing a required protection.

Follow each consequential assumption down to the layer that enforces it. Distinguish Orchard's host, the worker environment and the delivered runtime. For example, a file-write decision can depend on the effective OS identity, directory ownership, filesystem semantics, link handling and mount permissions. A path string, an OS name or a successful write alone cannot establish confinement. Obtain only relevant, authorized observations. If an essential fact is unavailable, block the dependent action and state what would resolve it.

Carry these obligations into the coding assignment and review them independently against the actual change. Require evidence that the intended action works and that denied or failed actions leave protected state intact. Reopen affected decisions when the enforcing environment, permissions or trust boundary changes, even if source hashes have not changed.

**Sequence 1.8–1.13 implementation boundary.** [Outcome Attention](../../backend/src/main/kotlin/com/orchard/backend/attention/OutcomeAttention.kt) projects admitted criteria, design assumptions, security impact and failure modes into the existing analysis and coding frames. Genesis path ownership identifies affected components. A shared requirement can suggest impact without an import; a declared dependency raises separate questions about authority and necessity. The audience is context, not authorization. Each open hypothesis identifies supporting and refuting observations. These are evidence requirements, not executed checks, and they grant no additional actions.

Before coding inference Orchard compares the work package's actions and paths to active plan operations and protects read-only evidence. A narrowed correction drops unused actions. Frame verification recomputes the obligations rather than trusting a rehashed projection. These controls cover Orchard's edit authority, not the delivered application's runtime permissions. Independent semantic observations, operational threat-model acceptance and post-delivery reevaluation remain open.

**Step 1.14: environmental reasoning for planned edits.** [Environment Attention](../../backend/src/main/kotlin/com/orchard/backend/attention/EnvironmentAttention.kt) separates host platform, worker filesystem access and delivered runtime. The local gateway checks active operations without writing probe files. It checks directory traversal, destination type and existence, source access, and the containing directory and filesystem needed for replacement or creation. Where available, file identity and POSIX ownership, group and permissions contribute to per-operation fingerprints. The model receives an aggregate reference, not raw filesystem identities. Missing observations do not establish access.

[Runtime Attention](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/RuntimeAttention.kt) follows the affected outcome, component crossings, design security and failure modes into candidate review. A worker freezes these obligations with the candidate. Review can challenge the implementation but cannot certify its deployment. The controlled evaluator requires distinct allow, denial and failure observations for each obligation on the same revision, artifact, instance, policy and applicable environment. A changed observation basis reopens the affected obligation. This is an evidence contract, not a deployed collector: actual runtime identity, isolation, storage, connectivity and resource behavior remain unverified.

**Step 1.15 (partial):** analysis and planned coding assignments refer to zero-based indexes in the canonical outcome projection rather than repeating hypotheses. Runtime obligations constrain the proposal but are not delegated as verification tasks. Relationship questions require pinned endpoints. Automated integration review receives the unresolved runtime question; an already recorded or retired review is withheld on recheck after resource admission. General semantic resolution of outcome hypotheses is still outstanding.

Two independent evidence paths narrow the assignment:

- For compliant read-only files, compare regular-file Git modes and blob IDs at the admitted base and current revision. A match retires only the preservation question, never the read-only constraint. Missing or ambiguous entries stop coding; a changed entry contradicts preservation. Recheck the candidate commit independently of reported edits before submitting verification evidence. The candidate records a digest of the comparison, not proof of behavior or filesystem confinement.
- Company audit projects trusted worker observations for the same delivery contract, run, plan, revision, claim, evidence kind and command. An absence control alone cannot establish the outcome. Conflicting check results remain unresolved. Reviewers assess the gap between observed checks and the admitted behavior rather than guessing check results. Recheck this projection before spending audit retry authority. No result replaces independent review, authorizes simplification or establishes runtime safety.

[Shared hypothesis resolution](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/HypothesisResolution.kt) uses the Attention dependency graph for outcome, procedure authorization and runtime questions. A check binds the full prediction, supporting and refuting observations, relevant input identity, condition, evidence kind and observation method. Independently required controls cannot share one supporting receipt. A changed method reopens that control; changing the hypothesis or its input basis invalidates all its controls. Suspended consumers keep their own matching evidence and do not generate redundant questions. Collectors remain responsible for authority, provenance and freshness; a claim match alone cannot authenticate an observation.

Controlled tests replay retained facts for unfamiliar controls and reload a supplied verification policy from disk without asking a model. This proves scoped reuse, not autonomous acquisition of the policy or successful execution of an unfamiliar tool.

The worker refreshes evidence before inference and again before applying the proposal. A permission-only change can invalidate an assignment without a Git change. The graph identifies affected operations and their consumers; a stale batch is withheld as a unit. These observations are not an atomic confinement guarantee, and they never certify the deployed artifact. Runtime permissions, behavioral controls and post-delivery changes require separate evidence.

### Define the capability contract before the first adapter

The planner asks what the target environment can do, not which command to run. Define the following records and their semantics before implementing Gradle discovery. As in [ADR 050](050-purpose-compiled-completion-and-skills.md), the required capability is independent of the skill or adapter that establishes it.

| Record | Shared contract |
| --- | --- |
| Capability question | Identify the claim or dependency edge, required operation, target scope, and observable condition that would support or contradict it. |
| Probe proposal | Name a registered adapter and versioned method, required inputs, expected observations, cost, and side effects including network access. A proposal is not permission to run. |
| Observation | Bind the question and method to the relevant environment fingerprint, source or command, revision where applicable, observation time, output hash, and measured facts. Keep failure to run distinct from a negative finding. |
| Capability decision | Orchard records `SUPPORTED`, `CONTRADICTED`, or `UNRESOLVED`, the evidence references, applicability limits, and any verified usage guidance. |

Adapters discover ecosystem-specific inputs, propose bounded checks, execute authorized methods, and interpret native output into observations. Orchard owns probe admission, budgets, evidence reuse, dependency traversal, Attention refresh, replanning, and acceptance. An adapter cannot grant a retry or change the objective. If no adapter can answer a question, record `UNRESOLVED` and identify the missing capability; do not infer incompatibility.

Describe each build target independently: build tool, source languages, compiler or interpreter, target platform, and runtime where applicable. A build tool does not identify a language, and a project may contain multiple targets or languages. For example, Maven can build Java and Kotlin together, and Java can be built by Maven or Gradle. A Makefile alone establishes neither C nor the compiler in use. Resolve the inputs relevant to each question from admitted constraints and observed configuration. Select a method by the capability it can establish for that target, not by a fixed list of tool/language pairs. Toolchain policy controls which commands may run; matching a profile does not prove a capability.

**Implemented evidence routing.** [BuildCapabilities](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/BuildCapabilities.kt) selects a single registered reader by target, language, operation and scope. Source questions require a unique match on observed roots and source suffixes. A question binds only the selected language's toolchain, not unrelated sibling languages. Missing or ambiguous matches, stale observations and incomplete negative evidence remain `UNRESOLVED`. Availability, invocation and invocation without a provider are separate questions. The latter two must cite the same trial to establish an omission comparison.

File planning, worker Attention and successor checks use this routing for the Gradle Java adapter. [Contract tests](../../backend/src/test/kotlin/com/orchard/backend/attention/CapabilityDecisionTest.kt) use fixture observations for mixed Java/Kotlin, Python and C++ targets. Selecting an evidence reader does not run a tool, install an adapter or extend scaffold support. Generalizing collection and execution beyond the reference adapter remains separate work.

**Sequence 1 reassessment (open).** The [Gradle receipt](../../backend/src/main/kotlin/com/orchard/backend/engineering/GradleEvidence.kt) constructs a Java target and registers three evidence readers. The [file planner](../../backend/src/main/kotlin/com/orchard/backend/agent/DefinitionIntelligenceService.kt) already knows to ask for Java packages and typed calls. The fixtures supply their targets and questions. These paths demonstrate evidence selection, not independent derivation of the question or the model's assignment. Priority 1 owns deriving and revisiting that gap; Priority 2 owns acquiring and retaining a new procedure.

[Verification Attention](../../backend/src/main/kotlin/com/orchard/backend/attention/VerificationAttention.kt) derives one class of question before coding: which required automated checks lack an authorized procedure? It uses the admitted evidence contract, pinned revision and affected paths, reporting available hashes for up to four source anchors. The unfamiliar-project fixture supplies no reader or question. Changing one policy command reopens only the corresponding claim on the same plan and revision. The coding model receives known check kinds and policy identity, not responsibility for running checks. Legacy planless runs may still collect partial evidence when acceptance lacks a method; this does not satisfy acceptance.

[Repository relationship Attention](../../backend/src/main/kotlin/com/orchard/backend/attention/RepositoryRelationshipAttention.kt) derives a second class of question before repository analysis. It considers exact quoted paths and incoming or outgoing graph relationships between already supplied sources, rooted in the admitted analysis scope. The relation need not belong to a known technology or predicate catalog. Neither a mention nor an imported edge proves runtime behavior. Orchard checks both endpoints against pinned Git blobs before asking the analyst what constraint, if any, follows for the outcome. Missing evidence blocks inference; resolving that block still requires normal retry authority. A relationship never grants edit authority.

The execution plan retains the observed pairs. An unrelated commit can preserve the plan; changed endpoints invalidate reuse. Controlled tests cover a previously unknown relation, two independent pairs, stale evidence, and real Git replay with a scripted analyst. This does not establish independent verification of the analyst's interpretation or discovery of arbitrary implicit dependencies.

For example, “Can this component use API X?” may require a compile probe against a Gradle module's resolved classpath or an import and signature check in a selected Python environment. Each adapter declares which inputs affect its result and what its method proves. A successful Python import alone cannot establish that a particular call works. Neither ecosystem requires a branch in the planner.

Reuse an observation only when its scope, relevant inputs, method version, and freshness still match. A toolchain-level observation may be reusable across projects; a project's resolved dependencies are not established by a matching toolchain version. Preserve the original evidence when invalidating a cached decision.

### Decide whether to research while compiling Attention

For each consequential dependency, Orchard records the question, target version and configuration, evidence considered, selected action, and reason. Supply the worker with the applicable findings, their sources, and any remaining uncertainty, not the entire retrieval history.

1. **Check local knowledge first.** Look for matching verification receipts, prior probes, and versioned sources in local memory or the retrieval index (RAG). Resolve retrieved passages to their original sources. Reuse sufficient, applicable evidence without another lookup. A verified contradiction calls for repair or replanning, not a search for a more agreeable answer.
2. **Check coverage, not just recency.** Compare the target release date, when known, with the publication or revision date and stated version coverage of each source. Keep these separate from observation time and index ingestion time. If the release postdates known source coverage or the model's known cutoff, flag the gap. Neither a newer model nor a recently rebuilt index proves support. Unknown dates do not invalidate a direct observation of the exact artifact.
3. **Resolve the narrowest gap.** If evidence is missing, stale, or conflicting, prefer a local probe. Consult approved external sources only if needed and permitted. Otherwise mark the question unresolved. Refresh dependent Attention when the decision changes.

For example, a Gradle 8 guide indexed today cannot establish Gradle 9 behavior. A prior successful probe of the exact Gradle 9 distribution, plugin, DSL, and JDK configuration can answer the same API question even for an older model. It cannot prove that today's application works.

For Project 53, keep reusable tool guidance separate from release evidence. Link the Gradle build, executed tests, coverage, and in-process H2 migration checks to the candidate revision. Link the local Podman image digest to the built artifact, and bind container inspection and `curl` responses to the running instance of that image. An integration test's in-memory H2 database is not the running container's database. Recheck live behavior after replacement or restart rather than replaying cached success.

### Establish how people will use the delivered product

Before selecting a stack, establish the intended deployment in the user's terms. Ask only consequential questions the objective does not already answer: Who should be able to use it? From which devices or locations? What information must stay private or survive a restart? Who can make changes, and what should happen if an update fails? Explain the practical differences in access, cost, and responsibility rather than asking the user to choose infrastructure or a security framework.

Record the answers, proposed defaults, and unresolved decisions as separate inputs to the dependency graph. For example, "only on my laptop" and "my team can use it from home" imply different reachability, identity, data protection, and recovery requirements. A local preview does not imply permission to publish, provision paid resources, or transfer data. Block only decisions that depend on unresolved requirements.

Apply [ADR 049](049-attention-layer-definition.md) and [ADR 050](050-purpose-compiled-completion-and-skills.md) to the product being built, not just to Orchard's own hosting. Derive trust boundaries, permitted actions, runtime privileges, data lifetime, and recovery obligations from the intended use. Link each obligation to design decisions, coding instructions, and executable checks before dispatch. When the deployment target changes, revisit those links even if the application source has not changed.

| Boundary | Defensive coding rule | Required behavioral evidence |
| --- | --- | --- |
| Caller to protected operation | Deny by default. Check the caller's permission for the requested resource and action; network location alone grants no access. | An authorized action succeeds. An unauthorized action is denied without exposing protected data or changing state. |
| External input to application state | Validate shape, size, and allowed values at the boundary. Return safe errors without disclosing sensitive data. | Invalid and oversized inputs produce the specified error without partial writes or sensitive output. |
| Model output to tools and data | Treat generated actions and retrieved content as untrusted proposals. Enforce typed inputs, least privilege, and approval outside the model. | An allowed action succeeds; an out-of-scope proposal or unavailable authorization cannot cause a side effect. |
| Application to runtime dependencies | Do not silently widen access or fall back to unsafe configuration when a dependency is unavailable. | Exercise the relevant failure and recovery paths, including restart and data retention where required. |

These are baseline coding expectations at applicable boundaries, not a prescription to add a login service to every local tool. Require executed positive, denial, and failure-path tests for each applicable rule. Coverage percentages alone cannot show that a denied operation left state unchanged.

Keep **built**, **verified for the intended target**, and **deployed** distinct. Show the user where the product runs, who can reach it, how to start and stop it, what happens to their data, and how to recover or roll back. For an authorized deployment, verify the running release at the intended access boundary. Otherwise state what remains unverified and who must authorize the next action.

### Research before committing to a plan

Start with the admitted objective, not a preferred implementation. Identify questions whose answers could change feasibility, design, scope, or verification. Reuse applicable observations before requesting a probe. If nothing consequential is unknown, proceed without a research call.

1. **Before planning**, distinguish user requirements from implementation choices. Give the planner evidence of available capabilities and explicitly mark unknowns. If no scaffold exists yet, record what must be checked once it does; do not claim a proposed dependency is installed.
2. **Before implementation**, check the draft's consequential assumptions against the actual target. Link each to supporting evidence in Attention. If an assumption is contradicted or unresolved, revise the draft, request an authorized probe, or block only the dependent work. Do not dispatch a worker on a guess.
3. **After verification**, revisit only the assumptions affected by new evidence. Reuse the same research rules and cumulative budget rather than restarting discovery.

### Propose and challenge the dependency graph

Before plan admission, the planning model submits a dependency graph connecting each required outcome to its proposed implementation, prerequisites, and verification checks. An edge `A requires B` means that A, **as proposed**, cannot work without B. Mark whether the dependency comes from the objective or from a design choice. This is not a dump of every transitive library.

The model must challenge each consequential edge: could the outcome still be achieved without this choice? What observation would disprove the prerequisite or show that the proposed check misses the behavior? Name the smallest distinguishing check and an alternative where one exists. Orchard matches the challenge to applicable evidence or runs an authorized probe. Model agreement is not evidence.

| Project 53 dependency | Challenge | Deciding evidence |
| --- | --- | --- |
| Read stored content via a JPA repository → Spring Data JPA and Jakarta Persistence | Does the objective require JPA, or could a JDBC implementation satisfy it? | Check the application's resolved compile classpath and verify the selected API. H2 alone proves neither approach is wired. |
| Verify HTTP behavior via `./gradlew test` → the integration test is included | Could the command pass while skipping `src/integrationTest`? | Inspect source sets and task inputs before coding; require an executed report for the exact suite afterward. |

Orchard records each challenged edge as supported, contradicted, or unresolved, with evidence references or the missing observation. Only supported prerequisites can justify dispatch. When evidence changes, follow the edges back to the operations that depend on it. For example, rejecting JPA reopens the persistence choice, not the required H2 migration or HTTP contract.

Challenge **availability**, **applicability** and **necessity** independently. A tool being installed does not mean it suits the target or adds a capability the outcome needs. Evidence that an existing capability already satisfies an obligation challenges the additional design choice, not the obligation. Discovery proposes candidate checks; only their verified observations count. Invalidation changes the applicability of a historical frame, never its contents.

For new inspected main Java file plans, each declared package needs a purpose, an admitted criterion, a predicted loss and a typed call. These are hypotheses. The [offline control](../../backend/src/main/resources/verification/gradle-omission.init.gradle) compiles the same disposable call without the jars providing that package. A passing baseline and passing control contradict necessity for that call. A failing control supports dependence on those providers only for a direct type reference; otherwise the cause remains unresolved. Neither result proves the product needs a technology or that the call satisfies the criterion.

The planner evaluates the recorded comparison before proposing a definition. Admission and coding reuse observations only for the same inspection, method, path, package and call. The graph selects a direct blocking requirement, its evidence and the affected orders. A rejected draft's objective is distinct from the source run's objective; neither grants execution. Historical proposals keep their original evidence, not synthetic comparisons.

**Outcome counterexamples.** A [purpose claim](../../governance/company-authority/src/jvmMain/kotlin/com/orchard/backend/attention/PurposeContracts.kt) can specify a capability and a separate verification method for its absence. The [authority](../../backend/src/main/kotlin/com/orchard/backend/attention/PurposeCompletion.kt) links the outcome and absence evidence at the claim's observation boundary. Both must pass in the same project, run and revision, and the claim must be accepted after the pair is linked. The planning and coding graphs match the exact criterion description, verification method, capability, Genesis and pinned revision.

Seek the simplest verified solution that preserves every applicable dimension of the admitted objective. For an operation, use its projected criterion indexes (all admitted criteria if unspecified), not just the criterion cited by the proposed dependency. Partial evidence identifies the next unverified criterion. Results from disjoint runs do not establish one alternative satisfying all checks. Only reviewed coverage in a common run challenges the choice at the outcome level. This can require replanning even when the selected implementation needs the provider. It cannot remove an explicit requirement, authorize deletion or establish redundancy for unrelated operations.

**Worker capture.** When a greenfield worker records a single verification matching an existing purpose control by kind and exact command, Orchard evaluates all matching claims together against the previous observations for that plan, run and revision. Each affected observation, graph transition and objective is stored in the same workflow event as the evidence. Checks can arrive in either order. Public submissions, source diffs and aggregate results cannot create automatic pairs. Missing or failed checks identify the next check; a passing pair still needs subsequent review. A later conflicting control reopens investigation without rewriting the review or granting a coding retry. A candidate observation does not prove behavior at the scaffold revision. Replaying history does not append another link or execute a command.

**Delivery authority.** At greenfield run creation Orchard compiles a purpose contract from admitted Genesis, definition and design and pins its hash. Optional blueprint `absenceChecks` designate separate, already listed commands. They remain automated design gates, not substitutes for product checks. Missing or ambiguous controls stay unverified. A review binds the exact successful pair on one plan, run and revision; it neither establishes project completion nor authorizes an edit, retry or new command.

**Decision trace.** Local planner checks compare prior and observed trials. Research and discovery compare a scoped unanswered question with its result. Review compares the graph before and after the decision. Transitions identify projection hashes and changed orders. Contradicted availability, applicability and necessity respectively suggest `RESTORE_CAPABILITY`, `REVISE_IMPLEMENTATION` and `SIMPLIFY` for choices. Mandatory contradictions require `OWNER_REVIEW`; unresolved dimensions require `INVESTIGATE`. The pilot and worker suppress stale coding dispatch even when the candidate has moved beyond the analysis base.

**Scaffold repair.** A failed task and missing Gradle API identify a linkage failure, not the calling plugin. Without an applicable research target, Orchard passes these facts directly to the repair turn. The opt-in Spring Boot adapter checks publication and documented target support only. Neither the prompt nor admission prescribes a database driver, migration starter, container, packaging task or test engine. Syntax and release checks constrain proposals; Gradle and application checks decide whether the proposed wiring works.

[Graph tests](../../backend/src/test/kotlin/com/orchard/backend/attention/AttentionFrameTest.kt) cover selective invalidation. [Workflow fixtures](../../backend/src/test/kotlin/com/orchard/backend/conversation/ProjectSetupWorkflowTest.kt) take two isolated successors through admission, coding, Git commits and Gradle/JUnit verification. One removes a compile-only reference, preserves the original test content and reruns the behavior and runtime isolation checks. The other starts with simulated missing-package failures, then uses real compiler trials to reject an invalid call and verify its replacement. Model responses are scripted. These tests establish neither global minimality nor live delivery. Alternative environment provisioning and both live gates remain open.

### Reevaluate on evidence, not on the next worker request

When Orchard records a new observation, it reevaluates the affected claims and their dependents against the admitted product objective. This applies to successful checks, failures, and research findings. Do not wait for a worker to request another task. Record which observation triggered the decision, what changed, and which obligations remain open.

If work remains, derive the smallest next objective for the responsible role. Include the parent claim, triggering evidence, desired outcome, allowed scope, and check that would establish success. Supersede obsolete assignments before compiling fresh Attention. A worker objective describes the next result to obtain; it neither changes the user's objective nor grants execution authority.

For Project 53, a missing JPA package first raises a question about the resolved classpath. If inspection confirms the admitted design depends on an unavailable library, the planner's objective becomes finding a supported way to read the stored content. Only after successor admission does the coding worker receive an implementation objective. A passing build moves evaluation to outstanding checks, not another code generation attempt.

If an authorized tool can answer the next question, use it without a model call. If all required claims are satisfied, route the evidence to acceptance. If no permitted action remains, report the blocker. Replaying an observation must not duplicate an assignment, consume another retry, or reopen an accepted claim without a change in applicability.

### Trace decisions and measure operator intervention

Extend [ADR 044's intervention report](044-durable-multi-objective-conversational-conductor.md#acceptance-evidence) and [ADR 056's context diagnostics](056-quality-governed-model-context-compilation.md#6-quality-and-capacity-diagnostics). Correlate existing [model execution observations](../../knowledge/model-evidence/src/jvmMain/kotlin/com/orchard/backend/workspace/ModelExperienceStore.kt) with the objective, run, attempt, plan and frame hashes, candidate revision, and resulting evidence IDs. Link each successor to the observation that triggered it. Do not create a parallel execution log.

| Question | What the trace must show |
| --- | --- |
| Did we give the worker a solvable task? | The assigned outcome, applicable constraints, evidence references actually supplied after compaction, and missing, stale, or conflicting inputs. Distinguish evidence present in storage from evidence delivered to the model. |
| What did the model propose and why? | A concise structured decision summary: proposed action, supporting evidence IDs, unresolved assumptions, and the check expected to confirm or refute it. Link the actual proposal or diff separately. This is a stated rationale, not private reasoning or proof. |
| Did it work? | Record schema validity, scope admission, and the observed check result separately. Compare the expected result with the receipt and show why Orchard continued, replanned, stopped, or requested authority. |

Orchard validates cited IDs against the supplied evidence. Mark missing or unsupported rationale explicitly; never invent an explanation for a prior invocation. A hash identifies an artifact but does not explain its contents. Use bounded, redacted summaries and access-controlled references rather than logging raw prompts, credentials, or private reasoning. Trace collection must not require a second inference call.

For each objective, distinguish routine pilot dispatch, required approvals or user decisions, and **corrective interventions** where a human or external assistant diagnosed a failure, supplied missing knowledge, edited a candidate, or changed Orchard to unblock it. Record the actor, reason, affected attempt, and outcome. Report each category separately alongside elapsed time, model calls, retries, and verified outcomes. Count external assistant rescues even when the API actor is `HUMAN`; mark unattributed history unknown, not zero.

For Project 53, distinguish “the planner prescribed JPA,” “the compiler rejected the imports,” and “the worker still received the JPA mandate.” The trace should show where the contradiction first became visible and whether Orchard routed it to the owner without someone relaying the error. A repeated failure alone cannot explain what the model knew.

### Let the pilot choose how much trace to read

Extend the [ADR 052 pilot surface](052-ai-operator-pilot-surface.md) with progressive disclosure. The caller selects a read-only projection per request, not a logging level for the whole company. Orchard filters before serialization, so an external pilot does not pay to ingest details it will discard. The selection changes neither worker Attention nor what Orchard records, verifies, or authorizes.

| Proposed level | What the caller receives |
| --- | --- |
| `COMPACT` (default) | Scoped objective and run IDs, operation mode, state, material change or blocker, missing evidence, retry and stop constraints, authorized actions with exact request details, prohibitions, and a trace reference. No transcript or raw tool output. |
| `DECISION` | Compact state plus the selected decision's worker objective, concise rationale, evidence references, expected versus observed result, and why Orchard chose the next action. |
| `DIAGNOSTIC` | Decision detail plus bounded, redacted excerpts, input omissions, validation diagnostics, and model, token, and latency accounting for the selected attempt. Larger artifacts require separate authorized retrieval. |

For example, a pilot seeing a repeated compile failure can expand only the decision that retained JPA, then inspect that attempt's supplied evidence if needed. Return to compact reads afterward. A higher detail level never grants access to restricted records.

Use a stable revision reference for follow-up reads. On an unchanged scoped status, allow an unchanged response instead of replaying the trace. On change, return the current decision and action constraints, not an accumulated transcript. Never truncate an action payload or hide a stop to meet a size budget. If essential authority cannot fit, require a narrower read before acting. Expanding a historical decision does not revive its actions.

Measure serialized bytes per response and cumulative input tokens across pilot reads separately from worker inference. Name the tokenizer when available; label estimates and unknowns. Compare matched pilot sessions including follow-up reads, not just the first response. Rendering a trace is deterministic and does not invoke a model.

### Show the pilot where to look first

Include a small, read-only scorecard in `COMPACT`. Derive it from the current run's recorded decisions and checks without another model call. Lead with the blocking observation, then show the strongest related discrepancy and the missing evidence needed to distinguish possible causes. Link each signal to a scoped trace. Keep a suggested investigation separate from the actions Orchard actually authorizes.

For example, a retrospective view of Project 53, run 36, after two application builds:

| Dimension | Signal | Next detail to inspect |
| --- | --- | --- |
| Execution | 0 of 2 application builds passed; both failed compiling JPA imports. | Compiler receipts for the two candidates. |
| Planning | The file plan specifies JPA, but the compiler could not resolve it. | Compare the persistence operations with the resolved compile classpath. |
| Attention | Unknown whether the conflicting instruction and diagnostic both reached the worker. | Inspect the delivered input references, not just the stored plan. |
| Recovery | The same unresolved dependency persisted after one correction. | Inspect the retry decision and what changed between attempts. |

Count distinct terminal checks for the same scope and method, not pilot reads or replayed events. Show denominators and label unavailable evidence `UNKNOWN` and checks not yet reached `NOT_RUN`. A missing test result after compilation failed is not a failed test. Do not combine dimensions into an overall grade or infer a model defect from a compiler error. Scores cannot grant retries, change priorities, or satisfy acceptance.

### Preserve the basis for later diagnosis

Make each scorecard signal reproducible from the scoring rule version and the observations available at that decision. Link it to the exact Attention frame and delivered input references, worker proposal, intervention history, and verification result. Keep later evidence separate: a diagnosis must distinguish what Orchard knew then from what it learned afterward.

[Milestone 12.2](../../ROADMAP.md#milestone-122-evidence-derived-organizational-learning) can use these links to compare both successful and unsuccessful attempts. For example, compare the Gradle repair that passed after verified API guidance with the preceding failed repair: what evidence reached the worker, what changed in the edit, and which check passed? For repeated JPA failures, identify which instruction persisted despite contrary evidence. Report observations separately from hypotheses about causes. A single success does not establish a reusable rule.

The current milestone supplies traceable observations, not an automated retrospective or a mechanism for changing policy.

### Refresh affected Attention before dispatch

Link each implementation assumption to its source, owner, affected plan operations, and supporting observations. Record each new check against its claim, plan, candidate revision, toolchain, command, exit status, and output hash.

Before another model call, compare the observation with the active assumptions. Evict contradicted or stale assertions and derived instructions from active Attention, not from the audit history. Keep the contradiction visible as evidence. Preserve unrelated valid evidence, scope, and acceptance criteria. If an admitted instruction is contradicted, suspend the affected operation until its owner admits a successor; do not silently omit the instruction and execute the old plan.

| Finding | Next decision |
| --- | --- |
| A localized error has a known repair within the existing plan | Send the worker the exact diagnostic and relevant source, then rerun the failed check. |
| A dependency or API is uncertain | Ask the narrowest available tool a question that distinguishes the alternatives. |
| Evidence contradicts a planner-selected implementation | Return only the affected operations and their dependents to the planner. |
| A required constraint conflicts with the available build | Request a separately authorized build or design change, or report the conflict. |
| No permitted probe or materially different repair remains | Stop with the missing evidence or authority identified. |

### Research locally first

For a missing package, inspect the affected module's resolved compile or test classpath and dependency selection. Distinguish an absent artifact from a wrong configuration, failed resolution, or incompatible version. For a missing method, inspect the selected binary's signatures and, where necessary, compile a minimal example with the pinned toolchain. A Java signature alone does not establish Kotlin DSL behavior.

If local evidence is insufficient, policy may permit a bounded query to an approved public registry or version-specific official documentation. Public research is off by default. Only approved public identifiers may leave Orchard; never send repository content, internal coordinates, logs, prompts, or credentials. Do not follow model-supplied URLs or execute retrieved content. Record the question, source, version, observation time, content hash, applicability, and result. Treat inconclusive or conflicting results as unresolved. Recheck applicability when the toolchain, dependency selection, or source changes.

### Reference adapter: Gradle and the JDK

Before drafting build scripts, Orchard supplies the planner and worker with version-specific evidence of **how** to perform the required operations, not just a list of installed tools. Treat syntax recalled by a model as a hypothesis. Prefer a working example from the same configuration or a minimal probe using the pinned wrapper. Use matching official documentation under the research policy when local evidence cannot answer the question.

For Gradle, distinguish these relationships in the dependency graph:

| Question | Evidence to gather |
| --- | --- |
| Can this Gradle distribution run on the selected JVM? | Compare the pinned wrapper with the observed Gradle version and actual daemon JVM. A shell's `java -version` alone is insufficient. |
| Can this build configure its plugins and tasks? | Check plugin versions against Gradle and the runtime JVM. Verify the proposed DSL syntax, receiver and task configuration in the selected Kotlin or Groovy DSL. |
| Which Java features and APIs can the application use? | Observe the compiler selected for the relevant task and its effective release settings. A JDK 25 compiler with `--release 17` does not grant Java 25 platform APIs. A bytecode target alone does not restrict API use. |
| Can the output run where required? | Identify the test and application JVMs separately. Execute the relevant checks on the required runtime rather than inferring compatibility from compilation. |

For example, Project 53's Gradle 9.3 and JDK 25 combination did not make an older plugin's removed Gradle API available. Nor did Java reflection prove the correct Kotlin DSL expression. Keep the failed usage, observed alternative, and executable result linked to the versions and task that established them. Reuse that guidance only while its prerequisites still match. A change to the wrapper, plugin, DSL, or JDK selection triggers a fresh check of dependent guidance, not a wholesale loss of project knowledge.

### Admit a successor, not a fresh budget

The planner proposes a minimal change linked to the prior plan and the evidence that challenged it. Orchard verifies the unchanged objective, constraints, file ownership, checks, and current revision before admission. A worker cannot grant itself permission to edit a read-only build. If a build change is necessary, its owner must verify and promote it before dependent application work resumes.

- `RESTORE_CAPABILITY`: repeated missing-package failures and a matching inventory can trigger discovery of a supported alternative. A passing compiler trial permits drafting, not coding.
- `REVISE_IMPLEMENTATION`: if the compiler refutes a draft invocation, one bounded correction can use the independently compiled call on the same path and in the same package. A mandatory requirement cannot be dropped.
- `SIMPLIFY`: the project-scoped pilot can surface a review after delivery. One draft must remove the same optional prerequisite from **every direct consumer** in the admitted plan. The union of their criteria requires reviewed outcome and absence evidence on one run and revision. A missing dimension or disjoint successes require investigation. Downstream suspension does not grant edit authority.

The completed source must still be clean and current. After separate definition and design admission, the worker requests only the direct consumers and restores the other admitted files from the reviewed commit. Before accepting a Java simplification, Orchard compiles the candidate's main sources together without the jars providing the challenged package. Every revised path must participate. This disposable offline check uses the inspected toolchain and disables annotation processing. It neither edits the build nor replaces the original verification commands. In the two-file fixture, the original passes runtime isolation but fails this compilation; the successor passes both and the unchanged JUnit suite.

Recompile Attention from the admitted successor and current evidence. Reject stale proposals and invalidate only dependent results. Carry forward attempts, elapsed time, and research and inference costs across revisions and restarts. A different output hash or candidate alone does not make the same missing capability novel. Record why the next action could change the result, or stop before dispatch.

Apply the persistence rules proposed in [ADR 051](051-resource-bounded-persistence-and-stop-authority.md) under the initiation modes established by [ADR 053](053-piloted-and-autonomous-operation-modes.md). Both modes use the same decision predicates. Pilot status must expose the actual next action and its evidence basis, not offer a coding retry while replanning is required.

## Acceptance evidence

1. Replay two candidates with the same missing capability but different output hashes. The second observation cannot trigger an unchanged coding retry. Restart preserves the decision, history, and budget.
2. Demonstrate local resolution without network access, a version-matched public lookup under explicit policy, and a denied or inconclusive lookup that grants no edit or retry authority.
3. Demonstrate that a planner-selected dependency can be superseded but an explicit user requirement cannot. Reject stale successors, widened edits, and weakened checks.
4. On Project 53, preserve the failed receipts and link the successor to run 36. Show that the worker receives the revised instructions, not the contradicted JPA mandate. Use real Gradle results and executed test reports, not a dry run. Verify the empty-H2 Liquibase migration, exact `Hello World` seed at ID 1, HTTP 200 with that exact plain-text body, and 404 for a missing ID. Record build, unit, integration, and coverage evidence on one final revision. Do not infer a coverage threshold.
5. Separately demonstrate prevention on a fresh plan, without supplying prior failures. Show that missing dependencies and unwired test sources are identified before coding dispatch. Repeating the decision with applicable evidence performs no redundant lookup; changing the classpath refreshes only affected assumptions.
6. Inspect the proposed graph and its challenges. Show that a model's unsupported claim cannot satisfy an edge, that a failing prerequisite blocks its dependents, and that replacing a design choice preserves mandatory outcomes and their verification.
7. Give the planner an obsolete Gradle usage and a build whose compiler JDK differs from its target release. Show that Orchard supplies a verified, version-matched alternative before coding, rejects use of a newer platform API under the older release, and refreshes affected guidance when the toolchain changes. Record the actual JVMs and commands; a compatibility table alone is not a pass.
8. Run the same contract tests against Gradle and a minimal non-JVM fixture adapter. Demonstrate support, contradiction, an unavailable probe, and invalidation after a relevant input changes without modifying planner, Attention, or retry logic. Vary the language while keeping the build tool fixed and vice versa. On a mixed-language target, show that a successful probe for one language cannot satisfy an unverified claim for the other. The fixture tests extensibility, not production support for a second ecosystem.

   **Sequence 1 exit test:** Start with an admitted outcome and pinned unfamiliar project context, without supplying a capability question, preferred procedure or matching reader. Trace the inferred assumptions and unresolved claim to the exact bounded model input or policy stop. Supply independent resolving evidence and replay: the obsolete assignment must disappear without another model call. Change only a relevant input and show which question reopens and which unrelated evidence remains valid.

9. Compare local-only and shared deployment plans for the same product. Show that changing the audience refreshes affected trust boundaries, implementation instructions, and tests without silently authorizing deployment. Demonstrate a plain-language handoff that distinguishes a local preview from a running shared release.
10. Trace an applicable access rule and a model-proposed action from intended use through code to executed allow, deny, and failure-path tests. A skipped test, a denial with a side effect, or a passing build without target evidence cannot satisfy the corresponding claim.

11. Replay the same planning question with a newly indexed obsolete guide, then with an applicable local probe newer than the model's cutoff. Show why the first requires investigation and the second avoids it. Replace the running container and show that tool guidance remains reusable but the old HTTP observation cannot establish current behavior.

12. Trace a failed check, a resolving probe, and a successful repair through successive evaluations. Verify that each produces the appropriate next action, a stale worker objective cannot dispatch, and replay after restart creates no duplicate work. A final passing check routes to acceptance only when no required claim remains open.

13. Compare matched runs of the same failure with the same objective, model profile, authority, and checks. Show the delivered inputs, proposed action, verification outcome, and next decision. Demonstrate fewer corrective interventions without skipping required approvals, weakening checks, or counting a stalled run as a success. If historical attribution is incomplete, establish an instrumented baseline before claiming improvement.

14. Drive the same recorded workflow through compact and expanded pilot views. Verify identical current authority, blockers and stop decisions, no replay of stale actions, and no change to stored evidence or worker inputs. Demonstrate lower cumulative pilot input for routine operation with compact reads, including one targeted diagnostic expansion. Confirm unauthorized detail stays unavailable at every level.

15. Replay the two failed application builds in run 36. From compact status alone, identify the repeated compile failure and conflicting plan requirement, distinguish unavailable input evidence from unexecuted tests, and locate the relevant trace. Repeated reads must not change counts or authority.

### Live acceptance gates

Both gates are required. They specify how to demonstrate the existing criteria, not additional authority to run a model, admit a proposal or deploy. Orchard must plan, implement and verify the work. Manual application fixes, scripted model responses, compiler fixtures and read-only replay cannot close either gate.

| Gate | Live demonstration | Evidence required to close |
| --- | --- | --- |
| Recovery (criteria 3, 4, 12, 15) | Resume Project 53 through an admitted successor of run 36. Preserve failed build evidence 414 and 416 and the cumulative budget. | Link the source plan, admitted successor, actual worker Attention and final revision to every result in criterion 4. Proposal 30 alone proves neither delivery nor generic discovery. |
| Prevention (criteria 5, 6, 12) | Start a separate project from an admitted description with an unfamiliar dependency decision. Supply no Project 53 history, preferred replacement or prewritten solution. | Show the pre-dispatch checks in criterion 5, model-proposed alternatives, independent API and omission observations, and the resulting plan and worker Attention. Link the delivered revision to executed checks for its own admitted outcomes. |

For Priority 1, trace a real dependency decision in the independent project. Record the applicable criterion indexes, the proposed loss, and the outcome and absence evidence for each dimension. Show that partial coverage calls for investigation and that reviewed coverage in a common run challenges only the design choice. Capture the triggering observation, before/after Attention hashes, affected and unaffected orders, next objective and rejection of stale dispatch. Replaying the same observation after restart must not spend another attempt. If a run never exercises a decision, leave that part unverified.

For each gate, link persisted project, run, plan, execution and evidence IDs, the Orchard build revision, candidate revision, check results and budget deltas from the roadmap. Confirm the records survive restart. Record missing evidence or a blocked action instead of inferring a pass from a green build or a pilot status.

## Consequences

Orchard may spend a bounded local probe or planning turn instead of another coding attempt. This requires traceable assumptions and explicit ownership of plan revisions. The first implementation targets Gradle; the decision rules do not depend on JPA, Spring Boot, or a particular model.
