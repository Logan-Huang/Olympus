# Session handoff · December 17, 2026

Read [AGENTS.md](../AGENTS.md), [progress](PROGRESS.md), [play instructions](PLAY.md) and the [roadmap](ROADMAP.md). The project uses Java 25, Java Edition 26.4, Fabric, Carpet, Node 24.15+ in the 24.x series and a locked Rust workspace. The packaged app, development installation and disposable tests have different data roots. Preserve those boundaries.

## Reproduce

For Windows, start with the [x64 quick start](WINDOWS.md). The [three Figma directions](brand/README.md) are design options. The 0.2.0 packages retain the original summit.

1. For the desktop on the original Mac, run the ignored `distribution/dist/Play with local models.command` shortcut. The optional `Visit medieval house.command` and `Visit forest lodge.command` use private copies of completed trials. Use one launcher at a time. Stop with plain `stop` for the visitor servers. The [guide](PLAY.md) lists locations and prerequisites.
2. For a fresh checkout run `./gradlew clean build :server:smokeJar` only when all builds and servers are stopped. Clean removes the disposable test worlds. Follow the [EULA instructions](../README.md) per installation. Use `gradlew.bat` on Windows.
3. In `controller`, run `npm ci --ignore-scripts`, `npm test` and `npm run smoke -- --offline` with populated Gradle caches. Run `node scripts/verify-conversations.mjs --ten` from the root for the deterministic test. Add `--local` only for the explicit two-model probe with both Ollama tags installed. See [tests](TESTING.md).
4. In `desktop`, run `npm ci --ignore-scripts`, `npm test` and `npm run build`. In `desktop/src-tauri` use `cargo test --locked`. Follow the separate [package instructions](../distribution/README.md) to rebuild the app or installer and exercise the isolated cold start.
5. From the root run `node scripts/export-designs.mjs`, then `node desktop/test/minecraft/verify.ts distribution/dist/Schematics/*.schem` in a shell that expands globs. This exercises the [full categorical matrix](SCHEMATICS.md) and the three samples. On Windows pass the three paths individually. The Java verifier requires the extracted pinned libraries from the Gradle build.
6. Run `./gradlew :server:smokeTest :server:smokeBase :server:smokeWorks :server:smokePeers --offline` for survival, restart and team regression checks. For the empty lodge use `./gradlew :server:smokeLodge -PlodgeGather=true -PlodgeStone=true --offline`. Run `./gradlew :server:smokeWilderness -PwildernessSeed=1 -PwildernessLodge=true --offline` separately. That trial is intentionally allowed to fail on normal survival hazards. Preserve successful reference saves outside build output before cleaning.

## Preserve local evidence

The ignored `.work/starter`, `.work/ai-house` and `.work/lodge-trial` directories contain the preserved starter, generated medieval house and flat trial lodge respectively. The latter two use separate persistent copies under `.work/house-lab` and `.work/lodge-lab` when visited. Never run fixtures on a working save. Preserve `.work/inference` for the local two-model shortcuts. The ignored sample gallery, screenshots and diagnostic snapshots under `distribution/dist` are separate from the packages. No path to them is required to open Design studio.

## Next priorities

The most useful gameplay test is a reliable empty-start lodge in multiple naturally generated worlds. Compare real material deficits before relieving a helper. Return useful partial loads through an owner-approved visible chest. Avoid re-gathering the same share after reassignment. Plan night shelter and resume only from recorded safe points with actual inventory checks. Keep user stop, death and permission failures terminal.

For larger buildings, physically test one decorated bay with glazing, brackets and removable scaffolding. Add only verified recipes and placements to the survival builder. Do not raise the import limit to imply execution support. Verify a signed-in vanilla human client and Windows first-run, upgrade, recovery and gaming load before release.
