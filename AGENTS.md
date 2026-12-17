# Working on Olympus

Build a private, cross-platform survival SMP where a human can live alongside ten persistent AI players. Read [progress](docs/PROGRESS.md) and [handoff](docs/SESSION_HANDOFF.md) first. See [vision](docs/VISION.md), [architecture](docs/ARCHITECTURE.md) and [roadmap](docs/ROADMAP.md) for the intended product. Work in playable, independently verified increments. Keep the repeatable three-agent empty-inventory shelter test passing. Preserve the demonstrated generated-world shelter on seed 1. Improve reliability across varied spawns without changing world generation or giving resources.

## Non-negotiable boundaries

- Follow [survival rules](docs/SURVIVAL_RULES.md). Use real server players and authoritative survival mechanics. No gameplay teleports, command-generated items, world edits, hidden terrain reads, invulnerability, free healing or bypasses. Explicitly isolate any test-only setup from shipped code.
- Only mutate game state on the server thread. Bound per-tick work. Keep networking, inference and expensive planning off that thread. Never pass chat, model text or untrusted data to a command dispatcher, process, script or evaluator.
- Keep development loopback-only with online authentication. Do not change firewall, router or public bindings. Keep management privileged, typed, authenticated and immediately stoppable. Never impersonate a player or reuse a human's identity.
- Respect EULA acceptance per installation. Never commit acceptance, credentials, game binaries, worlds, local state or logs. No paid API use without explicit opt-in. No external AI in normal tests. Verify official provider policies before integrating.
- Respect existing changes. Inspect Git first. Keep changes reviewed and local unless the user authorizes publishing.

## Workflow

Use JDK 25 and the checked-in Gradle wrapper. Use `gradlew.bat` on Windows. From the repository root run `./gradlew clean build` for unit tests and the mod, `./gradlew :server:runServer` for local play and `./gradlew :server:smokeTest` for the isolated server suite. See [testing](docs/TESTING.md) for acceptance, prerequisites and live-client checks. Never run test fixtures on a player's world.

Use Node 24.15+ in the 24.x line for the controller and desktop UI. Run each package’s `npm test` separately. Test the native host with `cargo test --locked` in `desktop/src-tauri`. Do not share app data or credentials with disposable tests.

Keep Java components small, typed and server-only. Use strict TypeScript and schema validation when adding orchestration. Pin dependencies, check compatibility as a set and write an ADR for architectural changes. Keep platform-specific paths out of source. Log relevant structured facts without secrets. Test failure paths, identity ownership, permissions, lifecycle and recovery. Use actual server evidence for gameplay claims.

Before handing off, review the diff, rerun affected tests and builds, update progress and handoff, record benchmark conditions and next priority, and distinguish measured behavior from open questions. Keep the documentation in sync. Avoid speculative interfaces, dashboard placeholders and disconnected demos.
