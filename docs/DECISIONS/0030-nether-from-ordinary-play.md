# 0030 · The Nether from ordinary play, and portals beside houses

Accepted December 21, 2026. Unit tested only. No part of this has run in a world yet.

The Nether jobs worked only when everything was already in view: a lit portal for `nether`, a lava pool and gravel for `nether_portal`, a portal for `blaze_rods`. In an ordinary world that is almost never true, so the crew never left the Overworld. Nobody went without being asked, and a house could not be ordered with a portal.

## Decision

**The jobs fetch what they lack.** `NetherJourney` runs `nether` and `nether_portal`, and `blaze_rods` uses it for the way out. It uses a lit portal in view, then a remembered one within 400 blocks, then makes one. `PortalKit` names what the pack lacks and `Procure` gets it with the existing crafting and mining jobs. For water, gravel and lava it walks a square spiral of up to 56 stops, 48 blocks apart, for at most 25 minutes of searching. At each stop it stands still and looks around (`Vista`, 12 rays per tick, 96 blocks). It carries the obsidian home and builds there. `EndJourney` does the same for `enter_end`, one step of `EndgamePlan` at a time.

**Only what an agent saw is remembered.** `PortalBook` (`olympus-portals.json`, tied to the world identity) keeps portals and surface lava pools with who saw them and from where. A portal that turns out to be missing is forgotten. Protected ground is never recorded.

**The house comes first and its portal second.** No blueprint contains obsidian. A house is surveyed, supplied, built and recorded exactly as before. If a portal was asked for, `PortalCourt` then describes the ground around the finished house, and an ordinary portal trip builds there. The frame, its step and its scaffold stay at least 4 blocks from the footprint, within 24, and out of a five-wide path from the front door. Each site is checked by eye. If one side has no level ground, the agent tries the next, up to 21 places. This keeps journals, material budgets and work layouts unchanged, and a failed portal can never stop a house.

**Three ways to choose it.**
1. A player says "build a house with a nether portal", or "add a nether portal to the house" for one that already stands.
2. The crew offers itself one with its next settlement house when it knows no portal within 400 blocks and someone can mine obsidian. Without a model vote it accepts.
3. In the design launch, the site vote carries an optional `portal` field. The controller only sees it when a portal is offered. An older controller rejects that one request, and the crew then uses its own choice.

The wish is stored with the portals, so a restart keeps it. After three failed trips the crew stops trying on its own.

**One fit agent at a time goes on without being asked.** `Endgame` starts a step only in Civilization mode, with a finished home, no house under construction and, for the crew's own trips, armor, weapon, food and time of day (`EndgamePlan.hold`). The stronghold search and the End still wait for a player.

**Nothing that is someone's work is mined.** Obsidian within 5 blocks of a known portal is its frame and stays. From a distance, only obsidian with water or lava visibly beside it counts as a source.

## Consequences

- A trip can take most of a Minecraft day and can fail on ground without lava in reach. The reply names what was not found.
- Jobs other than `blaze_rods` still use the general reflexes in the Nether, which are not lava-safe. An idle agent there goes home after a minute unless a player is near.
- A Studio design records no front door in its receipt. "Add a portal to the house" for such a build avoids the walls but not a door path. Ordered together, the door is known.
- A house order that is replaced by another house loses its portal wish. "Add a nether portal to the house" sets it again.
