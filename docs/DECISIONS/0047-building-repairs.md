# 0047 · A damaged building is repaired as one job

Accepted December 24, 2026. Builds on [the damage record](0051-damage-record.md). Repairs by single passers-by from [0021](0021-open-crews-and-repairs.md) stay for the cells of older houses that no crew is on.

A resident who puts back one plank cannot rebuild a wall. It takes ground, supports, order, material and scaffolding, which is what a building crew does. So a repair is a building order for the missing part. `RepairPlan` makes a small drawing of the lost cells from the record. The blocks around them are given to the plan as neighbours, so that panes, stairs and chests connect, and are never touched. `SchematicBuild` builds it, with its own sourcing, order, scaffolding and cleanup. There is no second builder.

`SiteRepairs` keeps one case for each building:

- One to four of the nearest free residents, by the number of missing blocks. Nobody on an order of the owner, in a fight, asleep, hurt or hungry. Volunteers on another site may be called away.
- One resident fills the holes under and beside the walls through the crater crew. The floor above waits for that and the rest does not.
- What a chest has thrown out is counted when a resident picks it up, whoever that is. It goes at once into the half that still stands, or into another chest of the same building, or stays in the pack until the new chest stands. Items that the crew had not brought itself get no credit, so nobody spends them.
- While somebody sees a monster within 12 blocks of the breach, and for 30 seconds after, nobody works there.
- At dusk an opening that one can walk through and nobody works on is closed with earth or cobblestone. These blocks are on the list of the crew's own steps and come out again.
- A turn that lays nothing for two minutes, or five while material is on its way, ends with a reason. The next try comes after 30 seconds, then later and later up to ten minutes, or at once when somebody has more of the missing blocks. A block that cannot be placed as recorded is tried again a day later.
- A cell that a person has changed leaves the record and with it the drawing.

A building that is still in work belongs to its own crew. That crew now hears which finished cells a blast took and lays them again in the usual order.

`olympus-repairs.json` holds the count, a stop by the owner, the temporary blocks and the owed contents. The missing blocks are in the damage record only. Repairs are no building orders of the owner: they appear in Projects while they last and can be stopped and started there.
