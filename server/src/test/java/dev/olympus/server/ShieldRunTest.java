package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldRunTest {
    @Test void oneIngotForEachBuilderWithoutAShield() {
        assertEquals(3, ArmorPlan.shields(3, 7));
        assertEquals(2, ArmorPlan.shields(4, 2));
        assertEquals(5, ArmorPlan.shields(9, 20), "one trip serves five");
    }

    @Test void aSingleIngotIsOnlyWorthTheClimbForTheLastOne() {
        assertEquals(0, ArmorPlan.shields(4, 1));
        assertEquals(1, ArmorPlan.shields(1, 1));
        assertEquals(0, ArmorPlan.shields(0, 8));
        assertEquals(0, ArmorPlan.shields(2, 0));
    }

    @Test void boardsForTheShieldAndATableIfNoneIsNear() {
        assertEquals(3, ShieldKit.batches(0, false));
        assertEquals(2, ShieldKit.batches(0, true));
        assertEquals(0, ShieldKit.batches(6, true));
        assertEquals(1, ShieldKit.batches(6, false));
    }

    @Test void aWaitingBuilderLeavesTheBoardsOfTheHouseAlone() {
        var pack = List.of(new CraftPlan.Stack("oak_planks", 64), new CraftPlan.Stack("oak_planks", 60),
                new CraftPlan.Stack("oak_log", 1), new CraftPlan.Stack("iron_ingot", 1));
        assertNull(ArmorPlan.boards(pack, Map.of("oak_planks", 124)), "one spare log gives four boards");
        assertEquals("oak_planks", ArmorPlan.boards(pack, Map.of("oak_planks", 122)));
        assertEquals("oak_planks", ArmorPlan.boards(pack, Map.of()));
    }

    @Test void logsThatBecomePostsAreNotSpare() {
        var pack = List.of(new CraftPlan.Stack("birch_log", 6), new CraftPlan.Stack("oak_log", 19), CraftPlan.Stack.EMPTY);
        assertEquals("birch_planks", ArmorPlan.boards(pack, Map.of("oak_log", 19)));
        assertNull(ArmorPlan.boards(pack, Map.of("oak_log", 18, "birch_log", 5)));
        assertNull(ArmorPlan.boards(List.of(), Map.of()));
    }

    @Test void partsStillToBeSawnAreNotSpare() {
        // Three fences take four boards and two sticks at once. An axe made from those left a wall unfinished.
        var owed = Map.of("oak_planks", 100, "oak_fence", 3);
        var pack = List.of(new CraftPlan.Stack("oak_planks", 64), new CraftPlan.Stack("oak_planks", 46), new CraftPlan.Stack("stick", 2));
        assertEquals("oak_planks", ArmorPlan.boards(pack, owed));
        assertFalse(ArmorPlan.handle(pack, owed));
        assertNull(ArmorPlan.boards(pack, Map.of("oak_planks", 100, "oak_fence", 3, "oak_stairs", 4)));
        var stocked = List.of(new CraftPlan.Stack("oak_planks", 64), new CraftPlan.Stack("stick", 4), new CraftPlan.Stack("oak_fence", 3));
        assertTrue(ArmorPlan.handle(stocked, owed), "the fences are ready and need no more sticks");
        assertEquals("oak_planks", ArmorPlan.boards(stocked, Map.of("oak_planks", 58, "oak_fence", 3)));
        assertTrue(ArmorPlan.handle(List.of(), Map.of()));
    }
}
