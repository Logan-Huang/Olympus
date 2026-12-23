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

    private static CraftPlan.Stack stack(String id, int count) { return new CraftPlan.Stack(id, count); }

    @Test void aWaitingBuilderLeavesTheBoardsOfTheHouseAlone() {
        var pack = List.of(stack("oak_planks", 64), stack("oak_planks", 60), stack("oak_log", 1), stack("iron_ingot", 1));
        assertNull(ArmorPlan.boards(pack, Map.of("oak_planks", 124)), "one spare log gives four boards");
        assertEquals(new ArmorPlan.Spare("oak_planks", 1), ArmorPlan.boards(pack, Map.of("oak_planks", 122)));
        assertEquals(new ArmorPlan.Spare("oak_planks", 0), ArmorPlan.boards(pack, Map.of("oak_planks", 118)));
        assertEquals(new ArmorPlan.Spare("oak_planks", 0), ArmorPlan.boards(pack, Map.of()));
        assertNull(ArmorPlan.boards(List.of(), Map.of()));
    }

    @Test void logsThatBecomePostsAreNotSpare() {
        var pack = List.of(stack("birch_log", 6), stack("oak_log", 19), CraftPlan.Stack.EMPTY);
        assertEquals(new ArmorPlan.Spare("birch_planks", 2), ArmorPlan.boards(pack, Map.of("oak_log", 19)));
        assertNull(ArmorPlan.boards(pack, Map.of("oak_log", 18, "birch_log", 6)));
    }

    @Test void anyWoodCanStandInForTheKindOnThePlan() {
        // The posts are planned in oak and will be cut from these birch logs. A roof stayed open for want of three boards.
        var pack = List.of(stack("birch_log", 10), stack("oak_planks", 60), stack("stick", 6));
        assertNull(ArmorPlan.boards(pack, Map.of("oak_log", 10, "oak_planks", 58)));
        assertEquals(new ArmorPlan.Spare("birch_planks", 2), ArmorPlan.boards(pack, Map.of("oak_log", 8, "oak_planks", 60)));
        assertNull(ArmorPlan.boards(List.of(stack("birch_planks", 40), stack("oak_planks", 20)), Map.of("oak_planks", 58)));
    }

    @Test void partsStillToBeSawnAreNotSpare() {
        // Three fences take four boards and two sticks at once. An axe made from those left a wall unfinished.
        var owed = Map.of("oak_planks", 100, "oak_fence", 3);
        var pack = List.of(stack("oak_planks", 64), stack("oak_planks", 46), stack("stick", 2));
        assertEquals(new ArmorPlan.Spare("oak_planks", 0), ArmorPlan.boards(pack, owed));
        assertFalse(ArmorPlan.handle(pack, owed));
        assertNull(ArmorPlan.boards(pack, Map.of("oak_planks", 100, "oak_fence", 3, "oak_stairs", 4)));
        var stocked = List.of(stack("oak_planks", 64), stack("stick", 4), stack("oak_fence", 3));
        assertTrue(ArmorPlan.handle(stocked, owed), "the fences are ready and need no more sticks");
        assertEquals(new ArmorPlan.Spare("oak_planks", 0), ArmorPlan.boards(stocked, Map.of("oak_planks", 58, "oak_fence", 3)));
        assertTrue(ArmorPlan.handle(List.of(), Map.of()));
    }
}
