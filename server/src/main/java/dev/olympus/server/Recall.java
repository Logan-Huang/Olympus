package dev.olympus.server;

/** When a walk that comes no nearer to its goal looks up the way the crew went before, and what came of it. */
final class Recall {
    /** Ticks without coming nearer. Round a house or a pond a walk needs no more than that. */
    static final int ASTRAY = 40;
    private static final double NEARER = 1;
    /** Remembered places looked at in one tick, by somebody who walks on meanwhile, and how often one walk asks. */
    private static final int STEPS = 200, OFTEN = 3;

    private double nearest = Double.POSITIVE_INFINITY;
    private int since, asked;
    private TrailWalk way;

    /** Whether it is time to look for one. Whoever comes nearer again by themselves needs none. */
    boolean asks(double left, int now) {
        if (left < nearest - NEARER) {
            nearest = left;
            since = now;
            way = null;
        }
        return way == null && asked < OFTEN && now - since >= ASTRAY;
    }

    /** @param known null when there is nothing to look through */
    void begin(TrailWalk known, int now) {
        asked++;
        since = now;
        way = known;
    }

    /** The way once it is found, and only once. Null while the search goes on, and when it leads lower than the walk may go. */
    TrailWalk found(int lowest) {
        if (way == null || !way.look(STEPS)) return null;
        var known = way;
        way = null;
        return known.leads(lowest) ? known : null;
    }
}
