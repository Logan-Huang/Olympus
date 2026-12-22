package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;

/** Horizontal eye-height rays pass over a one-block cage. Aim lower in four overlapping bands. */
final class SpawnerSweep {
    static final int RANGE = 32;
    static final double HEIGHT = .10;
    private static final int TURNS = 64;
    record Offset(double x, double z) {}
    private static final List<List<Offset>> RAYS = bearings();

    private SpawnerSweep() {}

    static boolean withinRange(double dx, double dy, double dz) {
        return dx * dx + dy * dy + dz * dz <= RANGE * RANGE;
    }

    static List<Offset> at(int turn) {
        return RAYS.get(Math.floorMod(turn, TURNS));
    }

    // Eight rays per turn. Interleave bearings while walking and avoid trigonometry on every tick.
    private static List<List<Offset>> bearings() {
        var turns = new ArrayList<List<Offset>>(TURNS);
        for (int i = 0; i < TURNS; i++) {
            double fraction = (i * 37 % TURNS) / (double) TURNS;
            var rays = new ArrayList<Offset>(8);
            ring(rays, fraction, 4, RANGE);
            ring(rays, fraction, 2, 14);
            ring(rays, fraction, 1, 6);
            ring(rays, fraction, 1, 2.5);
            turns.add(List.copyOf(rays));
        }
        return List.copyOf(turns);
    }

    private static void ring(List<Offset> rays, double fraction, int count, double radius) {
        for (int i = 0; i < count; i++) {
            double angle = (i + fraction) * (2 * Math.PI / count);
            rays.add(new Offset(radius * Math.cos(angle), radius * Math.sin(angle)));
        }
    }
}
