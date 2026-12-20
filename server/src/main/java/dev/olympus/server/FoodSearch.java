package dev.olympus.server;

/**
 * An outward spiral of look-out points around home, starting on the worker's own bearing.
 * Coordinates only: every leg is still walked over terrain the player can see, and a point
 * that is protected, claimed or unreachable is simply skipped. Consecutive points are about
 * one stride apart and successive turns are one sweep apart, so a 40-block view covers the
 * ground between them without circling the doorstep.
 */
final class FoodSearch {
    /** A planned stop, its distance from home and how many points were planned before it. */
    record Point(int x, int z, int radius, int index) {}

    /** Coordinates only. Implementations must not read unseen terrain. */
    interface Usable { boolean test(int x, int z); }

    static final int FIRST = 20;
    /** Distance between successive turns of the spiral. */
    static final int SWEEP = 40;
    /** Arc length between consecutive points. */
    static final int STRIDE = 28;
    static final int LIMIT = 120;

    private final int homeX, homeZ, limit;
    private final double bearing;
    private final int turn;
    private double theta;
    private int index;

    /** Minecraft yaw: 0 faces +Z, 90 faces −X. {@code clockwise} alternates neighbours' sweeps. */
    FoodSearch(int homeX, int homeZ, int bearingDegrees, boolean clockwise, int limit) {
        if (limit < FIRST || limit > 192) throw new IllegalArgumentException("Search radius out of range");
        this.homeX = homeX;
        this.homeZ = homeZ;
        this.bearing = Math.toRadians(Math.floorMod(bearingDegrees, 360));
        this.turn = clockwise ? 1 : -1;
        this.limit = limit;
    }

    static double radius(double theta) {
        return FIRST + SWEEP * theta / (2 * Math.PI);
    }

    /** The farthest ring planned so far. */
    int reached() { return (int) Math.min(limit, Math.round(radius(theta))); }

    boolean exhausted() { return radius(theta) > limit; }

    /** The next usable point, or null once the spiral passes the limit. Each call checks a bounded number of points. */
    Point next(Usable usable) {
        for (int checks = 0; checks < 64 && !exhausted(); checks++) {
            double r = radius(theta);
            double angle = bearing + turn * theta;
            int x = homeX + (int) Math.round(-Math.sin(angle) * r);
            int z = homeZ + (int) Math.round(Math.cos(angle) * r);
            var point = new Point(x, z, (int) Math.round(r), index++);
            theta += STRIDE / Math.max(r, FIRST);
            if (usable.test(x, z)) return point;
        }
        return null;
    }

    /** The stride of the walk from one planned point to the next. */
    static double gap(Point a, Point b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z());
    }
}
