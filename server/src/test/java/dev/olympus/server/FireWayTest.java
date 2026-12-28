package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class FireWayTest {
    /** r7-n110-idle: from 148, 63, 222 to the furnace at 161, 70, 198, for 1,110 ticks. */
    @Test void whoeverStandsAtThePondCountsForSixtyTicksAndNoLonger() {
        var way = new FireWay();
        double away = Math.sqrt(13 * 13 + 7 * 7 + 24 * 24);
        for (int tick = 0; tick <= 1110; tick++) {
            way.at("161, 70, 198", away, tick);
            assertEquals(tick <= 60, way.comes(tick), "tick " + tick);
        }
    }

    @Test void whoeverWalksCountsAllTheWay() {
        var way = new FireWay();
        for (int tick = 0; tick < 180; tick++) {
            way.at("furnace", 36 - 0.2 * tick, tick);
            assertTrue(way.comes(tick), "tick " + tick);
        }
    }

    @Test void threeBlocksAreNotNearer() {
        var way = new FireWay();
        way.at("furnace", 30, 0);
        for (int tick = 1; tick <= 60; tick++) way.at("furnace", 27, tick);
        assertTrue(way.comes(60));
        assertFalse(way.comes(61), "bobbing in the water");
        way.at("furnace", 26, 61);
        assertTrue(way.comes(61), "four blocks after all");
        assertTrue(way.comes(121));
        assertFalse(way.comes(122));
    }

    @Test void theNextFurnaceIsANewWay() {
        var way = new FireWay();
        way.at("one", 5, 0);
        way.at("two", 9, 70);
        assertTrue(way.comes(130));
        way.at(null, 0, 200);
        assertTrue(way.comes(900), "on no way at all");
    }

    @Test void aMateWhoComesNearerIsEnough() {
        assertTrue(FireWay.ahead(true, false, 28, 9));
        assertFalse(FireWay.ahead(false, false, 28, 9));
    }

    @Test void whoeverIsNearerGoesWhenTheWallStandsStill() {
        assertFalse(FireWay.ahead(true, true, 28, 9), "the one at the pond, in the first sixty ticks as well");
        assertTrue(FireWay.ahead(true, true, 9, 28), "that one is there first");
        assertFalse(FireWay.ahead(false, true, 9, 28));
    }

    @Test void fifteenPiecesAreFetchedAlthoughOneStandsAtThePond() {
        int others = FireWay.ahead(false, true, 28, 9) ? 1 : 0;
        assertTrue(FireLeave.takes(15, others, true, false));
        assertFalse(FireLeave.takes(15, 1, true, false), "so it was before");
    }

    @Test void anErrandEndsWhereItBegan() {
        assertTrue(FireWay.rooted(0));
        assertTrue(FireWay.rooted(1.4));
        assertFalse(FireWay.rooted(2));
    }
}
