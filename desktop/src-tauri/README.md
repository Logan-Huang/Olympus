# Olympus native desktop host

The development build starts the existing Node controller, Gradle wrapper and dedicated server. The compiled executable locates the checkout from its own path. Keep Cargo's target directory inside this checkout. The [private package](../../distribution/README.md) uses an embedded controller and a separate data directory. See [ADR 0004](../../docs/DECISIONS/0004-desktop.md) for lifecycle and recovery decisions.

## Prerequisites and launch

Install the [Tauri desktop prerequisites](https://v2.tauri.app/start/prerequisites/) for your OS. On macOS, Xcode Command Line Tools suffice for desktop development. Also provide Rust 1.95 or later, Node 24.15 or later in the 24.x series, npm, JDK 25 and a trusted checkout. See [server setup](../../README.md) for the Minecraft EULA. The native host displays the acceptance file location and checks for an explicit `eula=true` entry. Acceptance is local to each installation. Development reads that file. Packaged mode can create it after explicit owner confirmation and refuses to overwrite a conflicting file.

From the repository root on a machine with Rust already available run

```sh
cd controller
npm ci --ignore-scripts
npm run build
cd ../desktop
npm ci
npm run tauri dev
```

The project also works with isolated Rust tools. If using the workspace-local installation, set the following in the current shell from the repository root before the above commands.

```sh
export RUSTUP_HOME="$PWD/.work/rustup" CARGO_HOME="$PWD/.work/cargo"
export PATH="$CARGO_HOME/bin:$PATH" CARGO_BUILD_JOBS=3
```

To reproduce that local setup, set those variables, download the official [rustup installer and checksum](https://rust-lang.github.io/rustup/installation/other.html) for your architecture, verify the SHA-256 and run the installer with `-y --no-modify-path --profile minimal --default-toolchain 1.100.1 --component rustfmt,clippy`. See [rustup installation](https://rust-lang.github.io/rustup/installation/index.html) for isolation details. The tested machine used Apple Silicon and Rust 1.100.1.

The [Vite integration](https://v2.tauri.app/start/frontend/vite/) uses only 127.0.0.1 on port 1420. Keep that port free for the trusted development frontend. Opening Vite in a regular browser gives no native access. To embed the built frontend in a local debug executable, run `npm run build` in `desktop/`, then `cargo build --locked --features custom-protocol` in `desktop/src-tauri/`.

## Operations

The [native action validator](src/actions.rs) checks every construction order before formatting the server command. The Forest lodge uses `house lodge 15 9` followed by the wood and rotation. Rotation −1 permits terrain fitting, or choose 0–3 quarter turns. For `works`, a workshop has length 3 and porches and balconies have length 5 or 7. The [desktop layout estimates](../README.md#coordinate-a-settlement) never authorize placement. The live server checks the worker, inventory and site.

- The [runtime bindings](../src/runtime.ts) and [schematic writer](../src/studio/schematic.ts) call sixteen registered [Tauri commands](https://v2.tauri.app/develop/calling-rust/). The [local main-window capability](https://v2.tauri.app/security/capabilities/) grants exactly these commands. No shell, generic filesystem, raw console, or arbitrary URL plugin is enabled. A fixed [URL opener](https://v2.tauri.app/plugin/opener/) can display the official EULA, [Temurin JDK 25](https://adoptium.net/temurin/releases/?version=25) or [Ollama download](https://ollama.com/download) page in the system browser. Windows also checks the standard Program Files directories of Eclipse Adoptium, Corretto, Microsoft and Java for JDK 25 installations.
- [Design studio](src/studio.rs) has a separate local model path. A request requires the exact saved slot assignment and a positive-sized model listed without remote metadata by the trusted local daemon. It uses [Ollama structured outputs](https://docs.ollama.com/capabilities/structured-outputs) for the five enum choices. User-specified fields restrict the schema to one option each. The host makes a single non-streaming POST to `127.0.0.1:11434/api/chat` after tag discovery. The reply limit is 32 KiB and the chat timeout is 12 seconds. Requests run one at a time outside the webview thread. No raw model strings, chat transcripts or command payloads are sent to the game. This route has separate timing from the controller queue.
- Start launches `node controller/build/src/cli.js dev` from the checkout and stores the actual launcher PID. The JVM has a separate PID. Readiness requires the Minecraft server's startup marker. Only fresh snapshots from `server/run/olympus-live.json` up to 2 MiB pass to the UI for validation. The desktop retains at most 100 fixed lifecycle messages. It never streams raw logs, chat or credentials to the frontend. CPU and RAM are host-wide measurements.
- Graphics telemetry runs on its own worker with one outstanding sample request and a five-second freshness limit. It reads the first macOS accelerator’s optional utilization counter via [IOKit](https://developer.apple.com/documentation/iokit/1514293-ioregistryentrycreatecfproperty). Driver-specific counters may be absent. On Windows it requests [NVIDIA device queries](https://docs.nvidia.com/deploy/nvml-api/latest/api/group__nvmlDeviceQueries.html) for GPU 0 using the [system directory](https://docs.nvidia.com/deploy/nvml-api/latest/nvml-api-reference.html) and an [explicit DLL search policy](https://learn.microsoft.com/en-us/windows/win32/api/libloaderapi/nf-libloaderapi-loadlibraryexw). No drivers are installed, no counters require elevation, and missing metrics stay absent.
- Private talk and design use a fixed, typed inbox request with alias, v4 nonce, world UUID, purpose and a single unpadded base64url UTF-8 token. The text never becomes a command. Replies arrive via `server/run/olympus-inbox.json` for the current managed session and world, capped at 128 KiB and 40 entries. The UI verifies correlation, schema, sender and age. Replies can contain sensitive information. This local channel is separate from the general snapshot.
- Memory arrives from `controller/run/olympus-memory.json`. The host checks the active world ID, session start and a 10-second freshness limit on both publication and file modification. The maximum size is 256 KiB. The server validates chosen imports from `server/run/config/olympus-blueprints`. Desktop lists up to 128 safe regular filenames from the first 512 entries. See [imports](../../docs/IMPORTS.md) for supported layouts.
- The launcher passes only explicitly selected OS/runtime variables and configured owner IDs. It supplies validated launch preferences from `server/run/olympus-desktop.json`. Before first save, valid values of `OLYMPUS_MODEL`, `OLYMPUS_MODELS`, `OLYMPUS_PROFILE`, `OLYMPUS_TARGET_MSPT` and `OLYMPUS_PERFORMANCE` can override defaults. The default is deterministic instructions, Balanced inference and Auto performance. The optional model scan queries only `127.0.0.1:11434/api/tags` with no redirects, accepts at most two million bytes and returns up to 256 eligible names. The desktop disables paid routing. See [provider settings](../../docs/PROVIDERS.md) for the separate controller launch workflow.
- Only the managed process receives validated, fixed-format management actions. Delivery to stdin confirms submission. The next server snapshot establishes the result. Stopping agents sends `olympus stop`. Stopping the server sends `stop` so Minecraft can save normally. Closing the app waits for the managed process or a pending backup. If shutdown takes over 90 seconds, the window stays open. A separate server or desktop instance holding the world lock is read-only.
- The offline roster recognizes simple `slot=alias` settings and otherwise defers to live server data for unsupported syntax. The default world name must be `world`. The UI never starts a server automatically. Stopped-state changes to view distance, simulation distance, player cap and a first-world numeric seed use a revision check and atomic file replacement. Ambiguous, duplicate or unsupported property syntax disables that editor.
- Save stopped-server preferences in Settings. The optional [system tray](https://v2.tauri.app/learn/system-tray/) and backup-on-stop flags default to off in `server/run/olympus-maintenance.json`. With background mode enabled, closing the window hides it once the tray menu exists. Use **Open Olympus** or **Stop server and quit Olympus** from the tray or macOS menu bar. Native supervision continues without webview polling. No system startup entry is installed.

## Backup and recovery

Stop the server and close any separately launched controllers before maintenance. Avoid external launches until maintenance completes. Desktop operation locks and Minecraft-compatible byte-range locks protect the stopped data. Leftover SQLite journals, WAL or shared-memory files cause the operation to fail closed. Let the owning controller recover its database and close cleanly before retrying. Never manually discard a WAL.

Snapshots are private plaintext under `backups/desktop/<id>/`. Each captures the default world except its transient session lock, plus `controller/run/memory.sqlite` when present. **This database contains memories and commands for every world. A restore rolls back the entire database.** Configuration, EULA, logs and credentials remain separate. Restoring requires matching database presence. The UI lists the latest 100 snapshots. By default copies remain until the owner removes them. Setting `keepAutomatic` to 3–100 opts into deletion of older verified automatic backups after a new successful automatic copy. Zero retains all copies. Older manifests with no kind count as manual. Manual, rollback and upgrade copies are outside automatic rotation.

Backup on stop runs once after a managed server reaches readiness and the launcher exits successfully. The worker receives the original desktop lock. The server stays in the stopping state until backup verification finishes. If an automatic copy fails during quit, Olympus stays open to display the error. Check disk space and create a manual backup before exiting. Free space is measured on the installation volume. Before writing each backup or restore file, the host checks that the destination has enough room for the file plus 256 MiB. This cannot reserve space against unrelated programs.

When a packaged app starts a world with `level.dat`, the native host compares the compiled runtime digest with `server/run/.olympus-runtime-version`. A missing or changed stamp requires a verified pre-launch upgrade backup, even when the app version string did not change. The stamp is written atomically only after successful verification. A partial world without a level file blocks a changed package. Protect a separate private copy of the installation because runtime assets and settings are not included in world backups.

An interrupted desktop session can leave `server/run/.olympus-managed`. Launch and maintenance stay blocked until reviewed. Check Activity Monitor or Task Manager and the server's own logs for surviving Olympus, Node, Gradle and Java processes. If another supervisor is active, use that instance to stop cleanly. Preserve the entire stopped data directory and inspect the latest world save and controller state. Only after confirming every related process has stopped and assessing the data should you move the stale marker aside for recovery. Do not infer ownership from a PID alone. A failed startup that explicitly reports a build or launcher failure before Minecraft becomes ready can normally be retried.

The host rejects links and special files, validates backup IDs, verifies a SHA-256 digest over file paths, sizes and contents, and stages restores before replacing data. Checksums detect corruption. Keep the backup directory protected against local tampering. Allow enough space for the new world, entire memory database, and a rollback snapshot. The host records a verified rollback copy before every replacement. A failed rename triggers reversal. If the process is interrupted between directory swaps, desktop launch and maintenance are blocked by `server/run/.olympus-replacement`. Preserve that directory, the installed files and the latest verified rollback snapshot. Recover a matching world and memory set together while all processes remain stopped. Only move the interruption marker aside once recovery has been verified.

## Verification

Run from `desktop/src-tauri/` with Node 24 on PATH.

```sh
cargo fmt --all -- --check
cargo clippy --locked --all-targets -- -D warnings
cargo test --locked
cargo build --locked
```

The 35 default native tests on macOS use disposable directories, an isolated Node stdin consumer and an actual temporary SQLite database. They cover typed inputs, startup and failure, duplicate ownership, background supervision, automatic backups, interrupted sessions, shutdown, bounded logs, stale memory, environment filtering, interprocess locks, links, rollback and digest failures. They do not start Minecraft or touch a player's world. Verify actual gameplay separately using the [server test plan](../../docs/TESTING.md).

On December 17, 2026, concurrent process creation exposed a transient busy error when starting immediately after saving preferences. The host now unlocks explicitly before closing its descriptor. Fifteen consecutive parallel test runs passed after the change. A Unix regression test holds a duplicated descriptor across release and confirms that the next owner can immediately obtain the lock while excluding a third owner.


### Opt-in dedicated server integration

After reviewing and accepting the Minecraft EULA for isolated local tests, use this additional command from `desktop/src-tauri/` with Node 24, npm and JDK 25 available. The test requires the ignored acceptance file at `server/run/eula.txt`. Dependency installation can use the network. No model inference is needed.

```sh
cargo test --locked runtime::integration::disposable_server -- --ignored --exact --nocapture
```

This test copies the Gradle wrapper, build definitions, runtime sources, controller lockfile and accepted EULA into a fresh temporary project. The test builds its own controller, starts the actual Java server through the native host, and uses a new flat survival world with online authentication, loopback address and port 0. It checks the controller link, initial roster, fresh world-matched memory for fifteen agents, a batch of three empty-inventory players with automatic melee defense and Civilization enabled at login, the saved player limit and locked seed, console status, a private talk and house preview during an active follow, lack of message content in public telemetry and logs, settlement queue clearing on emergency stop, clean launcher exit, offline snapshot, saved world and verified backup. It uses the same native lifecycle and action handlers as the desktop. Frontend button interactions and human login require separate verification.

On December 17, 2026 the test passed on macOS arm64 with Rust 1.100.1, Node 24.15.0, npm 11.12.1 and Temurin 25.0.5. The 21.65-second run included controller installation and compilation with warm local caches. Three players appeared in the live snapshot. A group priority reached all three while Atlas kept following Hermes. Private talk and design took 87 ms and 103 ms respectively with deterministic routing. These timings exclude model inference. The verified backup contained 41 files. The temporary project is removed after success. A failed run may preserve a private test directory at the path printed by the test for investigation. Keep its files out of version control.


### Optional hardware checks

Run these individually only on compatible machines. The GPU probe checks that a real driver counter is available. The model test additionally requires a trusted, local-only Ollama at `127.0.0.1:11434`, the two named models already installed and explicit opt-in. It uses the same isolated server procedure as above. It fails if replies fall back or per-player telemetry does not confirm distinct assignments.

```sh
cargo test --locked gpu::tests::installed_device -- --ignored --exact --nocapture
OLYMPUS_TEST_LOCAL_MODELS=1 cargo test --locked runtime::integration::disposable_local_models -- --ignored --exact --nocapture
OLYMPUS_TEST_LOCAL_MODELS=1 cargo test --locked studio::tests::local_studio -- --ignored --exact --nocapture
```

The Studio check runs without a game server or world. On December 17, 2026, sequential warm calls on macOS arm64 with three fixed choices and an open theme and garden took 272 ms for Atlas (`qwen3:0.6b`, Briar and Meadow) and 358 ms for Athena (`qwen2.5:1.5b`, Hearth and Rose). These are single request timings including the local tag check. They exclude model startup, geometry generation, rendering and export.


On December 17, 2026, a 27.20-second arm64 macOS integration run used the Balanced profile, local weights and the same Java and Rust toolchain. Atlas (`qwen3:0.6b`) kept following Hermes during a 395 ms reply and a 467 ms house design. Athena (`qwen2.5:1.5b`) answered in 339 ms. These were three sequential, server-measured responses. Both routes reported a one-millisecond last queue wait with zero failures. The design produced a 92-placement Japanese house preview. This check verifies the preview and the model assignments. It does not run construction or establish performance on other hardware.

### Cold package integration

Build the package on the target platform using the [packaging instructions](../../distribution/README.md). Keep the matching staged runtime manifest in `desktop/src-tauri/target/olympus/runtime`. The opt-in test requires local EULA acceptance for disposable tests and network access for a fresh Gradle cache. It compares the runtime against the manifest digest compiled into the test, then rechecks every copied file. A mismatch aborts before the server starts. It creates a separate test instance, checks EULA handling and runs the deterministic integration flow with automatic backup enabled. No installed application data is used.

On macOS this reads `distribution/dist/Olympus.app/Contents/Resources/runtime`. From `desktop/src-tauri` run

```sh
cargo test --locked --features packaged runtime::integration::packaged_server -- --ignored --exact --nocapture
```

On Windows x64 use the absolute local drive path of the `runtime` directory beside the installed or extracted executable from that exact build. Set the value in the current PowerShell process. From `desktop/src-tauri` run

```powershell
$env:OLYMPUS_TEST_RUNTIME = (Resolve-Path -LiteralPath 'C:\path\to\Olympus\runtime').Path
cargo test --locked --features packaged runtime::integration::packaged_server -- --ignored --exact --nocapture
```

Windows execution, the installer and NVIDIA hardware remain host-specific verification steps. Cross-compilation alone does not exercise them.
