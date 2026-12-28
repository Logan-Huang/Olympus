package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.ArrayList;
import java.util.List;

/**
 * Places from which a cell high up on a house can be seen. The middle of a flat roof shows from the room under it or from above, never
 * from the yard: somebody went off for a block there three times in 6,000 ticks, and it stood. Only picks where to go. What there is to
 * see from there, a real look decides. Pure, unit tested.
 */
final class HighView {
    interface House {
        /** Something stands there. Where nobody has looked, the drawing says so. */
        boolean blocks(Cell cell);
    }

    /** A look goes this far, a little less than the sweep of a builder. */
    static final int FAR = 14;
    /** The next place is at least this far from the ones that showed nothing. */
    static final int APART = 3;
    private static final double EYE = 1.62, STEP = 0.25;
    private static final int[][] SIDES = {{0, -1, 0}, {0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

    private final Cell cell;
    private final List<Cell> places;
    private final House house;
    private final List<Cell> gone = new ArrayList<>();
    private int cursor;

    /** @param places where somebody can stand, the best ones first */
    HighView(Cell cell, List<Cell> places, House house) {
        this.cell = cell;
        this.places = places;
        this.house = house;
    }

    /** The next place that shows the cell, or null. Tries no more than this many, each with three lines of 56 samples at most. */
    Cell next(int most) {
        for (int end = Math.min(places.size(), cursor + most); cursor < end; ) {
            var feet = places.get(cursor++);
            if (gone.stream().anyMatch(at -> Math.abs(at.x() - feet.x()) < APART && Math.abs(at.y() - feet.y()) < APART && Math.abs(at.z() - feet.z()) < APART)
                    || !shows(feet, cell, house)) continue;
            gone.add(feet);
            return feet;
        }
        return null;
    }

    /** Nothing is left to try. */
    boolean over() { return cursor >= places.size(); }

    /** Whether a side of the cell is open towards the eyes of somebody standing there, with nothing in between. */
    static boolean shows(Cell feet, Cell cell, House house) {
        double x = feet.x() + .5, y = feet.y() + EYE, z = feet.z() + .5;
        for (var side : SIDES) {
            double tx = cell.x() + .5 + side[0] * .5, ty = cell.y() + .5 + side[1] * .5, tz = cell.z() + .5 + side[2] * .5;
            if ((x - tx) * side[0] + (y - ty) * side[1] + (z - tz) * side[2] < .1 || house.blocks(cell.offset(side[0], side[1], side[2]))) continue;
            if (clear(x, y, z, tx, ty, tz, cell, house)) return true;
        }
        return false;
    }

    private static boolean clear(double x, double y, double z, double tx, double ty, double tz, Cell cell, House house) {
        double dx = tx - x, dy = ty - y, dz = tz - z, length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length > FAR) return false;
        Cell last = null;
        for (double at = 0; at < length; at += STEP) {
            var on = new Cell((int) Math.floor(x + dx * at / length), (int) Math.floor(y + dy * at / length), (int) Math.floor(z + dz * at / length));
            if (on.equals(last) || on.equals(cell)) continue;
            if (house.blocks(on)) return false;
            last = on;
        }
        return true;
    }
}
