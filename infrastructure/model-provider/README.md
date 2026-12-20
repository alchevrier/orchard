# Model providers (`:model-provider`)

Resolve profiles and route inference requests to Ollama or compatible REST providers.

Callers supply structured response requirements and validate returned candidates. Keep workflow serializers, plan admission and evidence storage outside the transport.

## Source entry points

- [ModelProfileResolver.kt](src/jvmMain/kotlin/com/orchard/backend/vector/ModelProfileResolver.kt)
- [OllamaClient.kt](src/jvmMain/kotlin/com/orchard/backend/vector/OllamaClient.kt)
- [RestModelProvider.kt](src/jvmMain/kotlin/com/orchard/backend/vector/RestModelProvider.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:machine-resources`](../../governance/machine-resources/README.md), [`:model-policy`](../model-policy/README.md).

From the repository root: `./gradlew :model-provider:jvmTest`.

[Infrastructure](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
