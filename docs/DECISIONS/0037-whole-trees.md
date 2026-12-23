# 0037 · Whole trees, and a list of the unfinished ones

December 22, 2026 · Implemented locally

A worker stopped cutting when its order was full, when its pack was full, when something else came up, or when the rest of the tree was not in one straight column. In savanna that left acacia crowns hanging in the air. Nobody came back, because the only memory of the tree was in that worker's current job.

## Decision

**A tree is connected wood.** `TreeShape` decides which logs in view belong to the tree being cut. Trunks bend and fork at any height, so ownership follows wood that touches, up to 160 logs, 7 blocks to each side and 34 up. Wood that stands on its own foot is another tree. Wood that is joined to boards, or runs low and sideways without leaves, is somebody's work. A worker cuts to the end of the tree even when the order is already full, looks from more than one side, and climbs with its own steps.

**An unfinished tree goes on a list.** `Treetops` keeps the trees that were begun and still stand, and `TreeBook` saves them with the world in `olympus-trees.json`. A page holds only cells that a worker saw or cut. It is a place to go and look again, never permission to break what stands there now. The list has at most 64 trees, and a page is dropped after ten game days. A damaged file is left alone and the crew starts with an empty list.

**The one who began goes first.** After 300 ticks any idle, fed and healthy worker within 64 blocks may finish the tree, in daylight, and never more than a quarter of the crew. A wood order takes a leftover of the same wood nearby before it starts a new tree. After a visit that cut nothing the pause before the next one gets longer, from 200 ticks up to three game days, so a crown nobody can reach costs little.

**A crown without a trunk is recognized by eye.** `Crown` looks at a few hanging logs. They count as hanging only if a worker sees air all the way down to the ground and nothing built touches them. If the ground is out of sight, somebody goes for a closer look at most once a day. Otherwise nobody acts.

**Other jobs take whole trees too.** Clearing a building site works from the top of the tree down, limbs included. A worker who cuts a trunk to climb down, or a branch to pass, puts what is left on the same list (`TreeRest`). A crew that wants more builders waits up to 900 ticks for somebody in the middle of a tree.

## What stays protected

Logs in a building, in another site's reserved yard or on protected ground are never cut for this. Limbs over a reserved yard wait until the yard is released. A trunk that touches woodwork is cut only where the shape is certain, so fewer trees come down whole beside a house.

The houses of a natural village stand on bare log posts, and a wild crown may hang over them. Leaves nearby are therefore no proof of a tree. A log counts as somebody's post when the worker sees boards, stairs, slabs, glass, panes, walls, beds, doors, fences or banners beside it, when a visible block of stone or clay rests on top of it, when a log lies across the top in a wood whose trees grow every log upright, or when eaves block the view of its top. Clay beside a trunk proves nothing, because wooded badlands are made of it. A single log lying in a flower bed still looks like a stump.

## Consequences

- One new file in the world folder. Older worlds need no conversion, and an older build ignores the file.
- Workers spend more time per tree and bring home more wood than was asked for.
- Trees with roots or aerial trunks that spread wider than the limits, above all mangroves, are still left standing in part.
