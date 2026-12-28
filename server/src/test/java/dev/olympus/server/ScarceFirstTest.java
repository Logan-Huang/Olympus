package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScarceFirstTest {
    @Test void theLongestRowsGetTheFewPieces() {
        int[] chains = {0, 14, 3, 0, 23, 1, 6, 0};
        assertEquals(14, ScarceFirst.least(chains, 1));
        assertEquals(3, ScarceFirst.least(chains, 2));
        assertEquals(0, ScarceFirst.least(chains, 3));
    }

    /** Two pieces, a post that waits for one with fifteen blocks on it, and rows with more on them that go on without a post. */
    @Test void theCellUnderAPostComesBeforeLongerRows() {
        int[] cells = {ScarceFirst.due(31, false), ScarceFirst.due(15, true), ScarceFirst.due(23, false), ScarceFirst.due(10, true), ScarceFirst.due(20, false)};
        int least = ScarceFirst.least(cells, 1);
        assertTrue(ScarceFirst.due(15, true) >= least && ScarceFirst.due(10, true) >= least);
        assertTrue(ScarceFirst.due(31, false) < least);
        assertEquals(20, ScarceFirst.due(20, false), "without a post it is the row alone");
    }

    @Test void everyCellGetsOneWhenThereAreEnough() {
        assertEquals(0, ScarceFirst.least(new int[]{5, 2, 9}, 2));
        assertEquals(0, ScarceFirst.least(new int[0], 0));
    }

    /** The columns at the end of a lodge of the 25th: seven blocks on the lowest log, and 171 left for twenty-five builders. */
    @Test void aRowIsLongWhenItEndsAfterTheRestOfTheHouse() {
        assertEquals(7, ScarceFirst.row(171, 25));
        assertEquals(24, ScarceFirst.row(600, 25));
        assertEquals(ScarceFirst.ROW, ScarceFirst.row(16, 25));
        assertEquals(40, ScarceFirst.row(40, 0));
    }

    @Test void nobodyCarriesLogsAcrossTheWholeHouse() {
        assertTrue(ScarceFirst.near(1));
        assertTrue(ScarceFirst.near(12));
        assertFalse(ScarceFirst.near(13));
        // No way that the crew knows.
        assertFalse(ScarceFirst.near(0));
        assertFalse(ScarceFirst.near(-1));
    }

    @Test void oneBuilderForEachRow() {
        assertTrue(ScarceFirst.another(2, 1));
        assertFalse(ScarceFirst.another(2, 2));
        assertTrue(ScarceFirst.another(1, 0), "the one with the logs lays another row");
        assertEquals(6, ScarceFirst.half(13));
        assertEquals(0, ScarceFirst.half(1), "the only one stays with whoever has it");
    }

    /** The corner post at 23,1 of a lodge, from the pillar at 24,1. */
    @Test void aPostGoesUpBeforeItsBuilderComesDown() {
        assertTrue(ScarceFirst.fromHere(-1, 0));
        assertTrue(ScarceFirst.fromHere(-4, 4));
        assertFalse(ScarceFirst.fromHere(-5, 0), "out of reach from every step");
    }

    @Test void nothingIsHeldBackForNobody() { assertEquals(0, ScarceFirst.least(new int[]{5, 2, 9}, 0)); }

    /** At a base of 20,000 cells one count takes 14 ticks, and the crew goes on laying. */
    @Test void aCellLaidWhileTheCountGoesOnIsNotOpenAnyMore() {
        var open = new java.util.HashMap<String, java.util.List<Integer>>();
        open.put("oak_planks", new java.util.ArrayList<>(java.util.List.of(3, 5, 8)));
        open.put("glass", new java.util.ArrayList<>(java.util.List.of(4)));
        var done = new java.util.BitSet();
        var busy = new java.util.BitSet();
        ScarceFirst.strike(open, done, busy);
        assertEquals(java.util.List.of(3, 5, 8), open.get("oak_planks"));
        done.set(5);
        busy.set(8);
        done.set(4);
        ScarceFirst.strike(open, done, busy);
        assertEquals(java.util.Map.of("oak_planks", java.util.List.of(3)), open);
    }
}
