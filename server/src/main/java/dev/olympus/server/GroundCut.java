package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.Collection;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Which piece of ground somebody goes to next while a crew clears a plot: the nearest one of the highest layers. So the
 * plot stays ground one can walk on, without pits and walls. The cells may come in any order, and mostly do, because the
 * crew sees the ground piece by piece. Knows the plot as it was when it was made, for one tick.
 */
final class GroundCut {
    /** Cells looked at in one search. */
    static final int MOST = 1024;
    /** Layers that are open at least, and cells for each builder before the next layer waits. */
    private static final int LAYERS = 2, EACH = 2;
    /** Blocks that a leaf counts farther away. Most of them are gone by themselves once the tree is down. */
    private static final double LEAF = 20;

    private final Collection<BlockPos> ground;
    private final Predicate<BlockPos> tree;
    private final int lowest;

    /** @param tree whether this is a part of a tree. Nothing under it waits for it. */
    GroundCut(Collection<BlockPos> ground, int crew, Predicate<BlockPos> tree) {
        this.ground = ground;
        this.tree = tree;
        var layers = new TreeMap<Integer, Integer>();
        int looked = 0;
        for (var pos : ground) {
            if (looked++ >= MOST) break;
            if (!tree.test(pos)) layers.merge(pos.getY(), 1, Integer::sum);
        }
        int open = 0, cells = 0, last = Integer.MIN_VALUE;
        for (var layer : layers.descendingMap().entrySet()) {
            if (open >= LAYERS && cells >= EACH * crew) break;
            open++;
            cells += layer.getValue();
            last = layer.getKey();
        }
        lowest = last;
    }

    /** The lowest layer that is open now. */
    int lowest() { return lowest; }

    /**
     * The next cell for somebody who stands at {@code here}, or null.
     *
     * @param barred a cell that somebody else has or that this one has given up
     */
    BlockPos next(BlockPos here, Predicate<BlockPos> barred) {
        BlockPos best = null;
        double least = Double.MAX_VALUE;
        int looked = 0;
        for (var pos : ground) {
            if (looked++ >= MOST) break;
            if (pos.getY() < lowest) continue;
            double score = Math.sqrt(pos.distSqr(here));
            if (score >= least || tree.test(pos) && (score += LEAF) >= least || barred.test(pos)) continue;
            least = score;
            best = pos;
        }
        return best;
    }
}
