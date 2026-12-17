# Importing a survival shelter

In the desktop use **Projects** or issue commands from the server console. The server reads only simple filenames in `server/run/config/olympus-blueprints` under the current installation. Create that folder if needed. Use letters, numbers, hyphens and underscores, starting with a letter or number, up to 48 characters before the lower-case extension. File and folder links are refused.

```text
olympus preview starter.schem
olympus project
olympus build Atlas Hermes Athena
```

Wait for **preview ready** before choosing Build. The accepted plan is held in memory. Replacing the file on disk cannot change it. Starting a new import invalidates the previous selection, including on a failed read. Imported data is parsed on a separate worker. There is no world access in the importer. No resources are supplied.

For a procedural preview, use `olympus design 5 5 oak 1`. The arguments are width, depth, wood species and clockwise quarter turns from north (0–3). Choose `olympus build Atlas Hermes Athena` to commit the preview. The ordinary `base` command starts a separate flexible starter design and clears the preview.

**Physical construction** currently supports widths 3–7 and depths 4–7 measured facing into the entrance, in all four orientations. A light must be in the door column. Other admitted shapes are preview-only. The foreman owns the door column, the other two agents work outward on either side. Crew members gather and craft their own allocation, then verify the exact per-worker material requirements before starting the structure. In a mixed forest manual staging may be needed to match a selected wood species. Failed projects leave stations and partial work in place. Inspect the reported deficit and each inventory before issuing another order.

After a restart `olympus project` reports the last recorded construction without restarting cancelled work. For a missing block, bring a worker with a spare original material within reach and issue `olympus repair Atlas x y z` using absolute coordinates. Only previously verified placement cells qualify. Normal placement, line of sight and protection rules remain in force. Repairing a door uses the lower cell. Replacing a different existing block requires human intervention.

## Preparing a file

Crop the selection to the outside of a rectangular shelter. Omit the ground and use a zero origin. Width and depth must each be 3–16 blocks with at least two interior floor cells. Height must be exactly three blocks.

- Fill both perimeter layers with wooden planks, except for one closed, unpowered wooden door away from the corners. Include both matching door halves. The plan counts one item. Facing and hinge are checked for consistency and determined during physical placement.
- Cover the entire top layer with planks. Leave the interior empty except for an optional standing torch on the bottom layer. Use `minecraft:` IDs and wood species supported by `CraftPlan`.
- Omit entities, block entities, ticks, biome data, thumbnails, extra regions, offsets and custom tags. Unknown fields and unsupported palette entries fail even when unused. Standard names and author metadata are discarded.

## Supported encodings

| File | Accepted subset and upstream references |
| --- | --- |
| `.json` | Strict UTF-8 up to 48 KiB. Version 1 object with `version`, `width`, `depth` and `blocks`. Each entry has integer `x`, `y`, `z`, an unqualified item such as `oak_planks` and a lower-case `role` of `wall`, `roof`, `door` or `light`. Use only the lower door cell. |
| `.nbt` | Raw or gzip Java structure with one palette and local integer positions. Missing interior cells count as air. Checked against [Java Edition 26.4](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4) server methods `StructureTemplate.save` and `NbtUtils.writeBlockState`. Both [current and legacy palette keys](https://github.com/sakura-ryoko/malilib/blob/26.4/src/main/java/fi/dy/masa/malilib/util/game/BlockUtils.java#L34-L37) work. |
| `.schem` | Gzip Sponge [v2](https://github.com/SpongePowered/Schematic-Specification/blob/master/versions/schematic-2.md) with a direct root, `PaletteMax` and `BlockData`, or [v3](https://github.com/SpongePowered/Schematic-Specification/blob/master/versions/schematic-3.md) with nested `Schematic.Blocks.Data`. Use a dense local palette indexed from zero and canonical VarInts. |
| `.litematic` | Gzip [Litematica v5–7](https://github.com/sakura-ryoko/litematica/blob/26.4/src/main/java/fi/dy/masa/litematica/schematic/LitematicaSchematic.java#L1335-L1401), subversion 0 or 1, one positive-size region at zero. The [block container](https://github.com/sakura-ryoko/litematica/blob/26.4/src/main/java/fi/dy/masa/litematica/schematic/container/LitematicaBlockStateContainer.java) uses [packed longs](https://github.com/sakura-ryoko/litematica/blob/26.4/src/main/java/fi/dy/masa/litematica/schematic/container/LitematicaBitArray.java#L96-L110). |

For NBT-based formats use a regular file of at most 128 KiB, with at most 512 KiB of expanded data, 256 palette entries and Minecraft data version 1519–5136. Gzip must have a single member with standard flags or an optional filename. The reader also bounds NBT nesting, strings, tags and collections. Exporters with additional metadata may need a stripped selection.

## Test files

With JDK 25, run these from the repository root. On Windows use `gradlew.bat`. The helper creates a **new** directory and refuses to overwrite existing files.

```sh
./gradlew :server:test --tests dev.olympus.server.StructureImportTest
java -cp server/build/classes/java/test dev.olympus.server.StructureFixtures server/build/import-examples
```

All four examples represent the same 3 × 4 oak shelter with 30 planks, one door and one torch. Tests compare the decoded plans, materials and placement dependencies and exercise malformed or hostile input. Fixtures are generated in test code and never ship in the mod.
