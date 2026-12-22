# ADR 0004 · Keep desktop management local to an owned process

Accepted for the private desktop build on December 17, 2026.

## Decision

Use Tauri 2 to host the local web application. Grant the main window only named management commands. Validate every console argument in Rust and translate it through a fixed vocabulary. The only URL opener dispatches the official Minecraft EULA to the operating system. A normal browser can display a user-selected snapshot but has no native capability. The account, build tools, packaged executable and host filesystem must be trusted.

The launcher owns a piped Node subprocess and supervises its lifetime. The controller retains ownership of inference, memory, credentials and bridge authentication. Java remains the sole source of authoritative survival state. Disable paid routing in the native launcher. Read recent, size-limited game and memory snapshots from the selected local installation. Drop stale data and handle every label as data. Never pass model output, imported text or chat to a process or dispatcher.

## Installation

For development, discover a checkout from the executable location. The [private package](../../distribution/README.md) instead resolves an OS-local data directory. Recreate a separate temporary workspace from the app's bundled, SHA-256-verified inputs on each launch. Include Node with its license, the compiled controller, its required JavaScript dependencies, the Gradle wrapper and our server sources. Require an installed JDK 25. On the first authorized server start Gradle acquires the pinned runtime dependencies from the configured upstream repositories. Keep acceptance, worlds, configuration, caches, backups and local data outside the application.

This design incurs a per-launch copy, Java compilation and first-run downloads. It avoids shipping game files and gives each installation a separate owner consent decision. The embedded manifest digest detects corrupted or replaced resources. An unsigned private executable still requires a trusted build and transport path.

## Recovery

Hold an exclusive desktop lock throughout supervised play. A durable session marker protects the interval before the JVM acquires its own world lock. Fail closed after an interrupted run. Never assume a process with a recycled PID belongs to Olympus. An administrator reviews possible orphan processes before recovery.

Require offline checkpoints for backup and restore. Transfer the lock to an optional worker on successful shutdown and retain all snapshots. Verify copies including the complete controller database when present. Refuse active sessions, SQLite sidecars and mixed memory state. Keep a verified rollback copy before replacing a complete world. When the world is missing or has no level.dat, verify the incoming snapshot first and retain any partial originals and paired memory outside automatic retention. Record their location in the replacement marker before moving files. Retiring the marker commits the exchange. Report leftover temporary files separately from an interrupted exchange. Stop on an interrupted swap so the operator can inspect the originals. A clean shutdown can take longer with automatic backups. The opt-in tray keeps the process and native supervisor alive independently of webview polling. There are no login items, autonomous restarts or unattended update privileges.
