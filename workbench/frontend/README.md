# Desktop application (`:frontend`)

Present projects, conversations, Inbox items and work controls through Compose Desktop.

Use the typed HTTP client to read state and request changes. Keep policy decisions and durable records on the backend.

## Source entry points

- [Main.kt](src/desktopMain/kotlin/Main.kt)
- [DesktopNetworkClient.kt](src/desktopMain/kotlin/com/orchard/frontend/network/DesktopNetworkClient.kt)
- [ProjectInboxWorkspace.kt](src/desktopMain/kotlin/com/orchard/frontend/ui/ProjectInboxWorkspace.kt)

[Direct Orchard dependencies](build.gradle.kts): none.

From the repository root: `./gradlew :frontend:desktopTest`.

[Workbench](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
