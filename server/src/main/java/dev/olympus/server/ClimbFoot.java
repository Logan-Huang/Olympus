package dev.olympus.server;

/** Where a climb may begin, by how much higher its foot lies than the feet of whoever wants to go there. Pure. */
final class ClimbFoot {
    private ClimbFoot() {}

    /** As far as somebody steps down on the way there. */
    private static final int DOWN = 3;

    /** The own level, one step up or a short drop. */
    static boolean near(int rise) { return rise <= 1 && rise >= -DOWN; }

    /**
     * Too far down for a step, so somebody up on the house does not count it as a place to climb from. A click from there is one all the same, for
     * whoever stands in the yard: the corner post of a finished lodge has no other.
     */
    static boolean below(int rise) { return rise < -DOWN; }

    /** Whether feet at this height are up on the house and not in the yard. */
    static boolean aloft(int feet, int ground) { return feet > ground + DOWN; }
}
