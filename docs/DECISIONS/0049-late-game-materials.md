# 0049 · Late-game materials in building quantities

December 24, 2026 · Implemented locally

The crew could fetch four quartz for one block. A façade needs hundreds, and the same trip knew no gold, glowstone or fungus wood. A worker who came home empty was sent out again a minute later.

## Decision

**One trip for the whole bill.** `NetherErrand` asks what the rest of the building still needs from the Nether, less what the packs hold in any form. `HaulPlan` splits that between as many travellers as the work fills, at most half of the crew, 12,000 ticks and the free slots of a pack each. Everybody takes the same part of every material, so one lost traveller does not lose all of one. What somebody on the way was sent for is not ordered twice. As long as nobody knows of a portal, only one goes, and looks round the horizon for one before building another.

**Gathering in a widening circle, by eye.** `NetherHarvest` looks around, remembers every wanted face an eye ray has met and empties one patch before the next. It walks over open ground, cuts a short passage through plain rock toward something it has seen, and digs a gallery on the chance of a vein only for a larger load. After three walks without a vein, or three faces it could not get at, mining is the better way: level galleries of forty steps, each leading away from what is known, left as soon as a vein shows beside them. It carries home whatever it found, also when that is less than was asked for.

**Its own guard.** The ordinary reflexes do not mind lava, so they keep out. `NetherGuard` answers a monster that is close, takes aim or has a shot on its way, all the way out and back, and the work goes on afterwards from wherever the traveller stands.

**Notes about the far side.** `NetherNotes`, stored with the portals, keeps up to 128 places where something was left standing and which searches came home empty. The next traveller walks to those places first. A material that was not to be found rests for 6,000 ticks, doubled each time up to 48,000.

**Home by the way it came.** `NetherReturn` goes back over the cells the traveller stood on. When that way is gone it cuts through rock and lays stones over gaps toward the portal. A traveller who is still in the Nether after a restart, or whose building was cancelled, gets the same way home as a job of its own.

**Silk Touch from a real table.** A worker with level 24, five lapis lazuli and an iron shovel, in sight of an enchanting table, reads the three offers in the menu. If none names Silk Touch, it enchants a wooden shovel at the cheapest one, which makes the table deal again. At most 24 looks, one level each. The tool is an ability of the crew: `MaterialGates` opens podzol, mycelium, ice and the mushroom blocks that somebody has seen, and only the worker who carries the tool is sent.

**End stone by the way.** Nobody is sent to the End for a building. A resident who stands idle on the main island, with the dragon dead and no player in the End for a minute, goes home by itself, as it already did from the Nether. With a good pickaxe and room in the pack it first digs up to 128 End stone from an open trench. That counts as stock, so Astra may use End stone and what is made of it up to that amount. An order to leave the End is obeyed at once and digs nothing.

## Somebody may live over there

A wall of blackstone with glowstone in it looks like a find. `Handiwork` keeps what a traveller has seen of other people's work, and four rules hold for every block a gatherer cuts, in passages as well:

- Nothing is cut within 12 blocks of a made thing. Made is every block that is not known to be in the Nether by nature: doors, beds, chests, torches, rails, signs, glass, planks and any block this list has never heard of. The list was checked against 832 generated chunks and against the templates of bastions and Nether fossils in the game itself. Fortress blocks are on it from knowledge of the game. The stone bricks of broken portals are not, because the game swaps them for blackstone over there. Should one stay, only that corner is left alone.
- Nothing is cut that hangs together with a made thing through blackstone, basalt, glowstone, stems and the like, however long the wall is. Known cells may be two blocks apart, because the rays of a look are.
- A lamp of glowstone or shroomlight with rock or brick beside it at the same height counts as made. It was set into a wall.
- Nothing is cut before a look all round from that place has ended. It takes 25 ticks and goes on while the hands work.

Fortresses, bastions and broken portals stand there by nature, so their blocks start nothing. A chest or a rail in one does, and then that corner is left alone. Obsidian starts nothing either, or no portal would have a mine beside it. When 2,048 made things or 4,096 cells of buildings are known, everything stays as it is.

On the way home the distance is 3 blocks instead of 12, because the portal is often beside the house and nobody may be stranded. The house itself stays whole.

Clearing the exit of a blocked portal follows the same rule with 3 blocks. In the Overworld, where this list would be wrong, it asks the records of the settlement instead. The End stone trip looks 40 blocks far once before a trench and keeps 12 blocks away. The bars around the crystals and the torches over the way out are the End's own.

In a scene with a hut of 121 blocks beside the portal, 116 stood at the end. The traveller took a lamp and four stones from the front before the door, which stands back in that wall, came into view. The rule about lamps was added for that and has only a unit test.

Because of that hut nobody is sent for blocks a wall may be made of: blackstone, basalt, glowstone, shroomlight, magma, netherrack, soul sand and soil, crimson and warped stems and all kinds of wart. Trips fetch quartz, gold nuggets and wild fungi. The others are not offered as obtainable, a design that needs them reports them as supplied, and the reason reads "residents do not fetch it from the Nether yet". What lies in a chest of the crew can still be built with. This also closes nether bricks, redstone lamps and polished blackstone. The server property `olympus.netherBuildingBlocks=true` turns the trips on again, read by `HaulPlan.fetched`. Quartz trips still dig passages through plain rock, blackstone and basalt too, under the four rules above.

What the check does not see: a house of nothing but wild blocks without a lamp in its walls, and a door that no ray has met yet. There the first blocks may go. What was seen is forgotten at the end of a trip.

## What is proven and what is open

Small loads are proven, big orders are open. Measured in the scene `LateGameProbe`: flat Overworld, generated and untouched Nether and End of seed 20261217, monsters on, travellers with two iron pickaxes, iron armor and a golden helmet beside a lit portal. One run each.

| Load asked for | Came home | Ticks | Remark |
|---|---|---|---|
| 64 quartz, the trip before this decision | 0 | – | at two places |
| 256 netherrack, 64 blackstone | 258 netherrack, 0 blackstone | 1,672 | |
| 256 quartz | 39 quartz | 3,547 | Ended early: only the more worn pickaxe was counted |
| 256 quartz, two other portals | 0 | – | A raised shield counted as a wound, and no way led off an island in a lava lake |
| 128 quartz, four portals, a later run | 27, 8, 0, 0 | 6,468 and 5,204 | Two came home with worn out pickaxes. Two died in lava, see below |
| 24 glowstone dust, 24 blackstone, staged cavern | 30 and 25 | 1,413 | |
| Order for 40 quartz blocks, six hands, 30,000 ticks | 16 blocks placed, order still open | 30,000 | four trips brought 44, 15, 9 and 0 quartz, a fifth was still out |
| End stone from the main island | 108 | 4,377 | |
| Shovel with Silk Touch, 15 bookshelves, level 40 | after 4 looks | – | four earlier visits with level 32 and 13 looks each, one of them with 10 bookshelves, found none |
| With that shovel: 12 mycelium, 4 mushroom blocks, 2 stems | all of them | about 900 | from patches staged near by |

The seven loads of quartz that came home in three runs make 160 pieces in 53,306 ticks, 333 for each, from 91 to 1,428. Trips that brought nothing are not in that. Plans count with 330, and the hint for the owner says what a stack of blocks costs in work. The rock around a vein took between 6 and 57 uses of a pickaxe for each quartz, and trips plan for 15.

Both deaths were falls into a lava lake. One traveller was on a passage laid along the lake to get off an island. That way is gone, and no passage is laid over lava any more. The other had lost its way back, stood 11,000 ticks on a ledge above the lake and fell. Somebody cut off by lava still finds no way home alone. Neither change has been seen in a scene yet.

No building order for quartz blocks has been finished in a scene yet. Not measured either: gold, glowstone, crimson and warped stems, basalt and soul sand in building quantities, a restart on the way, and whether an order goes on after a death.

## What stays closed, with its reason

| Material | Reason shown |
|---|---|
| Red nether bricks, anything of nether wart or blaze rods | needs a Nether fortress |
| Purpur, End rods, shulker boxes | needs a trip to the End, needs shulker shells from an End city |
| Prismarine, sea lanterns, sponge | nobody can clear an ocean monument yet |

A monument needs water breathing, a way past the elder guardians' fatigue and a fight under water. None of that exists, so prismarine stays discovered and is never put on a bill.
