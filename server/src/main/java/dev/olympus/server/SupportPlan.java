package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Which air around a high piece of work has to be looked at before a pillar can be planned there, and whether somebody
 * still needs a support.
 * Pure: the world is read through {@link Ground}, so nothing is concluded from cells nobody has seen.
 */
final class SupportPlan {
    /** Where a body stands. Its box is six tenths of a block wide, so it can stand on up to four blocks. */
    record Body(double x, double y, double z) {}

    /** Who has been standing on which support, and since when. Nobody loses it, but a house does not wait for ever, either. */
    static final class Stay {
        /** Ticks one body may hold up a support, and the longest time between two looks that still counts as one stay. */
        static final int LIMIT = 1200, GAP = 200;
        private record Seen(UUID who, int since, int last) {}
        private final Map<Cell, Seen> seen = new HashMap<>();

        /** Note that this body stands there now. True once it has done so for the whole limit. */
        boolean over(Cell support, UUID who, int now) {
            if (seen.size() > 256) seen.values().removeIf(s -> now - s.last > GAP);
            var before = seen.get(support);
            boolean same = before != null && before.who.equals(who) && now - before.last <= GAP;
            var stay = new Seen(who, same ? before.since : now, now);
            seen.put(support, stay);
            return now - stay.since >= LIMIT;
        }
    }

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** A pillar further away than this from the work does not bring it within reach. */
    private static final int NEAR = 18, SPREAD = 4;
    /** The tallest pillar a crew raises. */
    static final int TALLEST = 24;
    private static final double HALF = 0.3;

    private SupportPlan() {}

    /**
     * The highest cell nobody has seen in each column where a pillar beside the target might stand, best column first. The
     * sweep of a worker in the yard looks down and ahead, so the air beside a roof is unknown until somebody looks up at it.
     * A column that is known to be blocked beside the target is left out. At most 56 columns down to {@code floor}.
     */
    static List<Cell> unseen(Ground ground, Cell target, int floor) {
        var out = new ArrayList<Cell>();
        for (int dx = -SPREAD; dx <= SPREAD; dx++) for (int dz = -SPREAD; dz <= SPREAD; dz++) {
            if (dx == 0 && dz == 0 || dx * dx + dz * dz > NEAR) continue;
            for (int y = target.y() + 1; y >= floor; y--) {
                var cell = new Cell(target.x() + dx, y, target.z() + dz);
                if (!ground.known(cell)) {
                    out.add(cell);
                    break;
                }
                if (!ground.clear(cell)) break;
            }
        }
        out.sort(Comparator.comparingDouble(c -> Math.abs(Math.hypot(c.x() - target.x(), c.z() - target.z()) - 1.5)));
        return out;
    }

    /**
     * A place in the yard to look at those columns from: outside the wall they stand before, level with the target. The
     * nearest such side where the worker is not already, or null. {@code min} and {@code max} are the corners of the house.
     */
    static Cell lookout(List<Cell> unseen, Cell target, Cell here, Cell min, Cell max, int distance) {
        Cell best = null;
        for (var side : SIDES) {
            int edge = side[0] != 0 ? (side[0] > 0 ? max.x() : min.x()) : side[1] > 0 ? max.z() : min.z();
            if (unseen.stream().noneMatch(c -> beyond(c, side, edge) > 0)) continue;
            var spot = side[0] != 0 ? new Cell(edge + side[0] * distance, min.y(), Math.clamp(target.z(), min.z(), max.z()))
                    : new Cell(Math.clamp(target.x(), min.x(), max.x()), min.y(), edge + side[1] * distance);
            // Whoever stands there already has seen what there is to see.
            if (beyond(here, side, edge) > 0 && flat(here, spot) <= SPREAD) continue;
            if (best == null || flat(here, spot) < flat(here, best)) best = spot;
        }
        return best;
    }

    private static int beyond(Cell cell, int[] side, int edge) {
        return side[0] != 0 ? (cell.x() - edge) * side[0] : (cell.z() - edge) * side[1];
    }

    private static int flat(Cell a, Cell b) { return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()); }

    /**
     * Whether a support that the drawing asked for may go before the house is done: its own block stands, nothing of the
     * column is left above it, and no open block beside it would be without a face then.
     * @param faced whether this open block has something else to click on
     */
    static boolean spent(Cell support, boolean stands, Predicate<Cell> column, Predicate<Cell> open, Predicate<Cell> faced) {
        if (!stands || column.test(support.offset(0, 1, 0))) return false;
        for (int dy = -1; dy <= 1; dy += 2) if (open.test(support.offset(0, dy, 0)) && !faced.test(support.offset(0, dy, 0))) return false;
        for (var side : SIDES) {
            var beside = support.offset(side[0], 0, side[1]);
            if (open.test(beside) && !faced.test(beside)) return false;
        }
        return true;
    }

    /**
     * Whether a block that somebody climbed out on fills a hole: two of its sides at least are no open air. Out in the field
     * that is ground again, and nobody has to climb down for it. A post that stands free has its sides open.
     */
    static boolean fills(Ground ground, Cell step) {
        int open = 0;
        for (var side : SIDES) if (ground.clear(step.offset(side[0], 0, side[1]))) open++;
        return open <= 2;
    }

    /**
     * Whether one of these bodies stands on this support, or on the temporary blocks it carries. A body in a jump above it
     * counts, too. Whoever only leans over it from other footing does not. At most as many blocks upwards as the tallest
     * pillar has.
     */
    static boolean carries(Ground ground, Cell support, Predicate<Cell> temporary, Collection<Body> bodies) {
        int top = support.y();
        while (top - support.y() < TALLEST && temporary.test(new Cell(support.x(), top + 1, support.z()))) top++;
        for (var body : bodies) {
            if (Math.abs(body.x - support.x() - 0.5) >= 0.5 + HALF || Math.abs(body.z - support.z() - 0.5) >= 0.5 + HALF
                    || body.y <= support.y() + 0.9 || body.y >= top + 2.3) continue;
            var feet = new Cell((int) Math.floor(body.x), (int) Math.floor(body.y + 0.01), (int) Math.floor(body.z));
            if (feet.x() == support.x() && feet.z() == support.z() || !(Math.abs(ground.stand(feet) - body.y) < 0.1)) return true;
        }
        return false;
    }
}
