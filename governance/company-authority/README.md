# Company authority (`:company-authority`)

Record staffing, purpose contracts, candidate review, dispositions, corrections, audit and acceptance.

Keep the implementing assignment distinct from independent review. Backend services coordinate live staffing and promotion against these records.

## Source entry points

- [CompanyControlStore.kt](src/jvmMain/kotlin/com/orchard/backend/company/CompanyControlStore.kt)
- [PurposeContracts.kt](src/jvmMain/kotlin/com/orchard/backend/attention/PurposeContracts.kt)
- [CandidatePullRequestReviewStore.kt](src/jvmMain/kotlin/com/orchard/backend/agent/CandidatePullRequestReviewStore.kt)
- [CandidatePullRequestDispositionStore.kt](src/jvmMain/kotlin/com/orchard/backend/agent/CandidatePullRequestDispositionStore.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:attention-core`](../../cognition/attention-core/README.md), [`:ledger-io`](../../infrastructure/ledger-io/README.md).

From the repository root: `./gradlew :company-authority:jvmTest`.

[Governance](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
