package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StationNeedTest {
    @Test void smeltedMaterialsNeedAFurnace() {
        for (var item : new String[]{"glass", "stone", "charcoal", "terracotta"})
            assertEquals(StationNeed.FURNACE, StationNeed.of(item, Map.of(), false), item);
    }

    @Test void cutMaterialsNeedWhateverComesNext() {
        assertEquals(StationNeed.FURNACE, StationNeed.of("stone_bricks", Map.of("cobblestone", 16), false));
        assertEquals(StationNeed.TABLE, StationNeed.of("stone_bricks", Map.of("stone", 4), true));
        assertEquals(StationNeed.FURNACE, StationNeed.of("glass_pane", Map.of("glass", 5), false));
        assertEquals(StationNeed.TABLE, StationNeed.of("glass_pane", Map.of("glass", 6), true));
    }

    @Test void nothingElseSendsAnybodyToAStation() {
        assertEquals(StationNeed.NONE, StationNeed.of("spruce_planks", Map.of("spruce_log", 1), false));
        assertEquals(StationNeed.NONE, StationNeed.of("stone_bricks", Map.of("stone", 3), false));
    }
}
