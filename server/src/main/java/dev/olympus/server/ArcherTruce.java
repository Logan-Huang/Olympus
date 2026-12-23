package dev.olympus.server;

/**
 * Nobody stands in front of an archer for good. One across a gap comes into view, is lost behind an edge and comes into view
 * again, and every time the job stops for a fight that cannot start. After half a minute without a mark on either side the
 * worker goes back to its job and looks at archers further off no more, until one of them does hurt it. A flying arrow is
 * still blocked. Pure, unit tested.
 */
final class ArcherTruce {
    /** Ticks on one spot before it, and ticks it lasts. */
    static final int PATIENCE = 600, REST = 1200;
    /** Somebody that has walked further than this is getting on, and an archer unseen for this long is another matter. */
    static final int REACH = 16, GAP = 200;
    /** An archer this close can be reached. */
    static final double NEAR = 5;
    private double x, y, z, health;
    private int since, last, until;
    private boolean facing;

    boolean holds(int now) { return now < until; }

    /**
     * Once a tick.
     *
     * @param facing whether an archer holds this worker up right now
     * @param hit    whether the worker has landed a blow on it
     * @return whether a truce begins with this tick
     */
    boolean tick(int now, boolean facing, boolean hit, double px, double py, double pz, double hp) {
        boolean hurt = hp < health - 0.4;
        health = hurt ? hp : Math.max(health, hp);
        if (holds(now)) {
            if (hurt) until = 0;
            return false;
        }
        if (now - last > GAP) this.facing = false;
        if (!facing) return false;
        last = now;
        double dx = px - x, dy = py - y, dz = pz - z;
        if (!this.facing || hit || hurt || dx * dx + dy * dy + dz * dz > REACH * REACH) {
            this.facing = true;
            x = px;
            y = py;
            z = pz;
            health = hp;
            since = now;
            return false;
        }
        if (now - since < PATIENCE) return false;
        until = now + REST;
        this.facing = false;
        health = hp;
        return true;
    }
}
