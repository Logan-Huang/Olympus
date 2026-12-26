# Design Studio schematics

Open **Design studio**, choose a design and click **Export .schem**. The file contains the selected design at its current dimensions, including the foundation, grounds, building and interior blocks. Export works offline once the design is available. It sends no command to a game server.

Under **Open a finished example**, pick any number of houses to compare. Use **Back to** followed by your design's name below the preview to return to your drawing, brief and footprint. For an unnamed draft, choose **Back to my design**. Browsing uses no Astra requests and leaves undo and redo intact. Reopening the app loads your own work. A map selection only returns within the same world and session.

### Surveyed hillsides

In **Design studio**, select a mapped build area. A saved drawing can fit inside a larger marked plot. On uneven dry ground, the house outline, low paths and gardens determine where the ground meets the building. Studio searches for a floor that balances uphill excavation against downhill fill. It grades outward up to ten columns inside the chosen area, with one-block steps where possible and two-block risers where needed. Allow extra space on steep sides. If there is no room, move the center or choose a wider dry plot.

**On terrain** shows these paid blocks and the remaining observed surface. Counts for cut and fill are estimates based on the survey. **House only** shows the original drawing. **Export site .schem**, materials and **Review survival build** include the grading even when viewing the house alone. Remove the area to export just the original design. The site file contains explicit air for cuts, blocks for new ground and surface cover, and structure void for untouched ground. A grass target requires real spread or the actual block. No buried material is known from the map. Water, unknown surfaces and existing structures can limit the usable area.

Builders and haulers meet at the center of the house floor. On a hillside, that can be several blocks above the lowest fill. Builders work up from the bottom of dirt columns. They can enter a narrow gap when they see a safe landing and carry enough dirt to climb back out. They leave designated air spaces open.

Reviewing the site in Projects locks this order to the selected center and surveyed bottom layer. If the observed ground changes, review again. A site file is specific to that terrain. Do not manually import it at another location expecting the slope to be recalculated.

On desktop, the app saves to the operating system's **Downloads** folder and displays the destination. For example, a second export of the same design produces `Olympus-Foxglove-Keep-2.schem` while preserving the first file. The save action accepts no path and refuses a linked Downloads folder. The browser preview requests a download using the browser's own download settings.

Open the file in a tool that supports **Sponge schematic v3** and the Java 26.4 block registry. Unoccupied interior cells are air. Generated verges can also contain structure voids that leave the ground untouched. If you use an editor to place it, review the bounds and air handling in a separate test world first. Older readers can lack newer block names and states.

**On terrain** uses the mapped surface. Olympus estimates ground height at visible grass and flowers. For drawings without a graded site, a drop warning shows how far dry ground falls below the floor when a shallow footing cannot span the gap. Changing plots keeps the last drawing visible for comparison. The house stays at its original size.

For a grass block, the crew can place dirt and extend a temporary dirt bridge from nearby grass. Workers continue other placements during growth and remove their links during cleanup. Only actual grass passes final verification. An isolated lawn requires a supplied grass block or a worker with Silk Touch.

The editor keeps up to 24 revisions. Export is local. Generation uses the connected ChatGPT plan and its usage limits.

## Generated house designs

In **Design studio**, describe the building and choose **Generate .schem**. Specify the rooms, circulation, storage, architectural details and materials you want. GPT-6.3 Astra uses xhigh reasoning to design the blocks and name the build. Olympus writes a Sponge v3 file, checks the result and leaves the previous preview available if validation fails. The elapsed timer includes checks and repairs. You can switch tabs while the request runs. The whole design has up to fifteen minutes. Choose **Export .schem** to save it or **Review survival build** to check feasibility.

For a site-specific design, select an explored area on the map or attach a center in Studio. Astra receives 13 × 13 relative surface samples, terrain limits, resource observations and counts of nearby building supplies. The request includes no absolute coordinates or raw chunks. The brief can contain up to 2,000 characters. The survey shares the overall request limit. A generic draft without a site is also possible using a [connected profile](PROVIDERS.md#interactive-chatgpt-plan), even while the server is stopped.

Studio drawings support 7–128 blocks per side, 96 layers and 262,144 placements. Large standalone drafts without a survey or material offer can use a compact palette and offsets within a 7–120 block footprint. This format allows up to 118 layers, 1,048,576 total cells, 50,000 occupied cells and 22,500 compressed bytes over the bridge. See [Astra schematic files](DECISIONS/0052-astra-schematic-files.md).

## Inspect a saved house

Choose **Projects → Building planner → View .schem** and pick a library entry or open a file from disk. The viewer reads the palette and every occupied coordinate from the file. It preserves explicit states such as stair shapes, door hinges, log axes and bed halves. Drag to rotate, scroll to zoom and move **Through layer** to see inside. Closing the viewer leaves the editable draft, saved files and server preview unchanged.

The desktop viewer uses the installed Minecraft Java 26.4 client's block artwork when available. Open the texture count for the generated surfaces and simplified models in the current view. The count measures material layers, so a single block can have separate top, bottom and side layers. Studio supplies the lighting, background terrain and fixed plant tints. Animated textures, entity artwork and specialized shapes can differ from the game. Without the client tiles the viewer labels the generated materials.

The local reader supports Studio-style gzip Sponge v3 files with vanilla block states and empty entity lists. Limits are 8 MiB compressed, 4 MiB unpacked, 120 × 120 blocks, 118 blocks high, 1,048,576 cells, 50,000 occupied blocks, 4,096 palette entries and 256 rendered material layers. The viewer ignores untouched slope markers when rendering and counting blocks. This inspection does not check survival feasibility.

## From Studio to a crew build

**Preview in Projects** sends the exact Studio schematic to the survival reader. Review its bill of materials and proposed footprint. **Build preview** authorizes workers. For an attached area, confirm the intended center and floor level. Agents still need to travel to the site, gather materials and place the blocks. The preview cannot reserve supplies or guarantee a clear path.

Automatic founding, expansion and ordinary orders use a smaller [Astra drawing](DECISIONS/0038-astra-house-drawings.md) based on the crew's own survey. They wait for a valid drawing. Existing projects retain their saved plans. Technical structures keep their separate parameter checks.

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
