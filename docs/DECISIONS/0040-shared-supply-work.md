# 0040 · Sharing supply work and investigating landmarks

Accepted December 22, 2026. Extends [ADR 0039](0039-timber-and-structure-scouts.md).

## Decision

A treeless start can send many residents after the same shortage. Before assigning more personal wood runs, count the current assignments, wood scouts attached to the house, and shareable carried supplies. Use a transient roster keyed by resident and job ID so cancellation or a late completion cannot free a replacement's slot.

- Apply the limit to new personal timber trips by balanced residents in the Overworld. Existing work, player orders, urgent needs, active expeditions and project jobs keep their own rules.
- In a large camp, aim for twelve planks' worth of timber per resident. Open up to four independent searches, reducing that number as stock grows or hunger rises. A sandstone project allows up to two new searches including its wood scouts. Let trips already underway finish.
- A resident whose wood trip would duplicate another can receive two logs from an available neighbor, use credited storage, help prepare food, collect nearby stone or ore, or survey from observed ground near camp. Rate-limit alternative work searches. The normal task system owns movement, inventory changes and cancellation. No permanent roles or saved reservations are needed.

## Evidence and access

Share recent visible landmarks. A bell suggests a village. A sighting of obsidian or crying obsidian needs exposed netherrack within twelve blocks and 600 ticks. Healthy, fed workers may visit a recent report up to 72 blocks away. Keep active timber detours shorter. Assign one investigator to a cluster, walk up to it and check from up to two more safe sides. Require actual sight, access, permissions, ownership checks and an admissible loot table before taking supplies. Apply a cooldown even after a failed approach.

An orange jamb or tower band can cue a check of a pyramid entrance. Confirm the other visible features and the floor mosaic before excavation. A beach sighting suggests the chunk's local (9, 9) column. Require nearby visible water and verify the candidate surface itself. A dry search can reach a third layer using a mined side step. A submerged search can cut one layer under shallow water from a dry bank. Account for refill stock and use ordinary placement on accessible misses. Leave protected and occupied cells alone.

## Limits

Stock counts are estimates of what can be shared. Actual transfers depend on availability, distance and inventory space. The roster cannot guarantee that every idle resident will find useful work. The [disposable scenarios](../TESTING.md#timber-expeditions-and-structure-loot) measure scheduling, visits and recovery under controlled conditions. Natural discovery rates, long-run food supply and delivery to an active house still need generated-world measurements.
