# Survival milestones

A miner can now follow an exposed vein or a dry, observed cave passage before cutting new stairs. The miner checks the previous treads, pick durability, spare sticks and the wood needed for a replacement before extending the route. A paid return trip takes precedence when the reserve is low. Return costs are estimates and the restock flag lasts for the current session. `@Poseidon can you craft an iron pickaxe` requests one new pick. An existing pick alone cannot complete the job.

An authorized player can ask for one local job at a time in Minecraft chat. An operator can select a specific agent with `/olympus work Hades netherite`, substituting another agent and one of the IDs below. Agents use their own packs, visible terrain, ordinary menus, travel and mining. Keep space in the pack. A missing prerequisite ends the job with a reason. Materials and placements that already went through remain in the world.

| Request | Job | What to prepare and expect |
| --- | --- | --- |
| Enter the Nether | `nether` | Start in the Overworld near a lit, accessible Nether portal. Leave a clear entrance, an exposed obsidian sill and a dry landing at the far end. |
| Return through the portal | `overworld` | Start in the Nether. The worker waits out the ordinary portal cooldown and looks for a visible portal. |
| Get a netherite ingot | `netherite` | Four scraps or four ancient debris and four gold ingots. A worker in the Nether at Y 8–23 with a diamond or netherite pick can open a level branch up to 24 blocks long, mine exposed debris and walk back. Bring food, fuel, a table and a furnace. Gold nuggets can be packed into ingots. Raw gold can be smelted. |
| Trade with a piglin | `barter` | Equip gold armor and bring an ingot. A nearby neutral adult piglin with a free hand receives one ingot. The worker waits for that piglin's throw and checks for the same stack in its pack. A lost return never triggers a second payment. |
| Get a Mending villager | `mending` | Start near adult villagers. Bring a book and enough emeralds to buy one Mending book. The worker checks visible librarians through their menus. During work hours it can place a lectern for an unemployed adult. For another attempt it will recover only its own empty, unchanged station, with a single visible novice and no previous trade experience. Up to 12 assignments per request. |
| Build a villager trading hall | `trading_hall` | An open, two-sided arcade has a 5 × 2 footprint, sixteen matching planks, two torches and two lecterns. A clear level site near the worker is required. At a visible crafting table, six books and 34 matching boards supply the planks, shelves, slabs and lecterns. Bring villagers nearby separately. They can reach the bays from either side. |
| Get a beacon | `beacon` | Supply a Nether star, three obsidian and five glass or suitable sand. The worker can smelt glass and use a crafting table to make a beacon item. |
| Go through an End gateway | `end_gateway` | Start in the End after the dragon fight, with at least one ender pearl and some plain blocks. The worker finds a visible gateway, builds up to a stance three blocks out, level with the opening, and throws a pearl into it. It remembers the gateway and where it landed. |
| Raid an End city for an elytra | `end_city`, or "get an elytra" | Start on an outer island with a pickaxe, a weapon, a shield in the offhand, armor and food. No live dragon may be within 160 blocks. See [The End](#the-end-gateways-ships-and-elytra). |
| Leave the End | `end_exit` | Start on the main island within sight of the exit-portal fountain. The worker walks to a rim cell, steps in, sits through the credits and respawns in the Overworld. |

A workshop needs a visible table for the larger recipes. Put the furnace within three blocks, idle, empty and cool. A worker can place a carried furnace or craft one from cobblestone if a table is available. Only ordinary ingredients are spent. Renamed items are excluded.

## Independent equipment and mining

With Civilization enabled on balanced priority, each player checks actual inventory and worn slots. A spare builder can take up toolmaking after the starter. A miner keeps digging for iron, copper and coal even after making an iron pickaxe. Workers can make copper, iron or leather armor and equip plain pieces in empty slots. They preserve material for a pickaxe, and can use further diamonds for armor, a pickaxe and a sword. A verified diamond upgrade keeps the previous plain piece in inventory. Enchanted or renamed gear is left alone. These jobs use the local server, with no model call.

The miner tries a fresh direction after a blocked tunnel and marks the exhausted corridor when retracing it. A new diamond pickup triggers a return after working through the exposed vein. [Field notes](DECISIONS/0013-field-notes.md) describe what survives a restart. The player needs a new Civilization grant. Every remembered landing still needs a fresh check.

### Measured on December 18, 2026

The Windows probes used Java 25, Java Edition 26.4, normal difficulty, disposable worlds and no external inference. For both natural runs below ten players started empty and used ordinary spawns. Reproduce with `gradlew.bat :server:smokeColony -PcolonyDeep=true -PwildernessSeed=1` or substitute the second seed. The deep probe requests 100 ticks per second. The tick counts include scenario setup.

| Seed | Result from one isolated run | Limits observed |
| --- | --- | --- |
| 1 | Phase 27 passed at 25,045 ticks. All three miners crafted iron picks. Hades equipped all four copper pieces. Hephaestus collected a diamond at Y −53. A lit starter was complete by 4,000 ticks. | The larger follow-up ran out of reachable timber. The probe stopped during the return. |
| 8675309 | Phase 27 passed at 15,036 ticks. Hephaestus made and wore copper boots and collected two diamonds. Demeter sowed three wheat plots. The starter was complete by 3,000 ticks. | The starter lacked lighting. The larger survey found no safe site. The probe did not wait for crop growth or a return. |

A stricter seed 1 run with `-PcolonyReturn=true` required the same miner to take a diamond from below Y 45 to solid footing at Y 63 or above. Hades picked up diamonds at Y −47 and Hephaestus at Y −54. The server observed Hades wearing iron leggings and an iron chestplate, Hephaestus wearing an iron helmet and copper boots, and Poseidon wearing a full copper set. The run timed out at 36,000 ticks. A furnace blocked one miner's return at Y 16 and the other stalled on a step at Y 8. A second attempt with furnace placement keeping clear of remembered turns saw Hades collect a diamond at Y −54 on tick 28,060, climb back to Y 15, then resume digging before reaching the surface. It also timed out. Enemies killed several players including Demeter during the larger house supply run.

A miner can now spend stone to replace an exposed missing tread or try one visible detour. If an interruption ends more than three blocks from the last waypoint, the miner can rejoin at an earlier step only by standing at its exact location. A generated-world round trip remains unverified. The next benchmark should measure the length of the retained trail before and after water or combat interrupts a trip.

A regular seed 8675309 run failed on the third of seven surface cuts. Grading now checks the actual crosshair hit and can approach before swinging. The isolated grading test verified a cut and a fill in a run that completed at 2,042 ticks. A regular retry on seed 8675309 completed at 6,057 ticks with a different starter site. It did not retry the original seven cuts.

The isolated `:server:smokeExpedition` on flat seed 20261217 took 1,701 ticks at a requested 75 TPS. The fixture supplied the mine, a workbench, furnace, one coal, two sticks, an iron pick and four raw iron. Hades smelted the iron and equipped boots, visited a five-step dead end once, retraced it, changed direction, mined a concealed seven-block diamond vein and returned to the entrance. The test removed a tread behind him. He replaced it with one cobbled deepslate from his own mining. He then made a diamond pickaxe, replaced the boots with diamond boots and kept the iron pair. The dedicated server verified inputs, wear, inventory, world changes and equipped slots. The two natural runs used earlier builds in the same development session. None of these individual measurements establishes a success rate.

The `:server:smokeExpedition -PsplitStair=true` variant adds a two-block setback under a low ceiling during the return. This reproduced a repeated unreachable waypoint on a mine staircase. The miner now stops an invalidated walk, moves clear of the gap and checks each one-block climb separately. In 1,761 ticks the miner used two blocks of his own cobbled deepslate for repairs, stood on the intermediate step and reached the entrance with all seven diamonds. The setback is simulated in the isolated fixture.

### Stranded miners

A miner who cannot gather timber at Y 50 or below, lacks boards and logs and has no active trail checks for uphill steps under a visible natural ceiling. Without a pick, the miner can clear stone, deepslate, tuff, andesite, diorite or granite with an empty hand on this return only. The server applies normal mining time and awards no rock. Ore, the step underfoot, building claims and yards remain off limits. Starting requires safe footing, at least 12 health and 10 food, and three free inventory slots. An escape can still fail in cliffs, water, lava, a full pack or combat.

## The End: gateways, ships and elytra

`end_city` is one job with these stages:

1. **Gather.** The worker cuts End stone standing proud of the arrival island. It cuts from where it stands when the block is within reach, and walks over loose drops. It never cuts the island floor or its own support. It stops at 40 blocks and needs at least 16.
2. **Find the ship by sight.** It looks around with a bounded number of eye rays each tick: a coarse turn, then a fine pass over what it saw. It looks from the arrival point. If nothing is in view, it builds up two blocks, at most twice, and looks again. Distant purpur that has no dragon head in view sends it to within about 24 blocks for a second look. A ship is recognized by its dragon head, or by obsidian among purpur. Nothing it could not see is read.
3. **Cross.** It moves one cell at a time with its own void-safety planner. It sneaks at every edge and bridges gaps level, sneaking and leaning out to place each block against the face it stands on. It pillars only in the goal column. Where it may cut and the goal is no higher, it cuts through a stub rather than climbing onto it. Every move needs a seen solid block underfoot. Y 0 and below is treated as lethal. Each cell it stood on and each block it placed is recorded.
4. **Breach.** It pillars to a stance beside the hold, under the deck overhang, and cuts a two-block opening into the hull next to the elytra.
5. **Fight.** It fights the hold's shulker through the opening, raising the shield between charged blows and to block bullets. When levitation lifts it, it holds over its last block, and the overhang caps the rise.
6. **Take the elytra.** It knocks the elytra and then the empty frame down and picks both up.
7. **Loot.** It opens both chests through ordinary container clicks and takes the most valuable stacks first while there is room.
8. **Return.** It walks its recorded cells back to the arrival point, climbing down its own pillars and picking those blocks up.

While one of these End jobs runs, generic fight, retreat, cover and food-search movement is off, because it does not check for the void. Meals still happen. Low health, at 8 or less, turns the worker home along its trail. An owner stop leaves the worker sneaking on its last block. The worker keeps its eyes off endermen.

The jobs are separate requests: `end_gateway` out, `end_city`, `end_gateway` back, then a walk to the fountain and `end_exit`. No job yet chains them together. An `end_gateway` throw needs the inner side of the gateway clear for at least two blocks.

### Getting to the End

What the crew can already do:

- Craft eyes of ender: blaze rods give blaze powder, and powder with a pearl gives an eye. Both recipes fit the 2×2 grid.
- Fight shulkers. The raid fights its own. Outside it, the combat engine treats a shulker as a ranged enemy instead of avoiding it.

What still needs a human or another job:

- No job hunts blazes for rods or endermen for pearls.
- No job locates a stronghold, fills or lights the portal frame, or fights the dragon. The dragon stays an avoided boss.
- An elytra comes back in the bag. Gliding is the flight skill's job. `Elytra.available` tells it whether one can be worn.

### Measured on December 19, 2026

Windows, Java 25, Minecraft Java 26.4, disposable End fixture, 75 target TPS, no model.

| Probe | Result |
| --- | --- |
| `:server:smokeEndCity` (phase 170) | Passed 3 of 3 runs with the final code. Each took 3,712 to 4,542 ticks from the work order. Hades walked about 67 blocks from the arrival point to the breach stance, across a 10-block void gap. Each run he: <ul><li>cut 40 End stone;</li><li>placed 14 to 17 blocks and recovered 4;</li><li>brought home the elytra and the frame, plus 16 to 21 chest items;</li><li>finished within 0.04 blocks of the arrival point;</li><li>took no damage and did not fall.</li></ul>He killed the hold's shulker in 2 of the 3 runs. Earlier runs that day, made while the job was being fixed, also brought the elytra home. One of them took 12.8 damage. |
| `:server:smokeEndStop` (phase 171) | Passed in 3 runs. The owner stop arrived mid-lean, with the body's centre 0.01 blocks past the edge of the last placed block, over the void. Hades stayed sneaking on that block for 200 ticks, drifting 0.05 blocks, with no damage. |
| `:server:smokeEndGateway` (phase 172) | Passed in 3 runs. The gateway trip took 119 ticks: 3 blocks placed to reach the throwing stance, then one pearl. The pearl cost 5 health, as in vanilla. The exit took 90 ticks: credits, respawn and arrival at the Overworld spawn, with the inventory intact. |

The fixtures are test-only. The probe puts Hades in the empty void about 340 blocks east of the main island, with given gear. It builds two flat End stone islands, with two raised ridges on the arrival island to quarry. It places a vanilla End ship from its own structure piece, so the frame, the chests and their loot tables, and the shulkers come from the template's markers. A vanilla city floor stands further out. The gateway probe places a vanilla gateway with an exact exit and a hand-built exit fountain.

These are controlled layouts, not a generated outer island. They do not show:

- reliability across real terrain;
- a city tower climb without a ship;
- bridging back from a ring gateway to the main island;
- an enderman fight;
- the new eye-of-ender recipes in a live game. They have unit tests only.

## Boundaries

These jobs do not create or light portals, summon bosses, fight the dragon, transport villagers, guarantee an enchantment roll or install a beacon pyramid. The mining order does not use beds, TNT or underground scans. A branch may end at an obstruction or without finding a vein. Lava and enemies are still dangerous. A portal can lead to an unsafe destination. Begin a new task after a dimension change. Only an active portal trip or End exit may continue across its own expected crossing.

## Reproduction

Use the normal [isolated test workflow](TESTING.md). On Windows run the Gradle wrapper from the repository root. The probes use Java 25, Java Edition 26.4, disposable worlds, seed 20261217 and 75 target TPS. They require no model. The smoke mod creates the fixtures and starts the ordinary work orders.

- `:server:smokeProgression` exercises a supplied workshop, one exposed debris, three carried scraps, a star, beacon ingredients, a controlled librarian offer, two stations built from planks and books, and a normal piglin barter. The Overworld piglin fixture prevents conversion. A separate booth holds an unemployed adult in place. Vanilla assigns and releases its job. The fixture fixes the first and second offers so the worker must recover the lectern once before purchasing a book.
- `:server:smokeNether` starts Hades in a test workshop at Y 15 in the Nether with a diamond pick, fuel and four gold. Four concealed debris blocks are behind a solid netherrack face. The probe checks actual excavation, return to the workshop, smelting and inventory changes.
- `:server:smokePortal` provides a linked portal pair. It checks contact on both sides, a dimension change in each direction, the original connection and safe exits.

On December 18, the Windows isolation runs finished at server ticks 1,097 for the supplied workshop and apprentice, 1,579 for the Nether mine and 269 for the portal round trip. The miner walked six blocks into the face and returned with all four debris. The apprentice sold one Mending book for eight emeralds and a book after the second assignment. Earlier attempts revealed that a lectern drop could land beyond pickup range and a villager could defer a second job for over a minute. The worker now checks the landing, steps toward the drop and waits longer for reassignment. Lava flooded an earlier unsealed portal fixture. The controlled landing is now enclosed.

These checks measure actions under controlled conditions. They do not establish a success rate in a generated Nether or a complete run from an empty inventory.
