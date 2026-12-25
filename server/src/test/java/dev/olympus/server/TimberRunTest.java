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
}
