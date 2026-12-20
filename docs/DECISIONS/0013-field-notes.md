# 0013 · Remember visited mine steps and planted crops

Accepted December 18, 2026. This extends [personal goals](0009-civilization.md).

## Problem

A miner who turned around after reaching a dead end could choose the same exhausted corridor forever. Restarting the server erased the way back. Gardeners also forgot the plots they had actually sown.

## Decision

Keep a bounded record per simulated player UUID in the world's `olympus-field-notes.json`. A record stores up to 512 visited Overworld steps, 128 failed departures from those steps, heading, return and bridge progress, diamond count at departure and up to six planted plots. This records no hidden blocks, ore locations, human inventories, executable tasks or permission to work. The server checks ownership, lengths, coordinates and consecutive step distances before accepting the file. The snapshot writer serializes immutable values off the server thread after work and at shutdown.

After the owner enables Civilization mode again, a miner can reuse a trail if its endpoint lies within three blocks or the current position exactly matches a previous step. A return can repair a missing, exposed tread using carried stone or try walking around a single obstruction. Every step still passes the usual navigation and hazard checks. The miner marks failed departures and the exhausted part of a backtrack, then selects a fresh side branch. Respawn clears the mine route. A gardener restores only six planting receipts in the exact two-row layout. Earlier one-to-three-plot records remain readable, and grant no permission to plant. A fresh check of the source water and path is required before tending. Harvesting also needs visible mature wheat, protection checks and a claim.

## Consequences

A crash can lose the latest unfinished movement. Changing terrain can strand a miner. A location record cannot establish continuous crop identity while a player is offline. A gardener can encounter replacement wheat at the same spot, so use protected areas for private gardens. If the file fails validation, preserve the original for recovery. No human identity or external model participates in these decisions.

## Verification

`FieldNotesTest` checks lifecycle, invalid data, fixed UUID ownership and bounds. In the isolated `:server:smokeExpedition` fixture Hades has an iron pickaxe, two sticks, four raw iron and one coal. He must smelt and wear iron boots, mine a concealed vein, pay for a missing step using his own cobbled deepslate, retrace his steps with seven diamonds and upgrade to diamond boots and a diamond pickaxe while retaining the old boots. The fixture includes a furnace, workbench and controlled terrain. It makes no claim about discovery rates in natural terrain.
