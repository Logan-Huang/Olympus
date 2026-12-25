package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LastBlocksTest {
    @Test void theEndOfTheWorkDependsOnTheCrew() {
        assertTrue(LastBlocks.few(32, 1));
        assertFalse(LastBlocks.few(33, 8));
        assertTrue(LastBlocks.few(40, 20));
        assertFalse(LastBlocks.few(41, 20));
    }

    @Test void onlyLongPausesGetShorterAndOnlyAtTheEnd() {
        assertEquals(1200, LastBlocks.rest(1200, false));
        assertEquals(LastBlocks.REST, LastBlocks.rest(1200, true));
        assertEquals(20, LastBlocks.rest(20, true));
    }

    @Test void quickLooksAtTheSameGapCountOnce() {
        assertTrue(LastBlocks.counts(5000, 0, true));
        assertFalse(LastBlocks.counts(5060, 5000, true));
        assertTrue(LastBlocks.counts(5200, 5000, true));
        // In the middle of the work each miss comes after a long pause and counts.
        assertTrue(LastBlocks.counts(5060, 5000, false));
    }
}
