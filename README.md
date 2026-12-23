# Olympus

A private Minecraft Java survival server for playing alongside 25 persistent simulated players. Run a dedicated Fabric server with bounded navigation, survival skills and optional local language control. The server can run by itself. The controller adds typed instructions, local memory and optional model inference. See [current evidence and limits](docs/PROGRESS.md).

**[Windows quick start](docs/WINDOWS.md)** · [Connect models](docs/PROVIDERS.md) · [Logo designs and exports](docs/brand/README.md)

## Design a furnished manor

Open **Design studio** before or after setting up the server. Select an architect and try “An enchanted forest manor with twin turrets and a stained glass rose window”. Generate, rotate the result, inspect materials and export a Sponge v3 schematic. A player’s assigned local model selects the open parts of the brief. Manual settings and seed controls work offline. **Fit terrain** adapts the stone base to a live or saved Overworld survey and marks estimated ground.

Open **Design studio** and describe the house. Attach an explored plot to give GPT-6.3 Astra relative terrain and material observations. A [connected ChatGPT profile](docs/PROVIDERS.md#interactive-chatgpt-plan) also works before starting a server. Choose **Preview in Projects**, review the materials and authorize **Build preview**. Enable Astra at server startup for automatic houses. Without a design grant, new automatic houses wait. See [Studio and survival](docs/SCHEMATICS.md) for how the crew verifies the drawing.

## Play with a crew

In the desktop app open **AI providers**, refresh the installed Ollama models, and assign a different model to each slot you want to use. Save while stopped. For a small local pair try `qwen3:0.6b` on bot1 and `qwen2.5:1.5b` on bot2. Start the server, wait for the controller, then select bot1, bot9 and bot2 in **Agents** and bring them online. Use **Messages** for a conversation or a design brief. A preview is safe to inspect and rotate without starting work. **Projects** opens the plan in **Studio 3D** and shows material counts and the construction sequence. Switch to **Isometric** to inspect individual layers and confirmed placements. Choose three idle builders near each other, check the site is suitable for new construction and start the build.

For an ambitious physical project, select **Projects → Forest lodge**, then **Build preview** with three idle agents. The 15 × 9 plan has three gables, post-and-beam framing, a lit entrance when torches are available, verandas and a walkable interior. The crew surveys the terrain and pays for any low spots. With empty inventories the wood run can last into the night. Start with a smaller house if the site is dangerous.

To play from a development checkout see [the crew guide](docs/PLAY.md). For details see [house styles and live tests](docs/ARCHITECTURE_TRIALS.md), [private inference and provider limits](docs/PROVIDERS.md) and [survival rules](docs/SURVIVAL_RULES.md). Generated terrain, weather, daylight, spawn positions and material availability can affect completion.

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

Use a **JDK 25** on your PATH and in `JAVA_HOME`. Use a licensed Minecraft Java Edition **26.4** client for human play. The standalone server requires neither Node nor extra accounts for agents. The wrapper downloads Gradle, the official server and server-side dependencies on first use. Normal launches allow up to 4 GiB of Java heap. New servers default to ten chunks of view distance and five of simulation distance. Existing server properties take precedence. See [version pins and rationale](docs/DECISIONS/0001-server.md).

From the repository root on macOS or Linux, run the following. On Windows use `.\gradlew.bat` in place of `./gradlew`.

```sh
./gradlew clean build
./gradlew :server:runServer --console=plain
```

Before the first launch on a new checkout, read the [Minecraft EULA](https://www.minecraft.net/en-us/eula). If you agree, create `server/run/eula.txt` containing `eula=true`. The launcher checks this file without accepting for you. It is ignored by Git. The local server generates its world in `server/run/world`. Wait for `Done` and join **127.0.0.1:25565** via Multiplayer → Direct Connection. Login requires Minecraft Services. Never disable authentication to resolve a connection problem.

Type commands without a leading slash in the server terminal. In game, use the slash and a human account with administrator privileges (level 3 or higher). The console is sufficient for all operations. Replace `YourName` with the exact online player name. Wait for bot1 to join and stand nearby on clear, flat ground before using follow.

```text
olympus spawn bot1
olympus list
olympus status
olympus follow bot1 YourName
olympus stop bot1
olympus remove bot1
```

| Command | Effect |
| --- | --- |
| `/olympus spawn <alias>` | Queue a normal login at world spawn or the player's saved location. Check the join message or list for completion. |
| `/olympus remove <alias>` | Cancel a pending login or disconnect and save a managed player. |
| `/olympus list` | Show all 25 slots and their current activity. |
| `/olympus status` | Show the stop state, counts and server tick duration. |
| `/olympus follow <alias> <player>` | Follow an online, visible player within 32 blocks. Use the full name such as `AI.bot9` for another simulated player. |
| `/olympus inspect <alias>` | Show identity, health, food, block position and work or last result. |
| `/olympus gather <alias> <count>` | Gather up to 64 visible, naturally foliated logs. Each pickup must increase inventory. |
| `/olympus mine <alias> <x> <y> <z>` | Approach and mine one visible log or stone block. Stone requires a pickaxe. |
| `/olympus craft <alias> <recipe> [times]` | Make 1–64 batches. Try `planks`, `sticks`, `crafting_table` or `wooden_pickaxe`. Larger recipes need a visible table. |
| `/olympus place <alias> <item> <x> <y> <z>` | Use an inventory item on a reachable face to place a plank, dirt, cobblestone, door, torch, table, chest or furnace. |
| `/olympus smelt <alias> <recipe> <count> <x> <y> <z>` | Use a visible empty cold furnace and carried fuel. Try `charcoal` with a log and plank. |
| `/olympus deposit <alias> <item> <count> <x> <y> <z>` | Transfer unmodified items into a designated visible single chest. Replace `deposit` with `withdraw` for the reverse direction. |
| `/olympus share <from> <to> <item> <count> <x> <y> <z>` | Coordinate a deposit and pickup through one visible single chest. Both players must be idle. |
| `/olympus stock` | Inspect up to three recently recorded chests or barrels. Projects shows all tracked locations, verified crew contributions and material gaps. |
| `/olympus equip <alias>` | Fill empty armor and offhand slots from carried, eligible [armor and shields](docs/EQUIPMENT.md). |
| `/olympus sleep <alias> <x> <y> <z>` | Approach a visible overworld bed and try to sleep when vanilla permits. |
| `/olympus combat <alias> <true or false>` | Toggle automatic melee defense for this session. On by default. |
| `/olympus work <alias> <job>` | Assign a [survival job](docs/PLAY.md). Use completion to choose a job ID, such as `water_chest`, `gold_farm` or `mending`. |
| `/olympus quarry <alias> <count>` | Look for exposed stone and collect cobblestone with a carried pickaxe. |
| `/olympus farm <alias> <x> <y> <z>` | Harvest a ripe crop and replant. Carry planting stock first. |
| `/olympus feed <alias> <x> <y> <z>` | Offer carried wheat to an eligible adult cow or sheep near the target. |
| `/olympus ask <alias> <instruction>` | Request a starter project or send an instruction to the local controller. |
| `/olympus talk <alias> <message>` | Ask a private question through the controller. Replies have no gameplay authority. Chat can continue during movement, gathering or building. Only one pending conversation per player. |
| `/olympus group talk <message>` | Ask all active players privately. Group talk cannot start tasks. |
| `/olympus architect <alias> <brief>` | Have one player propose a house preview. Include explicit materials, dimensions or terrain alignment. |
| `/olympus house <style> <width> <depth> <wood> <turns>` | Generate a costed preview directly. Use -1 for terrain-based rotation. |
| `/olympus works <alias> <kind> <x> <y> <z> <bearing> <length>` | Build a [road, garden, footbridge, wall, bench, lamp row, workshop, porch or balcony](docs/PLAY.md) with carried supplies. |
| `/olympus expand <0..5>` | Authorize at most five additional settlement starts with civilization crews. Zero clears queued starts. |
| `/olympus base <leader> <left> <right>` | Start a three-person shelter project. Check with `/olympus project`. |
| `/olympus design <width> <depth> <wood> <turns>` | Preview a rectangular design. See [geometry and limits](docs/IMPORTS.md). |
| `/olympus preview <filename>` | Read an existing local JSON, NBT, Sponge or Litematica shelter file. |
| `/olympus build <leader> <left> <right>` | Construct the approved preview with matching materials. |
| `/olympus repair <alias> <x> <y> <z>` | Use a carried replacement for a previously recorded placement within reach. |
| `/olympus maintain <alias> <true or false>` | Opt a civilization player into replacing nearby visible plank gaps in the nearest recorded building with carried matching boards. Off by default. |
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
olympus spawn bot1
olympus spawn bot9
olympus spawn bot2
olympus list
olympus ask bot1 Build us a starter base before nightfall.
olympus project
```

This phrase works without a model or controller. An allowlisted human administrator can also send the exact sentence in signed chat. The three players survey a 3 × 4 site and work yard, gather from local trunks, make boards and tools and build from the rear wall to the door. A worker who runs out of reachable trees can follow a teammate’s harvest report. On the default starter plan, a supplied side builder can gather extra boards and take over the opposite wall. With sufficient accessible stone the leader makes a furnace, charcoal and torches. A missing site or inaccessible supplies can halt the team. The [repeatable test](docs/TESTING.md) uses arranged terrain and three empty inventories. For an unmodified generated world, run `./gradlew :server:smokeWilderness -PwildernessSeed=1 --console=plain`. One run produced a lit shelter, another an unlit shelter, and earlier runs exposed navigation failures. The test uses a new world in a disposable folder and shuts down automatically. See [results and caveats](docs/PROGRESS.md).

Each player starts in Civilization mode with automatic melee defense. Choose Manual to hold a player for orders. Assisted work can gather missing inputs for small requests for planks, sticks or a table. Autonomous players work toward finite inventory targets and back off after failures. Three idle civilization players can initiate a shared starter project when there is no saved build, active project or pending preview. Changing a mode resets its failure counter. Health and hazard reflexes remain active unless paused. Use `olympus stop` to cancel all work immediately.

### Optional local controller

Use Node 24.15 or later in the 24.x line. Stop any existing development server first. From the repository root, run these commands.

```sh
cd controller
npm ci
npm test
npm run dev
```

Wait for `olympus status` to show `controller=ready`. Spawn bot1, then try `olympus ask bot1 gather 3 logs` near visible trees. Check `olympus inspect bot1` before asking `olympus ask bot1 craft 3 planks`. The count means batches of four planks. A new order supersedes the current task. Use `olympus stop` for emergency cancellation.

A signed-in player on the Minecraft whitelist can say `hello`, `olympus`, `@bot8` or `@bot2 what are you doing?` in game. One agent answers a general greeting. The question is public and the reply goes to the sender.

With a [local work permit](docs/DECISIONS/0010-survival-requests.md), an allowlisted player can also ask `Can someone get a water bucket and put it in a chest?` or `@bot2 sort items`. Say `my request` to check progress or `cancel my request` to stop. Use **Messages → Talk** in the desktop to review a supported task before committing supplies. See [player requests](docs/PLAY.md), [redstone and farms](docs/ENGINEERING.md), [trades and expeditions](docs/PROGRESSION.md) and [fishing, taming and defense](docs/FISHING_AND_DEFENSE.md).

The server console is authorized by default. To enable in-game instructions, set `OLYMPUS_OWNER_IDS` to comma-separated authenticated player UUIDs before launching. Each must also have administrator permission. Signed chat such as `@bot1 follow me` uses the same owner check. Signed chat is visible to other players. Conversational mentions and `@everyone` have reply-only authority by default. An explicit directed order such as `@bot1 gather 3 logs` can change jobs. Use the command for private instructions. No model is required for the built-in phrases. To enable local inference set `OLYMPUS_MODEL` to an installed Ollama model name. Review [providers](docs/PROVIDERS.md) first. The controller stores local SQLite data in `controller/run`.

## Configure and develop

Protect existing builds **before** allowing work. While stopped, create `server/run/config/olympus-protected.txt` with one inclusive box per line. Use the dimension identifier followed by minimum X Y Z and maximum X Y Z. For example, `minecraft:overworld -10 -64 -10 10 319 10` reserves the column around the origin. An invalid box prevents startup. A visible tree can be part of someone's landscaping. Olympus cannot infer ownership reliably. Keep all administrator, Carpet player and scripting privileges restricted to trusted people.

The default aliases are `bot1` through `bot25`. In Minecraft their reserved profiles appear as `AI.bot1` through `AI.bot25`. A new server has 30 player slots. On an existing server, allow at least 26 in **Settings** for the full crew plus one human. Only the bots you bring online join.

The first 15 permanent slot keys remain Atlas, Athena, Apollo, Hephaestus, Hades, Demeter, Artemis, Ares, Hermes, Poseidon, Iris, Daedalus, Persephone, Orion and Hestia in that order. The remaining keys are `bot16` through `bot25`. Saved inventories, permissions and model settings follow those identities. Explicit aliases still take precedence. To rename bot1, add `Atlas=Pioneer` to `server/run/config/olympus.properties` while stopped. Use 1–13 ASCII letters, digits or underscores and unique aliases. Restart, then use `olympus spawn Pioneer`. The profile becomes `AI.Pioneer` with the same UUID.

The standalone mod artifact is `server/build/libs/olympus-0.2.0.jar`. The Gradle launcher supplies the pinned runtime. The jar alone requires a matching Fabric server, Fabric API and Carpet. Never copy a game jar or the smoke fixture into the mods directory. Run `./gradlew :server:smokeTest` for the two-launch integration suite. See [tests](docs/TESTING.md), [measured performance](docs/PERFORMANCE.md), [current status](docs/PROGRESS.md) and [next steps](docs/SESSION_HANDOFF.md).

[Vision](docs/VISION.md) · [Roadmap](docs/ROADMAP.md) · [Architecture](docs/ARCHITECTURE.md) · [Survival contract](docs/SURVIVAL_RULES.md) · [Inference policy](docs/PROVIDERS.md) · [Contributor instructions](AGENTS.md)
