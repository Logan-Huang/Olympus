package dev.olympus.server;

import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/**
 * Pieces that a crew burns while the house goes up, such as the stone bricks under its walls. They come out of the furnaces a few at a
 * time. Those at the site go into the next open cells, and nothing is laid over one of these before. What stands over any other open cell of
 * the kind does not wait: three lodges of the 25th stood at 150 to 200 of 1,240 blocks for 1,200 ticks and more with up to 260 boards and
 * logs beside them, because nothing went on top of an open lowest course. Pure and unit tested.
 */
final class LatePieces {
    private LatePieces() {}

    /** Open cells looked at for the next ones. */
    static final int MOST = 4_096;

    /** Whether a piece comes out of a furnace, or is crafted from what does. */
    static boolean burnt(String item) { return SmeltPlan.product(item) != null; }

    /** Pieces in a pack, with those that the bench makes of what has come out of the furnace. */
    static int held(String item, Map<String, Integer> pack) {
        var product = SmeltPlan.product(item);
        int have = pack.getOrDefault(item, 0);
        return product == null || product.id().equals(item) ? have : have + product.items(pack.getOrDefault(product.id(), 0));
    }

    /**
     * The cells that so many pieces go into: first those under a post, which gets its only face there, then in the order of the plan.
     * At most two passes over {@link #MOST} cells.
     */
    static BitSet next(int[] order, int from, int pieces, IntPredicate open, IntPredicate post) {
        var next = new BitSet();
        int end = Math.min(order.length, from + MOST), left = pieces;
        for (int pass = 0; pass < 2; pass++) for (int k = from; k < end && left > 0; k++)
            if (open.test(order[k]) && post.test(order[k]) == (pass == 0)) {
                next.set(order[k]);
                left--;
            }
        return next;
    }

    /**
     * The open cells with the longest rows of blocks on them, one for each builder who has a piece. In three lodges of the 26th the middle column of a gable
     * waited 700 to 1,700 ticks for its next brick, each time with bricks at the site, while 45 to 66 of them went to cells with half as much on them.
     * @param row how many blocks wait for a cell one after the other, @param least cells with fewer do not count
     */
    static List<Integer> highest(List<Integer> cells, IntUnaryOperator row, int least, int builders) {
        // Each is asked once, and not for every comparison: there are up to 2,000.
        return cells.stream().map(t -> new int[] {t, row.applyAsInt(t)}).filter(cell -> cell[1] >= least).sorted((a, b) -> b[1] - a[1]).limit(builders).map(cell -> cell[0]).toList();
    }
}
