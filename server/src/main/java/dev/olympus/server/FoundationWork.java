package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * Decisions about the ground under the floor of a plan: which gap is next, how often a miss counts, which floor tile
 * would close the last view of another one, and where to stand to look under a lip. The builder keeps the queues.
 * Works only from cells the crew has seen. An unseen cell is never open and never sound.
 */
final class FoundationWork {
    /** What the crew knows about its site. */
    interface View {
        /** Somebody has seen this cell and a look passes through it. */
        boolean open(Cell at);
        /** Somebody has seen what stands in this cell. */
        boolean solid(Cell at);
        /** A tile of the floor belongs here, is missing and can still be had. */
        boolean missing(Cell at);
        /** A full block of a wall belongs here, is missing and can still be had. It needs nothing but what lies below it. */
        boolean wall(Cell at);
        /** Somebody is about to lay a block here. */
        boolean taken(Cell at);
        /** Between the outer walls or in one of them. */
        boolean inside(Cell at);
    }

    /** Where to aim inside a cell. The upper corners show under a lip that hides the middle. */
    static final double[][] POINTS = {{.5, .5, .5}, {.5, .85, .15}, {.5, .85, .85}, {.15, .85, .5}, {.85, .85, .5}};
    /** A miss from beside the gap says three times as much as one from across the yard. */
    static final int NEAR = 3, FAR = 1;
    private static final int GIVE_UP = 4 * NEAR, GIVE_UP_DEEP = NEAR;
    /** One miss may be bad luck, somebody in the way for example. After more the gap waits for the walls. */
    private static final int PATIENCE = NEAR;
    /** Cells one search for daylight visits, and standing places one search for a view tries. */
    static final int DAYLIGHT = 24, STANCES = 48;
    /** A gap under a finished wall is worth a walk of six blocks more. Later only its own tile can be in the way. */
    private static final int LIP = 36;

    private final View view;

    FoundationWork(View view) { this.view = view; }

    /** An old temporary block below the floor carries it, or lies in the yard. It is in nobody's way. */
    static boolean remains(int y, int floor) { return y < floor; }

    /** Whether the crew stops trying. A second and third layer only make the first one easier. A needed one always waits. */
    static boolean given(int misses, int depth, boolean needed) {
        return !needed && misses >= (depth > 1 ? GIVE_UP_DEEP : GIVE_UP);
    }

    static int miss(int dx, int dy, int dz) { return dx * dx + dz * dz <= 20 && Math.abs(dy) <= 4 ? NEAR : FAR; }

    /**
     * The next gap for a worker here, or null. One that was missed twice waits until there is nothing to place, and so
     * does one with nothing around it to put a block against. Its neighbours change that. {@code late} is false on the
     * first call of a turn. Looks at every gap once.
     */
    Cell next(Collection<Cell> gaps, Cell here, int floor, ToIntFunction<Cell> misses, boolean late) {
        Cell best = null;
        double least = Double.MAX_VALUE;
        for (var gap : gaps) {
            int missed = misses.applyAsInt(gap);
            if ((missed > PATIENCE || !faced(gap)) != late) continue;
            double dx = gap.x() - here.x(), dy = gap.y() - here.y(), dz = gap.z() - here.z();
            double score = dx * dx + dy * dy + dz * dz - (view.solid(new Cell(gap.x(), floor + 1, gap.z())) ? LIP : 0) + missed * 100;
            if (score < least) { least = score; best = gap; }
        }
        return best;
    }

    private boolean faced(Cell gap) {
        if (view.solid(gap.offset(0, -1, 0))) return true;
        for (int side = 0; side < 4; side++) if (view.solid(beside(gap, side))) return true;
        return false;
    }

    /**
     * Whether a tile here closes the only way in to a missing tile that already has a wall on top. That one goes in
     * first. Farther from daylight always comes before nearer, so two tiles never wait for each other.
     * Four neighbours with at most five searches of {@link #DAYLIGHT} cells each.
     */
    boolean seals(Cell tile) {
        var depths = new HashMap<Cell, Integer>();
        for (int side = 0; side < 4; side++) {
            var other = beside(tile, side);
            if (!view.missing(other) || !view.solid(other.offset(0, 1, 0))) continue;
            int depth = depths.computeIfAbsent(other, this::daylight);
            if (depths.computeIfAbsent(tile, this::daylight) >= depth) continue;
            boolean elsewhere = false;
            for (int s = 0; s < 4 && !elsewhere; s++) {
                var way = beside(other, s);
                elsewhere = !way.equals(tile) && view.open(way) && depths.computeIfAbsent(way, this::daylight) < depth;
            }
            if (!elsewhere) return true;
        }
        return false;
    }

    /**
     * Whether this block of the first course closes the last side from which one gets at a missing tile out of the house:
     * the corner of a floor, with a wall coming from both sides. Outside there may be a hillside, or no way there any more.
     * Four neighbours with three sides each.
     */
    boolean corners(Cell wall) {
        for (int side = 0; side < 4; side++) {
            var over = beside(wall, side);
            if (view.missing(over.offset(0, -1, 0)) && !reached(over, wall, true)) return true;
        }
        return false;
    }

    /**
     * Whether this block shuts in the open cell of a wall beside it: the corner of a house in a hillside, where two walls
     * meet and earth lies behind both. That one goes in first. Of two cells with no other side than each other neither
     * waits, and a longer ring cannot be: a block waits only for one whose other sides are all closed, so nobody waits for
     * a third one through an open cell. Eight cells with three sides each at most.
     */
    boolean pockets(Cell block) {
        for (int side = 0; side < 4; side++) {
            var other = beside(block, side);
            if (view.wall(other) && !reached(other, block, false) && reached(block, other, false)) return true;
        }
        return false;
    }

    /** Whether one gets at this cell from another side than {@code last}. A side that somebody is closing counts as closed. */
    private boolean reached(Cell cell, Cell last, boolean inside) {
        for (int side = 0; side < 4; side++) {
            var way = beside(cell, side);
            if (!way.equals(last) && (!inside || view.inside(way)) && view.open(way) && !view.taken(way)) return true;
        }
        return false;
    }

    /** Steps along the open floor to a cell with nothing above it. */
    private int daylight(Cell from) {
        var steps = new HashMap<Cell, Integer>();
        var queue = new ArrayDeque<Cell>();
        steps.put(from, 0);
        queue.add(from);
        for (int visited = 0; !queue.isEmpty() && visited < DAYLIGHT; visited++) {
            var at = queue.remove();
            if (view.open(at.offset(0, 1, 0))) return steps.get(at);
            for (int side = 0; side < 4; side++) {
                var next = beside(at, side);
                if (view.open(next) && steps.putIfAbsent(next, steps.get(at) + 1) == null) queue.add(next);
            }
        }
        return DAYLIGHT;
    }

    private static Cell beside(Cell at, int side) { return at.offset(side == 0 ? 1 : side == 1 ? -1 : 0, 0, side == 2 ? 1 : side == 3 ? -1 : 0); }

    /** The first of these standing places whose eyes get a look into a cell, or null. Reads only seen cells on the way. */
    Cell vantage(List<Cell> stances, double eye, double reach, Cell target) {
        int tried = 0;
        for (var feet : stances) {
            if (++tried > STANCES) return null;
            for (var point : POINTS)
                if (looks(feet.x() + .5, feet.y() + eye, feet.z() + .5, target.x() + point[0], target.y() + point[1], target.z() + point[2], reach, target))
                    return feet;
        }
        return null;
    }

    /** Whether every cell between the eye and the target is seen and open. Visits each cell on the line once. */
    private boolean looks(double x, double y, double z, double tx, double ty, double tz, double reach, Cell target) {
        double[] from = {x, y, z}, way = {tx - x, ty - y, tz - z}, next = new double[3], step = new double[3];
        double length = Math.sqrt(way[0] * way[0] + way[1] * way[1] + way[2] * way[2]);
        if (length > reach) return false;
        int[] at = new int[3], turn = new int[3];
        for (int i = 0; i < 3; i++) {
            at[i] = (int) Math.floor(from[i]);
            turn[i] = way[i] > 0 ? 1 : -1;
            step[i] = way[i] == 0 ? Double.MAX_VALUE : Math.abs(1 / way[i]);
            next[i] = way[i] == 0 ? Double.MAX_VALUE : (way[i] > 0 ? at[i] + 1 - from[i] : from[i] - at[i]) * step[i];
        }
        for (int cells = 0; cells < 32; cells++) {
            var here = new Cell(at[0], at[1], at[2]);
            if (here.equals(target)) return true;
            if (!view.open(here)) return false;
            int axis = next[0] < next[1] ? next[0] < next[2] ? 0 : 2 : next[1] < next[2] ? 1 : 2;
            if (next[axis] > 1) return false;
            at[axis] += turn[axis];
            next[axis] += step[axis];
        }
        return false;
    }
}
