# Offline skill benchmark

A quick, repeatable check on the planning behind gathering, crafting, food, inventory and walking. It compiles the real planner classes from `server/src/main/java` and runs them against small rules models. It does not start Minecraft, open a world, use the network or change any game code.

**It does not show how well agents play.** A pass means the plans were sound under simplified rules. Use the `:server:smoke…` tasks for evidence from a real server, and a live world for anything about skill level.

## Run it

Use JDK 25 from the checkout root. The runner compiles the garden layout and the planner-facing parts of the storage ledger. It extracts the dye list and harvestable items from Studio when the field planner needs them. It writes these compilation units into a temporary directory.

```
java benchmarks/skills/Run.java                    # full report, about 2 seconds
java benchmarks/skills/Run.java --check            # compare with baseline.tsv
java benchmarks/skills/Run.java --check --only nav # one family: gather, craft, food, pack or nav
java benchmarks/skills/Run.java --self-test        # test the benchmark itself, about 10 seconds
java benchmarks/skills/Run.java --help
```

Exit codes: 0 is fine, 1 is a regression or failed self-test, 2 means the benchmark could not run. Without `--check`, a failed scenario is reported but does not change the exit code.

To measure uncommitted work in another checkout, add `--repo <that checkout>`. Nothing is written there.

After a deliberate change, review the differences and then save a new baseline with `--save benchmarks/skills/baseline.tsv`.

## What it measures

| Family | Production code that decides | Scenarios |
| --- | --- | --- |
| gather | `Procurement`, `TimberCut`, `QuarryScan` | Orders for logs and cobblestone, and finding the nearest stone ledge |
| craft | `Procurement`, `CraftPlan`, `SmeltPlan` | From an empty pack to tools, a chest, furnace, ladders, torches, shield and bucket. Also lost drops, mixed wood, fuel choice and orders that must be declined |
| food | `FoodSearch`, `HuntEthics`, `CookPlan`, `MealPolicy` | Hunting trips near and far, sparing the last breeding pair, and 24,000-tick working days |
| pack | `SortPlan` | Sorting chests and packs without losing or moving protected items |
| nav | `Waypoints`, `LegRelay`, `Sweep`, `NavigationRoute` | The 12 single-walker courses of `:server:smokeNavBench` and three harder ones, each from five starting blocks |

Every number has a source:

- **Planner**: counted directly from what the production code returned, such as decisions, crafts, search legs and planning ticks.
- **Estimate**: worked out by this benchmark from vanilla rules, such as break times, travel ticks and hunger.
- **Reference**: worked out without the planner. A `_minimum` is a true lower bound for the same recipes or route. `grid_route` is the best block-to-block route with the whole map known, which a walker that sees only nearby ground can't be expected to match.

Resource cost appears as logs, cobblestone, ore, tool uses, wasted fuel and food points.

## How far to trust the estimates

Compare estimates only with other estimates from this benchmark. The walking model matches real courses loosely. These are its mean ticks beside the in-world ticks recorded in ADR 0029:

| Course | Estimate | In world |
| --- | --- | --- |
| open40 | 143 | 125 |
| diagonal28 | 144 | 123 |
| wall | 187 | 317 |
| pocket | 355 | 379 |
| slalom | 176 | 269 |
| descent | 150 | 233 |
| pillars | 253 | 195 |
| fenceGap | 395 | 155 |
| long110 | 580 | 444 |

It is most misleading around fences and walls. A lower estimate is a reason to run `:server:smokeNavBench`, not a result.

## Limits

- **Not covered:** anything that needs Minecraft. That includes steering and jumping (`Navigator`), sight (`NavigationTerrain`), tree felling (`Gather`), tunnelling (`Prospect`), menus, placing blocks, drops, mobs, weather, water and other agents.
- **The loops are stand-ins.** `Supply` follows `Procure`, `Course` follows `Walk`, and `Hunger` follows `FoodTrip` and `Reflexes`. A change to one of those four classes will not show up here.
- **Gathering always finds its target**, and animals stand still in the open. Those times are best cases.
- **`TransferPlan` is left out** because it needs Minecraft-bound classes.
- **It will need upkeep.** If a planner gains a Minecraft import or a renamed member, the benchmark stops with exit code 2 and says what changed.
- `nav.deep_pocket` fails today and is recorded that way in the baseline. It is a lead to check in world, not a confirmed bug.
