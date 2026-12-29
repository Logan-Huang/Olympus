package dev.olympus.server;

import java.util.List;

/**
 * Which log comes down next while the last ones still fall. A person cuts two logs, steps into the gap, looks up and keeps
 * the button down. The logs drop onto their head, so the whole trunk is one stop, and only what bounced off is walked for.
 */
final class TimberRun {
    private TimberRun() {}

    /** Blocks from the feet to the underside of the highest log in reach, for somebody who stands inside the trunk. */
    static final int OVERHEAD = 6;
    /** Logs in the air and on the ground at one time. More than any trunk that is cut without a lift. */
    static final int LOOSE = 24;
    /** Blocks above the feet from which on somebody on the steps in a trunk takes another step first. */
    static final int HIGH = 5;
    /** The swing itself ends at four and a half. */
    static final double SWING = 4.3;

    /**
     * One log of the tree that is being cut, as the worker sees it from here.
     * @param rise blocks above the floor of the trunk, @param trunk whether it stands over that floor
     * @param span to the point in the open that the swing would meet, or infinite when none shows
     */
    record Log(int rise, boolean trunk, double span) {
        boolean open() { return span <= SWING; }
    }

    /**
     * The log to cut without a walk around the tree, or -1 when the rest needs one or a lift: what is in reach from here, the
     * lowest first, and after that the trunk above the gap. A low crown hides the second log from outside. It is worth the leaf
     * in front of it at once, since nobody gets at the first one either before that leaf is gone.
     * @param gap cells cut from the floor of the trunk upward. Two of them are room to stand in
     */
    static int next(List<Log> logs, int gap) {
        int best = -1;
        for (int i = 0; i < logs.size(); i++) {
            var log = logs.get(i);
            if (!log.open() && !(log.trunk && log.rise <= OVERHEAD && (gap >= 2 || gap == 1 && log.rise == 1))) continue;
            if (best < 0 || before(log, logs.get(best))) best = i;
        }
        return best;
    }

    /** Whether this log comes down from the ground, without a limb to walk to and without a step in the trunk. */
    static boolean low(int rise, boolean trunk) { return trunk && rise <= OVERHEAD; }

    /** Ticks for a log to fall from the top and be ready to be picked up, and about what the next one in a trunk costs. */
    private static final int WORTH = 30;

    /**
     * Whether what is still missing stays where it is. Logs fall onto the head of whoever stands in the gap. One that is in no pack
     * and out of sight by then has come to rest on the crown, and the next tree gives another one sooner than waiting does.
     * @param unseen ticks since the last of them was in sight
     */
    static boolean leave(int missing, int unseen) { return missing > 0 && unseen >= WORTH * missing; }

    /** Whether a trunk begins so far above the walker that the way there leads up a bank. One block is a step on any ground. */
    static boolean uphill(double above) { return above >= 2; }

    /** Ticks after the last blow when the search for a log out of sight begins, and what a log from another tree costs, the way included. */
    static final int SEARCH = 40, PRICE = 90;

    /** When to give up a log that nobody has seen since it fell: as soon as the search has cost as much as another one, and at the latest after a look from every side. */
    static int search(int deadline, int missing) { return Math.min(deadline, SEARCH + PRICE * Math.max(1, missing)); }

    /** Ticks in which a log that falls onto the steps in a trunk comes to rest there and gets into the pack. */
    private static final int LANDING = 18;

    /**
     * Whether somebody on the steps still stands for the log that has just come off, with no other one in reach. The next step up would go into the cell
     * that it falls into. On the way down it comes along in the shaft and gets into the pack during the next blow.
     */
    static boolean waits(boolean lowering, int ticks) { return !lowering && ticks < LANDING; }

    private static boolean before(Log one, Log other) {
        if (one.open() != other.open()) return one.open();
        if (one.rise != other.rise) return one.rise < other.rise;
        return one.span < other.span;
    }
}
