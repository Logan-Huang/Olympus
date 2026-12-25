# Astra drawing language, version 2

Astra sends a named `SCHEM W D Name` header, one stroke per line and a final `END`. See [0052](DECISIONS/0052-astra-schematic-files.md) for the compact file variant. The internal drawing record can carry an optional `title`. An untitled record is `{"type":"drawing","width":W,"depth":D,"strokes":[...]}`. A stroke is one line of plain text with single spaces. Strokes run in order and later ones replace earlier ones. TypeScript (`controller/src/house-drawing.ts`) and Java (`AstraDrawing`) implement the same rules and run the same file of [golden vectors](../controller/test/fixtures/drawing-vectors.json).

`x` runs west to east (0..W-1), `z` north to south (0..D-1), `y` up. Layer `y=0` is the floor and lies flush with the surrounding ground, so people walk at `y=1`. A box is always two inclusive corners `x y z X Y Z`. Numbers are integers from -128 to 255.

## Version 1 stays as it is

A drawing in which every stroke is `block x y z X Y Z` with a version 1 block and no properties is read with the version 1 rules: same cells, same checks, nothing turned, hung or dropped. Everything below applies as soon as one stroke uses something newer.

## Grammar

```
stroke   = [shape] paint box
         | roof
         | "spiral" block block box
         | "part" name | "end"
         | "put" name x y z ["r0"|"r90"|"r180"|"r270"] ["mx"] ["mz"]
         | "repeat" n dx dy dz
         | "mirror" ("x"|"z") [from to]
shape    = "walls" | "hollow" | "frame" | "floor" | "ceiling" | "crenels" | "line"
         | "cylinder" | "tube" | "cone" | "dome" | "sphere" | "ball"
         | ("arch"|"vault") ("x"|"z") | "stairs_up" facing
paint    = block | ("mix"|"checker") block["*"1..9] {"," block["*"1..9]}   (2 to 6 blocks)
block    = "clear" | "air" | id [ "[" key "=" value {"," key "=" value} "]" ]
roof     = ( "gable" ("x"|"z") | "gambrel" ("x"|"z") | "shed" facing | "hip" | "pyramid" )
           ["o1"|"o2"|"o3"] STAIRS RIDGE [WALL] box        (WALL not for hip and pyramid)
facing   = "north" | "east" | "south" | "west"
name     = [a-z][a-z0-9_]{0,15}
```

`id` and the allowed `key=value` pairs come from `controller/src/blocks.json`. `clear` and `air` both carve. A stroke has at most 160 characters from `a-z 0-9 _ = , * [ ] -` and the space.

## Shapes, all fitted into their box

| Word | Result |
| --- | --- |
| none | solid box |
| `walls` | the four upright sides, full height |
| `hollow` | all six sides |
| `frame` | the twelve edges. Logs, pillars and chains without `axis` turn along their edge |
| `floor`, `ceiling` | only the lowest, only the highest layer of the box |
| `crenels` | every second column of the four sides, counted from both corners |
| `cylinder`, `tube` | upright round column, solid or one block thick |
| `cone`, `dome`, `sphere` | shells whose layers touch. `cone` points up, `dome` is open below. `ball` is a solid sphere |
| `arch x`, `vault x` | half cylinder lying along x with the round side up, solid or as a shell. `arch z clear` cuts a round gate through a wall |
| `line` | from corner to corner in any direction, every block touches the next |
| `stairs_up east` | a flight that climbs east from the low corner, one up per block, as wide as the box, with matching upside-down stairs below. It clears three blocks above every step, so draw it after the floors |
| `spiral SLAB POST` | needs a 3 x 3 box. Slabs climb clockwise around the post, half a block each, four blocks per turn. It clears its box. The last step is level with a floor in layer Y |

Round shapes with stairs and no `facing` turn them towards the middle.

## Roofs

The box has the outline of the walls below, `y` is the layer on top of the walls, `Y` is the highest layer the roof may use. A roof that reaches `Y` ends flat in RIDGE. `oN` lets it hang N blocks over on every side, one layer lower per block, outside the box.

- `gable x`: ridge along x. `gambrel x`: stairs on the outer half, then RIDGE slabs at half pitch. `shed east`: one slope that rises to the east. `hip` and `pyramid`: all four sides rise.
- STAIRS are turned towards the ridge. Corner shapes form in the game. Under each course lies the same stair upside down, so the roof holds together. STAIRS may also be a full block (stepped roof) or a slab (half pitch).
- RIDGE closes a one block wide top. WALL fills the open ends (gable, gambrel) or the high side and the two ends (shed) in the wall plane.
- The upside-down course and WALL only go into cells without a block. The roof leaves everything else inside alone.

## Orientation

- Two-cell blocks name the lower half or the foot: a door, bed or tall flower writes its other half itself. A box of two cells in that direction means the same single door or bed.
- `facing` is the direction of climb for stairs, the way you walk in for a door, the head for a bed, the front for chests and furnaces and the side away from the wall for ladders, wall torches, signs and trapdoors.
- Without `facing` or `hanging`, doors, beds, ladders, torches, lanterns, chests and furnaces look for the wall, floor or ceiling that suits them.

## Reuse

- `part NAME` … `end` records strokes in their own coordinates from 0 0 0. `put` places it: turned clockwise first (`r90` turns north into east), then mirrored (`mx` swaps east and west, `mz` north and south), then moved so that the low corner of its box lands on `x y z`. A part may `put` earlier parts, at most four levels deep. `mirror`, `part` and `end` cannot stand inside a part.
- `repeat 3 4 0 0` draws the previous stroke three more times, each time 4 further east. A second `repeat` right after it repeats the whole row. Up to three in a row.
- `mirror x` copies the western half onto the eastern half, `mirror z` the northern onto the southern. `mirror x 10 50` does it for columns 10 to 50.
- `mix a*3,b,c` picks a block per cell from a fixed hash of its position. `checker a,b` alternates.

Facings, axes, hinges and left or right halves turn and flip with their part.

## Limits, checked before anything is drawn

| | `house` | `studio` | `section` |
| --- | ---: | ---: | ---: |
| Sides | 5..15 | 7..128 | 3..128 |
| Layers | 14 | 96 | 96 |
| Blocks | 1,024 | 262,144 | 262,144 |
| Strokes | 128 | 512 | 512 |
| Cell writes | 65,536 | 8,388,608 | 8,388,608 |
| Placed strokes (after `put` and `repeat`) | 4,096 | 65,536 | 65,536 |

At most 32 parts.

## Review

`issues` reject a drawing, `notes` list what was put right, `advice` is worth a repair but no reason to refuse. Each has a `code`, a `text` written by Olympus and, where it applies, a stroke number (from 1) and a local cell.

| Issue | Meaning |
| --- | --- |
| `size` `strokes` `syntax` | the drawing or a stroke does not follow the grammar |
| `block` `property` `material` | unknown block, property it does not have, material that is not offered |
| `part` | unknown, unfinished, empty or too deep part, `repeat` without a stroke |
| `outside` | more than half of a stroke lies outside the plot |
| `work` `budget` `empty` | too many writes, too many blocks, nothing left |
| `floating` | a piece without a chain of faces to the ground. Torches, lanterns, carpets and plants hold nothing |
| `gravity` | sand, gravel or concrete powder over air |
| `support` | a door without a floor, a ladder without a wall |
| `half` | half a door, bed or tall flower |
| `door` | a door with no room to stand on one side |
| `entrance` `interior` | no way in from the plot edge, fewer than four covered floor cells within reach |
| `doorway` | a passage the caller asked for is closed |

Notes: `sorted` (corners swapped), `clipped` (at most half of a stroke cut off at the plot edge), `turned`, `hung`, `mounted` (torch to wall torch), `dropped` (a decoration with no holder), `soil` (dirt laid under a plant on open ground), `buried` (paths, fields, grass, mycelium and nylium with a block on top become dirt or netherrack, as they would in the game). Farmland needs a crop on it or water within four blocks. Bare dry farmland turns back into dirt, so the crew lays dirt there.

Advice: `dark` (four or more cells of a room where monsters could appear, with a cell where a torch can stand), `storey` (a room of twelve or more covered floor cells nobody can reach), `chest` (a lid that cannot open).

`night` lists the same dark places on flat roofs, terraces and yards. It stands apart from `advice`, because the crew can light them after the building is done and they are no reason to ask Astra again.

Walking follows the game: two free blocks, three where you step up, one block up or down per step, slabs and stairs at half height, ladders up and down. Wooden doors, gates and trapdoors over a ladder open. Fences, walls and panes stop you.

## What the schematic holds

Cells are written as `minecraft:id[key=value,...]` with sorted keys and only the properties the drawing decides. Stair corners and the connections of fences, panes and walls are left out, the game forms them. In version 2 an untouched cell in layer 0 is `minecraft:structure_void`, so the ground stays. Every other empty cell is air.

## Where it runs

`controller/src/house-drawing.ts` is the entry for the controller and the desktop, `AstraDrawing` for the server. Both know nothing but the table `controller/src/blocks.json`. `controller/test/fixtures/drawing-vectors.json` holds the golden drawings with their cells, corrections and refusals. The controller test and `AstraDrawingTest` run the same file. `example-results.json` beside it holds the results of the finished designs in `controller/src/examples`. `AstraDesignTest` also reads every form of every block in the table with the game's registry and runs all accepted drawings through the crew's plan. After a wanted change to the language or an example, write both files anew with `OLYMPUS_WRITE_VECTORS=1 node --test build/test/drawing.test.js` in `controller` (after `npm run build`) and read the difference.

On the server a drawing is reviewed on the worker of the blueprint library, never on the server thread. The file becomes a blueprint only when the crew can place and supply every block. Otherwise the message is the first reason, one plain sentence.
