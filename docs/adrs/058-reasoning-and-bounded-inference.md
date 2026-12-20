# ADR 058: Reasoning and Bounded Inference

## Status

Proposed. Clarifies the division of responsibility within [Cognition](../../ROADMAP.md#mvp-architecture-and-consolidation-rules). It does not supersede [ADR 057](057-evidence-driven-replanning-and-research.md), introduce a module or authorize work.

## Context

A vague request and an unexpected tool result both require Orchard to decide what to do next. A workflow knows which transitions are legal. An Attention graph shows which obligations and observations matter. Neither a legal transition nor the first unresolved dependency necessarily identifies the most useful next move.

When each worker answers that question independently, analysis needs to know how coding recovers, and providers need to understand what the application will do with a response. Moving those classes without separating the decisions preserves the coupling.

## Decision

**Attention answers "What matters enough to keep in view?" Reasoning answers "Given the actual situation, what is my next move, and why?"**

Reasoning directs Attention by posing a question against an objective or tentative intent. Attention returns the relevant relationships, constraints, evidence and gaps, including mandatory obligations the question may have overlooked. Those relationships constrain the response and can change the question itself. A plan records an intended course under stated assumptions; it is not an instruction to ignore contrary observations.

This distinguishes two responsibilities, not two independent sources of truth. [ADR 049](049-attention-layer-definition.md#boundaries) defines how Attention preserves admitted relationships. [ADR 057](057-evidence-driven-replanning-and-research.md#governing-invariant-attention-drives-decisions-and-model-scope) requires the next objective and model scope to follow from those relationships. Reasoning compares responses **through** that graph, not before consulting it or by overriding it.

### From situation to proposed move

1. **Establish the situation.** Identify the triggering request, observation or change in conditions. Separate tentative intent from an admitted objective. Include applicable constraints, revision, policy, remaining budget and any prior expectation. A prompt is evidence of what was said, not permission to mutate.
2. **Compare expectation with observation.** Identify which claim the method could establish and whether the result supports it, contradicts it or leaves it unresolved. Distinguish a failed check, a check never reached and a missing receipt. Revisit affected dependents without discarding unrelated evidence.
3. **Focus Attention.** Derive the question whose answer could change the decision. Identify relevant knowledge, competing explanations, assumptions and the observation that would distinguish them. Do not limit questions to available tools.
4. **Compare possible responses.** Consider the smallest useful moves, including clarification, reuse, investigation, revision, waiting or stopping. A known authorized procedure takes precedence over inference for the same question. Do not invent activity when the next step is independent acceptance.
5. **Return a proposal, not a dispatch.** Identify the objective or tentative intent, triggering references, relevant claim, recommended move, concise justification, required authority, expected observation and what would change the recommendation. If no permitted move can progress, identify the blocker or missing authority. Reassess when the basis changes.

These are decision obligations, not a new workflow state machine. A deterministic rule may settle the situation without generating alternatives or invoking a model.

### Scoring without granting authority

Assess **inputs** for relevance, ambiguity, applicability and divergence from expectation. Assess **moves** for the uncertainty they could resolve, progress toward the outcome, cost, risk and reversibility. Assess **results** against the stated expectation, not the plausibility of the proposal.

Exclude prohibited actions before ranking. An authorization request is a different move from the operation it would permit. No score can compensate for absent authority, invalid evidence, a mandatory security control or an exhausted budget. Unknown is not low, zero or false. Do not collapse these dimensions into a universal score.

For a comparison, record the decisive differences, evidence references, unknowns and rule version using [ADR 057's trace](057-evidence-driven-replanning-and-research.md#preserve-the-basis-for-later-diagnosis). A score estimates usefulness, not truth. Do not use later outcomes to rewrite the original assessment or collect private model reasoning.

### The model is an inference processor

Retain the processor analogy from [ADR 015](015-llm-as-hardware-component.md), not the runtime superseded by [ADR 019](019-application-runtime-and-integration-stack.md). The processor is probabilistic, replaceable and untrusted. Its identity does not confer a role, permissions or independent judgment.

Only delegate a remaining uncertainty. Supply the question, relevant verified facts and sources, constraints, unresolved assumptions, expected output and how it will be checked. The same model may propose a plan or an edit under different assignments. [Provider selection](039-provider-neutral-model-runtime.md) is separate from defining the assignment. A response is a candidate, never proof, permission or a reason to bypass independent review.

### Relationship and authority boundaries

These are information flows, not Gradle dependencies. Reasoning consumes supplied facts and returns a recommendation. It does not hold live services, read repositories, invoke models, schedule work or write state.

| Owner | Contribution and limit |
| --- | --- |
| Workbench | Presents the situation and proposed move. A person can challenge or initiate a move under the applicable controls. |
| Workspace | Supplies project identity, revisions and state. A snapshot is not authority to change it. |
| Knowledge | Supplies observations, provenance and applicability. Past success is not current proof. |
| Cognition | Attention maintains relevant dependencies; Reasoning evaluates the situation and proposes a response. Neither grants permission. |
| Engineering | Performs authorized engineering operations and reports observations, not acceptance. |
| Infrastructure | Provides inference, storage and system adapters without deciding the next engineering objective. |
| Governance | Defines and enforces authority, evidence requirements and independent acceptance. Constraints must be rechecked before execution. |
| Autopilot | Coordinates admitted moves, supervision, retries and stops. A new recommendation cannot renew a budget or supersede admission. |

Manual work and supervised Autopilot use the same capabilities, evidence and controls. The backend assembles them. This decision does not require a central reasoning service or route every manual action through a model.

### Agent boundary

An agent receives a bounded assignment from Reasoning and the relevant facts from Reporting. It never reads, compiles, traverses or updates Attention. This applies to planning, coding and review alike. An agent is a role performing an assignment, not everything currently in the `agent` package.

- **Reasoning** supplies the question or task, scope, constraints, expected result and how the result will be checked. The agent does not select its own objective.
- **Reporting** supplies the relevant observations, provenance and explicit gaps. The agent receives the report, not a handle to the graph or a requirement to reconstruct it. A report grants no authority.
- **The agent** returns a candidate, observation or blocker tied to its assignment. If context is missing, it reports the gap rather than widening scope or choosing a retry.

Outside the agent, Orchard retains the binding to the exact Attention frame, rechecks currency and authority before dispatch and application, validates the response, and feeds verified observations back into Cognition. Removing agent access must not remove these checks. Passing the graph through a renamed wrapper would still violate the boundary.

### Analysis boundary

Reasoning consults Attention to decide **what needs analysis and why**. It supplies Analysis with a bounded question, relevant constraints, pinned evidence references and the expected form of the answer. Analysis never reads, compiles, traverses or updates Attention, even when no model is involved.

Analysis may examine repository relationships within scope. A repository graph describes the system under investigation; it is not the Attention graph. Analysis returns findings, supporting references, competing interpretations or a precise evidence gap. Reasoning assesses those results against Attention and proposes the next move. A finding neither changes the objective nor authorizes further investigation.

For example, Reasoning may ask whether changing a producer would invalidate a consumer's assumptions. Analysis examines the supplied revision and reports the dependency and its implications. If the consumer is missing, Analysis reports that gap rather than expanding scope or selecting a retry.

## Existing implementation and migration

| Existing behavior | Boundary to preserve or clarify |
| --- | --- |
| [Dependency evaluation](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/AttentionDependencyGraph.kt) | Attention evaluates evidence and propagates suspension. [Reasoning](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/Reasoning.kt) compares open investigations within the selected decision. Owner review and replanning still use the first matching cause. |
| [Hypothesis resolution](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/HypothesisResolution.kt) and [verification gaps](../../backend/src/main/kotlin/com/orchard/backend/attention/VerificationAttention.kt) | Reuse checks of evidence and missing procedures. Distinguish a gap from the decision about how to resolve it. |
| [Outcome collection](../../backend/src/main/kotlin/com/orchard/backend/attention/OutcomeAttention.kt) and [assignment selection](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/Reasoning.kt) | The backend supplies [outcome and environment facts](../../cognition/attention-core/src/jvmMain/kotlin/com/orchard/backend/attention/OutcomeContext.kt). Cognition selects or suppresses the assignment. Callers still specify planning or coding; question wording remains predefined. |
| [Coding worker](../../backend/src/main/kotlin/com/orchard/backend/agent/CodingWorkerService.kt) | The [frame adapter](../../backend/src/main/kotlin/com/orchard/backend/attention/AttentionFrame.kt) verifies the plan and work package. [Reasoning](../../backend/src/main/kotlin/com/orchard/backend/reasoning/CodingReasoning.kt) selects actionable edits and [Reporting](../../backend/src/main/kotlin/com/orchard/backend/report/CodingEvidence.kt) supplies observations. The independently compiled [bounded coding agent](../../autopilot/coding-agent/) receives neither the frame nor a graph handle. The worker retains dispatch, candidate validation, freshness checks and mutation. Planning, review and explicit missing-context responses remain unproven. |
| [Repository analysis](../../backend/src/main/kotlin/com/orchard/backend/analysis/RepositoryAnalysisService.kt) | [Analysis Reasoning](../../backend/src/main/kotlin/com/orchard/backend/reasoning/AnalysisReasoning.kt) derives the scope and assignment, checks pinned relationships through Attention and assembles the existing model envelope. [Relationship discovery](../../backend/src/main/kotlin/com/orchard/backend/analysis/RepositoryRelationships.kt) consumes scoped paths, not a frame. The service still coordinates collection, inference, reporting and admission. This is not independent compilation. |
| [Pilot status](../../backend/src/main/kotlin/com/orchard/backend/pilot/PilotService.kt) | Preserve the distinction between an advertised legal action and a recommended one. Do not create a second workflow authority. |

For `INVESTIGATE`, defer a consumer while an upstream investigation is open. Among the remaining questions, prefer mandatory obligations, then operations with dependents, then conflicting support and refutation over an otherwise equal gap. Keep admitted order for ties. For example, if worker access is unknown for two edits and only the second feeds another operation, check the second first. The [worker diagnostic](../../backend/src/main/kotlin/com/orchard/backend/attention/EnvironmentAttention.kt) identifies the affected operations, not additional edit permissions. Reevaluate when evidence arrives. This selects a question, not a procedure or a model.

For repository relationships, Reasoning also selects how to establish the source pair. If the scope exceeds the analysis limits, the diagnostic asks for narrower scope rather than silently dropping references. A graph or correction plan read can supply the evidence when it is pinned to the requested revision and both endpoints pass the existing full-content and relationship checks. Worktree context or incomplete excerpts require a bounded Git read. If verification still fails, analysis stops before model dispatch. Only the impact of verified relationships is delegated, not the decision about source identity. This reuse is within one analysis attempt, not a cross-run knowledge cache.

For missing verification procedures, [Verification Attention](../../backend/src/main/kotlin/com/orchard/backend/attention/VerificationAttention.kt) reuses admitted citations and requests missing pinned anchors. For a new file it uses the admitted scope evidence instead of reading a nonexistent destination. Reasoning distinguishes missing target evidence, a [local method to review](../developer/extension-points.md#add-a-toolchain-policy-pack) and the need for a versioned source. These are investigation questions, not automatic research, execution or approval. Only an admitted method can retire the authorization gap; its result still needs independent verification.

Before extracting code, trace a real decision from input to evidence and identify which existing owner supplies each fact, makes each choice and enforces each constraint. Move only demonstrated responsibilities. A shared decision rule must be testable from supplied inputs without starting a provider, workspace or worker. This does not by itself remove repository access or output schema coupling.

## Acceptance evidence

- **Agent isolation:** compile the agent against assignment and report contracts without Attention types or services. Demonstrate that it can report missing context and that a changed frame blocks a stale candidate outside the agent.
- **Analysis isolation:** compile Analysis without Attention types or services. Give it a bounded relationship question with one missing endpoint. Show that it returns the evidence gap and that Reasoning, not Analysis, revisits the question when the endpoint becomes available.
- **Vague request:** show which missing fact changes the proposed scope. Prefer clarification over speculative mutation; preserve the distinction between clarification and admission.
- **Unexpected result:** for the same failed build in Workbench and Autopilot, show the same pinned observations and constraints. If compilation stopped before tests, investigate the compiler discrepancy rather than reporting test failure. Show why a proposed check distinguishes competing explanations.
- **Changed conditions:** resolve that question before dispatch. Retire the obsolete assignment, retain unrelated evidence and show that replay neither repeats inference nor consumes a retry.
- **Bounded processor:** hold the model fixed across planning and coding. Show distinct assignments and independent checks. Reject an out-of-scope response regardless of its score. Demonstrate a known procedure that needs no inference.

These are proposed demonstrations, not reported results or replacements for live acceptance.

## Consequences

The decision makes recommendations explainable and reusable without making Cognition a coordinator of every service. It requires explicit expectations and evidence references where decisions are currently implicit. A universal ranking formula would hide uncertainty; a central controller with access to all services would recreate the coupling this decision aims to remove.
