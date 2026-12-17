# Olympus

A private Minecraft Java survival server for playing alongside ten persistent simulated players. This first build runs a dedicated Fabric server. It supports administrator-controlled player lifecycles and short, visible walks on level ground. Autonomous reasoning, settlement construction and the desktop app are future milestones.

## Run locally

Use a **JDK 25** on your PATH and in `JAVA_HOME`. Use a licensed Minecraft Java Edition **26.4** client for human play. No Node installation or extra accounts for agents are needed. The wrapper downloads Gradle, the official server and server-side dependencies on first use. The server reserves up to 2 GiB of Java heap. See [version pins and rationale](docs/DECISIONS/0001-server.md).

From the repository root on macOS or Linux, run the following. On Windows use `.\gradlew.bat` in place of `./gradlew`.

```sh
./gradlew clean build
./gradlew :server:runServer --console=plain
```

Before the first launch on a new checkout, read the [Minecraft EULA](https://www.minecraft.net/en-us/eula). If you agree, create `server/run/eula.txt` containing `eula=true`. The launcher checks this file without accepting for you. It is ignored by Git. The local server generates its world in `server/run/world`. Wait for `Done` and join **127.0.0.1:25565** via Multiplayer → Direct Connection. Login requires Minecraft Services. Never disable authentication to resolve a connection problem.

Type commands without a leading slash in the server terminal. In game, use the slash and a human account with administrator privileges (level 3 or higher). The console is sufficient for all operations. Replace `YourName` with the exact online player name. Wait for Atlas to join and stand nearby on clear, flat ground before using follow.

```text
olympus spawn Atlas
olympus list
olympus status
olympus follow Atlas YourName
olympus stop Atlas
olympus remove Atlas
```

| Command | Effect |
| --- | --- |
| `/olympus spawn <alias>` | Queue a normal login at world spawn or the player's saved location. Check the join message or list for completion. |
| `/olympus remove <alias>` | Cancel a pending login or disconnect and save a managed player. |
| `/olympus list` | Show the ten slots and their current activity. |
| `/olympus status` | Show the stop state, counts and server tick duration. |
| `/olympus follow <alias> <player>` | Follow an online, visible player within 32 blocks. Use the full name such as `AI.Hermes` for another simulated player. |
| `/olympus stop <alias>` | Cancel one task or pending login. |
| `/olympus stop` | Immediately cancel all inputs and pending joins. Block new tasks and joins. Players still experience survival physics and damage. |
| `/olympus resume` | Unlock commands. Issue new tasks explicitly. |

Use plain **`stop`** in the server console to save the world and shut down. After restart, spawn the desired players again. Identities and inventories persist in the world. Tasks do not resume automatically.

The direct walker stops near 2.5 blocks. It cancels on lost visibility, unsafe footing, low health, an obstruction, lack of progress or a five-minute deadline. There is no obstacle routing yet. Look for `event=follow_ended` in the server log. Avoid enabling Carpet's independent player or scripting controls for ordinary users.

## Configure and develop

The default slots are Atlas, Athena, Apollo, Hephaestus, Hades, Demeter, Artemis, Ares, Hermes and Poseidon. To rename a player, create `server/run/config/olympus.properties` while stopped, with one override per line such as `Atlas=Pioneer`. Use 1–13 ASCII letters, digits or underscores and unique aliases. Restart, then use `olympus spawn Pioneer`. The reserved profile becomes `AI.Pioneer` and keeps Atlas's UUID.

The standalone mod artifact is `server/build/libs/olympus-0.1.0.jar`. The Gradle launcher supplies the pinned runtime. The jar alone requires a matching Fabric server, Fabric API and Carpet. Never copy a game jar or the smoke fixture into the mods directory. Run `./gradlew :server:smokeTest` for the two-launch integration suite. See [tests](docs/TESTING.md), [measured performance](docs/PERFORMANCE.md), [current status](docs/PROGRESS.md) and [next steps](docs/SESSION_HANDOFF.md).

[Vision](docs/VISION.md) · [Roadmap](docs/ROADMAP.md) · [Architecture](docs/ARCHITECTURE.md) · [Survival contract](docs/SURVIVAL_RULES.md) · [Inference policy](docs/PROVIDERS.md) · [Contributor instructions](AGENTS.md)
