# 0053 · A planned way is run in straight lines

Accepted December 25, 2026. Replaces how the navigator follows a way in [0029](0029-pipelined-legs-and-sprint-hops.md). Its sprint hops stay.

A resident used to run only where the straight line to the goal was clear. One bush in the way and the whole way round was walked block by block, in pieces of 45 degrees, with a stop for each search, each sharp turn and each step. Now ordinary ground has one runner for all of it:

- `RoutePlan` looks for the way. It plans with `LandRoute` over ground the resident sees or has seen from this walk, spends at most three cells a tick and goes on planning from the end of the known piece while the body runs. While the first search is still going, the body follows the best way found so far.
- `Course` follows it. It heads for the farthest cell that a straight lane of body width reaches, at any angle, over at most nine blocks and thirty cells. It looks one cell farther with each tick. It brakes for the turn, the edge or the end when the braking distance of vanilla motion says so (`Gait.level`), not for each block.
- `Lane` tells how far a body gets along a line before it touches a wall, an edge, a hazard or ground nobody has seen.
- `Slope` simulates going down several steps in one line. The body keeps running only as long as it could still come to rest on seen ground after this tick, with no fall of more than two blocks. At most 60 ticks of plain arithmetic.
- `Runner` joins the three. The straight line to the goal comes first, the plan when that is shut. When a way turns out to be shut it plans again in the same tick from what is remembered, looks at the ground beside the body once more, and gives up after 40 failures in one place.

A step up is jumped at a run when the running jump comes down on the next level with room to stop, on a narrow step also with the keys let go in the air. Otherwise it is a jump at a walk. Going up costs the plan 0.4 blocks for each block of height and going down 0.1, on top of the way itself. Of four weightings over 300 simulated landscapes this one was the fastest, 43,527 ticks against 46,230 before.

## When a walk gives up

A walk that gets nowhere ends with "unreachable" instead of hopping on. A short one, without the wide search, may go 80 ticks without coming a quarter of a block nearer. The longest that 4,819 simulated errands took for that and still arrived is 78. A long one may stay within two and a half blocks for 100 ticks, for 150 when it has just found a way that leads out of there, or for 400 while people stand in the way. A goal that moves does not reset this, because a gatherer's goal can rise with each hop.

## Dead ends, walls and houses

The plan hopes for a gap wherever it has not seen the next cell. These rules keep it from hoping in vain:

- **The end of a ravine or a wall that is in view.** Each block that it follows an edge in vain raises the price of the next hope, so the end it can see becomes the better way.
- **A dead end longer than the look ahead.** Every eighth tick the runner tests the straight line and drops the plan if that is free. It now counts what it remembers there up to 32 blocks ahead. Otherwise it ran back into a tongue of land or an open house each time.
- **A pit.** A drop of more than a block leads one way only. Where the plan sees less than eight blocks of the way on from the foot of it, that end counts as 16 blocks further off. Before, two dry cells at the bottom of a pit were an end like any other, and the nearest one. A hillside is none: where the ground is out of view because it falls on, and the goal lies lower still, nothing is added. The first form of the rule did not know that, and the bench went down its six terraces in 196 ticks instead of 118. On 120 random slopes in a trial without a server, with every third step two blocks high, that form took 61 percent longer. The repaired one takes as long as none.
- **A long hollow that is shut in.** Whoever has been round it once and found no way out says so, and the watch for holes digs them out. The straight line is not run down again where it was given up before. Until then a resident ran from one end of a hollow of 23 blocks to the other, because the wall at the far end was out of view again each time. In the walking bench the 108 walks outside the two crowds take 10,788 ticks with it and 10,787 without. Both crowds together took 94 longer, one run a side, and the crowd at the door swings by nearly 400 from run to run by itself.
- **The side of a wall.** Along the front of a house one piece of wall hides the middle of the next. Within 14 blocks the side of that piece is looked at too, with at most four more looks. Farther off the ends of a long shore would count as well.
- **Houses of the crew.** A walk from ground to ground takes what stands three blocks or more over the floor of such a house for a wall (`Roofs`). It is a preference. When plans have led only back for five ticks on end, or none leads on, the same walk plans again with the roof open.
- **The middle of the cell.** A cliff behind the own block, or the corner of a wall, is judged from the middle of the cell when the edge shows too little.
- **Walls stay known** when a walk steps aside for somebody. Only its way is planned anew.
- **Known paths** (`Footpaths`) can be older than a wall or a pit. The search skips a step when this walk has itself seen that it is shut. A drop one block wide does not count, because the crew jumps over it. When a second resident has seen the same, the step is forgotten until somebody walks there again. That takes at most five looks into the memory of the last two searches for each step, and none at the world.

## What it costs

A look at one cell is six rays or more. Looks at ground farther than 1.75 blocks from the feet hold for three to five ticks (`Glances`, at most 256 cells), as long as the feet stay at that height, nobody comes there and there is no ice. Nearer ground is looked at in every tick. A run stops within two thirds of a block.

When a crew sets off together, all walkers share 72 planned cells and eight looks along a long straight line in one tick (`Thinking`), and each gets at least one cell. A plan then takes a few ticks longer. Nobody stands still for that, because the feet go on along what is known. Somebody in danger has no such limit. Where only people have moved, the plan asks who stands on the ground it knows and does not look at that ground again, except in every third plan.

With 25 walkers on a warm server the costliest tick for all of them together went from 9 to 18 ms down to 2 to 5 ms. In the first round after a start, with cold code, it was up to 15 ms.

The head turns towards the way at the speed it always had. The keys push in the direction of the way in the meantime, forwards, sideways or backwards, as `YardPace` does on the building site. A run needs the view near the course, as in vanilla.

## Guards

Nothing was made weaker. Only seen cells count. Water, lava, powder snow, holes, farmland, doors and leaves are told apart as before. Ice, unevenly lying snow of two layers and more, mines, swimming, narrow stances and flight from danger keep the older step by step code. Drops of more than a block are taken only when the goal is that low, because nobody climbs back up. A sprint hop is not started at somebody who would be met before or just after the landing.

A cell with an open door in it is free, but not all of it. The runner takes the width that is left from the collision shape of the block and never aims a straight line at the leaf. Whoever comes in line with it goes over to the free side before the door. Without this a resident ran against the edge of the leaf until the walk gave up.

People are no walls. A cell counts as taken when somebody will stand there by the time the runner gets there, if they go on as they do now, and only within five blocks. The plan goes round them at a price and never remembers them. Between two equal ways everybody keeps to the right.

Two crews who met in a lane two blocks wide stood face to face until `HoleWatch` sent them on after ten seconds. Now a resident who has stood among others for twelve ticks, or dodged on one spot for forty, goes on straight through other residents for thirty ticks. Only the planner stops counting them as in the way. The body presses the ordinary keys, and the push between two bodies is that of the server, with nothing switched off. It takes level, dry ground or a wall in view in the nine cells around both, so that nobody is pushed off anything. It never happens to players or animals, in the small steps of somebody at work, or for a place that has to be met closely and is taken. In the bench 24 who meet need 280 to 340 ticks for the last to arrive instead of 680.

Snow of two or more layers that lies unevenly round the feet is walked step by step with the older code, and for ten ticks after. Even snow is run over. In drifts of one to five layers the runner got stuck in three of six walks.

Whoever finds no way while people stand close by waits a few ticks and tries again, up to eight times, before the walk fails.

## The whole journey

`Walk` gives ordinary ways up to 256 blocks to the navigator in one piece. `Walk.Journey`, a chain of short legs, takes over when that reports no way, and for mines, recovery and longer trips. `Trek` follows the way it has planned through `Navigator.along` without a stop at each waypoint. A mob, a stop, hunger, wounds and nightfall still end that at once, see `TrekStopProbe` in the [testing guide](../TESTING.md).

## Tried and dropped

- **Remembering people as barriers.** Four who met in the middle planned ways round places where nobody stood any more, and gave up.
- **Stopping at each edge on the way down.** Six steps took 84 ticks and now take 55 in the simulation.
- **Braking to running speed after a sprint hop.** The body lands faster than a run goes on the ground. Letting go of the keys for it cost one tick in twelve.

- **Running over drifts.** Each cell is another step of an eighth of a block, so no lane is longer than a cell. Twenty blocks took up to 540 ticks, against 134 to 164 step by step.
- **Resetting the count when the goal moves.** Gathering then hopped under a log for 270 ticks.
- **Looking about on the way** at what the plan could not see, and turning round. It saved 1.5 percent for four at a house and lost 2 of 12 walks round a roof.
- **Never turning round for a guess.** Walks between banks took 30 percent longer. Tried twice.
- **Remembering closed places.** 3 of 12 walks round a roof got lost.
- **Going over an edge because the plot lies lower.** The foot of a slope is out of view, and the plan rather follows the edge. Told the height of the plot, 500 simulated walks on the ground round the plot of seed 1 took 188 ticks instead of 217. On the server the first seven of a crew needed 2,495 together instead of 2,525, from the same saved state, and one of them was 70 slower.
- **Staying with the end that one is heading for.** 192 ticks instead of 188 on the same walks, 20 shorter and 49 longer.
- **Not counting places that a plan was made for and nobody came to.** That happens in 178 of some 63,000 plans. None of 1,360 walks got shorter.

## Along water

A walk along a shore compares its planned way by land with the swim every 60 ticks and goes back to the best place it came by (`Shore`, `event=back_to_water`). No way by land counts as endless. One walk takes at most three swims or trips back.

Nobody sees still water from a few steps away, since its surface lies a ninth below the bank. A lake looked like ground that ends, so every plan had an edge left to go to. For such a cell the runner looks once more, level with the water (`NavigationTerrain.awash`). The careful way and the search for a swim do without it. On a lake of 80 by 40 blocks with a wall at both ends a resident got across in 325 and 263 ticks, against 731 before the runner and 1,873 with the runner alone.

## Measured on the joined version

- Decided: all ordinary ways on land go through one runner, `RoutePlan`, `Course`, `Lane`, `Slope` and `Runner`. A crew that sets off together shares 72 planned cells and eight long looks in a tick. Residents who stand among others for twelve ticks go on through each other, with the ordinary push of the server.
- Walking bench, strict, ba179c6a, one round: 139 of 139 legs that can be walked arrived, four into a ring of powder snow were refused as intended. No damage. 82 percent of the ticks on long legs at a run, way 1.14 times the shortest, 125 µs for a mean walking tick.
- The course over hills is the weak one: 60 percent at a run, and the way 1.7 times the straight line. In snow 35 percent at a run.
- Crowds, five rounds of ba179c6a or the commit before it, and the strict bench: everybody arrived. The last of 25 through a door after 192 to 246 ticks, mean 212. On a state of the same day before the shared planning it was 204.
- Costliest tick for 25 walkers: 2 to 8 ms on a warm server. In the first round after a start up to 35 ms, on a busy machine. Probably cold code, not checked on a quiet machine.
- A house, first count with `WayCount` (cottage, 3,000 ticks, one run, 5f3616a7): 44 percent of the ticks on the way at a run, 49 with the slow ticks of running jumps. 16 percent standing. Ways over eight blocks 1.25 times the shortest.
- The same cottage with ten residents, same seed, one run each. In the early morning, before the runner (`mv2-ways0`, stopped after 6,000 ticks unfinished): of the ticks on the way 4 percent running, 68 walking, 28 standing, 0.078 blocks a tick towards the goal. On 93c9755c (`r2-t46a-cott`, finished 3,773 ticks after the order): 50, 37 and 13 percent, 0.151 blocks a tick. The shares count time and not distance. The log of the first run does not name its commit. By the reflog of the workspace 890fd30d stood there from 04:09 to 04:18, and the server started at 04:15. That commit already holds the first small changes for running. Changes that were not committed at that time cannot be ruled out.

## Tried on 2,500 walks

The hashes name working states of the session. None of the forms below 72ed3fdf is part of this change.

Simulated walks over the heights round the cottage, five draws of 500, base 72ed3fdf. Lost means not there after 900 ticks. Each row changes only the files named, by their Git blob.

| Form | Files | Ticks | Lost | Newly lost | Won back |
| --- | --- | --- | --- | --- | --- |
| 72ed3fdf | Runner e6137a0e, Course d4219d62, Gait d1af0bbe | 350,439 | 117 | | |
| Chance: start 3 cm off in x | as above | 347,651 (-0.8 %) | 118 | 18 | 17 |
| Chance: start 3 cm off in z | as above | 344,145 (-1.8 %) | 107 | 9 | 19 |
| 58952ad8 | Runner 09115f31 | 342,402 (-2.3 %) | 107 | 0 | 10 |
| fbfa7a97 on top of it | Runner 0b7f422b | 342,402 (-2.3 %) | 107 | 0 | 10 |
| 58952ad8 and REACH in Course.centre | Runner 09115f31, Course bca8864a, not committed | 341,504 (-2.5 %) | 106 | 0 | 11 |
| 7a9fd1fd | Gait 03ae414e | 360,611 (+2.9 %) | 134 | 21 | 4 |
| 58952ad8 and 7a9fd1fd | Runner 09115f31, Gait 03ae414e | 342,432 (-2.3 %) | 112 | 9 | 14 |
| Planner weighs the height still to climb | lab form, not committed | 341,248 (-2.6 %) | 110 | 13 | 20 |

A start 3 cm to the side newly loses 9 to 18 walks and moves the sum by one or two percent. So sums within three percent say nothing here, and only a form whose other walks stay the same, like 58952ad8, can be judged by single walks. 7a9fd1fd alone is worse than chance, because it widens the place beside a block where no key is pressed. 58952ad8 closes that place.

Not decided: the height rule above and going straight on over a step up (117 -> 109 lost, 16 newly, 24 back, against a base that was not 72ed3fdf). Both lie within chance. An earlier measure of chance, turning the head at the start, gave 3 and was too small.

## Open

- Some walks on steep ground lose their way. On the heights round the cottage, in a simulation, 10 of 150 walks of 16 to 32 blocks did not arrive in 900 ticks although a way exists. Three jumped down onto a cell without a way out. The others tried 43 to 63 dead ends because the true way first leads away from the goal. The 140 others walked 1.03 times the shortest way.
- Between cells of different height the way still goes in right angles, and the run is lost at the turn after a landing. A form against it was tried and is not decided, see above.
- A jump up one block takes nine ticks at a run as well as at a walk. Slopes of one in one cannot be climbed faster than 0.11 blocks a tick with it.

## Verification

`RunnerTest` walks the same code through simulated vanilla motion: walls, slaloms, stairs, bridges, streets, people who meet and forty random landscapes with water, walls and drops. A body there may never touch water or ground nobody has seen. `CourseTest`, `StrideTest` and `RoutePlanTest` cover single decisions. `:server:smokeNavBench` measures the whole navigator, `SnowWalkProbe` walks through snow of every depth, and `WayCount` [counts the ways of ordinary life](../TESTING.md#check-ways-in-ordinary-life).
