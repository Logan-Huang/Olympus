package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;

/**
 * Cells that take several pieces, as a double slab or a clump of candles, with some of them laid. Those have left the pack, so the
 * bill must not name them any more: with the first half of a double slab in place the crew counted one slab too few, and somebody
 * went to the trees for it. Pure, unit tested.
 */
final class PartLaid {
    private final Map<Integer, Integer> laid = new HashMap<>();

    int of(int target) { return laid.getOrDefault(target, 0); }

    /** Pieces that stand there and that the bill still names. They have left the pack, so for that long they count as if they were in it. */
    int loose(int target, int standing) { return Math.max(0, standing - of(target)); }

    /** @return how many more stand there now than the bill has been told, below zero when some have gone */
    int stands(int target, int pieces) {
        int before = of(target);
        if (pieces > 0) laid.put(target, pieces);
        else laid.remove(target);
        return pieces - before;
    }

    /** The cell is finished, or open again as a whole. @return the pieces that the bill has been told already */
    int over(int target) {
        var before = laid.remove(target);
        return before == null ? 0 : before;
    }
}
