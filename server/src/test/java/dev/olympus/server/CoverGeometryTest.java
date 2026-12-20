package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class CoverGeometryTest {
    @Test void checksNearbyStancesFirstAndStaysLocal() {
        int previous = -1;
        for (var offset : CoverGeometry.OFFSETS) {
            int distance = offset.x() * offset.x() + offset.z() * offset.z();
            assertTrue(distance >= previous && distance <= 25);
            previous = distance;
        }
        assertEquals(81, CoverGeometry.OFFSETS.stream().distinct().count());
    }

    @Test void wallFacesShooterAndRejectsCloseOverlap() {
        assertEquals(new CoverGeometry.Offset(0, 1), CoverGeometry.wall(-2, 12));
        assertEquals(new CoverGeometry.Offset(-1, -1), CoverGeometry.wall(-8, -7));
        assertNull(CoverGeometry.wall(0.1, 0));
        assertNull(CoverGeometry.wall(1, -1));
    }

    @Test void evadeAcrossTheShotAndAwayFromTheSource() {
        var left = CoverGeometry.evade(0, 0, 0, 12, true);
        var right = CoverGeometry.evade(0, 0, 0, 12, false);
        assertEquals(3, left.x());
        assertEquals(-3, right.x());
        assertEquals(-4, left.z());
        assertEquals(-4, right.z());
        assertTrue(Double.isFinite(CoverGeometry.evade(1, 1, 1, 1, false).x()));
    }

    @Test void onlyClosingDownwardMotionInReachIsADive() {
        assertTrue(CoverGeometry.diving(83, 82.4, 8));
        assertFalse(CoverGeometry.diving(83, 83.4, 8));
        assertFalse(CoverGeometry.diving(83, 82.95, 8));
        assertFalse(CoverGeometry.diving(83, 82.4, 10));
    }
}
