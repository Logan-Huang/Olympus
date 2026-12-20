# 0015 · House design after a survey

Accepted December 18, 2026

## Decision

A house preview and the choice of its ground are separate decisions. The preview establishes dimensions, family, requested roof, palette and allowable orientation. After finding a buildable site, the first successful surveyor can ask the fifteen-designer ChatGPT launch to choose among up to four measured alternatives. No request runs during a search for suitable terrain. Exact imports and restored construction receipts keep their existing plans.

The crew checks access, headroom, protection, work limits, settlement spacing and a maximum 30 percent overlap with actual planned blocks. The proposed sites have the same facing. They can differ in their split of reusable dirt and paid timber supports, elevation by one and horizontal position by up to two blocks. A new automatic settlement cottage or Studio survival plan can offer several styles. A named preview keeps its style. The same door, footprint, clearance and overlap checks apply after a style change.

The authenticated controller accepts the site field only on architecture requests. The design-only launch, assigned agent and console owner must match the grant. The existing shared request cap applies. The remote payload consists of dimensions, facing, palette, allowed styles, settlement flag, surveyor’s approximate material stage and counts of dirt, boards and rough building stone, plus relative plot grids and costs. No raw chunks, absolute positions, world or player IDs, chat history, seeds or concealed terrain are included. Each row proceeds across the building as seen from outside its door. The first three rows describe the approach. A dot means level ground, a question mark marks an unsurveyed margin, 1–3 mark measured soil cuts, F marks a dirt fill and T marks a timber footing.

When the existing surface chart contains observations near the selected footprint, `surroundings` adds a north-up 13 × 13 sample centered on the first plot, two blocks per step. Its columns run west to east. Lowercase base-36 digits give the height above the lowest sampled terrain, capped at `z` for 35 or more blocks. The chart’s special map colors give `W` for water, `L` for lava or fire and `T` for canopy. Missing observations remain `?`. The server decodes at most nine cached tiles, without requesting new chunks or looking underneath the surface. This context can be stale. Only the surveyed choices can authorize earthwork.

A response must match the schema, request, session, world, agent and offered plot. The controller cannot add an excavation, issue a command or replace an approved preview. Waiting does not block the server thread. Movement of the surveyor invalidates the vote. Interruption cancels the ticket. A timeout, refusal, local launch or exhausted budget leaves the crew with its locally checked default. Earthwork requires fresh survival checks at each action. A failed approach can still stop construction.

## Design references and limits

The owner’s examples pair an offset roof with a strong ridge and use storage as part of the room. The generated family encodes a small set of buildable shapes. The interior pass plans from the completed room and the available materials. It can improve a home over several visits and must leave unrecognized furniture and containers alone.

The [Minecraft agent demonstration](https://github.com/rmalde/minecraft-agent) provided a useful example of separating a plan from execution and verifying steps. Its recorded route uses a selected seed and Peaceful difficulty. Neither its route nor its world assumptions are used here. Olympus keeps its existing survival placement, pickup, combat and navigation checks.

## Reproduction

Run the controller tests followed by `node controller/test/site-smoke.mjs` from the repository root. The latter connects a disposable Java server to a memory-only controller with a synthetic response stream. The model fixture votes against the cheapest split. Check the thirteen rows of `OFFLINE SURROUNDINGS`, two paid fills, 55 cuts, intact ridge and verified house receipts. This verifies the data path and resulting terrain, independently of the quality of a live model choice.
