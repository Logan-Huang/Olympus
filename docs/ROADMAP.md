# Roadmap

Prioritize playable changes with repeatable checks. Each row builds on earlier foundations unless a narrower dependency is listed. See [progress](PROGRESS.md) for current evidence.

| Milestone | Dependency and exit test |
| --- | --- |
| M0 · Foundation | Reproduce a pinned build and offline unit suite, document operations, keep private data out of Git. |
| M1 · Player lifecycle | Run fifteen survival profiles with distinct saves. Test permission denial, stop, death, reconnect and shutdown. Confirm TAB, nametags, skins, held items, armor and movement from an unmodified client. |
| M2 · Physical actions | Follow and stop on real terrain. Navigate around obstacles with bounded work. Target, break, collect and place through validated player actions. Exercise lost targets, changed terrain and protection. |
| M3 · Survival chains | Gather wood and stone from empty inventories, craft and replace tools, smelt, feed, defend and recover after death. Test failure and resource loss. |
| M4 · Inference | After an action contract exists, support structured plans, local Ollama, cancellation and fallback. Prove that prompt injection cannot reach privileged actions. Gate every external provider independently. |
| M5 · Individual intelligence | Persist world-specific memories, traits, goals, relationships and bounded conversations across restarts. |
| M6 · Cooperation | Allocate dependent work and shared inventory without double reservations. Reassign a failed task and reconcile actual deliveries. |
| M7 · Construction | Verify a connected, costed blueprint with supported placements, inspection and repair. Pass the three-agent starter shelter scenario in [vision](VISION.md). |
| M8 · Architecture | Preview and construct stylistically coherent multi-worker buildings from parameterized designs and validated imports. |
| M9 · Civilization | Maintain a settlement, supply chain, social activity and independent projects through unattended play and recovery. |
| M10 · Desktop | Build Tauri controls incrementally as backends stabilize. Verify lifecycle, agent details, explored map, projects, provider controls, performance and settings with real data. |
| M11 · Operations | Profile throughout development. Validate resource limits, load adaptation, backup and restore, crash recovery and a Windows soak while gaming. |
| M12 · Distribution | Test clean Windows and macOS installations, consent, dependency setup, upgrade, rollback and documentation. Keep the server portable to Linux. |

## 0.2 checkpoint

Implementation reaches the distribution milestone in private builds. The table above lists exit tests, not a blanket acceptance result. See [progress](PROGRESS.md) for measured results and [handoff](SESSION_HANDOFF.md) for reproduction.

* M1–M7 have dedicated-server coverage including restart, independent model assignments, private concurrent questions, teamwork and the empty-inventory shelter. Client rendering and live provider authentication need separate evidence.
* M8 has eight house profiles, a lookout, a forest lodge, nine site modules and a separate [manor design studio](SCHEMATICS.md). Improve dependable multi-day gathering before adding another large physical plan. Validate distributed delivery to avoid losing usable stock on wall reassignment.
* M9 has limited expansion authorizations, visible storage, peer cooperation and repair. Long-running economic and political simulation is deferred.
* M10–M12 have desktop controls, tested local runtime packaging, recovery safeguards, a Mac app and a cross-built Windows installer. Windows installation, upgrades, extended operation under gaming load, human joins and release signing still need verification.
