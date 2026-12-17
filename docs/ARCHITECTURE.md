# Architecture

## Running today

A dedicated Fabric server runs alone or with a local Node controller. Gradle launches the packaged mod with production Fabric Loader. See [ADR 0001](DECISIONS/0001-server.md) for compatibility, version pins and the Carpet evaluation.

- `Olympus` loads a validated roster and registers administrator commands and lifecycle hooks. The dedicated process has one manager. The optional chat path checks signed sender, administrator privilege and an explicit UUID allowlist.
- `Agent` maps each permanent roster slot to a versioned name-based UUID. Display aliases are separate and use the reserved `AI.` prefix. Saves are private to the current world. `Roster` rejects unknown keys and duplicate or unsafe names.
- `AgentManager` owns pending logins, live entity references and cancellable survival tasks. Spawn checks conflicts and reserves the slot before waiting for vanilla chunk preparation. Completion rechecks the slot. At most one prepared player joins per tick. Cancel and timeout close the task. A server restart starts with everyone offline.
- `SpawnMixin` wraps the vanilla constructor in the prepared login task only for an in-process `AgentConnection`. All other connections delegate unchanged. Vanilla loads player data, places the entity and sends updates. The simulated client acknowledges loading and server-issued position corrections, including leaving a bed. Removal goes through the game listener's disconnect and save path.
- `Survival` checks profile, permissions, mode and abilities. `DeathMixin` preserves vanilla death and prevents Carpet's post-death health reset for an owned player. The manager requests ordinary respawn and adopts the replacement entity. Old tasks end. Hardcore worlds are unsupported.
- `Follow` gives Carpet look and forward inputs. The server applies movement. One visible target and a small area immediately ahead bound the work. Unsafe ground, lost visibility, stalled motion or timeout cancel the task. The global stop also locks out new joins and follows until resume.
- `Tasks` owns a single active skill per agent. `Reflexes` can interrupt work for hazards, food and retreat. `Claims` reserves a visible target in a dimension until cleanup. `Sight` and `Protection` guard interactions. `Survey` records first ray hits. `Navigator` uses the active performance profile to bound local A* work. Longer walks use intermediate waypoints and recheck each visible landing. A stranded gatherer can cut up to four visible, natural leaf blocks beside its footing with timed survival inputs.
- `Gather` uses vanilla break actions and requires both block removal and an inventory increase. `Place` uses a crosshair hit and verifies material consumption. `Craft`, `Smelt` and `Transfer` verify live menu slots before and after normal clicks. Stops release inputs and leases. Interrupted work can leave items in a chest or furnace.
- The independent smoke mod drives commands via the real server and observes state, including encoded player-list entries. It never enters the release jar.

## Optional controller

`controller/` is a strict TypeScript package. Its launcher starts the server with a private port and per-launch secret. The server opens an outbound loopback connection. A mutual HMAC challenge binds both endpoints to the current launch. See [ADR 0002](DECISIONS/0002-controller.md). The server generates a random identity file inside the world. SQLite scopes memory to world and simulated player IDs.

`Consultation` takes an immutable observation on the game thread. The worker thread exchanges bounded frames. The pending job can be stopped before a reply arrives. An approved action re-enters the ordinary survival skills and checks the live player and world. Completion reports come from the server. No text becomes a command or script.

## Cooperation and observation

`BaseProject` coordinates three exclusive worker tasks through survey, supply and construction. The foreman places stations and installs the center column, doorway and optional torch. The others furnish separate side columns. Each action checks an inventory delta and the observed block or menu state. During a starter job, a blocked side supplier can hand off its wall to the other side builder. The recipient must collect its own additional stock before building. A terminal worker failure or cancellation halts an active project. No automatic rollback can restore consumed materials. `Initiative` schedules bounded idle work after explicit session consent. The world records home coordinates independently of session permissions.

`LiveSnapshot` collects immutable data from the server. The map records only upper faces reached by rays from living players in loaded terrain. An asynchronous writer atomically replaces the prior snapshot, with room for one pending update. It may drop intermediate snapshots on a slow disk. The schema includes a time stamp, online and stop state, per-player details, sightings, protected boxes, recent task events, project plan, material counts and progress. A clean shutdown publishes an offline frame. See [ADR 0003](DECISIONS/0003-cooperation.md).

`BlueprintLibrary` accepts a single local selection and rejects concurrent imports. A worker decodes and validates geometry, then the game thread accepts only an immutable plan. `BuildLayout` assigns whole columns and rotates local targets into world coordinates. Teams share one actual harvest location per worker and can redirect a failed search once. The owner may receive up to five progress messages, at least 160 ticks apart. `ProjectJournal` saves verified cell indices at the start of construction, every four placements and on completion or cancellation. A crash may lose recent receipts. Loading a checkpoint only restores the record. A repair requires a fresh in-world check and matching stock.

`Handoff` requires a donor, recipient and designated visible single chest. It holds one reservation while both players work. The recipient checks the actual deposited menu contents before moving items. Cancellation leaves real items where they ended up. `StorageLedger` retains up to 128 session observations. The ledger never authorizes an interaction.

## Desktop and installation

The [native host](DECISIONS/0004-desktop.md) owns the controller process and accepts a fixed set of validated operations from the local Tauri view. The controller publishes a timestamped biography summary for the authenticated world every two seconds. The native host and frontend reject stale and mismatched data. A read-only browser can load an explicit snapshot without native controls. App data, backups and game files remain outside both the executable and the source tree for packaged installations.

## Model assignments and settlement work in 0.2

Each authenticated slot can use a different local model. The balanced controller warms up to two distinct models, maximum up to three. Eco skips preloading. Conversation work and physical inputs have independent request IDs. A signed mention defaults to dialogue, with a narrow grammar for explicit orders. Group conversations never acquire a physical skill. A design result can only replace the current preview if its revision is still current. See [ADR 0005](DECISIONS/0005-player-inference.md) for provider, privacy and peer handoff boundaries.

[ADR 0006](DECISIONS/0006-building-and-settlement.md) covers surveys, support, timber use, positions and persistent building receipts. Snapshot project indices refer to verified entries in the same frame's block array. Occupied cells use the actual local material. Historic buildings are map markers from project receipts. World edits and changes by other players can invalidate them. The terrain samples remain independent line-of-sight records.

## Large designs

[ADR 0007](DECISIONS/0007-design-studio.md) describes model-assisted manor generation, original 3D previews, terrain studies and Sponge v3 exports. A Studio request uses the saved roster model through a local native endpoint. A manual adjustment or complete brief needs no model. The same immutable plan drives the preview, materials and export. No Studio output reaches the live construction dispatcher.
