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

    /**
     * Whether a temporary block goes out of the cell again before the block that it was set for stands. At a lodge a face stood in the cell of a brick
     * for the log above it. Then bricks came. The log waited for the brick and the brick for the log, for 7,900 ticks.
     *
     * @param over   the block that needs the face stands on this cell, and not beside it
     * @param shut   nobody would get at the cell any more once that one stands
     * @param ownLate, lentLate nobody at the site has had the piece for the cell, or the one that needs the face, for a while
     */
    static boolean back(boolean over, boolean shut, boolean ownLate, boolean lentLate) { return over && shut || lentLate && !ownLate; }

    /**
     * Whether a temporary block beside a cell goes that is still open. At the end of a lodge of the 26th the last log of an eave lay under the roof and between finished
     * blocks, and its own temporary face shut the last side. The first builder with a log missed it, and the face only went 730 ticks later, when
     * a second one had missed it as well. That nobody can click there is seen the first time.
     * @param misses how often the crew found no click for the cell, @param sealed all its other sides are seen and closed
     */
    static boolean lifts(int misses, boolean sealed) { return misses >= 1 && sealed; }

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
