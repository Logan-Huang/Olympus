# Survival milestones

A miner can now follow an exposed vein or a dry, observed cave passage before cutting new stairs. The miner checks the previous treads, pick durability, spare sticks and the wood needed for a replacement before extending the route. A paid return trip takes precedence when the reserve is low. Return costs are estimates and the restock flag lasts for the current session. `@Poseidon can you craft an iron pickaxe` requests one new pick. An existing pick alone cannot complete the job.

An authorized player can ask for one local job at a time in Minecraft chat. An operator can select a specific agent with `/olympus work Hades netherite`, substituting another agent and one of the IDs below. Agents use their own packs, visible terrain, ordinary menus, travel and mining. Keep space in the pack. A missing prerequisite ends the job with a reason. Materials and placements that already went through remain in the world.

| Request | Job | What to prepare and expect |
| --- | --- | --- |
| Enter the Nether | `nether` | Start in the Overworld. A lit portal in view is used first, then one the crew remembers within 400 blocks, else the agent builds one as below. Leave a clear entrance and a dry landing at the far end. |
| Return through the portal | `overworld` | Start in the Nether. The worker waits out the ordinary portal cooldown and looks for a visible portal. |
| Build a Nether portal | `nether_portal`, or "build a nether portal", "make a portal" | Start in the Overworld. The agent makes the pickaxe, bucket and iron it lacks, searches on foot for water, gravel and lava, and builds where you asked. Carrying ten obsidian and a flint and steel skips all of that. "Add a nether portal to the house" builds beside a finished house. See [The Nether](#the-nether-portals-and-blaze-rods). |
| Fetch blaze rods | `blaze_rods`, or "get blaze rods", "get 3 blaze rods" | Start beside a lit portal in the Overworld, or anywhere in the Nether. Bring a sword or a bow with arrows, a shield, armor, food and a gold piece to wear. Ask for 1 to 64 rods. The default is 7. An operator can add the count: `/olympus work Hades blaze_rods 3`. See [The Nether](#the-nether-portals-and-blaze-rods). |
| Get a netherite ingot | `netherite` | Four scraps or four ancient debris and four gold ingots. A worker in the Nether at Y 8–23 with a diamond or netherite pick can open a level branch up to 24 blocks long, mine exposed debris and walk back. Bring food, fuel, a table and a furnace. Gold nuggets can be packed into ingots. Raw gold can be smelted. |
| Trade with a piglin | `barter` | Equip gold armor and bring an ingot. A nearby neutral adult piglin with a free hand receives one ingot. The worker waits for that piglin's throw and checks for the same stack in its pack. A lost return never triggers a second payment. |
| Get a Mending villager | `mending` | Start near adult villagers. Bring a book and enough emeralds to buy one Mending book. The worker checks visible librarians through their menus. During work hours it can place a lectern for an unemployed adult. For another attempt it will recover only its own empty, unchanged station, with a single visible novice and no previous trade experience. Up to 12 assignments per request. |
| Build a villager trading hall | `trading_hall` | An open, two-sided arcade has a 5 × 2 footprint, sixteen matching planks, two torches and two lecterns. A clear level site near the worker is required. At a visible crafting table, six books and 34 matching boards supply the planks, shelves, slabs and lecterns. Bring villagers nearby separately. They can reach the bays from either side. |
| Get a beacon | `beacon` | Supply a Nether star, three obsidian and five glass or suitable sand. The worker can smelt glass and use a crafting table to make a beacon item. |
| Go through an End gateway | `end_gateway` | Start in the End after the dragon fight, with at least one ender pearl and some plain blocks. The worker finds a visible gateway, builds up to a stance three blocks out, level with the opening, and throws a pearl into it. It remembers the gateway and where it landed. |
| Raid an End city for an elytra | `end_city`, or "get an elytra" | Start on an outer island with a pickaxe, a weapon, a shield in the offhand, armor and food. No live dragon may be within 160 blocks. See [The End](#the-end-gateways-ships-and-elytra). |
| Leave the End | `end_exit` | Start on the main island within sight of the exit-portal fountain. The worker walks to a rim cell, steps in, sits through the credits and respawns in the Overworld. |
| Get 12 ender pearls, hunt endermen | `ender_pearls`, optionally with a count (`/olympus work Hades ender_pearls 4`) | Combat must be on. Bring a sword or axe, at least 14 health, food and 11 cobblestone or dirt. On open, level ground the worker roofs a 3 × 3 stance two blocks above its feet, which an enderman cannot get under. It waits for dark, meets a distant enderman's eyes until it is angry, looks away and strikes its body from cover. It collects only pearls that its own kills drop. It gives up after a few nights. Default 12. See [Getting to the End](#getting-to-the-end). |
| Craft eyes of ender | `eyes_of_ender`, optionally with a count | Carry the pearls and the blaze rods or powder. The worker grinds only the rods it needs and crafts in the 2 × 2 grid. A shortfall is named before anything is spent. Default 12. |
| Find the stronghold, find the End portal | `stronghold` | Start on the Overworld surface with eyes of ender, a pickaxe, blocks to seal fluids, food and armor. See [Getting to the End](#getting-to-the-end). |
| Light the End portal | `end_portal` | Stand in the stronghold, ideally after `stronghold`. Carry enough eyes for the empty frames. The worker counts the frames that already hold eyes and refuses, without spending any, when its eyes are too few. |
| Go to the End | `enter_end` | As `end_portal`, plus three cobblestone, cobbled deepslate or dirt to climb to frame height from the room floor. The worker then walks over a frame into the lit portal. Arrival is the end of the job. The dragon is alive and is not fought. |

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

### Staircases, lava and diamonds (December 19)

A player with a pick digs a three-block-per-step staircase down through turf and soil to rock, never a shaft. It avoids the yard, the settlement margin, protected ground and visible water. Reports of rock or caves are visited only when nearby. Underground, a stair that opens onto a cave floor 2–3 blocks lower follows it down. With visible lava within two blocks, the miner stops cutting, abandons the heading and walks back along its own tunnel until it is at least 5 blocks from the lava (8 in the Nether). Cave steps never land beside visible lava. A player caught in lava heads straight back to the last dry tile it stood on. Copper is left in the wall, and copper armor is not smelted, until the iron pick exists, and never during a mine trip. Once its timber is stocked, a non-miner with nothing else to do continues the miners' plan. `diamonds` is a counted job (1–64, default 3) for any crew member: tools in order, stairs to Y −53, a strip mine, then the climb home. “Mine diamonds” starts it for the crew. “Get me diamonds” and “find diamonds” are hand-overs that use it when nobody carries any. It has reached Y −40 but no diamond yet. Deep cave gaps, dungeons and sculk stop it.

## The Nether: portals and blaze rods

`nether_portal` builds and lights a standard portal in the Overworld:

1. **Look.** The worker sweeps a bounded number of eye rays each tick for obsidian, still lava, gravel and open ground. It uses only blocks it saw.
2. **Cast obsidian.** Without ten obsidian, it picks the rim of a seen lava pool where poured water covers the most seen sources. It stands on a one-block scaffold that is never beside lava, pours, waits for the water to run, scoops it back and climbs down. Lava sources the water reached turn to obsidian. Rock lying over a pool is cut away first.
3. **Mine.** It mines seen obsidian with a diamond pick, never next to a lit portal, and refuses a cell whose opening would let seen lava run in. Where more lava lies under the obsidian, a drop would burn, so it opens one block, cools the lava under it, stands in the hole and takes the blocks around it from the side.
4. **Make flint and steel.** It digs seen gravel, setting it down again until flint drops, and crafts flint and steel in the inventory grid.
5. **Build.** It checks a level 4 × 5 site in view, sets the bottom row into the ground so the portal is flush with the floor, raises a two-block scaffold behind the frame, and places both columns, two filler top corners and the lintel. Every block goes on a seen face.
6. **Light.** It strikes flint and steel inside the frame, checks that the portal is lit and takes the scaffold down.

`blaze_rods` fetches rods from a fortress:

1. **Gear up.** It equips its best armor, puts on one gold piece if it carries any and moves a shield to the offhand.
2. **Cross.** It walks into a lit portal it can see. It records the Nether arrival point and every cell it stands on after that.
3. **Find the fortress by sight.** It sweeps rays up to 64 blocks for nether brick, fences, stairs and spawners, and counts a blaze in sight as a sign of one. With nothing in view, it walks to the open bearing with the longest seen floor and looks again, up to 14 legs and 140 blocks from the arrival point.
4. **Stand off.** It picks a seen floor cell about 12 blocks from the spawner, inside the range that wakes it. It prefers nether brick, where a missed fireball's fire burns out.
5. **Fight.** It raises the shield toward a fireball that will pass through its body, and through the volley of a glowing blaze within 6.5 blocks. Between volleys it draws the bow and leads its target, or strikes with a charged sword in reach. Wither skeletons are shot first. Ghasts are blocked while they charge. Neutral piglins and endermen are never attacked, and no shot is loosed through one.
6. **Collect.** Between fights it walks to seen rods within 26 blocks. Arrows knock blazes back, so a rod against a fence is taken from the nearest seen floor beside it.
7. **Return.** With the rods, at health 8 or less, with the shield worn to a quarter, or after 20 minutes, it walks its recorded trail back to the arrival point. On the way it only raises the shield. It does not stop to shoot or strike, and it keeps walking between blocks. It then steps back through the portal, even when hurt or burning.

Every step of both jobs keeps one cell between the body and seen lava, including a seen drop onto lava past the edge of unseen floor. While `blaze_rods` runs in the Nether, generic fight, retreat, cover and food-search movement is off, as in the End. Meals still happen. During that job, burning with no fire block touching the body does not send the worker running, because stepping aside cannot put it out. A fire block touching the body, or water or lava, still takes over at once.

### Measured on December 19, 2026

Windows, Java 25, Minecraft Java 26.4, disposable flat world, seed 20261217, 75 target TPS, no model.

| Probe | Result |
| --- | --- |
| `:server:smokeNetherPortal` (phase 180) | Passed 4 of 4 runs after the last portal fix, the last with the final code. Each took 2,690 to 2,714 ticks from the work order. Each run Atlas: <ul><li>poured once from a one-block scaffold over 16 seen lava sources, all of which turned to obsidian, and scooped the water back;</li><li>mined 10 obsidian;</li><li>got flint on the fifth gravel dig and crafted flint and steel;</li><li>built the frame on the first site it checked, lit it and took the scaffold down;</li><li>left exactly 6 portal blocks and took no damage.</li></ul>Five earlier runs that day failed while the job was being fixed. Aim points beyond reach, a gravel list cleared after a pit, a hole floor hidden by its rim and a jump started with walking momentum each stopped a run with a reason. None hurt the worker. | |
| `:server:smokeBlazeRods` (phase 181) | Passed 3 of 3 runs with the final code. Each took 4,310 to 5,953 ticks from the work order, 4,197 to 5,840 of them in the Nether. Each run Atlas: <ul><li>saw fortress brick on the first look from the arrival point, about 30 blocks away;</li><li>walked around the lava lake to a standoff about 12 blocks from the spawner;</li><li>killed 19 to 21 of the 19 to 22 blazes the spawner made, with 58 to 65 arrows and at most one sword strike;</li><li>picked up every rod that dropped, 7 per run, and walked his trail back through the portal;</li><li>finished alive in the Overworld, beside the portal.</li></ul>Damage taken was 0, 13 and 15.5. The lowest health was 9.8. The shield ended at 41 to 73 percent. Earlier runs that day, with earlier code, ended in three deaths: once burning against the fence in a fire block, once fireballed while it had no shield to raise and once burning by the portal while waiting to heal. Two runs came home alive without enough rods. In the instrumented one, 9 rods had dropped against the far fence, beyond the 16-block pickup search used then. Two more passed. | |

The fixtures are test-only. The portal probe gives Atlas a diamond pickaxe, a water bucket, an iron ingot, 16 cobblestone and bread. It builds a 6 × 3 lava pool flush with the flat ground and twelve gravel blocks nearby. The blaze probe builds a sealed netherrack hall at Y 14–27 in the Nether, with a nether-brick floor and fence rail, two brick pillars, a vanilla blaze spawner, a 6 × 9 lava lake across the straight line from the portal, and a lava fall in a far corner. It builds a lit portal pair and places Atlas beside the Overworld side. Atlas has iron armor, a diamond sword, a bow, 128 arrows, a shield, a golden helmet and cooked beef. Real blaze AI spawns from the vanilla spawner and fights.

These are controlled layouts. They do not show:

- reliability in a generated Nether or a real fortress, with bridges, open drops, lava lakes below, magma cubes or ghasts over open lava;
- a fortress found from beyond 64 blocks, or a search that walks more than a few legs;
- wither skeletons, which are only prioritized in code;
- a portal built on uneven ground, or from obsidian found rather than cast;
- the chat phrases on a live server. Unit tests cover them.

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

What the crew can do:

- **Hunt endermen** (`ender_pearls`). The stance roof is a post on the east side and nine blocks at head height plus one. The worker places each block from the cell below it, against a face it can see. It uses a seen natural ceiling instead when all nine cells above are solid. While the hunt runs, generic combat, melee defense and danger retreat leave endermen to the hunt, because their guard looks at a target's eyes. The hunt provokes only from 7 blocks or more and averts its eyes when one comes closer. Vanilla teleports a stared-at enderman within four blocks. Beside the roof an enderman's head is above the roof's underside, so the worker watches and strikes the middle or lower body it can see, never the head.
- **Craft eyes of ender** (`eyes_of_ender`). Blaze rods give blaze powder, and powder with a pearl gives an eye. Both recipes fit the 2×2 grid.
- **Find the stronghold** (`stronghold`). The worker throws an eye with the ordinary use-item action and follows the visible eye entity. It reads the bearing from the eye's horizontal run and whether the eye rose or sank. It picks up an eye that drops, including one that fell out of sight and comes into view later on the way; about one in five shatters, as in vanilla. Throwing starts a use with no end in vanilla, so the worker lets go of the use key after each throw. It walks along the bearing in walks of up to 48 blocks and throws again after 180 blocks, or 8 blocks short of an estimate. Two readable throws more than 64 blocks apart are intersected to estimate the distance. Progress counts only distance gained along the bearing. After a few walks without gain it cuts a straight stair up a bank in its way, up to 24 blocks high, and after nine it throws again from where it stands; two fruitless rethrows end the search. An eye that flew out of sight is followed ten blocks the way it went before the next throw. When an eye sinks within about 12 blocks, or sinks into the ground out of sight, the worker walks there and cuts a spiral stair down. Each tread has a seen floor and a headroom of three, drops are at most three blocks onto seen ground, fluids beside an opened cell are sealed with a carried block, and the stair turns away from any fluid. It cuts from the middle of each tread. Where the tread hides the bottom of an opening it sneaks to the edge and looks straight down. When every side opens onto water or too deep a drop it walks down into a cave toward the lowest floor it sees, or steps back up three treads and drifts ten blocks sideways through rock before digging down again. It stops at the first seen stronghold masonry: stone bricks, their mossy, cracked and infested forms, iron bars, a portal frame or a spawner. It cuts through into the corridor below. Inside, it explores by sight. It walks to the nearest seen floor it has not yet walked near, opens closed wooden doors and presses the buttons of iron doors, until it sees the portal frames. The route is kept as a trail. The server's own structure lookup is never used. Only what the worker's eye rays touched is read.
- **Light the portal** (`end_portal`). The worker reads all twelve frames by sight and counts the eyes they already hold. It breaks the silverfish spawner when it can stand within reach. It plans a few stances outside the opening that together reach every empty frame, walks to each and places one eye per tick with an ordinary click. A stance from which a planned frame turns out to be hidden is refused and the plan is redone. A frame that stays hidden from three floor stances is filled from frame height: the worker pillars up to three carried plain blocks just outside that side of the ring. When only some frames are in view and walks toward them run out, it looks over the ring from up to four other sides. An exploration cut short by a fight does not count against its budget. It counts the portal as lit when it sees every frame holding an eye and at least one portal block. Vanilla fills all nine at once, and from the room floor only part of the opening shows.
- **Go to the End** (`enter_end`). After lighting, the worker goes to a seen floor just outside one side of the ring, preferring the middle of a side and the least climb. From the room floor it pillars up to three carried plain blocks to frame height, jumping and placing each under its feet on a seen top face. It then faces the opening and walks over the frame into the portal. Arrival in the End is the job's expected dimension change.
- Build and light a Nether portal (`nether_portal`) and fetch blaze rods from a fortress it finds by sight (`blaze_rods`). See [The Nether](#the-nether-portals-and-blaze-rods).
- **Fight shulkers.** The raid fights its own. Outside it, the combat engine treats a shulker as a ranged enemy instead of avoiding it.

What still needs a human or another job:

- Blaze rods come from the Nether job, not from these.
- The stair down has not yet reached a stronghold on a generated world. On the tested seed an aquifer lies between the surface and the stronghold. Cutting into it lets water into the stair, the survival reflex swims for air, and the job ends when the worker finds no footing within 800 ticks.
- Inside a generated stronghold, the walk from the first masonry to the portal room has not been measured. The fixture rooms below start in a corridor of a placed portal room.
- No job fights the dragon. The dragon stays an avoided boss, and `enter_end` ends on arrival.
- The pearl hunt has no piglin-barter fallback.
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

### Getting to the End: measured on December 19, 2026

Windows, Java 25, Minecraft Java 26.4, normal difficulty, disposable worlds, no model. Each probe gives Hades fixed gear in test code. Mob AI, eye flight, frame placement and the portal are vanilla.

| Probe | Result |
| --- | --- |
| `:server:smokeEnderPearls` (phase 190) | Passed 3 of 3 runs on the final hunt code. A flat field at midnight, one enderman at a time spawned 16 to 20 blocks away, goal 2 pearls. The hunt took 1,213, 1,564 and 8,320 ticks: 3 kills, 21 or 22 strikes and 3 provokes per run, 4 or 5 endermen spawned. Health never fell below 20. The roof used 11 blocks. |
| `:server:smokeStronghold` (phase 191) | Passed 3 of 3 runs, seed 20261217, a dry start about 180 blocks from the stronghold. The first bearing was 0.20° off each time. The dig site was 3.9, 8.4 and 3.9 blocks from the stronghold's start piece. Hades walked 1,030 to 1,584 blocks, including detours and lakes, and threw 2 to 5 eyes. 1 or 2 shattered or were lost, and up to 3 were picked up again. Health stayed at 20. The runs ended at 13,684 to 18,887 ticks. These passes do not include the stair down. In the two runs that counted treads, it cut 36 and 40 and stopped at Y 34 or 35, where an aquifer flooded it. The earlier check required masonry. Under it, 13 runs failed while the travel, bank climbing and stair were being fixed. |
| `:server:smokeEndPortal` (phase 192) | Passed 3 of 3 runs on the final code, and 5 of 6 in all. A vanilla portal room placed by test code holds 3 preset eyes and its spawner. With 5 eyes the job refused in 767 to 888 ticks without spending any ("need 4 more eyes"). Given 5 more, it lit all 9 portal blocks in 193 to 314 ticks with 1 eye left, and broke the spawner on the way. Health stayed at 20. The failure came before the last fix. Fights with silverfish used up the walks toward the ring and it saw only 9 of 12 frames. |
| `:server:smokeEnterEnd` (phase 193) | Passed 3 of 3 runs on the final code, and 5 of 6 in all. The same room, 9 eyes and 32 cobblestone. It lit the portal, pillared 3 blocks to frame height, walked in and arrived in the End at 100, 49, 0, 1,154 to 1,406 ticks from the order. The lowest health was 19.58. The failure came before the last fix: one frame stayed hidden from every floor stance. |

What is not yet measured:

- a stair that reaches a generated stronghold's masonry;
- exploring a generated stronghold to its portal room;
- a hunt in a generated world or across nights;
- crafting eyes in a live game (unit tests only);
- more than one worker on these jobs at once.

## Boundaries

Only `nether_portal` and the jobs that need a portal (`nether`, `blaze_rods`, `enter_end`) create and light one, and only in the Overworld; `end_portal` only fills the frames of a portal room that already exists. The jobs do not summon bosses, fight the dragon, transport villagers, guarantee an enchantment roll or install a beacon pyramid. The mining order does not use beds, TNT or underground scans. A branch may end at an obstruction or without finding a vein. Lava and enemies are still dangerous. A portal can lead to an unsafe destination. Begin a new task after a dimension change. Only a job whose own portal contact moved the agent continues across the crossing: portal trips, an End exit, following a player, `blaze_rods` and `enter_end`.

## Reproduction

Use the normal [isolated test workflow](TESTING.md). On Windows run the Gradle wrapper from the repository root. The probes use Java 25, Java Edition 26.4, disposable worlds, seed 20261217 and 75 target TPS. They require no model. The smoke mod creates the fixtures and starts the ordinary work orders.

- `:server:smokeProgression` exercises a supplied workshop, one exposed debris, three carried scraps, a star, beacon ingredients, a controlled librarian offer, two stations built from planks and books, and a normal piglin barter. The Overworld piglin fixture prevents conversion. A separate booth holds an unemployed adult in place. Vanilla assigns and releases its job. The fixture fixes the first and second offers so the worker must recover the lectern once before purchasing a book.
- `:server:smokeNether` starts Hades in a test workshop at Y 15 in the Nether with a diamond pick, fuel and four gold. Four concealed debris blocks are behind a solid netherrack face. The probe checks actual excavation, return to the workshop, smelting and inventory changes.
- `:server:smokePortal` provides a linked portal pair. It checks contact on both sides, a dimension change in each direction, the original connection and safe exits.
- `:server:smokeNetherPortal` checks that Atlas casts and mines obsidian, makes flint and steel and lights a portal with exactly six portal blocks, with no death.
- `:server:smokeBlazeRods` checks that Atlas crosses, finds the spawner, fights real blazes and comes back through the portal to within 8 blocks of the start with at least the requested rods, with no death. Add `-PblazeRods=3` to ask for another count.

On December 18, the Windows isolation runs finished at server ticks 1,097 for the supplied workshop and apprentice, 1,579 for the Nether mine and 269 for the portal round trip. The miner walked six blocks into the face and returned with all four debris. The apprentice sold one Mending book for eight emeralds and a book after the second assignment. Earlier attempts revealed that a lectern drop could land beyond pickup range and a villager could defer a second job for over a minute. The worker now checks the landing, steps toward the drop and waits longer for reassignment. Lava flooded an earlier unsealed portal fixture. The controlled landing is now enclosed.

These checks measure actions under controlled conditions. They do not establish a success rate in a generated Nether or a complete run from an empty inventory.
