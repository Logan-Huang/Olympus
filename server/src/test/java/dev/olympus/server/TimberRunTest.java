package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimberRunTest {
    private static final double HIDDEN = Double.POSITIVE_INFINITY;
    private static TimberRun.Log trunk(int rise, double span) { return new TimberRun.Log(rise, true, span); }

    @Test void theLowestLogInReachComesFirst() {
        assertEquals(1, TimberRun.next(List.of(trunk(3, 2.4), trunk(1, 1.2), trunk(2, 1.6)), 0));
        assertEquals(1, TimberRun.next(List.of(new TimberRun.Log(4, false, 3.5), new TimberRun.Log(4, false, 2.5)), 0));
    }

    @Test void aLogBehindTheCrownIsReachedFromInsideTheTrunk() {
        assertEquals(0, TimberRun.next(List.of(trunk(3, HIDDEN), trunk(4, HIDDEN)), 2));
        assertEquals(-1, TimberRun.next(List.of(trunk(3, HIDDEN), trunk(4, HIDDEN)), 1), "there is no room to stand in it yet");
        assertEquals(1, TimberRun.next(List.of(trunk(3, HIDDEN), trunk(4, 3.9)), 2), "from here before a step");
    }

    @Test void theSecondLogBehindALowLeafIsNextAtOnce() {
        assertEquals(0, TimberRun.next(List.of(trunk(1, HIDDEN), trunk(2, HIDDEN)), 1));
        assertEquals(-1, TimberRun.next(List.of(trunk(1, HIDDEN)), 0), "nothing of the trunk is cut yet");
        assertEquals(-1, TimberRun.next(List.of(new TimberRun.Log(1, false, HIDDEN)), 1), "no limb is worth that");
    }

    @Test void sevenLogsComeDownFromTheGroundAndTheEighthNeedsALift() {
        assertEquals(0, TimberRun.next(List.of(trunk(6, HIDDEN)), 2));
        assertEquals(-1, TimberRun.next(List.of(trunk(7, HIDDEN)), 2));
        assertEquals(-1, TimberRun.next(List.of(trunk(7, 5.4)), 2));
    }

    @Test void aTreeWithALimbOrAnEighthLogIsNoLowTree() {
        assertTrue(TimberRun.low(0, true));
        assertTrue(TimberRun.low(6, true));
        assertFalse(TimberRun.low(7, true), "that one needs a lift");
        assertFalse(TimberRun.low(4, false), "that one is a limb");
    }

    @Test void nobodyWaitsForOneLogOnTheCrown() {
        assertFalse(TimberRun.leave(1, 29), "it may still be falling");
        assertTrue(TimberRun.leave(1, 30));
        assertFalse(TimberRun.leave(4, 60), "four of them are worth a longer look");
        assertFalse(TimberRun.leave(0, 500), "nothing is missing");
    }

    @Test void aLimbOutOfReachWaitsForItsOwnWalk() {
        assertEquals(-1, TimberRun.next(List.of(new TimberRun.Log(4, false, 5)), 2));
        assertEquals(-1, TimberRun.next(List.of(), 2));
    }

    @Test void aSearchCostsNoMoreThanTheLogsThatItIsFor() {
        assertEquals(130, TimberRun.search(319, 1));
        assertEquals(220, TimberRun.search(319, 2));
        assertEquals(319, TimberRun.search(319, 4), "after a look from every side it is over in any case");
        assertEquals(130, TimberRun.search(175, 0), "in the pack, but still on record");
    }

    @Test void nobodyWaitsForALogOnTheWayDown() {
        assertTrue(TimberRun.waits(false, 1), "the next step would go into the cell that it falls into");
        assertTrue(TimberRun.waits(false, 17));
        assertFalse(TimberRun.waits(false, 18));
        assertFalse(TimberRun.waits(true, 1), "in the shaft it falls along");
    }

    @Test void aTrunkUpOnABankIsReachedOverTheBank() {
        assertTrue(TimberRun.uphill(10));
        assertTrue(TimberRun.uphill(2));
        assertFalse(TimberRun.uphill(1), "a step on any ground");
        assertFalse(TimberRun.uphill(-3), "down the bank at the walker's own height");
    }
}
