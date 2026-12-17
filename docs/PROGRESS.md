# Progress · December 17, 2026

## Tested milestones

- **M0.** The initial repository contained a README and Git attributes. The development machine is macOS 26.4.1 arm64, 24 GB, native Temurin 25.0.5 and Intel Java 17, Git 2.50.1, Node 24.15.0, npm 11.12.1 and pnpm 11.25.0. Gradle 9.9.4 and dependency verification are checked in. See [ADR 0001](DECISIONS/0001-server.md).
- **M1 server.** Ten persistent survival profiles, permission checks, cancellation, emergency stop, normal death and respawn, packet-level TAB listing and genuine restart persistence. The development launcher ran an authenticated, loopback-only server in a normal generated world. See [measurements](PERFORMANCE.md).
- **M2 physical actions.** Live follow, obstacle detour, jump and descent, lost-target stop, hazard refusal, timed mining, witnessed pickup, placement, menu interactions and material accounting. Static protected boxes and target reservations guard actions. Navigation is a bounded local search. It can fail on rough terrain, occlusion or a moving obstruction.
- **M3 survival.** A fresh empty Hermes harvested four logs, produced planks, a table, sticks and a wooden pickaxe, mined stone, smelted charcoal, made and placed a torch and deposited and withdrew two torches. The isolated world supplied the terrain, furnace and single chest. Separate fixtures exercised interrupted eating, surfacing, fire escape, retreat, shield and opt-in melee defense. The integrated suite also rejected protected and occluded targets, recovered five fresh drops after respawn and placed a plank through a real jump. Recovery infers ownership from the first visible scatter. Merged or hidden drops may be missed. Other recipes and combinations have less coverage. Sleeping needs live verification.
- **M4–5 controller.** Strict TypeScript and SQLite, deterministic language instructions, optional inference, typed proposals and an authenticated local bridge. A real controller-driven run accepted the log and crafting instructions and completed the survival chain in 769 ticks. The controller suite passed 26 tests including mock providers. No live inference, billing or OS credential store access was used. See [providers](PROVIDERS.md).
- **M6–7 foundations.** Single chest transfers, position claims and a validated rectangular shelter blueprint with material planning, rotation and constrained JSON import. The blueprint tests evaluate plans. A complete build by three empty players still needs evidence.

## Outstanding evidence

An authenticated, unmodified human client is unavailable. Actual login, TAB rendering, nametags, armor, default skin and animations remain unverified. Minecraft Services timeouts sometimes delay launch. Keep authentication enabled. Windows, Linux, distribution, long hosting runs, local model performance and gaming load remain unverified. OSHI and JOML emit upstream JVM warnings.

No claim of general survival, settlement autonomy, production reliability or a finished desktop release. See the [roadmap](ROADMAP.md) and [handoff](SESSION_HANDOFF.md).
