# 0035 · A house without a block may move, and a shutdown does not end one

December 22, 2026 · Adds to [ADR 0033](0033-parallel-construction.md)

ADR 0033 keeps a construction order and its crew slots through a death, a shortage or a failed walk. We ran it as the owner meets it: ten residents with empty packs at the natural spawn of a generated world, nothing supplied, and "build a house near me" as the only order (`OrdinaryHouseProbe`, phases 245–247). Four things still kept an ordered house from being built:

- The order runs beside the crew's own first home, and both surveys look at the same ground. The second crew to choose got `Another construction project occupies this footprint`, and its builders kept failing at a plot that was not theirs.
- Every replacement for a builder who found no way to the place set out on the same walk.
- A place without room for the house was surveyed again and again.
- After a restart only schematic orders continued. An ordinary house stayed half built until somebody said "finish the house".

## Decision

**A survey keeps off reserved ground.** `Claims.contested` tells the survey about yards of other sites, with three blocks between them. The choice is checked once more before the yard is reserved, because the other crew may have chosen in the meantime.

**The crew's own first home makes way** for an order while it has no block. Two crews without a home would only compete for the same few trees.

**A house without a block may move.** When three different residents found no way to the place (five if somebody did get there), or every scout found no room, `AgentManager.relocate` picks level ground from the shared map of what the crew has seen: near the asked place when only room was missing, near the builders when nobody found a way. The owner reads the new place and its distance in chat. A house with a block never moves, nor does a first home at a configured founding site.

**A house that was going up at the shutdown is taken up again.** The journal already tells the two cases apart: "building" is an interruption, "halted" is a stop by the owner or a failure. The settlement's own house comes first, then one that ran beside it (`ProjectJournal.adopt`). After a minute without three residents near the house, the nearest are called from farther away.

**An error pauses automatic decisions, it does not end them.** They resume after 10 seconds, doubling to at most 5 minutes.

**"Build a simple house near me"** skips a saved Studio design, whose blocks the crew often cannot make.

## Consequences

The owner has to read the chat line to know that a house moved. The search for level ground reads the shared map on the server thread, at most once per move. Taking up a house after a restart waits while any other site is active, so a running schematic order keeps its crew.
