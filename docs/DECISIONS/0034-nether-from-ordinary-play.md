# 0034 · The Nether from ordinary play, and portals beside houses

Accepted December 21, 2026. Revised December 22 after runs in generated worlds: the lava now comes from caves, not from the surface.

The Nether jobs worked only when everything was already in view: a lit portal for `nether`, a lava pool and gravel for `nether_portal`, a portal for `blaze_rods`. In an ordinary world that is almost never true, so the crew never left the Overworld. Nobody went without being asked, and a house could not be ordered with a portal.

## Decision

**The jobs fetch what they lack.** `NetherJourney` runs `nether` and `nether_portal`, and `blaze_rods` uses it for the way out. It uses a lit portal in view, then a remembered one within 400 blocks, then makes one. `PortalKit` names what the pack lacks and `Procure` gets it with the existing crafting and mining jobs. For water and gravel it walks a square spiral of up to 56 stops, 48 blocks apart, for at most 25 minutes of searching. At each stop it stands still and looks around (`Vista`, 12 rays per tick, 96 blocks). It carries the obsidian home and builds there. `EndJourney` does the same for `enter_end`, one step of `EndgamePlan` at a time.

**Lava comes from deep caves.** The first design walked on until a lava pool turned up. In six saved test worlds (four seeds, about 2,800 chunks), one open surface pool was found. Every one of those worlds had 5,000 to 12,600 lava blocks between Y -64 and Y -49, because caves are filled with lava up to Y -55. A pool in view, or one the crew remembers, is still used first. Otherwise `LavaMine` cuts stairs down to feet level Y -54, where the surface of that lava is level with the floor, and tunnels in a widening square until lava comes into view. No cave or lava position is ever looked up.

**Obsidian over lava is taken from inside a hole.** A drop can be picked up only half a second after the block breaks. By then it has fallen past somebody standing on top: 4 of 18 were caught in a test. `ObsidianPit` opens one block, cools the lava under it with the bucket, stands in the hole on that new floor and takes up to five blocks around it from the side. `PortalFrame.pit` picks a hole that no seen lava can run into. Rock lying over a pool is cut away first (`uncover`).

**Home the way it came.** `OwnSteps` keeps every cell the miner stood on, with dead ends cut out, and `WalkBack` retraces them. New stairs (`ClimbOut`) are the fallback only. In one test they ran into a lava lake that nobody could have seen.

**Long walks plan over the country in view.** `LandRoute` searches a grid of seen ground for a way around water, cliffs and trees. `Trek` follows it, and gets out of trouble the way a player would: down a tree (`TreeDescent`), out of a hole by cutting steps (`StepCut`), or into a closed dugout until morning (`NightHole`).

**Only what an agent saw is remembered.** `PortalBook` (`olympus-portals.json`, tied to the world identity) keeps portals and surface lava pools with who saw them and from where. A portal that turns out to be missing is forgotten. Protected ground is never recorded.

**The house comes first and its portal second.** No blueprint contains obsidian. A house is surveyed, supplied, built and recorded exactly as before. If a portal was asked for, `PortalCourt` then describes the ground around the finished house, and an ordinary portal trip builds there. The frame, its step and its scaffold stay at least 4 blocks from the footprint, within 24, and out of a five-wide path from the front door. Each site is checked by eye. If one side has no level ground, the agent tries the next, up to 21 places. This keeps journals, material budgets and work layouts unchanged, and a failed portal can never stop a house.

**Three ways to choose it.**
1. A player says "build a house with a nether portal", or "add a nether portal to the house" for one that already stands.
2. The crew offers itself one with its next settlement house when it knows no portal within 400 blocks and someone can mine obsidian. Without a model vote it accepts.
3. In the design launch, the site vote carries an optional `portal` field. The controller only sees it when a portal is offered. An older controller rejects that one request, and the crew then uses its own choice.

The wish is stored with the portals, so a restart keeps it. After three failed trips the crew stops trying on its own.

**One fit agent at a time goes on without being asked.** `Endgame` starts a step only in Civilization mode, with a finished home, no house under construction and, for the crew's own trips, armor, weapon, food and time of day (`EndgamePlan.hold`). The stronghold search and the End still wait for a player.

**Nothing that is someone's work is mined.** Obsidian within 5 blocks of a known portal is its frame and stays. From a distance, only obsidian with water or lava visibly beside it counts as a source.

**Trouble on the way has a way out.** Runs in generated worlds showed what stopped or killed a traveler, and each cause got one plain answer that a player would know:
- On fire with a water bucket in the pack: pour it at the feet, take it back (`Douse`). Beside lava the agent crouches in place until its own water has drained.
- Water running into the mine: a stone where it comes from (`Dam`), but never against the agent's own bucket. No way up under such a stone: five blocks of tunnel to a dry side first (`SideCut`).
- Buried by sand or gravel, head or legs: dig free (`Unbury`). Most of the body over lava: back onto the stone (`Foothold`).
- Something coming along a narrow tunnel that is too much to fight: two stones across it (`Barricade`).
- Wounded and below 18 food, where nothing heals: stop work for a meal at 14 health, not at 8.
- Up on a treetop or a giant mushroom: stones laid across to a floor in view, or a drop of at most nine blocks at nearly full health. In a giant tree with no floor in reach: into the trunk, and down it by cutting the log underfoot, one block at a time (`TreeDescent`).
- On a ledge or a table of rock with a sheer drop all round: two columns at the edge cut in turn, one block lower each time, onto a floor already in view (`LedgeStair`). `Trek` also notices when it has stayed inside 14 blocks for 40 seconds.
- Shot at by an archer nobody can reach: after two fruitless fights, or 12 seconds behind the shield in one place, walk out of its range. A shield breaks after some sixty arrows. Without a shield, never stand still in the open (`RangedCover.leave`).
- A drowned with a trident within 12 blocks, or one that has just hit: back off 22 blocks instead of 7, because it throws over 16 (`Reflexes.thrower`).
- Arriving in soul sand, in solid rock or over a drop: lean to the edge of the portal, cut or bridge one block, and step fully clear (`PortalTrip`).
- Ten obsidian, but still in a cave below home: climb to the grass first, then look for a place (`ClimbOut.buried`).
- Somebody parked in front of the crafting table: walk to another side of it (`StepAround`). This stopped a house in a test, and every job that crafts at a table uses it.
- The diamond pickaxe is nearly worn: make stone ones for plain rock from the cobble and logs in the pack (`LavaMine.plainPick`).
- A block too low in the tunnel: go back up to Y -54. At Y -55 the tunnel runs level with the lava, which can then only pour in, so three trips dug for hours past lava they could not use (`LavaMine`).
- Badlands: their terracotta is natural ground and may be mined there. Anywhere else somebody laid it (`Excavate.allowed`).
- Something coming along while the agent stands in the portal: the trip pauses and goes on, on whichever side of the portal that ends (`PortalTrip.patient`). Before, it ended a job of several days at its last step.
- A place for the frame that is in plain view but across water: drop it before anything is placed and take the next one (`NetherPortal.front`). In mountains the search for level ground goes out to about 60 blocks.

## Consequences

- A trip takes one to four Minecraft days, most of it digging. It can still fail, and an agent can die on it (measured rates are in [progress](../PROGRESS.md)). The reply names what went wrong or was not found.
- The last 400 uses of a diamond pickaxe are kept for obsidian. Other stone is dug with a lesser pickaxe while the pack has one.
- `Reflexes` and `EmergencyExit` changed for everybody. An agent in lava no longer switches between two escapes every tick, which had kept it bobbing until it died, and one buried by sand or gravel digs itself free. The meal at 14 health, the two stones across a tunnel, leaving an archer out of reach and the wider berth for tridents also apply to everybody.
- Jobs other than `blaze_rods` still use the general reflexes in the Nether, which are not lava-safe. An idle agent there goes home after a minute unless a player is near.
- A Studio design records no front door in its receipt. "Add a portal to the house" for such a build avoids the walls but not a door path. Ordered together, the door is known.
- A house order that is replaced by another house loses its portal wish. "Add a nether portal to the house" sets it again.
