package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * A route across country, planned over the ground a walker has seen so far. Pure. Every column looked at is
 * remembered for the whole walk, so a dead end is walked into once. Ground not seen yet is assumed to be open: the
 * plan ends at the seen cell from which the rest looks shortest, and the next one starts there knowing more.
 *
 * <p>{@link Waypoints} plans seven blocks at the walker's own height for work around a settlement. This climbs and
 * descends hills, swims a river whose far bank is in view, and looks 24 blocks out.
 */
final class LandRoute {
    static final int RANGE = 24;
    /**
     * A column that still shows no floor from right beside it has none. From any further off, the lip of a slope or
     * the block in front may hide it: that is unseen ground, not a wall.
     */
    static final double CLOSE = 1.9;
    private static final int LIMIT = 1500, REMEMBERED = 60_000;
    /** A stop this near the start is worth little: it spends a look without showing much new. */
    private static final double STRIDE = 7;
    private static final double SWIM = 2.5, WET = 10, HAZARD = 6;
    /** Coming back to a place it left shows little new. Each time costs more, so nobody paces between two views. */
    private static final double AGAIN = 8, SAME = 4;

    enum Kind { FLOOR, WATER, BARRIER, HAZARD, UNSEEN }

    /** What one look at a column shows someone who would step in from height {@code from}. */
    record Look(Kind kind, Surface floor) {
        static final Look UNSEEN = new Look(Kind.UNSEEN, Surface.UNKNOWN);
        static final Look BARRIER = new Look(Kind.BARRIER, Surface.UNKNOWN);
        static final Look HAZARD = new Look(Kind.HAZARD, Surface.UNKNOWN);
        static Look floor(Surface floor) { return new Look(Kind.FLOOR, floor); }
        /** @param bank the height of feet on a bank level with this water */
        static Look water(double bank) { return new Look(Kind.WATER, new Surface(bank, false)); }
    }

    interface Eyes {
        double distance(Cell cell);
        /** Height of the eyes. Nobody sees the top of a block above them. */
        double height();
        Look look(Cell cell, double from);
    }

    record Leg(Step step, boolean water) {}

    private record Key(int x, int z, int height) {
        static Key of(Cell cell, double y) { return new Key(cell.x(), cell.z(), (int) Math.round(y * 16)); }
    }

    private static final class Node {
        final Cell cell;
        final Surface floor;
        final boolean water;
        final Node from;
        final double cost, remaining;

        Node(Cell cell, Surface floor, boolean water, Node from, double cost, double remaining) {
            this.cell = cell;
            this.floor = floor;
            this.water = water;
            this.from = from;
            this.cost = cost;
            this.remaining = remaining;
        }

        double estimate() { return cost + remaining; }
    }

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] CORNERS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private final double goalX, goalZ, radius;
    private final Map<Key, Look> known = new HashMap<>();
    private final Set<Key> unseen = new HashSet<>();
    private final List<Place> places = new ArrayList<>();
    private final Map<Key, Double> cheapest = new HashMap<>();
    private PriorityQueue<Node> open = queue();
    private Node start, best;
    private double score;
    private int expanded, samples;
    private boolean done, reached, blind;

    LandRoute(double goalX, double goalZ, double radius) {
        this.goalX = goalX;
        this.goalZ = goalZ;
        this.radius = radius;
    }

    private static PriorityQueue<Node> queue() {
        return new PriorityQueue<>(Comparator.comparingDouble(Node::estimate).thenComparingDouble(n -> n.remaining));
    }

    private double remaining(Cell cell) { return Math.max(0, cell.distance(goalX, goalZ) - radius); }

    /** Plan again from here. What was seen is kept; what could not be seen from the last place is looked at again. */
    void begin(Cell cell, Surface floor) {
        if (known.size() > REMEMBERED) known.clear();
        enter(cell);
        unseen.clear();
        cheapest.clear();
        open = queue();
        start = new Node(cell, floor, false, null, 0, remaining(cell));
        best = null;
        score = Double.POSITIVE_INFINITY;
        expanded = 0;
        done = reached = blind = false;
        open.add(start);
        cheapest.put(Key.of(cell, floor.y()), 0.0);
    }

    /** Spend up to this many looks. True once the plan is ready. */
    boolean advance(Eyes eyes, int looks) {
        samples = looks;
        for (int i = 0; !done && i < 4 * looks; i++) {
            var node = open.poll();
            if (node == null || expanded >= LIMIT || node.estimate() >= score) {
                done = true;
                break;
            }
            if (cheapest.getOrDefault(key(node), Double.POSITIVE_INFINITY) < node.cost) continue;
            if (node.remaining == 0 && !node.water) {
                best = node;
                reached = done = true;
                break;
            }
            var around = new Look[4];
            boolean edge = false, hazard = false, short_ = false;
            for (int s = 0; s < 4; s++) {
                around[s] = observe(eyes, side(node.cell, SIDES[s]), node.floor.y());
                if (around[s] == null) {
                    short_ = true;
                    break;
                }
                edge |= around[s].kind() == Kind.UNSEEN;
                hazard |= around[s].kind() == Kind.HAZARD;
            }
            // Out of looks for this tick. The ones already taken are remembered.
            if (short_) {
                open.add(node);
                return false;
            }
            expanded++;
            if (edge && !node.water) {
                if (node == start) {
                    // The walker is not close enough yet to see its own next step from here.
                    blind = done = true;
                    break;
                }
                double near = node.cell.distance(start.cell.x() + 0.5, start.cell.z() + 0.5);
                double value = node.estimate() + 1 + Math.max(0, STRIDE - near) + AGAIN * before(node.cell);
                if (value < score) {
                    score = value;
                    best = node;
                }
            }
            if (!spread(node, around, eyes, hazard ? HAZARD : 0)) {
                expanded--;
                open.add(node);
                return false;
            }
        }
        return done;
    }

    /** Somewhere a plan was made from, and how often the walker came there. */
    private static final class Place {
        final Cell cell;
        int visits = 1, plans = 1;
        boolean here = true;
        Place(Cell cell) { this.cell = cell; }
        boolean covers(Cell other) { return cell.distance(other.x() + 0.5, other.z() + 0.5) < SAME; }
    }

    private void enter(Cell cell) {
        boolean known = false;
        for (var place : places) {
            boolean here = place.covers(cell);
            if (here && !place.here) {
                place.visits++;
                place.plans = 0;
            }
            if (here) place.plans++;
            place.here = here;
            known |= here;
        }
        if (!known && places.size() < 200) places.add(new Place(cell));
    }

    /** How often the walker has left this place already, or gone on planning without getting away from it. */
    private int before(Cell cell) {
        int times = 0;
        for (var place : places) if (place.covers(cell)) times += place.visits - (place.here ? 1 : 0) + Math.max(0, place.plans - 8) / 2;
        return times;
    }

    private boolean spread(Node node, Look[] around, Eyes eyes, double extra) {
        // Corners first: they may need looks this tick no longer has, and nothing may be half done.
        var corners = new Look[4];
        if (!node.water) for (int c = 0; c < 4; c++) {
            if (!level(around[CORNERS[c][0] > 0 ? 0 : 1], node) || !level(around[CORNERS[c][1] > 0 ? 2 : 3], node)) continue;
            corners[c] = observe(eyes, side(node.cell, CORNERS[c]), node.floor.y());
            if (corners[c] == null) return false;
        }
        for (int s = 0; s < 4; s++) {
            var look = around[s];
            var cell = side(node.cell, SIDES[s]);
            if (look.kind() == Kind.WATER) {
                double drop = node.floor.y() - look.floor().y();
                if (node.water ? drop == 0 : drop >= 0 && drop <= 1) visit(node, cell, look.floor(), true,
                        SWIM + (node.water ? 0 : WET) + extra);
            } else if (look.kind() == Kind.FLOOR) {
                double rise = look.floor().y() - node.floor.y();
                // A swimmer climbs out only where the bank is level with the water.
                if (node.water ? Math.abs(rise) < 0.01 : look.floor().reachableFrom(node.floor, Double.NEGATIVE_INFINITY))
                    visit(node, cell, look.floor(), false, 1 + (rise > 0 ? 0.8 * rise : rise < -1 ? 1.5 : -0.2 * rise) + extra);
            }
        }
        for (int c = 0; c < 4; c++) if (corners[c] != null && level(corners[c], node))
            visit(node, side(node.cell, CORNERS[c]), corners[c].floor(), false, Math.sqrt(2) + extra);
        return true;
    }

    private static boolean level(Look look, Node node) {
        return look.kind() == Kind.FLOOR && look.floor().level(node.floor.y());
    }

    private static Cell side(Cell cell, int[] step) { return new Cell(cell.x() + step[0], cell.z() + step[1]); }
    private static Key key(Node node) { return Key.of(node.cell, node.floor.y()); }

    private void visit(Node from, Cell cell, Surface floor, boolean water, double step) {
        // Going on the same way is worth a little: a straight run is walked faster than a zigzag of the same length.
        if (from.from != null && (from.cell.x() - from.from.cell.x() != cell.x() - from.cell.x()
                || from.cell.z() - from.from.cell.z() != cell.z() - from.cell.z())) step += 0.05;
        double cost = from.cost + step;
        var key = Key.of(cell, floor.y());
        if (cheapest.getOrDefault(key, Double.POSITIVE_INFINITY) <= cost) return;
        cheapest.put(key, cost);
        open.add(new Node(cell, floor, water, from, cost, remaining(cell)));
    }

    /** Null when this tick has no looks left. */
    private Look observe(Eyes eyes, Cell cell, double from) {
        var key = Key.of(cell, from);
        var before = known.get(key);
        if (before != null) return before;
        if (unseen.contains(key)) return Look.UNSEEN;
        double distance = eyes.distance(cell);
        if (distance > RANGE) {
            unseen.add(key);
            return Look.UNSEEN;
        }
        if (samples-- <= 0) return null;
        var look = eyes.look(cell, from);
        if (look.kind() == Kind.UNSEEN) {
            if (distance > CLOSE || from + 1 > eyes.height()) {
                unseen.add(key);
                return look;
            }
            look = Look.BARRIER;
        }
        known.put(key, look);
        return look;
    }

    boolean done() { return done; }
    /** The plan ends at the goal. */
    boolean reached() { return reached; }
    /** Planned ahead of the walker from ground it cannot see around yet. Look again on arrival. */
    boolean blind() { return blind; }

    /** Length of the way still ahead, counting unseen ground as open. */
    double estimate() { return best == null ? Double.POSITIVE_INFINITY : best.estimate(); }

    /** The way to walk, without the start. Empty when nothing seen leads on. */
    Deque<Leg> path() {
        var path = new ArrayDeque<Leg>();
        for (var node = best; node != null && node != start; node = node.from)
            path.addFirst(new Leg(new Step(node.cell, node.floor.y()), node.water));
        return path;
    }

    /** The floor remembered at the end of a planned path. */
    Surface floor(Step step) {
        for (var look : new int[]{0, -16, 16, 8, -8, 32, 48}) {
            var seen = known.get(new Key(step.cell().x(), step.cell().z(), (int) Math.round(step.y() * 16) + look));
            if (seen != null && seen.kind() == Kind.FLOOR && seen.floor().level(step.y())) return seen.floor();
        }
        return Surface.UNKNOWN;
    }

    /** A step that turned out not to work. */
    void refuse(Cell cell) {
        known.replaceAll((key, look) -> key.x() == cell.x() && key.z() == cell.z() ? Look.BARRIER : look);
    }

    /** Forget every barrier. A cow, a teammate or a door may have been in the way. */
    void reconsider() { known.values().removeIf(look -> look.kind() == Kind.BARRIER); }
}
