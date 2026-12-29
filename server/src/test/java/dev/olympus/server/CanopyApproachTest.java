package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CanopyApproachTest {
    private static final String LOG = "spruce_log", LEAF = "spruce_leaves";
    private final ForageMap map = new ForageMap();
    private final ForageMap.Dispatch first = new ForageMap.Dispatch(), next = new ForageMap.Dispatch();

    private ForageMap.Patch offer(ForageMap.Dispatch trip, int tick) {
        return map.lead(LOG, 40, 0, 0, 0, MaterialTrip.KNOWN, tick, trip);
    }

    @Test void threeStalledLegsFarFromTheReportOnlyDeferThisScout() {
        map.remember(LEAF, 594, 90, 0, 100);
        var lead = offer(first, 101);
        assertEquals(554, lead.distance(40, 0));
        for (int stalls = 1; stalls <= 2; stalls++) {
            first.passing(lead, 40, 0);
            assertFalse(map.abandonReport(first, LOG, lead, 110 + stalls, stalls, false));
            assertNull(offer(next, 110 + stalls));
        }
        first.passing(lead, 40, 0);
        assertTrue(map.abandonReport(first, LOG, lead, 113, 3, false));
        assertNull(offer(first, 114), "final pocket recheck");
        assertEquals(lead, offer(next, 114), "a blocked walk never inspected the crown");
        map.release(next);
        map.remember(LEAF, 595, 92, 1, 400);
        assertNull(offer(first, 514), "normal retry after another sighting of the same crown");
        assertEquals(595, offer(null, 515).x());
        assertNull(offer(first, 2512));
        assertEquals(595, offer(first, 2513).x());
    }

    @Test void aScoutThatComesNoNearerLeavesTheCrownToTheNextOneOnly() {
        map.remember(LEAF, 594, 90, 0, 100);
        var lead = offer(first, 101);
        assertTrue(map.defer(first, lead, 300));
        assertNull(offer(first, 301));
        assertEquals(lead, offer(next, 301));
        map.release(next);
        map.remember(LEAF, 598, 92, 1, 400);
        assertNull(offer(first, 2699), "also when the next one has seen it from close by");
        assertEquals(598, offer(first, 2700).x());
        assertFalse(map.defer(null, lead, 2701), "a trip for the crew notes that by itself");
    }

    @Test void twoBlockedRoutesLeaveOtherCrownsAndDirectStemsAvailable() {
        map.remember(LEAF, 594, 90, 0, 100);
        map.remember(LEAF, 602, 90, 0, 100);
        var a = offer(first, 101);
        assertEquals(594, a.x());
        assertTrue(map.abandonReport(first, LOG, a, 200, 3, false));
        var b = offer(first, 201);
        assertEquals(602, b.x());
        assertTrue(map.abandonReport(first, LOG, b, 300, 3, false));
        assertNull(offer(first, 301));
        assertEquals(a, offer(next, 301));
        map.remember(LOG, 594, 85, 0, 302);
        assertEquals(LOG, offer(first, 303).item());
    }

    @Test void reachingViewThenBackingAwayStillCountsAsACloseApproach() {
        map.remember(LEAF, 594, 90, 0, 100);
        var lead = offer(first, 101);
        first.passing(lead, 594 - Sight.VIEW, 0);
        first.passing(lead, 594 - Sight.VIEW - 5, 0);
        assertTrue(map.abandonReport(first, LOG, lead, 500, 3, false));
        assertNull(offer(next, 2899));
        assertEquals(lead, offer(next, 2900));
    }

    @Test void refreshAcrossTheViewBoundaryCannotReassignTheSameSquare() {
        int edge = 40 + Sight.VIEW;
        map.remember(LEAF, edge + 1, 90, 0, 100);
        var lead = offer(first, 101);
        first.passing(lead, 40, 0);
        assertTrue(map.abandonReport(first, LOG, lead, 199, 3, false));
        map.remember(LEAF, edge, 90, 0, 200);
        assertNull(offer(first, 200));
        var close = offer(next, 200);
        assertEquals(edge, close.x());
        assertTrue(map.abandonReport(next, LOG, close, 210, 3, false));
        assertNull(offer(null, 211), "the second scout started in range");
    }

    @Test void forbiddenFoliageAndStalledDirectTrunksKeepTheirSharedCooldown() {
        map.remember(LEAF, 594, 90, 0, 100);
        var lead = offer(first, 101);
        assertTrue(map.abandonReport(first, LOG, lead, 200, 3, true));
        assertNull(offer(next, 201));
        map.remember(LOG, 594, 85, 0, 202);
        var stem = offer(next, 203);
        assertEquals(LOG, stem.item());
        assertTrue(map.abandonReport(next, LOG, stem, 300, 3, false));
        assertNull(offer(first, 2699));
        assertEquals(stem, offer(first, 2700));
    }
}
