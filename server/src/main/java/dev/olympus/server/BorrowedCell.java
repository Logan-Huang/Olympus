package dev.olympus.server;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * A lying log gets its first face from a temporary block in the next cell of its row, which another log fills later. Two
 * builders who began one row at two places shut such a block in: the log of that cell already had a face of its own on one
 * side and the finished log on the other, and all eight tried for 500 ticks to get the block out again. Pure.
 */
final class BorrowedCell {
    private BorrowedCell() {}

    /** Misses after which the log of the cell no longer goes first. Then the row begins beside it. */
    private static final int MISSES = 2;

    /**
     * @param turn   place in the order of the block that needs the face
     * @param owner  the same for the block whose cell it is
     * @param helped that one has a temporary face of its own, or somebody is at it
     * @param misses how often the crew found no click for that one
     * @param shut   nobody would get at the cell any more once the first block stands
     */
    static boolean may(int turn, int owner, boolean helped, int misses, boolean shut) {
        return !helped && !shut && (owner > turn || misses >= MISSES);
    }

    /** Whether a temporary block has no open side left once these two cells are full: the one of the block it serves, and
     * the one that somebody wants to fill now. Asks for four of its sides at least and six at most. */
    static boolean shut(BlockPos cell, BlockPos served, BlockPos now, Predicate<BlockPos> closed) {
        for (var side : Direction.values()) {
            var beside = cell.relative(side);
            if (!beside.equals(served) && !beside.equals(now) && !closed.test(beside)) return false;
        }
        return true;
    }
}
