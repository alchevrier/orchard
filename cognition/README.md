# Cognition

Keep relevant dependencies in view and recommend what to do next from the evidence available.

Attention tracks what matters. Reasoning selects the question or action, including whether to stop. [Backend adapters](../backend/src/main/kotlin/com/orchard/backend/reasoning/) still translate workflow state into assignments. The [proposed boundary](../docs/adrs/058-reasoning-and-bounded-inference.md) keeps agents and Analysis outside Attention and grants neither execution authority.

## Modules

- [`:attention-core`](attention-core/README.md) - Evaluate requirements, hypotheses, capability observations and runtime constraints from supplied facts.

[Target architecture](../docs/developer/target-architecture.md) | [Current module map](../docs/developer/architecture.md#module-boundaries)
