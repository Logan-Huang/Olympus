package dev.olympus.server;

import java.util.List;

/**
 * Whoever stands on a stone in the water has no way on foot, and the ways of the site swim nowhere. A long walk does by itself, but
 * nobody sent one off: a builder with all the logs stood like that for 9,200 ticks, and in the scene it took 420. Pure.
 */
final class Ashore {
    private Ashore() {}

    /** Ticks before the same builder tries again. */
    static final int AGAIN = 400;
    /**
     * So far up or down a mate still counts as on the same ground. Down it is more: from a tree top five blocks up a builder with the last
     * boards of a lodge set off for a mate 35 blocks away on the hillside, while others stood close by below, and swam in circles for 2,261 ticks.
     */
    private static final int RISE = 3, FALL = 8;
    /** Ticks without coming any nearer until somebody else is looked for. */
    static final int PATIENCE = 200;

    /**
     * @param places where this mate gets to on foot, counted no further than it takes to know that these are enough
     * @param rise   how much higher it stands
     */
    record Mate(int places, int rise, double away) {}

    /** So few places are a stone or a ledge, and somebody of the crew has more. With nobody better off the site is like that. */
    static boolean cutOff(int places, int few, List<Mate> mates) { return places <= few && mates.stream().anyMatch(m -> m.places > few); }

    /** The nearest mate on the same ground who can walk about, or -1. */
    static int nearest(int few, List<Mate> mates) {
        int best = -1;
        for (int i = 0; i < mates.size(); i++) {
            var m = mates.get(i);
            if (m.places > few && m.rise <= RISE && m.rise >= -FALL && (best < 0 || m.away < mates.get(best).away)) best = i;
        }
        return best;
    }

    /**
     * So near to the mate somebody is ashore. The usual two and a half blocks are no way at all to one who stands on the bank right beside the stone: a builder was
     * there before the first step, twice, and the house stood 1,110 ticks for the furnace they could not get to.
     */
    static double near(double away) { return away > 3.5 ? 2.5 : 1; }
}
