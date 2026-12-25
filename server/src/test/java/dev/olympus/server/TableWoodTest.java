package dev.olympus.server;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TableWoodTest {
    @Test
    void knowsWhenAPackHoldsTheWoodForATable() {
        assertFalse(CraftPlan.tableWood(Map.of()));
        assertFalse(CraftPlan.tableWood(Map.of("spruce_planks", 3, "cobblestone", 40, "stick", 8)));
        assertTrue(CraftPlan.tableWood(Map.of("spruce_planks", 4)));
        assertTrue(CraftPlan.tableWood(Map.of("oak_log", 1)));
        assertFalse(CraftPlan.tableWood(Map.of("spruce_slab", 12)));
    }
}
