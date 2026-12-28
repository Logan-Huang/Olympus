package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GroundShovelTest {
    private static final Map<String, Integer> LOG = Map.of("oak_log", 2);

    @Test void aHillsideIsWorthAShovelForEverybody() {
        assertTrue(GroundShovel.pays(800, 16, 5, LOG, false));
        assertTrue(GroundShovel.pays(800, 16, 5, Map.of(), true), "Even with boards from a mate");
        assertTrue(GroundShovel.pays(369, 8, -1, LOG, false));
    }

    @Test void aFewCellsAreNot() {
        assertFalse(GroundShovel.pays(30, 3, 0, LOG, false));
        assertFalse(GroundShovel.pays(14, 1, -1, LOG, false), "Not with a table to set up and pack");
        assertFalse(GroundShovel.pays(36, 1, 0, Map.of(), true), "Not with boards from a mate");
        assertFalse(GroundShovel.pays(0, 0, 0, LOG, false));
    }

    @Test void aBenchFarAwayNeedsMoreGround() {
        assertTrue(GroundShovel.pays(200, 10, 5, LOG, false));
        assertFalse(GroundShovel.pays(200, 10, 12, LOG, false));
    }

    @Test void underTheGrassLiesMoreEarthAndThenRock() {
        assertEquals(134, GroundShovel.cells(134, 0));
        assertEquals(400, GroundShovel.cells(100, 1000));
        assertEquals(0, GroundShovel.cells(0, 50), "Rock only");
    }

    @Test void oneLogIsAShovelAtABench() {
        assertEquals(new GroundShovel.Step("planks", 1), GroundShovel.next(Map.of("oak_log", 1), true));
        assertEquals(new GroundShovel.Step("sticks", 1), GroundShovel.next(Map.of("oak_planks", 4), true));
        assertEquals(new GroundShovel.Step("wooden_shovel", 1), GroundShovel.next(Map.of("oak_planks", 2, "stick", 4), true));
    }

    @Test void withoutABenchItTakesFourBoardsMore() {
        assertNull(GroundShovel.next(Map.of("oak_log", 1), false));
        assertEquals(new GroundShovel.Step("planks", 2), GroundShovel.next(Map.of("oak_log", 2), false));
        assertEquals(new GroundShovel.Step("crafting_table", 1), GroundShovel.next(Map.of("oak_planks", 6, "stick", 4), false));
        assertEquals(new GroundShovel.Step("wooden_shovel", 1), GroundShovel.next(Map.of("oak_planks", 2, "stick", 4, "crafting_table", 1), false));
    }

    @Test void aStoneInThePackMakesABetterOne() {
        assertEquals(new GroundShovel.Step("stone_shovel", 1), GroundShovel.next(Map.of("cobblestone", 1, "stick", 2), true));
    }

    @Test void withoutWoodEverybodyDigsOn() {
        assertNull(GroundShovel.next(Map.of("cobblestone", 64), true));
        assertNull(GroundShovel.next(Map.of(), true));
        assertEquals(3, GroundShovel.boards(Map.of(), true));
        assertEquals(6, GroundShovel.boards(Map.of("oak_planks", 1), false));
        assertEquals(0, GroundShovel.boards(LOG, false));
    }
}
