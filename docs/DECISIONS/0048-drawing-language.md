# 0048 · A drawing language with shapes, states and parts

December 24, 2026 · Implemented locally. Extends the drawing in [0038](0038-astra-house-drawings.md). The language itself is described in [Astra's drawing language](../ASTRA_DRAWING.md).

## Decision

A drawing was a list of cuboids from 56 plain blocks. It could not name a stair that faces a ridge, a hanging lantern or a door, and 96 strokes were used up by one furnished house. The wire form stays `{type, width, depth, strokes}`. Only what a stroke may say has grown.

* Strokes name any block of the shared table with its states, shapes, roofs that turn their own stairs, and parts that are placed again with turns, mirrors and repeats. Everything is a closed grammar over whole numbers. Nothing a model writes is ever evaluated.
* The cells and copies a drawing asks for are counted before the first cell is touched, with fixed limits for a house, a Studio design and a section of a megabase. Parts name only earlier parts, at most four levels deep. Every review pass visits each cell a fixed number of times.
* A drawing whose strokes all have the old form and the old size keeps the old rules to the letter. Saved designs mean what they meant.
* The review puts small things right and says so: a torch goes to the wall, a lantern without a holder is taken out. It never adds a wall, floor or way in. What it refuses, it refuses with a code, a sentence and a cell.
* TypeScript and Java hold the rules twice, because the desktop and controller must show the same result without a server and the server must not trust them. One file of golden drawings is run by both test suites and compares every cell, note and refusal.

## Consequences

A change to the language needs both sides and a new golden file. Light, walking and support follow the game closely but not completely: water, redstone and creatures are not looked at. The review knows nothing about the site, the stock or the crew. Those checks stay with the survey and the crew's plan.
