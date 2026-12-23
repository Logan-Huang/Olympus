package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.function.Predicate;

/**
 * Soil comes from where it leaves no pit. A block may go only if somebody in its place still gets out with one step:
 * onto ground as high as the block was, or over lower ground beside it that itself leads on.
 */
final class ShallowCut {
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private ShallowCut() {}

    /** {@code open} is an empty cell and {@code rim} a block whose top is in sight. */
    static boolean leavesAWayOut(Cell cut, Predicate<Cell> open, Predicate<Cell> rim) {
        for (var side : SIDES) {
            var next = cut.offset(side[0], 0, side[1]);
            if (step(next, open, rim)) return true;
            if (!open.test(next) || !open.test(next.offset(0, 1, 0))) continue;
            for (var on : SIDES) {
                var beyond = next.offset(on[0], 0, on[1]);
                if (!beyond.equals(cut) && (step(beyond, open, rim) || open.test(beyond) && open.test(beyond.offset(0, 1, 0)))) return true;
            }
        }
        return false;
    }

    private static boolean step(Cell block, Predicate<Cell> open, Predicate<Cell> rim) {
        return rim.test(block) && open.test(block.offset(0, 1, 0)) && open.test(block.offset(0, 2, 0));
    }
}
