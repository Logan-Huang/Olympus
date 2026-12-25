package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SiteWoodTest {
    @Test void theNearestKindThatSomebodyHasSeen() {
        var map = new ForageMap();
        assertNull(SiteWood.log(map, 0, 0, 100));
        map.remember("birch_log", 90, 70, 0, 100);
        assertEquals("birch_log", SiteWood.log(map, 0, 0, 200));
        map.remember("spruce_leaves", 40, 70, 0, 100);
        assertEquals("spruce_log", SiteWood.log(map, 0, 0, 200));
        assertEquals("birch_log", SiteWood.log(map, 100, 0, 200));
        assertNull(SiteWood.log(map, 900, 0, 200));
    }
}
