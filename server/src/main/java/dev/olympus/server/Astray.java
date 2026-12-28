package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;

/**
 * Who has been away from the site for long without being out for anything. Nobody counts on the pack of such a one. At a lodge of the 25th
 * somebody whose way home was blocked walked about 160 blocks away with twenty-two logs, and six were short in the wall. Pure.
 */
final class Astray {
    /** Longer than a walk home of three hundred blocks. */
    static final int LONG = 1200;
    private final Map<String, Integer> last = new HashMap<>();

    /** Whether an errand to a place close by has brought nothing for longer than any way home from there. Pure. */
    static boolean stuck(int still) { return still > LONG; }

    /** @param here on the site, or out for something the house needs. Whoever is new has as long to get here. */
    boolean gone(String alias, boolean here, int now) {
        if (here) last.put(alias, now);
        return now - last.computeIfAbsent(alias, k -> now) > LONG;
    }
}
