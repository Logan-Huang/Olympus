package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Steps in front of a building whose floor nobody can walk up to: a door over a ditch, or one that lies too high above
 * the ground of a hollow. Finds the fewest blocks that join the ground the crew stands on to the floor inside.
 * Pure: the world is read through {@link Ground}.
 */
final class SiteSteps {
    /** More than three blocks are a job for a pillar. */
    static final int MOST = 3;
    private static final int LOOKS = 600;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private SiteSteps() {}

    /** Everywhere a body can walk to from here, or only the places it can also walk back from. */
    static Set<Cell> area(Ground ground, Cell from, double standing, boolean back, int limit) { return area(ground, from, standing, back, limit, null); }

    /** On a small ledge up on the house from which no step leads to the ground or the floor. A look at one place more than {@code most}. */
    static boolean ledge(Ground ground, Cell from, double standing, int floor, int most) {
        var area = area(ground, from, standing, false, most + 1);
        return area.size() <= most && area.stream().noneMatch(at -> at.y() <= floor);
    }

    /** @param until who only wants to know whether it can get there needs no place beyond, or null */
    private static Set<Cell> area(Ground ground, Cell from, double standing, boolean back, int limit, Cell until) {
        var found = new LinkedHashSet<Cell>();
        double start = ground.stand(from);
        if (Double.isNaN(start)) start = standing;
        if (Double.isNaN(start)) return found;
        record Place(Cell feet, double y) {}
        var queue = new ArrayDeque<Place>();
        found.add(from);
        queue.add(new Place(from, start));
        while (!queue.isEmpty() && found.size() < limit) {
            var at = queue.poll();
            for (var side : SIDES) for (int dy = 1; dy >= -3; dy--) {
                var next = at.feet.offset(side[0], dy, side[1]);
                double y = ground.stand(next);
                if (Double.isNaN(y) || !SchematicRoute.canStep(ground, at.feet, at.y, next, y)) continue;
                if (back && !SchematicRoute.canStep(ground, next, y, at.feet, at.y)) break;
                if (found.add(next)) {
                    if (next.equals(until)) return found;
                    queue.add(new Place(next, y));
                }
                break;
            }
        }
        return found;
    }

    /**
     * The ground as it will be with the building finished.
     *
     * @param plan true for a cell that gets a block, false for one that stays or becomes empty, null for ground as it is
     */
    static Ground built(Ground ground, Function<Cell, Boolean> plan) {
        return new Ground() {
            @Override public boolean known(Cell cell) { return plan.apply(cell) != null || ground.known(cell); }
            @Override public boolean clear(Cell cell) {
                var full = plan.apply(cell);
                return full == null ? ground.clear(cell) : !full;
            }
            @Override public boolean planted(Cell soil) {
                return plan.apply(soil) == null && plan.apply(soil.offset(0, 1, 0)) == null && ground.planted(soil);
            }
            @Override public double stand(Cell feet) {
                var below = feet.offset(0, -1, 0);
                if (plan.apply(feet) == null && plan.apply(below) == null) {
                    double y = ground.stand(feet);
                    if (Double.isNaN(y) || plan.apply(feet.offset(0, 1, 0)) == null) return y;
                }
                if (!clear(feet) || !clear(feet.offset(0, 1, 0))) return Double.NaN;
                var full = plan.apply(below);
                return full != null ? full ? feet.y() : Double.NaN : known(below) && !ground.clear(below) ? feet.y() : Double.NaN;
            }
        };
    }

    /**
     * Whether people still get from one side of a doorway to the other with the door shut, by another way in.
     *
     * @param door  the lower cell of the door
     * @param front the cell in front of it, and {@code back} the one behind it. The ground there may lie a step lower than the doorstep
     * @param near  the cells worth a look: the building and a strip round it, and not the fields
     * @param limit places looked at, at most
     */
    static boolean around(Ground ground, Cell door, Cell front, Cell back, Predicate<Cell> near, int limit) {
        var shut = new Ground() {
            private boolean leaf(Cell cell) { return cell.equals(door) || cell.equals(door.offset(0, 1, 0)); }
            @Override public boolean known(Cell cell) { return ground.known(cell); }
            @Override public boolean clear(Cell cell) { return !leaf(cell) && ground.clear(cell); }
            @Override public boolean planted(Cell soil) { return ground.planted(soil); }
            @Override public double stand(Cell feet) {
                return leaf(feet) || leaf(feet.offset(0, 1, 0)) || !near.test(feet) ? Double.NaN : ground.stand(feet);
            }
        };
        var inside = foot(shut, back);
        return area(shut, foot(shut, front), Double.NaN, true, limit, inside).contains(inside);
    }

    /** Where somebody stands who goes through a doorway: on its level, or a step below it as in front of most houses. */
    private static Cell foot(Ground ground, Cell beside) {
        var lower = beside.offset(0, -1, 0);
        return Double.isNaN(ground.stand(beside)) && !Double.isNaN(ground.stand(lower)) ? lower : beside;
    }

    /**
     * The cells to fill, from the building outwards, or an empty list.
     *
     * @param inside  the floor to get to
     * @param outside the ground the crew can walk on
     * @param free    cells that may take a block of ours
     */
    static List<Cell> find(Ground ground, Collection<Cell> inside, Set<Cell> outside, Predicate<Cell> free) {
        record Node(Cell feet, double y, Node before, int blocks) {
            boolean holds(Cell cell) {
                for (var n = this; n != null && n.blocks > 0; n = n.before) {
                    if (n.feet.offset(0, -1, 0).equals(cell) || n.feet.equals(cell) || n.feet.offset(0, 1, 0).equals(cell)) return true;
                }
                return false;
            }
        }
        var queue = new ArrayDeque<Node>();
        for (var at : inside) {
            double y = ground.stand(at);
            if (!Double.isNaN(y)) queue.add(new Node(at, y, null, 0));
        }
        var seen = new HashSet<>(inside);
        int looks = 0;
        while (!queue.isEmpty() && looks++ < LOOKS) {
            var node = queue.poll();
            if (node.blocks > 0) for (var side : SIDES) for (int dy = 1; dy >= -1; dy--) {
                var next = node.feet.offset(side[0], dy, side[1]);
                if (!outside.contains(next) || node.holds(next) || node.holds(next.offset(0, 1, 0))) continue;
                double y = ground.stand(next);
                if (!SchematicRoute.canStep(ground, next, y, node.feet, node.y)
                        || !SchematicRoute.canStep(ground, node.feet, node.y, next, y)) continue;
                var steps = new ArrayList<Cell>();
                for (var n = node; n.blocks > 0; n = n.before) steps.addFirst(n.feet.offset(0, -1, 0));
                return steps;
            }
            if (node.blocks == MOST) continue;
            // Low first. A block level with the ground is no obstacle to anybody.
            for (var side : SIDES) for (int dy = -1; dy <= 0; dy++) {
                var feet = node.feet.offset(side[0], dy, side[1]);
                var block = feet.offset(0, -1, 0);
                if (seen.contains(feet) || node.holds(block) || !free.test(block) || !ground.clear(block)
                        || !ground.clear(feet) || !ground.clear(feet.offset(0, 1, 0)) || !Double.isNaN(ground.stand(feet))) continue;
                if (!SchematicRoute.canStep(ground, feet, feet.y(), node.feet, node.y)
                        || !SchematicRoute.canStep(ground, node.feet, node.y, feet, feet.y())) continue;
                seen.add(feet);
                queue.add(new Node(feet, feet.y(), node, node.blocks + 1));
            }
        }
        return List.of();
    }
}
