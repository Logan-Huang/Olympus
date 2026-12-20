package dev.olympus.server;

/**
 * Whether a long walk can run straight into a leg it planned on the way, instead of stopping to look again
 * (ADR 0029). The settled look keeps the same books: a gain resets the stall count, a look without gain adds
 * to it, and the look that would mark a pocket, clear a crown or give up is always taken standing still.
 */
final class LegRelay {
    /** A look counts as progress once the walk is this much nearer the goal than its best so far. */
    static final double GAIN = 0.5;
    /** Looks without gain after which the walked patch is a pocket and the next look plans wider. */
    static final int POCKET = 3;
    /** A crown-clearing timber trip may open a leaf step after this many looks without gain. */
    static final int CROWN = 2;

    private LegRelay() {}

    enum Verdict { GAINED, CONTINUE, LOOK }

    /**
     * @param distance from the body to the goal on arrival at the end of a leg
     * @param best the nearest the walk has been at the end of a leg so far
     * @param stale looks without gain so far
     * @param timber the walk may open a leaf step when stalled
     */
    static Verdict judge(double distance, double best, int stale, boolean timber) {
        if (!Double.isFinite(distance) || distance < 0 || Double.isNaN(best) || stale < 0) return Verdict.LOOK;
        if (distance < best - GAIN) return Verdict.GAINED;
        return stale + 1 < (timber ? CROWN : POCKET) ? Verdict.CONTINUE : Verdict.LOOK;
    }
}
