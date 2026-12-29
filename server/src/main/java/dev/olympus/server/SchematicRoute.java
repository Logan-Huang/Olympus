package dev.olympus.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * A short walking route across the crew's own work yard, one block at a time.
 *
 * <p>The surface navigator plans only over cells in the worker's current view. A worker outside a finished wall
 * cannot see the floor beyond the doorway. This route reads collision shapes only inside the claimed yard, which the
 * crew cleared and built itself. Each step is then handed back to the navigator, which still checks every move.
 * Pure: the world is read through {@link Ground}.
 */
final class SchematicRoute {
    record Cell(int x, int y, int z) {
        Cell offset(int dx, int dy, int dz) { return new Cell(x + dx, y + dy, z + dz); }
    }

    /** Standing height of a worker whose feet are in this cell, or NaN where they cannot stand. */
    interface Ground {
        double stand(Cell feet);
        boolean clear(Cell cell);
        /** Whether anybody on the crew has seen this cell. */
        default boolean known(Cell cell) { return true; }
        /** Farmland with a crop above. Called only when both cells are known. */
        default boolean planted(Cell soil) { return false; }
        /** Only an observed, complete, dry rung on a verified backing. */
        default Facing rung(Cell cell) { return null; }
        default boolean plannedRung(Cell cell) { return false; }
        default boolean floor(Cell feet) { return false; }
        /** What takes up a side of this cell, as the panel of a door does, or null. */
        default NavigationRoute.Leaf panel(Cell feet) { return null; }
    }

    record Facing(int x, int z) {}
    record Ladder(Cell foot, Cell top, Facing facing) {}
    record Step(Cell feet, double y, Ladder ladder) {}

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** Drops up to this height cost no health. Deeper ones, up to four blocks, cost at most a heart and are a last resort. */
    static final double SAFE_DROP = 2.51, MAX_DROP = 4.01;
    /** A drop deeper than this can cost health. As many blocks of a way round are better, and only without one it is taken. */
    private static final double HURTS = 3.01, ROUND = 40;
    private static final double FARMLAND_HEIGHT = 15.0 / 16;

    private SchematicRoute() {}

    /** Cheapest route between two standing cells inside the inclusive bounds, or an empty list. */
    static List<Step> find(Ground ground, Cell from, Cell to, Cell min, Cell max, int limit) {
        return find(ground, from, Double.NaN, to, min, max, limit);
    }

    /**
     * As above, from where a worker actually stands. A worker can stand where the footing rules do not
     * predict, for example over the edge of a stair, so its measured height is the start when given.
     */
    static List<Step> find(Ground ground, Cell from, double standing, Cell to, Cell min, Cell max, int limit) {
        if (!inside(from, min, max) || !inside(to, min, max)) return List.of();
        double start = ground.stand(from), goal = ground.stand(to);
        if (Double.isNaN(start)) start = standing;
        if (Double.isNaN(start) || Double.isNaN(goal)) return List.of();
        return search(ground, Map.of(from, 0.0), start, to, min, max, limit, false, null);
    }

    /** What it costs to walk to a place, and from which of the places the search began with. */
    record Reach(double cost, Cell start) {}

    /**
     * The ways to all places round here, nearest first, for no more than {@code limit} of them. One look at the ground
     * instead of a route to each place that comes into question.
     *
     * @param from the places to begin at and what it takes to get to each
     * @param standing measured height for a start whose footing the rules do not predict, or NaN
     * @param level only steps that can be walked both ways
     */
    static Map<Cell, Reach> reach(Ground ground, Map<Cell, Double> from, double standing, Cell min, Cell max, int limit, boolean level) {
        var out = new HashMap<Cell, Reach>();
        search(ground, from, standing, null, min, max, limit, level, out);
        return out;
    }

    private record Node(Cell feet, double y, double cost, double rank) {}

    /** Without a goal it goes on to the limit and leaves what it came to in {@code reached}. */
    private static List<Step> search(Ground ground, Map<Cell, Double> from, double standing, Cell to, Cell min, Cell max, int limit,
                                     boolean level, Map<Cell, Reach> reached) {
        // Flat floors have many equally short paths. Continue towards the goal
        // before expanding the entire rectangle between worker and destination.
        var open = new PriorityQueue<Node>((a, b) -> {
            int rank = Double.compare(a.rank, b.rank);
            return rank != 0 ? rank : Double.compare(b.cost, a.cost);
        });
        var best = new HashMap<Cell, Double>();
        var came = new HashMap<Cell, Cell>();
        var climbs = new HashMap<Cell, Ladder>();
        var height = new HashMap<Cell, Double>();
        from.forEach((feet, cost) -> {
            double y = ground.stand(feet);
            if (Double.isNaN(y)) y = standing;
            if (Double.isNaN(y) || !inside(feet, min, max)) return;
            open.add(new Node(feet, y, cost, cost + distance(feet, to)));
            best.put(feet, cost);
            height.put(feet, y);
        });
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < limit) {
            var node = open.poll();
            if (node.cost > best.getOrDefault(node.feet, Double.MAX_VALUE)) continue;
            if (reached != null) {
                var before = came.get(node.feet);
                reached.put(node.feet, new Reach(node.cost, before == null ? node.feet : reached.get(before).start()));
            } else if (node.feet.equals(to)) {
                var out = new ArrayList<Step>();
                for (var at = node.feet; at != null; at = came.get(at)) out.add(new Step(at, height.get(at), climbs.get(at)));
                Collections.reverse(out);
                return out;
            }
            for (var side : SIDES) {
                var column = node.feet.offset(side[0], 0, side[1]);
                // An entire run is one transition between supported floors.
                // A rung is neither ordinary footing nor a place to stop work.
                var ladder = ladder(ground, column, min, max);
                if (ladder != null && (column.y == ladder.top.y || column.y == ladder.foot.y
                        || side[0] == ladder.facing.x && side[1] == ladder.facing.z)
                        && ground.stand(node.feet) == node.y) {
                    boolean up = column.equals(ladder.foot);
                    var exit = up ? ladder.top : ladder.foot;
                    for (var out : SIDES) {
                        boolean wall = out[0] == -ladder.facing.x && out[1] == -ladder.facing.z;
                        var next = exit.offset(out[0], up && wall ? 1 : 0, out[1]);
                        if (!inside(next, min, max)) continue;
                        double y = ground.stand(next);
                        if (Double.isNaN(y) || y - next.y > 0.5 || node.y - node.feet.y > 0.5) continue;
                        double cost = node.cost + 2 + Math.abs(y - node.y) * 1.5;
                        if (cost >= best.getOrDefault(next, Double.MAX_VALUE)) continue;
                        best.put(next, cost);
                        came.put(next, node.feet);
                        climbs.put(next, ladder);
                        height.put(next, y);
                        open.add(new Node(next, y, cost, cost + distance(next, to)));
                    }
                }
                for (int dy = 1; dy >= (level ? -1 : -4); dy--) {
                    var next = column.offset(0, dy, 0);
                    if (!inside(next, min, max)) continue;
                    double y = ground.stand(next);
                    if (!canStep(ground, node.feet, node.y, next, y) || level && y - node.y < -1.01) continue;
                    double rise = y - node.y;
                    // A drop past three blocks costs at most a heart of fall damage. Only a worker with no
                    // other way down takes it, for example off a finished roof. Twelve blocks were too few for that:
                    // in the lab half the ways with such a drop had another way down.
                    double cost = node.cost + 1 + Math.abs(rise) * 0.5 + (rise < -HURTS ? ROUND : rise < -SAFE_DROP ? 12 : 0);
                    if (cost < best.getOrDefault(next, Double.MAX_VALUE)) {
                        best.put(next, cost);
                        came.put(next, node.feet);
                        climbs.remove(next);
                        height.put(next, y);
                        open.add(new Node(next, y, cost, cost + distance(next, to)));
                    }
                    break;
                }
            }
        }
        return List.of();
    }

    /** Recheck the next stride against the same footing and clearance rules used by the search. */
    static boolean intact(Ground ground, Step from, Step to) {
        return to.ladder == null && ground.stand(to.feet) == to.y && canStep(ground, from.feet, from.y, to.feet, to.y);
    }

    static boolean canStep(Ground ground, Cell from, double standing, Cell next, double y) {
        double rise = y - standing;
        if (!Double.isFinite(rise) || rise > 1.01 || rise < -MAX_DROP) return false;
        if (rise > 0.6) return ground.clear(from.offset(0, 2, 0))
                && (standing - from.y <= 0.01 || ground.clear(from.offset(0, 3, 0)));
        if (rise >= -0.6) return true;
        // Include the extra head cell when stepping off a raised slab.
        int top = from.y + (standing - from.y > 0.2 ? 2 : 1);
        for (int h = top; h >= next.y + 2; h--)
            if (!ground.clear(new Cell(next.x, h, next.z))) return false;
        if (y - next.y == FARMLAND_HEIGHT && planted(ground, next)) return false;
        // Momentum can carry the front of the body onto a raised bed beyond a narrow landing.
        // A fall of at most half a block onto that bed cannot trample it.
        return standing - (next.y + FARMLAND_HEIGHT) <= 0.5
                || !planted(ground, next.offset(next.x - from.x, 0, next.z - from.z));
    }

    private static boolean planted(Ground ground, Cell soil) {
        return ground.known(soil) && ground.known(soil.offset(0, 1, 0)) && ground.planted(soil);
    }

    /** A shortcut must not turn an optional walk into a damaging drop. */
    static boolean safeDescent(List<Step> steps) {
        for (int i = 1; i < steps.size(); i++) {
            var next = steps.get(i);
            if (next.ladder == null && steps.get(i - 1).y - next.y > SAFE_DROP) return false;
        }
        return steps.size() > 1;
    }

    /** Enter beside the bottom or top rung, or from the lip above its backing. */
    private static Ladder ladder(Ground ground, Cell column, Cell min, Cell max) {
        if (!inside(column, min, max)) return null;
        var facing = ground.rung(column);
        boolean lip = facing == null;
        if (lip) {
            column = column.offset(0, -1, 0);
            if (!inside(column, min, max) || (facing = ground.rung(column)) == null) return null;
        }
        boolean up = !lip && ground.floor(column);
        if (!up && !ground.clear(column.offset(0, 1, 0))) return null;
        var end = column;
        while (true) {
            var next = end.offset(0, up ? 1 : -1, 0);
            if (!inside(next, min, max) || !facing.equals(ground.rung(next))) break;
            end = next;
        }
        if (end.equals(column)) return null;
        var foot = up ? column : end;
        var top = up ? end : column;
        // A temporary opening beside the first few rungs is not the finished landing.
        if (ground.plannedRung(top.offset(0, 1, 0)) || ground.plannedRung(foot.offset(0, -1, 0))
                || !ground.floor(foot) || !ground.clear(top.offset(0, 1, 0))
                || !ground.clear(top.offset(0, 2, 0))) return null;
        return new Ladder(foot, top, facing);
    }

    private static double distance(Cell a, Cell b) {
        if (b == null) return 0;
        return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()) + Math.abs(a.y() - b.y()) * 0.5;
    }

    private static boolean inside(Cell p, Cell min, Cell max) {
        return p.x() >= min.x() && p.y() >= min.y() && p.z() >= min.z() && p.x() <= max.x() && p.y() <= max.y() && p.z() <= max.z();
    }
}
