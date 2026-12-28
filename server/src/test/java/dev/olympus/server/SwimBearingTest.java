package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SwimBearingTest {
    /** A swimmer makes about a block in ten ticks. */
    private static final double PACE = 0.1;

    /** Swims from the middle of an open lake until it is so far from there. */
    private static int out(double shore, int limit) {
        var bearing = new SwimBearing();
        double x = 0, z = 0;
        for (int tick = 1; tick <= limit; tick++) {
            bearing.clear(x, z);
            double way = Math.toRadians(bearing.choice() * 45);
            x -= Math.sin(way) * PACE;
            z += Math.cos(way) * PACE;
            if (Math.hypot(x, z) >= shore) return tick;
        }
        return -1;
    }

    @Test void aWideLakeIsCrossedAndNotCircled() {
        int ticks = out(60, 2_400);
        assertTrue(ticks > 0 && ticks < 700, "ticks " + ticks);
    }

    @Test void aBearingThatBringsNothingEnds() {
        var bearing = new SwimBearing();
        for (int tick = 0; tick < SwimBearing.LEG; tick++) bearing.clear(5, 5);
        assertEquals(1, bearing.choice());
    }

    @Test void anEdgeEndsItSooner() {
        var bearing = new SwimBearing();
        for (int tick = 0; tick < SwimBearing.LEG / 8; tick++) bearing.blocked();
        assertEquals(1, bearing.choice());
    }

    @Test void theNextOneIsMeasuredFromWhereItBegan() {
        var bearing = new SwimBearing();
        // Far along the first one, then a wall, then a current that holds the swimmer where it is.
        for (int tick = 0; tick < 100; tick++) bearing.clear(0, tick * PACE);
        while (bearing.choice() == 0) bearing.blocked();
        int first = bearing.choice();
        for (int tick = 0; tick < SwimBearing.LEG; tick++) bearing.clear(0, 10);
        assertEquals(first + 1, bearing.choice());
    }
}
