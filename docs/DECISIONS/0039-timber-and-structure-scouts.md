# 0039 · Timber expeditions and structure supplies

Accepted December 22, 2026.

[ADR 0040](0040-shared-supply-work.md) extends dispatch and landmark recognition and revises the shoreline limits below.

## Decision

A tree-poor start can exhaust the nearby grove search. When a healthy, fed resident repeatedly misses and has no better tree report, continue along a personal bearing up to 768 blocks. Follow observed trunks and crowns, collect actual log drops and retrace the route on foot. Share observed leads, rotate after misses and turn back if provisions run out. Legacy house supply jobs can send a volunteer or a builder and keep the crew waiting during the trip. Existing named-material orders keep their species constraints.

The shared field of view reports first-hit surfaces. A free resident can pursue a nearby structure. Independent wood scouts can briefly visit a visible supply, and budget one longer pyramid or shoreline search on the way out. Keep a slot for timber when looting, keep the original job ID and return to the interrupted route. Safety can interrupt these visits. Explicit orders and ongoing block interactions retain their input ownership.

## Survival and ownership

- Check sight, permissions, building claims and ownership before interaction. Use only visible, single, unnamed chests with matching unopened vanilla loot tables. Open through the normal interaction and transfer items from the resulting menu. Ignore private storage, opened containers and unrelated loot tables.
- Confirm the pyramid floor mosaic before cutting. Descend on a reversible stair through visible sandstone. Only the temple worker may open chamber chests, from within reach beside the pressure plate.
- A visible shoreline suggests a candidate at local chunk coordinates (9, 9). Verify dry sand, nearby water, footing and refill stock. Dig from the side, at most two sand blocks. Refill accessible misses using real inventory and cool down the site.
- Leave generation and visibility unchanged. No seed queries, structure lookups, underground block entity scans or hidden chest contents enter planning. The public chunk offset alone says nothing about whether a chest exists.

## Limits

Sightings expire. Natural obstacles, imperfect sight lines, damaged temples, food, equipment and inventory can all limit recovery. The [disposable checks](../TESTING.md#timber-expeditions-and-structure-loot) establish encounter behavior. Measure discovery frequency and timber handoff separately on a generated desert start.
