# 0050 · Megabases are built section by section

December 24, 2026 · Implemented locally. Extends the drawings in [0048](0048-drawing-language.md) and the crews in [0046](0046-building-crews.md).

## Decision

A megabase is one `.schem` file. Its metadata names the sections, up to 64 boxes with a kind, a phase and the sections that come first, and the layer that lies flush with the ground. The owner looks at it and approves it once, like any other drawing.

* **No second scheduler.** Each section is an ordinary construction job with its own receipt, yard, crew and supply. `Megabase` only decides which one opens next. Up to six are open at once, one for every four residents who can build.
* **The order.** The store comes first, so that material lies under a roof. Then come the workshop, the lamps, the floors, the shells, bridges once both ends stand, and the gardens last. A floor is a job of its own. Blocks outside every section are cut into pieces of 32 by 32.
* **One section never holds up the rest.** Without a new block for 8,000 ticks, or when its crew gives up, a section is put aside with the reason and tried again later, each time after a longer wait. If only a step of the crew is left that nobody can reach after three crews, the section counts as finished and the owner is told where the step is.
* **The ground.** Residents walk to ground nobody has seen before a crew goes there. Up to three missing blocks get the usual footing, up to twelve a terrace of cobblestone and earth. Deeper drops and open water are refused, at the approval where the map already shows them.
* **The owner's word.** The base or a single section can be stopped, started and moved to the front. A stop is saved and lasts beyond a restart. Protected ground and other buildings are checked at the approval and again before each section opens.
* **Restart.** `olympus-megabases.json` holds the state of every section, the archive of receipts holds the blocks. The sections that were open go on first. The file has to have the fingerprint that was approved.

Reading, cutting and analysing the drawing happens on a thread of its own. The server thread takes one short look a second.

## Consequences

A base of 335,000 blocks fits the limits, but material and walking decide how long it takes, not the plan. Two crews side by side get in each other's way, so neighbours open together only when nothing else is left. The crew's chests, furnaces and the way to them belong to the stores and supply of the crew. This plan only sees to it that the store stands first.
