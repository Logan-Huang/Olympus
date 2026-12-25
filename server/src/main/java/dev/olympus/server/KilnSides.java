package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.function.Predicate;

/**
 * Where to stand at a furnace: on the spot where somebody last used it, or on any other side when a mate waits there or the
 * place is built over by now. Pure, unit tested. Asks about at most seventeen cells.
 */
final class KilnSides {
    private KilnSides() {}

    /** Walks that one visit tries. */
    static final int TRIES = 5;

    /**
     * @param stance where somebody last used it. The ground on the other sides is mostly as high as there
     * @param taken somebody stands there or another furnace does
     */
    static Deque<Cell> around(Cell furnace, Cell stance, Cell from, Predicate<Cell> taken) {
        var sides = new ArrayList<Cell>();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            if (dx != 0 || dz != 0) sides.add(new Cell(furnace.x() + dx, stance.y(), furnace.z() + dz));
        // One step further back the arm still gets there, as long as nobody is in between.
        for (int[] way : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
            if (!taken.test(new Cell(furnace.x() + way[0], stance.y(), furnace.z() + way[1])))
                sides.add(new Cell(furnace.x() + 2 * way[0], stance.y(), furnace.z() + 2 * way[1]));
        sides.remove(stance);
        sides.sort(Comparator.comparingInt((Cell side) -> flat(side, from) + 2 * flat(side, furnace))
                .thenComparingInt(Cell::x).thenComparingInt(Cell::z));
        sides.addFirst(stance);
        sides.removeIf(taken);
        var ways = new ArrayDeque<Cell>();
        for (var side : sides) if (ways.size() < TRIES) ways.add(side);
        return ways;
    }

    /**
     * Where the known ground of a site ends on the way to that side: the side itself, or the nearest cell to it on the rim
     * {@code margin} blocks outside the walls, on its own level first and then up to three lower or two higher. Six cells.
     */
    static List<Cell> rim(Cell side, Cell corner, int width, int length, int margin) {
        int x = Math.clamp(side.x(), corner.x() - margin, corner.x() + width + margin - 1);
        int z = Math.clamp(side.z(), corner.z() - margin, corner.z() + length + margin - 1);
        var cells = new ArrayList<Cell>();
        for (int dy : new int[]{0, -1, 1, -2, 2, -3}) cells.add(new Cell(x, side.y() + dy, z));
        return cells;
    }

    /** Whether the straight way from one cell to another leads over the ground of the house. */
    static boolean across(Cell from, Cell to, Cell corner, int width, int length) {
        double[] part = {0, 1};
        return cut(part, from.x(), to.x(), corner.x(), corner.x() + width - 1) && cut(part, from.z(), to.z(), corner.z(), corner.z() + length - 1);
    }

    /** What is left of the way between the two walls of one direction, as parts of its whole length. */
    private static boolean cut(double[] part, int from, int to, int low, int high) {
        if (from == to) return from >= low && from <= high;
        double a = (double) (low - from) / (to - from), b = (double) (high - from) / (to - from);
        part[0] = Math.max(part[0], Math.min(a, b));
        part[1] = Math.min(part[1], Math.max(a, b));
        return part[0] <= part[1];
    }

    private static int flat(Cell a, Cell b) {
        int dx = a.x() - b.x(), dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }
}
