# Architecture

## Running today

The only runtime is a dedicated Fabric server. Gradle launches the packaged mod with production Fabric Loader. See [ADR 0001](DECISIONS/0001-server.md) for compatibility, version pins and the Carpet evaluation.

- `Olympus` loads a validated roster and registers administrator commands and lifecycle hooks. The dedicated process has one manager. No chat listener, network controller, database or AI provider is running.
- `Agent` maps each permanent roster slot to a versioned name-based UUID. Display aliases are separate and use the reserved `AI.` prefix. Saves are private to the current world. `Roster` rejects unknown keys and duplicate or unsafe names.
- `AgentManager` owns pending logins, live entity references and cancellable follow tasks. Spawn checks conflicts and reserves the slot before waiting for vanilla chunk preparation. Completion rechecks the slot. At most one prepared player joins per tick. Cancel and timeout close the task. A server restart starts with everyone offline.
- `SpawnMixin` wraps the vanilla constructor in the prepared login task only for an in-process `AgentConnection`. All other connections delegate unchanged. Vanilla loads player data, places the entity and sends updates. The simulated client acknowledges loading. Removal goes through the game listener's disconnect and save path.
- `Survival` checks profile, permissions, mode and abilities. `DeathMixin` preserves vanilla death and prevents Carpet's post-death health reset for an owned player. The manager requests ordinary respawn and adopts the replacement entity. Old tasks end. Hardcore worlds are unsupported.
- `Follow` gives Carpet look and forward inputs. The server applies movement. One visible target and a small area immediately ahead bound the work. Unsafe ground, lost visibility, stalled motion or timeout cancel the task. The global stop also locks out new joins and follows until resume.
- The independent smoke mod drives commands via the real server and observes state, including encoded player-list entries. It never enters the release jar.

## Intended boundaries

The server remains authoritative. Its tick thread will drain a bounded queue, validate requests against current observations, apply inputs and emit outcomes. Deterministic survival reactions preempt longer skills. No inference, remote I/O or unbounded search on the tick thread.

A strict TypeScript controller will manage world-scoped SQLite migrations, agent context, procedural skill state machines, a project scheduler, resource reservations and a shared inference queue. Use versioned, schema-checked local IPC with authentication, request IDs, deduplication, limits, deadlines, cancellation, heartbeats and reconnect reconciliation. Secrets belong in OS credential storage. No generic execute endpoint.

Each skill must specify preconditions, postconditions, progress, checkpoints, interruption and cancellation rules, reservations, timeouts, bounded retries and failure classifications. Reconcile against observed state after restarts. Provider output is a proposal. Policy and survival checks run independently. Tauri 2, React and Vite will consume actual controller state, with no direct world or database writes from the UI. Defer additional services until measurements justify them.
