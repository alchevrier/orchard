# Orchard contributor instructions

Before changing Orchard, read [the MVP and eight domains](ROADMAP.md#mvp-architecture-and-consolidation-rules), [non-negotiable invariants](ROADMAP.md#non-negotiable-invariants) and the [module map](docs/developer/architecture.md#module-boundaries). Use these instead of reconstructing the target from chat or package names.

- The goal is secure local self-hosting without VS Code or required remote inference. Manual work and supervised autopilot share the same tools, evidence and authority.
- Identify the owning domain and MVP requirement first. During consolidation, reorganize existing behavior only. Do not add features, speculative research, a new taxonomy or a module for every file.
- Keep dependencies one-way. No library depends on the backend. Use existing contracts and keep admission, verification, audit and promotion distinct. Model output is untrusted.
- Preserve persisted identities, replay, task paths and acceptance gates. Update the module map with moves. Follow the [test guide](docs/developer/development.md#build-and-test) and distinguish controlled evidence from live acceptance.
- Roadmap intent is not execution authority. For live Orchard operation use the [pilot procedure](.github/skills/orchard-pilot/SKILL.md).
