package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StructureLootTest {
    @Test void requiresExactVanillaChestTables() {
        assertEquals(StructureLoot.RUINED_PORTAL, StructureLoot.table("minecraft", "chests/ruined_portal"));
        assertEquals(StructureLoot.BURIED_TREASURE, StructureLoot.table("minecraft", "chests/buried_treasure"));
        assertEquals(StructureLoot.DESERT_PYRAMID, StructureLoot.table("minecraft", "chests/desert_pyramid"));
        assertEquals(StructureLoot.VILLAGE, StructureLoot.table("minecraft", "chests/village/village_toolsmith"));
        assertNull(StructureLoot.table("addon", "chests/ruined_portal"));
        assertNull(StructureLoot.table("minecraft", "chests/ruined_portal/custom"));
        assertNull(StructureLoot.table("minecraft", "chests/village/village_private"));
        assertNull(StructureLoot.table("minecraft", "chests/shipwreck_treasure"));
        assertNull(StructureLoot.table("minecraft", "archaeology/desert_pyramid"));
    }
}
