# Session handoff · December 17, 2026

Read [AGENTS.md](../AGENTS.md), [progress](PROGRESS.md), [server ADR](DECISIONS/0001-server.md) and [controller ADR](DECISIONS/0002-controller.md). Keep the Minecraft 26.4, Java 25, Fabric and Carpet pins together. The server sources live at `server/src/main/java/dev/olympus/server`. No profile lookup, shadowing, gameplay teleport, terrain writes or inventory edits in production.

Use `./gradlew clean build` with no other Gradle builds running. In `controller` run `npm ci`, `npm test`, then `npm run smoke -- --offline` with cached Gradle dependencies. The smoke CLI starts two isolated processes and uses a temporary database. For a faster survival test from the repository root run `./gradlew :server:smokeSkills --offline`. Local EULA acceptance is in ignored `server/run/eula.txt`. Every other installation needs its own acceptance.

Run `npm run dev` in `controller`, wait for startup and type `olympus spawn Atlas`, `olympus status`, then `olympus ask Atlas gather 3 logs` near trees. `olympus inspect Atlas` shows the outcome. Plain `stop` saves and exits. The development world is independent of the smoke worlds. No cloud service or AI account is required.

Next integration goal is three agents surveying a flat site, gathering their own materials and building the starter shelter with a real door, roof and light. Preserve the existing server restart, controller authorization, survival and inventory checks. Use a separate live-client acceptance pass when a signed-in client becomes available. Review [testing](TESTING.md) before making visual or cross-platform claims.
