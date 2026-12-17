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

Use native x64 Windows for the [current-user NSIS installer](https://v2.tauri.app/distribute/windows-installer/). The intended output is `distribution/dist/*-setup.exe`. The installer skips WebView2 setup. A working WebView2 runtime is required. The [macOS application bundle](https://v2.tauri.app/distribute/macos-application-bundle/) targets a single architecture, Apple Silicon or Intel, matching the build host. This script explicitly disables distribution signing and publishing. The default development configuration keeps bundling disabled. Treat `distribution/dist` as generated output. A rebuild replaces the matching artifact only after staging a complete candidate.

The runtime carries licenses for Node, the Gradle wrapper, Zod and the packaged JavaScript and fonts. The [notice generator](native-licenses.mjs) collects the Rust standard library notices from the active toolchain and traces runtime dependencies through the locked Cargo graph for the current host. It records exact source archive URLs and includes upstream terms. For crates omitting license files from their archives it checks SHA-256-pinned supplements from [objc2](https://github.com/madsmtm/objc2/blob/d7d2fa23ceaa5e6096c923b081040e5d81b3b9df/LICENSE.md), [rust-alloc-no-stdlib](https://github.com/dropbox/rust-alloc-no-stdlib/blob/0a81fd6928ea3b33c8cd484aa4575d50ffb98012/LICENSE) and the [SPDX license list](https://github.com/spdx/license-list-data/tree/v3.27.0/text). The [Mozilla Public License](https://www.mozilla.org/en-US/MPL/2.0/) source of the unmodified selectors component is available from its [crate archive](https://crates.io/api/v1/crates/selectors/0.41.0/download). Review all third-party notices, installer components, signing requirements and game terms separately before considering wider distribution.

The packager stages a clean lockfile-based controller build under the ignored Cargo target directory. It checks the [Node 24.24.0 archive digest](https://nodejs.org/en/blog/release/v24.24.0), verifies the executable version and retains the [upstream license](https://github.com/nodejs/node/blob/v24.24.0/LICENSE). It stages only the required controller JavaScript, Zod and license, production server source, launcher build files and the [verified Gradle wrapper](https://docs.gradle.org/current/userguide/gradle_wrapper.html). The wrapper JAR is checked against the [published digest](https://services.gradle.org/distributions/gradle-9.9.4-wrapper.jar.sha256) and is the only JAR in the package. Gradle 9.9.4 verifies its distribution ZIP and the [pinned dependency digests](../gradle/verification-metadata.xml). Tauri embeds a runtime manifest hash in Rust and copies [bundled resources](https://v2.tauri.app/develop/resources/) into the app. At startup the host verifies the manifest, file sizes, paths and digests before executing the copied runtime. The desktop ignores an ambient `OLYMPUS_INSTANCE_DIR` and supplies its own absolute data root only for packaged launches. A deliberate development CLI override is supported. Smoke tests ignore the override.

## Verification

Run the [native tests](../desktop/src-tauri/README.md) and frontend checks first. After building the package on macOS, ensure the ignored test EULA file records your acceptance for local isolated testing. From `desktop/src-tauri` run

```sh
cargo clippy --locked --features packaged --all-targets -- -D warnings
cargo test --locked --features packaged runtime::integration::packaged_server -- --ignored --exact --nocapture
```

The opt-in test reads the built app resources and creates a temporary, previously empty installation and Gradle cache. It uses the packaged native handlers and a real online-mode, loopback-only flat survival server on port 0. The test exercises EULA gating, startup, authenticated controller connection, Atlas spawn with empty inventory, console status, emergency stop, graceful shutdown and a verified backup. It leaves the development and installed app worlds untouched. A failure can preserve its private temporary directory for investigation.

On December 17, 2026, cold runs passed on macOS arm64 with Rust 1.100.1, bundled Node 24.24.0 and Temurin 25.0.5. The initial 89.30-second run included dependency downloads and a verified manual backup. Two subsequent runs in 136.63 and 97.50 seconds also checked fresh memory for the ten agents in the active world and exactly one verified automatic backup after clean shutdown. The latter run used deliberately invalid ambient instance and provider settings. Both were ignored. A separate native window check covered the first-run welcome, Settings, disabled EULA-gated controls and clean exit. Tray behavior, human login, Intel builds and Windows installer execution require separate hands-on checks. Windows distribution remains unverified.

The next cold run with the expanded notices passed in 224.48 seconds and produced one verified 34-file automatic backup. The final rebuild followed two server safety changes and an explicit desktop lock release. That source passed the separate [development integration test](../desktop/src-tauri/README.md) in 26.17 seconds with cached dependencies. The final bundle received the file and hash checks below. The preceding cold-run timing belongs to the earlier build.

The December 17 Apple Silicon build measured 133.89 MiB. All 224 runtime files matched the manifest, including 85 Java and Gradle inputs matching the checkout. The only JAR was the Gradle wrapper. The bundle contained notices for 190 native dependency packages, the Rust standard library, the JavaScript runtime, libraries and fonts. The app has the linker's local ad hoc signature with no team identifier. The following SHA-256 values identify this private build. Rebuilding after source or toolchain changes can produce different values.

| Path inside `Olympus.app` | SHA-256 |
| --- | --- |
| `Contents/MacOS/olympus-desktop` | `9b8e92b1d1b07fa25a9dcc189180a2281f06a6349f3fefc97ef90fe7bbc94ec2` |
| `Contents/Resources/runtime/manifest.json` | `cc1875c44ac336758d09b33b8d2315d837c36d87cf30aa7aaaf63a569b3a514e` |
