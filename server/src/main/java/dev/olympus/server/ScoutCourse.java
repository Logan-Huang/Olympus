package dev.olympus.server;

/**
 * The way of one scout on foot, in blocks from where it set out. It goes on for as long as it gets on. Ticks alone ended it before: 2,400 for a way of 512 blocks, and on a hill
 * they were gone after 270. Whoever comes no nearer to the next corner for {@link #PATIENCE} ticks, at a lake or a cliff, goes on to the one after it. The walk ends with the
 * last corner, at dusk, for hunger or wounds, and after {@code 40,000} ticks as each trip does. Pure, unit tested.
 */
final class ScoutCourse {
    static final int PATIENCE = 1_200;
    /** So close to a corner everything there has been seen, and so many blocks nearer count as getting on. */
    private static final int THERE = 24, STEP = 8, SHARE = 8;

    private final Scouts.Way way;
    private int corner, idle;
    private double nearest = Double.MAX_VALUE;
    private boolean skipped;

    ScoutCourse(Scouts.Way way) { this.way = way; }

    Scouts.Way way() { return way; }

    /** Somebody else has to walk the rest. What nobody gets to is no rest. */
    boolean open() { return corner < 2 && !skipped; }

    boolean done() { return corner > 1; }

    double x() { return -Math.sin(Math.toRadians(yaw())) * way.reach(); }
    double z() { return Math.cos(Math.toRadians(yaw())) * way.reach(); }
    private float yaw() { return corner == 0 ? way.from() : way.to(); }

    String side() { return Scouts.sides(way).get(Math.min(corner, 1)); }

    /** Now and then on the way. @param passed ticks since the last time */
    void at(double x, double z, int passed) {
        if (done()) return;
        double left = Math.hypot(x() - x, z() - z);
        if (left <= Math.min(THERE, way.reach() / SHARE)) {
            corner++;
            nearest = Double.MAX_VALUE;
            idle = 0;
        } else if (left <= nearest - STEP) {
            nearest = left;
            idle = 0;
        } else if ((idle += passed) >= PATIENCE) skip();
    }

    /** No way on to this corner. */
    void skip() {
        corner++;
        nearest = Double.MAX_VALUE;
        idle = 0;
        skipped = true;
    }
}
