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
    /** Rings of columns, the first of them {@link #OUT} blocks outside, in which dry ground is looked for. */
    private static final int RINGS = 3;
    /** How far such ground may lie above or below the floor. */
    private static final int STEEP = 4;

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

    /** The nearest of the places where one can come in, or null without any. */
    static Cell gate(Set<Cell> places, Cell from, Predicate<Cell> outside) {
        Cell best = null;
        for (var at : places) if ((best == null || far(from, at) < far(from, best)) && outside.test(at)) best = at;
        return best;
    }

    /**
     * Where one goes whose usual place beside the plot lies in water, going by the crew's map: to the nearest dry ground beside the plot,
     * on whatever side. The usual place stays where the map shows no water, and where nobody has seen dry ground. {@link #RINGS} rings
     * round the plot are read, about 300 columns for a lodge.
     *
     * @param usual a place beside the plot, feet at the height of the floor
     * @param open whether one may stand there
     */
    static Cell dry(int minX, int minZ, int maxX, int maxZ, Cell usual, Cell from, DistrictLayout.Chart chart, Predicate<Cell> open) {
        if (chart.feet(usual.x(), usual.z()) != DistrictLayout.WATER) return usual;
        Cell best = null;
        double least = Double.MAX_VALUE;
        for (int out = OUT; out < OUT + RINGS; out++)
            for (int x = minX - out; x <= maxX + out; x++) for (int z = minZ - out; z <= maxZ + out; z++) {
                if (x > minX - out && x < maxX + out && z > minZ - out && z < maxZ + out) {
                    z = maxZ + out - 1;
                    continue;
                }
                double cost = Math.hypot(x - from.x(), z - from.z()) + out;
                if (cost >= least) continue;
                int feet = chart.feet(x, z);
                // Below any ground lie the marks for water, for lava and for a column nobody has seen.
                if (feet <= DistrictLayout.UNKNOWN || Math.abs(feet - usual.y()) > STEEP || !broad(chart, x, z, feet)) continue;
                var at = new Cell(x, feet, z);
                if (!open.test(at)) continue;
                best = at;
                least = cost;
            }
        return best == null ? usual : best;
    }

    /** Not a single stone in the water: one can walk on from there to two sides. */
    private static boolean broad(DistrictLayout.Chart chart, int x, int z, int feet) {
        int on = 0;
        for (int i = 0; i < 4; i++) if (Math.abs(chart.feet(x + (i - 1) % 2, z + (i - 2) % 2) - feet) <= 1) on++;
        return on >= 2;
    }

    private Cell place(int i) { return new Cell(xs[i / 3], floor, zs[i % 3]); }

    private static double far(Cell from, Cell to) { return Math.hypot(to.x() - from.x(), to.z() - from.z()); }
}
