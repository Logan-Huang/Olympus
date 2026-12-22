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
    private double keep;
    private boolean known;

    record Escape(double x, double z) {}

    double sourceX() { return sourceX; }
    double sourceZ() { return sourceZ; }

    static double alertRange(double health) {
        return health <= 8 ? 9 : 5;
    }

    /** An archer aims at where the runner stands. Already moving at a walk is a better answer than a stop to sidestep. */
    static boolean outrunning(double speed, boolean shield) { return !shield && speed > 0.07; }

    /**
     * Once under way a runner keeps going. Turning around for whoever is at the heels lets the rest of a crowd catch up.
     * A pursuer that still lands its blows after a second is faster and has to be met.
     */
    static boolean underWay(int running, double speed, boolean hit) {
        return running < 8 || speed > 0.07 && (running < 20 || !hit);
    }

    static boolean closing(double fromX, double fromZ, double toX, double toZ, double x, double z) {
        double now = Math.hypot(x - toX, z - toZ);
        return now <= 2.85 && now + 0.045 < Math.hypot(x - fromX, z - fromZ);
    }

    /** The observed danger was killed. Do not retreat from where it fell. */
    void forget() { known = false; }

    void observe(int tick, double x, double z) { observe(tick, x, z, 0); }

    /** A danger that reaches further than a fist, to be left at least this far behind. */
    void observe(int tick, double x, double z, double keep) {
        this.keep = keep;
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
        double target = Math.max(alertRange(health) + 2, keep);
        if (distance >= target - 0.6) {
            known = false;
            return null;
        }
        // When overlapping, there is no preferred direction. The navigator still checks the route.
        if (distance < 0.001) return new Escape(x + target, z);
        return new Escape(sourceX + target * dx / distance, sourceZ + target * dz / distance);
    }
}
