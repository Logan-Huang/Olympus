package dev.olympus.server;

import dev.olympus.server.TrekPlan.Spot;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class TrekPlanTest {
    @Test void aDirectLegRunsStraightAndNeverPastTheGoal() {
        var far = TrekPlan.leg(0, 0, new Spot(300, 0), 0);
        assertEquals(TrekPlan.LEG, far.x(), 1e-6);
        assertEquals(0, far.z(), 1e-6);
        var near = TrekPlan.leg(0, 0, new Spot(0, 12), 0);
        assertEquals(12, near.z(), 1e-6);
    }

    @Test void refusedLegsSwingToAlternatingSidesAndWiden() {
        var goal = new Spot(200, 0);
        double widest = 0;
        for (int detour = 1; detour <= TrekPlan.SWINGS; detour++) {
            var leg = TrekPlan.leg(0, 0, goal, detour);
            assertEquals(TrekPlan.LEG / 2, Math.hypot(leg.x(), leg.z()), 1e-6);
            assertEquals(detour % 2 == 1, leg.z() > 0, "detour " + detour);
            double swing = Math.toDegrees(Math.abs(Math.atan2(leg.z(), leg.x())));
            assertEquals(30 * ((detour + 1) / 2), swing, 1e-6);
            widest = Math.max(widest, swing);
        }
        assertEquals(120, widest, 1e-6);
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
}
