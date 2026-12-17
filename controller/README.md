# Olympus controller

Node 24.15 or newer in the 24.x series is required for the built-in SQLite driver and resource cleanup. Use the server's JDK 25 and follow the [server setup and EULA instructions](../README.md) for local play. From this directory run

```sh
npm ci --ignore-scripts
npm test
npm run dev
```

The launcher opens a loopback listener and starts the repository Gradle wrapper with `:server:runServer --console=plain`. Use the server's `stop` command for a clean shutdown. To run the [isolated server suite](../docs/TESTING.md) instead, use `npm run smoke`. A warm Gradle cache permits `npm run smoke -- --offline`. The smoke launcher ignores model, provider and owner settings and uses a new temporary SQLite database for the run. Both launchers forward additional arguments after `--` to Gradle. On Windows use simple Gradle options without whitespace or shell syntax.

## Try an instruction

Start with the server console. Wait for `event=controller_connected` and for Atlas to join after spawning. Run each instruction separately and check the result before issuing another.

```text
olympus spawn Atlas
olympus ask Atlas say Ready for work!
olympus ask Atlas gather 3 logs
olympus inspect Atlas
olympus ask Atlas craft 3 planks
```

A request can fail if the player cannot reach a tree, lacks materials or stops work. `craft 3 planks` requests three recipe executions. Other direct instructions include `wait`, `follow me` from a visible player, `follow AI.Hermes`, and `place oak planks at 4 65 -1` when the server has offered that exact placement. Names and available recipes come from the current server observation. Commands have one action each. Unsupported requests return a safe wait proposal. Without an enabled model, only the direct grammar in [policy.ts](src/policy.ts) is available.

Optional development environment variables are local to the process. The [provider guide](../docs/PROVIDERS.md) covers eligibility, privacy, opt-in and routing.

| Setting | Effect |
| --- | --- |
| `OLYMPUS_OWNER_IDS` | Comma-separated lowercase UUIDs of additional authenticated administrators. Default is console only. |
| `OLYMPUS_MODEL` | Explicitly choose an installed local Ollama model. Omit to use deterministic interpretation. |
| `OLYMPUS_PROFILE` | `eco`, `balanced` (default) or `maximum`. Changes controller resources only. |
| `OLYMPUS_PROVIDERS_FILE` | Path to a private JSON routing file. Mutually exclusive with `OLYMPUS_MODEL`. |
| `OLYMPUS_PAID_SERVICES` | Explicit additional per-launch permission for the comma-separated developer API services in the file. Empty by default. |
| `OLYMPUS_INSTANCE_DIR` | Absolute, trusted data root for a deliberate development launch. Uses its own `server/run` and `controller/run`. Requires separate EULA acceptance. Ignored by smoke tests. |

The launcher supplies Gradle with an allowlist of operating system, locale, temporary directory, Java home and Gradle user home settings plus the instance path and performance controls. It adds a fresh bridge credential and validated owner and situation IDs. Provider secrets, inherited bridge variables, API routing configuration, proxy settings and JVM startup option variables are excluded. Keep local OS paths and Gradle initialization scripts trusted.

## Library contract

Build with `npm run build`. The ESM entry point and generated declarations are under `build/src/index`. Schemas and input types are exported from [contracts.ts](src/contracts.ts). The engine never calls a command dispatcher or controls a player. The trusted server revalidates each proposal and chooses whether and how to execute it.

```ts
import { OlympusEngine, type OwnerCommand, type Outcome, type Proposal } from '@olympus/controller';

async function handle(engine: OlympusEngine, command: OwnerCommand, signal: AbortSignal,
                      askServer: (proposal: Proposal) => Promise<Outcome>) {
  const proposal = await engine.interpretCommand(command, signal);
  engine.recordOutcome(await askServer(proposal));
  return engine.recall({
    worldId: proposal.worldId, agentId: proposal.agentId, query: 'oak logs', limit: 4,
  });
}
```

- Construct one shared `new OlympusEngine({ database, ownerIds })` for the server and call `engine.close()` on shutdown.
- A command carries a fresh request UUID, authenticated owner UUID, optional owner name, instruction and observation. Required observation fields are `worldId`, `agentId`, `alias`, `health` and `food`. Supply `allowedActions`, `inventory`, `visiblePlayers`, `recipes` and `placements` from current server knowledge. Omitted capabilities permit waiting only. Item names have no namespace.
- A proposal contains request, world and agent IDs, `action` and `source`. Resolve one of `wait`, `follow`, `collect_logs`, `craft`, `place` or `speak`. Counts and recipe repetitions are 1–64. Plain speech is limited to 160 UTF-16 code units. A trusted outcome contains the same IDs, a detail string and `succeeded`, `failed` or `cancelled`.
- `generateDialogue(command, signal)` limits output to speech or waiting. `evaluateSituation({requestId, observation, trigger}, signal)` requires a trusted event and an agent profile with autonomous or civilization mode. These are library functions. The current server bridge calls only `interpretCommand` and `recordOutcome`.
- `remember`, `correctMemory`, `recall` and `summarizeMemory` support typed, attributed facts. Extractive summaries truncate whole records to fit model context. `getCapabilities()`, `getUsageStatus()`, `checkAvailability(signal)` and `unload(signal)` expose configuration, usage, aggregate readiness and idle local model unloading.
- The default database is `controller/run/memory.sqlite` in development. SQLite WAL transactions guard migrations, proposals, outcomes and corrections. Commands are idempotent by world, agent, request and input hash. A conflicting retry fails. A proposal can be replayed, so executors must reject unsolicited or already executed IDs. The first verified terminal report creates one episodic memory. Disconnection can lose an undelivered outcome. There is no automatic replay of actions.
- Personal memories stay within a world and agent. Only explicit settlement memories cross agents in that world. Recall combines up to 128 full-text matches with 64 recent records, ranking by token coverage, confidence, importance and age. The database includes proposals, private replies and outcome details. Restrict file access, stop the controller before copying it and keep backups private. Storage has no automatic retention limit or application-layer encryption.

## Bridge and verification

The launcher injects `OLYMPUS_BRIDGE_PORT` and a fresh 32-byte hexadecimal `OLYMPUS_BRIDGE_TOKEN` into the Gradle child. Keep process environments private and avoid verbose environment dumps. TCP binds to an ephemeral port on 127.0.0.1. Version 1 uses newline-delimited UTF-8 JSON, at most 32,768 bytes per frame before LF. Within two seconds Java sends a `hello` bearing version 1, a fresh 32-byte hex nonce and the hex HMAC-SHA256 of `java:` plus that nonce. The key is the ASCII token. Node answers `ready` with version 1 and a proof using `node:` instead. Used nonces are refused. Restart after 4,096 accepted sessions. This authenticates the endpoints on a trusted host. Traffic on the loopback socket is plaintext.

A new valid session replaces the old one. The server sends `ping`, `request`, `cancel` and `outcome`. The controller returns `pong`, `proposal` or a short `error` code. There are at most 32 pending requests per connection. Cancellation and disconnect abort pending listeners. A malformed frame closes the session unless an invalid request can be identified safely. No arbitrary evaluator or remote management endpoint is exposed.

`npm run check` type-checks. `npm test` builds and runs Node tests against disposable databases, loopback sockets, an HTTP fixture and simulated API responses without reading real credentials. On 2026-12-17, Apple Silicon with Node 24.15.0 and npm 11.12.1 passed 31 tests. These tests do not establish live model behavior, OS keyring access, Windows compatibility or survival outcomes. See [server testing](../docs/TESTING.md) for gameplay evidence.

An isolated `npm run smoke -- --offline` run with a deliberately invalid relative `OLYMPUS_INSTANCE_DIR` also passed on December 17, 2026. The two server processes independently authenticated with the local controller. Their survival checks completed in 390 and 1,854 ticks. The second phase observed deterministic log collection and two crafting decisions. Gradle reported 2 minutes 36 seconds with the local dependency cache, Temurin 25.0.5 and no external inference.
