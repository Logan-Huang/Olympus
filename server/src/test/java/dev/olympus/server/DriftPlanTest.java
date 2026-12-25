package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DriftPlanTest {
    /** Follow the plan until it says that the goal can be cut from here. */
    private static int walk(int dx, int dy, int dz) {
        int x = 0, y = 0, z = 0, steps = 0, turn = 0;
        while (true) {
            var step = DriftPlan.next(dx - x, dy - y, dz - z, turn);
            if (step == null) return steps;
            if (Math.max(Math.abs(dx - x), Math.abs(dz - z)) <= 1) turn++;
            assertTrue(Math.abs(step.rise()) <= 1);
            x += step.side().x;
            z += step.side().z;
            y += step.rise();
            assertTrue(++steps < 80, "never arrives at " + List.of(dx, dy, dz));
        }
    }

    @Test void arrivesFromEverySideAndHeight() {
        for (int dx = -9; dx <= 9; dx += 3) for (int dy = -12; dy <= 12; dy += 3) for (int dz = -9; dz <= 9; dz += 3) {
            int steps = walk(dx, dy, dz);
            assertTrue(steps <= Math.abs(dx) + Math.abs(dz) + 2 * Math.abs(dy) + 8, dx + "," + dy + "," + dz + " took " + steps);
        }
    }

    @Test void staysWhereTheFaceCanBeCut() {
        assertNull(DriftPlan.next(2, 3, 1, 0));
        assertNull(DriftPlan.next(0, -1, 1, 0));
        assertNotNull(DriftPlan.next(2, 0, 2, 0), "a corner is farther than an arm");
        assertEquals(1, DriftPlan.next(4, 6, 0, 0).rise());
        assertEquals(-1, DriftPlan.next(4, -6, 0, 0).rise());
    }

    @Test void triesTheSidesNearestToTheGoalWhenOneIsShut() {
        var others = DriftPlan.others(3, 5, DriftPlan.Side.EAST);
        assertEquals(DriftPlan.Side.SOUTH, others.getFirst());
        assertEquals(new HashSet<>(List.of(DriftPlan.Side.NORTH, DriftPlan.Side.SOUTH)), new HashSet<>(others));
    }
}
