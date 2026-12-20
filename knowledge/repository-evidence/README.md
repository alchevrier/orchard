# Repository evidence (`:repository-evidence`)

Store baseline findings, objective assessments, repository relationships and candidate outcome history.

Use provenance to distinguish facts about a pinned revision from historical examples. Reusing a past outcome must not authorize a new candidate.

## Source entry points

- [RepositoryBaselineAnalysisStore.kt](src/jvmMain/kotlin/com/orchard/backend/analysis/RepositoryBaselineAnalysisStore.kt)
- [RepositoryProvenance.kt](src/jvmMain/kotlin/com/orchard/backend/analysis/RepositoryProvenance.kt)
- [RepositoryRelationship.kt](src/jvmMain/kotlin/com/orchard/backend/analysis/RepositoryRelationship.kt)
- [CandidatePullRequestLearningStore.kt](src/jvmMain/kotlin/com/orchard/backend/agent/CandidatePullRequestLearningStore.kt)

[Direct Orchard dependencies](build.gradle.kts): [`:company-authority`](../../governance/company-authority/README.md), [`:ledger-io`](../../infrastructure/ledger-io/README.md).

From the repository root: `./gradlew :repository-evidence:jvmTest`.

[Knowledge](../README.md) | [Target architecture](../../docs/developer/target-architecture.md)
