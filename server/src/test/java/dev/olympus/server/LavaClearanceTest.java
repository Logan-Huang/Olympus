package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class LavaClearanceTest {
    /** Squared distances from lava at {@code lava} for a straight tunnel of treads at x = 0 .. length-1. */
    private static double[] tunnel(int length, int lava) {
        var away = new double[length];
        for (int x = 0; x < length; x++) away[x] = (double) (x - lava) * (x - lava);
        return away;
    }

    @Test void lavaIsLeftWellBehindNotByOneTread() {
        // Lava opened at x=9 can still flow to x=6 on level ground; one tread back from x=7 is not clear.
        assertEquals(4, LavaClearance.retreat(tunnel(8, 9), 7, 4, 5));
    }

    @Test void aShortTrailBacksOffAsFarAsItGoes() {
        assertEquals(0, LavaClearance.retreat(tunnel(3, 4), 2, 4, 5));
    }

    @Test void noTreadAwayFromTheLavaMeansNoRetreat() {
        // The only earlier treads lead toward the lava: stay put and abandon the heading instead.
        assertEquals(-1, LavaClearance.retreat(tunnel(4, -2), 0, 4, 5));
        assertEquals(-1, LavaClearance.retreat(new double[0], 0, 4, 5));
        assertEquals(-1, LavaClearance.retreat(new double[]{9, 4}, 2, 16, 5));
    }

    @Test void theCurrentTreadNeedNotBeRecordedYet() {
        // Prospect checks for lava before recording the tread it just reached (index = trail length).
        assertEquals(3, LavaClearance.retreat(tunnel(7, 8), 7, 1, 5));
    }

    @Test void aSpillBehindTheMinerCutsOffTheFarSideOfTheTunnel() {
        // Daedalus was two blocks past the spill. The tunnel mouth was
        // five blocks away, with the lava directly on the route.
        assertEquals(-1, LavaClearance.retreat(tunnel(8, 5), 7, 4, 5));
        assertEquals(2, LavaClearance.retreat(new double[]{25, 1, 9}, 3, 4, 5));
    }

    @Test void theSearchLooksAtMostTwelveTreadsBack() {
        // Treads 0..19 all within 4 blocks except the start: only the last twelve are considered.
        var away = new double[20];
        java.util.Arrays.fill(away, 9);
        away[0] = 100;
        assertEquals(19, LavaClearance.retreat(away, 20, 4, 5));
    }

    @Test void theNetherNeedsMoreRoom() {
        assertEquals(5, LavaClearance.blocks(false));
        assertEquals(8, LavaClearance.blocks(true));
    }

    @Test void theDeepDarkIsLeftAsFarBehindAsAsked() {
        // One tread each block, sculk at the head of the tunnel.
        var away = new double[60];
        for (int i = 0; i < away.length; i++) away[i] = (60 - i) * (60 - i);
        assertEquals(28, LavaClearance.before(away, 60, 32));
        // Nothing that far away: back to the first tread.
        assertEquals(0, LavaClearance.before(away, 60, 64));
        assertEquals(0, LavaClearance.before(new double[]{4}, 1, 32));
    }

    @Test void nobodyTriesTheSameCaveForGood() {
        for (int round = 1; round < 5; round++) {
            assertEquals(6, LavaClearance.retrace(round, 6));
            assertEquals(18, LavaClearance.retrace(round, 18));
        }
        assertEquals(32, LavaClearance.retrace(5, 18));
        assertEquals(96, LavaClearance.retrace(7, 6));
    }
}
