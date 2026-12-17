# Olympus private packages

**NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**

The package is intended for a private local installation. Review the [Minecraft EULA](https://www.minecraft.net/en-us/eula) and [Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines). The package contains our server sources and launcher. Minecraft, its runtime libraries, world files, credentials and EULA acceptance are excluded. Each installation downloads the pinned game and mod dependencies when its owner starts the server after acceptance.

## Run the macOS app

1. Build on a trusted Mac using the steps below. The generated app is at `distribution/dist/Olympus.app`. This internal test build has no distribution signature or notarization. Respect OS security checks. Use the native architecture. [Bundled Node](https://github.com/nodejs/node/blob/v24.24.0/BUILDING.md) requires macOS 13.5 or newer.
2. Install a **full JDK 25** with both `java` and `javac`. Olympus checks `JAVA_HOME`, macOS's Java installation locator and the JDK behind `javac` on PATH. Restart the app after changing the JDK. Running the package requires no checkout, npm, separate Node installation or system Gradle.
3. Open Olympus. Follow the EULA review link to the official site. Only the installation owner can decide to accept. The confirmation creates a new local `server/run/eula.txt`. An existing conflicting file requires manual review. Development acceptance never carries over.
4. Select the desired launch settings, then start the server. Allow network access to the [Gradle distribution](https://services.gradle.org/), [Minecraft binary host](https://piston-data.mojang.com/), [Fabric repository](https://maven.fabricmc.net/) and [Modrinth CDN](https://cdn.modrinth.com/) for initial provisioning. Authentication also uses external Minecraft services. First start can take several minutes. The host uses a private Gradle cache, SHA-256 checks and the same [launch configuration](../server/run.gradle) as development.
5. Wait for the ready signal. Join from an authenticated Minecraft Java 26.4 client on this machine at `127.0.0.1:25565`. The desktop uses direct instructions by default. An explicit local Ollama model is optional. Paid API routes stay disabled. See the [desktop controls](../desktop/README.md) and [backup and recovery procedures](../desktop/src-tauri/README.md).

## Storage and upgrades

[Tauri's local data directory](https://docs.rs/tauri/latest/tauri/path/struct.PathResolver.html#method.app_local_data_dir) is normally `~/Library/Application Support/dev.olympus.desktop` on macOS or `%LOCALAPPDATA%\dev.olympus.desktop` on Windows. The visible EULA path identifies the active installation. Treat this directory and all backups as private. Do not share it or commit it.

| Relative path | Purpose |
| --- | --- |
| `server/run` | Server configuration, EULA, logs, live status, local runtime and persistent world |
| `controller/run` | Memory database and recent memory status |
| `backups/desktop` | Verified world and database snapshots |
| `gradle-home` | Dedicated Gradle distribution and dependency cache |
| `runtime` | Disposable, verified working copies of the packaged inputs |

Allow space for the application, an additional copy of its runtime, downloaded dependencies, world growth and backups. Stop and quit cleanly before upgrading. Verify a backup in Settings, then preserve a separate copy of the entire stopped installation's data. Upgrade by replacing the app bundle with a new trusted build or running the next private installer. Keep the identifier unchanged. Confirm the world, roster and controller after restart. The app reads its own verified sources on each launch. A crash can leave temporary directories under `runtime`. Treat suspected interrupted sessions according to the [recovery guide](../desktop/src-tauri/README.md).

Retain the prior app and matching data until the upgrade is verified. To roll back a database or world format change, restore the entire matching stopped installation with the prior executable. A desktop world backup covers the world and the **whole controller memory database**, including memories associated with other worlds. Configuration and acceptance are outside those snapshots. There is no automatic updater, uninstaller data migration or automatic deletion of snapshots. Review installer choices before uninstalling and preserve any data you need first.

## Build on the target platform

Start in a trusted checkout with Node 24.15 or later in the 24.x series, npm, Rust 1.95 or later, `curl`, `tar` and the [native Tauri prerequisites](https://v2.tauri.app/start/prerequisites/). On Windows use a current x64 machine with Microsoft C++ build tools, a Windows SDK, the MSVC Rust toolchain, `curl.exe`, `tar.exe` and WebView2 already installed. On macOS use Xcode Command Line Tools. The [workspace-local Rust setup](../desktop/src-tauri/README.md) avoids editing shell profiles.

From the repository root on macOS or in Windows PowerShell run

```sh
cd desktop
npm ci
cd ..
node distribution/package.mjs
```

Use native x64 Windows for the [current-user NSIS installer](https://v2.tauri.app/distribute/windows-installer/). The intended output is `distribution/dist/*-setup.exe`. The installer skips WebView2 setup. A working WebView2 runtime is required. The [macOS application bundle](https://v2.tauri.app/distribute/macos-application-bundle/) targets a single architecture, Apple Silicon or Intel, matching the build host. This script explicitly disables distribution signing and publishing. The default development configuration keeps bundling disabled.

The packager stages a clean lockfile-based controller build under the ignored Cargo target directory. It checks the [Node 24.24.0 archive digest](https://nodejs.org/en/blog/release/v24.24.0), verifies the executable version and retains the [upstream license](https://github.com/nodejs/node/blob/v24.24.0/LICENSE). It stages only the required controller JavaScript, Zod and license, production server source, launcher build files and the [verified Gradle wrapper](https://docs.gradle.org/current/userguide/gradle_wrapper.html). The wrapper JAR is checked against the [published digest](https://services.gradle.org/distributions/gradle-9.9.4-wrapper.jar.sha256) and is the only JAR in the package. Gradle 9.9.4 verifies its distribution ZIP and the [pinned dependency digests](../gradle/verification-metadata.xml). Tauri embeds a runtime manifest hash in Rust and copies [bundled resources](https://v2.tauri.app/develop/resources/) into the app. At startup the host verifies the manifest, file sizes, paths and digests before executing the copied runtime. The desktop ignores an ambient `OLYMPUS_INSTANCE_DIR` and supplies its own absolute data root only for packaged launches. A deliberate development CLI override is supported. Smoke tests ignore the override.

## Verification

Run the [native tests](../desktop/src-tauri/README.md) and frontend checks first. After building the package on macOS, ensure the ignored test EULA file records your acceptance for local isolated testing. From `desktop/src-tauri` run

```sh
cargo clippy --locked --features packaged --all-targets -- -D warnings
cargo test --locked --features packaged runtime::integration::packaged_server -- --ignored --exact --nocapture
```

The opt-in test reads the built app resources and creates a temporary, previously empty installation and Gradle cache. It uses the packaged native handlers and a real online-mode, loopback-only flat survival server on port 0. The test exercises EULA gating, startup, authenticated controller connection, Atlas spawn with empty inventory, console status, emergency stop, graceful shutdown and a verified backup. It leaves the development and installed app worlds untouched. A failure can preserve its private temporary directory for investigation.

On December 17, 2026, the first cold run passed on macOS arm64 with Rust 1.100.1, Node 24.24.0 in the package and Temurin 25.0.5. It took 89.30 seconds including dependency downloads and created a verified 34-file backup. This was a headless integration check. Native window interaction, tray behavior, human login, Intel builds and Windows installer execution require separate hands-on checks. Windows distribution remains unverified.
