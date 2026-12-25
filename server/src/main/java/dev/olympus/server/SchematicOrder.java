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

    /** Every side of a block, a bit for each entry of NEIGHBORS. The last one is the ground. */
    static final int ANY = 63, GROUND = 32;
    /** In the grid: no target, but a block that is there already, such as the ground around a floor. */
    static final int STANDS = -2;
    static final int LOW = 1, HIGH = 2, BOTH = 3;

    /** One target. deps are other target indices that vanilla needs before this block can survive.
     * sides are those on which a neighbour gives a click that turns the block as drawn. A beam needs one at its end.
     * grip says which half of its own sides a neighbour can be fixed to. Next to a lower slab nothing holds an upper one. */
    record Target(int x, int y, int z, int stage, int[] deps, boolean support, boolean strict, int sides, int grip) {
        Target(int x, int y, int z, int stage, int[] deps, boolean support, boolean strict) { this(x, y, z, stage, deps, support, strict, ANY, BOTH); }

        /** Whether this block, once it stands, gives the neighbour on side k of it the click it needs. */
        boolean holds(int k, Target neighbour) {
            if (!support || (neighbour.sides & 1 << OPPOSITE[k]) == 0) return false;
            if (k == UP || k == DOWN) return true;
            boolean up = (neighbour.sides & 1 << UP) != 0, down = (neighbour.sides & GROUND) != 0;
            return up == down || (grip & (up ? HIGH : LOW)) != 0;
        }
    }

    static int side(int dx, int dy, int dz) {
        for (int k = 0; k < NEIGHBORS.length; k++) if (NEIGHBORS[k][0] == dx && NEIGHBORS[k][1] == dy && NEIGHBORS[k][2] == dz) return 1 << k;
        throw new IllegalArgumentException("Not a neighbour");
    }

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
     * @param grid     target index per local cell, -1 or {@link #STANDS}
     * @param free     local cells that stay empty in the finished plan and may hold a temporary column
     */
    static Result order(List<Target> targets, int width, int height, int length, int[] grid, BitSet free) {
        var held = new BitSet(targets.size());
        for (int i = 0; i < targets.size(); i++) if (targets.get(i).y == 0 && (targets.get(i).sides & GROUND) != 0) held.set(i);
        return order(targets, width, height, length, grid, free, held, true);
    }

    /**
     * @param held   targets that touch the ground or a block which stands there already and is not in the drawing, on a useful side
     * @param ground whether there is ground right below the drawing for a temporary column
     */
    static Result order(List<Target> targets, int width, int height, int length, int[] grid, BitSet free, BitSet held, boolean ground) {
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
        int[] upward = null;
        int rise = 0;
        for (int i = 0; i < n; i++) {
            var t = targets.get(i);
            if (t.strict || held.get(i)) anchored.set(i);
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
                for (int k = 0; k < NEIGHBORS.length; k++) {
                    int[] d = NEIGHBORS[k];
                    int x = t.x + d[0], y = t.y + d[1], z = t.z + d[2];
                    if (x < 0 || y < 0 || z < 0 || x >= width || y >= height || z >= length) continue;
                    int j = grid[y * plane + z * width + x];
                    if (j < 0 || ordered.get(j) || !t.holds(k, targets.get(j))) continue;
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
            if (upward == null) upward = upward(targets, height);
            // The search begins at the lowest block without a place, not at the first one of the whole drawing again.
            while (rise < n && ordered.get(upward[rise])) rise++;
            for (int k = rise; k < n && lowest < 0; k++) {
                int i = upward[k];
                var t = targets.get(i);
                if (!ordered.get(i) && !(missing[i] > 0 && !t.support && t.strict || t.stage >= FLUID && solids[0] > 0)) lowest = i;
            }
            if (lowest < 0) {
                // Only blocks waiting on supports that can never be ordered remain. Release the lowest one.
                for (int i = 0; i < n; i++) if (!ordered.get(i) && !(targets.get(i).stage >= FLUID && solids[0] > 0)
                        && (lowest < 0 || targets.get(i).y < targets.get(lowest).y)) lowest = i;
                missing[lowest] = 0;
                unsupported.set(lowest);
            } else if (!anchored.get(lowest)) {
                var t = targets.get(lowest);
                int[] best = null;
                boolean outside = false;
                for (int k = NEIGHBORS.length - 1; k > 0; k--) {
                    if ((t.sides & 1 << k) == 0) continue;
                    int x = t.x + NEIGHBORS[k][0], top = t.y + NEIGHBORS[k][1], z = t.z + NEIGHBORS[k][2], bottom = top;
                    // The crew finds a face beyond the edge of the drawing itself. Nobody has planned anything there.
                    if (x < 0 || z < 0 || x >= width || z >= length) { outside = true; continue; }
                    while (bottom >= 0 && free.get(bottom * plane + z * width + x) && grid[bottom * plane + z * width + x] < 0) bottom--;
                    boolean grounded = bottom < 0 ? ground : grid[bottom * plane + z * width + x] == STANDS
                            || grid[bottom * plane + z * width + x] >= 0 && ordered.get(grid[bottom * plane + z * width + x]);
                    if (grounded && (k == DOWN || bottom < top) && top - bottom <= 16 && (best == null || top - bottom < best[1] - best[3])) best = new int[]{x, top, z, bottom};
                    // The ground below the block is as good as any side.
                    if (k == DOWN && best != null) break;
                }
                if (best != null) for (int y = best[3] + 1; y <= best[1]; y++) temps.add(new Temp(best[0], y, best[2], lowest));
                else if (!outside) unsupported.set(lowest);
                anchored.set(lowest);
            } else {
                missing[lowest] = 0;
                unsupported.set(lowest);
            }
            gate.offer(lowest, targets, missing, anchored, ordered, queued, queue, sequence);
        }
        return new Result(order, rank, List.copyOf(temps), unsupported);
    }

    /** Every target from the bottom up, those of one layer in their own order. */
    private static int[] upward(List<Target> targets, int height) {
        var from = new int[height + 1];
        for (var t : targets) from[t.y + 1]++;
        for (int y = 1; y <= height; y++) from[y] += from[y - 1];
        var out = new int[targets.size()];
        for (int i = 0; i < out.length; i++) out[from[targets.get(i).y]++] = i;
        return out;
    }

    private static final int[][] NEIGHBORS = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};
    private static final int[] OPPOSITE = {5, 2, 1, 4, 3, 0};
    private static final int UP = 0, DOWN = 5;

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
