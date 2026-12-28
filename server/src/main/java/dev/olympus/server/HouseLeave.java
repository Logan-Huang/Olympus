package dev.olympus.server;

import java.util.function.Supplier;

/**
 * When a builder who stands in a finished house goes out of it by the door. No ordinary walk opens one, and whoever only waits in there
 * fails no walk that anybody could notice. So it comes before the next piece of work, and before any search for a place to stand: from a
 * shut room every one of those finds nothing. At the lodge s09-idle-five the last three slabs waited in such a room for the rest of the run.
 */
final class HouseLeave {
    /** Ticks between two looks at the house around the body, and after a way out that failed. */
    static final int LOOK = 10, AGAIN = 200;
    private int next = Integer.MIN_VALUE;
    private Skill walk;

    /** @param way the walk out of the finished house around the body, or null where there is none */
    Skill start(int now, Supplier<Skill> way) {
        if (now < next) return null;
        next = now + LOOK;
        return walk = way.get();
    }

    /** Whether this was the walk out. Then it is over, and one that failed is not begun again at once. */
    boolean over(Skill step, boolean out, int now) {
        if (step == null || step != walk) return false;
        walk = null;
        next = now + (out ? LOOK : AGAIN);
        return true;
    }
}
