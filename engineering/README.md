# Engineering

Provide the same inspection, editing and verification tools to the developer and to supervised workers.

The [backend Engineering package](../backend/src/main/kotlin/com/orchard/backend/engineering/) holds the shared repository reader, path checks and Gradle evidence. Workers still coordinate edits and command execution. Report observations; leave acceptance to Governance.

## Modules

- [`:toolchain-policy`](toolchain-policy/README.md) - Describe supported toolchains and the verification command forms allowed by their profiles.
- [`:jvm-test-evidence`](jvm-test-evidence/README.md) - Collect JVM test report observations and diagnose missing or inadequate suite evidence.

[Target architecture](../docs/developer/target-architecture.md) | [Current module map](../docs/developer/architecture.md#module-boundaries)
