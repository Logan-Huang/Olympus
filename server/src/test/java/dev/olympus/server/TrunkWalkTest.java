package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TrunkWalkTest {
    /** Half a trunk and half a body. */
    private static final double TOUCHING = 0.5 + 0.3;

    @Test void theWalkEndsBesideTheTrunkFromEverySide() {
        for (int degrees = 0; degrees < 360; degrees += 15) for (double off = 1.5; off < 4.5; off += 0.7) {
            double x = 7.5 + off * Math.cos(Math.toRadians(degrees)), z = -3.5 + off * Math.sin(Math.toRadians(degrees));
            var way = TrunkWalk.way(x, z, 7, -4);
            double dx = Math.abs(7.5 - x - way[0]), dz = Math.abs(-3.5 - z - way[1]);
            assertEquals(TrunkWalk.BESIDE, Math.max(dx, dz), 1e-9);
            assertTrue(Math.max(dx, dz) > TOUCHING, "the body stays clear of the log that is being cut");
            assertEquals(0, way[0] * (-3.5 - z) - way[1] * (7.5 - x), 1e-9, "straight at the trunk");
        }
    }

    @Test void whoeverStandsBesideItOrInsideStays() {
        assertNull(TrunkWalk.way(0.5, 1.39, 0, 0));
        assertNull(TrunkWalk.way(1.39, 1.39, 0, 0), "beside its corner");
        assertNull(TrunkWalk.way(0.5, 0.5, 0, 0));
    }

    @Test void theSlideAfterAWalkIsKnown() {
        // A walk at full pace, 0.216 a tick, of which the ground leaves 0.546 for the next one.
        double slide = 0, speed = 0.216 * 0.546;
        for (double v = speed; v > 1e-4; v *= 0.546) slide += v;
        assertTrue(slide <= TrunkWalk.COAST * speed + 1e-3 && slide > 0.95 * TrunkWalk.COAST * speed, "slides " + slide);
    }
}
