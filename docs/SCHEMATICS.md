# Design Studio schematics

Open **Design studio**, choose a design and click **Export .schem**. The file contains the selected design at its current dimensions, including the foundation, grounds, building and interior blocks. Export works offline once the design is available. It sends no command to a game server.

On desktop, the app saves to the operating system's **Downloads** folder and displays the destination. For example, a second export of the same design produces `Olympus-Foxglove-Keep-2.schem` while preserving the first file. The save action accepts no path and refuses a linked Downloads folder. The browser preview requests a download using the browser's own download settings.

Open the file in a tool that supports **Sponge schematic v3** and the Java 26.4 block registry. The file includes air throughout the unoccupied space inside the design bounds. If you use an editor to place it, review the bounds and air handling in a separate test world first. Older readers can lack newer block names and states.

Large Studio plans are for external tools. They do not enter the server's blueprint folder, start a building task or change [survival import limits](IMPORTS.md). The **Projects** view handles survival construction.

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
