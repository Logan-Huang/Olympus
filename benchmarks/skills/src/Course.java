package dev.olympus.server;

import dev.olympus.server.Card.Better;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Walks an obstacle course with the production leg planner. {@link Waypoints} picks every leg, {@link LegRelay} decides
 * whether to stop and look, and this class keeps the same stall, pocket and backtrack books as {@code Walk.Journey}.
 * Sight is one ray from the eyes to each floor, over a height map.
 *
 * <p>Left out: momentum, braking, turning, jumping, crowds, {@code Navigator}'s open-lane shortcut and its last few
 * steps to the goal, water, leaves and flight.
 */
final class Course {
    private static final double LOOK_AHEAD = 5;
    /** Each course is walked from five neighbouring cells, so one lucky or unlucky stance doesn't decide the result. */
    private static final int[][] STARTS = {{0, 0}, {0, 1}, {0, -1}, {-1, 0}, {-2, 0}};
    private static final double[] LEVELS = {0, 1, 0.5, -1.0 / 16, -0.5, -1, -2, -3};

    final String id;
    private final Map<Cell, Double> heights = new HashMap<>();
    private final Set<Cell> hazards = new HashSet<>();
    private final Cell start, end;
    private final double radius;
    private boolean sealed;

    private Course(String id, int x, int z, int goalX, int goalZ, double radius) {
        this.id = id;
        this.start = new Cell(x, z);
        this.end = new Cell(goalX, goalZ);
        this.radius = radius;
    }

    private Course fill(int x1, int z1, int x2, int z2, double height) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
            for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) heights.put(new Cell(x, z), height);
        return this;
    }

    private Course wall(int x1, int z1, int x2, int z2) { return fill(x1, z1, x2, z2, 2); }

    private Course hazard(int x1, int z1, int x2, int z2) {
        for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) hazards.add(new Cell(x, z));
        return this;
    }

    private double top(Cell cell) { return heights.getOrDefault(cell, 0.0); }

    /** The same hash and coordinates as {@code NavBenchProbe}, so both scatter identical obstacles. */
    private static int hash(int x, int z) {
        int h = x * 73856093 ^ z * 19349663;
        h ^= h >>> 13;
        return Math.floorMod(h * 0x5bd1e995, 1 << 20);
    }

    private Course scatter(int x1, int z1, int x2, int z2, int every, double height) {
        for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) if (hash(x, z) % every == 0) fill(x, z, x, z, height);
        return this;
    }

    /** The single-walker courses of {@code :server:smokeNavBench}, block for block, then three harder ones. */
    static List<Course> courses() {
        int x = 120;
        var list = new ArrayList<Course>();
        list.add(new Course("nav.open40", x, -200, x + 40, -200, 1));
        list.add(new Course("nav.diagonal28", x, -160, x + 28, -132, 1));
        list.add(new Course("nav.wall", x, -120, x + 24, -120, 1).wall(x + 12, -127, x + 12, -113));
        list.add(new Course("nav.pocket", x, -80, x + 16, -80, 1).wall(x + 4, -84, x + 4, -76)
                .wall(x - 4, -84, x + 4, -84).wall(x - 4, -76, x + 4, -76));
        list.add(new Course("nav.slalom", x, -40, x + 26, -40, 1).wall(x + 6, -46, x + 6, -38)
                .wall(x + 12, -42, x + 12, -34).wall(x + 18, -46, x + 18, -38));
        var stairs = new Course("nav.stairs6", x, 0, x + 27, 0, 1);
        for (int k = 1; k <= 6; k++) stairs.fill(x + 3 * k, -2, x + 30, 2, k);
        list.add(stairs);
        var descent = new Course("nav.descent", x + 28, 40, x - 4, 40, 1);
        int[] ledges = {1, 2, 3, 5, 6};
        for (int k = 0; k < ledges.length; k++) descent.fill(x + 3 * (k + 1), 38, x + 30, 42, ledges[k]);
        list.add(descent);
        list.add(new Course("nav.pillars", x, 80, x + 34, 80, 1).scatter(x + 3, 75, x + 31, 85, 6, 2));
        list.add(new Course("nav.bumps", x, 120, x + 30, 120, 1).scatter(x + 3, 117, x + 27, 123, 5, 1));
        list.add(new Course("nav.hazards", x, 160, x + 30, 160, 1).hazard(x + 8, 159, x + 10, 161)
                .hazard(x + 15, 160, x + 15, 160).hazard(x + 19, 159, x + 22, 161).hazard(x + 25, 159, x + 25, 161));
        list.add(new Course("nav.fenceGap", x, 200, x + 24, 200, 1).fill(x + 12, 191, x + 12, 209, 1.5).fill(x + 12, 206, x + 12, 206, 0));
        list.add(new Course("nav.long110", x, 240, x + 110, 240, 1.35).wall(x + 25, 232, x + 25, 248)
                .wall(x + 55, 237, x + 55, 252).wall(x + 85, 228, x + 85, 243));
        list.add(new Course("nav.deep_pocket", 0, 0, 24, 0, 1).wall(10, -6, 10, 6).wall(-6, -6, 10, -6).wall(-6, 6, 10, 6));
        // A cliff too high to drop from. The way down is a ramp 9 blocks to the side.
        list.add(new Course("nav.cliff_ramp", 0, 0, 16, 0, 1).fill(-12, -14, 5, 14, 4)
                .fill(6, 9, 6, 11, 3).fill(7, 9, 7, 11, 2).fill(8, 9, 8, 11, 1));
        var sealed = new Course("nav.sealed_goal", 0, 0, 20, 0, 1).wall(17, -3, 23, -3).wall(17, 3, 23, 3).wall(17, -3, 17, 3).wall(23, -3, 23, 3);
        sealed.sealed = true;
        list.add(sealed);
        return list;
    }

    Card run() {
        double arrived = 0, looks = 0, relays = 0, idle = 0, sensed = 0, distance = 0, ticks = 0, worst = 0, food = 0, optimum = 0;
        boolean bounded = true;
        String failure = "";
        for (var shift : STARTS) {
            var from = new Cell(start.x() + shift[0], start.z() + shift[1]);
            var walk = new Walker(from);
            var reason = walk.journey();
            if (reason.isEmpty()) arrived++;
            else failure = reason;
            bounded &= walk.looks < 60;
            looks += walk.looks;
            relays += walk.relays;
            idle += walk.idle;
            sensed += walk.sensed;
            distance += walk.walked;
            ticks += walk.moving + walk.idle;
            worst = Math.max(worst, walk.moving + walk.idle);
            food += Rules.hunger(walk.walked);
            optimum += optimum(from);
        }
        int n = STARTS.length;
        var card = new Card(id).planner("arrived", arrived, sealed ? Better.LOWER : Better.HIGHER).planner("looks", looks / n, Better.LOWER)
                .planner("relays", relays / n, Better.NEUTRAL).planner("standing_plan_ticks", idle / n, Better.LOWER)
                .planner("cells_sensed", sensed / n, Better.LOWER).model("distance", distance / n, Better.LOWER)
                .model("ticks", ticks / n, Better.LOWER).model("worst_ticks", worst, Better.LOWER).model("food_points", food / n, Better.LOWER);
        if (!sealed) card.model("path_ratio", distance / optimum, Better.LOWER).reference("grid_route", optimum / n);
        return card.end(sealed ? arrived == 0 && bounded : arrived == n, (int) arrived + "/" + n + " arrived" + (failure.isEmpty() ? "" : ", " + failure));
    }

    private final class Walker {
        private final int budget = new Performance("auto", 38).active().expansions();
        private final double goalX = end.x() + 0.5, goalY = top(end), goalZ = end.z() + 0.5;
        private double x, y, z;
        private Cell here;
        private final Deque<Cell> recent = new ArrayDeque<>();
        private final Set<Cell> failed = new HashSet<>(), deadEnds = new HashSet<>(), since = new HashSet<>();
        private final List<Set<Cell>> pockets = new ArrayList<>();
        private double best = Double.POSITIVE_INFINITY, walked;
        private Waypoints ahead, kept;
        private int stale, looks, relays, idle, moving, sensed;

        Walker(Cell from) {
            here = from;
            x = from.x() + 0.5;
            y = top(from);
            z = from.z() + 0.5;
            recent.add(from);
        }

        /** Empty on arrival, else why it gave up. */
        private String journey() {
            since.add(here);
            while (true) {
                if (near()) return "";
                if (++looks > 400) return "still looking after 400 stops";
                var search = kept != null ? kept : leg(here, List.copyOf(recent));
                kept = null;
                while (!search.done()) {
                    idle++;
                    search.advance(this::observe, budget);
                }
                var path = search.path();
                double distance = distance();
                if (distance < best - LegRelay.GAIN) gained(distance);
                else if (++stale > 16) return "no progress toward destination";
                else if (stale >= LegRelay.POCKET) {
                    if (stale == LegRelay.POCKET) {
                        pockets.add(new HashSet<>());
                        if (pockets.size() > 4) pockets.removeFirst();
                    }
                    pockets.getLast().addAll(since);
                    if (stale == LegRelay.POCKET) continue;
                }
                if (path.isEmpty() && deadEnds.size() < 3 && !deadEnds.contains(here)) {
                    var back = Waypoints.backtrack(recent, here, this::observe, Set.of(), deadEnds, Integer.MIN_VALUE);
                    if (back != null) {
                        deadEnds.add(here);
                        failed.clear();
                        path.add(back);
                    }
                }
                if (path.isEmpty()) return "no visible route";
                while (follow(path) && !near()) {
                    // The next leg was planned over the last blocks of this one. A late plan is thrown away.
                    if (ahead == null || !ahead.done() || !ahead.hasPath()) break;
                    double now = distance();
                    var verdict = LegRelay.judge(now, best, stale, false);
                    if (verdict == LegRelay.Verdict.LOOK) {
                        kept = ahead;
                        break;
                    }
                    if (verdict == LegRelay.Verdict.GAINED) gained(now);
                    else stale++;
                    relays++;
                    path = ahead.path();
                }
            }
        }

        private void gained(double distance) {
            best = distance;
            stale = 0;
            since.clear();
            since.add(here);
        }

        private double distance() { return Math.sqrt(square(goalX - x) + square(goalY - y) + square(goalZ - z)); }

        private boolean near() {
            return Math.abs(goalY - y) <= NavigationRoute.verticalTolerance(radius)
                    && (Math.hypot(goalX - x, goalZ - z) <= radius || here.distance(goalX, goalZ) <= radius);
        }

        private Waypoints leg(Cell from, Collection<Cell> walkedCells) {
            var boxes = pockets.stream().map(Waypoints.Pocket::of).toList();
            var leave = boxes.reversed().stream().filter(box -> box.contains(from)).findFirst().orElse(null);
            return new Waypoints(from, observe(from), goalX, goalY, goalZ, radius, walkedCells, false, boxes, leave);
        }

        /** Walk a leg. False when a back-and-forth calls for a new look. */
        private boolean follow(Deque<Step> path) {
            while (!path.isEmpty()) {
                var target = Waypoints.next(path, new Step(here, y));
                while (!path.isEmpty() && target.y() == y && path.peekFirst().y() == y && path.peekFirst().cell().distance(x, z) <= 9
                        && straight(path.peekFirst().cell())) target = path.removeFirst();
                ahead = null;
                if (!move(target, path.isEmpty())) return false;
                failed.clear();
                if (near()) return true;
            }
            return true;
        }

        /** The body's footprint with a margin stays on level ground, as {@code Navigator.straightRun} checks. */
        private boolean straight(Cell to) {
            for (var cell : Sweep.cells(x, z, to.x() + 0.5 - x, to.z() + 0.5 - z, 0.4)) if (!observe(cell).level(y)) return false;
            return true;
        }

        /** One tick of steady sprint at a time, planning ahead near the end of a leg. */
        private boolean move(Step to, boolean last) {
            double toX = to.cell().x() + 0.5, toZ = to.cell().z() + 0.5;
            while (true) {
                double left = Math.hypot(toX - x, toZ - z);
                if (left < 1e-9) return true;
                if (last && left <= LOOK_AHEAD) lookAhead(to);
                double step = Math.min(left, Rules.sprint()), fromX = x, fromZ = z;
                moving++;
                walked += step;
                // Four samples a tick are under a tenth of a block apart, so no cell is skipped.
                for (int i = 1; i <= 4; i++) {
                    x = i == 4 && step == left ? toX : fromX + (toX - fromX) * step / left * i / 4;
                    z = i == 4 && step == left ? toZ : fromZ + (toZ - fromZ) * step / left * i / 4;
                    var cell = new Cell((int) Math.floor(x), (int) Math.floor(z));
                    if (cell.equals(here)) continue;
                    here = cell;
                    y = top(here);
                    recent.addLast(here);
                    if (recent.size() > 64) recent.removeFirst();
                    if (since.size() < 256) since.add(here);
                    var loop = Waypoints.repeatedEdge(recent);
                    if (loop != null) {
                        failed.add(loop);
                        return false;
                    }
                }
                if (near()) return true;
            }
        }

        private void lookAhead(Step to) {
            if (ahead == null) {
                if (!observe(to.cell()).level(to.y())) return;
                var trail = new ArrayList<Cell>(recent);
                trail.addAll(Sweep.cells(x, z, to.cell().x() + 0.5 - x, to.cell().z() + 0.5 - z, 0));
                ahead = leg(to.cell(), trail);
            }
            if (!ahead.done()) ahead.advance(this::observe, budget);
        }

        /** What {@code NavigationTerrain} reports: a floor within one step, or a short drop when the goal is lower. */
        private Surface observe(Cell cell) {
            if (!cell.equals(here) && (failed.contains(cell) || deadEnds.contains(cell))) return Surface.UNKNOWN;
            sensed++;
            double floor = top(cell);
            for (double level : LEVELS) {
                if (Math.abs(floor - y - level) > 0.01 || level <= -2 && goalY >= y - 1) continue;
                if (!visible(cell, floor, level <= -2)) return Surface.UNKNOWN;
                return hazards.contains(cell) ? Surface.DANGER : new Surface(floor, true, level <= -2);
            }
            return Surface.UNKNOWN;
        }

        private boolean visible(Cell cell, double floor, boolean drop) {
            double toX = cell.x() + 0.5, toZ = cell.z() + 0.5, eye = y + 1.62;
            // Look for a lower landing past the near lip.
            if (drop) {
                toX += Math.signum(cell.x() - here.x()) * 0.48;
                toZ += Math.signum(cell.z() - here.z()) * 0.48;
            }
            int parts = (int) Math.ceil(Math.hypot(toX - x, toZ - z) * 20);
            for (int i = 1; i < parts; i++) {
                double t = (double) i / parts;
                var over = new Cell((int) Math.floor(x + (toX - x) * t), (int) Math.floor(z + (toZ - z) * t));
                if (!over.equals(cell) && top(over) > eye + (floor - eye) * t) return false;
            }
            return true;
        }
    }

    private static double square(double value) { return value * value; }

    private record Reached(Cell cell, double cost) {}

    /** Dijkstra over the whole map with the production step rules, stopping where the walk may stop. */
    private double optimum(Cell start) {
        double goalY = top(end);
        var best = new HashMap<Cell, Double>(Map.of(start, 0.0));
        var open = new PriorityQueue<Reached>(Comparator.comparingDouble(Reached::cost));
        open.add(new Reached(start, 0));
        while (!open.isEmpty()) {
            var node = open.remove();
            var from = node.cell();
            if (node.cost() > best.get(from)) continue;
            if (from.distance(end.x() + 0.5, end.z() + 0.5) <= radius && Math.abs(top(from) - goalY) <= NavigationRoute.verticalTolerance(radius))
                return node.cost();
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var to = new Cell(from.x() + dx, from.z() + dz);
                if (dx == 0 && dz == 0 || hazards.contains(to) || to.x() < Math.min(start.x(), end.x()) - 30 || to.x() > Math.max(start.x(), end.x()) + 30
                        || to.z() < Math.min(start.z(), end.z()) - 30 || to.z() > Math.max(start.z(), end.z()) + 30) continue;
                double rise = top(to) - top(from);
                if (dx != 0 && dz != 0) {
                    var a = new Cell(from.x() + dx, from.z());
                    var b = new Cell(from.x(), from.z() + dz);
                    if (rise != 0 || top(a) != top(from) || top(b) != top(from) || hazards.contains(a) || hazards.contains(b)) continue;
                } else if (!new Surface(top(to), true, rise <= -2).reachableFrom(new Surface(top(from), true), goalY)) continue;
                double cost = node.cost() + Math.hypot(dx, dz);
                if (cost < best.getOrDefault(to, Double.POSITIVE_INFINITY)) {
                    best.put(to, cost);
                    open.add(new Reached(to, cost));
                }
            }
        }
        return Double.POSITIVE_INFINITY;
    }
}
