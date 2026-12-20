package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Stances are tried near to far. Project the arrow line onto a neighboring wall, using only seen positions. */
final class CoverGeometry {
    record Offset(int x, int z) {}
    static final List<Offset> OFFSETS = offsets();

    private CoverGeometry() {}

    private static List<Offset> offsets() {
        var options = new ArrayList<Offset>();
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++)
            if (x * x + z * z <= 25) options.add(new Offset(x, z));
        options.sort(Comparator.comparingInt(c -> c.x * c.x + c.z * c.z));
        return List.copyOf(options);
    }

    static Offset wall(double dx, double dz) {
        double major = Math.max(Math.abs(dx), Math.abs(dz));
        if (major <= 1.5) return null;
        return new Offset((int) Math.rint(dx / major), (int) Math.rint(dz / major));
    }

    /** When there is no nearby cover, step across the shot while increasing distance. */
    static ThreatMemory.Escape evade(double x, double z, double enemyX, double enemyZ, boolean left) {
        double dx = x - enemyX;
        double dz = z - enemyZ;
        double len = Math.hypot(dx, dz);
        if (len < 0.01) return new ThreatMemory.Escape(x + 4, z);
        double side = left ? 3 : -3;
        return new ThreatMemory.Escape(x + (4 * dx - side * dz) / len, z + (4 * dz + side * dx) / len);
    }

    static boolean diving(double oldY, double newY, double distanceSquared) {
        return newY + 0.08 < oldY && distanceSquared <= 9;
    }
}
