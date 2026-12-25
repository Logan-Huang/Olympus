# 0046 · Crews that finish what they started

December 24, 2026 · Implemented locally

Two orders side by side stood still for hours. The lodge laid 181 of its last 764 blocks in 36,000 ticks, and the cottage waited 25,000 ticks for one roof stone. No single fault did it. Builders walked across the plot for every block, climbed a new pillar for every few, went out for the same material one after another, gave up a cell because of snow nobody had seen, and after a restart hardly anybody came back.

## Decision

**A place to stand before a block to lay.** `StationPlan` looks for the spot with the most open blocks in reach, on the ground or on one pillar beside the wall. A builder lays all of them from there, bottom up, and then moves on. `SiteWays` knows what can be reached on foot: whoever is up at the eaves walks all over the roof and needs no new pillar. `SiteStations` keeps builders off each other's piece of wall.

**One crew-wide memory for what does not work.** A place without a click, a bare spot without wood or stone (`EmptyTrips`), and a table nobody could walk to (`SharedStations`) are remembered for the whole crew with growing pauses. Something near them has to change, or the pause has to end, before anybody tries again.

**No verdict on what nobody has seen.** A cell is called out of reach only after a builder has looked at the air and the ground round it. Otherwise somebody climbs to look, or walks round the house. A builder plans only cells the crew has seen.

**Furnaces and tables belong to the crew.** They are set up beside the plot, shared, filled in whole loads, collected by whoever comes by, and taken down at the end. They are saved with the world, so a restart leaves none behind.

**Helpers go where they can lay a block.** `CrewBalance` asks every site what it can use now. A site in need calls for one more helper and does not empty the other one. After a restart the crews are filled again before other work starts. A resident in manual mode is never drafted.

**A stall is reported, not hidden.** After 1,200 work ticks without a verified block the log names the open cells, what is missing and what every worker does (`GAP_FLAG` in the scenes, `event=schematic_stats` in play).

## What stays closed

Every block is still clicked by a resident who stands there, sees the face and has the item in the pack. Nothing is written into the world, no terrain is read that nobody has seen, no target is dropped, and nothing counts as built before the server shows the block.

## Consequences

- Planning a standing place costs time on the server thread. It is bounded for each tick and the longest ticks are measured in the scenes.
- More builders than about eight hardly speed up one house. The rest is better used at the second site or for material.
- The measurements and what is still open are in [progress](../PROGRESS.md). The scenes are in [testing](../TESTING.md#two-orders-at-once-and-the-building-scenes).
