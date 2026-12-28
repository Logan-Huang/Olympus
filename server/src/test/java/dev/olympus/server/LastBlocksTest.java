package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LastBlocksTest {
    private static final double NONE = Double.POSITIVE_INFINITY;

    @Test void theNearestWithThePieceKeepsReadyForTheNextBlock() {
        // Two bricks and a door. The first two of the crew have bricks, the third has the door, the last has nothing.
        double[][] far = {{12, 5, NONE, NONE}, {11, 4, NONE, NONE}, {NONE, NONE, 20, NONE}};
        assertEquals(1, LastBlocks.next(0, far), "the other one is nearer to the first and gets that");
        assertEquals(0, LastBlocks.next(1, far));
        assertEquals(2, LastBlocks.next(2, far));
        assertEquals(-1, LastBlocks.next(3, far));
    }

    @Test void whoeverHasTheOnlyDoorGoesToItsFrameAndNotToTheNextBoard() {
        // Two boards and the last door. The first one has the door and is also the nearest with boards.
        double[][] far = {{3, 9, 15}, {4, 8, 14}, {20, NONE, NONE}};
        assertEquals(2, LastBlocks.next(0, far));
        assertEquals(0, LastBlocks.next(1, far));
        assertEquals(1, LastBlocks.next(2, far));
    }

    @Test void nobodyKeepsReadyForTwo() {
        double[][] far = {{3}, {2}};
        assertEquals(0, LastBlocks.next(0, far));
        assertEquals(-1, LastBlocks.next(0, new double[0][]));
    }

    /** The end of the lodge of the 26th, with the boards for 1,8,12 and 4,11,4 on the roof at 11,9,1 and 12,9,1. */
    @Test void whoeverIsUpWithAPieceForTheRoofStaysUp() {
        assertTrue(LastBlocks.staysUp(9, 8));
        assertTrue(LastBlocks.staysUp(9, 11));
        assertFalse(LastBlocks.staysUp(1, 8), "from the yard one gets there first");
        assertFalse(LastBlocks.staysUp(9, 1), "a door is hung from below");
        assertFalse(LastBlocks.staysUp(3, 5), "and the hands reach this one from the ground");
        assertFalse(LastBlocks.staysUp(6, 11), "too far down for the ridge");
    }

    /** The three doors 12,1,1 and 13,1,1 and 23,1,6 of the lodge of the 26th, all with one builder. */
    @Test void eachDoorGetsABuilderOfItsOwn() {
        assertTrue(LastBlocks.sharesDoors(3, 1));
        assertTrue(LastBlocks.sharesDoors(3, 2));
        assertFalse(LastBlocks.sharesDoors(3, 3));
        assertFalse(LastBlocks.sharesDoors(1, 1));
        assertFalse(LastBlocks.sharesDoors(3, 0), "nobody has any yet");
        double[][] far = {{18, 9, 20}, {17, 8, 21}, {13, 12, 5}};
        assertEquals(1, LastBlocks.next(0, far));
        assertEquals(0, LastBlocks.next(1, far));
        assertEquals(2, LastBlocks.next(2, far));
    }

    @Test void whoeverWaitsWithADoorCanHangItFromThere() {
        assertTrue(LastBlocks.hangs(2, 1));
        assertTrue(LastBlocks.hangs(3, -2));
        assertFalse(LastBlocks.hangs(2, 0), "the others go in and out there");
        assertFalse(LastBlocks.hangs(1, 2), "it would face along the wall");
        assertFalse(LastBlocks.hangs(2, -2), "and from the corner nobody knows which way");
        assertFalse(LastBlocks.hangs(-2, 1), "from the hall it would face the other way");
    }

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

    @Test void onlyNewsEndsTheWalkToTheNextBlock() {
        assertTrue(LastBlocks.turnsBack(true, true, false));
        // It has opened on the way.
        assertTrue(LastBlocks.turnsBack(false, false, true));
        // It was open before, and this one found no place for it from there.
        assertFalse(LastBlocks.turnsBack(false, true, true));
        assertFalse(LastBlocks.turnsBack(false, false, false));
    }
}
