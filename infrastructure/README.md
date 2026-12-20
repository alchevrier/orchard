# Infrastructure

Provide storage and inference adapters that other domains can use without depending on a particular runtime.

Keep provider mechanics separate from workflow schemas and engineering decisions. Local operation must not require remote inference. A configured remote endpoint is not permission to send it project data.

## Modules

- [`:ledger-io`](ledger-io/README.md) - Provide shared checksum and recoverable JSON Lines reading utilities.
- [`:model-policy`](model-policy/README.md) - Define provider catalog settings, execution profiles, token budgets and setup recommendations.
- [`:model-provider`](model-provider/README.md) - Resolve profiles and route inference requests to Ollama or compatible REST providers.

[Target architecture](../docs/developer/target-architecture.md) | [Current module map](../docs/developer/architecture.md#module-boundaries)
