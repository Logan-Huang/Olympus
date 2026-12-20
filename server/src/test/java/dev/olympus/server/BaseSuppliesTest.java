package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BaseSuppliesTest {
    @Test void openingCanopyAllowsLocalHarvestEvenWhenReportIsStillDistant() {
        // Seed 1. Hermes ended up at (148,78,173) following a report at (166,70,163).
        double distanceSquared = 18 * 18 + 8 * 8 + 10 * 10;
        assertTrue(BaseSupplies.resurveyTimber(true, distanceSquared));
        assertFalse(BaseSupplies.resurveyTimber(false, distanceSquared));
        assertFalse(BaseSupplies.resurveyTimber(false, 100));
        assertTrue(BaseSupplies.resurveyTimber(false, 81));
    }

    @Test void starterForemanCanTryASurveyedCornerFromTheCanopy() {
        assertEquals(2, BaseSupplies.timberVisitLimit(false, true, 4));
        assertEquals(1, BaseSupplies.timberVisitLimit(false, true, 2));
        assertEquals(1, BaseSupplies.timberVisitLimit(false, false, 4));
        assertEquals(3, BaseSupplies.timberVisitLimit(true, false, 0));
    }

    private static List<Stack> pack(int free, Stack... materials) {
        var slots = new ArrayList<>(Collections.nCopies(36 - free - materials.length, new Stack("cobblestone", 64)));
        Collections.addAll(slots, materials);
        slots.addAll(Collections.nCopies(free, Stack.EMPTY));
        return slots;
    }

    @Test void noSpareToolCanFillTheLastSlot() {
        for (int free : new int[]{0, 1}) {
            assertNull(BaseSupplies.loggingRecipe(pack(free, new Stack("wooden_axe", 1),
                    new Stack("stick", 10), new Stack("oak_planks", 5)), 1));
            assertNull(BaseSupplies.loggingRecipe(pack(free, new Stack("oak_log", 3),
                    new Stack("stick", 10), new Stack("oak_planks", 8)), 1));
        }
    }

    @Test void oneToolCanLeaveRoomForTheFullTimberDeliveryAndCostsOnlyThreeBoards() {
        var cost = Map.of("oak_log", 17, "oak_planks", 160);
        var before = pack(4, new Stack("oak_log", 3), new Stack("stick", 12), new Stack("oak_planks", 8));
        var planned = HouseTimber.reserve(cost, before, false);
        assertEquals(38, planned.batches());
        assertEquals("wooden_axe", BaseSupplies.loggingRecipe(before, planned.batches()));
        var after = pack(3, new Stack("oak_log", 3), new Stack("stick", 10),
                new Stack("oak_planks", 5), new Stack("wooden_axe", 1));
        assertNull(BaseSupplies.loggingRecipe(after, planned.batches()));
        assertEquals(planned.logs() + 1, HouseTimber.reserve(cost, after, false).logs());
    }

    @Test void optionalConversionsRequireRoomAndUseExistingInputsFirst() {
        assertNull(BaseSupplies.loggingRecipe(pack(4, new Stack("birch_log", 3)), 1));
        assertEquals("planks", BaseSupplies.loggingRecipe(pack(7, new Stack("birch_log", 3)), 1));
        assertEquals("sticks", BaseSupplies.loggingRecipe(pack(5, new Stack("birch_planks", 8)), 1));
        assertEquals("wooden_axe", BaseSupplies.loggingRecipe(pack(3, new Stack("birch_planks", 3),
                new Stack("stick", 2), new Stack("wooden_axe", 1)), 1));
        assertNull(BaseSupplies.loggingRecipe(pack(9, new Stack("oak_log", 6),
                new Stack("wooden_axe", 1), new Stack("wooden_axe", 1)), 1));
    }
}
