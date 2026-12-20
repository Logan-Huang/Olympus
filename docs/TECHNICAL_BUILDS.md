# Technical builds

Olympus has function-verified mob farms and machines. Java generates each one from a closed design code ([ADR 0027](DECISIONS/0027-technical-builds.md)). This page lists the designs and how they were measured. It also covers how a design reaches the survival crew builder and what is still unverified.

## Designs

| Code | Default size (W × D × H) | Default materials |
| --- | --- | --- |
| `creeper_farm/7/2/24/south` | 17 × 17 × 36 | 1,120 cobblestone, 145 cobblestone slabs, 160 oak trapdoors, 8 water buckets, 2 oak fence gates, hopper, chest, glass, torch |
| `creeper_farm/3/1/23/south` (smallest) | 9 × 9 × 30 | 340 cobblestone, 65 slabs, 32 trapdoors, 4 water buckets, fence gate, hopper, chest, glass, torch |
| `spawner_xp/skeleton/south/11/latest` | 11 × 11 × 20 | 509 cobblestone, 3 cobblestone slabs, 10 oak signs, 11 water buckets, hopper, chest |
| `cane_farm/7/south` | 10 × 4 × 7 | 58 cobblestone, 9 hoppers, 7 pistons, 7 mud, 7 sugar cane, 10 redstone, observer, water bucket, chest |
| `cobble_generator/south` | 6 × 4 × 4 | 15 cobblestone, hopper, chest, lava bucket, water bucket |

Each plan lists notes for the builder and marks for its stand, chest, collection hopper, entrance, platform, spawner, kill cell, observer and generator. Turning a design rotates the coordinates and every `facing` and `axis` property.

## Measured output

All four ran on the isolated smoke server: superflat plains with seed 20261217 and Normal difficulty. View distance was 6 and simulation distance 5. One agent, Atlas, was in manual mode. Each farm was placed by the test-only `TechFixture`, which never ships, and then run on real ticks. Each phase was run twice on December 19, 2026, and both results are shown. One in-game hour is 1,000 ticks, or 50 seconds at 20 TPS.

| Phase | Design | Conditions | Result |
| --- | --- | --- | --- |
| 160 `smokeCreeperFarm` | `creeper_farm/7/2/24/south` at 88, −61, −8 | Daylight fixed at 6000, tick rate 70, 12,000 ticks. Atlas idle in the collection room. Slimes culled each second (test only, see below) | 76 and 91 creepers spawned on the platform, and the chest held 51 and 64 gunpowder. That is 4.25 to 5.33 an in-game hour, or about 300 to 380 a real hour. At most 14 creepers were inside at once, no other hostile spawned inside and none survived the fall. Atlas took no damage |
| 161 `smokeSpawnerFarm` | `spawner_xp/skeleton/south/11/24,-30,24` | Real skeleton spawner in a fixture dungeon. Atlas had an iron sword and ran `technical kill`. 6,000 ticks | Atlas saw the spawner after 8 ticks. 31 and 29 skeletons spawned, and 31 and 28 reached the kill cell. Atlas killed 30 and 27, and gained 209 and 191 experience, reaching level 11. The first run took 103 swings. It collected 29 and 24 bones, nearly all in the chest, and 29 and 25 arrows. Atlas was never hit, with lowest health 20 |
| 162 `smokeCaneFarm` | `cane_farm/7/east` | `randomTickSpeed` 300, 100 times vanilla (test only). 6,000 ticks | 12 and 13 harvests put 142 and 143 sugar cane in the chest. No item escaped. At vanilla speed that is about 0.24 an in-game hour, or about 17 a real hour |
| 163 `smokeCobbleGenerator` | `cobble_generator/west` | Stone pickaxe, `technical generator Atlas … 16` | Both times all 16 cuts reached the chest, about 40 a minute. The cell re-formed in 14 ticks on average. No water entered the cell and the lava source survived |

What these runs show:

- **Slimes fill the mob cap on superflat.** The whole superflat world lies below y 40, so every slime chunk spawns slimes in daylight. A creeper run without the slime cull produced 3 creepers and 5 gunpowder in 12,000 ticks. A real site needs few other spawnable spaces within 128 blocks. Cave darkness counts too, so build over ocean or in the sky, or light the caves. Phase 160 measured the farm, not a full world.
- **The hopper floor stops lava losses.** The first cobblestone design had a solid floor and lost 4 of 16 drops to the lava. Fresh drops flew into the lava, or were pushed out when the cell re-formed. The hopper floor fixed this: 16 of 16 reached the chest.
- **Water must settle before the cane.** The cane probe places mud and water first, waits for the channel to settle, then plants. Cane placed into a dry channel breaks at once. The plan's note says the same.

Commands, with a lock from `.work/agent-locks/smoke-N`:

```
gradlew.bat --offline --no-daemon :server:smokeCreeperFarm      # 160, ~3 min, -PcreeperTicks=N to change the window
gradlew.bat --offline --no-daemon :server:smokeSpawnerFarm      # 161, ~2 min
gradlew.bat --offline --no-daemon :server:smokeCaneFarm         # 162, ~2 min
gradlew.bat --offline --no-daemon :server:smokeCobbleGenerator  # 163, ~1 min
```

## Hand-off to the survival crew builder

1. Preview and approve the farm. Use Projects › Technical builds, or `olympus technical preview <code>` then `olympus technical approve`. The server writes `config/olympus-blueprints/<file>.schem`, a Sponge v3 schematic with DataVersion 5136, full `minecraft:` block states and `Metadata.Olympus` set to the code. The status line names the file.
2. `olympus preview <file>` loads it into the general schematic builder (ADR 0025).
3. `olympus hallcrew <names> near <meet x y z>` starts the crew. The meeting point is the plan's south-west-bottom origin plus `((width − 1) / 2, 0, (depth − 1) / 2)`. The builder subtracts the same offset. For a spawner farm, the desk fixes the origin from the witnessed spawner and shows the meeting point. For the other designs the owner chooses the site.

The schematic and the builder agree on three rules:

- Unplanned cells are `minecraft:structure_void`. This includes the spawner and the rock around the farm. The builder must leave them alone.
- Flowing water and lava are written as `minecraft:air`. The builder must not try to place them, and it must tolerate the fluid that later fills those cells. Only sources (`water[level=0]`, `lava[level=0]`) are placed, with a bucket.
- Air cells inside the box (rooms, chutes, the drop shaft and the spawn room) must be cleared. This is how the spawner farm and the creeper chute get dug out.

What the general builder must support. Items marked **unverified** have not been built in survival here.

- Hopper `facing`, including `down`. Click the face of the target container or block, or the top face for `down`. Seven hoppers in the cane farm chain into the chest.
- Observer and piston `facing`. A piston faces the placer, so the builder stands where the piston will push. An observer faces the way the placer looks, so the builder stands behind it and looks at the cane. The cane farm needs `observer[facing=east]` and every piston `facing=south`, before turning. **Unverified.**
- Redstone wire, with connections derived. The wire sits on supports at the piston line.
- Trapdoors in both halves. Ceiling trapdoors are `half=top` and closed: place them against the upper half of a side face. Drop trapdoors are `half=bottom` and must be clicked open after placement. The plan says `open=true`. **Unverified at farm height.**
- Open fence gates (`open=true`, which needs a click) and oak wall signs as water stops. A wall sign opens the sign editor, so the builder must close it without text. **Unverified for fake players.**
- Water sources by bucket after their channel walls exist. The lava source by lava bucket, placed last. The builder has to find lava, so the generator needs a lava supply. **Unverified.**
- Mud, made from dirt with a water bottle, placed before the water and then the cane. Sugar cane goes after its water.
- Chests facing the stand, `type=single`.
- Bottom slabs (`type=bottom`) on the creeper roof and for the spawner window sill and head.
- Height. The creeper farm is 36 blocks tall, so the crew needs scaffolding or pillars to reach the platform. **Unverified.**
- No light in the spawn rooms. Crew safety routines must not place torches in a spawner room or on a creeper platform. Placing one lowers the rate or stops the farm. A merge should exempt technical build interiors from automatic lighting.

## Operating

- `olympus technical kill <agent>` walks to the stand of the approved spawner farm. The agent finishes mobs at the window for up to five minutes. It stops on low health or food, in liquid, fire or protected ground.
- `olympus technical generator <agent> <x y z> <1–256>` works a generator cell within reach that the agent can see. It uses a pickaxe from the agent's inventory.
- `olympus technical spawners` lists witnessed spawners. `olympus technical clear` drops the preview.

## Unverified

- Survival construction of any technical build. This depends on the general builder and the list above.
- `KillSpot` walking in through a long underground tunnel. In phase 161 Atlas started at the stand.
- Zombie spawner farms, including baby zombies at the window. The geometry is unit-tested only.
- Creeper rates in a real world, with caves and other players' mob caps.
- Spawner farms at the default 11-block fall against armored or enchanted mobs.
