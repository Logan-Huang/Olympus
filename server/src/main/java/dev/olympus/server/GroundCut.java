package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Which piece of ground somebody goes to next while a crew clears a plot: the nearest one of the highest layers. So the
 * plot stays ground one can walk on, without pits and walls. The cells may come in any order, and mostly do, because the
 * crew sees the ground piece by piece. Knows the plot as it was when it was made, for one tick. A hill is cut from its open
 * side as well, see {@link GroundFront}.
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
    private final GroundFront front;
    private final Predicate<BlockPos> quarry;
    /** Cuts of the crew in each column and beside it. Two of them in one column stand in each other's way. */
    private final Map<Long, Integer> crowd = new HashMap<>();
    private static final double CROWD = 4;
    private final int lowest;

    /**
     * Rock counts only for as many as have a pickaxe. At six lodges of the 25th a layer of rock kept the one under it shut for 400 to
     * 1,600 ticks, with 140 to 170 cells of sand in that. Most of the crew had nothing to dig and went for wood.
     * @param picks how many of the crew have a pickaxe or the wood for one, @param rock what nobody digs without one
     * @param tree whether this is a part of a tree. Nothing under it waits for it.
     */
    GroundCut(Collection<BlockPos> ground, int crew, int picks, Predicate<BlockPos> rock, Predicate<BlockPos> tree) {
        this(ground, crew, picks, rock, tree, GroundFront.NONE, List.of(), pos -> false);
    }

    /** @param cuts what the others are cutting, one for each of them at most, @param quarry what goes for the stones of the plot, whatever lies higher elsewhere */
    GroundCut(Collection<BlockPos> ground, int crew, int picks, Predicate<BlockPos> rock, Predicate<BlockPos> tree, GroundFront front, Collection<BlockPos> cuts,
              Predicate<BlockPos> quarry) {
        this.quarry = quarry;
        this.ground = ground;
        this.tree = tree;
        this.front = front;
        if (front.there()) for (var cut : cuts) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            crowd.merge(BlockPos.asLong(cut.getX() + x, 0, cut.getZ() + z), 1, Integer::sum);
        var layers = new TreeMap<Integer, int[]>();
        int looked = 0;
        for (var pos : ground) {
            if (looked++ >= MOST) break;
            if (tree.test(pos)) continue;
            layers.computeIfAbsent(pos.getY(), y -> new int[2])[rock.test(pos) ? 1 : 0]++;
        }
        int open = 0, soft = 0, hard = 0, last = Integer.MIN_VALUE;
        for (var layer : layers.descendingMap().entrySet()) {
            if (open >= LAYERS && soft + Math.min(hard, EACH * picks) >= EACH * crew) break;
            open++;
            soft += layer.getValue()[0];
            hard += layer.getValue()[1];
            last = layer.getKey();
        }
        lowest = last;
    }

    /**
     * What has gone by itself is no ground any more, as a leaf without its tree. On the list it would count as soil high over the hill, and the
     * layers with the real ground would stay shut. One pass over the list, once a second.
     */
    static void fallen(Collection<BlockPos> ground, Predicate<BlockPos> air) { ground.removeIf(air); }

    /** The lowest layer that is open now. */
    int lowest() { return lowest; }

    /** This piece of ground can go now. */
    boolean open(BlockPos pos) { return pos.getY() >= lowest || front.open(pos) || quarry.test(pos); }

    private int crowd(BlockPos pos) { return crowd.getOrDefault(BlockPos.asLong(pos.getX(), 0, pos.getZ()), 0); }

    /** Which of the cells in reach goes first, the lowest number. All the same as long as there is no front. */
    int rank(BlockPos pos) { return front.rank(pos); }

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
            if (!open(pos)) continue;
            double score = Math.sqrt(pos.distSqr(here));
            if (score >= least || (score += front.far(pos, here) + CROWD * crowd(pos)) >= least || tree.test(pos) && (score += LEAF) >= least || barred.test(pos)) continue;
            least = score;
            best = pos;
        }
        return best;
    }
}
