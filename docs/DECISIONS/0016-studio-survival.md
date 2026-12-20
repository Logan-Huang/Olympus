# 0016 · Design Studio editions in survival

Accepted December 18, 2026

## Context

The estate editor can combine thousands of decorative blocks, furniture and landscape features. A survival worker needs a reachable placement order, a way down from the roof, materials obtainable at the current stage and a way to recover an interrupted project. Replaying an exported volume or letting a model write arbitrary coordinates would lose those guarantees.

## Decision

The Studio Kit generates three timber editions of each theme with a left or right wing. Cottage, Gallery and Manor use 7 × 7, 11 × 7 and 15 × 9 footprints. The estate composer emits the scaled structure, rooms and planted approach together. The shared compiler writes compact layers and a companion fittings table for all 18 variants. Retain the first generation of layers to resume earlier projects without reinterpreting paid coordinates. Its check mode compares the complete output with the shipped plans. Java looks up an allowlisted edition and validates its rotated geometry, material families, support, lighting and placement receipts before accepting work. The owner can inspect the full estate or a furnished survival plan. Studio and Projects use the same orbit renderer. Projects builds its mesh from the server's actual plan, including material changes. The lower door placement implies the upper half. Isometric remains available for layer and receipt inspection.

A designer can select a theme, handedness, wood, orientation and bounded estate settings. The desktop chooses the survival scale. An approved launch can use the owner's assigned ChatGPT planner. A draft during construction has no authority to select a blueprint, even if the work finishes before the reply arrives. The inbox binds results to the request and world. A subsequent explicit preview and build order are separate actions. Local editing and export have no per-launch count. Validation, history size and the owner's inference grant are independent limits.

For a known dry center, the owner can request an approach near that point. Only the local typed build order contains the coordinates. The optional design context is a 13 × 13 chart sampled every two blocks from observed surfaces. After the crew arrives, [site review](0015-surveyed-house-design.md) offers surveyed plots with relative cut and fill costs. The game rechecks each proposed action and preserves unknown cells. Automatic settlement jobs can choose a matching edition at this stage. The planner cannot read hidden terrain or dispatch commands.

## Consequences

The 15 residents can begin with a cottage, then commission larger buildings. Autonomous plans can select observed local timber before commitment. Once a plan names a species, even accents and cuts require that species. A paid layer, storage withdrawal and delivery must all agree with the bill. Available stone, glazing, fuel and local crafting shape the other finishes. Observing a useful block can unlock it for design without crediting any items. The first affordable placements can precede the final timber delivery. The single design has multiple work stages. The floor replaces exposed soil before furniture. A completed structure and subsequent furnishing and [storage](0017-shared-storage.md) have separate evidence. A high-detail estate or mountain chalet remains an export. Changes to an edition require regeneration and receipt compatibility checks. See [testing](../TESTING.md#studio-survival-editions) and the [owner workflow](../SCHEMATICS.md#from-studio-to-a-crew-build).
