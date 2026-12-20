# Backend (`:backend`)

The backend assembles Orchard's [eight domains](../docs/developer/target-architecture.md). It runs the loopback API and connects the desktop, local stores, repository tools, model providers and supervised workers.

Start at [OrchardApplication.kt](src/main/kotlin/com/orchard/backend/OrchardApplication.kt) for wiring and routes. Follow a request into the [backend packages](src/main/kotlin/com/orchard/backend/) for live state checks and coordination that still reside here. See the [current boundaries](../docs/developer/architecture.md#module-boundaries) before moving behavior.

Libraries must not import the backend. Preserve the distinction between accepting a request, verifying a candidate, independently reviewing it and promoting a revision.

From the repository root, run `./gradlew :backend:jvmTest`. See the [test guide](../docs/developer/development.md#build-and-test) for focused selections and the limits of controlled evidence.
