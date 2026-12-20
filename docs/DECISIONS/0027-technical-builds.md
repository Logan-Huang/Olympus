# 0027 · Technical builds

Accepted December 19, 2026

A language model cannot reliably free-hand a working redstone machine or mob farm. A single misplaced trapdoor, water source or hopper facing breaks it, and the failure only shows after hours of play. Olympus now keeps a library of parametric, function-verified designs instead. Java generates the exact block plan from a closed design code. The model, the owner or a planner only chooses a design type and bounded parameters. This works like the Studio concepts in [0024](0024-studio-concepts.md).

The library has four designs. `TechBuild.java` holds the grammar and `TechDesigns.java` the generators.

- `creeper_farm/<arm 3-7>/<layers 1-3>/<drop 23-40>/<collection facing>`. Dark plus-shaped spawning floors sit high above a collection room. Every spawning space is 1.8125 blocks high under top-half trapdoors. Creepers are 1.7 blocks tall, so they fit, but zombies, skeletons, witches and endermen do not. Every lane touches a wall, so spiders never fit. Water channels flow to an open fence gate, which stops water but not mobs. Open trapdoors over the channels count as floor for pathfinding, so creepers walk onto them and fall. The chute drops them onto a hopper, which feeds a chest.
- `spawner_xp/<skeleton|zombie>/<kill-window facing>/<fall 6-11>/<latest|x,y,z>`. This wraps a dungeon spawner the crew has actually seen. The spawn room has no light source. Back-wall sources flow eight blocks to wall signs, which stop the water but let mobs fall into a trench and then a one-wide shaft. Mobs fall `fall + 0.5` blocks and land at low health. The stand is within the 16-block activation range, at 15.63 blocks for fall 11. A half-block gap at mob-foot and player-eye height lets experience orbs reach the player and swords reach the mobs. Skeletons cannot see through it to shoot, and baby zombies cannot pass. Spiders are refused because they are too wide for the shaft and can climb it.
- `cane_farm/<length 3-7>/<facing>`. Sugar cane grows on mud beside a water channel. One observer on the first cane's third block powers a redstone line to every piston. Drops float along the channel to the corner hopper, or land on mud above a hopper chain. Another hopper above the chest catches drops thrown past the first cane.
- `cobble_generator/<facing>`. A lava source flows into the generator cell. Flowing water drops into a hole next to the cell, so it never spreads into it, and flowing lava turns to cobblestone where it touches the water. A hopper is the cell's floor. It takes each drop on the next tick, before a fresh drop can fly into the lava. The agent mines the cell from a stand two blocks back, over the chest.

Only canonical codes parse. Leading zeros, `-0`, unknown words, extra segments and out-of-range values are all rejected. Java (`TechBuild.parse`), the controller (`technical.ts`), the desktop (`technical.ts`) and the Tauri host (`actions.rs`) each check the same grammar. Every plan is checked for its bounds (64 per side), its water and lava sources, its hopper directions and its spawn-proofing. A material bill is computed from the plan, with buckets for each source.

## Paths in

- **Owner, desktop.** Projects shows **Technical builds**. The owner picks a design, its settings and a witnessed spawner. **Preview** sends `olympus technical preview <code>` through the typed Tauri action. The preview appears in the shared Studio 3D and isometric viewer with its materials, notes and marks. **Approve and save** writes the plan as a Sponge v3 `.schem` to `config/olympus-blueprints` on a virtual thread. It uses a temporary file and an atomic move, and refuses symbolic links.
- **Model.** An architecture request whose brief names exactly one technical kind is routed to `technical.ts`. Without a model, or for an exact code, the controller replies with the local parametric default, so the source is `deterministic`. With a model, the schema holds the kind and every parameter the owner named as constants. The model can choose only the rest, and never coordinates. Its reply is checked with zod and encoded as `{"type":"technical","build":"<code>"}`. An unusable reply falls back to the local default. `Protocol.Technical` validates the code again. Like a preview, it is never allowed as a direct or automatic order. `Conversations` turns it into a desk preview and a receipt.
- **Server console.** The `olympus technical preview|approve|clear|spawners|kill <agent>|generator <agent> <pos> <count>` commands.

## Discovery

`KnownSpawners` is an `olympus:spawners` saved-data list of up to 64 sightings. `FieldOfView` adds one only when an agent's ordinary vision ray actually reaches a spawner block. It records the dimension, position, mob, witness and game tick. It never scans hidden terrain. A spawner farm resolves `latest` or an explicit position only against these sightings and checks that the mob matches. Otherwise it refuses with "Nobody has seen…". Creeper farms and the smaller machines have no hidden site search. The owner picks the site by building from the exported schematic.

## Operating a farm

`KillSpot` walks to the approved spawner farm's stand. It picks the weakest hostile in the kill cell and aims only at a point on the mob that a vision ray reaches through the gap, within reach. It swings at full attack strength with the combat engine's chosen weapon. It stops when health or food runs low, in liquid, fire or protected ground, or after five minutes. `GeneratorShift` mines a generator cell it can see within reach, with a real pickaxe and an ordinary `Excavate` cut. It waits for the stone to re-form.

## Hand-off to the crew builder

The shipped path never places blocks for a technical build. An approved plan is an ordinary blueprint file: `<code with / as - and , as _>.schem`, such as `spawner_xp-skeleton-south-11-24_-30_24.schem`. If that name is too long, it uses `<kind>-<sha256 prefix>.schem`. The crew builds it in survival with the general schematic builder from ADR 0025: `olympus preview <file>`, then `olympus hallcrew <names> near <meet>`. The desk shows the meeting point for a spawner farm. Unplanned cells are written as `minecraft:structure_void`. This includes the spawner, so the builder leaves the original spawner and surrounding terrain alone. Flowing water and lava are written as `minecraft:air`, because the sources fill them. [Technical builds](../TECHNICAL_BUILDS.md) lists what that builder must support.

## Verification

Smoke phases 160 to 163 place each plan on a disposable superflat world with test-only `TechFixture` code. They then run real ticks and measure the output. See [technical builds](../TECHNICAL_BUILDS.md) for the conditions and results. That fixture placement lives only in the smoke source set.

## Consequences

The design vocabulary is small and changes in five places at once: the Java grammar, the generators, the controller, the desktop and the Tauri validator. A new design needs a generator, unit invariants and a measured smoke phase. The live snapshot frame gains a `technical` field. Survival construction of these farms depends on the general schematic builder. It has not been demonstrated end to end here.
