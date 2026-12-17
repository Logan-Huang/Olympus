package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Function;

/** Plan one visible leg of a long walk. A lateral move can reveal a route past a cliff or wall. */
final class Waypoints {
    static final int SPAN = 7;
    static final int LIMIT = 36;
    static final int PER_TICK = 2;
    private record Node(Step step, Node parent, int depth, double remaining, double penalty) {
        double estimate() { return remaining + depth * 0.18 + penalty; }
    }

    private final double x, y, z, radius;
    private final Set<Cell> recent;
    private final Set<Cell> reached = new HashSet<>();
    private final Map<Cell, Surface> observed = new HashMap<>();
    private final PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::estimate)
            .thenComparingInt(n -> n.step.cell().x()).thenComparingInt(n -> n.step.cell().z()));
    private final Node start;
    private Node best;
    private double bestScore = Double.NEGATIVE_INFINITY;
    private int expanded;

    Waypoints(Cell origin, Surface floor, double x, double y, double z, double radius, Collection<Cell> recent) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.radius = radius;
        this.recent = Set.copyOf(recent);
        start = new Node(new Step(origin, floor.y()), null, 0, remaining(origin, floor.y()), 0);
        if (floor.usable()) {
            observed.put(origin, floor);
            reached.add(origin);
            open.add(start);
        }
    }

    private double remaining(Cell cell, double height) {
        return Math.max(0, cell.distance(x, z) - radius)
                + Math.max(0, Math.abs(height - y) - NavigationRoute.verticalTolerance(radius));
    }

    boolean advance(Function<Cell, Surface> sensor, int budget) {
        int steps = Math.clamp(budget, 1, PER_TICK);
        for (int i = 0; i < steps && expanded < LIMIT && !open.isEmpty(); i++) {
            Node node = open.remove();
            expanded++;
            Cell cell = node.step.cell();
            if (node.remaining == 0) {
                best = node;
                return true;
            }
            if (node != start) {
                double progress = start.remaining - node.remaining;
                double distance = cell.distance(start.step.cell().x() + 0.5, start.step.cell().z() + 0.5);
                // Prefer new viewpoints even if moving along the edge briefly increases distance.
                double score = 1.4 * progress + distance - node.penalty;
                if (score > bestScore) {
                    best = node;
                    bestScore = score;
                }
                if (node.depth == SPAN && progress >= 3) return true;
            }
            if (node.depth == SPAN) continue;
            visit(node, new Cell(cell.x() + 1, cell.z()), sensor);
            visit(node, new Cell(cell.x() - 1, cell.z()), sensor);
            visit(node, new Cell(cell.x(), cell.z() + 1), sensor);
            visit(node, new Cell(cell.x(), cell.z() - 1), sensor);
        }
        return open.isEmpty() || expanded == LIMIT;
    }

    private void visit(Node from, Cell cell, Function<Cell, Surface> sensor) {
        if (reached.contains(cell)) return;
        var floor = observed.computeIfAbsent(cell, sensor);
        if (!floor.reachableFrom(observed.get(from.step.cell()), y)) return;
        double rise = floor.y() - from.step.y();
        reached.add(cell);
        double penalty = from.penalty + Math.abs(rise) * 0.35 + (recent.contains(cell) ? 4 : 0);
        if (from.parent != null) {
            Cell before = from.parent.step.cell();
            if (before.x() != cell.x() && before.z() != cell.z()) penalty += 0.4;
        }
        open.add(new Node(new Step(cell, floor.y()), from, from.depth + 1, remaining(cell, floor.y()), penalty));
    }

    Deque<Step> path() {
        var path = new ArrayDeque<Step>();
        for (Node node = best; node != null && node != start; node = node.parent) path.addFirst(node.step);
        return path;
    }

    /** Skip intermediate targets only on straight, level runs. Keep every turn and elevation change. */
    static Step next(Deque<Step> path, Step from) {
        var next = path.removeFirst();
        if (next.y() != from.y()) return next;
        int dx = next.cell().x() - from.cell().x();
        int dz = next.cell().z() - from.cell().z();
        if (Math.abs(dx) + Math.abs(dz) != 1) return next;
        while (!path.isEmpty()) {
            var after = path.getFirst();
            if (after.y() != next.y() || after.cell().x() != next.cell().x() + dx
                    || after.cell().z() != next.cell().z() + dz) break;
            next = path.removeFirst();
        }
        return next;
    }
}
