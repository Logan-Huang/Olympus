# 0029 · Pipelined legs and sprint hops

Accepted December 19, 2026. Since December 25 ordinary walks up to 256 blocks plan and follow their way as in [0053](0053-planned-ways-at-a-run.md). The legs and their relay below are what a walk falls back to when that finds no way, and what mines, recovery and longer walks use. The sprint hops are unchanged.

## Context

The owner asked us to study [minecraft-pathfinding](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding) and bring over what makes its movement good. That repository is `@nxg-org/mineflayer-pathfinder` 0.0.26, a Mineflayer pathfinder. Its `package.json` declares the MIT license; the repository has no LICENSE file. We read its source on December 19, 2026. Olympus uses only the ideas. No code was copied, and nothing from it is a dependency.

What it does well:

- **It moves while it plans.** [`ThePathfinder.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/ThePathfinder.ts) and [`partialPathProducer.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/mineflayer-specific/pathProducers/partialPathProducer.ts) walk a partial path while A\* computes the next slice. They keep 90% of each slice and start the next search from its last move. [`astar.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/abstract/algorithms/astar.ts) runs to a 40 ms budget per tick. `AStarBackOff` picks a partial end by `h + g·k` for several `k`.
- **Executors simulate physics.** In [`movementExecutor.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/mineflayer-specific/movements/movementExecutor.ts) and [`movementExecutors.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/mineflayer-specific/movements/movementExecutors.ts), `isComplete` steps physics one tick ahead. A move counts as complete once reaching the target is unavoidable, so moves chain without centring on each block. `canJump` sprint-jumps on flat moves when a simulated jump lands inside the path. In [`movementUtils.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/mineflayer-specific/movements/movementUtils.ts), `JumpCalculator` searches the takeoff and sprint ticks by simulation. Parkour jumps at the last tick before the body leaves the block.
- **Costs are ticks.** [`costs.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/mineflayer-specific/movements/costs.ts) uses Baritone's tick costs, such as walk 4.633, sprint 3.564 and walk-off 3.706 ticks per block, plus fall and jump times from vanilla gravity.
- **It merges moves after planning.** [`post/optimizers.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/mineflayer-specific/post/optimizers.ts) merges straight level runs checked by raycasts, chains of drop-downs and a climb followed by flat moves.
- **A wide move set.** [`movementProviders.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/mineflayer-specific/movements/movementProviders.ts) has forward, diagonal, step-up, drop-down, pillar and parkour moves over gaps of up to five blocks. It also has momentum-led steering in [`controls.ts`](https://github.com/Minecraft-Pathfinding/minecraft-pathfinding/blob/main/src/mineflayer-specific/movements/controls.ts).

We compared this against `Walk`, `Waypoints`, `Navigator`, `NavigationRoute` and `Sweep`. Olympus already merges straight runs: `openLane` checks a swept corridor with the full braking distance each tick. It already runs through queued targets inside a leg. The largest measured gap was the stop at the end of every leg. A long walk is a chain of short `Waypoints` legs of up to 9 blocks. After each leg the walker braked for about 5 ticks, then stood still for 10–12 ticks while the next leg searched at the balanced budget of 3 expansions a tick. We traced the wall, descent and long110 courses of `:server:smokeNavBench`. In those courses the settled look was the main source of stationary ticks. The pocket course's wider search also stood still for about 40 ticks. The second gap was speed on long level lanes: Olympus sprinted, but never sprint-jumped.

Our ranking: (1) the settled look at leg ends; (2) sprint jumps on clear lanes; (3) drop-downs taken from rest; (4) completion at the cell centre; (5) tick costs in the leg search; (6) parkour.

## Decision

### Leg relay

While walking the last target of a leg, and within 5 blocks of it, the walker plans the next leg from that target. The plan uses the same `Waypoints` search, exclusions, pockets and floor limit as a settled look. It plans only over terrain the walking body sees that tick, and spends the active performance profile's expansion budget. It does not run on a tick when the navigator's own local search holds the budget. The rest of the current leg is counted as walked, so the new leg does not turn back over it.

On arrival the walker goes straight into the planned leg when all of these hold:

- the body stands on its first tread, on the ground, with no one close enough to push;
- `LegRelay.judge` agrees.

The books stay the same as in a settled look. A gain of more than 0.5 blocks resets the stall count, and a look without gain adds one. The look that would mark a pocket (the third without gain), clear a crown (the second in a timber trip) or give up is always taken standing still, with every crossing, shelf and backtrack rule. If the relay declines, the walker stops as before. Its settled look reuses the finished plan when the body rests on that same tread. Each target of a relayed leg is checked against the current view before it is walked, and `Navigator` still checks each step and corridor. A planned leg that is about to be relayed lets the walker carry speed through the last target of the leg it is on, using the existing `onward` flag.

### Predicted sprint hops

`Stride` computes a vanilla sprint jump over level ground from the carried velocity, without game state. Each tick it adds the input acceleration (0.13 on the ground, 0.026 in the air), moves, and damps by 0.546 on the ground or 0.91 in the air. The takeoff adds a 0.2 sprint boost, and vertical speed follows 0.42 up, then (vy − 0.08) × 0.98. A jump lasts 12 ticks, peaks at 1.25 blocks and covers 3.68 blocks from a steady sprint. Chained jumps cover 4.21 blocks per 12 ticks, about 7 m/s. A steady sprint is 5.7 m/s. Unit tests pin these values.

On an open lane, `Navigator` sprint-jumps only when all of these hold:

- it is already sprinting on the heading, within 4 degrees, carrying at least 0.12 blocks a tick;
- food is at least 14 and health at least 12;
- it is out of liquid, not urgent and not crowded;
- the predicted arc plus the 2.25-block braking room fits before the lane's target and inside the world border;
- every cell the body's width sweeps over that distance is seen, on the same tread, clear of hazards, not leaves, and has jump headroom.

In the air it holds the stride without replanning, and lets go on liquid, item use or stair mining. Back on the ground the normal lane checks run again before anything else. A failed check is retried after 4 ticks, not every tick. Each jump costs the vanilla 0.2 exhaustion, which is why the food reserve is higher than sprinting's 10.

### Tried and dropped

- **Walking off a one-block step at walking pace.** Descent went from 233 to 230 ticks, and nothing else changed. A body carried past the lower tread also lands in a cell the route never checked.
- **Completing a target when the body is in its cell and moving away from the centre.** Descent got slower, 233 to 312 ticks.
- **Looking ahead from 3 blocks instead of 5.** Pillars and the total got worse (4,087 ticks).

### Rejected

- **Hidden terrain.** Its move providers read any loaded block. Olympus plans only over ray-cast-visible terrain (`NavigationTerrain`), so every ported part uses that view.
- **Breaking and placing as path moves.** These are its dig, place and pillar costs. In Olympus, mining, pillaring and building are separate skills with protection, claim and tool checks.
- **Parkour over gaps.** A safe gap jump needs the gap floor and the far landing in sight, plus a fall check if it misses. Our view does not promise both, and the bench has no gap course yet.
- **Wall-clock A\* budgets.** A 40 ms slice is most of a 50 ms tick. Olympus bounds planning by expansion counts from the performance profile.
- **A full physics replica stepping each candidate.** We need one fixed-input arc on level ground, and `Stride` is that closed recurrence.
- **Momentum-led steering and tick costs inside `Waypoints`.** These were not tried here and remain open.

## Verification

`:server:smokeNavBench` (phase 92) runs 18 legs on a disposable flat world. Conditions: Windows 11, JDK 25.0.5.1, the Gradle wrapper offline, and at times another agent's smoke server on the same machine. Every course is deterministic except crowd4, which has two stable outcomes on both the old and the new code. Totals are therefore compared within the same outcome. Three runs were made on each side.

| | Arrivals | Ticks | Stationary | Restarts | Relays | Damage |
|---|---|---|---|---|---|---|
| Before (fast crowd4) | 18/18 ×2 | 3,907 | 546 | 135 | — | 0 |
| After (fast crowd4) | 18/18 ×2 | 3,656 | 426 | 120 | 20 | 0 |
| Before (slow crowd4) | 18/18 | 4,016 | 573 | 143 | — | 0 |
| After (slow crowd4) | 18/18 | 3,763 | 453 | 128 | 20 | 0 |

Per course, before → after ticks:

- open40 148 → 125
- diagonal28 147 → 123
- wall 362 → 317
- pocket 426 → 379
- slalom 295 → 269
- fenceGap 160 → 155
- long110 539 → 444
- stairs6, bumps, hazards, corridor2 and the crowd4 legs unchanged
- descent 225 → 233
- pillars 189 → 195

Sprint ticks were 1,763 and are now 1,774. Hops stay inside sprinting lanes, and the time saved is airborne speed.

The mean walk cost per tick was 41–61 µs before and 43–45 µs after. In alternating runs under the same load it was 47.1 µs with both parts off and 45.0 µs with both on. With both parts switched off by temporary flags, which were removed afterwards, the bench reproduced the baseline exactly (3,907 and 4,016 ticks). Single walk ticks varied from 3.4 to 18 ms at most on both sides, depending on machine load.

`:server:smokeTimberField -PtimberTrace=true` (phase 220) ran four workers on seed 7028296076307901882 for 7,200 ticks. Three runs were made on each side:

| | Logs per agent-minute | Trees complete | Floating logs | Jumps | Still jumps | Failed tasks | Deaths |
|---|---|---|---|---|---|---|---|
| Before | 4.79, 5.58, 5.63 (mean 5.33) | 64 of 71 | 1 in total | 150 per run | 22 per run | 27 per run | 0 |
| After | 5.25, 5.67, 5.00 (mean 5.31) | 69 of 74 | 1 in total | 183 per run | 18 per run | 19 per run | 0 |

Wood per minute did not change; single runs vary widely. The extra jumps are sprint hops on trips between trees.

These checks passed on the final code:

- `:server:smokeTest` (phases 1 and 2)
- `:server:smokeBase` (phase 4: 33 blocks in 1,824 ticks with three empty workers)
- `:server:smokeWilderness -PwildernessSeed=1 -PfastProbe=true`, twice (phase 12: built with a torch before nightfall, at 2,600 and 2,200 ticks)
- `:server:smokeSwim` (phase 150)
- `:server:smokeCombat` (phase 84)
- `:server:smokeHillHouse` (phase 240)
- `gradlew.bat build`: 695 server unit tests, one long-standing skip. `StrideTest` pins the jump arc and chained-jump speed. `LegRelayTest` pins the relay verdicts and the rejection of unknown inputs.

## Consequences

`Walk.Journey` holds up to two more plans (`ahead`, `kept`), and every reset clears them. `NavBenchProbe` reports `relays` per course and in `NAVBENCH_SUMMARY`. The hop adds one swept-corridor check at most every 4 ticks while sprinting on a lane. Walking agents now jump while they sprint on long, open, level ground. This uses a little more food on long trips, and it shows up in jump counts such as `:server:smokeTimberField`'s `jumps=`.
