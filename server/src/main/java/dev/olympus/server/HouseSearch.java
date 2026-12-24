package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import dev.olympus.server.SchematicRoute.Step;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Finds a way through a house from what the crew has seen of it. Where the way is not known yet it leads to the most
 * promising place to look from, so a resident explores a strange house room by room instead of reading its walls.
 * Pure: the world is read through {@link Ground}. Every step can be taken back, no way leads down a drop.
 */
final class HouseSearch {
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** Highest step up or down that a player takes without falling. */
    static final double STEP = 1.01;
    /** Cells between two looks from the open. */
    private static final int APART = 4;

    private HouseSearch() {}

    /** @param arrived whether the last step is a place the caller asked for, and not just a better view */
    record Way(List<Step> steps, boolean arrived) {}

    private record Node(Cell feet, double y, double cost) {}

    /** All standing places that can be reached, each with the step before it. Stops after {@code limit} places. */
    static final class Reach {
        final Map<Cell, Double> height = new HashMap<>();
        final Map<Cell, Double> cost = new HashMap<>();
        private final Map<Cell, Cell> came = new HashMap<>();

        List<Step> to(Cell goal) {
            var steps = new ArrayList<Step>();
            for (var at = goal; at != null; at = came.get(at)) steps.add(new Step(at, height.get(at), null));
            Collections.reverse(steps);
            return steps;
        }
    }

    static Reach flood(Ground ground, Cell from, double standing, Cell min, Cell max, int limit) {
        return flood(ground, from, standing, min, max, limit, cell -> false);
    }

    private static Reach flood(Ground ground, Cell from, double standing, Cell min, Cell max, int limit, Predicate<Cell> goal) {
        var reach = new Reach();
        double start = ground.stand(from);
        if (Double.isNaN(start)) start = standing;
        if (Double.isNaN(start)) return reach;
        var open = new PriorityQueue<Node>(java.util.Comparator.comparingDouble(Node::cost));
        open.add(new Node(from, start, 0));
        reach.height.put(from, start);
        reach.cost.put(from, 0.0);
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < limit) {
            var node = open.poll();
            if (node.cost > reach.cost.get(node.feet)) continue;
            if (goal.test(node.feet)) return reach;
            for (var side : SIDES) for (int dy = 1; dy >= -1; dy--) {
                var next = node.feet.offset(side[0], dy, side[1]);
                if (next.x() < min.x() || next.y() < min.y() || next.z() < min.z()
                        || next.x() > max.x() || next.y() > max.y() || next.z() > max.z()) continue;
                double y = ground.stand(next);
                if (Double.isNaN(y) || Math.abs(y - node.y) > STEP || !SchematicRoute.canStep(ground, node.feet, node.y, next, y)) continue;
                double cost = node.cost + 1 + Math.abs(y - node.y) * 0.5;
                if (cost < reach.cost.getOrDefault(next, Double.MAX_VALUE)) {
                    reach.cost.put(next, cost);
                    reach.height.put(next, y);
                    reach.came.put(next, node.feet);
                    open.add(new Node(next, y, cost));
                }
                break;
            }
        }
        return reach;
    }

    /**
     * The nearest place that satisfies {@code goal}. Without one, the way to the best place to look on from: a door
     * nobody has tried first, then whatever is closest to the target and has something unseen beside it.
     * @param seen places already looked from
     */
    static Way toward(Ground ground, Cell from, double standing, Cell target, Predicate<Cell> goal, Predicate<Cell> door,
                      Set<Cell> seen, Cell min, Cell max, int limit) {
        var found = new Cell[1];
        var reach = flood(ground, from, standing, min, max, limit, cell -> {
            if (!goal.test(cell)) return false;
            found[0] = cell;
            return true;
        });
        if (found[0] != null) return new Way(reach.to(found[0]), true);
        Cell best = null;
        double rank = Double.MAX_VALUE;
        for (var entry : reach.cost.entrySet()) {
            var cell = entry.getKey();
            if (seen.contains(cell)) continue;
            boolean gate = door.test(cell);
            if (!gate && !open(ground, cell, min, max)) continue;
            double score = entry.getValue() * 0.5 + Math.abs(cell.x() - target.x()) + Math.abs(cell.z() - target.z())
                    + 2 * Math.abs(cell.y() - target.y()) - (gate ? 40 : 0);
            if (score < rank || score == rank && order(cell, best) < 0) { rank = score; best = cell; }
        }
        return best == null ? null : new Way(reach.to(best), false);
    }

    /** Where a resident has looked from in one walk. */
    static final class Views {
        /** Places that need no look any more, and those of them where somebody really stood. */
        final Set<Cell> seen = new HashSet<>();
        private final Set<Cell> stood = new HashSet<>();

        /** From the open one place shows a whole side of the house. The next look is from farther along, not from the next cell. */
        void looked(Cell at, Predicate<Cell> outside) {
            stood.add(at);
            seen.add(at);
            if (!outside.test(at)) return;
            for (int x = -APART; x <= APART; x++) for (int z = -APART; z <= APART; z++) for (int y = -1; y <= 1; y++) {
                var near = at.offset(x, y, z);
                if (outside.test(near)) seen.add(near);
            }
        }

        /** Places passed over so far may be the only ones left, for example behind a fence. False when there are none. */
        boolean again() { return seen.retainAll(stood); }
    }

    /** Whether something beside this place has not been seen yet: the cell, the one over it, or the ground under a free
     * cell, which shows only from close by. What lies beyond the search never will be, so its rim is no reason to walk
     * round the house. */
    private static boolean open(Ground ground, Cell feet, Cell min, Cell max) {
        for (var side : SIDES) {
            var beside = feet.offset(side[0], 0, side[1]);
            if (beside.x() < min.x() || beside.x() > max.x() || beside.z() < min.z() || beside.z() > max.z()) continue;
            if (!ground.known(beside) || beside.y() < max.y() && !ground.known(beside.offset(0, 1, 0))
                    || beside.y() > min.y() && ground.clear(beside) && !ground.known(beside.offset(0, -1, 0))) return true;
        }
        return false;
    }

    private static int order(Cell a, Cell b) {
        if (b == null) return -1;
        return a.x() != b.x() ? Integer.compare(a.x(), b.x()) : a.z() != b.z() ? Integer.compare(a.z(), b.z()) : Integer.compare(a.y(), b.y());
    }
}
