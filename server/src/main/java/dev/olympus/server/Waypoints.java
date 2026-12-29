package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Function;

/** Plan one visible leg of a long walk. A lateral move can reveal a route past a cliff or wall. */
final class Waypoints {
    static final int SPAN = 7;
    static final int LIMIT = 36;
    // A walker that keeps returning to the same patch looks further before choosing again.
    static final int WIDE_SPAN = 12;
    static final int WIDE_LIMIT = 120;
    // Ending a leg inside a patch that already failed to lead anywhere costs this many blocks of score.
    static final double TRAP = 25;
    // Honors the server profile: eco 1, balanced 3, maximum 5 expansions per search tick.
    static final int PER_TICK = 5;
    /** For a walker that stands and waits for the answer. */
    static final int STANDING = 12;

    /** A direction to look for a way around a drop, never evidence of a landing.
     * A homeward walk that passed a distant ridge may skirt a second obstacle
     * only after gaining at least 38 blocks. A short approach cannot repeat. */
    record Bearing(int forward, int side, int rise) {}

    static Bearing hillside(double distance, double previous, boolean longHaul) {
        return hillside(distance, previous, longHaul, false);
    }

    static Bearing hillside(double distance, double previous, boolean longHaul, boolean loaded) {
        // A loaded miner can emerge on a rim near the far end of the haul range.
        // Try one contour there without aiming down into the cut just climbed.
        if (loaded && longHaul && previous == 0 && distance >= 112 && distance <= LoadedReturn.Evidence.HAUL_RADIUS)
            return new Bearing(12, -34, 0);
        if (!Double.isFinite(distance) || distance < 16 || distance >= (longHaul ? 112 : 64)) return null;
        if (previous > 0) {
            // Keep the hard-won ground on the second crossing. Walk a little
            // beyond the usual near-bank search before turning back toward home.
            return longHaul && previous >= 64 && distance < 26 ? new Bearing(4, 42, 0) : null;
        }
        if (distance >= 64) return new Bearing(12, -34, -6);
        if (distance < 26) return new Bearing(-6, 38, 0);
        return new Bearing(12, 29, -6);
    }
    private record Node(Step step, Node parent, int depth, double remaining, double penalty) {
        double estimate() { return remaining + depth * 0.18 + penalty; }
    }

    private final double x, y, z, radius;
    private final boolean canopy;
    private final boolean bearing;
    private boolean preferAscent;
    private final Set<Cell> recent;
    private final List<Pocket> pockets;
    private final Pocket leave;
    private final int span, limit;
    private final Set<Cell> reached = new HashSet<>();
    private final NavigationRoute.Neighbors neighbors;
    private final PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::estimate)
            .thenComparingInt(n -> n.step.cell().x()).thenComparingInt(n -> n.step.cell().z()));
    private final Node start;
    private Cell alongEdge;
    private Node best;
    private double bestScore = Double.NEGATIVE_INFINITY;
    private int expanded;
    private boolean done;
    private boolean overland;

    /** Any height will do at the goal, whose y is that of the origin, see {@link Walk#overland}. */
    Waypoints overland() {
        overland = true;
        return this;
    }

    Waypoints(Cell origin, Surface floor, double x, double y, double z, double radius, Collection<Cell> recent) {
        this(origin, floor, x, y, z, radius, recent, false);
    }

    Waypoints(Cell origin, Surface floor, double x, double y, double z, double radius,
              Collection<Cell> recent, boolean canopy) {
        this(origin, floor, x, y, z, radius, recent, canopy, List.of(), null);
    }

    /**
     * The rectangle around cells walked without progress, with their centre. Cells inside it that were
     * never stood on still count: the unvisited floor of a pocket leads nowhere either.
     */
    record Pocket(int minX, int minZ, int maxX, int maxZ, double x, double z, boolean empty) {
        static final Pocket NONE = new Pocket(0, 0, -1, -1, 0, 0, true);

        static Pocket of(Collection<Cell> cells) {
            if (cells.isEmpty()) return NONE;
            int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            double x = 0, z = 0;
            for (var cell : cells) {
                minX = Math.min(minX, cell.x());
                minZ = Math.min(minZ, cell.z());
                maxX = Math.max(maxX, cell.x());
                maxZ = Math.max(maxZ, cell.z());
                x += cell.x() + 0.5;
                z += cell.z() + 0.5;
            }
            return new Pocket(minX, minZ, maxX, maxZ, x / cells.size(), z / cells.size(), false);
        }

        boolean contains(Cell cell) {
            return !empty && cell.x() >= minX && cell.x() <= maxX && cell.z() >= minZ && cell.z() <= maxZ;
        }
    }

    /** A leg can pass through a pocket but should not end there. Given a pocket to {@code leave}, the
     * search looks twelve blocks out with a larger expansion limit, still a few per tick, and leans
     * away from that pocket's centre. */
    Waypoints(Cell origin, Surface floor, double x, double y, double z, double radius,
              Collection<Cell> recent, boolean canopy, List<Pocket> pockets, Pocket leave) {
        this(origin, floor, x, y, z, radius, recent, canopy, pockets, leave, false);
    }

    Waypoints(Cell origin, Surface floor, double x, double y, double z, double radius,
              Collection<Cell> recent, boolean canopy, List<Pocket> pockets, Pocket leave, boolean bearing) {
        this.bearing = bearing;
        this.pockets = List.copyOf(pockets);
        this.leave = leave;
        this.span = leave != null ? WIDE_SPAN : SPAN;
        this.limit = leave != null ? WIDE_LIMIT : LIMIT;
        this.canopy = canopy;
        this.x = x;
        this.y = y;
        this.z = z;
        this.radius = radius;
        this.recent = Set.copyOf(recent);
        start = new Node(new Step(origin, floor.y()), null, 0, remaining(origin, floor.y()), 0);
        neighbors = new NavigationRoute.Neighbors(origin, floor, span);
        if (floor.usable()) {
            reached.add(origin);
            open.add(start);
        }
    }

    /** A loaded return to a known, higher floor may see just one tread of the way up. */
    Waypoints preferAscent() {
        preferAscent = !bearing && !canopy && leave == null && y - start.step.y() > NavigationRoute.verticalTolerance(radius);
        return this;
    }

    private double remaining(Cell cell, double height) {
        // A compass direction has no destination altitude. Score horizontal
        // progress only. Visit still checks every rise, drop and landing.
        if (bearing && !canopy) return Math.max(0, cell.distance(x, z) - radius);
        // The trunk of a reported tree can be directly underneath its crown. A visible
        // lower landing on the outside is a better approach than circling above the trunk.
        double elevation = overland ? 0 : Math.max(0, Math.abs(height - y) - NavigationRoute.verticalTolerance(radius));
        return Math.max(0, cell.distance(x, z) - radius)
                + (canopy ? 3.5 : 1) * elevation;
    }

    // With two recent treads along a wall and an open step ahead,
    // turning back one lane over mostly shows the same wall again. Give
    // continuing the detour a chance to reveal the corner. A dead end,
    // a change of level or a planned retreat should never get this bias.
    private boolean continuingAlongEdge(Node node) {
        if (canopy || leave != null || recent.size() < 2 || node.parent != start) return false;
        var from = start.step.cell();
        var next = node.step.cell();
        if (recent.contains(next) || from.diagonal(next) || !neighbors.floor(next).level(start.step.y())) return false;
        int dx = next.x() - from.x(), dz = next.z() - from.z();
        if (!recent.contains(new Cell(from.x() - dx, from.z() - dz))
                || !recent.contains(new Cell(from.x() - 2 * dx, from.z() - 2 * dz))) return false;
        double gx = x - from.x() - 0.5, gz = z - from.z() - 0.5;
        if (Math.abs(gx * dx + gz * dz) >= Math.abs(gx * dz - gz * dx)) return false;
        var toward = new Cell(from.x() + (dx == 0 ? (int) Math.signum(gx) : 0),
                from.z() + (dz == 0 ? (int) Math.signum(gz) : 0));
        var front = neighbors.floor(toward);
        return front != null && !front.reachableFrom(neighbors.floor(from), y);
    }

    private boolean trapped(Cell cell) {
        for (var pocket : pockets) if (pocket.contains(cell)) return true;
        return false;
    }

    /** A finished search keeps its answer. Further calls spend nothing. */
    boolean done() { return done; }

    /** The answer so far leaves the origin. */
    boolean hasPath() { return best != null && best != start; }

    boolean advance(Function<Cell, Surface> sensor, int budget) {
        if (done) return true;
        done = search(sensor, budget);
        return done;
    }

    private boolean search(Function<Cell, Surface> sensor, int budget) {
        int steps = Math.clamp(budget, 1, STANDING);
        neighbors.budget(steps);
        for (int i = 0; i < steps && expanded < limit && !open.isEmpty(); i++) {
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
                // From a steep bank only the very next tread may be visible.
                // Seven sideways steps along it must not beat one step forward.
                double score = (bearing && !canopy && leave == null && progress > 0 ? 1.4 + span : 1.4)
                        * progress + distance - node.penalty;
                if (preferAscent && node.step.y() > start.step.y() && node.step.y() <= y
                        && cell.distance(x, z) < start.step.cell().distance(x, z) && !recent.contains(cell))
                    score += span;
                if (alongEdge != null && progress < 3) {
                    var from = start.step.cell();
                    int along = (cell.x() - from.x()) * (alongEdge.x() - from.x())
                            + (cell.z() - from.z()) * (alongEdge.z() - from.z());
                    if (along <= 0) score -= 1.4 * span;
                }
                // On a crown, stepping back into the same shallow pocket can look like
                // progress forever. Keep the way through it open but seek a fresh endpoint.
                if (canopy && recent.contains(cell)) score -= 18;
                if (trapped(cell)) score -= TRAP;
                // Leaving a pocket first means getting clear of it, even while that costs distance to the goal.
                if (leave != null) score += 1.5 * (cell.distance(leave.x(), leave.z())
                        - start.step.cell().distance(leave.x(), leave.z()));
                if (score > bestScore) {
                    best = node;
                    bestScore = score;
                }
                if ((node.depth == span || cell.blocks(start.step.cell()) == span) && progress >= 3
                        && !trapped(cell)) return true;
            }
            if (node.depth == span) continue;
            if (!neighbors.prepare(node.step, sensor)) {
                open.add(node);
                // Even an incomplete neighborhood spends a planning slot.
                return expanded >= limit;
            }
            for (int n = 0; n < neighbors.count(); n++) visit(node, neighbors.cell(n));
        }
        return open.isEmpty() || expanded == limit;
    }

    private void visit(Node from, Cell cell) {
        if (reached.contains(cell)) return;
        var floor = neighbors.floor(cell);
        // A report can be one block above the surrounding ground. Accept a landing
        // inside its normal arrival band. The observed fall limit and headroom still apply.
        // A compass leg may descend a witnessed bank. The fall still requires
        // an unobstructed column and the player's safe fall distance.
        double approach = bearing || canopy && Math.abs(floor.y() - y) <= NavigationRoute.verticalTolerance(radius)
                ? floor.y() : y;
        if (!floor.reachableFrom(neighbors.floor(from.step.cell()), approach)) return;
        double rise = floor.y() - from.step.y();
        reached.add(cell);
        // Walking back out of a pocket crosses cells already visited. Its ends are scored instead.
        double penalty = from.penalty + Math.abs(rise) * 0.35
                + (recent.contains(cell) && !(leave != null && trapped(cell)) ? 4 : 0);
        var here = from.step.cell();
        if (here.diagonal(cell)) penalty += (Math.sqrt(2) - 1) * 0.18;
        if (from.parent != null) {
            Cell before = from.parent.step.cell();
            if (here.x() - before.x() != cell.x() - here.x()
                    || here.z() - before.z() != cell.z() - here.z()) penalty += 0.4;
        }
        var node = new Node(new Step(cell, floor.y()), from, from.depth + 1, remaining(cell, floor.y()), penalty);
        if (continuingAlongEdge(node)) alongEdge = cell;
        open.add(node);
    }

    Deque<Step> path() {
        var path = new ArrayDeque<Step>();
        for (Node node = best; node != null && node != start; node = node.parent) path.addFirst(node.step);
        return path;
    }

    /** A single retreat can be useful. Two identical reversals in succession
     * mean the present first edge needs to be excluded for one local plan. */
    static Cell repeatedEdge(Deque<Cell> recent) {
        if (recent.size() < 5) return null;
        var it = recent.descendingIterator();
        var at = it.next();
        var other = it.next();
        return !at.equals(other) && at.equals(it.next()) && other.equals(it.next()) && at.equals(it.next())
                ? other : null;
    }

    /** Once the next leg faces the goal, the walker can check for a continuous,
     * straight approach. Retain any planned climb, descent or lateral detour. */
    static boolean forward(Deque<Step> path, Step from, double dx, double dz) {
        if (path.isEmpty()) return true;
        var next = path.getFirst();
        if (Math.abs(next.y() - from.y()) > 0.01) return false;
        double x = next.cell().x() - from.cell().x(), z = next.cell().z() - from.cell().z();
        double dot = dx * x + dz * z;
        return dot > 0 && 2 * dot * dot >= (x * x + z * z) * (dx * dx + dz * dz);
    }

    /** A dead end can leave only approaches excluded during the outward trip.
     * Retrace a previously occupied cardinal neighbour only after a fresh safety check.
     * No drops, guessed diagonal corners or return into a rejected bank. */
    static Step backtrack(Deque<Cell> trail, Cell here, Function<Cell, Surface> observe,
                          Set<Cell> banks, Set<Cell> deadEnds, double minimum) {
        Surface from = observe.apply(here);
        var previous = trail.descendingIterator();
        int checked = 0;
        while (previous.hasNext() && checked++ < 12) {
            Cell cell = previous.next();
            if (here.blocks(cell) != 1 || banks.contains(cell) || deadEnds.contains(cell)) continue;
            Surface floor = observe.apply(cell);
            if (floor.y() >= minimum && floor.y() >= from.y() - 1 && floor.reachableFrom(from, floor.y()))
                return new Step(cell, floor.y());
        }
        return null;
    }

    /** Skip intermediate targets only on straight, level runs. Keep every turn and elevation change. */
    static Step next(Deque<Step> path, Step from) {
        var next = path.removeFirst();
        if (next.y() != from.y()) return next;
        int dx = next.cell().x() - from.cell().x();
        int dz = next.cell().z() - from.cell().z();
        if (Math.max(Math.abs(dx), Math.abs(dz)) != 1) return next;
        while (!path.isEmpty()) {
            var after = path.getFirst();
            if (after.y() != next.y() || after.cell().x() != next.cell().x() + dx
                    || after.cell().z() != next.cell().z() + dz) break;
            next = path.removeFirst();
        }
        return next;
    }
}
