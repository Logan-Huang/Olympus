package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimberRangeTest {
    @Test void aDryRoundTripLongerThanIdleExpiryStillRotatesTheNextBearing() {
        var map = new GroveMemory();
        var worker = java.util.UUID.randomUUID();
        map.missed(worker, 100);
        map.missed(worker, 200);
        int previous = map.failures(worker, 210);
        assertEquals(0, map.failures(worker, 8000));
        map.missed(worker, 8000, previous);
        assertEquals(3, map.failures(worker, 8001));
        assertNotEquals(GroveMemory.bearing("Iris", previous),
                GroveMemory.bearing("Iris", map.failures(worker, 8001)));
    }

    @Test void neverDispatchHungryOrInjuredWorkersSeekingAMeal() {
        assertTrue(MealPolicy.timberReady(13, 14));
        assertTrue(MealPolicy.timberReady(12, 18));
        assertFalse(MealPolicy.timberReady(12, 17));
        assertFalse(MealPolicy.timberReady(11, 20));
        assertFalse(MealPolicy.timberReady(20, 13));
    }

    @Test void sendOneGeneralScoutPerReportedGroveAndKeepSpeciesRequestsIndependent() {
        var map = new ForageMap();
        map.remember("oak_leaves", 425, 73, 0, 100);
        map.remember("birch_log", 460, 70, 12, 100);
        map.remember("sand", 4, 70, 0, 100);
        map.remember("spruce_log", TimberRange.RADIUS + 1, 82, 0, 100);
        assertEquals(425, map.lead("timber", 0, 0, 0, 0, TimberRange.RADIUS, 101).x());
        assertEquals(460, map.lead("timber", 0, 0, 0, 0, TimberRange.RADIUS, 102).x());
        assertNull(map.lead("timber", 0, 0, 0, 0, TimberRange.RADIUS, 103));
        assertEquals(460, map.lead("birch_log", 0, 0, 0, 0, TimberRange.RADIUS, 104).x());
        assertEquals(425, map.lead("timber", 0, 0, 0, 0, TimberRange.RADIUS, 2501).x());
    }
}
