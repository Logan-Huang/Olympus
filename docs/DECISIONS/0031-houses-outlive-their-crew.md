# 0031 · A house outlives its crew

Accepted December 22, 2026

The owner reported that no house had been built. On 7653045 we ran the crew as the owner meets it: ten residents at the natural spawn of a generated world, empty packs, normal difficulty, spawn protection on, nothing supplied and no site chosen (`OrdinaryHouseProbe`). No house was finished in any of the three runs:

- **The first setback before the first block ended an owner's order for good.** On seed 8675309 one of three builders found "no safe route to the crew" 18 seconds after the order. The other two were released and nobody tried again.
- **Any halt after the first block was permanent.** On the owner's seed a builder died at 11 of 310 blocks, and the house stayed there for the rest of the 48,000 ticks. Only the words "finish the house" could have sent somebody back.
- **A Studio design switched off all automatic decisions.** `AgentManager.helpOnSite` read a custom hall that does not exist during a schematic build. The exception suspended planning for the rest of the session, and every idle resident stood still.

With those fixed, longer runs showed what came next: a house whose walls stood could not get its roof, because the only way up is the corner post the first roofer raises underfoot, and a crew that took over fetched all the timber again. Levelling a plot with more than one layer to cut could loop between 64 and 116 of 118 cells for ten minutes.

## Decision

**An unfinished house stays the settlement's job.** `HouseDuty` is a pure policy. When a crew stops, it records the reason in a player's words and when the next crew takes over: after 10 seconds, doubling to at most 5 minutes while no new block goes up. A death, a fight or a builder who found no way there does not count as a failed try. `AgentManager.returnToHouse` starts that crew for, in this order, an owner's order without a block yet, the journal's latest unfinished house, or an unfinished Studio design. An unfinished house from an earlier session is taken up 30 seconds after the server starts. **Replace**, **stop** and a new order end the duty. `SetAside` remembers replaced houses in `olympus-set-aside.json` in the world folder, so the crew does not go back to them.

**The owner hears why.** Every halt, wait and move of a house goes to the owner's chat, to the live feed and to the Projects status, for example "Tide house is on hold at 0 of 181 blocks: Atlas couldn't find a way to the building site. Another crew takes over in about 10 seconds." A Studio design lists the materials the crew cannot make.

**A place nobody can use is given up.** When the survey finds no room or a builder finds no way, the next crew tries level ground from the shared map around the asked place. After two crews without a way, it looks where three builders are close together. A place that at least one builder reached stays, and somebody else is asked. The owner is told where the house goes and how far that is. A Studio design is only placed within 10 blocks of the asked height, so an order in a valley no longer lands on the cliff above it. A Studio crew that never reached the site gives it up before the first block, and its receipt is dropped.

**The first home calls its crew.** An automatic first home used to wait for three residents who happened to be free within 24 blocks of each other. On seed 8675309 that brought six surveys in 48,000 ticks, none with a plot, and gaps of 15,000 ticks without any project. After two crews without a plot, or 2,400 ticks without a crew, three residents are called to the levelest ground they know, as for a house the owner orders. An owner's order still replaces it.

**The next crew is the one that can do it.** Who found no way to the site is not asked again before moving more than three blocks, for at most five minutes. Before, a resident in a pit stopped one crew after the other. Timber in the bag counts for as many blocks of walk as half the boards it makes, at most 120, and a carrier may come from 192 blocks away. A crew that starts without it spends thousands of ticks looking for trees.

**The next crew continues, it does not start over.** It brings only the missing materials and climbs back onto standing walls by a ladder at the corner post (`GalleryAccess`), cutting grass that is in the ladder's way. Builders also cut wild tall grass inside the outline of the unfinished house, because nobody can place or see anything from within it. A builder who cannot walk back after a fight restarts the current step (`Skill.displaced`). Anyone behind the closed door of an unfinished house opens it and leaves (`SiteExit`).

**Levelling keeps what is level.** `GradeOrder` is pure. Cells are done one layer at a time from the top, and a postponed cut stays in its layer, because the layer below hides it. A retry continues with the cells that are left (`Grade.again`) and no longer restores the old heights.

**A crew that gets nowhere hands over.** When nobody on a house found wood, finished a kit, levelled a cell or laid a block for 7,200 ticks, the crew stops and another takes over. Before, it held on for up to 56,000, and the first home, a gallery house, still did until this was extended to it. A Studio crew stops after 7,200 ticks without a placed block, even while it is still looking for materials, and names what is missing. A foundation cell that four tries could not fill is left out, because it used to hold up the whole design. Residents who failed on a house, sit in a tree or are underground are asked last.

**Studio builders dig for plain stone.** When no loose rock is in view, they go below the grass outside the yard for the cobblestone a design needs.

**Residents get out of dead ends by ordinary play.** A first join can put a player on a tree crown, where no walk leads anywhere. `TreeDescent` opens leaves by hand and steps down. On a protected spawn tree nothing can be cut, so a healthy resident steps off, at most five blocks onto ground in view. `Footpaths` remembers cells that crew members stood on, at most 30,000 and only for this session, and `TrailWalk` follows them home when the straight way ends at a cliff. It never reads the world. A builder with fewer than six free slots throws down spare rubble that the house does not use (`LightLoad`), since there is no chest before the first home.

**An error pauses decisions, it does not end them.** Planning resumes after 10 seconds, doubling to at most 5 minutes.

**"build a simple house near me"** skips a saved Studio design. The crew can make everything such a house needs.

## Consequences

A house can now move away from where it was asked for, and the owner has to read the chat line to know. The next crew takes residents from their own work at a safe checkpoint. When too few are at one, the nearest finish what they are doing and wait up to 15 seconds for each other. A Studio design still cannot be finished without the listed materials: the crew builds what it can, stops, and says what is missing. The crew returns to such a design at most every 5 minutes.

The search for level ground reads the shared map on the server thread. It takes 4–12 ms once warm in a benchmark, and took 46–103 ms the first time on the loaded test machine. It runs once for each new place, and at most every 600 ticks while a crew gathers.

The step off a protected tree costs up to two hearts, and thrown rubble despawns. Both are what a player would do. Trail memory is lost on a restart.
