package dev.olympus.server;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * A solid part of a house, such as nine layers of boards over a room. Only the edge of a layer shows from outside. In two runs of the 26th December the edge
 * went up by eight courses within 400 ticks, and behind it nothing could be clicked any more: 121 cells of each layer stayed open and everybody climbed up and
 * down outside. So the course above waits here for the enclosed cells beside it. The layers then lie in steps of one block, which a builder walks over.
 *
 * <p>Only where somebody could be shut out: three courses and more, and a middle that is too wide to be laid from the edge. A double floor, a wall on a floor
 * and the boards under a roof have enclosed cells too, but the crew stands beside them. A part that hangs from above is laid downwards, so a cell only waits for
 * what the order of the plan has before it. In that order each block finds a face, and so nothing can wait for itself. Pure, unit tested.
 */
final class MassLayers {
    /** So many enclosed cells in a row to both sides. */
    static final int WIDE = 3;

    private MassLayers() {}

    /**
     * The cells of such a part in which a builder may stand although the cell of its head is still to come. Elsewhere nobody does, since the wall would close round it.
     * In a run of 8,000 ticks no one of ten builders stood on the part even once: each place up there has a cell over it that is due, so all of them stayed on pillars
     * outside, and the middle was out of reach.
     *
     * <p>Only the enclosed cells. Everything beside one of them waits for it, so nothing round it is ever more than one block higher, and whoever stands there steps
     * up onto what is laid. At the edge nothing waits, and the wall could grow two high round a builder.
     */
    static BitSet stands(Map<Integer, int[]> waits) {
        var stands = new BitSet();
        for (var first : waits.values()) for (int cell : first) stands.set(cell);
        return stands;
    }

    static Map<Integer, int[]> waits(SchematicPlan plan, int[] grid) {
        return waits(plan.width(), plan.height(), plan.length(), grid,
                t -> plan.targets.get(t).mode() == SchematicPlan.Mode.PLACE && plan.state(plan.targets.get(t)).canOcclude(), plan.rank);
    }

    /**
     * For each cell that has to wait the cells below it, beside its own foot, that go first. Goes over the grid three times and reads eight cells around each enclosed one.
     *
     * @param grid the target in each cell, by height, length and width, -1 where there is none
     * @param full whether this target fills its cell and hides what is behind it
     * @param rank the place of each target in the order of the plan
     */
    static Map<Integer, int[]> waits(int width, int height, int length, int[] grid, IntPredicate full, int[] rank) {
        var waits = new HashMap<Integer, int[]>();
        int layer = width * length;
        var solid = new BitSet();
        for (int i = 0; i < grid.length; i++) if (grid[i] >= 0 && full.test(grid[i])) solid.set(i);
        var enclosed = new BitSet();
        for (int y = 0; y + 1 < height; y++) for (int z = 1; z + 1 < length; z++) for (int x = 1; x + 1 < width; x++) {
            int at = y * layer + z * width + x;
            if (solid.get(at) && solid.get(at + layer) && solid.get(at - 1) && solid.get(at + 1) && solid.get(at - width) && solid.get(at + width)) enclosed.set(at);
        }
        var deep = new BitSet();
        for (int at = enclosed.nextSetBit(0); at >= 0; at = enclosed.nextSetBit(at + 1)) {
            boolean wide = true;
            for (int dz = 0; dz < WIDE && wide; dz++) for (int dx = 0; dx < WIDE && wide; dx++) {
                int beside = at + dz * width + dx;
                wide = enclosed.get(beside) && enclosed.get(beside + layer);
            }
            if (wide) for (int dz = 0; dz < WIDE; dz++) for (int dx = 0; dx < WIDE; dx++) {
                deep.set(at + dz * width + dx);
                deep.set(at + dz * width + dx + layer);
            }
        }
        for (int at = deep.nextSetBit(0); at >= 0; at = deep.nextSetBit(at + 1)) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            int above = grid[at + layer + dz * width + dx];
            if (dx == 0 && dz == 0 || above < 0 || rank[grid[at]] >= rank[above]) continue;
            var some = waits.get(above);
            var all = some == null ? new int[1] : Arrays.copyOf(some, some.length + 1);
            all[all.length - 1] = grid[at];
            waits.put(above, all);
        }
        return waits;
    }
}
