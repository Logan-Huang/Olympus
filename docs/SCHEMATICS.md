# Design Studio schematics

Open **Design studio**, choose a design and click **Export .schem**. The file contains the selected design at its current dimensions, including the foundation, grounds, building and interior blocks. Export works offline once the design is available. It sends no command to a game server.

On desktop, the app saves to the operating system's **Downloads** folder and displays the destination. For example, a second export of the same design produces `Olympus-Foxglove-Keep-2.schem` while preserving the first file. The save action accepts no path and refuses a linked Downloads folder. The browser preview requests a download using the browser's own download settings.

Open the file in a tool that supports **Sponge schematic v3** and the Java 26.4 block registry. Unoccupied interior cells are air. Generated verges can also contain structure voids that leave the ground untouched. If you use an editor to place it, review the bounds and air handling in a separate test world first. Older readers can lack newer block names and states.

The local editor has no generation or export count limit. A 24-entry undo history limits memory use. File-size and input checks, survival import bounds and the owner's launch allowance for ChatGPT requests remain in force.

## Generated house designs

In **Projects → Building planner**, write up to 512 characters and press Enter. The local designer uses the current plot, timber and finishes unless the brief changes them. With no plot selected it starts at 19 × 34. Both dimensions can range from 7 to 64 blocks within the selected map area. The draft opens directly in Design studio, where you can adjust it or export it. Generating a draft makes no model request, library write or server request.

With a build area selected, **Generate house** creates a new design for that plot every time. The brief picks the archetype: castle or keep, tower house, cottage, manor, longhouse, chalet or courtyard house. It can also name roofs such as hip, mansard, gambrel, cross gable or flat with a parapet. Other cues include towers, storeys, L, T, U and courtyard plans, battlements, gatehouses, dormers, balconies, porches, arcades, banners and ivy. Named wall and roof materials and timber still apply. Details left open are varied for each design, and large plots are divided into separate wings, towers, courts and outbuildings. Facades project in depth. They have a sloped plinth, string courses between storeys, hoods over windows, quoins and pilasters, and corbels under the eaves. Long elevations break into pavilions and cross-gabled bays. Castles and tower houses always get stone or slate roofs. Large plots get forecourt parterres, side gardens, a hedge or fence boundary, and an outbuilding yard. To reproduce a design, include its seed, for example “seed 4127”. Use **Reroll** to keep the concept and try another seed, or change **Archetype**, **Massing**, **Roof** and **Storeys** directly. Undo and redo cover each change.

Every room is furnished from closed kits. The brief can name an interior palette: rustic, cottage, coastal, royal, or modern for “modern”, “colourful” or “contemporary”. It can name a floor: boards, checkerboard, bordered, tiles or stripes. It can also name rooms: lounge, dining room, kitchen, library, bar, workshop, garden room or bedroom. **Interior** and **Floors** change these directly. The rooms get patterned floors, lights and pieces such as L-shaped sofas, long tables, a bar, book walls, planters and a pool. The main room always has a feature piece. Every design has a bed that can be reached on foot. Outbuildings face an open, paved yard, and inner walls have doorways between rooms. A design that fails its bed, door or path checks is never shown or exported. The Studio gives the reason and shows the survival frame instead. See [ADR 0028](DECISIONS/0028-studio-interiors.md).

**Show survival frame** switches to the simpler hall. **Export .schem** saves the selected design. **Review survival build** is a separate action that copies the selected design to the blueprint library for review in Projects. Check the site, materials and crew before confirming construction.

Choose **Designer → GPT-6.3 Astra** with a connected profile. **Generate house** uses a [standalone Studio draft](DECISIONS/0037-astra-studio.md) when the server is stopped or running locally. An active plan uses its assigned designer even before residents join. Astra receives the brief, size, timber, materials, palette preferences and, when space permits, the previous concept code. Attaching an explored plot adds 13 × 13 north-up relative surface samples spanning at least 25 × 25 blocks. Absolute coordinates and raw chunks stay local. It chooses the interior palette, floor and rooms from the same closed lists. ChatGPT usage limits apply. Design-only launches have no Olympus request count limit. If Astra is selected and the controller is connecting or the allowance is spent, Studio shows the reason. You can switch to **Local designer**. If a submitted request fails or returns an unusable reply, Studio labels the local result and explains why. See [ADR 0024](DECISIONS/0024-studio-concepts.md).

With **Generate house**, try “base with Nether portal”, “library with enchanting table” or “base with tons of storage”. Furnished plots reserve a 4 × 5 obsidian frame with a clear 2 × 3 opening, an enchanting table with 15 shelves and a clear gap, or 24 barrels for large storage requests. Regular storage requests reserve 12 barrels. Light the frame after construction. Furnishing requests can be combined. If a design cannot fit them, choose a bigger plot or a roomier layout. The exact survival materials must still be obtained.

On an attached map the desktop fits the design around the selected center, keeping known water, ice, lava and height changes greater than three blocks outside the foundation. It needs at least a 7 × 7 dry rectangle. Sparse observations can miss hazards. Survey and survival checks still apply. Empty yard cells use air. A recessed edge and unused space around the fitted building use `structure_void` to leave the landscape alone. Existing exports and commissioned projects keep their original block lists.

## Inspect a saved house

Choose **Projects → Building planner → View .schem** and pick a library entry or open a file from disk. The viewer reads the palette and every occupied coordinate from the file. It preserves explicit states such as stair shapes, door hinges, log axes and bed halves. Drag to rotate, scroll to zoom and move **Through layer** to see inside. Closing the viewer leaves the editable draft, saved files and server preview unchanged.

The desktop viewer uses the installed Minecraft Java 26.4 client's block artwork when available. Open the texture count for the generated surfaces and simplified models in the current view. The count measures material layers, so a single block can have separate top, bottom and side layers. Studio supplies the lighting, background terrain and fixed plant tints. Animated textures, entity artwork and specialized shapes can differ from the game. Without the client tiles the viewer labels the generated materials.

The local reader supports Studio-style gzip Sponge v3 files with vanilla block states and empty entity lists. Limits are 8 MiB compressed, 4 MiB unpacked, 120 × 120 blocks, 118 blocks high, 1,048,576 cells, 50,000 occupied blocks, 4,096 palette entries and 256 rendered material layers. The viewer ignores untouched slope markers when rendering and counting blocks. This inspection does not check survival feasibility.

## From Studio to a crew build

**Projects → Open Design studio** opens the estate editor. Use the Survival row to view a buildable version with the current palette and wing. Choose the scale before ordering. Both pages use Studio 3D. Projects also offers Isometric for individual layers and verified placements.

| Progression | Scale | Architectural features |
| --- | --- | --- |
| Early | Cottage, 7 × 7 | Three clear blocks of central headroom, grille windows, timber lintels and a steep crown |
| Middle | Gallery, 11 × 7 | Offset bays, sheltered porch, flue, projecting lights and optional glazing |
| Late | Manor, 15 × 9 | Long open hall, stepped ridge, dormers, deeper entry and matching stone roof courses if both roofers can afford them |

**Preview in Projects** sends the edition, its specified timber and automatic orientation. The generator plans a house, floor, rooms, porch and garden together. Projects shows the build order and the planned finishes. The crew pays for the structure, then works through the fitting and planting jobs with materials it can actually gather. A finished frame can still have outstanding fittings. Builders report missing species instead of swapping wood. The full-size estate, its larger grounds and ornamental towers remain available via **Full estate**. **Export .schem** saves the visible design. Importing that file is a separate workflow.

On a launch with an Astra design allowance, choose an assigned designer, enter a brief, and optionally choose **Include a map area**. Enter the center X and Z of a discovered area. The owner can inspect the sample count. The provider receives the typed brief, alias, preferences and a 13 × 13 grid covering at least 25 × 25 blocks and expanding for larger plots. Heights are relative and unknown cells remain unknown. The app keeps absolute map coordinates local. Do not type sensitive information in a brief.

**Design … with Astra** requests a Studio edition for Projects. To explore a new idea in the editor without changing the current project, use **Generate house**. Keep Studio open for the result. You can export it or use **Preview in Projects** when ready.

Check **Projects → Build preview** to authorize workers. If the sampled center was known and dry, the confirmation offers a local meeting point. The three workers must be on the ground within 96 blocks. They walk there and survey for a door within 16 horizontal blocks and six vertical blocks of the point. Clear the checkbox to survey near the leader. The build may decline if the approach, clearances, claims or terrain fail. A separate site review can use another plan request to select among measured plots before work begins. The mod rechecks every placement.

## Import into survival

**Projects → Import and review** accepts any Sponge, structure or Litematica file up to 8 MiB. Small shelters and timber houses that match the [strict shapes](IMPORTS.md) use their tuned builders. Everything else, including an exported Studio estate, uses the [general survival builder](IMPORTS.md#any-other-schematic). Projects shows a **Survival feasibility** report with the blocks that can't be built in survival, the materials to supply and an effort estimate. Exact imports keep their materials and direction. The general builder expects a clear, level site. See [terrain decisions](EXPERT_BUILDING.md) for slope limits.

Builders check for the nearest placement they can pay for and reach before walking. They can craft from their packs or a reachable bench, extend a paid pillar for the next course and share a step if two workers get trapped. A worker at a safe break between placements can repair blast damage and resume the same assignment. The crew still checks each placement and removes temporary supports.

## Mountain chalet

Select **Mountain chalet** from the style menu or describe an alpine house. Hightrail Chalet uses a 19 × 19 footprint. The gabled timber frame stays level. A glazed end faces the valley, individual stone and timber piers support the frame, and a stepped terrace and uphill entrance follow the grade. Hearth, Tide and Briar change the roof and interior palette.

The initial hillside is an illustration. **Fit terrain** uses only the crew’s recorded Overworld sightings. Choose ground rising 2–12 blocks, with at least 48 observed columns and sightings near both ends. The planner checks four directions, rejects observed trees, construction, fluids and reserved areas, and checks the trail and roof limits. Dim cells use estimated elevations. Inspect gaps, clearance, footings and access before using a file. Coordinates label the minimum corner at one block above the lowest surface.

**Show terrain** affects only the preview. Neither the grass nor the rock in that overlay appears in the materials list or the schematic. Ignore air if placing a study with an external tool in a separate creative world. The survival crew still uses the smaller plans and work-area checks in **Projects**.

## Format and limits

The exporter follows the [Sponge v3 specification](https://github.com/SpongePowered/Schematic-Specification/blob/master/versions/schematic-3.md). A gzip stream holds a big-endian NBT document with an unnamed root and a nested `Schematic` compound. Its version is 3. The pinned Java 26.4 server reports `world_version` 5136 in `version.json`, used here as `DataVersion`.

The offset is zero. Width runs along X, height along Y and length along Z. Palette index zero represents air. Each block state includes the vanilla namespace and any supplied properties. Palette indices use VarInts in X, then Z, then Y order. The file includes the design name and omits chat, prompts, player data, inventories, biomes and custom block entity data. A decorative container, for example, supplies only its block state.

The writer accepts positive integral dimensions up to 256 on each axis, up to 1,048,576 cells and up to 4,096 distinct states including air. It rejects duplicate coordinates, invalid property syntax and blocks outside the declared bounds. Native saving also checks the layout, palette indices and bounded payload before compression. Exact game registry validation runs in the developer check below.

## Developer checks

After the normal [test prerequisites](TESTING.md) and installation of desktop dependencies, run these from the repository root. Windows uses `gradlew.bat`.

```sh
npm --prefix desktop test
cargo test --manifest-path desktop/src-tauri/Cargo.toml --locked schematic::tests
./gradlew :server:extractLibraries
node desktop/test/minecraft/verify.ts
```

The Node tests decode the compressed file independently, including Unicode metadata and palette indices above 127. The native tests cover gzip, filename restrictions, collisions and malformed input. The JDK 25 check generates a matrix of 162 briefs, reads each file with Minecraft's own NBT reader and verifies the version, every state and every coordinate against the input plan. This starts no world. Temporary files are removed when the check finishes.

To include exported files, append their paths to the last command. Additional files receive the same registry and structural checks. Coordinate comparisons require the source plan and run on the generated cases.

The verifier follows face-connected blocks from the foundation. It loads vanilla block tags and calls Minecraft's `canSurvive` for every non-air block using a read-only snapshot. It also checks support under falling blocks and matching halves of doors, beds and tall flowers. The check assumes a solid floor directly beneath the schematic, including under pond gravel. It does not simulate later block updates, fluid movement or editor behavior.

## Gallery and reproducibility

Open the [studio controls](../desktop/README.md#design-studio) and select the values below. The fourth dimension in the table is the count of occupied cells. It includes the grounds, plant halves and other multi-cell objects. To regenerate all three exports from the checkout after installing desktop dependencies, run `node scripts/export-designs.mjs` with Node 24.15+. The script replaces the three generated files under `distribution/dist/Schematics`.

| Plan | Width × depth × height | Blocks | Theme | Skyline | Facade | Tower | Garden | Seed |
| --- | --- | ---: | --- | --- | --- | --- | --- | ---: |
| Verdigris Hall | 53 × 43 × 40 | 17,263 | Tide | Grand | Clock | Right | Rose | 827 |
| Wisteria Court | 53 × 43 × 42 | 17,126 | Briar | Twin | Rose window | Left | Lavender | 3289 |
| Foxglove Keep | 53 × 43 × 34 | 17,082 | Hearth | Country | Timber | Right | Meadow | 7155 |

The gallery covers three possible results of one procedural manor family. See the [design references and scope](DECISIONS/0007-design-studio.md). No downloaded build or Minecraft texture is included.

## Fit terrain

Open an Overworld snapshot or a running world with recent map observations. Select **Fit terrain**. Inspect the suggested plot or enter a center X and Z manually. The diagram shows the measured ground and dim estimates. The stone base follows the surface and the front steps use the estimated grade along its north edge. The center is for the garden rectangle, excluding steps.

The study needs 48 distinct natural surface observations and at most six blocks of relief. It rejects known fluids, common construction blocks, recorded buildings, storage and protected areas in or next to the footprint as described by the safety margin for steps. It cannot see hidden gaps, verify every obstacle or guarantee a buildable site. Coordinates at the bottom of the preview show the northwest lower corner including steps. An export uses local coordinates. Preserve underlying higher terrain when using external tools, as the stepped underside includes air. Keep the study open until export. **Remove foundation** restores the flat design.

The development check on a captured seed 1 frame at center 132, 158 used 585 measured ground columns at Y 68–70. The resulting 18,584 occupied cells passed the same checks as the gallery. The remaining 1,694 garden columns were estimates. No live terrain was edited.
