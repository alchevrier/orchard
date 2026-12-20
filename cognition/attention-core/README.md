# Attention and reasoning (`:attention-core`)

Evaluate requirements, hypotheses, capability observations and runtime constraints from supplied facts.

Keep evaluation deterministic. Report unresolved questions instead of reading a checkout, invoking a model or scheduling work from the graph.

## Source entry points

- [AttentionDependencyGraph.kt](src/jvmMain/kotlin/com/orchard/backend/attention/AttentionDependencyGraph.kt)
- [HypothesisResolution.kt](src/jvmMain/kotlin/com/orchard/backend/attention/HypothesisResolution.kt)
- [RuntimeAttention.kt](src/jvmMain/kotlin/com/orchard/backend/attention/RuntimeAttention.kt)
- [Reasoning.kt](src/jvmMain/kotlin/com/orchard/backend/attention/Reasoning.kt)

[Direct Orchard dependencies](build.gradle.kts): none.

From the repository root: `./gradlew :attention-core:jvmTest`.

[Cognition](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
