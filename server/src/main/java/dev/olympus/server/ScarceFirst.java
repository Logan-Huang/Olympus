package dev.olympus.server;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

/**
 * Where the pieces go while there are fewer of a kind than open cells for it. At a lodge 66 cells were open for bricks and three to
 * nine of them came at a time. They went to the nearest cells, many of those with nothing on top, while columns one block wide waited
 * for fourteen bricks one after the other, and the beams of the roof for the columns.
 *
 * <p>And which cells begin a row that ends after everything else, however many pieces there are. Another lodge had 1,224 of its 1,240 blocks
 * after 9,200 ticks and was built after 12,700. The last sixteen were two columns in one gable. Their lowest logs had been open for 2,700
 * ticks, while the one builder with logs in the pack laid twenty elsewhere, and then one column after the other. Pure.
 */
final class ScarceFirst {
    private ScarceFirst() {}

    /** Ticks between two looks at what is open and what is there. */
    static final int AGAIN = 40;
    /** Cells to choose from for each piece, or somebody would cross the whole site with every one of them. */
    static final int CHOICE = 2;
    /** Blocks that have to wait for a cell before it begins a row at all. */
    static final int ROW = 3;

    /**
     * How many blocks have to wait for a cell, one after the other, for its row to end after the rest of the house.
     * @param left blocks of the whole house, @param crew builders at the site
     */
    static int row(int left, int crew) { return Math.max(ROW, Math.ceilDiv(left, Math.max(1, crew))); }

    /** More than any row is long. */
    private static final int POST = 1_000;

    /**
     * What a cell counts for while its kind is short: the blocks that wait for it one after the other, and a cell under a post that does not stand yet before all
     * others. The post has no other face, and boards and beams hang on posts from both sides. In the order of a lodge 257 of its 1,240 blocks can be laid
     * without a brick, and 523 with the sixteen under the posts.
     */
    static int due(int chain, boolean post) { return post ? POST + chain : chain; }

    /** Whether somebody else should get a piece for a row. @param open rows that wait for one, @param able builders with one who lay no other row */
    static boolean another(int open, int able) { return open > able; }

    /** Steps of a way up to which somebody with work of its own brings pieces for another row, sixty ticks on foot with the turns. */
    static final int STEPS = 12;

    /**
     * Whether that way is worth it. At a lodge somebody came home with 24 logs while fifteen cells were free for them, and carried eleven of
     * those to a mate on the ridge for 792 ticks. @param steps none without a known way
     */
    static boolean near(int steps) { return steps > 0 && steps <= STEPS; }

    /** Blocks to each side of a pillar that are in reach from one of its steps. */
    static final int REACH = 4;

    /**
     * Whether this cell goes in before the row, because its builder is up on a pillar beside it. At a lodge of the 26th somebody with ten logs came down from
     * the pillar at a corner post after one log of it, for a row of nine at the other end of the house. The next log of the post came 1,040 ticks later, with
     * a new pillar. At eleven lodges somebody came down 45 times with a cell in reach that was held back, some of them because the pieces were short.
     * @param dx blocks from the pillar, @param dz the same along the other side
     */
    static boolean fromHere(int dx, int dz) { return Math.max(Math.abs(dx), Math.abs(dz)) <= REACH; }

    /** Takes out the cells that have been laid or taken on since a count over several ticks began, and the kinds without any left. */
    static void strike(Map<String, List<Integer>> open, BitSet done, BitSet busy) {
        open.values().removeIf(cells -> {
            cells.removeIf(cell -> done.get(cell) || busy.get(cell));
            return cells.isEmpty();
        });
    }

    /** What a builder gives of its pieces for another row. It goes on with the rest. */
    static int half(int held) { return held / 2; }

    /**
     * The least number of blocks that have to wait for a cell, one after the other, before it gets a piece now. 0 when there are enough for all.
     * @param chains that number for each open cell, in any order
     */
    static int least(int[] chains, int pieces) {
        int cells = CHOICE * pieces;
        if (pieces <= 0 || chains.length <= cells) return 0;
        var sorted = chains.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length - cells];
    }
}
