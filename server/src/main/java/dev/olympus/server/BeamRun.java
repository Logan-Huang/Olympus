package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.Arrays;
import java.util.HashMap;

/**
 * A row one block wide that somebody lays from on top of it, block against block, walking along on what it has just laid. From the
 * ground every four logs of a beam at the roof took one pillar down, five steps and one pillar up, 200 to 240 ticks. Along the top
 * a log takes about ten. Pure: the site is read through {@link StationPlan.Site}. It estimates like that one, and the crew still
 * checks every step and every click against the world.
 */
final class BeamRun {
    private BeamRun() {}

    /** A shorter row pays for no walk of its own, and a longer one is begun once more from its end. */
    static final int LEAST = 4, MOST = 32;
    /** Ticks for one block of it, the step on included, and starts that are looked at for one search. */
    static final double EACH = 9;
    static final int STARTS = 64;
    /** North, south, west and east, in the order of the bits of {@link StationPlan.Site#sides}. */
    private static final int[][] WAYS = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};

    interface Row {
        /** Known empty room for a body that passes through, whatever is planned there. */
        boolean free(int x, int y, int z);
        /** A whole block. Nobody walks on along slabs or a fence with the feet at one height. */
        boolean whole(int target);
    }

    /** @param feet on the block that the row begins at, @param cells the row from there, @param ticks for the way to its beginning */
    record Run(Cell feet, int dx, int dz, int[] cells, double ticks) {
        double rate() { return cells.length / (ticks + EACH * cells.length + StationPlan.PAUSE); }
    }

    /** The one that brings most blocks a tick, or null. Reads each cell of the box once and at most sixty-four rows. */
    static Run best(StationPlan.Site site, Row row, int[] lo, int[] hi) {
        Run best = null;
        int starts = 0;
        for (int y = lo[1]; y <= hi[1]; y++) for (int z = lo[2]; z <= hi[2]; z++) for (int x = lo[0]; x <= hi[0]; x++) {
            int first = site.open(x, y, z);
            if (first < 0) continue;
            for (int d = 0; d < WAYS.length; d++) {
                int dx = WAYS[d][0], dz = WAYS[d][1], bx = x - dx, bz = z - dz;
                if (!goesOn(site, first, d) || !site.solid(bx, y, bz)) continue;
                double way = site.way(bx, y + 1, bz);
                if (way < 0 || site.taken(bx, bz)) continue;
                if (++starts > STARTS) return best;
                var cells = cells(site, row, x, y, z, d);
                if (cells.length < LEAST) continue;
                var run = new Run(new Cell(bx, y + 1, bz), dx, dz, cells, way == 0 ? 0 : way + StationPlan.SETTLE);
                if (best == null || run.rate() > best.rate()) best = run;
            }
        }
        return best;
    }

    /** The face of the one before gives this one its state. */
    private static boolean goesOn(StationPlan.Site site, int target, int d) {
        // Stairs turn with the view, and that goes back along the row.
        return !site.waits(target) && site.look(target) < 0 && (site.sides(target) >> (d + 2 ^ 1) & 1) != 0;
    }

    private static int[] cells(StationPlan.Site site, Row row, int x, int y, int z, int d) {
        var out = new int[MOST];
        var spent = new HashMap<Integer, Integer>();
        int n = 0;
        for (; n < MOST; n++, x += WAYS[d][0], z += WAYS[d][1]) {
            int t = n == 0 ? site.open(x, y, z) : site.follows(x, y, z);
            if (t < 0 || !goesOn(site, t, d) || !row.whole(t) || !row.free(x, y, z) || !row.free(x, y + 1, z) || !row.free(x, y + 2, z)) break;
            int item = site.item(t);
            if (item < 0 || spent.merge(item, 1, Integer::sum) > site.stock(item)) break;
            out[n] = t;
        }
        return Arrays.copyOf(out, n);
    }
}
