package dev.olympus.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The way on foot round a house whose walls stand, for example to a place that shows an open floor cell. Who comes from the yard
 * behind it has not seen the way in, but knows the drawing and the blocks of the crew. What nobody has seen counts as open ground here:
 * this only says where to go and look. Columns are counted from the corner of the plan.
 */
final class FloorWay {
    /** WALK: room to walk, as far as anybody knows. LOOK: open floor or a ditch, only a look passes. SHUT: neither. */
    enum Column { WALK, LOOK, SHUT }
    interface Site { Column at(int x, int z); }
    interface Goal { boolean at(Spot spot); }
    record Spot(int x, int z) {}

    /** Yard round the plan that a way may use, and the columns of one search. A larger site has no answer. */
    static final int MARGIN = 6, MOST = 6000;
    /** From here one looks into the cell and reaches it. */
    private static final double NEAR = 3.2;
    /** The longest straight leg. On the way the builder sees more, and the next leg takes that into account. */
    static final int LEG = 12;

    private FloorWay() {}

    /** Whether a site is small enough for a search. */
    static boolean answers(int width, int length) { return (width + 2 * MARGIN) * (length + 2 * MARGIN) <= MOST; }

    /** A place that shows this cell from beside it. With a finished block on it the cell shows only from outside. */
    static Goal shows(int width, int length, Spot cell, boolean covered, Site site) {
        return at -> (!covered || at.x < 0 || at.z < 0 || at.x >= width || at.z >= length) && shows(at, cell, site);
    }

    /**
     * From here to the nearest place of this kind, both included, or an empty list. Visits each column at most once.
     *
     * @param avoid columns that turned out to be no way
     */
    static List<Spot> way(int width, int length, Spot here, Goal goal, Site site, Set<Spot> avoid) {
        int w = width + 2 * MARGIN, l = length + 2 * MARGIN;
        if (!answers(width, length)) return List.of();
        // Someone farther out first comes to the edge of the yard.
        var start = new Spot(Math.clamp(here.x, -MARGIN, width + MARGIN - 1), Math.clamp(here.z, -MARGIN, length + MARGIN - 1));
        var cost = new double[w * l];
        var from = new int[w * l];
        Arrays.fill(cost, Double.MAX_VALUE);
        int first = (start.z + MARGIN) * w + start.x + MARGIN;
        cost[first] = 0;
        from[first] = -1;
        var queue = new PriorityQueue<double[]>(Comparator.comparingDouble(a -> a[0]));
        queue.add(new double[]{0, first});
        while (!queue.isEmpty()) {
            var next = queue.remove();
            int at = (int) next[1];
            if (next[0] > cost[at]) continue;
            int x = at % w - MARGIN, z = at / w - MARGIN;
            if (goal.at(new Spot(x, z))) {
                var way = new ArrayList<Spot>();
                for (int i = at; i >= 0; i = from[i]) way.add(new Spot(i % w - MARGIN, i / w - MARGIN));
                if (!here.equals(start)) way.add(here);
                return way.reversed();
            }
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                int nx = x + dx, nz = z + dz, to = at + dz * w + dx;
                if (dx == 0 && dz == 0 || nx < -MARGIN || nz < -MARGIN || nx >= width + MARGIN || nz >= length + MARGIN) continue;
                double sum = next[0] + (dx == 0 || dz == 0 ? 1 : 1.42);
                if (sum >= cost[to] || !walks(nx, nz, site, avoid)) continue;
                // Not past the corner of a wall.
                if (dx != 0 && dz != 0 && !(walks(nx, z, site, avoid) && walks(x, nz, site, avoid))) continue;
                cost[to] = sum;
                from[to] = at;
                queue.add(new double[]{sum, to});
            }
        }
        return List.of();
    }

    private static boolean walks(int x, int z, Site site, Set<Spot> avoid) { return site.at(x, z) == Column.WALK && !avoid.contains(new Spot(x, z)); }

    private static boolean shows(Spot at, Spot cell, Site site) {
        double dx = cell.x - at.x, dz = cell.z - at.z;
        if (dx == 0 && dz == 0 || Math.hypot(dx, dz) > NEAR) return false;
        for (double t = 0; t < 1; t += 0.1) {
            var on = new Spot((int) Math.floor(at.x + 0.5 + dx * t), (int) Math.floor(at.z + 0.5 + dz * t));
            if (!on.equals(cell) && !on.equals(at) && site.at(on.x, on.z) == Column.SHUT) return false;
        }
        return true;
    }

    interface Wall { boolean at(int x, int z); }

    /** Whether nothing stands between the eyes over one column and the other one. The two themselves do not count. */
    static boolean looks(Spot from, Spot to, Wall wall) {
        double dx = to.x - from.x, dz = to.z - from.z, length = Math.hypot(dx, dz);
        for (double step = 0.25; step < length; step += 0.25) {
            var on = new Spot((int) Math.floor(from.x + 0.5 + dx * step / length), (int) Math.floor(from.z + 0.5 + dz * step / length));
            if (!on.equals(from) && !on.equals(to) && wall.at(on.x, on.z)) return false;
        }
        return true;
    }

    /** The farthest place of the way that a straight walk from its start reaches. Never the start itself, unless that is all. */
    static Spot leg(List<Spot> way, Site site, Set<Spot> avoid) {
        var here = way.getFirst();
        var best = way.get(Math.min(1, way.size() - 1));
        for (var spot : way.subList(1, way.size())) {
            if (Math.hypot(spot.x - here.x, spot.z - here.z) > LEG) break;
            if (straight(here, spot, site, avoid)) best = spot;
        }
        return best;
    }

    /** Whether a body can walk straight from one place to the other. Samples each quarter of a block. */
    static boolean straight(Spot from, Spot to, Site site, Set<Spot> avoid) {
        double dx = to.x - from.x, dz = to.z - from.z, length = Math.hypot(dx, dz);
        for (double step = 0; step <= length; step += 0.25) {
            double x = from.x + 0.5 + dx * step / length, z = from.z + 0.5 + dz * step / length;
            for (int corner = 0; corner < 4; corner++) {
                var on = new Spot((int) Math.floor(x + (corner % 2 == 0 ? 0.3 : -0.3)), (int) Math.floor(z + (corner < 2 ? 0.3 : -0.3)));
                if (!on.equals(from) && !walks(on.x, on.z, site, avoid)) return false;
            }
        }
        return true;
    }
}
