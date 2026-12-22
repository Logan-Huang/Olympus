package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpawnerSightTest {
    @Test void includesTheBoundaryAndUsesAllThreeAxes() {
        assertTrue(SpawnerSweep.withinRange(-32, 0, 0));
        assertTrue(SpawnerSweep.withinRange(0, -32, 0));
        assertFalse(SpawnerSweep.withinRange(-32, 1, 0));
        assertFalse(SpawnerSweep.withinRange(23, 0, -23));
        assertFalse(SpawnerSweep.withinRange(-32.01, 0, 0));
    }

    @Test void stationarySweepIntersectsEveryUnobscuredFloorCageOnTheGrid() {
        var rays = new java.util.ArrayList<SpawnerSweep.Offset>();
        for (int turn = 0; turn < 64; turn++) {
            assertEquals(8, SpawnerSweep.at(turn).size());
            rays.addAll(SpawnerSweep.at(turn));
        }
        for (int x = -32; x <= 32; x++) for (int z = -32; z <= 32; z++) {
            if (x == 0 && z == 0 || !SpawnerSweep.withinRange(x, 0, z)) continue;
            boolean hit = false;
            for (var ray : rays) {
                // Closest point on the ray segment below the top of a one-block cage.
                double t = (x * ray.x() + z * ray.z()) / (ray.x() * ray.x() + ray.z() * ray.z());
                t = Math.clamp(t, .621 / (1.62 - SpawnerSweep.HEIGHT), 1);
                if (Math.abs(x - t * ray.x()) < .5 && Math.abs(z - t * ray.z()) < .5) {
                    hit = true;
                    break;
                }
            }
            assertTrue(hit, "blind spot at " + x + ", " + z);
        }
    }
}
