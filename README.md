# Olympus

A private Minecraft Java survival server for playing alongside ten persistent simulated players. Run a dedicated Fabric server with bounded navigation, survival skills and optional local language control. The server can run by itself. The controller adds typed instructions, local memory and optional model inference. See [current evidence and limits](docs/PROGRESS.md).

## Desktop

The [private package guide](distribution/README.md) covers macOS app builds, Windows installer builds and the separate data directory. The [desktop guide](desktop/README.md) covers the native controls and read-only viewer. The native app manages the local server, agents, world observations, construction previews, local model preferences and offline backups. For a development launch with the Java and EULA prerequisites below, use Node 24.15+ in the 24.x line and a working Rust toolchain.

```sh
cd controller
npm ci --ignore-scripts
npm run build
cd ../desktop
npm ci --ignore-scripts
npm run tauri dev
```

Use one launcher at a time. The packaged app has a separate data directory and its own acceptance screen.

## Run locally

Use a **JDK 25** on your PATH and in `JAVA_HOME`. Use a licensed Minecraft Java Edition **26.4** client for human play. The standalone server requires neither Node nor extra accounts for agents. The wrapper downloads Gradle, the official server and server-side dependencies on first use. The server reserves up to 2 GiB of Java heap. See [version pins and rationale](docs/DECISIONS/0001-server.md).

From the repository root on macOS or Linux, run the following. On Windows use `.\gradlew.bat` in place of `./gradlew`.

```sh
./gradlew clean build
./gradlew :server:runServer --console=plain
```

Before the first launch on a new checkout, read the [Minecraft EULA](https://www.minecraft.net/en-us/eula). If you agree, create `server/run/eula.txt` containing `eula=true`. The launcher checks this file without accepting for you. It is ignored by Git. The local server generates its world in `server/run/world`. Wait for `Done` and join **127.0.0.1:25565** via Multiplayer → Direct Connection. Login requires Minecraft Services. Never disable authentication to resolve a connection problem.

Type commands without a leading slash in the server terminal. In game, use the slash and a human account with administrator privileges (level 3 or higher). The console is sufficient for all operations. Replace `YourName` with the exact online player name. Wait for Atlas to join and stand nearby on clear, flat ground before using follow.

```text
olympus spawn Atlas
olympus list
olympus status
olympus follow Atlas YourName
olympus stop Atlas
olympus remove Atlas
```

| Command | Effect |
| --- | --- |
| `/olympus spawn <alias>` | Queue a normal login at world spawn or the player's saved location. Check the join message or list for completion. |
| `/olympus remove <alias>` | Cancel a pending login or disconnect and save a managed player. |
| `/olympus list` | Show the ten slots and their current activity. |
| `/olympus status` | Show the stop state, counts and server tick duration. |
| `/olympus follow <alias> <player>` | Follow an online, visible player within 32 blocks. Use the full name such as `AI.Hermes` for another simulated player. |
| `/olympus inspect <alias>` | Show identity, health, food, block position and work or last result. |
| `/olympus gather <alias> <count>` | Gather up to 64 visible, naturally foliated logs. Each pickup must increase inventory. |
| `/olympus mine <alias> <x> <y> <z>` | Approach and mine one visible log or stone block. Stone requires a pickaxe. |
| `/olympus craft <alias> <recipe> [times]` | Make 1–64 batches. Try `planks`, `sticks`, `crafting_table` or `wooden_pickaxe`. Larger recipes need a visible table. |
| `/olympus place <alias> <item> <x> <y> <z>` | Use an inventory item on a reachable face to place a plank, dirt, cobblestone, door, torch, table, chest or furnace. |
| `/olympus smelt <alias> <recipe> <count> <x> <y> <z>` | Use a visible empty cold furnace and carried fuel. Try `charcoal` with a log and plank. |
| `/olympus deposit <alias> <item> <count> <x> <y> <z>` | Transfer unmodified items into a designated visible single chest. Replace `deposit` with `withdraw` for the reverse direction. |
| `/olympus share <from> <to> <item> <count> <x> <y> <z>` | Coordinate a deposit and pickup through one visible single chest. Both players must be idle. |
| `/olympus stock` | Inspect the last observed contents of up to three recent chests. Always recheck the actual menu before relying on remembered stock. |
| `/olympus equip <alias>` | Fill empty armor and offhand slots from carried, eligible [armor and shields](docs/EQUIPMENT.md). |
| `/olympus sleep <alias> <x> <y> <z>` | Approach a visible overworld bed and try to sleep when vanilla permits. |
| `/olympus combat <alias> <true or false>` | Opt into or disable melee defense for the session. Off by default. |
| `/olympus quarry <alias> <count>` | Look for exposed stone and collect cobblestone with a carried pickaxe. |
| `/olympus farm <alias> <x> <y> <z>` | Harvest a ripe crop and replant. Carry planting stock first. |
| `/olympus feed <alias> <x> <y> <z>` | Offer carried wheat to an eligible adult cow or sheep near the target. |
| `/olympus ask <alias> <instruction>` | Request a starter project or send an instruction to the local controller. |
| `/olympus talk <alias> <message>` | Ask a private question through the controller. Replies have no gameplay authority. A new request replaces current work. |
| `/olympus base <leader> <left> <right>` | Start a three-person shelter project. Check with `/olympus project`. |
| `/olympus design <width> <depth> <wood> <turns>` | Preview a rectangular design. See [geometry and limits](docs/IMPORTS.md). |
| `/olympus preview <filename>` | Read an existing local JSON, NBT, Sponge or Litematica shelter file. |
| `/olympus build <leader> <left> <right>` | Construct the approved preview with matching materials. |
| `/olympus repair <alias> <x> <y> <z>` | Use a carried replacement for a previously recorded placement within reach. |
| `/olympus maintain <alias> <true or false>` | Opt a civilization player into replacing visible gaps in the last completed shelter with carried matching boards. Off by default. |
| `/olympus mode <alias> <level>` | Set manual, assisted, autonomous or civilization for this session. Changing it cancels that player's work. |
| `/olympus priority <alias> <focus>` | Set balanced, wood, stone or tools for idle decisions. |
| `/olympus sethome <alias>` | Remember the player's current safe standing position in this world. |
| `/olympus home <alias>` | Walk home if a safe local route is available in this dimension. |
| `/olympus profile <profile>` | Set server background work to auto, eco, balanced or maximum. |
| `/olympus cancel [alias]` | Cancel work without pausing survival reflexes. Omit the alias for all current jobs. |
| `/olympus group home` | Send each online agent to its own saved home. Group commands report individual refusals. |
| `/olympus group follow <player>` | Ask each online agent to follow a visible player. |
| `/olympus group mode <level>` | Set an autonomy level on all active agents. Use `group priority <focus>` for their shared priority. |
| `/olympus group resume` | Unpause individuals after the global lock has been lifted. |
| `/olympus stop <alias>` | Cancel one task or pending login and pause reactions until a new order or resume. |
| `/olympus stop` | Immediately cancel all inputs and pending joins. Block new tasks and joins. Players still experience survival physics and damage. |
| `/olympus resume [alias]` | Unlock global controls or resume a paused agent. Independent players can pick new tasks. |

Use plain **`stop`** in the server console to save the world and shut down. After restart, spawn the desired players again. Identities and inventories persist in the world. Tasks do not resume automatically.

Following stops near 2.5 blocks. The walker can route around obstacles, jump and step down. Lost visibility, danger, stalls or a five-minute deadline can end following. Look for `event=task_end` in the log. Use absolute coordinates for console orders. Relative coordinates resolve against the command source.

### Build a starter shelter

Use a fresh world in daylight. Choose a clear flat site with nearby trees and exposed stone. Protect existing builds before giving orders. Spawn three players, wait until all are idle within 24 blocks of the leader, then issue the order.

```text
olympus spawn Atlas
olympus spawn Hermes
olympus spawn Athena
olympus list
olympus ask Atlas Build us a starter base before nightfall.
olympus project
```

This phrase works without a model or controller. An allowlisted human administrator can also send the exact sentence in signed chat. The three players survey a 3 × 4 site and work yard, gather from local trunks, make boards and tools and build from the rear wall to the door. A worker who runs out of reachable trees can follow a teammate’s harvest report. On the default starter plan, a supplied side builder can gather extra boards and take over the opposite wall. With sufficient accessible stone the leader makes a furnace, charcoal and torches. A missing site or inaccessible supplies can halt the team. The [repeatable test](docs/TESTING.md) uses arranged terrain and three empty inventories. For an unmodified generated world, run `./gradlew :server:smokeWilderness -PwildernessSeed=1 --console=plain`. One run produced a lit shelter, another an unlit shelter, and earlier runs exposed navigation failures. The test uses a new world in a disposable folder and shuts down automatically. See [results and caveats](docs/PROGRESS.md).

Manual is the default. Assisted work can gather missing inputs for small requests for planks, sticks or a table. Autonomous players work toward finite inventory targets and back off after failures. Three idle civilization players can initiate a shared starter project when there is no saved build, active project or pending preview. Changing a mode resets its failure counter. Health and hazard reflexes remain active unless paused. Use `olympus stop` to cancel all work immediately.

### Optional local controller

Use Node 24.15 or later in the 24.x line. Stop any existing development server first. From the repository root, run these commands.

```sh
cd controller
npm ci
npm test
npm run dev
```

Wait for `olympus status` to show `controller=ready`. Spawn Atlas, then try `olympus ask Atlas gather 3 logs` near visible trees. Check `olympus inspect Atlas` before asking `olympus ask Atlas craft 3 planks`. The count means batches of four planks. A new order supersedes the current task. Use `olympus stop` for emergency cancellation.

The server console is authorized by default. To enable in-game instructions, set `OLYMPUS_OWNER_IDS` to comma-separated authenticated player UUIDs before launching. Each must also have administrator permission. Signed chat such as `@Atlas follow me` uses the same owner check. Chat is visible to other players. Use the command for private instructions. No model is required for the built-in phrases. To enable local inference set `OLYMPUS_MODEL` to an installed Ollama model name. Review [providers](docs/PROVIDERS.md) first. The controller stores local SQLite data in `controller/run`.

## Configure and develop

Protect existing builds **before** allowing work. While stopped, create `server/run/config/olympus-protected.txt` with one inclusive box per line. Use the dimension identifier followed by minimum X Y Z and maximum X Y Z. For example, `minecraft:overworld -10 -64 -10 10 319 10` reserves the column around the origin. An invalid box prevents startup. A visible tree can be part of someone's landscaping. Olympus cannot infer ownership reliably. Keep all administrator, Carpet player and scripting privileges restricted to trusted people.

The default slots are Atlas, Athena, Apollo, Hephaestus, Hades, Demeter, Artemis, Ares, Hermes and Poseidon. To rename a player, create `server/run/config/olympus.properties` while stopped, with one override per line such as `Atlas=Pioneer`. Use 1–13 ASCII letters, digits or underscores and unique aliases. Restart, then use `olympus spawn Pioneer`. The reserved profile becomes `AI.Pioneer` and keeps Atlas's UUID.

The standalone mod artifact is `server/build/libs/olympus-0.1.0.jar`. The Gradle launcher supplies the pinned runtime. The jar alone requires a matching Fabric server, Fabric API and Carpet. Never copy a game jar or the smoke fixture into the mods directory. Run `./gradlew :server:smokeTest` for the two-launch integration suite. See [tests](docs/TESTING.md), [measured performance](docs/PERFORMANCE.md), [current status](docs/PROGRESS.md) and [next steps](docs/SESSION_HANDOFF.md).

[Vision](docs/VISION.md) · [Roadmap](docs/ROADMAP.md) · [Architecture](docs/ARCHITECTURE.md) · [Survival contract](docs/SURVIVAL_RULES.md) · [Inference policy](docs/PROVIDERS.md) · [Contributor instructions](AGENTS.md)
