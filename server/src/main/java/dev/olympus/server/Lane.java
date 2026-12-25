package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.function.Function;

/** How far a body gets along a straight line before it touches a cell it has no business in. Pure. */
final class Lane {
    /** Feet that stand across grass and a path keep the higher level. */
    private static final double LIP = 1.0 / 16 + 1e-5;
    /** A body that leans on a wall does not run into the next block of it. */
    private static final double SKIN = 1e-4;
    private static final double NONE = Double.POSITIVE_INFINITY;

    private Lane() {}

    /**
     * @param clear how far the middle of the body may go
     * @param danger whether a hazard ends it there, and not a wall, an edge or ground out of view
     * @param touch how far it goes until the body reaches over a cell of the other level, infinite when there is none
     */
    record Reach(double clear, boolean danger, double touch) {}

    private record Entry(Cell cell, double at) {}

    static boolean level(Surface surface, double y) { return surface.usable() && Math.abs(surface.y() - y) <= LIP; }

    /**
     * Looks at every cell the body crosses, nearest first, and at none behind the first that ends the lane. A lane of nine
     * blocks crosses at most about thirty.
     *
     * @param ux the direction, {@code uz} the other half of it, of length one together
     * @param half half the width that has to fit
     * @param other a second level the feet may go over, from or to a step. NaN without one
     */
    static Reach along(Function<Cell, Surface> view, double x, double z, double ux, double uz, double length, double half, double y, double other) {
        double dx = ux * length, dz = uz * length, touch = NONE, end = length;
        half -= SKIN;
        var entries = new ArrayList<Entry>();
        for (var cell : Sweep.cells(x, z, dx, dz, half)) entries.add(new Entry(cell, Sweep.entry(x, z, dx, dz, half, cell) * length));
        entries.sort(Comparator.comparingDouble(Entry::at));
        for (var entry : entries) {
            // Farther on than the leaf of a door that ends the lane.
            if (entry.at >= end) break;
            var surface = view.apply(entry.cell);
            var leaf = surface.leaf();
            if (leaf != null && leaf.blocks(x, z, dx, dz, half)) end = Math.min(end, Sweep.entry(x, z, dx, dz, half, leaf) * length);
            if (level(surface, y)) continue;
            if (level(surface, other)) {
                touch = Math.min(touch, entry.at);
                continue;
            }
            // Come up a step, the toes stand on it and the middle is still over the ground below. From there it goes on, not back down.
            if (surface.usable() && surface.y() < y && y - surface.y() < 1.01 && cell(x, z).equals(entry.cell)) continue;
            // Beside the body already. A way along it or off it brings the body no nearer.
            if (entry.at <= 0 && gap(entry.cell, x, z) > 0 && gap(entry.cell, x + ux * 1e-3, z + uz * 1e-3) >= gap(entry.cell, x, z) - 1e-9) continue;
            return new Reach(Math.min(end, entry.at), surface == Surface.DANGER && entry.at <= end, touch);
        }
        return new Reach(end, false, touch);
    }

    static Reach along(Function<Cell, Surface> view, double x, double z, double ux, double uz, double length, double half, double y) {
        return along(view, x, z, ux, uz, length, half, y, Double.NaN);
    }

    private static Cell cell(double x, double z) { return new Cell((int) Math.floor(x), (int) Math.floor(z)); }

    /** Distance from a point to a cell along the axis that separates them most, negative inside it. */
    private static double gap(Cell cell, double x, double z) {
        return Math.max(Math.max(cell.x() - x, x - cell.x() - 1), Math.max(cell.z() - z, z - cell.z() - 1));
    }
}
