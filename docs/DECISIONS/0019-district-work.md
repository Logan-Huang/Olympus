# 0019 · District design and simultaneous construction

Accepted December 18, 2026

## Problem

The Studio house crew has a single shared construction state. Using it for a bridge or a set of paths would displace a house in progress. A design model also needs the player's intended location without being able to issue commands or invent build sites.

## Decision

The local owner can request work through a short signed chat phrase. Capture the player's Overworld position and cardinal facing once. Use observed map tiles and recorded entrances to lay out candidates. A bridge requires a mapped gap with a level landing. Establish road junctions once, reserve space in front of doors and leave a three-block opening in a perimeter. Split routes at corners, height changes and every twelve cells. A district survey offers up to 32 groups and 64 sections. Treat unknown ground on land as provisional. A worker must inspect it before work.

The design-only connection supplies Astra with a relative terrain sample, offsets of doorways and work options, approximate carried stock and a stage. It omits raw chat, absolute coordinates and account identifiers. Astra can prioritize up to twelve complete groups and choose a Studio style. The server checks the current session, request, resident, allowed materials, group identifiers, protected cells, other orders and world bounds. A missed or invalid review never grants permission to build. No model response is interpreted as a command.

Keep a session queue separate from the house project. Give each order one task and at most one worker. Schedule up to five simultaneous assignments automatically, separating adjacent lanes. A worker approaches, gets supplies and performs ordinary survival interactions. Zero-progress failures can change workers. Partial failures are reported for inspection. Stop cancels open work without reverting placed blocks. The desktop shows the queue separately from manually saved area plans, which survive a restart. House receipts and actual placed blocks persist. The district queue does not.

## Scope

Town planning arranges outdoor works around existing buildings. Studio remains responsible for the home, interior and landscaped approach. Only one full house project runs at a time. A multilevel city, monumental buildings, freely drawn streets and durable construction dependencies remain future work.
