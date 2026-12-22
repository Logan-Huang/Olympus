package dev.olympus.server;

import dev.olympus.server.TrekPlan.Spot;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class TrekPlanTest {
    @Test void travellersDigInBeforeMonstersAppearAndLeaveOnceTheyBurn() {
        assertFalse(TrekPlan.dark(6_000));
        assertFalse(TrekPlan.dark(TrekPlan.EVENING - 1));
        assertTrue(TrekPlan.dark(TrekPlan.EVENING));
        assertTrue(TrekPlan.dark(13_000) && TrekPlan.dark(18_000));
        assertTrue(TrekPlan.dark(23_000), "The dead have not burnt yet");
        assertFalse(TrekPlan.dark(TrekPlan.MORNING));
        assertFalse(TrekPlan.dark(0));
    }

    @Test void searchStopsSpiralOutwardWithoutARepeat() {
        for (int quarter = 0; quarter < 4; quarter++) {
            var start = new Spot(100.5, -40.5);
            var seen = new HashSet<Spot>();
            Spot before = start;
            double reach = 0;
            for (int n = 0; n < 48; n++) {
                var stop = TrekPlan.stop(start, n, 48, quarter);
                assertTrue(seen.add(stop), "repeat at " + n);
                assertNotEquals(start, stop);
                // Consecutive stops are neighbours, so the walk between them never crosses old ground.
                assertEquals(48, stop.distance(before.x(), before.z()), 1e-6);
                before = stop;
                reach = Math.max(reach, stop.distance(start.x(), start.z()));
            }
            // A full seven by seven grid.
            assertEquals(Math.hypot(3, 3) * 48, reach, 1e-6);
        }
        assertNotEquals(TrekPlan.stop(new Spot(0, 0), 0, 48, 0), TrekPlan.stop(new Spot(0, 0), 0, 48, 1));
        assertThrows(IllegalArgumentException.class, () -> TrekPlan.stop(new Spot(0, 0), -1, 48, 0));
    }

    @Test void aWalkerNoticesASmallPoolBesideTheWay() {
        // Walking 48 blocks south over level ground, ten glances a tick. Pools are five blocks square.
        for (int start = 0; start < 5000; start += 500) for (int side = -24; side <= 24; side += 3) {
            int hits = 0, n = start;
            for (double z = 0; z < 48; z += 0.22) for (int i = 0; i < 10; i++) {
                var look = TrekPlan.gaze(n++);
                assertTrue(Math.abs(look.turn()) <= 100 && look.pitch() >= -10 && look.pitch() <= 30, "Out of view");
                if (look.pitch() <= 0) continue;
                double reach = 1.62 / Math.tan(Math.toRadians(look.pitch())), turn = Math.toRadians(look.turn());
                double x = -Math.sin(turn) * reach, at = z + Math.cos(turn) * reach;
                if (Math.abs(x - side) < 2.5 && Math.abs(at - 24) < 2.5) hits++;
            }
            assertTrue(hits >= 1, "Pool " + side + " blocks aside was met " + hits + " times");
        }
    }
}
