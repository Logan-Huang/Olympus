# Olympus desktop

Olympus manages a private, authenticated server on this computer. It starts only when requested. Use the [native setup and recovery guide](src-tauri/README.md) for development prerequisites, startup and recovery.

## Design studio

Choose **Open design studio** on the welcome screen or **Design studio** in the sidebar. You can design and export before setting up a server, installing Java or assigning a model. The 3D view needs WebGL 2. Drag to orbit, Shift-drag to pan and scroll to zoom. Choose **Full view** for a larger image and press Escape to return.

1. Start with **Try an example** or write a short brief, such as “An enchanted forest manor with twin turrets, a rose window and a tower on the left.” Choose **Generate** or press Command+Enter on macOS or Ctrl+Enter on Windows. A brief can have up to 512 characters.
2. Inspect **Design source**. In the app, the selected architect uses that player's saved local model assignment from **AI providers**, even if the player is offline. The model interprets open choices. Explicit choices take priority. If all five choices are specified, Olympus can apply them directly. The browser viewer and unassigned players use brief keywords. If a model fails and keywords are recognizable, the source reports the fallback.
3. Edit the settings directly to compare variants. **Hearth** uses warm brick and terracotta, **Tide** uses steep teal roofs and **Briar** uses plum and amethyst tones. Choose a clock, rose window or timber gable. The skyline can have grand spires, twin turrets or a lower country profile with a chimney. Choose a tower side and plant roses, meadow flowers or lavender.
4. Keep the settings and change the seed (1–9,999,999) to explore another material and planting variation. Press Enter after typing or select **Reroll** for a random seed. Undo and redo retain up to 24 designs while this window is open.
5. **Materials** lists the actual occupied cells grouped by block ID. These counts include the terrain and both halves of doors and tall plants. **Export .schem** saves to Downloads in the app or requests a download in the browser. Export before closing to keep the result.

If you have a live or saved Overworld survey, use **Fit terrain** to build a [stone foundation study](../docs/SCHEMATICS.md#fit-terrain). The application proposes a center near a player. Only the bright cells in the diagram are measured. Review the approach and dim estimates before using the exported model.

The local generator assembles the geometry from these choices. Editing, preview and export work without a request quota. The full estate is an export. Select **Cottage**, **Gallery** or **Manor** in Survival to see the corresponding server-buildable timber shell. Choose **Preview in Projects** for the current version or **Design with Astra** for a new interpretation. Both actions replace the previous preview. **Build preview** is a separate order.

On a ChatGPT design launch, **Include a map area** attaches a 13 × 13 relative surface sample to the design request. The center coordinates stay on the desktop. A dry, observed center is available as a meeting point in the local build confirmation. See [Studio workflows](../docs/SCHEMATICS.md) for privacy, terrain checks and material substitutions.

## First launch

In the packaged app, open **Settings** to review the local installation path and any missing prerequisites. The server needs JDK 25. A missing-Java notice opens the [Temurin JDK 25 download page](https://adoptium.net/temurin/releases/?version=25). Restart Olympus after installing Java. Review the [Minecraft EULA](https://www.minecraft.net/en-us/eula). If you accept it for this installation, check the affirmation and choose **Save acceptance**. This records consent locally and leaves the server stopped. A development checkout uses the [server setup instructions](../README.md) and its own acceptance file.

Use **Settings → Minecraft server** before starting to choose an optional signed 64-bit world seed. Leave it empty for a random seed. The seed locks once the world exists. Player limit (1–100, including agents), view distance and simulation distance (2–32 chunks) remain editable while stopped. The host preserves unrelated settings and rejects stale saves.

Choose **Start server** and verify the interpreter and server profile before confirming. **Performance** shows the startup log. When the world is ready, use Minecraft Java 26.4 → Multiplayer → Direct Connection with the default address `127.0.0.1:25565`. A server managed by another process is read-only. If a launch was interrupted, **Overview** and **Settings** show the host's recovery message. Follow the [recovery guide](src-tauri/README.md) before restarting.

## Explore a snapshot

For the read-only browser viewer, use Node 24.15 or later in the 24.x series. From this directory run

```sh
npm ci
npm run dev
```

Open the loopback address printed by Vite and choose **Open snapshot**. Select a local `server/run/olympus-live.json`. A snapshot captures one moment. It contains player identities, positions and inventories, so keep it private. The viewer validates version 1 JSON up to 2 MiB. Imported snapshots have no native controls. Stop Vite before running the native development app on the same port.

The **World** map shows only reported terrain. **Buildings** lists up to 32 recorded completions with focusable footprints. They describe the time of completion. Later damage and renovations may change a structure. Drag to pan, scroll to zoom, or focus the map and use the arrow keys and plus or minus. Select a player to inspect inventory and equipment. Where available, search observed chests by item name or select a chest marker to see the contents and observation time. The map filters chest records to the displayed dimension. The server keeps up to 128 records for the session. A chest may have changed since its last observation.

## Manage a world

Wait for an online status before opening a profile in **Agents**. **Choose agents** brings a group online with their saved identities. It preselects enough players for a three-person crew. The default crew runs from `bot1` to `bot25`. Allow 26 player slots for all 25 plus yourself. Existing servers retain their player limit. Each starts in Civilization mode with automatic melee defense. Choose Manual to wait for orders or **Disable defense** to turn off melee for that player. **Bring online** joins a single agent. **Equip gear** uses available armor and shields to fill empty slots. **Assign task** replaces the active task. Mode and supply priority apply for this session. Home persists in the world. A delivered action still needs server confirmation. Check the agent row and recent activity.

**Group order** applies a supply priority, decision mode, follow, return home or resume request to every online agent. Each player can decline individually. Changes to decision mode interrupt work. The app warns before replacing work on an active build. To coordinate new houses, use Group order → Set decision mode → Civilization and then choose a pending count in **Projects**.

**Biography** shows the agent’s specialty, traits, goals and mood. Recorded experiences add skill outcomes, recent observations and teammate trust. Trust starts at 50% and follows `(successes + 1) / (attempts + 2)` for shared projects. These details and inference counters require a managed server, a ready controller and a matching world ID. Controller data expires after ten seconds and stays separate from imported snapshots.

**Stop all agents** immediately sends the emergency stop. Connected agents remain in survival. **Resume agents** allows new tasks. **Stop server** requests a normal save and shutdown. Create and restore backups in **Settings** only after shutdown. A backup with controller memory includes the database across all worlds. Restoring that backup replaces the whole database. Both the installation and the snapshot must agree on whether controller memory is present. Protect the backup directory.

The desktop verifies the incoming snapshot before creating a missing world. A complete world gets a verified rollback snapshot. If `level.dat` is missing, the desktop retains any remaining files and paired memory in a separate `server/run/.olympus-previous-*` directory. The restore receipt gives its name. If cleanup leaves temporary files after a successful restore, the receipt lists those too. If a restore is interrupted, preserve `server/run/.olympus-replacement` and the originals it identifies for inspection before launching.

### Talk privately

In **Agents**, select **Choose agents → Select all → Bring agents online**, then **Enable civilization → Group order** for independent work this session. **Agents** and **Messages** show expandable goals with steps, supply counts and obstacles. **Messages** also shows the selected agent’s mode, current task and latest recorded result while idle. Type “gather 8 logs” to review a gathering order. “Go fetch those materials” offers eight logs as an editable starting point. “Go build a giant house for all of us” requests a 15 × 9 lodge preview. Confirm **Build preview** with three idle workers to begin. Ordinary replies cannot assign a job.

Use **AI providers → Continue with ChatGPT** for optional browser sign-in. [Plan access](../docs/PROVIDERS.md#interactive-chatgpt-plan) requires a separate explicit launch. Standard starts remain local. In **Design studio**, choose **Mountain chalet** to [fit a schematic to a hillside](../docs/SCHEMATICS.md#mountain-chalet).

Choose an online agent in **Messages**. **Talk** sends a single private line while an active task continues. **Design** asks for a preview and can replace the previous unbuilt plan. For example, try “Design a 5 by 7 Japanese house in dark oak.” The response shows the actual source and server turnaround. Check the resulting plan in **Projects** before committing resources.

**Messages** saves outgoing text and confirmed responses in this app profile’s IndexedDB on the computer. Each world and agent slot has its own conversation. When the local server is offline, the most recently messaged world is available to read. Relaunching never sends an old message again. A request interrupted by shutdown can appear unconfirmed. Chats from earlier versions cannot be reconstructed. The store is outside world backups and is lost if you clear the app's browser data. It blocks commands, control characters and messages longer than 512 UTF-16 units. Wait for a reply before sending another request to the same player. Messages stay out of public activity, raw lifecycle logs and standalone snapshots. These are local plaintext exchanges. A local controller can retain conversation context or records. Protect the instance, logs and backups.

### Plan a shelter or house

Open **Projects** with a running managed server. Finish the current project before replacing a plan.

- **Forest lodge** opens a fixed 15 × 9 three-gable plan with a central ridge, attic windows and a sheltered porch. The preset starts with spruce and **Fit to terrain**. Review the timber and lighting budget before assigning a crew.
- **Design house** also offers Medieval, Nordic, Rustic, Japanese, Modern, Greek, Gothic and Fantasy houses 5 or 7 blocks across and 5–7 deep. Watchtowers require 7 × 7. Choose **Fit to terrain** to allow the crew to rotate the entrance during the site survey. Crews can substitute available species for the preferred wood. Imported materials remain exact.
- **Design shelter** selects width, depth, wood species and entrance direction. Sides can be 3–16 blocks with at least two interior cells. The server creates the preview.
- **Preview blueprint** selects an existing file from `server/run/config/olympus-blueprints` under the instance root. Use a simple filename beginning with a letter or digit, with up to 48 letters, digits, hyphens or underscores before the `.json`, `.nbt`, `.schem` or `.litematic` extension. The desktop lists up to 128 eligible files from the first 512 entries. The server validates the format and shelter geometry. A failed preview clears the previous selection. Check recent activity for a rejection.
- **Studio 3D** shows the reported plan using the same renderer as Design studio. The camera starts at the entrance. Drag to orbit, Shift-drag to pan, scroll to zoom or double-click to reset. Use **Hide roof** to look inside. The surrounding meadow is scenery. Choose **Isometric** for layers, placement highlights, observed terrain or **Inspect blocks**. Placed highlights require server-confirmed indices. Nearby terrain requires an actual site and prior observations. These controls only change the view.
- Standard rectangular shelters support construction 3–7 blocks across and 4–7 deep relative to the entrance. Any torch must align with the door. Other accepted shelters remain preview-only. The larger Forest lodge uses its own layout.
- **Build preview** uses the current server-approved plan. **Build starter base** starts the standard shelter when there is no preview. Both require a leader and two distinct idle helpers on the ground in the Overworld within 24 blocks of the leader. Site suitability, available supplies and placements are checked by the server.

### Coordinate a settlement

In **Projects → Settlement**, **Set house queue** replaces this session’s pending count (0–5). Three Civilization-mode players can choose a new style and site for each additional house. Zero clears pending work while allowing the current build to continue. An emergency stop or restart clears the queue.

**Plan an area** in Projects opens the same editor as **World → Plan area**. Name an area, pick opposite corners on the map or enter X and Z, then choose **Save area**. In a live world, plans stay in this desktop profile by world ID and dimension. You can reopen a saved area to rename it, resize it around existing routes or add a new route. A snapshot preview lasts only while the map is open. Saving a plan reserves no land. Forgetting it leaves built blocks in place.

- **Path** connects two points on explored grass or dirt. Pick building approaches from the dropdowns, select blocks on the map or type coordinates. Check the endpoints if a building has changed. **Wall** traces the boundary with a three-block opening on the chosen side. **House** passes a saved center point into Design studio for a local area study. The final site may shift to nearby suitable ground.
- **Routes** shows paths in gold and walls in violet. The selected phase is white. Explore missing terrain and leave a level work lane beside each segment. The map estimates the route from observations. The server rechecks conditions in the game.
- **Review phase** opens Site work with a straight, level section of up to 12 blocks. Check the builder, materials and location before sending each order. Verify the result in the world, then use **Mark phase done**. These local checkmarks track your progress manually. They never send follow-up orders. When observations change, the app regroups unmarked blocks into appropriate phases.

**Site work** assigns one free builder or one who can regroup. Enter the first work cell at feet height, the direction of the row and a length of 1–12 blocks unless specified below. The dialog shows the row end, layout, access and estimated supplies alongside the builder's last reported inventory. A dash indicates an unavailable inventory. Verify the location in **World** before confirming. The worker must see the starting surface. Leave one clear lane on the right when facing along the row, with the exceptions below. The server checks site access, protection, actual stock and tool condition.

| Job | Supplies and access |
| --- | --- |
| Road | One shovel use per dirt or grass block |
| Garden | One hoe use and one wheat seed per dirt or grass block. Arrange water separately. |
| Bridge | One plank per gap block. Start at the first gap and match the exact distance between visible, level banks. No side lane required. |
| Wall | Three cobblestone for the first column, then alternate two and three |
| Bench | One wooden stair per seat, facing the access lane |
| Lamps | Two logs and a torch at the first cell and every fourth cell afterward |
| Workshop | Exactly 3 cells. One crafting table, one plank, one torch and one chest |
| Porch | Match a 5- or 7-block façade. Four logs, two torches and 7 or 9 planks |
| Balcony | Start at the back corner of a 5- or 7-block row. Five logs, 15 or 21 planks, 11 or 15 fences, two ladders and one temporary dirt block. The three-row deck and two access lanes extend to the right. Keep the whole 5 × 5 or 7 × 5 area level, visible and clear from feet height through three blocks above it. |

### Desktop preferences

While the server is stopped, open **Settings**, choose the desired options and select **Save preferences**. Both options are off by default. The host stores these choices in `server/run/olympus-maintenance.json`.

- **Back up after every clean server stop** requests an offline copy of the world and the complete controller memory database, when present. Check disk space and verify the new entry in **World backups** after shutdown. The default keeps every copy. Optionally select a limit on automatic backups. After a new verified copy, older automatic backups over that limit are permanently removed. Legacy, manual, upgrade and rollback backups are retained.
- **Keep Olympus running when I close the window** hides the app while a running server continues. Use the system tray or macOS menu bar to open Olympus or stop the server and quit.

When a changed packaged runtime opens an existing world, the next launch first creates and verifies an upgrade backup of the stopped world and controller database. The server stays stopped on failure. Keep your old package and a separate private copy of the whole data directory for recovery.

If a live update is stale or malformed, ordinary task submissions are disabled. The managed server still accepts stop requests through the desktop host. Imported snapshot files remain read-only. Switching worlds resets the map and performance history, including when two worlds share a name but have different IDs. Reopen a pending task dialog after switching worlds.

## Choose an interpreter

The default is **Direct instructions**. It uses the [controller grammar](../controller/README.md) without a model. The desktop supports a shared local model and separate local assignments for each of 25 players. It disables paid routes. It has no API key fields. The controller interprets direct instructions first, then may consult the local model for unrecognized requests. Agent task buttons send typed requests directly to the server.

1. Stop the managed server. Install [Ollama](https://ollama.com/download) if needed. Follow the [local provider guide](../docs/PROVIDERS.md#local-ollama) to run a trusted Ollama daemon with cloud features disabled and install local weights separately.
2. In **AI providers**, choose **Check Ollama**. This reads the model list at `127.0.0.1:11434` without sending a prompt. The result describes that check only. A ready controller link alone does not establish model availability.
3. In **Player models**, choose a shared default or leave it on **Direct instructions**. Select individual overrides such as one installed model for bot1 and a different model for bot2. An agent can inherit the default or explicitly use direct instructions. Overrides follow canonical slots after renaming.
4. Pick an inference profile, choose **Save for next launch** and start the server. Use **Choose agents** and bring the selected players online. The provider table reports per-player model, health, pending jobs, queue wait, last reply duration and failures when the controller publishes them.
5. To disable all local models, return while stopped, choose **Direct instructions** as the shared default, select **Use default for all**, then save.

The inference profile sets the shared job limit, request spacing, context size and model retention. The page shows those values before saving. Balanced warms up to two distinct models, Maximum up to three. Eco unloads after use. Keep the number of loaded models within your device’s memory. Desktop never installs a model. A model failure can leave an agent waiting. A fresh controller update shows queue activity and reported provider usage, including token counts and response timing when available. Controller routing files, paid services, third-party identity and credentials remain outside this desktop interface.

## Tune performance

While stopped, choose a server profile in **Performance** and save it for the next launch. During a managed session, **Apply to session** changes the current profile until shutdown. Check **Configured** and **Effective** in the next server update. This setting controls map observations, pathfinding work and idle decision frequency independently of the inference profile.

| Server profile | Map rays per tick | Search steps per tick | Ticks between idle decisions |
| --- | ---: | ---: | ---: |
| Eco | 2 | 1 | 100 |
| Balanced | 10 | 3 | 20 |
| Maximum | 16 | 5 | 10 |

**Auto** starts in Balanced. Its high-load threshold can be set to 10–50 ms while stopped. Three consecutive samples at or above the tick-duration threshold (38 ms by default) or 90% heap use switch it to Eco. Twenty consecutive samples below 70% of that threshold and 75% heap use restore Balanced. Existing tasks and survival responses continue.

History covers up to 15 minutes in the current desktop session. CPU and memory refer to the entire host. The server reports tick rate, average tick duration, JVM heap, loaded chunks, active tasks and total pathfinding time for its latest sampling interval of roughly one second. Older snapshots can omit these fields. A standalone snapshot supplies no history. Where drivers expose counters, graphics charts show host-wide utilization on the first macOS graphics accelerator or Windows NVIDIA device 0. Dedicated VRAM figures appear only with valid NVIDIA driver readings. Shared memory is not shown as VRAM.

### Local preferences

The native launcher stores the model, inference profile, startup server profile and chat category setting together in `server/run/olympus-desktop.json` relative to the instance root. This is inside the app data directory for a packaged installation and inside the checkout for development. Before the first save, supported `OLYMPUS_MODEL`, `OLYMPUS_MODELS`, `OLYMPUS_PROFILE`, `OLYMPUS_TARGET_MSPT`, `OLYMPUS_PERFORMANCE`, `OLYMPUS_CHAT_TRIAGE` and `OLYMPUS_TRIAGE_MODEL` environment values can supply these settings. Defaults are direct instructions, Balanced inference, Auto server performance and chat categories on. The Messages page lists unanswered public chat with its local category. See [ADR 0023](../docs/DECISIONS/0023-unanswered-chat-categories.md). Saved preferences take precedence. An example `OLYMPUS_MODELS` value is `{"Atlas":"qwen3:0.6b","Athena":"qwen2.5:1.5b","Hermes":null}`. Missing slots inherit. A null override explicitly selects direct instructions. Profiles and host settings are separate from world backups.

## Development checks

```sh
npm test
npm run build
```

Tests cover snapshot validation, lifecycle gates, launch preferences, local model tags, clocks, history retention, map positioning, chest observations, blueprint constraints and world-specific biography freshness. Vite emits the strict TypeScript frontend to `dist/`. All fonts and artwork load locally. The [native guide](src-tauri/README.md) describes separate checks for the bridge and an isolated Minecraft server.

NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.
