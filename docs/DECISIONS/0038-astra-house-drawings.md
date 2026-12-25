# 0038 · Astra draws houses from the survey

Accepted December 22, 2026. Supersedes the house voting and generated Studio concept paths in [0037](0037-astra-studio.md) and [0015](0015-surveyed-house-design.md). Existing grants and launch consent still apply. [0048](0048-drawing-language.md) replaces the stroke form, limits and palette given below. They still hold for drawings that use only the old form.

[0052](0052-astra-schematic-files.md) updates the response format, file handling and Studio limits.

## Decision

A style vote could only choose geometry Olympus had already generated. In one observed founding survey the only option was rustic. New houses require a GPT-6.3 Astra drawing. The model receives a measured site and resources and authors the floor, exterior, openings, interior and roof. Olympus supplies no style choices, random seed, kit, room layout or example shape.

* For founding, growth and ordinary house orders, Java reserves the choice of site. It sends a north-up 13 × 13 map of previously observed heights and hazards at stride two, nearby resource counts, dominant timber, permitted materials, gatherable materials, building stock, home count and portal request. Stock belongs to the surveyed crew. Available sources are estimates. A stock-only material has a hard quantity limit.
* An authenticated desktop design message can add an owner brief to the selected resident's survey for a preview. Studio also supports a signed-in standalone account. An attached Studio plot adds relative map data, surface counts, bounds, locally supported block names and available building stock from nearby residents. With no attached area the design is a generic draft. No world coordinates, raw chunks or other chat are added to house requests.
* The only new model result is a closed drawing containing width, depth and 4–96 ordered cuboids. Each stroke is a block identifier and two inclusive local corners. Later strokes replace earlier cells and air removes them. The automatic envelope is 5–11 blocks per side, 9 high, 384 occupied cells and 6,000 cell writes. Studio accepts 7–64 per side, 32 high, 32,768 occupied cells and 262,144 writes. The palette is deliberately limited to supported simple states.
* The controller checks the design grant, schema, bounds, support connectivity and accessible covered space. Java rechecks the automatic drawing, stock and recipe feasibility off the game thread before saving an exact schematic with a server-generated name. Studio checks the actual returned cells against the attached plot and exports the drawing for review. Neither path adds missing pieces. Construction still uses ordinary survival inventory, interactions, protection checks, task cancellation and the schematic journal.
* Missing grants, failed inference, inaccessible rooms and invalid materials leave a new house unstarted. Automatic work retries with backoff. Requests for a preview never authorize construction. Saved orders, existing imports, manual export examples and technical builds keep their own paths. Historical offline smoke scenarios exercise the original builders explicitly. A regular launch without a grant waits for Astra.

## Consequences

This adds a model dependency for new automatic houses. A locally observed source does not prove a reachable supply at scale. Structural review cannot predict every path, threat or change in the world. Test with the [offline bridge and exact-cell fixtures](../TESTING.md#astra-house-drawings) before measuring live provider quality.
