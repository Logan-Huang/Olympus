# 0042 · Fights by rhythm and distance

December 23, 2026 · Implemented locally

Workers walked straight at whatever attacked them, held a shield up too early or too late, and ran from fights they could have won while turning their back to the mob. In the first benchmark 51 of 880 duels with archers and casters and 44 of 888 fights with melee mobs and creepers ended with a dead worker.

## Decision

**Fight between the blows.** Every mob has a rhythm that anybody can see: a bow takes a second to draw, a zombie has to come into reach. The worker strikes at full charge and is somewhere else when the answer comes. `ArcherWatch` counts how long each visible archer has been drawing, `Footwork` picks the next step out of 16 directions so that no mob reaches the worker while the weapon recharges, and `FightGround` keeps to ground the worker has seen and can stand on.

**Leave when the next hit could be the last one, not at a fixed health.** Against melee mobs the floor follows what one hit costs through the worker's armor. Running from a mob that is already in reach costs more than finishing it. Against archers and casters the fixed floors stay, because their hits come from out of reach.

**A creeper is met, not run from, by an armed worker.** One charged blow throws it back out of its fuse radius. Up to three are taken that way. An unarmed worker breaks contact beyond 16 blocks, the distance at which a creeper gives up.

**Bare hands are enough for something weak.** A fed worker takes on up to three zombies, husks, drowned, spiders or the like with a hit of health to spare for each. This is new behavior in ordinary play: a worker without a weapon used to walk away from a husk that had not touched it.

**Leaving is part of the fight.** `EscapeLane` runs from all of them at once, across the line of arrows. `Barricade` closes a one-wide passage with two carried blocks.

## What stays as it was

- The worker goes by what it sees. Aim, reach, charge and cooldown are the server's. It guesses a mob's health from its own hits.
- An owner's stop holds everything. A hit from before the stop, a resume or a change of dimension is no reason to strike afterwards. `Combat.struck` is the only place that decides who has just hit the worker.
- Named, leashed, tamed and otherwise kept mobs are never targets.

## Consequences

- More fights are taken, so more time goes into them. Few are lost on open ground.
- Skeletons and melee mobs together remain the weak spot, as do bare hands against armored mobs.
