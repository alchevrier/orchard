# Standards authority (`:standards-authority`)

Maintain engineering practices, scoped policy, exceptions and remediation campaign records.

Distinguish an exception request from an active grant. Reassess applicability when the policy, scope or supporting evidence changes.

## Source entry points

- [StandardsPolicyAuthority.kt](src/jvmMain/kotlin/com/orchard/backend/standards/StandardsPolicyAuthority.kt)
- [StandardsPolicyService.kt](src/jvmMain/kotlin/com/orchard/backend/standards/StandardsPolicyService.kt)
- [RemediationCampaignStore.kt](src/jvmMain/kotlin/com/orchard/backend/standards/RemediationCampaignStore.kt)
- [CampaignResolutionStore.kt](src/jvmMain/kotlin/com/orchard/backend/standards/CampaignResolutionStore.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:ledger-io`](../../infrastructure/ledger-io/README.md), [`:local-repositories`](../../workspace/local-repositories/README.md).

From the repository root: `./gradlew :standards-authority:jvmTest`.

[Governance](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
