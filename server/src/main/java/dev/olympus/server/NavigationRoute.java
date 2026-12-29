package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.Function;

/**
 * A short A* search over observed standing surfaces. Each tick has a hard expansion budget.
 * A partial path to a nearer visible cell is enough to gain a new vantage point.
 */
final class NavigationRoute {
    static final int EXPANSIONS_PER_TICK = 3;
    static final int LIMIT = 30;
    private static final int RANGE = 5;

    record Cell(int x, int z) {
        double distance(double goalX, double goalZ) {
            double dx = x + 0.5 - goalX, dz = z + 0.5 - goalZ;
            return Math.sqrt(dx * dx + dz * dz);
        }
        boolean diagonal(Cell other) { return x != other.x && z != other.z; }
        int blocks(Cell other) { return Math.abs(x - other.x) + Math.abs(z - other.z); }
    }

    /** Something that takes up a side of a free cell at the height of a body, as the leaf of an open door does. Where it stands in the world. */
    record Leaf(double minX, double minZ, double maxX, double maxZ) {
        /** Whether a body of this half width meets it between two places. */
        boolean blocks(double x, double z, double dx, double dz, double half) {
            return Sweep.touches(x, z, dx, dz, minX - half, minZ - half, maxX + half, maxZ + half);
        }
    }

    record Surface(double y, boolean jumpClear, boolean dropClear, Leaf leaf) {
        Surface(double y, boolean jumpClear, boolean dropClear) { this(y, jumpClear, dropClear, null); }
        Surface(double y, boolean jumpClear) { this(y, jumpClear, false); }
        static final Surface UNKNOWN = new Surface(Double.NaN, false);
        static final Surface DANGER = new Surface(Double.NEGATIVE_INFINITY, false);

        boolean usable() {
            return Double.isFinite(y);
        }

        boolean level(double height) { return usable() && Math.abs(y - height) <= 0.01; }

        boolean reachableFrom(Surface from, double goalY) {
            if (!usable() || !from.usable()) return false;
            double rise = y - from.y;
            if (rise < -1) return rise >= -3 && dropClear && goalY <= y + 0.5;
            return rise <= 1 && (rise <= 0.6 || from.jumpClear);
        }
    }

    record Step(Cell cell, double y) {}

    /** Share the same corner and sensing budgets across local searches and long walks. */
    static final class Neighbors {
        private static final int[][] OFFSETS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1},
                {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        private final Map<Cell, Surface> observed = new HashMap<>();
        private final Cell origin;
        private final int span;
        private final Cell[] cells = new Cell[8];
        private int count;
        private int samples;

        Neighbors(Cell origin, Surface floor, int span) {
            this.origin = origin;
            this.span = span;
            observed.put(origin, floor);
        }

        void budget(int expansions) { samples = expansions * 4; }
        Surface floor(Cell cell) { return observed.get(cell); }
        int count() { return count; }
        Cell cell(int index) { return cells[index]; }

        // Keep the old four new observations per expansion. If the first eight-way
        // neighborhood exceeds this tick's budget, finish sensing it on the next tick.
        boolean prepare(Step from, Function<Cell, Surface> sensor) {
            count = 0;
            var center = from.cell();
            for (var offset : OFFSETS) {
                var cell = new Cell(center.x + offset[0], center.z + offset[1]);
                if (cell.blocks(origin) > span) continue;
                boolean diagonal = center.diagonal(cell);
                if (diagonal && (!level(new Cell(center.x, cell.z), from.y)
                        || !level(new Cell(cell.x, center.z), from.y))) continue;
                Surface floor = sample(cell, sensor);
                if (floor == null) return false;
                if (!diagonal || floor.level(from.y)) cells[count++] = cell;
            }
            return true;
        }

        private Surface sample(Cell cell, Function<Cell, Surface> sensor) {
            Surface seen = observed.get(cell);
            if (seen != null || samples == 0) return seen;
            samples--;
            Surface floor = sensor.apply(cell);
            observed.put(cell, floor);
            return floor;
        }

        private boolean level(Cell cell, double y) {
            return observed.getOrDefault(cell, Surface.UNKNOWN).level(y);
        }
    }
    private record Node(Step step, double cost, double remaining, Node previous) {
        double estimate() { return cost + remaining; }
    }

    private final PriorityQueue<Node> open = new PriorityQueue<>(
            Comparator.comparingDouble(Node::estimate).thenComparingDouble(Node::remaining));
    private final Map<Cell, Node> cheapest = new HashMap<>();
    private final Neighbors neighbors;
    private final Node origin;
    private final Cell blockedFirst;
    private final double goalX;
    private final double goalY;
    private final double goalZ;
    private final double radius;
    private final boolean overland;
    private Node best;
    private int expanded;

    NavigationRoute(Cell start, Surface initial, double goalX, double goalY, double goalZ, double radius) {
        this(start, initial, goalX, goalY, goalZ, radius, null);
    }

    NavigationRoute(Cell start, Surface initial, double goalX, double goalY, double goalZ, double radius,
                    Cell blockedFirst) {
        this(start, initial, goalX, goalY, goalZ, radius, blockedFirst, false);
    }

    /** @param overland any height will do at the goal, see {@link Walk#overland} */
    NavigationRoute(Cell start, Surface initial, double goalX, double goalY, double goalZ, double radius,
                    Cell blockedFirst, boolean overland) {
        this.blockedFirst = blockedFirst;
        this.overland = overland;
        this.goalX = goalX;
        this.goalY = goalY;
        this.goalZ = goalZ;
        this.radius = radius;
        origin = new Node(new Step(start, initial.y), 0, remaining(start, initial.y), null);
        best = origin;
        open.add(origin);
        cheapest.put(start, origin);
        neighbors = new Neighbors(start, initial, RANGE);
    }

    static double verticalTolerance(double radius) {
        return Math.max(0.6, Math.min(1.25, radius));
    }

    private double remaining(Cell cell, double y) {
        double level = Math.max(0, cell.distance(goalX, goalZ) - radius);
        if (overland) return level;
        double height = Math.max(0, Math.abs(y - goalY) - verticalTolerance(radius));
        // Each block up takes a block of way as well. Without that the foot of a bank right under the goal looked nearer than the steps up to it.
        return y < goalY ? Math.max(level, height) + height : level + height;
    }

    /** Returns true when the caller should consume path(). Empty path means no visible progress. */
    boolean advance(Function<Cell, Surface> sensor) {
        return advance(sensor, EXPANSIONS_PER_TICK);
    }

    boolean advance(Function<Cell, Surface> sensor, int expansions) {
        int steps = Math.clamp(expansions, 1, EXPANSIONS_PER_TICK);
        neighbors.budget(steps);
        for (int budget = steps; !open.isEmpty(); budget--) {
            Node node = open.peek();
            boolean current = cheapest.get(node.step.cell) == node;
            // The cheapest queued path can already be complete after the last expansion.
            // Recognizing that costs no observations and saves waiting for another tick.
            if (current && (node.remaining == 0 || origin.remaining - node.remaining >= 2.0)) {
                best = node;
                return true;
            }
            if (expanded == LIMIT) return true;
            if (budget == 0) return false;
            open.remove();
            if (!current) continue;
            expanded++;
            if (node.remaining < best.remaining) best = node;
            // With a tight arrival radius only one cell centre can qualify. Try the named
            // tread first so even a one-expansion tick can start a jump or descent.
            if (expanded == 1 && directStep(sensor)) continue;
            if (!neighbors.prepare(node.step, sensor)) {
                open.add(node);
                return expanded >= LIMIT;
            }
            for (int i = 0; i < neighbors.count(); i++) visit(node, neighbors.cell(i));
        }
        return true;
    }

    private boolean directStep(Function<Cell, Surface> sensor) {
        if (radius >= 1) return false;
        var target = new Cell((int) Math.floor(goalX), (int) Math.floor(goalZ));
        if (origin.step.cell.blocks(target) != 1) return false;
        double offset = target.distance(goalX, goalZ);
        if (offset > radius || offset + radius >= 1) return false;
        var landing = neighbors.sample(target, sensor);
        return remaining(target, landing.y) == 0 && visit(origin, target);
    }

    private boolean visit(Node from, Cell cell) {
        // A missed jump rules out this takeoff. The same landing may be reachable from the side.
        if (from == origin && cell.equals(blockedFirst)) return false;
        Surface next = neighbors.floor(cell);
        if (!next.reachableFrom(neighbors.floor(from.step.cell), goalY)) return false;
        double rise = next.y - from.step.y;
        double cost = from.cost + (from.step.cell.diagonal(cell) ? Math.sqrt(2) : 1) + Math.abs(rise);
        // At otherwise comparable cost choose a sustained heading, especially
        // when the next partial search starts at the end of this short leg.
        if (from.previous != null && !straight(from.previous.step.cell, from.step.cell, cell)) cost += 0.12;
        Node previous = cheapest.get(cell);
        if (previous != null && cost >= previous.cost) return false;
        Node node = new Node(new Step(cell, next.y), cost, remaining(cell, next.y), from);
        cheapest.put(cell, node);
        open.add(node);
        return true;
    }

    /** The way the search is following at the moment, as long as it leads nearer. */
    Deque<Step> lead() {
        Deque<Step> path = new ArrayDeque<>();
        Node node = open.peek();
        if (node == null || node.remaining > origin.remaining - 0.5) return path;
        for (; node != origin; node = node.previous) path.addFirst(node.step);
        return path;
    }

    /** The end of the way lies at the goal and not only nearer to it. */
    boolean reached() { return best.remaining == 0; }

    /** What was seen of a cell on the way. */
    Surface floor(Cell cell) { return neighbors.floor(cell); }

    private static boolean straight(Cell before, Cell here, Cell next) {
        return here.x - before.x == next.x - here.x && here.z - before.z == next.z - here.z;
    }

    Deque<Step> path() {
        Deque<Step> path = new ArrayDeque<>();
        for (Node node = best; node != origin; node = node.previous) path.addFirst(node.step);
        return path;
    }
}
