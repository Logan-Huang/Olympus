# 0017 · Verified household supplies

Accepted December 18, 2026

## Decision

A position helps agents find a container. To spend its contents they also need evidence that the crew placed this particular block and contributed the items. A player can replace a chest at the same coordinates or leave belongings beside a donation.

`StorageLedger` stores up to 128 recent single chests and barrels, including the dimension, position, last inspection time, plain item counts and the subset paid in by crew members. It also counts modified vanilla items by base type. Modded items appear together as custom items. The ledger excludes names, components and nested inventories. A newly placed container starts unopened. Only an active, visible, in-reach vanilla menu can supply a count. A container explicitly designated for an operator transfer can provide an observation without becoming shared.

The world saves the ledger as `olympus:stock`. A private placement ID and revision live on each verified crew container. Block entity dirty notifications invalidate old evidence without reading the inventory. The map and Projects show historical counts separately from spendable supplies. Removing, unloading or replacing a container and restarting the server all remove its live witness. An agent must confirm the placement ID before opening and reconcile an actual menu before withdrawing. An unexpected edit cancels earlier credits, even when a replacement stack has the same type and count. Human contributions stay outside the automatic budget. Existing unmarked boxes cannot be adopted by location.

## Construction

A placement receipt can come from a furnishing shift, a workshop, a machine or a single chest placed in the open. Recording the position never opens that container. Only known house bays and the two possible starter supply locations are candidates for unattended building withdrawals. The separate delivery service keeps its own session-scoped restrictions.

A furnishing shift records each verified house chest or pantry. Within a household the crew first fills the box with the largest credited pile of the requested item that still has space. A resident can carry a smaller credited stack across the room to consolidate it. Each transfer is checked through the open menu. Private contents never become available by virtue of sharing a stack. A full pack can still enter to make a deposit. Residents can donate excess ordinary logs, boards and common building stone or dirt after retaining personal reserves. A shortage on a flexible house can request a timber or roof stone run before gathering. A worker considers nearby completed homes, reserves one room and checks up to three different boxes per supply job. It walks in, opens a real menu, moves at most one item per tick and rechecks both inventories. It leaves through the door and counts its actual pack again. A changed or missing box can cause a fresh gathering trip. Exact imports retain their independent preflight checks. The material comparison on Projects uses exact finished parts, without projecting interchangeable wood or counting unspent logs as boards.

## Consequences

The system favors a missed contribution over taking personal stock. Old records can stay visible until a recheck or eviction. The private owner and desktop stock answers use only confirmed contributions in the speaker's dimension. They do not send container contents to a model. See the [isolated verification procedure](../TESTING.md#recovering-a-gallery-and-sharing-household-storage) for the save, transfer and replacement checks.
