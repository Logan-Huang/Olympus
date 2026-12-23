# How the crew picks a building site

The [Studio survival scales](SCHEMATICS.md#from-studio-to-a-crew-build) share the same ground checks. A new settlement with more than ten available residents starts with the 7 × 7 Hearth family. In a Studio district later house orders expand to galleries and a manor. Each survey can ask the assigned designer to choose a feasible plot. An autonomous order also allows changes to the family and mirrored wing within the chosen scale. A hand-picked design retains its geometry. A local owner can use the **Survey within 16 blocks** option to choose the meeting point for a Studio preview.

## Plan a palette before gathering

A gallery can reserve a full cobblestone or cobbled deepslate roof even with empty packs. The preview shows the stair and slab bill. Each side earns its stone through ordinary inventory and mining. The roofers check recipe batches and keep the two pitches consistent. An unavailable commissioned material must be supplied. For uncommissioned houses, both sides compare actual surpluses for a full roof, matching verges or just eaves. They retain timber where neither side can pay. Exact imported plans keep their original bill.

A separate shift inspects the floor and the approach to each fixture. On a 7 × 7 cottage or 11 × 7 gallery the crew can fit a bedside shelf, built-in work area, pantry, furnace and storage chest. They fit boards over exposed soil by digging and replacing one safe tile at a time. A checked inlay requires three spare red and three spare white wool after the bed. The emergency shelter has only two indoor cells and may keep its pantry or stove outside. Occupied rooms and scarce wool can delay furnishing. See the [settlement decisions](DECISIONS/0014-towns-and-surface-map.md).

## Review a measured site

On an Astra design launch, new settlement homes and generated house orders request a design after the survey. An interrupted automatic survey can repeat once. The planner sees the door orientation and rows of measured heights and support options. It can choose among feasible shifts or splits between dirt and timber. The server checks the selected option before passing it to the crew. An explicit commission fixes the style. An automatic cottage can change its trim and gable arrangement within the same measured envelope. See [what the model receives](DECISIONS/0015-surveyed-house-design.md).

A small shift can save a lot of digging. In one flat-world trial, three grass blocks rose along the back wall. The crew found three feasible placements, moved the yard one block and finished the lit shelter with all three blocks still standing. In another trial, one mound supplied the dirt for a nearby depression. They kept that site and leveled the two spots.

Sometimes the ground is not what the survey saw. A cut can open a cave, or the planned level can turn out to be stone. When a cut has failed after every retry, a crew that has placed nothing yet gives the site up and surveys again. After the second such site it moves to other ground. So does a crew whose survey found no room at all. Once a home stands, the new place lies within 20 blocks of one, because the survey turns down every plot beyond that.

Open **Projects** during construction. Once a surveyor has selected a site, the diagram shows the front door at the bottom. The strip outside is the crew's work yard. Read the compass above the plan for the actual direction in the world. A minus marks a cut, a plus marks soil fill and a timber mark indicates a footing. The totals describe planned work. Use the verified placement count to track construction. A historical building may have no survey diagram.

## What counts as a good site

| Situation | What the crew weighs |
| --- | --- |
| Ground already fits | Keep the grade. A clear, correctly aligned site at the starting position can win immediately. |
| A grassy shelf or hollow | Compare a shift against cutting up to three observed soil blocks in a column. Reuse dirt or pay for supports in shallow dips. Terrain can intersect up to 30% of the schematic placements. |
| A house on a shallow slope | Test an adjoining elevation if visible. Up to twelve planks may support low points inside the footprint. Exposed edges and the approach favor timber when both materials work. |
| Another house along a street | Check recorded buildings for separation and alignment. An expansion can change orientation and keep a lane between entrances. |
| Deep drop, blocked approach, leaves underfoot or uncertain support | Reject unsuitable ground. The crew can try another viewpoint. It can also stop without finding a site. |

These are local decisions based on the crew's observations. The first surveyor to settle on a valid choice leads the job. The crew cannot see the whole mountain. It checks the yard, protection and headroom as well as the walls. Exact imports keep their approved orientation and palette. The crew may grade a bank for them but cannot add new timber supports to an exact plan. The overlap fraction uses the original placement count. Each planned cell inside the bank counts once. Work in empty space, dirt fills and the approach yard still cost real labor without inflating the fraction. A 40-block plan permits 12 intersecting positions. The thirteenth fails. A survey can still go out of date if a player changes the site.

### Meeting the founding crew

An optional local `config/olympus-site.txt` contains the current save's `olympus-world-id` and one Overworld meeting point as four space-separated fields, `UUID X Y Z`. It only guides an unstarted first home. The crew walks in and checks possible entrance positions within 16 horizontal blocks and six blocks of elevation. A wrong world ID, malformed values or a previous build receipt prevents use. Removing the file before launch restores free site choice.

A supplied foreman can start the central strip and footings of a generated house while helpers gather. Helpers keep their own bill. Explicit roof commissions and exact imports retain their checks before starting. The work can still stop on a newly blocked route or material shortage.

### Finding a clearing

A gallery surveyor compares the ground already seen around each possible next viewpoint. Contiguous, level ground with headroom scores higher than a thin strip beside water. Each worker reports the number of sites checked and viewpoints visited. Counts include rotations, shifts and different proposed floor heights. When nobody finds a site, the last surveyor reports the most frequent reason for rejecting candidates.

An 11 × 7 gallery needs the full footprint and two clear rows across its front. The workbench, furnace and their approach use only the middle five positions of the next row. Both outside corners can retain trees. In the stocked coastal test Hermes found a single suitable opening after comparing 1,060 placements. The crew built all 262 cells in 3,670 server ticks and left six nearby trees and the shoreline intact.

## Build a larger home

The 11 × 7 house gives the crew a projecting entrance, two covered galleries and inset side windows. This is a survival interpretation of overhangs and roofed passages in [Minecraft Education’s medieval building guide](https://education.minecraft.net/lessonsupportfiles/3682889507005467-Learning%20Activity%20Guide%20Quest%20Become%20a%20Master%20Medieval%20Builder.pdf#page=7). In **Projects**, rotate the preview to inspect the two side eaves. **Hide roof** reveals the interior, including the masonry lining when present.

New 7 × 7 homes and 11 × 7 galleries leave **three clear blocks** above the interior floor before furniture. Walk through the two-block door and look up. The beams frame the walls and the solid ceiling starts one block above the door. In the rustic 7 × 7, windows look through both gables and timber posts frame the entrance. The projecting porches and outside roof edges on a gallery stay lower. The compact emergency shelter, smaller plans, watchtower, forest lodge and exact imports keep their own geometry.

* The **medieval** roof rises to a continuous central cap. **Nordic** and **gothic** add ridge finials. **Rustic** clips the ends. **Fantasy** uses unequal gallery depths. **Japanese** lifts the eave corners. **Greek** has two pediments. **Modern** uses a stepped fascia.
* The preview starts with two timbers. The workers select the closest materials in their packs and favor contrasting faces when several species are available. A single species is sufficient.
* A worker with surplus plain cobblestone or cobbled deepslate can replace whole runs of sills or the full six-block chimney stack. Each worker budgets their own inventory and sets aside eight pieces of each stone type before choosing the finish. The plan still works in timber. The chimney is decorative.
* The outside end posts provide a climbing route. Once a door jamb stands, the helper beside it can fit the lintel over the door. Both roofers build the ceiling inward from the side walls, working from the last solid strip. They reverse direction to tile the slopes and descend from the lower outside edges. These homes have one habitable level.

The crew needs clear working space in front of the house, safe ground and headroom. A large gallery can fail a survey that a compact house would pass. A completed preview or a clear-looking map is insufficient evidence of a feasible site.

### What the server has verified

In the [disposable server tests](TESTING.md), three builders started with 192 birch logs and three torches between them. The crew had to craft and place the parts, close the front door and get off the roof safely. The tests measured clearance before furnishing. Later checks supplied separate raw materials for furniture and spare stock for deposits.

| Raised home, phase 64 | Verified result | Server ticks |
| --- | --- | ---: |
| Nordic with the higher gable | 280 placements, 47 posts, 15 windows and 28 three-high interior positions | 4,122 |
| Gothic with the higher gable | 283 placements, 57 posts, 15 windows and 27 three-high interior positions | 4,119 |
| Rustic, `-PgallerySeven=true` | 148 placements and three clear blocks over all 25 interior floor tiles | 2,620 |
| Medieval, `-PsharedHome=true` | 262 placements, clearance checked at 27 positions, then 11 furnishings and two chest deposits | 4,894 |
| Medieval, `-PgalleryContinue=true` | Stopped after the rear wall, light and door. The resumed crew completed 262 placements. | 4,021 |

A separate phase 18 test started with empty inventories on a flat plot with a shallow dip and stands of oak. Run `:server:smokeArchitecture -PhouseStyle=rustic -PentranceReturn=true -PfastProbe=true` to repeat it. The crew cut its own timber, installed a footing, built the entrance and stopped at five verified placements. After resuming, the crew finished all 149 placements in 5,417 server ticks total. The probe checked six windows, 20 upright posts, 28 stairs, seven slab caps, all 25 interior clearances and a safe descent. This house needed a separate lighting pass.

The new 11 × 7 Nordic and Gothic gables rise to Y +6. The front post carries through the last full course below the finial. The rear gable uses a panel there to keep each carpenter's timber requirement within a stack. Existing drawings keep their original outlines. Both trials used 192 birch logs and three torches across the crew. Each finished with 28 stairs, 32 bottom slabs and three lights.

The earlier trials below used the previous low ceiling. Their timings and material counts apply to that design. Gathering enough wood in a generated forest remains a separate challenge.

| Trial | Result | Server ticks |
| --- | --- | ---: |
| Medieval with 32 extra cobblestone per builder | 262 placements including 24 stone, 17 lattice windows and three torches | 3,223 |
| Nordic with timber only | 248 placements including 28 stairs and 32 slabs | 3,219 |
| Medieval with the left builder’s logs in the foreman’s pack | Foreman took over the left wall and roof. All 262 placements verified. | 4,520 |

## Connect a pair of buildings

With **Civilization** active, queue an expansion from Projects. A clear site across from an existing doorway is a good candidate. The storage yard at a starter can face a new home, or a second large wing can face the first. A pair of 11 × 7 galleries with six blocks of open ground between doors spans 20 blocks from back wall to back wall. Each wing keeps its own entrance and construction receipt.

* The newest house must face a completed neighbor. One building must be a gallery or lodge. The gap can be six to nine blocks, with a sideways offset of up to two blocks. A bend near each entrance leaves the workshop and chest positions open.
* The route can follow a single change of elevation near the midpoint. Each approach must already meet its doorstep. The worker leaves larger changes in grade alone.
* A worker first walks the route and inspects both doors. The return trip needs clear dirt or grass and a shovel. A builder without a suitable shovel can make one from timber at a visible table. Existing path tiles can remain.
* With two spare torches, twelve cobblestone or twelve cobbled deepslate and visible grass or dirt beside both approaches, the worker can add two low stone edges and light them. Four stones go into the edges. The builder keeps at least eight.

The crew makes one attempt for the newest pair while the queue is empty. A crowded or protected site can prevent the work. A completed house receipt alone cannot guarantee a route. A clear site alongside the road can still win when an opposing plot requires costly grading.

## Why these checks exist

* **Make the roof legible.** Grian's [roof lesson](https://www.youtube.com/watch?v=u9mJcQ79AQ8) and [roof design collection](https://www.youtube.com/watch?v=WM3gvdO1C-s) focus on roof form. In Olympus the imported gable has a central ridge, supported courses, inward-facing stairs and optional slab caps. Hide the roof or step through the layers to review the frame and windows.
* **Plan the neighborhood.** Grian's [village transformation](https://www.youtube.com/watch?v=F4HPp9Xbxbc) treats a settlement as a connected project. [Raeyzeus's building advice](https://www.minecraft.net/en-us/article/raeyzeus-top-5-building-tips) discusses planning with a frame and leaving space. Our expansion rules look at the next frontage and the spaces between houses. They don't grade buildings for artistic merit.
* **Keep the hillside readable.** Minecraft's [landscaping guide](https://www.minecraft.net/en-us/article/tutorial--tips-for-landscaping-and-terraforming) and [structure guide](https://www.minecraft.net/en-us/article/how-structure-your-build) informed the decision to compare shifts, footings and modest ground work before breaking soil. The spending limits and scores are Olympus choices.
* **Make a machine prove itself.** Mumbo Jumbo's [circuit overview](https://www.youtube.com/watch?v=33t-5x70BGI) and [redstone troubleshooting](https://www.youtube.com/watch?v=IZ69TnEVnNM) motivate testing individual components. Minecraft's [hidden door tutorial](https://www.minecraft.net/en-us/article/how-build-hidden-doors) also highlights orientation and testing. The [smelter](ENGINEERING.md) now loads and empties its own barrel to verify both lamp transitions before attaching the furnace.

These references informed the design through published descriptions and articles. The survival behaviors are explicitly programmed and tested. No creator's world or schematic was used.

## Bring your own design

Use **Projects → Import and review**. Choose a [supported file](IMPORTS.md), review the materials and confirm **Preview blueprint**. The framed materials table uses the same assignments as the server. The leader builds the entrance column and handles extra footings. The two helpers split the remaining columns and roof. Finished parts can be replaced by [supported ingredients](IMPORTS.md#test-files) when the worker has the recipe inputs and access to a table.

Choose **Build preview** only when you want work to start. It requires a separate confirmation. Gather three idle, healthy workers in the Overworld within 24 blocks of the leader. Surveying and acquiring materials take time. Check the reported worker and shortage before trying again. If a build is interrupted, inspect placed blocks and any terrain changes in person.
