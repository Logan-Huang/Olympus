package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Trees on a plot and beside it whose crown hangs over it. Wood trips keep out of every yard, and the crew clears the plot alone, so a tree beside it was
 * nobody's: its leaves were cut one by one with the house already under them, at one lodge some 170 of them in 20,000 builder ticks. Of a large oak with its foot
 * on the plot the branches behind it stayed, at two lodges. A player fells the tree before building, has its logs, and the leaves fall by themselves. Pure.
 */
final class NeighbourTree {
    /** Blocks beside the plot, as far as its yard goes, and leaves over the plot below which the tree stays. */
    static final int BESIDE = 4, LEAST = 4;
    /** Pieces of one tree in one go. */
    static final int PARTS = 8;
    /** Steps from leaf to leaf up to which wood holds one, a rule of the game. */
    private static final int HOLDS = 6;
    private static final int SPREAD = 3;
    /** Cells for one search, logs of one tree and trees for one question. */
    private static final int MOST = 2048, LOGS = 64, TREES = 4;

    enum Is { LOG, LEAF, OTHER }

    /** What the crew knows of a place. Nothing here asks about a cell that nobody has seen. */
    interface Wood {
        /** Grown leaves and natural wood, and everything else as other. */
        Is what(BlockPos pos);
        /** Somebody has seen this place, whatever is there. */
        boolean seen(BlockPos pos);
        /** A log that lies, as those of a branch do. */
        boolean lies(BlockPos log);
        /** Nothing but air or grown leaves is under it, and somebody has seen that. */
        boolean hangs(BlockPos log);
        /** A foot that this crew may fell. */
        boolean ours(BlockPos foot);
        /** Protected, or the ground or the building of others. */
        boolean closed(BlockPos log);
    }

    /** Logs that touch each other. @param why they stay, or null when they belong to the tree */
    record Part(Set<BlockPos> logs, String why) {}

    /** @param foot the lowest log that somebody has seen @param leaves how many over the plot it holds */
    record Trunk(BlockPos foot, int logs, int leaves) {}

    private NeighbourTree() {}

    /** Logs this close beside each other belong to one tree. */
    static boolean same(BlockPos log, BlockPos other) { return Math.abs(log.getX() - other.getX()) <= SPREAD && Math.abs(log.getZ() - other.getZ()) <= SPREAD; }

    /**
     * The trees to fell, the one with the most leaves over the plot first. At most 2,048 cells for the leaves of the plot and as many for each of four trees.
     * The logs of a tree on the plot are on the list anyway. What hangs is the rest of a tree that somebody has cut into, see {@link #rest}. In a scene each such piece
     * went ahead of the ground as a tree of its own, and the first forty stones came 650 ticks later.
     * @param over grown leaves over the plot
     * @param inside the plot
     * @param begun beside the foot of a tree that the crew fells from there
     */
    static List<Trunk> over(Collection<BlockPos> over, Predicate<BlockPos> inside, Predicate<BlockPos> begun, Wood wood) {
        if (over.size() < LEAST) return List.of();
        var leaves = Set.copyOf(over);
        var trunks = new ArrayList<Trunk>();
        var known = new HashSet<BlockPos>();
        int trees = 0;
        for (var log : reach(leaves, wood, Is.LOG)) {
            if (known.contains(log)) continue;
            var tree = tree(log, wood::what);
            known.addAll(tree);
            var foot = foot(tree);
            if (inside.test(foot) || wood.hangs(foot) && !begun.test(foot) || !wood.ours(foot)) continue;
            if (++trees > TREES) break;
            int holds = (int) reach(tree, wood, Is.LEAF).stream().filter(leaves::contains).count();
            if (holds >= LEAST) trunks.add(new Trunk(foot, tree.size(), holds));
        }
        trunks.sort(Comparator.comparingInt(Trunk::leaves).reversed());
        return trunks;
    }

    private static BlockPos foot(Set<BlockPos> logs) {
        return logs.stream().min(Comparator.<BlockPos>comparingInt(BlockPos::getY).thenComparing(Comparator.naturalOrder())).orElseThrow();
    }

    /**
     * What still touches the cuts of one tree. Whatever hangs belongs to it. What stands on something belongs to it when the cut was right on top of it or a branch goes
     * on from there, and only where the crew may fell. Another tree that stands close by touches it with its trunk, and stays. 26 cells around each cut, and a search
     * of 64 logs for each part, eight parts at most.
     * @param glimpsed logs beside a cut that somebody has seen through the leaves only
     */
    static List<Part> rest(Collection<BlockPos> cut, Predicate<BlockPos> glimpsed, Wood wood) {
        Function<BlockPos, Is> what = pos -> glimpsed.test(pos) ? Is.LOG : wood.what(pos);
        var cuts = Set.copyOf(cut);
        var parts = new ArrayList<Part>();
        var known = new HashSet<BlockPos>();
        for (var at : cuts) for (var side : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1))) {
            if (cuts.contains(side) || known.contains(side) || what.apply(side) != Is.LOG) continue;
            if (parts.size() == PARTS) return parts;
            var logs = tree(side.immutable(), what);
            known.addAll(logs);
            var foot = foot(logs);
            boolean goesOn = logs.stream().anyMatch(log -> cuts.contains(log.above()) || wood.lies(log) && beside(log, cuts));
            parts.add(new Part(logs, logs.stream().anyMatch(wood::closed) ? "protected, or in another yard or a building" : wood.hangs(foot) ? null
                    : !goesOn ? "stands by itself, or nobody has seen what is under it" : !wood.ours(foot) ? "its foot is not ours to fell" : null));
        }
        return parts;
    }

    private static boolean beside(BlockPos log, Set<BlockPos> cuts) {
        for (var side : BlockPos.betweenClosed(log.offset(-1, -1, -1), log.offset(1, 1, 1))) if (cuts.contains(side)) return true;
        return false;
    }

    /** All logs that touch each other, corners too. */
    private static Set<BlockPos> tree(BlockPos log, Function<BlockPos, Is> what) {
        var tree = new HashSet<>(Set.of(log));
        var open = new ArrayDeque<>(tree);
        while (!open.isEmpty() && tree.size() < LOGS) {
            var at = open.remove();
            for (var next : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1)))
                if (tree.size() < LOGS && !tree.contains(next) && what.apply(next) == Is.LOG) {
                    var found = next.immutable();
                    tree.add(found);
                    open.add(found);
                }
        }
        return tree;
    }

    /**
     * What the leaves lead to within the steps that hold one, from these cells on. Nobody sees the wood inside a crown. Where a bare trunk goes up into a place that
     * nobody has seen, it goes on there, and the leaves around that place are its own. Fourteen looks a cell at most.
     */
    private static Set<BlockPos> reach(Collection<BlockPos> from, Wood wood, Is wanted) {
        var found = new HashSet<BlockPos>();
        Map<BlockPos, Integer> steps = new HashMap<>();
        var open = new ArrayDeque<BlockPos>();
        for (var pos : from) if (steps.size() < MOST && steps.putIfAbsent(pos, 0) == null) open.add(pos);
        while (!open.isEmpty()) {
            var at = open.remove();
            int next = steps.get(at) + 1;
            if (next > HOLDS) continue;
            var beside = new ArrayList<BlockPos>();
            for (var side : Direction.values()) beside.add(at.relative(side));
            boolean trunk = wood.what(at) == Is.LOG;
            if (trunk && !wood.seen(at.above())) for (var side : Direction.Plane.HORIZONTAL) beside.add(at.above().relative(side));
            if (!trunk && wanted == Is.LOG) for (var side : Direction.Plane.HORIZONTAL)
                if (!wood.seen(at.relative(side)) && wood.what(at.relative(side).below()) == Is.LOG) beside.add(at.relative(side).below());
            for (var pos : beside) {
                if (steps.containsKey(pos)) continue;
                var is = wood.what(pos);
                if (is == wanted) found.add(pos);
                if (is != Is.LEAF || steps.size() >= MOST) continue;
                steps.put(pos, next);
                open.add(pos);
            }
        }
        return found;
    }
}
