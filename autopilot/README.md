# Autopilot

Coordinate admitted objectives from conversation through planning, dispatch, interruption and reporting.

Reasoning recommends the next move. Autopilot schedules eligible work, respects stop conditions and reports progress. A retry must retain its history and authority; a new model answer cannot reset its budget.

## Modules

- [`:coding-agent`](coding-agent/README.md) - Build a model request from an assignment, evidence report and pinned source context, then decode candidate operations.
- [`:conversation-authority`](conversation-authority/README.md) - Maintain durable conversation records and the history of project discussions.
- [`:delivery-planning`](delivery-planning/README.md) - Represent work definitions, workflow steps, staged delivery, initial file plans and repository execution plans.
- [`:execution-history`](execution-history/README.md) - Record workflow events, worker claims, attempts, correction dispatch and persistence stops.
- [`:project-reports`](project-reports/README.md) - Persist the report items used to follow work through the Inbox.

[Target architecture](../docs/developer/target-architecture.md) | [Current module map](../docs/developer/architecture.md#module-boundaries)
