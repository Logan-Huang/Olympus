# Testing

Run commands from the repository root with JDK 25. Use `.\gradlew.bat` on Windows. The build verifies the wrapper distribution and pinned artifact digests. Gradle uses the official [Minecraft version manifest](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json) server artifact URL pinned in `server/build.gradle`. The official server bundle stays in the Gradle cache. Its SHA-256 is pinned in `gradle/verification-metadata.xml`.

## Automated checks

1. Run `./gradlew clean build --no-build-cache --warning-mode all`. Check the unit XML in `server/build/test-results/test`. Tests pin the Atlas UUID, ten unique identities, alias changes and invalid inputs. No server or EULA file is needed for unit tests.
2. Follow the EULA instructions in the [README](../README.md). Run `./gradlew :server:smokeTest --console=plain`. Each invocation uses a new `server/build/smoke/<random-id>` directory, port 0 on loopback, online mode, normal difficulty and a flat world. Random mob spawning is disabled inside the fixture. Gradle's `--offline` skips dependency downloads with a warm cache. It does not disable Minecraft Services.
3. Require both `SMOKE PASSED` lines and Gradle success. Inspect `FOLLOW`, `BENCH`, `INTERACTION`, `NAVIGATION`, `DEFENSE`, `REFLEX`, `SURVIVAL` and warnings. A missing marker, nonzero exit, assertion or timeout fails the build. `clean` removes test worlds. It leaves the development world alone.

Phase one uses real Brigadier execution at different permission levels. It rejects insufficient privilege, unknown and duplicate identities and new joins while stopped. It cancels pending joins, verifies an empty inventory, checks a player-list add through the packet codec and observes removal via a test connection. A fixture then supplies seven logs, lowers hunger and applies damage. Rejoin must preserve UUID, position, items and vitals. A stationary target checks per-tick walking displacement, stop, restart and arrival. All ten players must coexist with separate inventories. Fatal damage must produce a new living entity with the same identity. Shut down with Atlas connected.

Phase two loads the same world in a new process and checks saved state. The fixture inserts a magma hazard and a log. Atlas must refuse the unsafe walk, remain stopped when the hazard disappears, break the log using bare-handed Carpet attack input over at least 60 ticks and pick up the drop while walking. Atlas next navigates around a fence, jumps onto a platform, steps down and stops when the target vanishes. Separate fixtures check hostile identification, attack timing, interrupted and completed eating, fire, surfacing, shield use, retreat and stop.

Hermes starts empty. The test supplies a four-log trunk and leaves, a stone block, a furnace and a chest. It checks a cancelled swing, a cow crossing the target ray, refusal to continue mining occupied stone, four actual pickups, material costs for planks, sticks and a table, real table placement, a wooden pickaxe, stone mining, durability usage, charcoal production, torch crafting and placement, and a two-item chest round trip. Run `./gradlew :server:smokeSkills --console=plain` to isolate this part in a new world. This fixture does not prove automatic resource discovery in arbitrary terrain.

For the optional controller, use Node 24.15+ in the 24.x line. Run `npm ci`, `npm test`, then `npm run smoke -- --offline` from `controller` with Gradle caches warmed. The controller creates a temporary SQLite database for smoke and launches the same two phases with per-launch authentication. Look for `event=controller_connected` in each process and deterministic `Logs` and `CraftItem` decisions before the matching inventory checks. Automated tests must not use paid APIs, real credentials or external inference.

## Manual acceptance

- Use `./gradlew :server:runServer --console=plain`. Check the log for the loopback address. Connect an authenticated, unmodified 26.4 Java client. Verify that an ordinary player cannot access `/olympus`. Use server console commands for the rest.
- Spawn Atlas and confirm one TAB entry, a distinct name, player model and default skin. Compare a second agent. Check head and body rotation, walking, sprint, arm animation, held items and armor as inputs become available. Record the client build and screenshots with permission.
- Follow a nearby human on open level terrain, then try an obstruction and logout. Check that movement ceases. Stop during a walk, resume, and verify no task restarts by itself. Test respawn and rejoin after legitimate item pickup. Keep test setup separate from real play.
- Repeat on Windows x86-64 before claiming cross-platform support. Track join latency, server warnings, disconnect handling and resource usage over longer runs.

## Additional dedicated server scenarios

Use `./gradlew :server:smokeBase --offline --console=plain` with cached dependencies. Substitute any task below. To run with the controller use `npm run smoke -- --offline :server:smokeBase` from `controller`. This runs the restart suite first. Each extra task has its own temporary world. Do not run `clean` while any suite is active.

| Task | Evidence and test-only setup |
| --- | --- |
| `smokeSkills` | Isolates the survival chain and farming. Includes an adult animal and crop fixture, rejected unripe crops, missing seed checks and replanting. |
| `smokeBase` | Three fresh spawns, four small test trees, eight exposed stone blocks and clear work space. No supplied items. Assert door, torch, roof, walls, clear interior, stations, leftover materials and daytime completion. Look for `event=door_verified` and `event=project_end`. |
| `smokeGeometry` | Isolates placement over loose leaf litter and short grass using test-only planks, torch and door. This is a geometry check only. |
| `smokeNatural` | Normal generation with seed 20261217, ordinary mob spawning and no arranged resources. Ends on the first collected log among three explorers. |
| `smokeInitiative` | Empty agent on flat ground near a tree. Verify manual inactivity, assisted crafting, walking home, explicit pause and resume and independent supply work. |
| `smokeCivilization` | The same empty-inventory site as the base scenario. Assign three civilization modes without issuing a building order. |
| `smokeDesign` | A rotated 5 × 5 oak design with supplied materials. Verify 58 cells and 57 placements across five columns. |
| `smokeImport` | Generate a test-only Sponge v3 file and preview it asynchronously. Start all three workers empty and check the resulting shelter and stations. |
| `smokeWaypoints` | Isolated position change for test setup. Walk 56 blocks around a trench and wall, cancel and resume. Check arrival, three-block descent without damage and a timed cut through a natural leaf beside the agent. |
| `smokeWilderness` | Experimental full build on seed 8675309 in normal generation without fixtures. Override the seed with `-PwildernessSeed=1`. Spawn locations vary. This deliberately fails on any halted build, even when declining unsafe work is correct. On success the fixture saves the observed frame as `wilderness-completed.json` in its own disposable folder. Open that file with the desktop viewer before running Gradle clean. |
| `smokeHandoff` | Single chest, three agents and five test logs. Check cancellation, shortfall, contention, verified counts and latest observations. |
| `smokeRepair` | Starts with the geometry test world. Restart the server, refuse an unrecorded cell, remove a test wall plank, then verify separate manual and opt-in automatic repairs with one supplied plank each. |
| `smokeEquipment` | Select and wear four armor pieces and a shield from a full inventory. Interrupt the task, change an item and check that a new request is required. Refuse daytime sleep, cancel a nighttime attempt, re-enter the bed and wake at dawn. See [equipment](EQUIPMENT.md). |
| `smokeRelief` | Immobilize Hermes in a test enclosure. Give the leader and other side builder their own materials. Athena must gather three more logs, craft twelve extra boards and build both walls. |
| `smokeEndurance` | Ten empty players in normal generation, autonomous mode, no player edits. Check stable roster, survival abilities, live telemetry and task activity. See [performance](PERFORMANCE.md) for duration and measurements. |
| `smokeArchitecture` | Three empty players. Verify the generated house in the world, its depression fill, roof directions, receipts and builder descent. Try `-Pwatchtower=true`, `-Psettlement=true`, `-PwoodTrim=true`, `-PblockedYard=true` or `-PhouseStyle=nordic` separately. |
| `smokeWorks` | Apollo has a prepared outdoor lane, tools, seeds and construction materials. Test a refusal without a shovel, path, planting, wall, bench, light post, workshop, footbridge over air, lit porch, raised balconies in both widths, ladder access and temporary support removal. |
| `smokeLodge` | 15 × 9 lodge with prepared stock. Add `-PlodgeTerrain=true` for rotation and paid footings, or `-PlodgeGather=true -PlodgeStone=true` for a grove, exposed stone and three empty inventories. Targets 100 TPS in a disposable fixture. See [construction evidence](ARCHITECTURE_TRIALS.md). |
| `smokePeers` | Test limited peer handoff after a directed share. Refuse a new or replaced chest and check exact transfers and cooldowns. |

For a generated-world lodge, use `./gradlew :server:smokeWilderness -PwildernessSeed=1 -PwildernessLodge=true`. It can take up to 52 minutes. Add `-PfastProbe=true` for an accelerated 100 TPS target. This switch only applies to the isolated wilderness task. Isolate performance measurements from such tests. An unavailable site, inventory loss, a lost route or normal combat can halt a project.

[Design studio checks](SCHEMATICS.md#developer-checks) cover the separate export pipeline including the game's own block support rules and structural checks. The desktop tests also cover grade propagation, supported doors and ladders, continuous stairs, circulation, deterministic seeds and handedness.

### Conversations and real model checks

After `npm --prefix controller run build` the default command `node scripts/verify-conversations.mjs` launches an ephemeral seed 1 instance, with port 0 and all provider settings stripped. It checks three logins, parallel conversations during a task, a rotated preview, cancellation, paused-agent rejection, a clean exit and an empty inbox. Use it only with acceptance in the development installation. No live provider is required.

`node scripts/verify-conversations.mjs --local` explicitly opts in to a running local Ollama service and the two tags in [Play](PLAY.md). It additionally checks model-only replies, validated architecture and actual timing. Append two tags after `--local` to override the pair. To test construction as well, put `--house` before `--local`. It starts from empty inventories, waits for the approved plan, orders the build, asks both models questions while working and checks completion before nightfall. The script keeps a successful private copy of the world and its final telemetry under `.work/crew-*`. It preserves no EULA file there. For per-block inspection in normal generation, use `./gradlew :server:smokeWilderness -PwildernessSeed=1 -PwildernessHouse=true --offline`. Some spawn points will fail these tests.

The restart test stores a home in the first process and verifies that the second accepts the return order before cancelling it for the hazard fixture. The actual walk is tested in `smokeInitiative`. These probes never run in a development or packaged world.

Run `node scripts/verify-conversations.mjs --ten` for ten local deterministic replies. Add `--local` after `--ten` for a two-model run, after starting the local service. The script assigns five slots to each tag, checks cancellation and independent work, sends ten private questions concurrently, then asks Athena to choose the style, size and material of a terrain-aligned house. The local mode fails on a fallback answer. No design in this test grants build permission.
