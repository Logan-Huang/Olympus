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
    /** A step down shows itself only from the last cell before it. Somebody who runs along looks again from there. */
    private static final double BESIDE = 1.2;
    private static final int LIMIT = 1500, REMEMBERED = 60_000;
    /** A stop this near the start is worth little: it spends a look without showing much new. */
    private static final double STRIDE = 7;
    /** For somebody who plans the next stretch on the way it is hardly worse. */
    private static final double ONWARD = 0.1;
    /** What a block of height costs on top of the way. Height that is still to go costs no more than that either. */
    private static final double UP = 0.4, DOWN = 0.1;
    private static final double SWIM = 2.5, WET = 10, HAZARD = 6;
    /** Coming back to a place it left shows little new. Each time costs more, so nobody paces between two views. */
    private static final double AGAIN = 8, SAME = 4;
    private static final double DOUBT = 3.2;
    /** With people near, only every third plan after a failure looks at the ground itself again. The others ask who stands on it. */
    private static final int THOROUGH = 3;
    /** Half the width of a body, and a hair less so that one that just fits does. */
    private static final double BODY = 0.3 - 1e-4;
    /**
     * Whoever has gone along an edge or a wall for a while and found no gap hopes less for the next cell: for each block that
     * much more. So the walk turns to an end that it sees, however long the edge is. Coming so much nearer starts it again.
     */
    private static final double VAIN = 2, NEARER = 2;
    /**
     * Down more than a block leads one way only, and what lies there may be a pit. Whoever does not see so many blocks of the way on from the foot of it rather
     * goes to an end that is so much further. In a pit of two cells between a house and its plot eight of 240 people with a load ended before. Where the ground
     * is out of view because it falls on, towards a goal that lies lower still, it is a hillside and no pit.
     *
     * <p>From further off a cliff looks the same. So such a plan ends at the edge, and there the next one begins, for somebody who looks over it, see
     * {@link Eyes#slopes}. On world 4 two of the crew stood on one block over a cleft for 32,000 ticks, two blocks up behind them.
     */
    private static final int ONWARDS = 8;
    private static final double PIT = 16;
    /** So many blocks of the straight line are gone through for what is remembered on them. */
    private static final double BARRED = 32;
    /** Rather a few blocks round somebody than wait for them, but not once round the house. */
    private static final double PEOPLE = 4;

    enum Kind { FLOOR, TAKEN, WATER, BARRIER, HAZARD, UNSEEN }

    /** What one look at a column shows someone who would step in from height {@code from}. */
    record Look(Kind kind, Surface floor) {
        static final Look UNSEEN = new Look(Kind.UNSEEN, Surface.UNKNOWN);
        /** Not seen either, but only because the ground ends before it: whatever is there lies lower. */
        static final Look BELOW = new Look(Kind.UNSEEN, new Surface(Double.NaN, true));
        static final Look BARRIER = new Look(Kind.BARRIER, Surface.UNKNOWN);
        /** No wall but a drop. Nobody walks there, and somebody running may have jumped over it. */
        static final Look GAP = new Look(Kind.BARRIER, new Surface(Double.NEGATIVE_INFINITY, true));
        static final Look HAZARD = new Look(Kind.HAZARD, Surface.UNKNOWN);
        /** Somebody stands on that floor. By the next plan they may be gone, so it is not remembered. */
        static Look taken(Surface floor) { return new Look(Kind.TAKEN, floor); }
        static Look floor(Surface floor) { return new Look(Kind.FLOOR, floor); }
        /** Lower than the walk may go, for now. */
        static Look low(Surface floor) { return new Look(Kind.BARRIER, floor); }
        /** @param bank the height of feet on a bank level with this water */
        static Look water(double bank) { return new Look(Kind.WATER, new Surface(bank, false)); }
    }

    interface Eyes {
        double distance(Cell cell);
        /** Height of the eyes. Nobody sees the top of a block above them. */
        double height();
        Look look(Cell cell, double from);
        /** Whether somebody stands on this known ground, or will by the time a runner gets there. Costs no look. */
        default boolean met(Cell cell, double y) { return false; }
        /** Whether anybody is near at all. */
        default boolean company() { return false; }
        /** From the edge over a cell in which the ground lies too low to be seen: whether what shows first behind it lies on a slope that somebody can walk down. */
        default boolean slopes(Cell cell, double from) { return false; }
        /** Whether nobody may dig a step out of this ground. */
        default boolean fixed(Cell cell, double y) { return false; }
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
        /** Blocks gone since the last jump down of more than one, {@link #ONWARDS} without any near. */
        final int since;
        /** Where the first jump lands after which the way has not gone on for so long. Null without any near. */
        final Node first;

        Node(Cell cell, Surface floor, boolean water, Node from, double cost, double remaining) {
            this.cell = cell;
            this.floor = floor;
            this.water = water;
            this.from = from;
            this.cost = cost;
            this.remaining = remaining;
            boolean jump = from != null && from.floor.y() - floor.y() > 1.01;
            since = from == null ? ONWARDS : jump ? 0 : Math.min(ONWARDS, from.since + 1);
            first = jump && from.first == null ? this : since < ONWARDS ? from.first : null;
        }

        double estimate() { return cost + remaining; }
    }

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] CORNERS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private final double goalX, goalZ, radius, goalY, band, veiled;
    private final Map<Key, Look> known = new HashMap<>();
    private final Set<Key> unseen = new HashSet<>(), lower = new HashSet<>(), checked = new HashSet<>();
    private final Map<Key, Look> taken = new HashMap<>();
    /** What somebody saw who looked over an edge, see {@link Eyes#slopes}. */
    private final Map<Key, Boolean> sloping = new HashMap<>();
    /** Known ground with somebody on it when it was last asked for. */
    private final Set<Key> suspect = new HashSet<>();
    /** How long the walker has been waiting for somebody to get out of the way. */
    private int waited;
    /** The last plan could not be walked: what was remembered of the ground beside the walker is looked at again. */
    private boolean doubt, doubtful;
    private final List<Place> places = new ArrayList<>();
    private final Map<Key, Double> cheapest = new HashMap<>();
    private PriorityQueue<Node> open = queue();
    private Node start, best;
    private double score;
    private int expanded, samples;
    private boolean done, reached, blind;
    /** The last plan ended where a gap was only hoped for, and the way gone on such hopes since the walk was at its nearest. */
    private boolean hopes;
    private double nearest = Double.POSITIVE_INFINITY, vain;

    LandRoute(double goalX, double goalZ, double radius) { this(goalX, goalZ, radius, Double.NaN, 0, 0); }

    /**
     * @param goalY the height of the goal, NaN when any ground in its column will do. {@code band} is how far off it may be
     * @param veiled what it costs to hope for a gap where a wall goes on out of view
     */
    LandRoute(double goalX, double goalZ, double radius, double goalY, double band, double veiled) {
        this.goalX = goalX;
        this.goalZ = goalZ;
        this.radius = radius;
        this.goalY = goalY;
        this.band = band;
        this.veiled = veiled;
    }

    private static PriorityQueue<Node> queue() {
        return new PriorityQueue<>(Comparator.comparingDouble(Node::estimate).thenComparingDouble(n -> n.remaining));
    }

    private double remaining(Cell cell, double y) {
        double level = Math.max(0, cell.distance(goalX, goalZ) - radius);
        return Double.isNaN(goalY) ? level : level + (y < goalY ? UP : DOWN) * Math.max(0, Math.abs(y - goalY) - band);
    }

    /** Plan again from here. What was seen is kept; what could not be seen from the last place is looked at again. */
    void begin(Cell cell, Surface floor) {
        if (known.size() > REMEMBERED) {
            known.clear();
            sloping.clear();
        }
        // Asked again from the same cell because it lay too far off to see around it: that is no second visit.
        if (!blind || !cell.equals(start.cell)) enter(cell);
        double left = cell.distance(goalX, goalZ);
        if (left < nearest - NEARER) {
            nearest = left;
            vain = 0;
        } else if (hopes) vain += cell.distance(start.cell.x() + 0.5, start.cell.z() + 0.5);
        hopes = false;
        unseen.clear();
        lower.clear();
        doubtful = doubt;
        if (!doubt) waited = 0;
        doubt = false;
        taken.clear();
        checked.clear();
        cheapest.clear();
        open = queue();
        start = new Node(cell, floor, false, null, 0, remaining(cell, floor.y()));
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
                hopes = false;
                reached = done = true;
                break;
            }
            var around = new Look[4];
            boolean edge = false, hazard = false, short_ = false, passage = veiled == 0, falls = false;
            for (int s = 0; s < 4; s++) {
                around[s] = observe(eyes, side(node.cell, SIDES[s]), node.floor.y());
                if (around[s] == null) {
                    short_ = true;
                    break;
                }
                edge |= around[s].kind() == Kind.UNSEEN;
                passage |= !passage && around[s].kind() == Kind.UNSEEN && !walled(node, SIDES[s])
                        && (goalY < node.floor.y() - 0.5 || !lower.contains(Key.of(side(node.cell, SIDES[s]), node.floor.y())));
                hazard |= around[s].kind() == Kind.HAZARD;
                falls |= goalY < node.floor.y() - 0.5 && lower.contains(Key.of(side(node.cell, SIDES[s]), node.floor.y()));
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
                boolean pit = veiled != 0 && node.first != null, over = pit && node.first.from == start && eyes.distance(start.cell) < BESIDE;
                boolean looked = over;
                if (pit && falls) {
                    falls = false;
                    looked = true;
                    for (int s = 0; s < 4 && !falls; s++) {
                        var key = Key.of(side(node.cell, SIDES[s]), node.floor.y());
                        if (!lower.contains(key)) continue;
                        if (over && !sloping.containsKey(key)) sloping.put(key, eyes.slopes(side(node.cell, SIDES[s]), node.floor.y()));
                        // Whoever has not looked over that edge yet hopes for a slope.
                        falls = sloping.getOrDefault(key, true);
                        looked &= sloping.containsKey(key);
                    }
                }
                double value = node.estimate() + 1 + (veiled == 0 ? 1 : ONWARD) * Math.max(0, STRIDE - near) + AGAIN * before(node.cell) + (passage ? 0 : veiled + VAIN * vain)
                        + (!pit || falls ? 0 : looked && eyes.fixed(node.cell, node.floor.y()) ? Double.POSITIVE_INFINITY : PIT);
                if (value < score) {
                    score = value;
                    best = node;
                    hopes = !passage;
                }
            }
            if (!spread(node, around, eyes, hazard ? HAZARD : 0)) {
                expanded--;
                open.add(node);
                return false;
            }
        }
        if (done && !reached && veiled != 0 && best != null && best.first != null) {
            var edge = best.first.from;
            if (edge != start) best = edge;
            else if (eyes.distance(start.cell) >= BESIDE) {
                blind = true;
                best = null;
            }
        }
        return done;
    }

    /**
     * Whether a wall or a drop is remembered on the straight line to the goal, from so many blocks ahead on. Slopes it knows nothing of.
     * Not while the plan only follows an edge and hopes for a gap: that is no better than the straight line, unless this line has been
     * tried before.
     */
    boolean barred(double x, double y, double z, double ahead, boolean tried) {
        if (hopes && !tried || known.isEmpty()) return false;
        double dx = goalX - x, dz = goalZ - z, gap = Math.hypot(dx, dz), end = Math.min(gap - radius, ahead + BARRED);
        for (double t = ahead; t < end; t += 0.5) {
            var look = known.get(Key.of(new Cell((int) Math.floor(x + dx / gap * t), (int) Math.floor(z + dz / gap * t)), y));
            if (look != null && (look.kind() == Kind.BARRIER || look.kind() == Kind.HAZARD)) return true;
        }
        return false;
    }

    /**
     * A wall or a drop is remembered on the step from one place to the other, for feet at the height of the first. A drop one block
     * wide does not shut it, because a step of the crew may be a jump. Five looks into the memory at most for a step of the crew.
     */
    boolean shut(Footpaths.Stand from, Footpaths.Stand to) {
        int dx = to.x() - from.x(), dz = to.z() - from.z(), steps = Math.max(Math.abs(dx), Math.abs(dz));
        if (Math.abs(to.y() - from.y()) > 1) return false;
        boolean gap = false;
        for (int i = 1; i <= steps; i++) {
            // Between two heights only the place itself says anything.
            if (i < steps && to.y() != from.y()) continue;
            var cell = new Cell(from.x() + Math.round((float) dx * i / steps), from.z() + Math.round((float) dz * i / steps));
            var look = known.get(Key.of(cell, from.y()));
            // Only the near rim of a wide gap is ever looked at.
            if (gap && i < steps && look == null) return true;
            boolean barrier = look != null && look.kind() == Kind.BARRIER;
            if (barrier && (gap || i == steps || Double.isNaN(look.floor().y()))) return true;
            gap = barrier;
        }
        return false;
    }

    /** So many blocks behind an edge somebody looks for the ground. */
    static final double BEHIND = RANGE;

    /** How far it is to a cell on the line to its middle. */
    static double entry(double x, double z, Cell cell) {
        double dx = cell.x() + 0.5 - x, dz = cell.z() + 0.5 - z, part = 0;
        if (dx != 0) part = Math.max(part, ((dx > 0 ? cell.x() : cell.x() + 1) - x) / dx);
        if (dz != 0) part = Math.max(part, ((dz > 0 ? cell.z() : cell.z() + 1) - z) / dz);
        return Math.min(1, part) * Math.hypot(dx, dz);
    }

    /** Whether somebody can walk down to ground so many blocks behind an edge and so many lower: one for each, and one more. Under a cliff it lies far lower. */
    static boolean slope(double behind, double drop) { return drop <= behind + 1.05; }

    /** The unseen cell on that side stands in line with a wall that is seen. Most likely the wall goes on. */
    private boolean walled(Node node, int[] side) {
        var cell = side(node.cell, side);
        for (int turn = -1; turn <= 1; turn += 2) {
            var look = known.get(Key.of(new Cell(cell.x() + turn * side[1], cell.z() + turn * side[0]), node.floor.y()));
            if (look != null && look.kind() == Kind.BARRIER) return true;
        }
        return false;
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
            } else if (look.kind() == Kind.FLOOR || look.kind() == Kind.TAKEN && veiled != 0) {
                double rise = look.floor().y() - node.floor.y();
                // A swimmer climbs out only where the bank is level with the water.
                if (node.water ? Math.abs(rise) < 0.01 : look.floor().reachableFrom(node.floor, Double.NEGATIVE_INFINITY) && !shut(node, cell, look.floor()))
                    visit(node, cell, look.floor(), false, 1 + (rise > 0 ? UP * rise : rise < -1 ? 1.5 : -DOWN * rise) + extra
                            + (look.kind() == Kind.TAKEN ? PEOPLE + 0.5 * waited : 0));
            }
        }
        for (int c = 0; c < 4; c++) if (corners[c] != null && level(corners[c], node))
            visit(node, side(node.cell, CORNERS[c]), corners[c].floor(), false, Math.sqrt(2) + extra);
        return true;
    }

    /** Whether the leaf of an open door stands between the two cells and not beside the way. */
    private static boolean shut(Node from, Cell cell, Surface floor) {
        double x = from.cell.x() + 0.5, z = from.cell.z() + 0.5, dx = cell.x() - from.cell.x(), dz = cell.z() - from.cell.z();
        return floor.leaf() != null && floor.leaf().blocks(x, z, dx, dz, BODY) || from.floor.leaf() != null && from.floor.leaf().blocks(x, z, dx, dz, BODY);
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
        // Between two ways of the same length everybody keeps to the right. So people who meet do not dodge to the same side.
        if (veiled != 0 && left(cell)) step += 0.02;
        double cost = from.cost + step;
        var key = Key.of(cell, floor.y());
        if (cheapest.getOrDefault(key, Double.POSITIVE_INFINITY) <= cost) return;
        cheapest.put(key, cost);
        open.add(new Node(cell, floor, water, from, cost, remaining(cell, floor.y())));
    }

    private boolean left(Cell cell) {
        double x = start.cell.x() + 0.5, z = start.cell.z() + 0.5;
        return (goalX - x) * (cell.z() + 0.5 - z) - (goalZ - z) * (cell.x() + 0.5 - x) < -1e-6;
    }

    /** Null when this tick has no looks left. */
    private Look observe(Eyes eyes, Cell cell, double from) {
        var key = Key.of(cell, from);
        var somebody = taken.get(key);
        if (somebody != null) return somebody;
        var before = known.get(key);
        boolean again = doubtful && eyes.distance(cell) < DOUBT && !checked.contains(key);
        if (before != null && before.kind() == Kind.FLOOR && (suspect.contains(key) || again && waited % THOROUGH != 0 && eyes.company())) {
            // The ground is still what it was. Only the people on it have moved.
            checked.add(key);
            if (eyes.met(cell, before.floor().y())) {
                suspect.add(key);
                var there = Look.taken(before.floor());
                taken.put(key, there);
                return there;
            }
            suspect.remove(key);
            return before;
        }
        if (before != null && !again) return before;
        if (unseen.contains(key)) return Look.UNSEEN;
        double distance = eyes.distance(cell);
        if (distance > RANGE) {
            unseen.add(key);
            return Look.UNSEEN;
        }
        if (samples-- <= 0) return null;
        var look = eyes.look(cell, from);
        if (again) checked.add(key);
        if (look.kind() == Kind.UNSEEN) {
            if (distance > (veiled == 0 ? CLOSE : BESIDE) || from + 1 > eyes.height()) {
                unseen.add(key);
                if (look == Look.BELOW) lower.add(key);
                return look;
            }
            look = look == Look.BELOW ? Look.GAP : Look.BARRIER;
        }
        if (look.kind() == Kind.TAKEN) {
            if (before == null || before.kind() != Kind.FLOOR) known.remove(key);
            else suspect.add(key);
            taken.put(key, look);
        } else {
            known.put(key, look);
            suspect.remove(key);
        }
        return look;
    }

    boolean done() { return done; }
    /** The plan ends at the goal. */
    boolean reached() { return reached; }
    /** Planned ahead of the walker from ground it cannot see around yet. Look again on arrival. */
    boolean blind() { return blind; }

    /** Length of the way still ahead, counting unseen ground as open. */
    double estimate() { return best == null ? Double.POSITIVE_INFINITY : best.estimate(); }

    /** How far it still is from the end of the plan. Endless where nothing seen leads on, or only back to a place it has left before. */
    double beyond() { return reached ? 0 : best == null || before(best.cell) > 0 ? Double.POSITIVE_INFINITY : best.remaining; }

    /** The way to walk, without the start. Empty when nothing seen leads on. */
    Deque<Leg> path() {
        var path = new ArrayDeque<Leg>();
        for (var node = best; node != null && node != start; node = node.from)
            path.addFirst(new Leg(new Step(node.cell, node.floor.y()), node.water));
        return path;
    }

    /** The way the search is following at the moment, as long as it leads nearer. Somebody on the move can already go it. */
    Deque<Leg> lead() {
        var path = new ArrayDeque<Leg>();
        var node = done ? null : open.peek();
        if (node == null || node.remaining > start.remaining - 0.5) return path;
        for (; node != start; node = node.from) {
            if (node.water || veiled != 0 && node.from.floor.y() - node.floor.y() > 1.01) path.clear();
            else path.addFirst(new Leg(new Step(node.cell, node.floor.y()), false));
        }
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

    /** The ground beside the walker is not what it was. The next plan looks at some thirty cells once more. */
    void doubt() {
        doubt = true;
        waited++;
    }

    /** Somebody stood in the way of the last plan. */
    boolean crowded() { return !taken.isEmpty(); }

    /** The walk may go down to this height from now on. */
    void deepen(double lowest) { known.values().removeIf(look -> look.kind() == Kind.BARRIER && look.floor().y() >= lowest); }

    /** Forget every barrier. A cow, a teammate or a door may have been in the way. */
    void reconsider() { known.values().removeIf(look -> look.kind() == Kind.BARRIER); }
}
