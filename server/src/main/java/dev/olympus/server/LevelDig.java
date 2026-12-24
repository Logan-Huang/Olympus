package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

/**
 * Where residents take loose earth: off bumps first, then along the edge of the layer they have already taken, and never
 * deeper than one step. What is left is a level place to walk over, not a pit. Coordinates of seen ground only.
 */
final class LevelDig {
    /** The top block of a column nobody has seen, for example behind a bush. It may be higher or a hole. */
    static final int UNKNOWN = Integer.MIN_VALUE;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    interface Heights { int top(int x, int z); }

    private LevelDig() {}

    /** No side is higher than this block, so that every step beside the cut is one block at most. An unseen side says no. */
    static boolean allowed(Cell at, Heights ground) {
        for (var side : SIDES) {
            int top = ground.top(at.x() + side[0], at.z() + side[1]);
            if (top == UNKNOWN || top > at.y()) return false;
        }
        return true;
    }

    /** Sides that are lower already: 4 for a bump, 1 or more at the edge of a dug layer, 0 for untouched level ground. */
    static int score(Cell at, Heights ground) {
        int lower = 0;
        for (var side : SIDES) {
            int top = ground.top(at.x() + side[0], at.z() + side[1]);
            if (top != UNKNOWN && top < at.y()) lower++;
        }
        return lower;
    }
}
