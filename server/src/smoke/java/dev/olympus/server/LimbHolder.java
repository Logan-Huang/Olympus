package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Which trunk the limbs of a large oak hang on. The game grows each limb as a straight row of logs from its trunk to one end. Two oaks can touch with
 * theirs, and by steps alone the end of a limb was as far from the neighbour's trunk as from its own. For the audit only: it reads the logs of the first scan.
 */
final class LimbHolder {
    /** The widest limbs end six blocks from their trunk. */
    private static final int SPREAD = 6;

    private LimbHolder() {}

    /** The trunk over this root, from the root up to the first gap. */
    static List<BlockPos> trunk(BlockPos root, Set<BlockPos> logs) {
        var cells = new ArrayList<BlockPos>();
        for (var at = root; logs.contains(at); at = at.above()) cells.add(at);
        return cells;
    }

    /** Every log on a whole straight limb of this trunk. Tries each log near it as an end, and each log of the trunk as the fork. */
    static Set<BlockPos> limbs(List<BlockPos> trunk, Set<BlockPos> logs) {
        var held = new HashSet<BlockPos>();
        var root = trunk.getFirst();
        for (var end : BlockPos.betweenClosed(root.offset(-SPREAD, 1, -SPREAD), root.offset(SPREAD, trunk.size() + SPREAD, SPREAD))) {
            if (!logs.contains(end) || end.getX() == root.getX() && end.getZ() == root.getZ()) continue;
            for (var fork : trunk) {
                if (fork.getY() > end.getY()) break;
                var limb = limb(fork, end);
                if (logs.containsAll(limb)) held.addAll(limb);
            }
        }
        return held;
    }

    /** The cells of a limb from the fork, which is left out, to its end, rounded the way the game does it. */
    static List<BlockPos> limb(BlockPos fork, BlockPos end) {
        var way = end.subtract(fork);
        int steps = Math.max(Math.abs(way.getX()), Math.max(Math.abs(way.getY()), Math.abs(way.getZ())));
        var cells = new ArrayList<BlockPos>();
        for (int i = 1; i <= steps; i++)
            cells.add(fork.offset(step(way.getX(), i, steps), step(way.getY(), i, steps), step(way.getZ(), i, steps)));
        return cells;
    }

    private static int step(int way, int i, int steps) { return (int) Math.floor(0.5f + i * ((float) way / steps)); }
}
