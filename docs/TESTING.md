# Testing

Run commands from the repository root with JDK 25. Use `.\gradlew.bat` on Windows. The build verifies the wrapper distribution and pinned artifact digests. Gradle uses the official [Minecraft version manifest](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json) server artifact URL pinned in `server/build.gradle`. The official server bundle stays in the Gradle cache. Its SHA-256 is pinned in `gradle/verification-metadata.xml`.

## Automated checks

1. Run `./gradlew clean build --no-build-cache --warning-mode all`. Check the unit XML in `server/build/test-results/test`. Tests pin the Atlas UUID, ten unique identities, alias changes and invalid inputs. No server or EULA file is needed for unit tests.
2. Follow the EULA instructions in the [README](../README.md). Run `./gradlew :server:smokeTest --console=plain`. Each invocation uses a new `server/build/smoke/<random-id>` directory, port 0 on loopback, online mode, normal difficulty and a flat world. Random mob spawning is disabled inside the fixture. Gradle's `--offline` skips dependency downloads with a warm cache. It does not disable Minecraft Services.
3. Require both `SMOKE PASSED` lines and Gradle success. Inspect `FOLLOW`, `BENCH`, `INTERACTION`, `NAVIGATION`, `DEFENSE`, `REFLEX`, `SURVIVAL` and warnings. A missing marker, nonzero exit, assertion or timeout fails the build. `clean` removes test worlds. It leaves the development world alone.

Phase one uses real Brigadier execution at different permission levels. It rejects insufficient privilege, unknown and duplicate identities and new joins while stopped. It cancels pending joins, verifies an empty inventory, checks a player-list add through the packet codec and observes removal via a test connection. A fixture then supplies seven logs, lowers hunger and applies damage. Rejoin must preserve UUID, position, items and vitals. A stationary target checks per-tick walking displacement, stop, restart and arrival. All ten players must coexist with separate inventories. Fatal damage must produce a new living entity with the same identity. Shut down with Atlas connected.

Phase two loads the same world in a new process and checks saved state. The fixture inserts a magma hazard and a log. Atlas must refuse the unsafe walk, remain stopped when the hazard disappears, break the log using bare-handed Carpet attack input over at least 60 ticks and pick up the drop while walking. Atlas next navigates around a fence, jumps onto a platform, steps down and stops when the target vanishes. Separate fixtures check hostile identification, attack timing, interrupted and completed eating, fire, surfacing, shield use, retreat and stop.

Hermes starts empty. The test supplies a four-log trunk and leaves, a stone block, a furnace and a chest. It checks a cancelled swing, four actual pickups, material costs for planks, sticks and a table, real table placement, a wooden pickaxe, stone mining, durability usage, charcoal production, torch crafting and placement, and a two-item chest round trip. Run `./gradlew :server:smokeSkills --console=plain` to isolate this part in a new world. This fixture does not prove automatic resource discovery in arbitrary terrain.

For the optional controller, use Node 24.15+ in the 24.x line. Run `npm ci`, `npm test`, then `npm run smoke -- --offline` from `controller` with Gradle caches warmed. The controller creates a temporary SQLite database for smoke and launches the same two phases with per-launch authentication. Look for `event=controller_connected` in each process and deterministic `Logs` and `CraftItem` decisions before the matching inventory checks. Automated tests must not use paid APIs, real credentials or external inference.

## Manual acceptance

- Use `./gradlew :server:runServer --console=plain`. Check the log for the loopback address. Connect an authenticated, unmodified 26.4 Java client. Verify that an ordinary player cannot access `/olympus`. Use server console commands for the rest.
- Spawn Atlas and confirm one TAB entry, a distinct name, player model and default skin. Compare a second agent. Check head and body rotation, walking, sprint, arm animation, held items and armor as inputs become available. Record the client build and screenshots with permission.
- Follow a nearby human on open level terrain, then try an obstruction and logout. Check that movement ceases. Stop during a walk, resume, and verify no task restarts by itself. Test respawn and rejoin after legitimate item pickup. Keep test setup separate from real play.
- Repeat on Windows x86-64 before claiming cross-platform support. Track join latency, server warnings, disconnect handling and resource usage over longer runs.
