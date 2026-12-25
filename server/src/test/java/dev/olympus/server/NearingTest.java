package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class NearingTest {
    /** The tick at which the walk is given up, or -1. */
    private static int lost(int ticks, java.util.function.IntToDoubleFunction distance) {
        var nearing = new Nearing(200);
        for (int t = 1; t <= ticks; t++) if (nearing.lost(distance.applyAsDouble(t), t)) return t;
        return -1;
    }

    @Test
    void toAndFroOnARoofIsNoWalk() {
        // Twelve blocks over the goal, between nine and nineteen blocks away, always on the move.
        int end = lost(3400, t -> 14 + 5 * Math.cos(t / 20.0));
        assertFalse(end < 200 || end > 300, "Given up at " + end);
    }

    @Test
    void theWayRoundAHouseMayLeadAwayFirst() {
        // From the middle of a wall of 26 to a place right behind it: 13 along, 16 past the gable, 13 back, at 0.22 a tick.
        assertEquals(-1, lost(190, t -> {
            double way = t * 0.22, x = way < 13 ? way : way < 29 ? 13 : 42 - way, z = way < 13 ? 16 : way < 29 ? 29 - way : 0;
            return Math.hypot(x, z);
        }));
    }

    @Test
    void aLongWalkGoesOn() {
        assertEquals(-1, lost(5000, t -> 1100 - t * 0.2));
        // A slow one too, as long as it gains a block now and then.
        assertEquals(-1, lost(5000, t -> 60 - t * 0.01));
    }
}
