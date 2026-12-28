package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class StayLayingTest {
    private static boolean stays(int others, int same, int count, double way) { return StayLaying.stays(others, same, count, way, 100, 0); }

    @Test void nobodyLeavesTheWallWithManyBlocksToLay() {
        assertTrue(stays(28, 0, 3, 30), "54 boards, 28 free cells and three stones for somebody in the yard");
        assertTrue(stays(12, 0, 16, 9), "whatever it is and however much of it");
        assertFalse(stays(28, 0, 3, 8), "beside it anyway");
        assertFalse(stays(11, 0, 16, 40), "enough for one to walk for");
    }

    @Test void aFewPiecesAreNotWorthALongWay() {
        assertTrue(stays(0, 25, 1, 30), "one board out of 49");
        assertTrue(stays(1, 0, 2, 16));
        assertFalse(stays(1, 0, 2, 15));
        assertFalse(stays(0, 0, 2, 30), "nothing to lay, so it has the time");
        assertFalse(stays(5, 0, 5, 30));
    }

    @Test void nobodyWaitsForGood() {
        assertTrue(StayLaying.stays(28, 0, 3, 30, 400, 1200));
        assertFalse(StayLaying.stays(28, 0, 3, 30, 400, 1201), "it lays, but the other one has waited as long as a load takes");
        assertTrue(StayLaying.stays(28, 0, 3, 30, 401, 400));
        assertFalse(StayLaying.stays(28, 0, 3, 30, 401, 401), "it has not laid any for a while");
    }

    @Test void whoeverHasLaidNothingForAWhileBringsIt() {
        assertTrue(StayLaying.stays(0, 3, 3, 27, 600, 0), "a pause at the bench or on a climb");
        assertFalse(StayLaying.stays(0, 3, 3, 27, 601, 0), "the last three panes, and no place to lay them from");
        assertFalse(StayLaying.stays(28, 0, 3, 30, 2705, 0), "with whatever else in the pack");
    }

    @Test void theClockRunsWhoeverAsks() {
        var donor = new StayLaying();
        int now = 0;
        // Ares, Daedalus and Hestia in turn, every 300 ticks. Before, each of them had waited for nothing.
        for (; StayLaying.stays(0, 3, 3, 27, 100, donor.waited("glass", now)); now += 300) donor.refuse("glass", now);
        assertEquals(1500, now);
        donor.gave("glass");
        assertTrue(StayLaying.stays(0, 3, 3, 27, 100, donor.waited("glass", now + 10)), "the next one waits again");
    }

    @Test void theTimeRunsFromTheFirstRefusal() {
        var asks = new StayLaying();
        assertEquals(0, asks.waited("stone", 1000));
        asks.refuse("stone", 1000);
        asks.refuse("stone", 1300);
        assertEquals(500, asks.waited("stone", 1500));
        assertEquals(0, asks.waited("oak_planks", 1500), "each kind by itself");
        assertEquals(0, asks.waited("stone", 1701), "not asked for a while: another wish");
        asks.refuse("stone", 1701);
        assertEquals(9, asks.waited("stone", 1710));
    }
}
