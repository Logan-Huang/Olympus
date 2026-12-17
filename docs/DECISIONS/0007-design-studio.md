# ADR 0007 · Agent-designed schematics

## Decision

Large architectural projects start with an original parametric building system in [Design studio](../../desktop/src/studio/Studio.tsx). The architect uses the player’s local model assignment. The model receives a short brief, a roster slot and a closed list of architectural choices. Known requirements constrain its JSON response. An offline keyword pass and manual controls can make the same choices. The application shows the source of each revision. A numeric seed keeps masonry, planting and roof variation repeatable.

The layout uses the following design principles.

* A primary tower or paired silhouette makes the entrance and gathering hall recognizable from a distance. [Blockwerk’s Royal City](https://blockwerkmc.de/en/builds/medieval-royal-city/) was a reference for grouping towers, roof colors and smaller wings.
* The projecting gables, dormers and deep eaves use overlapping volumes. [The Ashen Hearth](https://www.planetminecraft.com/project/the-ashen-hearth-ultimate-medieval-survival-house/) was a reference for roof pitch and how the roof meets a timber facade.
* A restrained color ramp varies the roofs and transitions rough foundation stone to dressed masonry. See [WesterosCraft’s gradient guide](https://westeroscraft.com/docs/building/fundamentals/gradients).

All coordinates, patterns and preview materials are generated here. The app downloads no designs or textures. The left-hand plan mirrors directional states, including door hinges. The garden, stairs, lamps, furnishings and roofline are occupied positions in the same data used by the renderer, material list and [Sponge writer](../SCHEMATICS.md). WebGL 2 renders original textures, simplified shapes, shadow and light approximations. The sky, surrounding grass plane, distant forest and sunlight are preview scenery.

## Terrain

A terrain study takes a frozen copy of the current map. A bounded search looks for an area with a high number of ground sightings. The user can change the center. Only recognized natural surfaces count. Estimated elevations propagate from the nearest observations by grid distance. The underside conforms to the measured or estimated surface while the terrace stays level. The front flight extends to the north. The exported file omits the world ID, location and observations. Terrain and maps do not enter inference. No study is construction approval.

## Execution boundary

The Studio vocabulary describes one family of elaborate manors. It cannot design arbitrary machinery or reproduce a supplied structure. Validation runs against all 162 categorical combinations, using one seed per combination. Rerolls remain subject to possible geometry and visual issues. A successful file check does not establish that a third-party editor or subsequent game updates will preserve every state.

A house built by players requires safe reachable positions, ingredients, recipes, tools and actual verified interactions for every step. The independent [survival builder](0006-building-and-settlement.md) currently handles bounded timber designs including the 15 × 9 lodge. Neither a model nor an export can bypass those checks. The most valuable extension is a physically tested construction sequence for a complete furnished bay, including glazing, access and safe removal of scaffolding.
