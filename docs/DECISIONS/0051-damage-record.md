# 0051 · What a blast takes from a building stays on record

Accepted December 24, 2026. Replaces the creeper-only record of [0021](0021-open-crews-and-repairs.md), which knew only older houses and halls, forgot after 12,000 ticks and ended with the server.

Every building with a receipt is covered, finished or not: older houses, Studio halls, everything built from a drawing (owner, Astra, technical builds, sections of a larger drawing), and paths, bridges, town walls, street lights, porches and balconies. The last group had no receipts before. It gets one in `olympus-works.json` when the last block has been checked. Works finished before this change have none.

One hook in the chunk sees every block that changes. Scopes around vanilla's own work and around each click say who changed it. An explosion of any kind counts, and so does what fire, water, falling blocks and mobs do to a paid block at any time. The crew's own digging and machines do not count at that moment. A change by a person, a command or another mod is a wish. The cell is then kept as it is, now and in later checks. Whoever changes more than half of a building has taken it over.

A cell leaves the record when the block of the receipt is back, when a person changes it, or when the crew gives it up with a reason. Drawings must be matched with their placement properties, so a stair turned the wrong way is still missing. Earth, sand, snow, water and scaffolding in a hole settle nothing.

The record is `olympus-damage.json`, written atomically and at most once a second: 640 buildings, 16,384 cells each, 65,536 in total. An unreadable file is set aside and a new one begun. A copy of each drawing is kept in `olympus-receipts`, because the owner may change or delete the design file. Without a copy or a file every solid block inside the box of a finished building counts, because a sandstone wall looks like ground and the craters leave it alone.

Older holes are found by looking. A resident within 16 blocks of a finished building compares up to six cells a tick with the receipt, only those a ray from the eyes reaches. An empty cell or one with loose earth is damage. Another block is somebody's alteration, and a gap of up to six cells beside one is their window. An old opening that a person made with nothing beside it cannot be told from a hole. It will be repaired once. Breaking it open again settles it for good.

Ground under and beside a building belongs to the craters. The record names those cells with each building, because the ground has to carry a wall before the wall is rebuilt.
