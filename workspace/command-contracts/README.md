# Document and command contracts (`:command-contracts`)

Define document identifiers, intent and conversation command references.

Use these values to correlate requests with their documents. A reference does not execute the command or admit the requested change.

## Source entry points

- [DocumentIdentifiers.kt](src/jvmMain/kotlin/com/orchard/backend/workspace/DocumentIdentifiers.kt)
- [DocumentIntent.kt](src/jvmMain/kotlin/com/orchard/backend/api/DocumentIntent.kt)
- [ConversationCommandReference.kt](src/jvmMain/kotlin/com/orchard/backend/api/ConversationCommandReference.kt)

[Direct Orchard dependencies](build.gradle.kts): none.

From the repository root: `./gradlew :command-contracts:jvmJar`.

[Workspace](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
