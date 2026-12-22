package dev.olympus.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Pure dependency ordering for an arbitrary plan. Every target becomes available once its vanilla
 * support cells are ordered. A free-standing block also needs one earlier face neighbor or the ground.
 * Work proceeds in bands of four layers so fittings follow the floor they belong to. Fluids come last.
 */
final class SchematicOrder {
    private SchematicOrder() {}

    static final int BAND = 4;
    /**
     * Stages within a band. Doors and gates close a room, so they wait until every solid band is placed
     * and workers can still walk in and out. Fluids and floating plants run after everything else.
     */
    static final int FOUNDATION = 0, SOLID = 1, SHAPED = 2, GRAVITY = 3, ATTACHED = 4, PAIRED = 5,
            CLOSING = 6, FLUID = 7, ON_FLUID = 8;

    /** One target. deps are other target indices that vanilla needs before this block can survive. */
    record Target(int x, int y, int z, int stage, int[] deps, boolean support, boolean strict) {}

    /** A temporary block under an otherwise floating cell, placed before it and removed at the end. */
    record Temp(int x, int y, int z, int forTarget) {}

    record Result(int[] order, int[] rank, List<Temp> temps, BitSet unsupported) {
        int band(Target t) { return bandOf(t); }
    }

    /** A speculative lookout is for unseen upper work only. A predicted click has its own route. */
    static boolean needsLookout(int layer, int heightAboveWorker, int misses, int observedAt, int confirmed) {
        return layer >= 2 && heightAboveWorker > 0 && misses >= 2 && observedAt != confirmed;
    }

    static int bandOf(Target t) {
        return t.stage >= FLUID ? 127 : t.stage == CLOSING ? 126 : Math.min(125, t.y / BAND);
    }

    private static long key(Target t, long sequence, int index) {
        return (long) bandOf(t) << 56 | (long) t.stage << 52 | (long) Math.min(t.y, 1023) << 42
                | Math.min(sequence, (1L << 21) - 1) << 21 | index;
    }

    /**
     * @param targets  cells to place
     * @param grid     target index per local cell, or -1
     * @param free     local cells that stay empty in the finished plan and may hold a temporary column
     */
    static Result order(List<Target> targets, int width, int height, int length, int[] grid, BitSet free) {
        int n = targets.size();
        if (n >= 1 << 21) throw new IllegalArgumentException("Too many targets");
        var dependents = new int[n][];
        int[] counts = new int[n];
        for (var t : targets) for (int d : t.deps) counts[d]++;
        for (int i = 0; i < n; i++) dependents[i] = new int[counts[i]];
        Arrays.fill(counts, 0);
        for (int i = 0; i < n; i++) for (int d : targets.get(i).deps) dependents[d][counts[d]++] = i;
        int[] missing = new int[n];
        for (int i = 0; i < n; i++) missing[i] = targets.get(i).deps.length;
        var ordered = new BitSet(n);
        var anchored = new BitSet(n);
        var queued = new BitSet(n);
        var queue = new PriorityQueue<Long>();
        long[] sequence = {0};
        int plane = width * length;
        var order = new int[n];
        int[] rank = new int[n];
        Arrays.fill(rank, -1);
        int placed = 0, rescues = 0;
        var temps = new ArrayList<Temp>();
        var unsupported = new BitSet(n);
        int[] solids = {0};
        for (int i = 0; i < n; i++) {
            var t = targets.get(i);
            if (t.y == 0 || t.strict) anchored.set(i);
            if (t.stage < FLUID) solids[0]++;
        }
        // Fluids flow into any open neighbor, so they wait until every solid block is ordered.
        var gate = new Gate(solids);
        for (int i = 0; i < n; i++) gate.offer(i, targets, missing, anchored, ordered, queued, queue, sequence);
        while (placed < n) {
            while (!queue.isEmpty()) {
                long next = queue.poll();
                int i = (int) (next & ((1 << 21) - 1));
                if (ordered.get(i)) continue;
                ordered.set(i);
                rank[i] = placed;
                order[placed++] = i;
                var t = targets.get(i);
                if (t.stage < FLUID && --solids[0] == 0)
                    for (int j = 0; j < n; j++) gate.offer(j, targets, missing, anchored, ordered, queued, queue, sequence);
                for (int j : dependents[i]) {
                    missing[j]--;
                    gate.offer(j, targets, missing, anchored, ordered, queued, queue, sequence);
                }
                if (!t.support) continue;
                for (int[] d : NEIGHBORS) {
                    int x = t.x + d[0], y = t.y + d[1], z = t.z + d[2];
                    if (x < 0 || y < 0 || z < 0 || x >= width || y >= height || z >= length) continue;
                    int j = grid[y * plane + z * width + x];
                    if (j < 0 || ordered.get(j)) continue;
                    anchored.set(j);
                    gate.offer(j, targets, missing, anchored, ordered, queued, queue, sequence);
                }
            }
            if (placed == n) break;
            if (++rescues > 4096) {
                // Pathological input with thousands of floating fragments. Keep the scan linear.
                for (int i = 0; i < n; i++) if (!ordered.get(i)) {
                    if (missing[i] > 0 || !anchored.get(i)) unsupported.set(i);
                    missing[i] = 0;
                    anchored.set(i);
                    gate.offer(i, targets, missing, anchored, ordered, queued, queue, sequence);
                }
                continue;
            }
            // Nothing is available. Anchor the lowest remaining free-standing block on a temporary column,
            // or accept a missing support and let the site decide. Either way the loop always progresses.
            int lowest = -1;
            for (int i = 0; i < n; i++) {
                if (ordered.get(i)) continue;
                var t = targets.get(i);
                if (missing[i] > 0 && !t.support && t.strict || t.stage >= FLUID && solids[0] > 0) continue;
                if (lowest < 0 || t.y < targets.get(lowest).y) lowest = i;
            }
            if (lowest < 0) {
                // Only blocks waiting on supports that can never be ordered remain. Release the lowest one.
                for (int i = 0; i < n; i++) if (!ordered.get(i) && !(targets.get(i).stage >= FLUID && solids[0] > 0)
                        && (lowest < 0 || targets.get(i).y < targets.get(lowest).y)) lowest = i;
                missing[lowest] = 0;
                unsupported.set(lowest);
            } else if (!anchored.get(lowest)) {
                var t = targets.get(lowest);
                int bottom = t.y - 1;
                while (bottom >= 0 && free.get(bottom * plane + t.z * width + t.x)
                        && grid[bottom * plane + t.z * width + t.x] < 0) bottom--;
                boolean grounded = bottom < 0 || grid[bottom * plane + t.z * width + t.x] >= 0
                        && ordered.get(grid[bottom * plane + t.z * width + t.x]);
                if (grounded && t.y - bottom - 1 <= 16) {
                    for (int y = bottom + 1; y < t.y; y++) temps.add(new Temp(t.x, y, t.z, lowest));
                } else unsupported.set(lowest);
                anchored.set(lowest);
            } else {
                missing[lowest] = 0;
                unsupported.set(lowest);
            }
            gate.offer(lowest, targets, missing, anchored, ordered, queued, queue, sequence);
        }
        return new Result(order, rank, List.copyOf(temps), unsupported);
    }

    private static final int[][] NEIGHBORS = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};

    private record Gate(int[] solids) {
        void offer(int i, List<Target> targets, int[] missing, BitSet anchored, BitSet ordered,
                   BitSet queued, PriorityQueue<Long> queue, long[] sequence) {
            if (ordered.get(i) || queued.get(i) || missing[i] > 0 || !anchored.get(i)) return;
            if (targets.get(i).stage >= FLUID && solids[0] > 0) return;
            queued.set(i);
            queue.add(key(targets.get(i), sequence[0]++, i));
        }
    }
}
