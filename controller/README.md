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
olympus talk Atlas What are you doing?
olympus architect Atlas Design a 7x6 Nordic shelter with spruce
```

A request can fail if the player cannot reach a tree, lacks materials or stops work. `craft 3 planks` requests three recipe executions. Other direct instructions include `wait`, `follow me` from a visible player, `follow AI.Hermes`, and `place oak planks at 4 65 -1` when the server has offered that exact placement. Names and available recipes come from the current server observation. Commands have one action each. Unsupported requests return a safe wait proposal. Model-free play includes the [action grammar](src/policy.ts), short role and status replies and [architecture previews](src/design.ts). A preview never authorizes construction. Private dialogue is independent of movement and building. If a provider fails, recognized questions and supported designs return local results marked `fallback`. Cancellations never produce replies.

## Architecture briefs

The design channel accepts a bounded English vocabulary. Try one of the following when Athena is online.

```text
olympus architect Athena Design a cozy 5 by 7 Japanese house in dark oak.
olympus architect Athena Sketch a 7x7 oak watchtower with terrain-aware orientation.
olympus architect Athena Design a Forest House in spruce with automatic terrain alignment.
olympus architect Athena Sketch a woodland manor.
olympus architect Athena Design a 7x6 Nordic house in spruce facing east.
```

Forest House, lodge, mansion, manor and grand gabled hall all select the 15×9 lodge. The local default uses spruce with automatic terrain alignment. An open brief such as `Design a grand home` lets the model choose a style, including a full-size lodge. No other style can use its footprint.

Explicit style, material, width, depth and entrance direction become fixed constraints. A model may fill only missing fields. When all five are supplied, the controller can return the preview locally. `auto` or `terrain-aware` lets the server choose the entrance during site survey. North, east, south and west correspond to 0, 90, 180 and 270 degrees clockwise from the original blueprint. Dimensions describe the footprint before rotation. Conflicting requirements, outside sizes, unknown styles or unrecognized words can decline the brief before a model call. Retry with a short description using one supported style and one material. Always review the preview before ordering a build.

## Settings

Optional development environment variables are local to the process. The [provider guide](../docs/PROVIDERS.md) covers eligibility, privacy, opt-in and routing.

| Setting | Effect |
| --- | --- |
| `OLYMPUS_OWNER_IDS` | Comma-separated lowercase UUIDs of additional authenticated administrators. Default is console only. |
| `OLYMPUS_MODEL` | Explicitly choose an installed local Ollama model. Omit to use deterministic interpretation. |
| `OLYMPUS_MODELS` | Optional JSON by original roster slot, e.g. `{"Atlas":"small:1b","Athena":"large:3b","Hermes":null}`. Omitted slots inherit the default. Explicit null is deterministic. |
| `OLYMPUS_PROFILE` | `eco`, `balanced` (default) or `maximum`. Changes controller resources only. |
| `OLYMPUS_PROVIDERS_FILE` | Path to a private JSON routing file. Mutually exclusive with `OLYMPUS_MODEL` and `OLYMPUS_MODELS`. |
| `OLYMPUS_CHAT_TRIAGE` | `0` turns off local categories for unanswered public chat. On by default in development launches with a local model. Never on in smoke tests. See [ADR 0023](../docs/DECISIONS/0023-unanswered-chat-categories.md). |
| `OLYMPUS_TRIAGE_MODEL` | Optional installed local Ollama model for those categories. Default is the smallest installed model already assigned to a player. |
| `OLYMPUS_PAID_SERVICES` | Explicit additional per-launch permission for the comma-separated developer API services in the file. Empty by default. |
| `OLYMPUS_INSTANCE_DIR` | Absolute, trusted data root for a deliberate development launch. Uses its own `server/run` and `controller/run`. Requires separate EULA acceptance. Ignored by smoke tests. |

Use `npm run plan -- help` for the optional [ChatGPT plan CLI](../docs/PROVIDERS.md#interactive-chatgpt-plan). It requires interactive sign-in, account selection, explicit player assignments, a request cap and fresh per-launch confirmation. It is limited to direct console dialogue and architecture previews. The normal launcher, native app and smoke tests never open a plan session.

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
- A command carries a fresh request UUID, authenticated owner UUID, optional owner name, instruction and observation. Required observation fields are `worldId`, `agentId`, `alias`, `health` and `food`. Supply `allowedActions`, `inventory`, `visiblePlayers`, `recipes` and `placements` from current server knowledge. For dialogue, optional `team` contains up to fifteen server-provided `{alias, task}` entries. Omitted capabilities permit waiting only. Item names have no namespace.
- A proposal contains request, world and agent IDs, `action` and `source`. Resolve one of `wait`, `follow`, `collect_logs`, `craft`, `place` or `speak`. Counts and recipe repetitions are 1–64. Plain speech is limited to 160 UTF-16 code units. A trusted outcome contains the same IDs, a detail string and `succeeded`, `failed` or `cancelled`.
- `generateDialogue(command, signal)` limits output to speech or waiting. `evaluateSituation({requestId, observation, trigger}, signal)` requires a trusted event and an agent profile with autonomous or civilization mode. `designArchitecture(command, signal)` only proposes a `design` or a wait. Styles are medieval, nordic, rustic, japanese, modern, greek, gothic, fantasy, watchtower and lodge. Ordinary houses can be 5 or 7 wide and 5, 6 or 7 deep. A watchtower requires 7×7 and a lodge requires 15×9. `turns` denotes quarter-turns clockwise or −1 for automatic terrain orientation. See [schemas](src/contracts.ts) for the wood list.
- `warmup()` preloads up to two distinct local models on balanced or three on maximum without waiting for a game request. `agentInference(agentId)` reports the assigned target, latest health, pending work and last response source, queue and elapsed time. The local two-second `olympus-memory.json` snapshot also reports queue limits, counters, provider usage and agent biographies.
- `remember`, `correctMemory`, `recall` and `summarizeMemory` support typed, attributed facts. Extractive summaries truncate whole records to fit model context. `getCapabilities()`, `getUsageStatus()`, `checkAvailability(signal)` and `unload(signal)` expose configuration, usage, aggregate readiness and idle local model unloading.
- The default database is `controller/run/memory.sqlite` in development. SQLite WAL transactions guard migrations, proposals, outcomes and corrections. Commands are idempotent by world, agent, request and input hash. A conflicting retry fails. A proposal can be replayed, so executors must reject unsolicited or already executed IDs. The first verified terminal report creates one episodic memory. A later outcome or experience that reuses an ID with different facts is logged as `event=report_conflict` and ignored, keeping the first report and the link. An outcome for an unknown proposal, including one under another player's ID, still closes the link. Disconnection can lose an undelivered outcome. There is no automatic replay of actions.
- Personal memories stay within a world and agent. Only explicit settlement memories cross agents in that world. Recall combines up to 128 full-text matches with 64 recent records, ranking by token coverage, confidence, importance and age. The database includes proposals, private replies and outcome details. Restrict file access, stop the controller before copying it and keep backups private. Storage has no automatic retention limit or application-layer encryption.

## Bridge and verification

The launcher injects `OLYMPUS_BRIDGE_PORT` and a fresh 32-byte hexadecimal `OLYMPUS_BRIDGE_TOKEN` into the Gradle child. Keep process environments private and avoid verbose environment dumps. TCP binds to an ephemeral port on 127.0.0.1. Version 1 uses newline-delimited UTF-8 JSON, at most 32,768 bytes per frame before LF. Within two seconds Java sends a `hello` bearing version 1, a fresh 32-byte hex nonce and the hex HMAC-SHA256 of `java:` plus that nonce. The key is the ASCII token. Node answers `ready` with version 1 and a proof using `node:` instead. Used nonces are refused. Restart after 4,096 accepted sessions. This authenticates the endpoints on a trusted host. Traffic on the loopback socket is plaintext.

A new valid session replaces the old one. The server sends `ping`, `world`, `request`, `dialogue`, `architecture`, `situation`, `experience`, `cancel` and `outcome`. The controller returns `pong`, `proposal` or a short `error` code. There are at most 32 pending requests per connection. Cancellation and disconnect abort pending listeners. A malformed frame closes the session unless an invalid request can be identified safely. No arbitrary evaluator or remote management endpoint is exposed.

`npm run check` type-checks. `npm test` builds and runs Node tests against disposable databases, loopback sockets, an HTTP fixture and simulated API responses without reading real credentials. On 2026-12-17, Apple Silicon with Node 24.15.0 and npm 11.12.1 passed 54 tests, including simulated OAuth with signed fixtures and a real loopback callback, model isolation, two concurrent conversations and preview-only permissions. These tests do not establish live model behavior, OS keyring access, Windows compatibility or survival outcomes. See [server testing](../docs/TESTING.md) for gameplay evidence.

An isolated `npm run smoke -- --offline` run with a deliberately invalid relative `OLYMPUS_INSTANCE_DIR` also passed on December 17, 2026. The two server processes independently authenticated with the local controller. Their survival checks completed in 390 and 1,854 ticks. The second phase observed deterministic log collection and two crafting decisions. Gradle reported 2 minutes 36 seconds with the local dependency cache, Temurin 25.0.5 and no external inference.
