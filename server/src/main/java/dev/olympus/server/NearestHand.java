package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Who lays one of the last blocks. Each of them opens up when the one before it stands, and went to whoever asked first:
 * once to somebody 25 blocks away, with two builders idle right beside it. Now the one who asks leaves it to the idle mate
 * who is clearly nearest. That mate has the first look at it, for a short while only. Pure: the site hands in the distances.
 *
 * <p>Holds no more blocks than a crew calls its last ones, see {@link LastBlocks#few}.
 */
final class NearestHand<W> {
    /** Blocks that a mate has to be nearer. Less is not worth the change. */
    static final double NEARER = 8;
    /** Ticks a mate has for the first look, and ticks until the same block may be left to somebody again. */
    static final int LOOK = 40, AGAIN = 200;
    /** The distance of somebody up on a pillar with the block in reach. That one goes before everybody. */
    static final double IN_REACH = Double.NEGATIVE_INFINITY;

    private record Offer<W>(W to, int until) {}

    private final Map<Integer, Offer<W>> open = new HashMap<>();
    private final Map<Integer, Integer> again = new HashMap<>();

    /** @param far how far each mate has to go, in blocks. NaN for one who cannot take it. @return its number, or -1 */
    static int of(double own, double[] far) {
        int best = -1;
        for (int i = 0; i < far.length; i++) if (far[i] <= own - NEARER && (best < 0 || far[i] < far[best])) best = i;
        return own == IN_REACH ? -1 : best;
    }

    /** A distance for the log. */
    static String shown(double far) { return far == IN_REACH ? "\"in reach\"" : Double.isNaN(far) ? "\"no way\"" : String.valueOf((int) far); }

    boolean may(int block, int now) { return !open.containsKey(block) && again.getOrDefault(block, 0) <= now; }

    void leave(int block, W to, int now) {
        open.put(block, new Offer<>(to, now + LOOK));
        again.put(block, now + AGAIN);
    }

    /** A block that was left to this builder, or -1. */
    int of(W who) {
        for (var e : open.entrySet()) if (e.getValue().to.equals(who)) return e.getKey();
        return -1;
    }

    /** Taken, or looked at in vain. Anybody may have it now. */
    void settled(int block) { open.remove(block); }

    /** Nobody came for these in time. */
    void lapsed(int now, IntConsumer free) {
        if (open.isEmpty()) return;
        open.entrySet().removeIf(e -> {
            if (e.getValue().until > now) return false;
            free.accept(e.getKey());
            return true;
        });
    }
}
