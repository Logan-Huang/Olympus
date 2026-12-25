package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Where a builder goes to look when it knows no place to click a block from. After a restart, and later behind the house,
 * the crew has seen neither the ground nor the air it would need, and what nobody has seen is no footing. Without a look
 * the same search from the same spot fails for good. One for each site. Views are offsets from the corner of the plan.
 */
final class ClickSurvey {
    /** A click reaches four blocks. Farther inside the plan no footing out here serves the cell. */
    private static final int REACH = 4;
    /** Ticks before anybody goes round to the same place again. */
    static final int AGAIN = 600;

    private final int width, length;
    private final Map<Cell, Integer> visited = new HashMap<>();

    ClickSurvey(int width, int length) {
        this.width = width;
        this.length = length;
    }

    /**
     * The nearest place outside the walls that shows a side of this cell, or null if there is none or somebody looked from
     * all of them lately. Places are four blocks apart, so a site has no more of them than a quarter of the way round it.
     */
    Cell view(Cell cell, Cell here, int now) {
        var sides = new ArrayList<Cell>();
        int x = coarse(cell.x(), width), z = coarse(cell.z(), length);
        if (cell.z() < REACH) sides.add(new Cell(x, 0, -3));
        if (cell.z() >= length - REACH) sides.add(new Cell(x, 0, length + 2));
        if (cell.x() < REACH) sides.add(new Cell(-3, 0, z));
        if (cell.x() >= width - REACH) sides.add(new Cell(width + 2, 0, z));
        var best = sides.stream().filter(at -> visited.getOrDefault(at, now) <= now)
                .min(Comparator.comparingDouble((Cell at) -> Math.hypot(at.x() - cell.x(), at.z() - cell.z())
                        + 0.25 * Math.hypot(at.x() - here.x(), at.z() - here.z()))).orElse(null);
        if (best != null) visited.put(best, now + AGAIN);
        return best;
    }

    /** Nobody went there after all. */
    void free(Cell view) { visited.remove(view); }

    private static int coarse(int at, int size) { return Math.min(size - 1, (at + 2) / 4 * 4); }

    /**
     * The columns within reach of a cell of which nobody knows whether one can stand or pillar up there. Each is followed
     * down from the head of a builder beside the cell to its footing, twelve cells at most, in no more than 60 columns.
     *
     * @param open whether a known cell leaves room for a body
     * @return the highest unseen cell of each such column
     */
    static List<Cell> dark(Cell cell, int low, Predicate<Cell> known, Predicate<Cell> open) {
        var dark = new ArrayList<Cell>();
        for (int dx = -REACH; dx <= REACH; dx++) for (int dz = -REACH; dz <= REACH; dz++) {
            if (dx == 0 && dz == 0 || dx * dx + dz * dz > 18) continue;
            for (int y = cell.y() + 1; y >= Math.max(low, cell.y() - 11); y--) {
                var at = new Cell(cell.x() + dx, y, cell.z() + dz);
                if (!known.test(at)) {
                    dark.add(at);
                    break;
                }
                if (y <= cell.y() && !open.test(at)) break;
            }
        }
        return dark;
    }
}
