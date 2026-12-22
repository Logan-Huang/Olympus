# Importing a survival shelter

In the desktop use **Projects** or issue commands from the server console. The server reads only simple filenames in `server/run/config/olympus-blueprints` under the current installation. Create that folder if needed. Use letters, numbers, hyphens and underscores, starting with a letter or number, up to 48 characters before the lower-case extension. File and folder links are refused.

```text
olympus preview starter.schem
olympus project
olympus build Atlas Hermes Athena
```

Wait for **preview ready** before choosing Build. The accepted plan is held in memory. Replacing the file on disk cannot change it. Starting a new import invalidates the previous selection, including on a failed read. Imported data is parsed on a separate worker. There is no world access in the importer. No resources are supplied.

For a procedural preview, use `olympus design 5 5 oak 1`. The arguments are width, depth, wood species and clockwise quarter turns from north (0–3). Choose `olympus build Atlas Hermes Athena` to commit the preview. The ordinary `base` command starts a separate flexible starter design and clears the preview.

**Physical construction** supports starter shelters 3–7 wide and 4–7 deep, plus the framed houses described below. Measurements are taken facing into the entrance. All four directions work. A starter light must be in the door column. Other admitted starter layouts are preview-only.

The foreman owns the door column and any extra footings. With the entrance on the north edge, the second worker builds west of the entrance and the third builds east, including the ridge above the ceiling. These assignments rotate with the plan. Each worker checks their own inventory before the crew starts placing the structure. Failed projects leave terrain work, crafted parts, stations and any partial construction in place. Inspect the reported deficit and each inventory before issuing another order.

After a restart `olympus project` reports the last recorded construction without restarting cancelled work. For a missing block, bring a worker with a spare original material within reach and issue `olympus repair Atlas x y z` using absolute coordinates. Only previously verified placement cells qualify. Normal placement, line of sight and protection rules remain in force. Repairing a door uses the lower cell. Replacing a different existing block requires human intervention.

## Any other schematic

A file that is not one of the shapes below still previews. The server reads it as a general schematic and shows a **Survival feasibility** report in Projects instead of refusing it.

- **Formats.** Sponge `.schem` versions 1–3, structure `.nbt` and multi-region `.litematic` files are accepted. Each file can be up to 8 MiB on disk and 48 MiB unpacked, at most 512 blocks wide or long and 384 high. Every block in the 26.4 registry is recognized. Air, structure voids and empty regions are skipped.
- **What the report says.** Every block is listed as buildable from gathered materials, needing supplies, or not buildable in survival. Bedrock, command blocks, barriers, portals, spawners, infested blocks and other creative-only blocks are not buildable. Chorus plants and tall seagrass only grow, so they are skipped too. Skipped blocks stay empty. Entities are ignored. Chests and other containers are placed empty, and signs are placed blank. The report also gives the materials, which of them the crew can gather or craft, and an effort estimate in worker-minutes.
- **Substitutions.** Nothing is swapped automatically. To replace a skipped or hard-to-get block, run `olympus substitute <block> <replacement>` with plain block names, for example `olympus substitute bedrock stone`. Then preview again. The substitution changes the plan's fingerprint, so an earlier approval does not carry over.
- **Building.** Choose **Build preview** in Projects and tick the builders in the confirmation, or run `olympus hallcrew Atlas+Hermes+Athena` (optionally followed by `x y z` for the center of the footprint at ground level). The general builder accepts one to fifteen distinct workers. They must be free, on the ground and within 96 blocks.
- **How the crew builds.** Each worker places blocks only from their own inventory, by looking at a face and clicking, and checks every placement against the plan. Workers clear the site with tools and collect the drops. They lay foundations first, then build bottom-up, with attached blocks after their supports, doors and gates last and water after the walls. Doors and gates wait until every other solid block is placed, so nobody is shut out of the interior. Workers climb on dirt pillars and may step from a pillar onto the build, a roof for example, when a route leads back down. Where a log's direction needs a face that the plan leaves empty, a worker places temporary dirt there. Pillars and temporary faces are broken again and their drops collected before the job finishes. Inside the site, workers share what they have seen and plan short routes over it, through doorways and over slabs, stairs and chests. Cells nobody has seen are never used for planning. Workers step out of cells that are still to be built, wait for a teammate standing where a block goes, and climb down from a roof before fetching more materials. Each worker fetches only its share of what is left, so a small forest is enough for a small house. Crafting tables the crew sets up beside the site are taken down with the pillars at the end.
- **What the crew can source.** Logs, cobblestone, sand, dirt and white wool can be gathered. A worker without dirt for pillars digs it outside the site. The crew can craft from the server's recipes and smelt stone, glass and charcoal. Stock other supplies in the workers' inventories or accessible settlement storage. The report and project status name missing items. Water is poured from a bucket filled at visible water. Keep existing lawn cells where possible. For each missing grass block, supply a grass block harvested with Silk Touch.
- **Studio furnishings.** The crew installs shutters and opens them to the planned position, hangs a chandelier from the ceiling down, and adds plants to pots. One worker can set a pot and another bring the matching flower. Shovels shape paths on dirt or grass. A preview with supplied materials still needs those items before the crew can finish.
- **Stripped wood.** A worker can gather the exact species and craft the solid bark block from logs when needed. They place the wood on the specified axis and strip it in place with an axe. Without an axe they can make a workbench and a wooden axe. The stripped block must match before the job counts as finished.
- **Timber parts.** Workers account for parts already held or being crafted by the crew. They divide the remaining work into whole recipe batches for the exact wood species. A single oak door still takes six oak planks and leaves two spare doors. The schematic counts only the one door to install.
- **Restarts.** Placement receipts are saved in the world folder. After a restart, preview the same file and confirm the same crew again. The build resumes at its recorded origin and re-verifies every finished cell. A different build cannot overlap a saved site.

Large or enclosed builds can still stall if no worker can reach a cell. The project shows the first blocker. Stop the build with **Stop**, fix the cause, then preview and confirm again to resume.

## Preparing a file

Crop the selection to the outside of a rectangular shelter. Omit the ground and use a zero origin. Omit entities, block entities, ticks, biome data, thumbnails, extra regions, offsets and custom tags. Unknown fields and unsupported palette entries fail even when unused. Standard names and author metadata are discarded.

Use `minecraft:` block IDs in NBT formats. Include both matching halves of a closed, unpowered wooden door, with its lower half at height 0. The plan counts one item. Facing and hinge must be consistent between halves. Vanilla placement determines the final door orientation, hinge and connections between adjacent panes or fences.

### Starter shelter

Width and depth must each be 3–16 blocks with at least two interior floor cells. Height must be exactly three blocks.

- Fill both perimeter layers with wooden planks, except for one wooden door away from the corners.
- Cover the entire top layer with planks. Leave the interior empty except for an optional standing torch on the bottom layer. Crew members can gather wood and craft their allocation. A mixed forest may require staging the selected species.

### Timber frame with optional gable

Use `.schem`, `.nbt` or `.litematic`. Start from the generated `specimen.schem` below for a working 5 × 5 example. The facade must be 5 or 7 blocks wide with the door centered. Depth can be 5, 6 or 7 blocks. Keep the inside empty. Omit floors, lighting, furniture and overhangs.

| Height from door base | Allowed construction |
| --- | --- |
| 0 and 1 | Complete outside walls with vertical log or wood posts at all four corners on both layers. Fill the other positions with solid panels or more posts, leaving one doorway. |
| 1 | Optional clear or stained glass blocks and panes, tinted glass or wooden fence windows. Keep the position directly opposite the door solid. |
| 2 | Complete solid ceiling. Edge posts may continue through it. |
| 3–5 | Optional gable with a ridge running from front to back. Each layer must step in at least one more block from both sides. Every block needs full support directly underneath. Use panels, bottom slabs or straight bottom stairs with explicit facing toward the ridge. Keep stairs off the center line. |

A five-wide house can reach five blocks high and a seven-wide house can reach six. Crop off all empty top layers. Dry blocks only. Panels include planks, many types of stone and brick, terracotta and solid concrete. Posts include stripped variants. Both wooden and selected masonry stair and slab variants work. See [FramePalette](../server/src/main/java/dev/olympus/server/FramePalette.java) for the exact list. Unsupported materials, states and shapes fail preview.

**Stock the three workers individually.** The framed crew preserves the selected materials and uses carried supplies. Workers reserve finished pieces first, then can cut matching spare logs for planks, make matching wooden doors, stairs, slabs and fences, craft stone bricks from stone and make clear panes from glass. Supply sticks for fences and a visible, accessible crafting table for large recipes. Stage other pieces, including colored glass and masonry stairs, in finished form. Leave room for leftovers. No automatic search for rare materials or a particular tree species is included for framed imports. The site survey may add up to 12 plank footings. Check the project report for the first missing ingredient and worker.

## Supported encodings

| File | Accepted subset and upstream references |
| --- | --- |
| `.json` | Strict UTF-8 up to 48 KiB. Version 1 object with `version`, `width`, `depth` and `blocks`. Each entry has integer `x`, `y`, `z`, an unqualified item such as `oak_planks` and a lower-case `role` of `wall`, `roof`, `door` or `light`. Use only the lower door cell. |
| `.nbt` | Raw or gzip Java structure with one palette and local integer positions. Missing interior cells count as air. Checked against [Java Edition 26.4](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4) server methods `StructureTemplate.save` and `NbtUtils.writeBlockState`. Both [current and legacy palette keys](https://github.com/sakura-ryoko/malilib/blob/26.4/src/main/java/fi/dy/masa/malilib/util/game/BlockUtils.java#L34-L37) work. |
| `.schem` | Gzip Sponge [v2](https://github.com/SpongePowered/Schematic-Specification/blob/master/versions/schematic-2.md) with a direct root, `PaletteMax` and `BlockData`, or [v3](https://github.com/SpongePowered/Schematic-Specification/blob/master/versions/schematic-3.md) with nested `Schematic.Blocks.Data`. Use a dense local palette indexed from zero and canonical VarInts. |
| `.litematic` | Gzip [Litematica v5–7](https://github.com/sakura-ryoko/litematica/blob/26.4/src/main/java/fi/dy/masa/litematica/schematic/LitematicaSchematic.java#L1335-L1401), subversion 0 or 1, one positive-size region at zero. The [block container](https://github.com/sakura-ryoko/litematica/blob/26.4/src/main/java/fi/dy/masa/litematica/schematic/container/LitematicaBlockStateContainer.java) uses [packed longs](https://github.com/sakura-ryoko/litematica/blob/26.4/src/main/java/fi/dy/masa/litematica/schematic/container/LitematicaBitArray.java#L96-L110). |

For the strict shelter and frame shapes above, NBT-based formats use a regular file of at most 128 KiB, with at most 512 KiB of expanded data, 256 palette entries and Minecraft data version 1519–5136. Larger or different files fall through to the general reader described in [Any other schematic](#any-other-schematic). Gzip must have a single member with standard flags or an optional filename. The reader also bounds NBT nesting, strings, tags and collections. Exporters with additional metadata may need a stripped selection.

## Desktop packing list

Choose **Projects → Import and review** or use **Import file** offline. The app copies the file to the active installation's private library. A duplicate gets a numbered name. Choose **Preview file** to revisit a saved import. The server must approve the geometry. After that, **Build preview** opens a separate crew confirmation.

For a framed import, the materials table splits finished parts by role. These quantities come from the server's actual column and roof assignments. The dashboard tries arrangements of nearby idle workers and suggests the one with the most matching finished parts. It does not count hypothetical crafts. You can change assignments at confirmation. Extra footings depend on the survey. Recheck supplies after any partial job.

## Test files

With JDK 25, run these from the repository root. On Windows use `gradlew.bat`. The helper creates a **new** directory and refuses to overwrite existing files.

```sh
./gradlew :server:test --tests dev.olympus.server.StructureImportTest --tests dev.olympus.server.FramedImportTest
java -cp server/build/classes/java/test dev.olympus.server.StructureFixtures server/build/import-examples
```

The four starter examples represent the same 3 × 4 oak shelter with 30 planks, one door and one torch. For the fifth file, `specimen.schem`, the following finished parts cover a level site when building in the order `Atlas Hermes Athena`.

| Item | Atlas | Hermes | Athena |
| --- | ---: | ---: | ---: |
| Spruce door | 1 | 0 | 0 |
| Spruce logs | 0 | 6 | 6 |
| Stone bricks | 1 | 5 | 5 |
| Glass panes | 0 | 2 | 2 |
| Oak planks | 2 | 5 | 5 |
| Birch planks | 1 | 3 | 3 |
| Dark oak planks | 3 | 3 | 8 |
| Spruce stairs | 0 | 5 | 5 |
| Spruce slabs | 0 | 0 | 5 |
| **Total** | **8** | **29** | **39** |

To let Hermes craft the stairs and panes instead, replace his five stairs and two panes with three extra spruce logs and six glass blocks. Keep his six post logs and give him access to a crafting table.

Run `./gradlew :server:smokeImportHouse` in the isolated test environment to exercise a shortage, a fresh preview, normal crafting and all 76 placements. The test supplies stock and a workbench on a flat test world. It checks the resulting materials, roof direction and remaining stock. This test does not measure gathering from empty inventories or building on a slope. Fixtures are generated in test code and never ship in the mod.
