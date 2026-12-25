package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;

import java.util.ArrayList;
import java.util.List;

/**
 * Cells touched by a walking body. The body is the player's square footprint moving along
 * a straight horizontal segment. An axis-aligned walk touches exactly the cells of its bounding
 * box. A diagonal walk no longer claims the far corners of that box, so a planned route can pass
 * beside a wall or a hazard without being treated as blocked.
 */
final class Sweep {
    private Sweep() {}

    /** Touching a cell boundary counts as touching that cell, as in the bounding box test it replaces. */
    static List<Cell> cells(double x, double z, double dx, double dz, double half) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || !Double.isFinite(dx) || !Double.isFinite(dz)
                || !Double.isFinite(half) || half < 0) throw new IllegalArgumentException("Expected a finite sweep");
        int minX = (int) Math.floor(Math.min(x, x + dx) - half), maxX = (int) Math.floor(Math.max(x, x + dx) + half);
        int minZ = (int) Math.floor(Math.min(z, z + dz) - half), maxZ = (int) Math.floor(Math.max(z, z + dz) + half);
        var cells = new ArrayList<Cell>((maxX - minX + 1) * (maxZ - minZ + 1));
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                if (touches(x, z, dx, dz, cx - half, cz - half, cx + 1 + half, cz + 1 + half)) cells.add(new Cell(cx, cz));
            }
        }
        return cells;
    }

    /** Which part of the segment, from zero to one, is over when the body first touches the cell. Zero when it does already. */
    static double entry(double x, double z, double dx, double dz, double half, Cell cell) {
        double[] range = {0, 1};
        boolean met = slab(x, dx, cell.x() - half, cell.x() + 1 + half, range) && slab(z, dz, cell.z() - half, cell.z() + 1 + half, range);
        return met ? range[0] : 1;
    }

    static double entry(double x, double z, double dx, double dz, double half, NavigationRoute.Leaf leaf) {
        double[] range = {0, 1};
        boolean met = slab(x, dx, leaf.minX() - half, leaf.maxX() + half, range) && slab(z, dz, leaf.minZ() - half, leaf.maxZ() + half, range);
        return met ? range[0] : 1;
    }

    /** Segment against the cell grown by the body's half-width (a Minkowski sum), using closed slabs. */
    static boolean touches(double x, double z, double dx, double dz,
                           double minX, double minZ, double maxX, double maxZ) {
        double[] range = {0, 1};
        return slab(x, dx, minX, maxX, range) && slab(z, dz, minZ, maxZ, range);
    }

    private static boolean slab(double origin, double direction, double lower, double upper, double[] range) {
        if (Math.abs(direction) < 1e-12) return origin >= lower && origin <= upper;
        double a = (lower - origin) / direction, b = (upper - origin) / direction;
        range[0] = Math.max(range[0], Math.min(a, b));
        range[1] = Math.min(range[1], Math.max(a, b));
        return range[0] <= range[1];
    }

    /** The end of a glide stays inside one cell, at least {@code margin} from each of its edges. */
    static boolean rests(double x, double z, double dx, double dz, int cellX, int cellZ, double margin) {
        if (!Double.isFinite(x + z + dx + dz + margin) || margin < 0 || margin >= 0.5)
            throw new IllegalArgumentException("Expected a finite glide and a margin below half a block");
        double endX = x + dx, endZ = z + dz;
        return endX >= cellX + margin && endX <= cellX + 1 - margin && endZ >= cellZ + margin && endZ <= cellZ + 1 - margin;
    }
}
