package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * One count of the cells of a house that can be laid, spread over some ticks. A lodge has 1,240 cells, and all of them in one tick took the server 5 ms once in two
 * seconds, 66 at the worst. What it has found is only there when it is whole. Till then the crew goes by the last one. Pure, unit tested.
 */
final class RowCount {
    /** Cells that one tick looks at, about a millisecond, and cells that can be laid of which it keeps no more. */
    static final int LOOKED = 250, KEPT = 2_000;

    /** Cells of the plan whose rows are worked out so far. */
    int back;
    /** Blocks that have to wait for a cell for its row to count as a long one, the same for the whole count. */
    int row;
    private int next, kept;
    private boolean whole;
    private final Map<String, List<Integer>> open = new HashMap<>(), begins = new HashMap<>();

    /** @param next the first place in the order of the plan that is still open */
    RowCount(int next) { this.next = next; }

    /**
     * Goes on for one tick. True in the tick after the last look, since the choice at the end takes as long as the looks of one tick.
     * @param cells places in the order, @param look asked for each of them once, and calls {@link #keep} for one that can be laid
     */
    boolean goOn(int cells, IntConsumer look) {
        if (next >= cells || kept >= KEPT) return whole = true;
        for (int looks = 0; next < cells && looks < LOOKED && kept < KEPT; looks++) look.accept(next++);
        return false;
    }

    /** @param begins it is the first one of a long row */
    void keep(String item, int cell, boolean begins) {
        kept++;
        open.computeIfAbsent(item, key -> new ArrayList<>()).add(cell);
        if (begins) this.begins.computeIfAbsent(item, key -> new ArrayList<>()).add(cell);
    }

    /** Ticks from one count of so many cells to the next. A base of 20,000 takes longer to count than a crew waits between two. */
    static int again(int cells) { return Math.max(ScarceFirst.AGAIN, Math.ceilDiv(cells, LOOKED) + 1); }

    int next() { return next; }
    int kept() { return kept; }

    /** The cells that can be laid, by their item. */
    Map<String, List<Integer>> open() { return found(open); }
    /** Those of them that begin a long row. */
    Map<String, List<Integer>> begins() { return found(begins); }

    private Map<String, List<Integer>> found(Map<String, List<Integer>> cells) {
        if (!whole) throw new IllegalStateException("The count has only got to " + next);
        return cells;
    }
}
