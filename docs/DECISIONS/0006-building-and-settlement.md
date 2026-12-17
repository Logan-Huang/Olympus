# ADR 0006 · Physical construction and settlement history

Accepted for the private 0.2 release.

## Context

Models can suggest a building, but only a player looking from a legal position can establish suitability and interact with a block. A large plan can stall indefinitely if the builder cannot get onto the roof, walk back to the table or obtain one specific log species.

## Decision

The controller proposes a small typed design. The server checks the dimensions, style, wood and turn count and creates a deterministic block plan. A plan revision invalidates a late reply if an owner changes the selection. A proposal has no permission to build. The private desktop inbox is a separate bounded result channel scoped to the active world, with an opaque request ID for each reply. Public activity omits messages. Cancellation and shutdown clear pending work. A signed public chat message remains subject to the game's ordinary chat behavior.

The survey works on sight lines and a bounded per-tick budget. Four candidate directions are available for an automatic layout. Low cells require actual timber footings. Overhead clearance matters for roof access. The entrance needs an operating strip. The crew can approach the table from alternate surveyed positions. A protected area, unloaded view or unsafe route can still make the job impossible.

Each worker carries a subset of the plan and a corresponding bill of materials. The bill includes recipe yields and batches. Observed table use, inventory changes and placements determine progress. Posts serve as climbing steps during construction and remain in the finished structure. Stair direction, slab height, the ladder face and the door require specific survival interactions. The crew reports the actual local species in the project. A failed attempt never rolls inventory or the world back.

The current project and the 32 most recent finished houses have separate atomic journals. They record physical placement receipts. Neither journal grants permission to place blocks after a restart. Repairs require an observed target, proximity, protection checks and a carried replacement. New house authorization is session-only and capped at five starts. Stop and group cancellation discard outstanding starts. Completed and in-progress house footprints are excluded from timber gathering. Trees and unregistered buildings still need explicit protected zones when ownership is uncertain.

A shared wood sighting records the physical position of a confirmed pickup, even if the full order later fails. At most 16 distinct areas remain in memory for 6,000 ticks. Peers can walk to a report and then search again. A report never identifies hidden stock or authorizes a harvest. The dedicated scouts can search farther and a successful expedition attempts to walk back to its prior position.

## Consequences

New structure families need a validated geometry, material planner, viable work positions and physical server tests. The largest approved house is a 15 × 9 three-gabled lodge with up to 512 physical placements. The nine auxiliary jobs operate independently of the house repair journal. Neither the map nor a restored blueprint proves that every block is still present. There is no automatic repair of doors, stairs or ladders, no kingdom simulation and no general-purpose blueprint executor.
