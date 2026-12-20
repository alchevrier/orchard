# Orchard

Orchard is a local-first desktop development environment in progress. The goal is to work on a Git repository yourself or delegate a task to Autopilot without switching tools, losing context or giving up control of what changes.

**The MVP test: can we develop Orchard in Orchard, securely and locally, without VS Code or remote inference?**

## What the MVP needs to support

- **Daily development.** Navigate and edit source, review diffs, run tests and diagnose failures from the desktop.
- **Local control.** Keep repositories, history and inference on your machine. Remote inference requires explicit permission.
- **Security.** Restrict what can run or change. Verify results independently before accepting or promoting changes.
- **Supervised Autopilot.** Delegate a task, inspect the proposed next step, interrupt it and resume from the same evidence.
- **Knowledge that stays current.** Reuse verified findings and recheck them when the code, tools or environment change.

Manual work and Autopilot must share the same workspace, engineering tools, history and safeguards. A model can propose a change. It cannot authorize or certify it.

## What works today

You can connect a Git repository, follow work through the Inbox and project board, manage objectives in a durable conversation, and configure local models and resource limits. The backend can apply scoped edits in isolated worktrees and record verification and review evidence.

**The MVP is not complete.** The desktop still lacks an integrated source browser, editor, diff viewer, test runner and debugger. Controlled coding tests have passed, but we have not demonstrated a complete change to Orchard using Orchard alone.

See the [workflow gaps](docs/developer/architecture.md#mvp-gaps-by-user-workflow) and the [roadmap](ROADMAP.md) for acceptance criteria and sequencing.

## Quick Start

On Linux or macOS, run these commands from the repository root. Setup checks for JDK 25 and asks before installing a missing JDK.

```bash
./setup_orchard.sh
./run_orchard.sh
```

For LM Studio or another configured OpenAI-compatible provider, pass `--skip-ollama` to both scripts. See [Getting Started](docs/user-guide/getting-started.md) for prerequisites and first-project setup.

## Build

```bash
./gradlew build --no-daemon
```

## Documentation

- [Target architecture](docs/developer/target-architecture.md) — explore the eight domains, their modules and how manual and delegated work fit together.
- [User guide](docs/user-guide/README.md) — configure, operate and recover Orchard.
- [Developer guide](docs/developer/README.md) — find the owning domain, build and test changes.
- [Documentation portal](docs/README.md) — architecture decisions, reference guides and [milestone history](docs/milestone-history.md).

## License

[Apache License 2.0](LICENSE)
