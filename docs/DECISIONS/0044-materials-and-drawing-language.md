# 0044 · Materials that a civilization earns, and one way from an idea to a building

December 24, 2026 · Implemented locally. The language is decided in [0048](0048-drawing-language.md), the conversation with Astra in [0045](0045-conversation-with-the-architect.md).

Astra could build with a fixed list of 56 plain blocks. What the residents found changed nothing: quartz ore, gold or a cherry grove opened no new material, and a design could not name a stair, a lantern or a door that hangs the right way. Each part of the way from an idea to a building had its own list of blocks and its own limits.

## Decision

**One table of blocks.** `controller/src/blocks.json` lists every block a design may name with its item, family, shape and states. It is generated from the game's registry and a test fails when the two differ. The controller, the desktop and the server read the same file. No part keeps a list of its own.

**Families are discovered, once for everybody.** `families.json` groups the blocks and names the milestone of each family. A family is learned from what a resident has seen with its own eyes, carries, or found in an opened crew chest, or by standing in the Nether or the End. An ore or a single finished block is only a clue. The record `olympus-discoveries.json` lives with the world. Who found it and when goes to the desktop, where it was found never leaves the world folder, and none of it goes to a model.

**Three states that never mix.** Discovered: the civilization knows it. Obtainable: tools, recipes and places are there to make it. In stock: a known number lies in packs and crew chests. A discovery never credits stock. An automatic house is offered only what the crew can get or holds. A Studio design may also use what is only discovered, and the review then names what is missing.

**One way for every design.** A drawing is checked with the same rules by the controller, the desktop and the server, becomes a `.schem` file, gets a report for this crew and waits for the owner's word. Then ordinary residents gather, craft and place every block. A megabase takes the same way: a master plan first, one drawing for each section, one file with named sections and phases.

**Quality is advice.** `gradeDrawing` judges a sound drawing by its form, wall relief, materials, windows, roof edge, rooms, light and ways. It gives a number and at most six short hints. They may cost one more request to Astra and are shown to the owner. They never refuse a design, so a plain modern house stays possible.

**Examples that are tested.** `controller/src/examples` holds seven buildings and a city of fourteen sections, from 622 to 56,000 blocks. They teach Astra by example, serve as test drawings in both languages, and have to pass every check, including the grade.

## What stays closed

Nothing a model writes is executed or trusted. It names blocks of the table in a closed grammar with counted bounds, and the server checks the file again. No block is given, no unseen terrain is read, and no material becomes obtainable because a design wants it.

## Consequences

- A new game version needs a new table. The test names what changed.
- Two languages hold the drawing rules. The examples and golden drawings have to be run in both after every change.
- The grade sees shapes and numbers, not beauty. A dull building can score well, a daring one can lose points.
- A late design may be known, wanted and still far away. The report says which material is missing and why.

## Evidence

`controller/test/fixtures/astra-flow.mjs` plays the whole way with a stand-in for Astra and no provider. In its first complete run six residents built the cottage example. They started with iron tools, bread, one pair of shears and eight iron ingots, gathered and crafted the rest and laid it in 16,721 ticks, about 14 minutes at normal speed. Every cell matched what the TypeScript side had drawn. 12 of the 620 targets were earth that already lay there. The world was flat, without monsters, with raw material staged 32 to 70 blocks away. An answer by the real model has not been built yet.
