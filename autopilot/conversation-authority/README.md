# Conversation authority (`:conversation-authority`)

Maintain durable conversation records and the history of project discussions.

Preserve the canonical thread across views. A proposed objective in conversation is not permission to dispatch implementation work.

## Source entry points

- [ConversationAuthority.kt](src/jvmMain/kotlin/com/orchard/backend/conversation/ConversationAuthority.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:ledger-io`](../../infrastructure/ledger-io/README.md).

From the repository root: `./gradlew :conversation-authority:jvmTest`.

[Autopilot](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
