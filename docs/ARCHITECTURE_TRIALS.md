# Building a timber house

With three idle Olympus agents online, an operator can select a design, inspect it and start construction. The crew must be on the ground in the Overworld, within 24 blocks of the foreman.

```text
/olympus house medieval 5 5 oak -1
/olympus project
/olympus build Atlas Hermes Athena
```

The arguments are style, entrance width, depth, preferred wood and rotation. For ordinary homes, width is 5 or 7. Depth is 5, 6 or 7. The watchtower requires 7×7. The separate forest lodge requires 15×9. Use `-1` to try all four orientations at a candidate site. Values `0`, `1`, `2` and `3` face the entrance north, east, south and west respectively. Use `/olympus project` again to follow construction.

## Current cottage trials

New 7 × 7 and 11 × 7 pitched cottages use framed upper glazing, eaves and a stepped gable. With glazing available, the level 7 × 7 rustic build used 181 placements, including 11 panes. The 11 × 7 medieval variants used 306 placements including 16 panes. The rustic gallery used 309 placements. Veranda lights, local stone, a wooden grille in place of glass and additional footings depend on the site and supplies. Interior work follows separately. See [the play guide](PLAY.md) and [isolated tests](TESTING.md).

## Earlier profile benchmarks

Each pair of figures below gives **5×5 / 7×7**, except the 7×7 watchtower. These record the original plans on level ground with empty inventories. Use the current preview for new orders. Log estimates include the crew's individual oak recipe batches and the field workbench. Placements count the two-part door once and exclude the workbench. Height counts occupied levels above the ground, including a partial top level.

| Style | Distinctive details | Placements | Logs | Height | Fence windows |
| --- | --- | ---: | ---: | ---: | ---: |
| `medieval` | Paired doorposts, steep gables and slab ridge | 76 / 159 | 43 / 64 | 5 / 6 | 4 / 6 |
| `nordic` | Clipped gable ends and side posts | 74 / 149 | 39 / 62 | 5 / 6 | 4 / 6 |
| `rustic` | Low inset roof and a single opening on each side | 65 / 121 | 33 / 48 | 4 / 4 | 2 / 2 |
| `japanese` | Nested roof tiers, slab ends and alternating side posts | 66 / 130 | 37 / 54 | 5 / 5 | 4 / 6 |
| `modern` | Flat fascia, offset posts and long runs of windows | 56 / 96 | 32 / 42 | 3 / 3 | 6 / 10 |
| `greek` | Paired pediments, regularly spaced front and rear posts | 73 / 139 | 40 / 55 | 5 / 6 | 4 / 4 |
| `gothic` | Narrow window groups, steep ends and a raised ridge | 76 / 149 | 47 / 66 | 5 / 6 | 2 / 4 |
| `fantasy` | Offset peak and asymmetric timber framing | 73 / 142 | 42 / 61 | 5 / 6 | 4 / 8 |
| `watchtower` | Three ladder rungs, an open shaft and a covered 3×3 lookout with rails | 118 | 54 | 6 | 10 |

Wood is a preference. Each builder spends ordinary local materials from its own inventory. Available planks in a second species can form a contrasting band above the walls. When supplies run short, the entry and window lintels take priority over the remaining trim. A crew can finish with different woods on different sides. The live project and saved receipt record the actual materials as placements succeed. The house designs use wooden fence openings, solid roof decks and natural or patched ground floors. The small profiles have no built-in furnishings or lights.

## Forest lodge

Use `/olympus house lodge 15 9 spruce -1` or **Projects → Forest lodge**. The three connected bays occupy 15 × 9 × 8 blocks. The front steps back on both sides to leave two verandas under the roof. The lit design uses 500 placements, counting a door once. It includes 70 upright posts, 26 window grilles, 54 stairs, 41 slabs and five torches. No extra items are granted. The foreman can craft lighting from stone and charcoal or use existing torches. When necessary the foreman walks back to install the helpers’ lights after the structure is ready. If no torches are available the crew can complete 495 placements. Up to twelve actual footing planks are additional.

The larger footprint allows ten additional viewpoints within a 2,400-tick survey, with overhead checks shared by candidates at the same position seen from the same vantage. Helpers can reserve a visit to the field workbench, spend two logs on a pair of wooden axes and recalculate their remaining timber budget. A finished supplier can walk back toward its side of the yard while waiting. A brief retreat during gathering or idle waiting can release the worker’s inputs and later continue from an inventory recount or a fresh walk. Death, stop and failed placements still stop work.

In the isolated accelerated trial at a target 100 TPS, a grove and eight exposed stone blocks were provided on flat ground. Players began empty. They produced charcoal and torches and finished all 500 placements after dusk in 20,100 probe ticks in the original trial. The repeat using two crafted axes per helper and a return walk finished in 17,800 probe ticks. A second test with prepared stock finished 500 placements at tick 5,600. A third test with prepared stock saw a trench in front, changed orientation and paid for three low cells. It finished 503 placements at tick 5,700. A normal generated seed 1 trial of the earlier 498-placement layout stopped after 132 placements when a helper had to retreat. A later accelerated trial encountered a zombie during timber collection and lost a builder. A safe site and survival through the night are separate requirements. See [current results](PROGRESS.md).

The much larger [Studio manors](SCHEMATICS.md) have independent export checks. There is no survival execution path for a Studio file.

## Terrain and cooperation

The crew compares visible sites, including a clear, level strip three blocks deep in front. A standard small-house survey can try five additional viewpoints within its 1,200-tick limit. Protected positions, leaf floors, blocked headroom and unsupported drops disqualify a site. A footprint can include up to 12 observed cells one block below grade. Each low cell adds a billed plank at local height −1. The foreman fills those positions before building the walls. Deeper hollows, high ground that needs excavation and hidden slopes require another site.

The three workers gather in parallel and share confirmed timber locations. The foreman installs the workbench and handles the entrance. The others craft details and take turns on the two sides so they can safely jump, place and descend. On a standard generated house, a ready foreman can gather additional materials and cover one stalled helper's wall. The watchtower needs its separate ladder sequence. It cannot use this reassignment. An interrupted job can leave a partial structure in the world. Check the reported failure and the placement receipt before starting another job.

## Dedicated-server trials

These measurements were taken on 17 December 2026 with JDK 25, Minecraft Java 26.4, Fabric Loader 0.20.1 and Carpet 26.4+v261209. The isolated servers used survival, normal difficulty, online authentication, loopback, a 2 GiB heap, view distance 6 and simulation distance 5. No model service was needed. Each recorded normal-speed run targeted 20 ticks per second. Probe ticks begin after all three agents have joined and landed. The end check runs every 100 ticks and includes the wait for a fresh project snapshot.

| Normal-speed trial | Verified placements | Probe ticks | Full phase ticks |
| --- | ---: | ---: | ---: |
| Generated seed 1, medieval 5×5 | 76 | 4,800 | 4,825 |
| Flat fixture, medieval 5×5 with a low entrance | 77 | 4,000 | 4,019 |
| Flat fixture, medieval 5×5 with an oak and birch grove | 77 | 4,000 | 4,018 |
| Flat fixture, watchtower 7×7 with a low entrance | 119 | 5,300 | 5,312 |

The generated trial used natural spawns, unmodified generation and normal mob spawning. Atlas, Hermes and Athena began empty and completed a west-facing house at `147, 70, 163` before nightfall. They placed 15 birch and 5 oak posts, 36 oak planks, 4 fence windows, 10 stairs, 5 slabs and a door. The probe checked the actual blocks, closed door and rotated workbench. All three finished with 20 health and 20 food. The site was level. A prior attempt stopped at 43 of 76 when replacing grass rotated a post sideways. Placement now requires an upward hit for structural logs. Spawn positions, drops, vegetation, threats and walkable routes can vary on repeated runs of the same seed.

The flat fixture uses seed 20261217, test-only spawn positions, planted trees, a one-block depression and disabled random mob spawning. Inventories start empty. The fixture checks each receipt against the live world, post axes, stair direction, slab halves, the closed entrance and the workers' safe return to the ground. The tower trial also required evidence of a player climbing the ladder and clear standing room in the lookout.

The first normal-speed mixed run stopped when inventory changed between crafting ticks. The foreman now returns to the work area before crafting. The helpers wait for pickups to settle. The craft check accepts ordinary items added between ticks while preserving every prior slot's contents and the original transfer plan. A replaced menu, disturbed grid, moved or reduced stack, or unexpected click result still fails.

## Accelerated checks

The other seven styles also passed from empty inventories on the flat fixture. Each run used a fresh disposable world and a 7×7 plan with one low entrance cell. A test-only change in a scratch copy targeted 125 ticks per second. The checked-in tests run at normal speed. These results establish construction and placement behavior under the fixture conditions. They do not measure normal-speed performance or success rates in generated terrain.

| 7×7 design | Verified placements | Vertical logs | Inward stairs | Bottom slabs | Probe ticks |
| --- | ---: | ---: | ---: | ---: | ---: |
| Nordic | 150 | 20 | 28 | 7 | 6,100 |
| Rustic | 122 | 12 | 20 | 5 | 4,900 |
| Japanese | 131 | 20 | 12 | 13 | 5,400 |
| Modern | 97 | 16 | 0 | 0 | 4,000 |
| Greek | 140 | 22 | 8 | 27 | 5,300 |
| Gothic | 150 | 24 | 28 | 7 | 6,500 |
| Fantasy | 143 | 20 | 28 | 7 | 6,000 |

An additional isolated trial put a two-block obstacle in the work aisle after the survey and added two more low cells by the door. All three workers approached the table from the next aisle. The foreman filled the trench and the team finished 79 placements. A separate trial with a stranded helper finished all 77 placements after the foreman took over the missing wall. Both targeted 100 ticks per second.

## Run the checks

Follow the [testing prerequisites](TESTING.md). Use fresh disposable worlds, never a player's save. From the repository root run the applicable command with the wrapper for your platform.

```sh
./gradlew :server:smokeWilderness -PwildernessSeed=1 -PwildernessHouse=true
./gradlew :server:smokeArchitecture
./gradlew :server:smokeArchitecture -PwoodTrim=true
./gradlew :server:smokeArchitecture -PblockedYard=true
./gradlew :server:smokeArchitecture -Pwatchtower=true
./gradlew :server:smokeArchitecture -PhouseStyle=japanese
./gradlew :server:smokeLodge
./gradlew :server:smokeLodge -PlodgeGather=true -PlodgeStone=true
./gradlew :server:smokeLodge -PlodgeTerrain=true
./gradlew :server:smokeWilderness -PwildernessSeed=1 -PwildernessLodge=true
```

For the houseStyle command, choose a small-house style in the table. The default medieval fixture is 5×5. Other profiles are 7×7. The trim trial adds birch trees to the medieval fixture and checks that five contiguous birch trim cells sit above oak wall panels on the left side. Look for `WILDERNESS` or `HOUSE`, then `SMOKE PASSED` and a successful Gradle exit. The generated trial also writes `wilderness-completed.json` in its temporary server directory.

## Adding a balcony

`/olympus works Apollo balcony 100 70 200 east 5` starts at the rear corner at standing height. Substitute a visible, permitted site. The deck extends five or seven blocks along the chosen cardinal direction and three blocks to the right. Keep two more level work lanes clear on that side. The builder needs four blocks of open height across the full site and finishes on the deck after climbing the front ladder.

| Width | Logs | Planks | Wooden fences | Ladders | Temporary dirt |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 5 | 5 | 15 | 11 | 2 | 1 |
| 7 | 5 | 21 | 15 | 2 | 1 |

The builder verifies the deck block above its own temporary support before mining the dirt and collecting it. A stop or ambiguous replacement can leave the support in place. The `./gradlew :server:smokeWorks` fixture checks rejection of existing dirt, replacement with identical dirt between ticks, recovery of a newly placed support and a physical climb onto the railed deck.

The normal-speed, supplied nine-module trial passed in 1,150 phase ticks. Apollo completed 34 placements on the five-wide eastbound job, recovered the temporary dirt and climbed the ladder at full health. A separate westbound seven-wide trial passed all 44 placements with the scratch fixture targeting 100 ticks per second.
