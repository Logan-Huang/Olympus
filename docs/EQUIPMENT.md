# Armor, shields and beds

## Equip an agent

Run `/olympus equip Atlas` with management permission while Atlas is online and standing safely. The agent needs the gear in the hotbar or regular inventory. This is a single request. Repeat it when a piece breaks or fresh gear arrives.

- Atlas fills empty slots in order of chest, legs, head, feet and offhand. Any occupied slot stays untouched, even if the inventory holds a stronger piece. Only a shield goes into the offhand.
- Candidates must be single, undamaged vanilla items with their default components. The agent leaves renamed, enchanted, trimmed, dyed and other customized gear alone. An armor piece needs a positive armor modifier for its slot.
- During autonomous survival and death recovery the agent can also put on plain gear with remaining durability. It prefers more remaining durability when the defensive modifiers match. The explicit equip request still requires undamaged gear.
- For each armor slot, Atlas compares armor points, then toughness, knockback resistance and maximum durability. The earliest inventory slot wins exact ties. This allows a choice between several pieces without trying them on.
- A bare inventory screen, empty cursor and empty crafting grid are required. The skill declines while riding, using an item, sleeping, airborne or on fire. With no eligible item for an empty slot, it reports a failed request and makes no moves.

Each server tick permits one shift-click for armor or one offhand swap for a shield. The skill checks the server menu, all item counts and components, the cursor and the equipped item. A changed inventory or an unconfirmed click stops the task. A full pack is fine because each move frees its source slot.

Use `/olympus stop Atlas` to interrupt. Completed moves stay in place. After `/olympus resume Atlas`, a new equip command evaluates the current inventory. Shield use in danger remains a separate defensive behavior.

## Sleep

Use `/olympus sleep Atlas <x> <y> <z>` with the coordinates of either half of a visible Overworld bed. Both halves must be intact, unoccupied, visible and permitted. The agent approaches the bed, frees the main hand if possible, checks the bed's current sleep rules and right-clicks within reach. Normal restrictions apply, including nearby threats, the sleeping-player threshold and the chance that a bed interaction sets a respawn point.

Stopping the task sends the normal leave-bed input. The agent's connection confirms the position Minecraft reports after getting up so later interactions work. The server chooses the exit position. A normal wake after the sleep window closes counts as success. An early wake, rejected use or timeout fails the task.

## Elytra

An `end_city` raid brings the elytra home in the bag, with the chestplate still worn. Equip never moves an elytra on its own: it fills only empty armor slots, and its upgrades replace only leather, copper and iron.

- **Swap for a flight.** A flight planner calls `Elytra.wear(true)`. With an empty cursor and the agent standing in the plain inventory screen, one ordinary swap click moves the least-worn usable elytra into the chest slot. The chestplate lands in the selected hotbar slot.
- **Swap back for a fight.** `Elytra.wear(false)` puts the best carried chestplate, ranked by armor value, back on in the same way.
- **Check before planning.** `Elytra.available` reports a worn or carried elytra that can still glide. Vanilla stops gliding at one durability point left. `Elytra.durability` gives the glide durability remaining. Gliding itself belongs to the flight skill.
- **Repair.** At an anvil, each phantom membrane mends a quarter of the elytra's durability; `Elytra.membranesToMend` counts how many it needs. Membranes come from phantoms, for example through a mob-drop order. Mending repairs it from experience; a Mending book comes from a librarian (`mending`). No anvil job exists yet.

## Elytra and rockets

A flight uses the worker's own elytra and rockets. On the ground, before takeoff, one ordinary inventory swap click moves the elytra into the chest slot. After landing, the same click puts back the carried chestplate with the most armor. Damaged and enchanted elytras and chestplates are fine. Renamed or otherwise customized wings, wings with Curse of Binding and wings one point from breaking are left alone. An elytra wears about one point per 20 ticks of gliding. The worker sets out only when the remaining durability covers the whole trip with a margin, and lands early if it stops doing so. Only plain rockets without firework stars are used. The shortest-burning stack goes into the main hand and stays there after landing. Rockets are never crafted for a flight.

## Verification

With JDK 25 and the [test prerequisites](TESTING.md), run `./gradlew :server:test :server:smokeEquipment` from the repository root. The same tasks work with `gradlew.bat` on Windows. Phase 15 creates a disposable authenticated, loopback-only flat world. Only the separate smoke mod supplies equipment, a bed, a simulated inventory change and the initial night clock.

On macOS with Minecraft 26.4, Atlas selected a diamond chestplate from full storage, kept the occupied offhand and ignored customized and damaged items. The probe stopped after one move, changed a pending helmet after resumption and checked that a fresh request was required. It verified four worn armor pieces, a shield, preserved inventory and empty cursor. It also checked daytime refusal, bed occupancy, cancellation, re-entry and vanilla dawn. Server events confirmed each outcome. This fixture checks server state. Human-client appearance and multiplayer sleep thresholds still need separate observation.

Run `./gradlew :server:smokeFlight :server:smokeGlide` (phases 151 and 152) for flight. They cover a 330-block rocket flight and return over a ridge, a landing pad closed by fences during the approach, an owner stop in mid-flight, a rocketless glide from a 60-block tower and a worn elytra that must land early. The smoke mod alone supplies the elytra, rockets and chestplate and applies the wear. `-PflightTrials=FLAT,STOP` runs a subset.
