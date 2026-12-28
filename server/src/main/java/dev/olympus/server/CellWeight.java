package dev.olympus.server;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.PriorityQueue;
import java.util.stream.IntStream;

/**
 * What waits for a cell at this moment. {@link CellChain} knows it for the plan, and this for what is still open of it. While few cells are free the
 * way there matters less than that: at a lodge of the 26th the first log of the row along one eave was open for 1,640 ticks, with 17 to 78 logs in packs at
 * the site and people without work, and 26 of the last 43 blocks waited for it. Pure.
 */
final class CellWeight {
    /** Cells followed from one. */
    static final int MOST = 64;
    /** Blocks that the crew lays at the same time at one place. */
    static final int BESIDE = 4;
    /** From this weight on a cell comes before the way there, and before the courses under it. */
    static final int HEAVY = 3;
    /** Blocks of a way for each point of the weight, and the points that count. The whole site is some forty blocks across. */
    static final int PULL = 4, POINTS = 16;

    /** Both for a plan: what waits for its cells, and how long those rows are before the first block is laid. Reads nothing but the plan, so any thread may ask. */
    record Rows(CellWeight weights, int[] longest) {
        /** @param beneath the target that each one waits for because it is below, or -1 */
        static Rows of(SchematicPlan plan, int[] beneath) {
            var waits = CellChain.waits(plan, beneath);
            return new Rows(new CellWeight(plan.rank, waits), CellChain.lengths(plan.rank, waits));
        }
    }

    /** The cells from the last of the order to the first. */
    private final int[] back, rank;
    private final int[][] after;

    /** @param waits for each cell those it waits for. Only the ones that come before it in the order count, so nothing goes round. */
    CellWeight(int[] rank, int[][] waits) {
        this.rank = rank;
        back = IntStream.range(0, rank.length).boxed().sorted(Comparator.comparingInt(t -> -rank[t])).mapToInt(t -> t).toArray();
        var many = new int[rank.length];
        for (int t = 0; t < rank.length; t++) for (int o : waits[t]) if (rank[o] < rank[t]) many[o]++;
        after = Arrays.stream(many).mapToObj(int[]::new).toArray(int[][]::new);
        for (int t = 0; t < rank.length; t++) for (int o : waits[t]) if (rank[o] < rank[t]) after[o][--many[o]] = t;
    }

    /**
     * For each open cell the longest row of open blocks that wait for it one after the other. One look at each cell and at each of its neighbours that waits.
     * @param done blocks that stand already
     * @param into takes the numbers, 0 for what stands
     * @param from cells that this count has gone over already, @param most those that it goes over now. The others keep the number of the last count meanwhile.
     * @return cells gone over so far
     */
    int rows(BitSet done, int[] into, int from, int most) {
        int until = Math.min(back.length, from + most);
        for (int k = from; k < until; k++) {
            int t = back[k];
            int longest = 0;
            if (!done.get(t)) for (int o : after[t]) if (!done.get(o)) longest = Math.max(longest, into[o] + 1);
            into[t] = longest;
        }
        return until;
    }

    /** The longest row of blocks that still wait for this cell, and a quarter of all that do, directly or over others. No more than {@link #MOST} are looked at. */
    int of(int cell, BitSet done) {
        var steps = new HashMap<Integer, Integer>();
        var next = new PriorityQueue<Integer>(Comparator.comparingInt(t -> rank[t]));
        steps.put(cell, 0);
        next.add(cell);
        int longest = 0;
        // In the order of the plan, so all ways to a cell are known when its turn comes.
        while (!next.isEmpty()) {
            int t = next.remove(), step = steps.get(t) + 1;
            for (int o : after[t]) {
                if (done.get(o) || !steps.containsKey(o) && steps.size() > MOST) continue;
                if (!steps.containsKey(o)) next.add(o);
                steps.merge(o, step, Math::max);
                longest = Math.max(longest, step);
            }
        }
        return longest + Math.ceilDiv(steps.size() - 1, BESIDE);
    }

    /**
     * Fewer cells are free than hands are there, or these are the last blocks. Then most of the crew has left: at a lodge of the 26th seven were there for ten logs
     * of the last 23. That did not count as few, and everybody chose by the way alone.
     */
    static boolean tight(int free, int hands, boolean few) { return free > 0 && (few || free < hands); }

    /** Blocks of a way that somebody goes further for a cell of this weight. */
    static int pull(int weight) { return PULL * Math.min(weight, POINTS); }

    /**
     * What a builder gives for such a cell. It keeps what it is laying itself.
     * @param lays cells of the same kind that it is about to lay from where it stands
     */
    static int spare(int held, int lays) { return Math.max(ScarceFirst.half(held), held - lays); }
}
