package dev.olympus.server;

import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntBinaryOperator;

/**
 * Which trees grow where, as far as somebody of the crew has seen their leaves. The chart of the surface tells how many leaves there are and not of which tree.
 * So the leaves of a chunk are shared out in the proportion in which people have seen them. A chunk where nobody has seen any counts for nothing.
 * Pure, unit tested.
 */
final class KnownWoods {
    /** Chunks that are remembered. The one that nobody has looked at for the longest time goes first. */
    static final int LIMIT = 1_024;
    /** Columns of leaves for each log: a small oak or birch has five logs under some twenty of them. */
    static final int COLUMNS = 4;
    private final LinkedHashMap<Long, Map<String, BitSet>> chunks = new LinkedHashMap<>();

    private static long key(int x, int z) { return (long) x << 32 | z & 0xffffffffL; }

    /** The tree that has these leaves, or null for what gives no wood. */
    static String wood(String leaves) {
        if (!leaves.endsWith("_leaves")) return null;
        String tree = leaves.endsWith("_poplar_leaves") ? "poplar" : leaves.substring(0, leaves.length() - 7);
        return CraftPlan.woods().contains(tree) ? tree : null;
    }

    void seen(String item, int x, int z) {
        String wood = wood(item);
        if (wood == null) return;
        long key = key(x >> 4, z >> 4);
        var here = chunks.get(key);
        chunks.putLast(key, here == null ? here = new TreeMap<>() : here);
        here.computeIfAbsent(wood, tree -> new BitSet(256)).set((x & 15) | (z & 15) << 4);
        if (chunks.size() > LIMIT) chunks.pollFirstEntry();
    }

    /**
     * Logs of each wood in the trees around a place, by the chunks whose middle lies within range. With 64 blocks that is a look at 81 of them.
     * @param leaves columns of leaves that the chart has for a chunk now, so a felled wood counts no more
     */
    Map<String, Integer> logs(int x, int z, int range, IntBinaryOperator leaves) {
        var columns = new TreeMap<String, Integer>();
        for (int cx = x - range >> 4; cx <= x + range >> 4; cx++) for (int cz = z - range >> 4; cz <= z + range >> 4; cz++) {
            var here = chunks.get(key(cx, cz));
            if (here == null || Math.hypot(cx * 16 + 8 - x, cz * 16 + 8 - z) > range) continue;
            int there = leaves.applyAsInt(cx, cz), seen = here.values().stream().mapToInt(BitSet::cardinality).sum();
            here.forEach((wood, cells) -> columns.merge(wood, there * cells.cardinality() / seen, Integer::sum));
        }
        columns.replaceAll((wood, count) -> count / COLUMNS);
        columns.values().removeIf(count -> count == 0);
        return columns;
    }
}
