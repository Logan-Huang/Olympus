package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FuelKeepTest {
    private static FuelKeep.Pack<String> pack(String who, int raw, boolean here, Map<String, Integer> held) { return new FuelKeep.Pack<>(who, held, raw, here); }

    /** Lodge of the 25th, 3,400 ticks after the order: 34 logs and 68 boards at the site, and 64 stones about to come up. */
    @Test void woodStaysForStonesThatAreStillInThePit() {
        var packs = List.of(pack("digger", 64, false, Map.of("cobblestone", 64)), pack("a", 0, true, Map.of("oak_log", 9)), pack("b", 0, true, Map.of("oak_planks", 27)),
                pack("c", 0, true, Map.of("oak_log", 2)));
        assertEquals(Map.of("a", 22), FuelKeep.keep(packs, 32, 0), "half of the stones become furnaces, and one pack is enough");
        assertEquals(Map.of("a", 36, "b", 7), FuelKeep.keep(packs, 64, 0));
    }

    @Test void whoeverHasTheStonesKeepsItsOwnWoodAndCoalCounts() {
        var packs = List.of(pack("a", 24, true, Map.of("cobblestone", 24, "oak_planks", 40)), pack("b", 16, true, Map.of("cobblestone", 16, "coal", 2)), pack("c", 0, true, Map.of("oak_log", 20)));
        assertEquals(Map.of("a", 16), FuelKeep.keep(packs, 100, 0));
        assertEquals(Map.of(), FuelKeep.keep(packs, 0, 0), "nothing burns for the house any more");
    }

    @Test void nobodyOnTheWayToTheTreesKeepsWoodForOthers() {
        assertEquals(Map.of(), FuelKeep.keep(List.of(pack("a", 24, true, Map.of("cobblestone", 24)), pack("b", 0, false, Map.of("oak_log", 20))), 100, 0));
    }

    @Test void whatLiesInTheFurnacesWithoutWoodGetsSomeToo() {
        var packs = List.of(pack("a", 0, true, Map.of("oak_planks", 4)), pack("b", 0, true, Map.of("oak_planks", 30)));
        assertEquals(Map.of("b", 6), FuelKeep.keep(packs, 0, 8));
    }

    @Test void boardsStayBeforeLogs() {
        assertEquals(Map.of("oak_log", 3, "cobblestone", 5), FuelKeep.without(Map.of("oak_log", 5, "oak_planks", 10, "cobblestone", 5), 16));
        assertEquals(Map.of("oak_planks", 4), FuelKeep.without(Map.of("oak_planks", 10), 6));
        assertEquals(Map.of("dirt", 3), FuelKeep.without(Map.of("dirt", 3), 6));
    }
}
