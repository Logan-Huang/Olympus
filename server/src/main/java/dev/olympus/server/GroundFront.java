package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The open side of a hill that a house goes into. Layer by layer 700 cells were cut at a lodge of the 25th before the first piece of the
 * floor came free, and 160 boards waited for it in the packs. A player digs into a hill from the front instead: he stands on the level of the
 * floor and takes the short columns before him from the top down. Each of them frees a place for the floor after a cut or two.
 */
final class GroundFront {
    /** Cells over each other that come out from the level in front of them. A taller column loses its top first, from above. */
    static final int FACE = 5;
    /** Nobody needs a front for so many layers. {@link GroundCut} has two of them open at any time. */
    private static final int FLAT = 2;
    /** With no more than this left of a column somebody can stand on it and dig at the next one. */
    private static final int STEP = 2;
    /** Blocks that a cell counts farther away for each one left in its column, and that a cell behind the front does. */
    private static final double EACH = 2, BEHIND = 8;
    /** A cell so many blocks up or down is at the other end of a wall, and the way round counts like so many blocks. */
    private static final int WALL = 3;
    private static final double ROUND = 16;

    static final GroundFront NONE = new GroundFront(java.util.List.of(), 0, pos -> false, pos -> false);

    private final Map<Long, Integer> left = new HashMap<>();
    private final Set<Long> open = new HashSet<>();

    /**
     * One pass over at most {@link GroundCut#MOST} cells, and at most sixteen looks at the surroundings of each column.
     * @param floor height of the lowest course of the house, @param tree whether this is a part of a tree. Nothing waits for it.
     * @param stands whether somebody can stand there. Not in water, and not over a hole.
     */
    GroundFront(Collection<BlockPos> ground, int floor, Predicate<BlockPos> tree, Predicate<BlockPos> stands) {
        int looked = 0, highest = 0;
        for (var pos : ground) {
            if (looked++ >= GroundCut.MOST) break;
            if (pos.getY() < floor || tree.test(pos)) continue;
            highest = Math.max(highest, left.merge(column(pos), pos.getY() - floor + 1, Math::max));
        }
        if (highest <= FLAT) return;
        for (var column : left.entrySet()) {
            if (column.getValue() > FACE) continue;
            int x = BlockPos.getX(column.getKey()), z = BlockPos.getZ(column.getKey());
            if (free(x + 1, floor, z, stands) || free(x - 1, floor, z, stands) || free(x, floor, z + 1, stands) || free(x, floor, z - 1, stands)) open.add(column.getKey());
        }
    }

    private boolean free(int x, int floor, int z, Predicate<BlockPos> stands) {
        if (left.getOrDefault(BlockPos.asLong(x, 0, z), 0) > STEP) return false;
        for (int up = STEP; up >= -1; up--) if (stands.test(new BlockPos(x, floor + up, z))) return true;
        return false;
    }

    private static long column(BlockPos pos) { return BlockPos.asLong(pos.getX(), 0, pos.getZ()); }

    /** The hill is high enough for a front, and it has a side where somebody can begin. */
    boolean there() { return !open.isEmpty(); }

    /** This cell can go now, whatever lies higher elsewhere. */
    boolean open(BlockPos pos) { return open.contains(column(pos)); }

    int columns() { return open.size(); }

    /** The column that frees its place in the floor soonest comes first. Everything behind the front comes after that. */
    int rank(BlockPos pos) {
        return !there() ? 0 : open(pos) ? left.getOrDefault(column(pos), 0) : FACE + 1;
    }

    /** Blocks that this cell counts farther away for somebody who stands at {@code here}. */
    double far(BlockPos pos, BlockPos here) {
        if (!there()) return 0;
        return (open(pos) ? EACH * rank(pos) : BEHIND) + (Math.abs(pos.getY() - here.getY()) > WALL ? ROUND : 0);
    }
}
