# Engineering orders

The [player request system](PLAY.md) can commission one of three survival builds. A single worker checks its own ordinary inventory, surveys its current location, chooses a clear orientation, crafts missing parts, walks to each work position and places the components. These modules do not source rare ingredients or generate custom circuits from free text.

| Example request | Components carried by one worker | Result |
| --- | --- | --- |
| Build a redstone machine | 3 hoppers, 1 furnace, 1 barrel, 1 comparator, 1 repeater, 1 redstone lamp | An automatic smelter with an output indicator |
| Build a mob farm | 12 cobblestone, 4 oak fences, 1 oak trapdoor, 1 turtle egg, 1 barrel, 1 hopper, 1 soul campfire | A raised trap for egg-seeking undead such as husks |
| Make an automatic gold farm | 12 cobblestone, 5 oak fences, 1 oak trapdoor, 1 turtle egg, 1 barrel, 1 hopper, 1 soul sand, 1 wither rose | An egg lure and a passive collection chamber suitable for fire-immune zombified piglins |

## Crafting from ingredients

The builder can make components at a visible, unclaimed workbench within three blocks. It checks the whole recipe chain and inventory space before spending anything. Each craft uses the table menu and checks its actual result. The list below assumes the worker starts with no prefabricated parts and has room for intermediate items. Extra sticks, slabs, planks, fences and trapdoors stay in inventory.

| Build | One complete set of ingredients |
| --- | --- |
| Automatic smelter | 10 oak logs, 15 iron ingots, 8 cobblestone, 6 stone, 10 redstone dust, 1 Nether quartz, 1 glowstone block |
| Mob farm | 12 oak logs, 5 iron ingots, 12 cobblestone, 1 turtle egg, 1 soul sand |
| Gold farm | 9 oak logs, 5 iron ingots, 12 cobblestone, 1 turtle egg, 1 soul sand, 1 wither rose |

The finished parts take priority. For example, three carried hoppers save the smelter builder 15 iron ingots and three chests. A missing-materials response lists the outstanding **finished components**. Mixed stock can require additional oak boards because the fence and trapdoor have a specific wood type. Bring a workbench to the site if the parts still need crafting.

## Choosing a site

Use level, open, dry natural terrain outside the settlement, protected regions and existing work yards. Keep the area free of players and livestock. The worker checks visible surfaces in four directions and needs walking room, a clear view and headroom to jump. The farm survey covers six by four columns including the work aisle. Keep five air blocks over the egg column. The builder starts near the center. Stop cancels further work. Already placed components, cut ground and functioning circuits remain in the world.

**Stay off the farm ramp.** The drop can trap or hurt players and pets as well as mobs. Keep it out of walking routes. The last placement is the turtle egg. Mob griefing must already be enabled for egg attraction. A farm does not spawn mobs directly. It relies on simulation distance, spawning conditions, an unobstructed route and the behavior of nearby mobs. A human close to a zombie can attract its attention away from the lure.

The gold build requires a Nether site or a lit portal visible at eye level within 14 blocks in the Overworld. It makes two one-block-deep sockets for storage and needs one free inventory slot. Suitable Overworld footing is soil or stone. For stone or Nether netherrack and blackstone, bring a suitable pickaxe. Avoid thin shelves, caves and lava. Choose a site with an existing supply of zombified piglins. The worker does not construct a portal or prepare a spawning platform. Natural portal production can be slow. Gold nuggets are random drops.

## Proving the indicator

After placing the lamp, repeater, comparator and barrel, the builder waits for the idle signal to settle. The builder needs a clear view of an unlit lamp and an empty barrel it just installed. It puts one of its own hoppers in the barrel through the ordinary menu, watches for a pulse, takes the hopper back and checks that the lamp goes dark again. Only then does it attach the remaining four components. A short, obstruction or changed inventory can stop work here. The check does not consume a spare item.

If you stop the job during the pulse, inspect the barrel at the work position. The hopper can still be inside. Stop takes priority over another menu click. This test checks the output indicator. The operator must still supply fuel and input.

In isolated Java Edition 26.4 trials, phase 50 verified the pulse, recovered hopper, completed smelter, single iron ingot and lamp reset after removal in 463 scenario ticks. Phase 53 connected a redstone block beside the lamp after the barrel was installed. Atlas stopped with four components placed, all three hoppers in the pack and the barrel empty. The fault trial passed at 249 ticks.

## Using the builds

Feed the smelter's upper hopper with raw materials and its side hopper with fuel. The bottom hopper drains into the barrel. The comparator reads the barrel and the repeater switches on the lamp when output is available.

The farm ramp ends at an open trapdoor across from an egg. Side fences guide approaching mobs into the chamber. The mob farm uses a soul campfire over the hopper. The gold version uses a wither rose on soul sand, with a hopper underneath. The barrel is at the foot of the rear fence. Stand outside the chamber to retrieve drops. Full containers, broken lures and blocked routes require attention.

## Verification

Run `./gradlew :server:smokeRedstone :server:smokeMobFarm :server:smokeGoldFarm` with the [test prerequisites](TESTING.md). Use `gradlew.bat` on Windows. The three isolated flat trials first request a build empty-handed. The smelter and mob farm fixtures then supply ingredients and a table. The smelter fixture withholds the quartz to check for premature spending, restores it, waits for the build, inputs raw iron and coal, and verifies the barrel output and the lamp switching on and off. The gold trial supplies finished parts and a lit portal. Each farm trial moves the builder away after construction to avoid attracting the test mob, introduces a husk or zombified piglin outside the ramp and requires a kill and the corresponding drop in storage. These fixtures exercise the machines. They do not measure the rate of natural spawns, test the full resource chain or establish performance in the Nether.

### December 18 engineering trials

Isolated Windows runs used Java 25, Minecraft Java 26.4, the standard flat fixture, a dedicated server at 80 target TPS and a dispatcher restricted to the engineering jobs. The smelter placed eight components and passed the signal reset check by tick 440. The mob farm placed 21 components and collected one rotten flesh by tick 615. With supplied components the gold farm placed 23 blocks and collected one nugget by tick 745. A separate trial substituted the gold ingredients and a table for the supplied parts. It collected a nugget by tick 818. These tick counts include setup and the test mob's approach. They are examples from individual runs.
