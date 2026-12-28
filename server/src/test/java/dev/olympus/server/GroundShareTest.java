package dev.olympus.server;

import it.unimi.dsi.fastutil.ints.IntList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GroundShareTest {
    /** At the order, with the whole span left. */
    private static final int ALL = GroundShare.left(0);

    @Test void groundAndLoadsShareTheCrewByTheWorkLeft() {
        // 1,500 cells are as much work as 30 loads.
        assertEquals(13, GroundShare.clearing(25, 1_500, 0, 30, ALL));
        assertTrue(GroundShare.clearing(25, 200, 0, 45, ALL) < GroundShare.clearing(25, 1_500, 0, 45, ALL));
    }

    /** At a lodge of the 26th 35 walks with a board ended at a floor cell under a hill that somebody had seen from above. */
    @Test void nobodyWalksToAFloorUnderTheHill() {
        assertTrue(GroundShare.under(5, 0, 0, false, false));
        assertFalse(GroundShare.under(5, 0, 0, true, false), "somebody has seen the cell, so its own state counts");
        assertFalse(GroundShare.under(8, 0, 0, false, true), "leaves or a ledge far above, and air right over the cell");
        assertFalse(GroundShare.under(0, 0, 0, false, false), "that is the cell itself or what it stands on");
    }

    /** Ground that stays where it is, or that nobody gets at, must not keep a house from being finished. */
    @Test void aFloorThatNobodyDigsOutIsLookedAtAllTheSame() {
        assertFalse(GroundShare.under(-1, 0, 0, false, false), "nothing is left to dig in this column");
        assertTrue(GroundShare.under(5, 0, GroundShare.DUG - 1, false, false));
        assertFalse(GroundShare.under(5, 0, GroundShare.DUG, false, false), "nobody has dug anywhere for a while");
    }

    @Test void aFewCellsKeepAFewAndNobodyWaitsForTheGround() {
        assertEquals(3, GroundShare.clearing(25, 9, 0, 45, ALL));
        assertEquals(2, GroundShare.clearing(2, 400, 0, 45, ALL), "a small crew clears first");
        assertEquals(3, GroundShare.clearing(10, 60, 0, 90, ALL));
    }

    @Test void whoeverHasAPickaxeLeavesTheGroundFirst() {
        // Five hundred cells of a hill and 45 loads: eight clear it until the first stones are burnt, and the ninth goes for wood.
        assertEquals(8, GroundShare.others(25, 500, 0, 45, ALL, false));
        assertEquals(2, GroundShare.others(25, 500, 0, 45, ALL, true));
        // Two always stay, and the last cells hold nobody back.
        assertEquals(2, GroundShare.others(25, 1_500, 0, 30, ALL, true));
        assertEquals(2, GroundShare.others(2, 400, 0, 45, ALL, true));
        assertEquals(0, GroundShare.others(25, 0, 0, 45, ALL, true));
    }

    /** A thousand cells of a hill on seed 1. All 25 would need 1,700 ticks for them, and stones and wood are missing. */
    @Test void aHillTakesHalfOfTheCrewAndNoMore() {
        assertEquals(13, GroundShare.others(25, 1_000, 0, 45, ALL, false));
        assertEquals(13, GroundShare.others(25, 4_000, 0, 45, ALL, false));
        assertEquals(4, GroundShare.others(8, 369, 0, 20, ALL, false));
        // Most of it lies under the rest. No more go there than find a cell to cut.
        assertEquals(13, GroundShare.others(25, 60, 940, 45, ALL, false));
        assertEquals(6, GroundShare.others(25, 18, 982, 45, ALL, false));
        assertEquals(2, GroundShare.others(25, 1_000, 0, 45, ALL, true));
    }

    @Test void theInsideOfAHillCounts() {
        // Three columns: one with its top seen at height 3, one with its top at 0, one where nobody has seen any ground.
        int[] top = {3, 0, -1};
        assertEquals(3, GroundShare.buried(top, IntList.of(0, 3, 6)));
        assertEquals(0, GroundShare.buried(top, IntList.of(12, 1, 4, 2, 5)));
    }

    @Test void withNothingToFetchAllOfThemClear() {
        assertEquals(25, GroundShare.clearing(25, 40, 0, 0, ALL));
        assertEquals(0, GroundShare.clearing(25, 0, 0, 12, ALL));
    }

    /** At a lodge of the 25th 469 cells were left after 2,400 ticks. Eight were to clear them, then six, and the last went at 4,800. */
    @Test void theSameCrewStaysUntilTheGroundIsGone() {
        assertEquals(8, GroundShare.clearing(25, 300, 170, 23, ALL));
        assertEquals(13, GroundShare.clearing(25, 300, 170, 23, GroundShare.left(1_500)));
        assertEquals(13, GroundShare.clearing(25, 119, 182, 23, GroundShare.left(2_400)));
        // A hundred cells take seven of them 600 ticks, and for the last ones nobody else stays.
        assertEquals(7, GroundShare.clearing(25, 100, 0, 15, GroundShare.left(4_000)));
        assertEquals(3, GroundShare.clearing(25, 9, 0, 15, GroundShare.left(4_000)));
        assertEquals(GroundShare.REST, GroundShare.left(9_000));
    }

    @Test void whoeverIsStillOnTheWayUpFromAMineDoesNotDig() {
        assertTrue(GroundShare.there(0, 0));
        assertTrue(GroundShare.there(12, -3), "beside the plot, on a bank over it");
        assertFalse(GroundShare.there(13, 0));
        assertFalse(GroundShare.there(0, 20), "in a mine right under it");
        // Seventeen are awake, and nine of them are at the plot.
        assertEquals(5, GroundShare.clearing(9, 158, 246, 18, 600));
        assertEquals(9, GroundShare.clearing(17, 158, 246, 18, 600));
    }
}
