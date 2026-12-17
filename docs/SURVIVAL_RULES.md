# Survival contract

A completed action needs evidence from the authoritative server. A request, attempt or animation alone is insufficient. Agents learn through their senses, prior experience or attributed communication. They may remember a vein they saw. They may not inspect hidden ores, unexplored terrain, arbitrary inventories or container contents through walls.

1. Create only dedicated, recognizable simulated identities. Never attach to a human session, inherit a human profile, grant operator rights, change authentication or start with free supplies. A normal join, saved location and vanilla respawn are the only placement mechanisms used today.
2. Require survival mode and ordinary abilities. Apply hunger, damage, drops, knockback, reach, collisions, equipment, inventory limits and durability. Stop on invalid state. Never heal or move a player as a substitute for recovery.
3. Travel through physical inputs. Stop on lost visibility or unsafe terrain in the direct walker. Future routes need bounded searches over observed terrain and legitimate scaffolding, bridges and swimming. Never fly without legitimate equipment, set velocity to simulate input or teleport to a target.
4. Before adding production interaction skills, check line of sight, reach, server permission, hand and tool, time, target state, protected areas, resource ownership and reservation. Use normal mining, menu, crafting, furnace, pickup and placement actions. Re-read the result and account for consumption and failure. Never edit world blocks, mint items, bypass recipes or break instantly.
5. Expose a closed vocabulary of typed actions. Never evaluate untrusted text or expose privileges, arbitrary code or administrative commands to a model. Control commands require administrator privileges. Keep Carpet's own controls limited to trusted operators.
6. A stop cancels input and pending work immediately. It does not freeze physics, prevent damage or grant protection. Death clears work. Retrieve lost items through ordinary gameplay.

Fixtures may arrange blocks, inventory, health or player positions **only in isolated automated test worlds**. The test entrypoint, item setup and world writes live under `server/src/smoke`. Production must remain independent of them. Backup, debugging and server maintenance belong outside gameplay.
