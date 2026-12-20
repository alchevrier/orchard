# Ledger I/O (`:ledger-io`)

Provide shared checksum and recoverable JSON Lines reading utilities.

Preserve the bytes used for historical hashes. The owning store decides whether records form a valid sequence and what they authorize.

## Source entry points

- [LedgerChecksum.kt](src/jvmMain/kotlin/com/orchard/backend/ledger/LedgerChecksum.kt)
- [RecoverableJsonl.kt](src/jvmMain/kotlin/com/orchard/backend/ledger/RecoverableJsonl.kt)

[Direct Orchard dependencies](build.gradle.kts): none.

From the repository root: `./gradlew :ledger-io:jvmTest`.

[Infrastructure](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
