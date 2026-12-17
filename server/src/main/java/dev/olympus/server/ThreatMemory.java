package dev.olympus.server;

/**
 * A brief memory of a witnessed danger. A hidden attacker cannot update its position here.
 * Retreat a little beyond the alert distance to avoid toggling inputs at the boundary.
 */
final class ThreatMemory {
    private static final int LIFETIME = 20;
    private double sourceX;
    private double sourceZ;
    private int observed;
    private boolean known;

    record Escape(double x, double z) {}

    static double alertRange(double health) {
        return health <= 8 ? 9 : 5;
    }

    void observe(int tick, double x, double z) {
        observed = tick;
        sourceX = x;
        sourceZ = z;
        known = true;
    }

    Escape escape(int tick, double x, double z, double health) {
        if (!known || tick - observed >= LIFETIME) {
            known = false;
            return null;
        }
        double dx = x - sourceX;
        double dz = z - sourceZ;
        double distance = Math.hypot(dx, dz);
        double target = alertRange(health) + 2;
        if (distance >= target - 0.6) {
            known = false;
            return null;
        }
        // When overlapping, there is no preferred direction. The navigator still checks the route.
        if (distance < 0.001) return new Escape(x + target, z);
        return new Escape(sourceX + target * dx / distance, sourceZ + target * dz / distance);
    }
}
