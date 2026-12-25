package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StationRefusalTest {
    @Test void namesTheCommonestCauseFirst() {
        var refused = new StationRefusal();
        for (int i = 0; i < 5; i++) refused.count(StationRefusal.Cause.YARD);
        for (int i = 0; i < 7; i++) refused.count(StationRefusal.Cause.FOOTING);
        refused.count(StationRefusal.Cause.OCCUPIED);
        assertEquals("7 without dry footing, 5 in a work yard, 1 occupied", refused.text());
    }

    @Test void tellsReservedGroundFromBadGround() {
        var refused = new StationRefusal();
        refused.count(StationRefusal.Cause.FOOTING);
        refused.count(StationRefusal.Cause.OCCUPIED);
        assertFalse(refused.reserved());
        refused.count(StationRefusal.Cause.YARD);
        assertTrue(refused.reserved());
        assertEquals(1, refused.of(StationRefusal.Cause.YARD));
        assertEquals(0, refused.of(StationRefusal.Cause.EAVE));
    }
}
