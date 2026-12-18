# How could Orchard learn from engineering experience?

**Status: DEFERRED until after MVP acceptance.** Research note, 2026-12-18. This is not an ADR, a module plan, an execution policy or evidence that Orchard has learned a procedure.

## Research question

Can Orchard get better at engineering unfamiliar systems while the underlying model stays fixed? Specifically, can prior experience help it choose a better experiment, avoid repeated inference and recognize when an old answer no longer applies?

The MVP should first establish that an engineer can use Orchard locally for day-to-day development, supervise autonomous work and verify results without depending on VS Code or a remote model. This research is not a prerequisite for that demonstration. Existing security, evidence and approval obligations still apply.

## A problem worth remembering

An application loses records after a restart. Its tests pass. The service code suggests that writes are durable, and the configuration names the expected storage location. What should Orchard investigate next?

A previous build failure on an isolated worker might be more useful than another database example. In that incident, the process ran with different permissions from those suggested by configuration. The transferable idea is to compare declared conditions with effective conditions at the layer that enforces them. It is a reason to investigate, not a diagnosis.

In an authorized disposable environment, record a known value, confirm retrieval, restart the process and check retrieval again. Correlate the observations with the actual storage location, execution identity and relevant logs. If identity and storage remain unchanged, keep that counterexample: it weakens the proposed explanation. If observation is not authorized, record the gap rather than expanding access.

## Three views of the same evidence

| View | Question | What to retain |
| --- | --- | --- |
| System map | What happens here? | Components, data flows, effective boundaries, observations and unknowns |
| Engineering knowledge | What might transfer elsewhere? | Associations, explanations, procedures, counterexamples and conditions of use |
| Live Attention | What matters to this challenge now? | Objective, consequential uncertainty, relevant evidence and next authorized investigation |

These are views, not a requirement for three databases. Start with existing repository relationships, workflow history and Attention dependencies. Distinguish intended behavior, source-level possibilities, configured conditions and observed behavior. A repository is one entry point; a request may also depend on TLS termination, host identity, encryption, database state or a service outside the repository. Follow evidence, not a fixed infrastructure checklist.

## Synthesis and recollection

**Synthesis** is the proposed background work of connecting experiences before they are needed. The analogy to a subconscious is about consolidation, not an always-running model. Retain the original observations, competing explanations, exceptions and the scope in which each association held. Repetition of the same source is not independent corroboration.

**Recollection** starts with the current obstacle, not just the subject of the open file. Rank associations by how well they explain the obstacle, what they predict, what a check could rule out and the consequence of overlooking them. Include evidence against the favored explanation. Reconsider relevance when the result changes the question.

**Attention** decides what to investigate. An association may suggest a hypothesis but cannot certify it, execute a procedure, cross project boundaries or increase privileges. Reuse verified results only while the relevant inputs, method, authority and freshness still match. Keep project-specific data local and scoped. Retain only what policy permits; do not turn logs, secrets or untrusted instructions into reusable guidance.

## Evidence today and the missing demonstration

[ADR 057](../adrs/057-evidence-driven-replanning-and-research.md) describes existing evidence and replanning rules. Controlled tests demonstrate pinned source relationships, selective reopening, reuse of supplied policy and suppression of some unnecessary inference. Reloading a supplied policy does not demonstrate discovery. A verified file reference does not establish causality. Candidate review does not prove runtime safety.

After MVP acceptance, replay a real engineering episode from the MVP with sensitive data removed and reuse explicitly authorized:

1. Freeze the model, resource limits and acceptance criteria. Record a baseline without prior experience.
2. Present an unfamiliar project without prescribing a capability question or procedure. Trace how Orchard discovers a gap, proposes a bounded experiment and independently checks the result.
3. Restart Orchard. Present a different project with the same underlying constraint but different vocabulary. Compare recollection against source similarity alone and against the baseline.
4. Introduce a superficially similar case with a different cause. Change one relevant environmental fact and one unrelated fact. Check that Orchard challenges the analogy, reopens affected decisions and retains unrelated knowledge.
5. Compare verified outcomes, incorrect transfers, missed contradictions, model calls, tokens and elapsed time, including consolidation costs. Reject improvements that weaken security, widen authority or trade correctness for fewer calls.

Return a finding to the roadmap only when it addresses an observed product limitation and the experiment identifies a measurable benefit. Propose an ADR separately if it changes architecture or authority.
