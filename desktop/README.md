# Olympus desktop

Olympus manages a private, authenticated server on this computer. It starts only when requested. Use the [native setup and recovery guide](src-tauri/README.md) for development prerequisites, startup and recovery.

## First launch

In the packaged app, open **Settings** to review the local installation path and any missing prerequisites. The server needs JDK 25. Review the [Minecraft EULA](https://www.minecraft.net/en-us/eula). If you accept it for this installation, check the affirmation and choose **Save acceptance**. This records consent locally and leaves the server stopped. A development checkout uses the [server setup instructions](../README.md) and its own acceptance file.

Choose **Start server** and verify the interpreter and server profile before confirming. **Performance** shows the startup log. A server managed by another process is read-only. If a launch was interrupted, **Overview** and **Settings** show the host's recovery message. Follow the [recovery guide](src-tauri/README.md) before restarting.

## Explore a snapshot

For the read-only browser viewer, use Node 24.15 or later in the 24.x series. From this directory run

```sh
npm ci
npm run dev
```

Open the loopback address printed by Vite and choose **Open snapshot**. Select a local `server/run/olympus-live.json`. A snapshot captures one moment. It contains player identities, positions and inventories, so keep it private. The viewer validates version 1 JSON up to 2 MiB. Imported snapshots have no native controls. Stop Vite before running the native development app on the same port.

The **World** map shows only reported terrain. Drag to pan, scroll to zoom, or focus the map and use the arrow keys and plus or minus. Select a player to inspect inventory and equipment. Where available, search observed chests by item name or select a chest marker to see the contents and observation time. The map filters chest records to the displayed dimension. The server keeps up to 128 records for the session. A chest may have changed since its last observation.

## Manage a world

Wait for an online status before opening a profile in **Agents**. **Bring online** joins with the saved survival identity. **Assign task** replaces the active task. Mode and supply priority apply for this session. Home persists in the world. A delivered action still needs server confirmation. Check the agent row and recent activity.

**Biography** shows the agent’s specialty, traits, goals and mood. Recorded experiences add skill outcomes, recent observations and teammate trust. Trust starts at 50% and follows `(successes + 1) / (attempts + 2)` for shared projects. These details and inference counters require a managed server, a ready controller and a matching world ID. Controller data expires after ten seconds and stays separate from imported snapshots.

**Stop all agents** immediately sends the emergency stop. Connected agents remain in survival. **Resume agents** allows new tasks. **Stop server** requests a normal save and shutdown. Create and restore backups in **Settings** only after shutdown. A backup with controller memory includes the database across all worlds. Restoring that backup replaces the whole database after creating a rollback copy. Protect the backup directory.

### Plan a shelter

Open **Projects** with a running managed server. Finish the current project before replacing a plan.

- **Design shelter** selects width, depth, wood species and entrance direction. Sides can be 3–16 blocks with at least two interior cells. The server creates the preview.
- **Preview blueprint** selects an existing file from `server/run/config/olympus-blueprints` under the instance root. Use a simple filename beginning with a letter or digit, with up to 48 letters, digits, hyphens or underscores before the `.json`, `.nbt`, `.schem` or `.litematic` extension. The desktop lists up to 128 eligible files from the first 512 entries. The server validates the format and shelter geometry. A failed preview clears the previous selection. Check recent activity for a rejection.
- Rotate the isometric view or hide the roof to inspect the plan. These controls only change the view. Construction currently supports 3–7 blocks across and 4–7 deep relative to the entrance. Any torch must align with the door. Other accepted shelters remain preview-only.
- **Build preview** uses the current server-approved plan. **Build starter base** starts the standard shelter when there is no preview. Both require a leader and two distinct idle helpers on the ground in the Overworld within 24 blocks of the leader. Site suitability, available supplies and placements are checked by the server.

### Desktop preferences

While the server is stopped, open **Settings**, choose the desired options and select **Save preferences**. Both options are off by default. The host stores these choices in `server/run/olympus-maintenance.json`.

- **Back up after every clean server stop** requests an offline copy of the world and the complete controller memory database, when present. Check disk space and verify the new entry in **World backups** after shutdown. Copies accumulate until removed manually.
- **Keep Olympus running when I close the window** hides the app while a running server continues. Use the system tray or macOS menu bar to open Olympus or stop the server and quit.

If a live update is stale or malformed, ordinary task submissions are disabled. The managed server still accepts stop requests through the desktop host. Imported snapshot files remain read-only. Switching worlds resets the map and performance history, including when two worlds share a name but have different IDs. Reopen a pending task dialog after switching worlds.

## Choose an interpreter

The default is **Direct instructions**. It uses the [controller grammar](../controller/README.md) without a model. The desktop supports one optional shared local Ollama model and disables paid routes. It has no API key fields. The controller interprets direct instructions first, then may consult the local model for unrecognized requests. Agent task buttons send typed requests directly to the server.

1. Stop the managed server. Follow the [local provider guide](../docs/PROVIDERS.md#local-ollama) to run a trusted Ollama daemon with cloud features disabled and install local weights separately.
2. In **AI providers**, choose **Check Ollama**. This reads the model list at `127.0.0.1:11434` without sending a prompt. The result describes that check only. A ready controller link alone does not establish model availability.
3. Choose **Local Ollama**, select an installed model, pick an inference profile and choose **Save for next launch**. Start the server to apply. Select **Direct instructions** and save while stopped to disable the model again.

The inference profile sets the shared job limit, request spacing, context size and model retention. The page shows those values before saving. Olympus never installs a model. A model failure can leave an agent waiting. A fresh controller update shows queue activity and reported provider usage, including token counts and response timing when available. Controller routing files, paid services, credentials, GPU and VRAM readings are outside this desktop interface.

## Tune performance

While stopped, choose a server profile in **Performance** and save it for the next launch. During a managed session, **Apply to session** changes the current profile until shutdown. Check **Configured** and **Effective** in the next server update. This setting controls map observations, pathfinding work and idle decision frequency independently of the inference profile.

| Server profile | Map rays per tick | Search steps per tick | Ticks between idle decisions |
| --- | ---: | ---: | ---: |
| Eco | 2 | 1 | 100 |
| Balanced | 10 | 3 | 20 |
| Maximum | 16 | 5 | 10 |

**Auto** starts in Balanced. Three consecutive samples at or above the tick-duration threshold (38 ms by default) or 90% heap use switch it to Eco. Twenty consecutive samples below 70% of that threshold and 75% heap use restore Balanced. Existing tasks and survival responses continue.

History covers up to 15 minutes in the current desktop session. CPU and memory refer to the entire host. The server reports tick rate, average tick duration, JVM heap, loaded chunks, active tasks and total pathfinding time for its latest sampling interval of roughly one second. Older snapshots can omit these fields. A standalone snapshot supplies no history.

### Local preferences

The native launcher stores the model, inference profile and startup server profile together in `server/run/olympus-desktop.json` relative to the instance root. This is inside the app data directory for a packaged installation and inside the checkout for development. Before the first save, supported `OLYMPUS_MODEL`, `OLYMPUS_PROFILE` and `OLYMPUS_PERFORMANCE` environment values can supply these settings. Defaults are direct instructions, Balanced inference and Auto server performance. Saved preferences take precedence. Profiles and host settings are separate from world backups.

## Development checks

```sh
npm test
npm run build
```

Tests cover snapshot validation, lifecycle gates, launch preferences, local model tags, clocks, history retention, map positioning, chest observations, blueprint constraints and world-specific biography freshness. Vite emits the strict TypeScript frontend to `dist/`. All fonts and artwork load locally. The [native guide](src-tauri/README.md) describes separate checks for the bridge and an isolated Minecraft server.

NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.
