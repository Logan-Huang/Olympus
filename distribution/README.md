# Olympus private packages

**NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**

The package is intended for a private local installation. Review the [Minecraft EULA](https://www.minecraft.net/en-us/eula) and [Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines). The package contains our server sources and launcher. Minecraft, its runtime libraries, world files, credentials and EULA acceptance are excluded. Each installation downloads the pinned game and mod dependencies when its owner starts the server after acceptance.

## Run the macOS app

1. Build on a trusted Mac using the steps below. The generated app is at `distribution/dist/Olympus.app`. This internal test build has no distribution signature or notarization. Respect OS security checks. Use the native architecture. [Bundled Node](https://github.com/nodejs/node/blob/v24.24.0/BUILDING.md) requires macOS 13.5 or newer.
2. Install a **full JDK 25** with both `java` and `javac`. Olympus checks `JAVA_HOME`, macOS's Java installation locator and the JDK behind `javac` on PATH. Restart the app after changing the JDK. Running the package requires no checkout, npm, separate Node installation or system Gradle.
3. Open Olympus. Follow the EULA review link to the official site. Only the installation owner can decide to accept. The confirmation creates a new local `server/run/eula.txt`. An existing conflicting file requires manual review. Development acceptance never carries over.
4. Select the desired launch settings, then start the server. Allow network access to the [Gradle distribution](https://services.gradle.org/), [Minecraft binary host](https://piston-data.mojang.com/), [Fabric repository](https://maven.fabricmc.net/) and [Modrinth CDN](https://cdn.modrinth.com/) for initial provisioning. Authentication also uses external Minecraft services. First start can take several minutes. The host uses a private Gradle cache, SHA-256 checks and the same [launch configuration](../server/run.gradle) as development.
5. Wait for the ready signal. Join from an authenticated Minecraft Java 26.4 client on this machine at `127.0.0.1:25565`. The desktop uses direct instructions by default. An explicit local Ollama model is optional. Paid API routes stay disabled. See the [desktop controls](../desktop/README.md) and [backup and recovery procedures](../desktop/src-tauri/README.md).

**Design studio** is available on first launch without Java, server startup or model setup. Use the [schematic guide](../docs/SCHEMATICS.md) to create local exports. The 3D viewer needs a working WebGL 2 implementation. Optional local models, private test saves, shortcut launchers and generated example files are outside both packages.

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

Retain the prior app and matching data until the upgrade is verified. To roll back a database or world format change, restore the entire matching stopped installation with the prior executable. A desktop world backup covers the world and the **whole controller memory database**, including memories associated with other worlds. Configuration and acceptance are outside those snapshots. The first launch against an existing world after a change of runtime digest requires a verified upgrade snapshot. Automatic snapshots are kept by default. Opt into keeping the last 3–100 to rotate only verified automatic copies. Manual, upgrade and rollback copies remain. There is no automatic updater or uninstaller data migration. Review installer choices before uninstalling and preserve any data you need first.

## Build on the target platform

Start in a trusted checkout with Node 24.15 or later in the 24.x series, npm, Rust 1.95 or later, `curl`, `tar` and the [native Tauri prerequisites](https://v2.tauri.app/start/prerequisites/). On Windows use a current x64 machine with Microsoft C++ build tools, a Windows SDK, the MSVC Rust toolchain, `curl.exe`, `tar.exe` and WebView2 already installed. On macOS use Xcode Command Line Tools. The [workspace-local Rust setup](../desktop/src-tauri/README.md) avoids editing shell profiles.

From the repository root on macOS or in Windows PowerShell run

```sh
cd desktop
npm ci
cd ..
node distribution/package.mjs
```

Prefer native x64 Windows for the [current-user NSIS installer](https://v2.tauri.app/distribute/windows-installer/). The intended output is `distribution/dist/*-setup.exe`. The installer skips WebView2 setup. A working WebView2 runtime is required. The [macOS application bundle](https://v2.tauri.app/distribute/macos-application-bundle/) targets a single architecture, Apple Silicon or Intel, matching the build host. This script explicitly disables distribution signing and publishing. The default development configuration keeps bundling disabled. Treat `distribution/dist` as generated output. A rebuild replaces the matching artifact only after staging a complete candidate.

The runtime carries licenses for Node, the Gradle wrapper, Undici, Zod and the packaged JavaScript and fonts. The [notice generator](native-licenses.mjs) collects the Rust standard library notices from the active toolchain and traces runtime dependencies through the locked Cargo graph for the selected platform. It records exact source archive URLs and includes upstream terms. For crates omitting license files from their archives it checks SHA-256-pinned supplements from [objc2](https://github.com/madsmtm/objc2/blob/d7d2fa23ceaa5e6096c923b081040e5d81b3b9df/LICENSE.md), [rust-alloc-no-stdlib](https://github.com/dropbox/rust-alloc-no-stdlib/blob/0a81fd6928ea3b33c8cd484aa4575d50ffb98012/LICENSE) and the [SPDX license list](https://github.com/spdx/license-list-data/tree/v3.27.0/text). The [Mozilla Public License](https://www.mozilla.org/en-US/MPL/2.0/) source of the unmodified selectors component is available from its [crate archive](https://crates.io/api/v1/crates/selectors/0.41.0/download). Review all third-party notices, installer components, signing requirements and game terms separately before considering wider distribution.

The packager stages a clean lockfile-based controller build under the ignored Cargo target directory. It checks the [Node 24.24.0 archive digest](https://nodejs.org/en/blog/release/v24.24.0), verifies the executable version and retains the [upstream license](https://github.com/nodejs/node/blob/v24.24.0/LICENSE). It stages only the required controller JavaScript, Zod and license, production server source, launcher build files and the [verified Gradle wrapper](https://docs.gradle.org/current/userguide/gradle_wrapper.html). The wrapper JAR is checked against the [published digest](https://services.gradle.org/distributions/gradle-9.9.4-wrapper.jar.sha256) and is the only JAR in the package. Gradle 9.9.4 verifies its distribution ZIP and the [pinned dependency digests](../gradle/verification-metadata.xml). Tauri embeds a runtime manifest hash in Rust and copies [bundled resources](https://v2.tauri.app/develop/resources/) into the app. At startup the host verifies the manifest, file sizes, paths and digests before executing the copied runtime. The desktop ignores an ambient `OLYMPUS_INSTANCE_DIR` and supplies its own absolute data root only for packaged launches. A deliberate development CLI override is supported. Smoke tests ignore the override.

## Cross-build a Windows x64 candidate on Apple Silicon

The [Tauri Windows packaging guide](https://v2.tauri.app/distribute/windows-installer/) discusses limitations of cross-compiling NSIS installers. Use a private build environment with a matching Rust target, [LLVM-MinGW](https://github.com/mstorsjo/llvm-mingw/releases/tag/20261215), NSIS and 7-Zip. The December 17 run used the universal macOS UCRT LLVM-MinGW 20261215 archive with SHA-256 `b4351e7d29b9b0a706802a29e9006b0c617e06608d8d781d521d463c783bf46c`, NSIS 3.13 and 7-Zip 26.06. The assembler and linker came from the same private LLVM toolchain. Do not modify a shared compiler installation.

With the desktop dependencies installed, set `LLVM` to the extracted private LLVM directory, `NSISDIR` to NSIS's `share/nsis`, and include `makensis` and `7zz` on PATH. Use these steps in a terminal from the repository root.

```sh
rustup target add x86_64-pc-windows-gnu
(cd desktop/src-tauri && cargo fetch --locked --target x86_64-pc-windows-gnu)
export PATH="$LLVM/bin:$PATH"
export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER=x86_64-w64-mingw32-gcc
export CC_x86_64_pc_windows_gnu=x86_64-w64-mingw32-gcc
export AR_x86_64_pc_windows_gnu=x86_64-w64-mingw32-ar
# Only for this private release if the GNU library names are missing
lib="$LLVM/x86_64-w64-mingw32/lib"
test -e "$lib/libgcc_eh.a" || ln -s libunwind.a "$lib/libgcc_eh.a"
test -e "$lib/libgcc.a" || ln -s ../../lib/clang/23/lib/windows/libclang_rt.builtins-x86_64.a "$lib/libgcc.a"
node distribution/package.mjs --windows-gnu
```

Package one platform at a time. The staging directory is shared. Rebuild the macOS package before running the packaged macOS integration test if the last package targeted Windows.

## Verification

Run the [native tests](../desktop/src-tauri/README.md) and frontend checks first. After building the package on macOS, ensure the ignored test EULA file records your acceptance for local isolated testing. From `desktop/src-tauri` run

```sh
cargo clippy --locked --features packaged --all-targets -- -D warnings
cargo test --locked --features packaged runtime::integration::packaged_server -- --ignored --exact --nocapture
```

The opt-in test reads the built app resources and creates a temporary, previously empty installation and Gradle cache. It uses the packaged native handlers and a real online-mode, loopback-only flat survival server on port 0. The test exercises EULA gating, startup, authenticated controller connection, three player logins, private conversation, architecture preview, follow and console status, emergency stop, graceful shutdown and a verified backup. It leaves the development and installed app worlds untouched. A failure can preserve its private temporary directory for investigation.

## Private 0.2.0 candidates · December 17, 2026

Both packages are for local evaluation. Neither carries a distribution signature. The Apple Silicon app is 134.66 MiB. Its native binary has a local ad hoc signature. Rust 1.100.1, bundled Node 24.24.0 and Temurin 25.0.5 were used on the Mac. The host and frontend tests passed, along with strict packaged Clippy checks on macOS and for Windows x64 GNU. The macOS and Windows packages each passed verification of 251 runtime files in the final artifact. The Windows build produced a 28,714,344-byte installer. Extraction showed 260 files including the x64 host and WebView2 loader. These checks cover the installer contents only.

The packaged Mac integration test passed in 335.86 seconds including dependency downloads into an empty Gradle cache. Three players joined with empty inventories. The test observed private deterministic chat and design during follow, confirmed the shared work priority and emergency stop, then verified one automatic backup containing 41 files after clean shutdown. This timing covers the full test. See [performance](../docs/PERFORMANCE.md) for measurements with local models.

The Windows candidate still needs installation, clean boot, upgrade, restore and removal on a Windows x64 machine with JDK 25 and [WebView2](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/distribution). Run the [installed-runtime test](../desktop/src-tauri/README.md) there. No Intel Mac package was produced. An authenticated Minecraft client join and hands-on tray checks remain open.

| Artifact | SHA-256 |
| --- | --- |
| `Olympus.app/Contents/MacOS/olympus-desktop` | `6ff0628ccb7ff7ee01d8cd67d6a519d77f090081b6e6b66e20447b7bc238a9fc` |
| `Olympus.app/Contents/Resources/runtime/manifest.json` | `0a379c544d184aa975988ccca5a3581e6f8505e5140602e2d8d4ab32c09c7c73` |
| `Olympus_0.2.0_x64-setup.exe` | `4130ab3e2de8da0ec44a6203f0e5b9800c348e4ac6f2bdf6c8434543b0765508` |

The [development shortcuts](../docs/PLAY.md) in this checkout depend on private local data. They are separate from the transferable artifacts. Running them on a clean machine requires different setup. Use the ordinary application for a fresh installation.
