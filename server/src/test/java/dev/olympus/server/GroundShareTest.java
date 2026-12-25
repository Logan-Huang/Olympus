package dev.olympus.server;

import it.unimi.dsi.fastutil.ints.IntList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GroundShareTest {
    @Test void groundAndLoadsShareTheCrewByTheWorkLeft() {
        // 1,500 cells are as much work as 30 loads.
        assertEquals(13, GroundShare.clearing(25, 1_500, 0, 30));
        assertTrue(GroundShare.clearing(25, 200, 0, 45) < GroundShare.clearing(25, 1_500, 0, 45));
    }

    @Test void aFewCellsKeepAFewAndNobodyWaitsForTheGround() {
        assertEquals(3, GroundShare.clearing(25, 9, 0, 45));
        assertEquals(2, GroundShare.clearing(2, 400, 0, 45), "a small crew clears first");
        assertEquals(3, GroundShare.clearing(10, 60, 0, 90));
    }

    @Test void whoeverHasAPickaxeLeavesTheGroundFirst() {
        // Five hundred cells of a hill and 45 loads: eight clear it until the first stones are burnt, and the ninth goes for wood.
        assertEquals(8, GroundShare.others(25, 500, 0, 45, false));
        assertEquals(2, GroundShare.others(25, 500, 0, 45, true));
        // Two always stay, and the last cells hold nobody back.
        assertEquals(2, GroundShare.others(25, 1_500, 0, 30, true));
        assertEquals(2, GroundShare.others(2, 400, 0, 45, true));
        assertEquals(0, GroundShare.others(25, 0, 0, 45, true));
    }

    /** A thousand cells of a hill on seed 1. All 25 would need 1,700 ticks for them, and stones and wood are missing. */
    @Test void aHillTakesHalfOfTheCrewAndNoMore() {
        assertEquals(13, GroundShare.others(25, 1_000, 0, 45, false));
        assertEquals(13, GroundShare.others(25, 4_000, 0, 45, false));
        assertEquals(4, GroundShare.others(8, 369, 0, 20, false));
        // Most of it lies under the rest. No more go there than find a cell to cut.
        assertEquals(13, GroundShare.others(25, 60, 940, 45, false));
        assertEquals(6, GroundShare.others(25, 18, 982, 45, false));
        assertEquals(2, GroundShare.others(25, 1_000, 0, 45, true));
    }

    @Test void theInsideOfAHillCounts() {
        // Three columns: one with its top seen at height 3, one with its top at 0, one where nobody has seen any ground.
        int[] top = {3, 0, -1};
        assertEquals(3, GroundShare.buried(top, IntList.of(0, 3, 6)));
        assertEquals(0, GroundShare.buried(top, IntList.of(12, 1, 4, 2, 5)));
    }

    @Test void withNothingToFetchAllOfThemClear() {
        assertEquals(25, GroundShare.clearing(25, 40, 0, 0));
        assertEquals(0, GroundShare.clearing(25, 0, 0, 12));
    }
}
