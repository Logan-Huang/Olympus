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
            return Math.hypot(x + 0.5 - goalX, z + 0.5 - goalZ);
        }
    }

    record Surface(double y, boolean jumpClear, boolean dropClear) {
        Surface(double y, boolean jumpClear) { this(y, jumpClear, false); }
        static final Surface UNKNOWN = new Surface(Double.NaN, false);
        static final Surface DANGER = new Surface(Double.NEGATIVE_INFINITY, false);

        boolean usable() {
            return Double.isFinite(y);
        }

        boolean reachableFrom(Surface from, double goalY) {
            if (!usable() || !from.usable()) return false;
            double rise = y - from.y;
            if (rise < -1) return rise >= -3 && dropClear && goalY <= y + 0.5;
            return rise <= 1 && (rise <= 0.6 || from.jumpClear);
        }
    }

    record Step(Cell cell, double y) {}
    private record Node(Step step, double cost, double remaining, Node previous) {
        double estimate() { return cost + remaining; }
    }

    private final PriorityQueue<Node> open = new PriorityQueue<>(
            Comparator.comparingDouble(Node::estimate).thenComparingDouble(Node::remaining));
    private final Map<Cell, Node> cheapest = new HashMap<>();
    private final Map<Cell, Surface> observed = new HashMap<>();
    private final Node origin;
    private final double goalX;
    private final double goalY;
    private final double goalZ;
    private final double radius;
    private Node best;
    private int expanded;

    NavigationRoute(Cell start, Surface initial, double goalX, double goalY, double goalZ, double radius) {
        this.goalX = goalX;
        this.goalY = goalY;
        this.goalZ = goalZ;
        this.radius = radius;
        origin = new Node(new Step(start, initial.y), 0, remaining(start, initial.y), null);
        best = origin;
        open.add(origin);
        cheapest.put(start, origin);
        observed.put(start, initial);
    }

    static double verticalTolerance(double radius) {
        return Math.max(0.6, Math.min(1.25, radius));
    }

    private double remaining(Cell cell, double y) {
        return Math.max(0, cell.distance(goalX, goalZ) - radius)
                + Math.max(0, Math.abs(y - goalY) - verticalTolerance(radius));
    }

    /** Returns true when the caller should consume path(). Empty path means no visible progress. */
    boolean advance(Function<Cell, Surface> sensor) {
        return advance(sensor, EXPANSIONS_PER_TICK);
    }

    boolean advance(Function<Cell, Surface> sensor, int expansions) {
        for (int budget = expansions; budget > 0 && !open.isEmpty() && expanded < LIMIT; budget--) {
            Node node = open.remove();
            Cell cell = node.step.cell;
            if (cheapest.get(cell) != node) continue;
            expanded++;
            if (node.remaining < best.remaining) best = node;
            if (node.remaining == 0 || origin.remaining - node.remaining >= 2.0) return true;
            visit(node, new Cell(cell.x + 1, cell.z), sensor);
            visit(node, new Cell(cell.x - 1, cell.z), sensor);
            visit(node, new Cell(cell.x, cell.z + 1), sensor);
            visit(node, new Cell(cell.x, cell.z - 1), sensor);
        }
        return open.isEmpty() || expanded == LIMIT;
    }

    private void visit(Node from, Cell cell, Function<Cell, Surface> sensor) {
        Cell start = origin.step.cell;
        if (Math.max(Math.abs(cell.x - start.x), Math.abs(cell.z - start.z)) > RANGE) return;
        Surface next = observed.computeIfAbsent(cell, sensor);
        if (!next.reachableFrom(observed.get(from.step.cell), goalY)) return;
        double rise = next.y - from.step.y;
        double cost = from.cost + 1 + Math.abs(rise);
        Node previous = cheapest.get(cell);
        if (previous != null && cost >= previous.cost) return;
        Node node = new Node(new Step(cell, next.y), cost, remaining(cell, next.y), from);
        cheapest.put(cell, node);
        open.add(node);
    }

    Deque<Step> path() {
        Deque<Step> path = new ArrayDeque<>();
        for (Node node = best; node != origin; node = node.previous) path.addFirst(node.step);
        return path;
    }
}
