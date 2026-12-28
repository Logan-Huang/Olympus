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
    /** Ticks for a mate who lays something else first. A gift and the way back with it took as long. */
    static final int BUSY = 300;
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

    /** The one who has claimed it is still on the way, and this mate is clearly nearer by now. NaN is no way there. */
    static boolean nearer(double own, double claimed) { return own <= claimed - NEARER; }

    /** Ticks for which a block stays with the one who has got it for the shorter way. */
    static final int STAYS = 400;

    /**
     * Whether a block may change hands for the shorter way at all. At a lodge of the 26th two who met on their way round the house took the third last log from each
     * other six times in 420 ticks, and turned round each time. That each of them keeps off it for a while did not help: near the end everybody forgets that every 60 ticks.
     * @param before the tick in which it last did so, or null
     */
    static boolean changes(Integer before, int now) { return before == null || now - before >= STAYS; }

    /** A distance for the log. */
    static String shown(double far) { return far == IN_REACH ? "\"in reach\"" : Double.isNaN(far) ? "\"no way\"" : String.valueOf((int) far); }

    boolean may(int block, int now) { return !open.containsKey(block) && again.getOrDefault(block, 0) <= now; }

    void leave(int block, W to, int now) { leave(block, to, now, LOOK); }

    /** @param look ticks until anybody may have it */
    void leave(int block, W to, int now, int look) {
        open.put(block, new Offer<>(to, now + look));
        again.put(block, now + look + AGAIN - LOOK);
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
