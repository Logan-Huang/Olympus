package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TimberCutTest {
    @Test void completesOnlyTheCurrentTrunkWithinABoundedSurplus() {
        var cut = new TimberCut(2, true);
        assertFalse(cut.satisfied(1));
        assertTrue(cut.satisfied(2));
        assertTrue(cut.satisfied(8));
        assertTrue(cut.continueUp(2, 0, false));
        assertTrue(cut.continueUp(7, 1, true));
        assertTrue(cut.continueUp(7, 2, true));
        assertTrue(cut.continueUp(10, 0, false));
        assertFalse(cut.continueUp(96, 0, true));
        assertFalse(cut.continueUp(97, 0, false));
    }

    @Test void exactOrdersNeverSpendTheSurplusOrReserveAStep() {
        var cut = new TimberCut(3, false);
        assertTrue(cut.continueUp(1, 1, false));
        assertFalse(cut.continueUp(2, 1, false));
        assertFalse(cut.continueUp(3, 0, false));
        assertFalse(cut.keepStump(64, 64, true));
        assertThrows(IllegalArgumentException.class, () -> new TimberCut(0, true));
        assertThrows(IllegalArgumentException.class, () -> new TimberCut(65, true));
    }

    @Test void reservesOnlyTheLowestStepOnAnObservedTallTree() {
        var cut = new TimberCut(1, true);
        assertTrue(cut.keepStump(64, 64, true));
        assertFalse(cut.keepStump(64, 64, false));
        assertFalse(cut.keepStump(64, 65, true));
        assertFalse(cut.keepStump(64, 63, true));
    }
}
