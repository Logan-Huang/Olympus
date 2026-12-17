# Progress · December 17, 2026

## Implemented and tested

- **M0.** The repository started with a README and Git attributes. The development machine reported macOS 26.4.1 arm64, 24 GB, native Temurin 25.0.5 and Intel Java 17, Git 2.50.1, Node 24.15.0, npm 11.12.1 and pnpm 11.25.0. No system Gradle was needed. Gradle 9.9.4 and dependency verification are checked in. A separate build from a fresh project directory produced a byte-identical release jar.
- **M1 server functionality.** The dedicated mod manages ten configurable, reserved identities. Tested administrator permission thresholds, invalid input, duplicate joins, cancellation, emergency stop, list, status, removal, survival ability checks and normal respawn after fatal damage. Vanilla saved UUID, position, health, food and inventory survived disconnect and process restart. A test observer received player-list updates. The add packet survived vanilla encoding and decoding with the listed flag set.
- **M2 first slice.** A visible player can be followed on clear, level ground using Carpet inputs. The fixture observed walking from 26.48 to 2.35 blocks away, including an intentional individual stop and restart. The direct walker refused a magma floor. A test-only probe broke an oak log with bare hands using Carpet attack input and collected its drop. No production mining command is available.
- **Checks.** Nine JUnit cases passed. The two-process suite passed against the actual dedicated server with online mode enabled. The standard development launcher also ran on a generated world, listened only on 127.0.0.1, accepted console commands, listed all ten players and shut down cleanly. See [measurements](PERFORMANCE.md). The release jar contains only Olympus classes and metadata.

## Open issues

- No signed-in, unmodified client was available. Human login, visible TAB, skin rendering, nametags, armor, animations and the ordinary client login path remain unverified. The profiles have no custom textures. One set of launches saw Minecraft Services discovery timeouts and initial tick stalls. Other launches completed without those timeouts. Keep online mode enabled.
- Direct following has a short range and no routing, jump, liquid handling, combat or path repair. Mining and pickup are feasibility tests. World protection, general physical skills, item recovery after death and task persistence still need implementation.
- Windows and Linux builds, prolonged hosting and active workload performance are unverified. Java 25 reports native-access and Unsafe warnings from upstream OSHI and JOML. Track them in future dependency upgrades.
- The current artifact is a local server mod. There is no desktop shell, AI, autonomous behavior, chat instruction path, durable controller memory or construction engine. See [roadmap](ROADMAP.md).

## Next priority

Perform the authenticated vanilla-client acceptance checks in [testing](TESTING.md). In parallel with that evidence, extend M2 with an interruptible, protection-aware skill to approach a visible log, mine it through authorized inputs and verify the inventory delta without fixture resources.
