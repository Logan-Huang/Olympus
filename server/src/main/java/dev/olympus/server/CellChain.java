package dev.olympus.server;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.stream.IntStream;

/**
 * How many blocks still go in one after the other once a cell has its own. Five lodges spent their last 1,300 to 2,500 ticks on
 * columns one block wide in the gables: each brick waited for the one below it, while bricks from before had gone to cells with
 * nothing on them. Worked out once from the plan. Pure.
 */
final class CellChain {
    private CellChain() {}

    /**
     * For each target the longest row of others that wait for it one by one: the block above, what hangs on it, and what has no other
     * face to be clicked on. A beam between two posts hangs on the one that the plan lays first, but for its last log. Doors wait for the whole house
     * and count for nobody.
     * @param beneath the target that each one waits for because it is below, or -1
     */
    static int[] of(SchematicPlan plan, int[] beneath) { return lengths(plan.rank, waits(plan, beneath)); }

    /** For each target those that it waits for, as above. */
    static int[][] waits(SchematicPlan plan, int[] beneath) {
        int n = plan.targets.size(), wide = plan.width(), layer = wide * plan.length();
        var at = new int[plan.model.cells().length];
        Arrays.fill(at, -1);
        for (int t = 0; t < n; t++) if (plan.targets.get(t).mode() != SchematicPlan.Mode.WATERLOG) at[plan.targets.get(t).cell()] = t;
        var waits = new int[n][];
        var sides = new HashMap<BlockState, Collection<Direction>>();
        for (int t = 0; t < n; t++) {
            if (plan.stage[t] >= SchematicOrder.CLOSING) { waits[t] = new int[0]; continue; }
            var target = plan.targets.get(t);
            var state = plan.state(target);
            // The first of its neighbours that it can be clicked on. The ground does for the lowest row.
            int face = -1;
            boolean held = target.y() == 0;
            for (var side : sides.computeIfAbsent(state, ClickSpots::sides)) {
                int x = target.x() + side.getStepX(), y = target.y() + side.getStepY(), z = target.z() + side.getStepZ();
                if (x < 0 || y < 0 || z < 0 || x >= wide || z >= plan.length() || y >= plan.height()) continue;
                int o = at[y * layer + z * wide + x];
                if (o < 0 || plan.rank[o] >= plan.rank[t]) continue;
                held |= o == beneath[t] || Arrays.stream(plan.deps[t]).anyMatch(d -> d == o);
                if (face < 0 || plan.rank[o] < plan.rank[face]) face = o;
            }
            waits[t] = IntStream.concat(Arrays.stream(plan.deps[t]), IntStream.of(beneath[t], held ? -1 : face)).filter(o -> o >= 0).toArray();
        }
        return waits;
    }

    /** @param waits for each cell those it waits for. Only the ones that come before it in the order count, so nothing goes round. */
    static int[] lengths(int[] rank, int[][] waits) {
        var chain = new int[rank.length];
        IntStream.range(0, rank.length).boxed().sorted(Comparator.comparingInt(t -> -rank[t])).forEach(t -> {
            for (int o : waits[t]) if (rank[o] < rank[t]) chain[o] = Math.max(chain[o], chain[t] + 1);
        });
        return chain;
    }
}
