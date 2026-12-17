# Roadmap

Prioritize playable changes with repeatable checks. Each row builds on earlier foundations unless a narrower dependency is listed. See [progress](PROGRESS.md) for current evidence.

| Milestone | Dependency and exit test |
| --- | --- |
| M0 · Foundation | Reproduce a pinned build and offline unit suite, document operations, keep private data out of Git. |
| M1 · Player lifecycle | Run ten survival profiles with distinct saves. Test permission denial, stop, death, reconnect and shutdown. Confirm TAB, nametags, skins, held items, armor and movement from an unmodified client. |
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

Next gates are vanilla-client evidence and safe navigation. Avoid adding an AI controller before physical actions have machine-checkable outcomes.
