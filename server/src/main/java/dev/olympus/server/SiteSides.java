package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Where one builder gets at a plot from. Eight places lie round it, at the corners and in the middle of the sides. On a slope some
 * lie in the hill or on top of a bank, so a place comes first where the crew has seen ground at the height of the floor. None
 * comes twice before each had its turn. Pure, unit tested.
 */
final class SiteSides {
    /** Blocks outside the plot. */
    static final int OUT = 3;
    /** Blocks further that a place is worth where one mate less is on the way to. */
    private static final int CROWD = 6;

    private final int[] xs, zs;
    private final int floor;
    private final Set<Cell> tried = new HashSet<>();

    /** @param floor the height of the feet on ground level with the plot */
    SiteSides(int minX, int minZ, int maxX, int maxZ, int floor) {
        xs = new int[]{minX - OUT, (minX + maxX) / 2, maxX + OUT};
        zs = new int[]{minZ - OUT, (minZ + maxZ) / 2, maxZ + OUT};
        this.floor = floor;
    }

    /**
     * The nearest place with level ground, or null when nobody has seen one.
     *
     * @param level asked once for each of the eight places that is still open
     * @param mates how many others are on their way there
     */
    Cell level(Cell from, Predicate<Cell> level, ToIntFunction<Cell> mates) {
        if (tried.size() >= 8) tried.clear();
        Cell best = null;
        double least = Double.MAX_VALUE;
        for (int i = 0; i < 9; i++) {
            var at = place(i);
            if (i == 4 || tried.contains(at) || !level.test(at)) continue;
            double cost = far(from, at) + CROWD * mates.applyAsInt(at);
            if (cost >= least) continue;
            best = at;
            least = cost;
        }
        if (best != null) tried.add(best);
        return best;
    }

    /** For somebody up on a bank who sees no level ground: the far side. What is near is as high as this. */
    Cell across(Cell from) {
        if (tried.size() >= 8) tried.clear();
        Cell best = null;
        for (int i = 0; i < 9; i++) {
            var at = place(i);
            if (i != 4 && !tried.contains(at) && (best == null || far(from, at) > far(from, best))) best = at;
        }
        tried.add(best);
        return best;
    }

    private Cell place(int i) { return new Cell(xs[i / 3], floor, zs[i % 3]); }

    private static double far(Cell from, Cell to) { return Math.hypot(to.x() - from.x(), to.z() - from.z()); }
}
