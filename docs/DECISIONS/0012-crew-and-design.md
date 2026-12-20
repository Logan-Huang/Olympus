# 0012 · Crew reports, survival planning and local block textures

Accepted December 18, 2026

## Decision

Use one explicit report per online AI for recognized equipment questions. Pick one speaker and reply privately. The reports count the backpack, offhand and worn slots once. A complete set requires all four different slots on one agent. Ignore human items, offline inventory and containers. This path works with inference disabled. Only signed, intentional chat and typed dashboard requests can enter the appropriate interaction paths. A separate opt-in sparring session binds one pair until the first hit, withdrawal, expiry or a failed safety check.

Keep survival decisions bounded and local. Rotate decision opportunities across the fifteen stable agent slots. Use the world's actual results to advance tasks, reassign reachable work or report a shortage. [Collaborating Action by Action](https://arxiv.org/html/2504.17950v1) motivates reducing coordination overhead as teams grow. A small report or verified placement is more useful here than asking all fifteen players to narrate a plan.

[Baritone's movement features](https://github.com/cabaletta/baritone/blob/master/FEATURES.md) and [builder workflow](https://deepwiki.com/cabaletta/baritone/5.1-builder-process) suggested short reachable steps, revisiting a route after failure and checking the inventory before a placement. Olympus retains its own server-side survival mechanics and visibility restrictions. See [field notes](0013-field-notes.md). [Java combat guidance](https://minecraft.wiki/w/Tutorial%3APvP_%28Java_Edition%29) informed timing and movement in isolated practice.

Keep house geometry typed. A design brief can select the supported family, wood, dimensions and orientation. The crew must pay for actual blocks. The gallery uses a projecting entry, recessed bays, timber posts, pitched eaves and optional stone trim. Use a lodge when the brief calls for a large group base. Existing commissioned plans retain their size. An explicit house order can start up to 96 blocks from either helper. If one helper starts farther than 24 blocks away, both approach the leader's reported location on foot before the survey. Failure to assemble stops the job. [Raeyzeus on building](https://www.minecraft.net/en-us/article/raeyzeus-top-5-building-tips) and [large builds](https://www.minecraft.net/es-mx/article/how-do-mega-builds) informed shape and scale choices.

The desktop can read individual 16 × 16 vanilla block and item tiles from a local Java Edition 26.4 installation. The command takes no user path, reads a bounded set of flat entries and returns decoded pixels in memory. No game assets go into Git, installers, models or network requests. Missing or unsupported tiles retain the generated fallback. See [building and sites](../EXPERT_BUILDING.md).

## Visual references

The following are visual notes from playback of the fourteen supplied posts. They are design references. Only a subset of these details fit the current survival vocabulary.

- [A lit vertical farm set into a large circular base](https://www.instagram.com/p/De2YHaphLAC/)
- [Rhythm and depth from stone buttresses against red hillside masonry](https://www.instagram.com/p/DcXP47LRy5s/)
- [A farm tower rising above wheat, wood framing and a stone base](https://www.instagram.com/p/DgFubJcibjK/)
- [Deep bridge arches linking cliffs and castles](https://www.instagram.com/p/Ddw2ov-gyVB/)
- [Spire silhouettes, a market awning rhythm and a gate framing a street](https://www.instagram.com/p/DfsqqP4x53l/)
- [Gothic cliff retaining details](https://www.instagram.com/p/DdNbVebKl-9/)
- [Warm window rows above a snowy cliff](https://www.instagram.com/p/Dc3gt9hNN12/)
- [A cluster of uneven roof heights and fields in a mountain valley](https://www.instagram.com/p/DeuACqgz6Ds/)
- [A reflective theater floor and red carpet landing](https://www.instagram.com/p/Dc58sxDT1gL/)
- [Repeated storage bays behind a deliberate entrance](https://www.instagram.com/p/DfvMRwuCcb9/)
- [A warm timber atrium and a bright tree as an underground focal point](https://www.instagram.com/p/Df4e4W1NzCE/)
- [Lanes, planting and contrasting fronts sharing a garden](https://www.instagram.com/p/DgNWC9LI6TA/)
- [Gradients and crenellations that break up long walls](https://www.instagram.com/p/Dgn2EHMi5_E/)
- [A fortress with projecting windows, towers and buttresses](https://www.instagram.com/p/DfHzJP2gBOC/)

## Consequences

The team can answer routine questions even with a local model offline. Unrecognized questions still need a name or a direct message. The typed families constrain the range of forms and materials. Large structures still need a safe approach, a suitable site, materials and a healthy crew. Bench reuse never proves ownership of abandoned tables. Only equipment and work actually observed in the running world count toward live progress.
