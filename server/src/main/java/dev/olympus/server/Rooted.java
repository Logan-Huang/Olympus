package dev.olympus.server;

/**
 * Whether a builder gets away from the cell it stands in. A way may be right and the feet still not find into it, and then every walk
 * begins and ends in the same place: at a lodge of the 26th one stood like that in the opening of the last window for 8,000 ticks, and
 * each new walk said again that there was a way. So this counts what the body does and asks no route. Pure.
 */
final class Rooted {
    /** Walks that failed in one cell, with the ticks they took at least, and the ticks after which it needs no failure. */
    static final int WALKS = 3, TRIED = 120, TICKS = 400;
    /** So long after it was last asked nobody waits for its place any more. */
    static final int ASKS = 300;

    private long cell = Long.MIN_VALUE;
    private int walks, ticks, asked, again;

    /** Once in a tick: where the feet are, and whether they are on a walk. */
    void at(long feet, boolean walking) {
        if (feet != cell) clear();
        cell = feet;
        if (walking) ticks++;
    }

    /** A walk is over and did not get there. */
    void failed() { walks++; }

    /** A mate has come with the block that belongs where this one stands. */
    void asked(int now) {
        if (asked == 0 || now - again > ASKS) asked = now;
        again = now;
    }

    boolean stuck(int now) { return walks >= WALKS && ticks >= TRIED || ticks >= TICKS || asked > 0 && now - again <= ASKS && now - asked >= TICKS; }

    /** It has laid a block from here, or is on another way out. */
    void clear() { walks = ticks = asked = again = 0; }

    @Override public String toString() { return "walks:" + walks + ",ticks:" + ticks + ",asked:" + asked; }
}
