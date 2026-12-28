package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Ground the crew has walked on: the places its members stood and the steps they took between them. When the
 * straight way home ends at a cliff, the way someone came still leads back. Holds only what a member did, never
 * looks at the world, and forgets the oldest ground first. Pure.
 */
final class Footpaths {
    static final int MAX = 30_000;
    /** Cells that the crew has closed, the last ones. A big house has some 4,000. */
    private static final int WALLS = 8192;
    /** A running jump lands this far from where it began. */
    private static final int STRIDE = 5;
    private static final int LINKS = 12;
    /** Blocks by which a walk over land has to come nearer to its column, and the longest way round for it. */
    private static final int NEARER = 3, ROUND = 96;

    /** Places where somebody found no way on, the last ones, by squares of four blocks. */
    private static final int ENDS = 256;
    /** Blocks around such a place that are no better, blocks past it that are, and how much alike two directions have to be. */
    private static final double BESIDE = 6, PAST = 2, ALIKE = 0.7;

    /** Steps that somebody has seen to be shut, the last ones, and how many of them one search reports. */
    private static final int DOUBTS = 256, REPORTS = 64;

    record Stand(int x, int y, int z) {
        double distance(double px, double pz) { return Math.hypot(x + 0.5 - px, z + 0.5 - pz); }
    }

    private final int max;
    private final LinkedHashMap<Stand, List<Stand>> ground = new LinkedHashMap<>();
    private final Map<UUID, Stand> last = new HashMap<>();
    /** Stands in a cave, a mine or a house. */
    private final Set<Stand> roofed = new HashSet<>();
    /** Cells with something laid in them. True when no feet fit in, false when only a head does not. */
    private final LinkedHashMap<Stand, Boolean> laid = new LinkedHashMap<>();
    /** Stones that somebody has laid to step on. Whoever finds one in the way may take it out, for behind any other there may be water. */
    private final LinkedHashMap<Stand, Laid> steps = new LinkedHashMap<>();
    private long stones;
    private final LinkedHashMap<Stand, End> ends = new LinkedHashMap<>();

    /** Who saw first that a step is shut. When a second one sees it too, nobody is led that way again until somebody walks there. */
    private final LinkedHashMap<Step, UUID> doubts = new LinkedHashMap<>();

    private record Step(Stand from, Stand to) {}

    /** @param number a later one has a higher one */
    private record Laid(String block, long number) {}

    /** Towards {@code dx}, {@code dz} nobody saw a way on from here. */
    private record End(double x, double y, double z, double dx, double dz) {}

    Footpaths() { this(MAX); }
    Footpaths(int max) { this.max = max; }

    int size() { return ground.size(); }

    /** A member stands here, feet at {@code y}. Call only with solid ground underfoot. */
    void step(UUID who, int x, int y, int z) { step(who, x, y, z, () -> false); }

    /** @param roof asked once for every step */
    void step(UUID who, int x, int y, int z, BooleanSupplier roof) {
        var here = new Stand(x, y, z);
        var from = last.put(who, here);
        if (here.equals(from)) return;
        if (roof.getAsBoolean()) roofed.add(here);
        else roofed.remove(here);
        // Whatever was laid here is gone.
        if (!laid.isEmpty()) {
            laid.remove(here);
            laid.remove(new Stand(x, y + 1, z));
        }
        // Walked again, so remembered longer.
        var links = ground.remove(here);
        ground.put(here, links == null ? new ArrayList<>(4) : links);
        if (from != null && ground.containsKey(from) && Math.abs(from.x() - x) <= STRIDE && Math.abs(from.z() - z) <= STRIDE) {
            int rise = y - from.y();
            if (rise <= 1 && rise >= -3) link(from, here);
            // One block is climbed as easily as it was stepped down. A longer drop leads one way only.
            if (rise <= 1 && rise >= -1) link(here, from);
        }
        if (ground.size() > max) {
            Iterator<Stand> oldest = ground.keySet().iterator();
            for (int i = 0; i < max / 20 + 1; i++) {
                roofed.remove(oldest.next());
                oldest.remove();
            }
        }
    }

    private void link(Stand from, Stand to) {
        doubts.remove(new Step(from, to));
        var links = ground.get(from);
        if (links.contains(to)) return;
        if (links.size() >= LINKS) links.removeFirst();
        links.add(to);
    }

    /** The member swam, flew, fell far or was moved. The next step starts a new path. */
    void lift(UUID who) { last.remove(who); }

    /** This step could not be taken again. */
    void forget(Stand from, Stand to) {
        var links = ground.get(from);
        if (links != null) links.remove(to);
    }

    private void doubt(Step step, UUID who) {
        var first = doubts.putIfAbsent(step, who);
        if (first != null && !first.equals(who)) {
            doubts.remove(step);
            forget(step.from(), step.to());
        } else if (doubts.size() > DOUBTS) doubts.remove(doubts.keySet().iterator().next());
    }

    /** The crew took this block away. Nobody stands on it any more. */
    void dug(int x, int y, int z) {
        laid.remove(new Stand(x, y, z));
        steps.remove(new Stand(x, y, z));
        gone(x, y + 1, z);
    }

    /** The nearest place at this height where somebody has stood in the open, at most so far off. Looks at every place that it remembers. */
    Stand nearest(double x, double z, int y, double within, Predicate<Stand> not) {
        Stand nearest = null;
        for (var at : ground.keySet()) {
            if (at.y() != y || roofed.contains(at)) continue;
            double far = at.distance(x, z);
            if (far >= within || not.test(at)) continue;
            within = far;
            nearest = at;
        }
        return nearest;
    }

    /** Somebody has walked here under a roof, with the feet or the head in this cell or right below it. */
    boolean under(int x, int y, int z) {
        for (int i = 0; i <= 2; i++) if (roofed.contains(new Stand(x, y - i, z))) return true;
        return false;
    }

    /** This one was laid to get up on it. */
    void stone(int x, int y, int z, String block) {
        steps.putLast(new Stand(x, y, z), new Laid(block, ++stones));
        if (steps.size() > WALLS) steps.pollFirstEntry();
    }

    /** The same block still lies there. Whatever else does, somebody has put there since. */
    boolean isStep(int x, int y, int z, String block) {
        var stone = steps.get(new Stand(x, y, z));
        return stone != null && stone.block().equals(block);
    }

    /** Those that lie on one of these treads or in the two cells over it, where a climb needs room. The oldest first, and at most so many of the last ones. */
    List<LaidStone> stones(List<Stand> treads, int most) {
        var found = new HashMap<Stand, Laid>();
        for (var tread : treads) for (int up = 0; up <= 2; up++) {
            var at = new Stand(tread.x(), tread.y() + up, tread.z());
            var stone = steps.get(at);
            if (stone != null) found.put(at, stone);
        }
        return found.entrySet().stream().sorted(java.util.Comparator.comparingLong(e -> e.getValue().number())).skip(Math.max(0, found.size() - most))
                .map(e -> new LaidStone(e.getKey().x(), e.getKey().y(), e.getKey().z(), e.getValue().block())).toList();
    }

    /** From before a restart. What the crew has laid since then counts more. */
    void restore(LaidStone stone) {
        var at = new Stand(stone.x(), stone.y(), stone.z());
        if (!laid.containsKey(at) && !steps.containsKey(at)) stone(stone.x(), stone.y(), stone.z(), stone.block());
    }

    /** The crew laid a whole block here. Nobody has the feet or the head in it. What lies beside it, under a lintel or on top stays. */
    void laid(int x, int y, int z) { laid(x, y, z, true); }

    /**
     * The same for something that is no whole block. The steps that led through it are forgotten too: over a corner between two walls,
     * and the jump over the place where the wall stands now. Looks at the ground within {@link #STRIDE} blocks and three heights.
     *
     * @param feet no feet fit in either. A step or a slab only stops the head
     */
    void laid(int x, int y, int z, boolean feet) {
        laid.put(new Stand(x, y, z), feet);
        // Whoever has laid it to step on says so afterwards.
        steps.remove(new Stand(x, y, z));
        if (laid.size() > WALLS) laid.remove(laid.keySet().iterator().next());
        if (feet) gone(x, y, z);
        gone(x, y - 1, z);
        for (int dx = -STRIDE; dx <= STRIDE; dx++) for (int dz = -STRIDE; dz <= STRIDE; dz++) for (int dy = -2; dy <= 0; dy++) {
            var from = new Stand(x + dx, y + dy, z + dz);
            var links = ground.get(from);
            if (links != null) links.removeIf(to -> between(x, from.x(), to.x()) && between(z, from.z(), to.z())
                    && !open(from.x() + 0.5, from.z() + 0.5, to, Math.max(from.y(), to.y())));
        }
    }

    private static boolean between(int at, int one, int other) { return at >= Math.min(one, other) && at <= Math.max(one, other); }

    /** Nothing that the crew has laid stands between this place and a stand, for a body with the feet at that height. */
    private boolean open(double x, double z, Stand to, int feet) {
        double dx = to.x() + 0.5 - x, dz = to.z() + 0.5 - z;
        // Five to a block, so that none falls on the corner of four cells.
        int steps = (int) Math.ceil(5 * Math.max(Math.abs(dx), Math.abs(dz)));
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        // On the way up the head needs room above the lower place as well.
        if (shut(cx, feet, cz)) return false;
        for (int i = 1; i <= steps; i++) {
            int nx = (int) Math.floor(x + dx * i / steps), nz = (int) Math.floor(z + dz * i / steps);
            if (nx == cx && nz == cz) continue;
            // Over the corner of two cells: one of the two beside it has to be free.
            if (nx != cx && nz != cz && shut(nx, feet, cz) && shut(cx, feet, nz) || shut(nx, feet, nz)) return false;
            cx = nx;
            cz = nz;
        }
        return true;
    }

    private boolean shut(int x, int feet, int z) {
        return laid.getOrDefault(new Stand(x, feet, z), false) || laid.containsKey(new Stand(x, feet + 1, z));
    }

    /** Somebody stands here, wants to go to a column farther on and comes no nearer. The rim of a ravine is such a place. */
    void stuck(double x, double y, double z, double goalX, double goalZ) {
        double far = Math.hypot(goalX - x, goalZ - z);
        if (far < BESIDE) return;
        var square = square(x, z);
        ends.remove(square);
        ends.put(square, new End(x, y, z, (goalX - x) / far, (goalZ - z) / far));
        if (ends.size() > ENDS) ends.remove(ends.keySet().iterator().next());
    }

    private static Stand square(double x, double z) { return new Stand((int) Math.floor(x / 4), 0, (int) Math.floor(z / 4)); }

    /** No good end for a way to that column: others have turned back beside it. Looks at 25 squares. */
    private boolean stuck(Stand at, double goalX, double goalZ) {
        double x = at.x() + 0.5, z = at.z() + 0.5, left = Math.hypot(goalX - x, goalZ - z);
        if (ends.isEmpty() || left < NEARER) return false;
        var here = square(x, z);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            var end = ends.get(new Stand(here.x() + dx, 0, here.z() + dz));
            if (end != null && Math.hypot(end.x - x, end.z - z) <= BESIDE && Math.abs(end.y - at.y()) <= 3
                    && left > Math.hypot(goalX - end.x, goalZ - end.z) - PAST
                    && (end.dx * (goalX - x) + end.dz * (goalZ - z)) / left >= ALIKE) return true;
        }
        return false;
    }

    boolean knows(Stand stand) { return ground.containsKey(stand); }

    /** So many known places beyond a hollow make a way out of it, and so many are looked at. */
    private static final int BEYOND = 12, LOOKED = 96;

    /**
     * Whether somebody has walked out of this hollow. Only steps that begin in it and lead on count, so a path past its rim does not, and
     * whoever fell in has left none that leads up again. Nor does a step straight up: that was a block under the feet.
     *
     * @param shut whether a step has been seen not to be one any more
     */
    boolean leadsOut(Set<Stand> hollow, BiPredicate<Stand, Stand> shut) {
        var open = new java.util.ArrayDeque<Stand>();
        var seen = new HashSet<Stand>();
        for (var at : hollow) if (ground.containsKey(at) && seen.add(at)) open.add(at);
        int beyond = 0;
        for (int i = 0; i < LOOKED + hollow.size() && !open.isEmpty(); i++) {
            var at = open.remove();
            if (!hollow.contains(at) && ++beyond >= BEYOND) return true;
            for (var next : ground.get(at)) {
                if (next.x() == at.x() && next.z() == at.z() || !ground.containsKey(next) || shut.test(at, next) || !seen.add(next)) continue;
                open.add(next);
            }
        }
        return false;
    }

    /** Steps of one search for the way out of a mine, and how far apart two of them may lie for whoever climbs. */
    static final int CLIMB = 8_192, REACH = 3;

    /** @param steps the first one first, @param out they end under the sky and not only at the highest place that is known, @param seen places looked at */
    record Way(List<Stand> steps, boolean out, int seen) {}

    /**
     * The shortest way that anybody has walked from here to a place without a roof that is no lower than {@code level}. If nobody has, the way to the highest
     * place that is known from here. Looks at {@link #CLIMB} places at the most.
     */
    Way out(double x, double y, double z, int level, BiPredicate<Stand, Stand> shut) {
        var start = near(x, y, z, shut);
        if (start == null) return new Way(List.of(), false, 0);
        var back = new HashMap<Stand, Stand>();
        var open = new java.util.ArrayDeque<Stand>();
        back.put(start, start);
        open.add(start);
        var top = start;
        while (!open.isEmpty()) {
            var at = open.remove();
            if (at.y() >= level && !roofed.contains(at)) return new Way(steps(back, at), true, back.size());
            if (at.y() > top.y()) top = at;
            for (var next : ground.get(at)) {
                int dx = next.x() - at.x(), dy = next.y() - at.y(), dz = next.z() - at.z();
                if (back.size() >= CLIMB || back.containsKey(next) || dx * dx + dy * dy + dz * dz > REACH * REACH || dx == 0 && dz == 0
                        || !ground.containsKey(next) || shut.test(at, next)) continue;
                back.put(next, at);
                open.add(next);
            }
        }
        return new Way(steps(back, top), false, back.size());
    }

    private static List<Stand> steps(Map<Stand, Stand> back, Stand end) {
        var steps = new ArrayList<Stand>();
        for (var at = end; ; at = back.get(at)) {
            steps.add(at);
            if (back.get(at).equals(at)) return steps.reversed();
        }
    }

    /** Somebody swims where somebody stood, or cannot get there any more. Nobody is led through until somebody stands there again. */
    void lost(int x, int y, int z) { gone(x, y, z); }

    private void gone(int x, int y, int z) {
        var here = new Stand(x, y, z);
        ground.remove(here);
        roofed.remove(here);
    }

    /** The remembered stand nearest to a body, or null when nobody walked within three blocks of it. Not one behind a wall. */
    private Stand near(double x, double y, double z, BiPredicate<Stand, Stand> shut) {
        var body = new Stand((int) Math.floor(x), (int) Math.floor(y + 0.01), (int) Math.floor(z));
        Stand best = null;
        double score = 3;
        for (var stand : ground.keySet()) {
            if (Math.abs(stand.y() - y) > 1.01) continue;
            double d = stand.distance(x, z) + Math.abs(stand.y() - y);
            if (d < score && open(x, z, stand, Math.max(stand.y(), body.y())) && !shut.test(body, stand)) {
                score = d;
                best = stand;
            }
        }
        return best;
    }

    private record Node(Stand at, double cost, double estimate) {}

    /** A search over the remembered ground, spread over as many ticks as it needs. */
    final class Search {
        private final double goalX, goalY, goalZ, radius;
        private final boolean overland;
        /** As near to the column as the walk has been. A place that is hardly nearer is no help. */
        private final double nearest;
        /** With a site to leave: its ring, and the length of the best way so far by a stand outside. */
        private final SiteRing ring;
        private double total = Double.POSITIVE_INFINITY;
        private final double x, y, z;
        /** What the walk that asks has seen itself: whether nobody gets from one place to the other. */
        private BiPredicate<Stand, Stand> shut = (from, to) -> false;
        private UUID who;
        private final Set<Step> seen = new HashSet<>();
        private Stand start;
        private final Map<Stand, Double> costs = new HashMap<>();
        private final Map<Stand, Stand> previous = new HashMap<>();
        private final PriorityQueue<Node> open = new PriorityQueue<>(java.util.Comparator.comparingDouble(Node::estimate));
        private Stand end, closest;
        private boolean done;

        private Search(double x, double y, double z, double goalX, double goalY, double goalZ, double radius, boolean overland, double nearest, SiteRing ring) {
            this.overland = overland;
            this.nearest = nearest;
            this.ring = ring;
            this.goalX = goalX;
            this.goalY = goalY;
            this.goalZ = goalZ;
            this.radius = radius;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        /** The way leads over no step that the walk has seen to be shut, a wall or a pit that was not there before. Only once for each step
         * that would make a way shorter. */
        Search unless(UUID who, BiPredicate<Stand, Stand> shut) {
            this.who = who;
            this.shut = shut;
            return this;
        }

        private void begin() {
            start = near(x, y, z, shut);
            if (start == null) done = true;
            else {
                costs.put(start, 0.0);
                open.add(new Node(start, 0, start.distance(goalX, goalZ)));
            }
        }

        /** True once the answer is known. */
        boolean advance(int steps) {
            if (done) return true;
            if (start == null) begin();
            for (int i = 0; !done && i < steps; i++) {
                var node = open.poll();
                if (node == null) {
                    done = true;
                    if (ring == null && closest != null && closest.distance(goalX, goalZ) <= Math.min(nearest, start.distance(goalX, goalZ)) - NEARER) end = closest;
                    break;
                }
                var at = node.at();
                if (costs.getOrDefault(at, Double.POSITIVE_INFINITY) < node.cost()) continue;
                boolean sky = overland && !roofed.contains(at);
                if (ring != null) {
                    if (node.estimate() >= total) {
                        done = true;
                        break;
                    }
                    if (sky && ring.past(at.x(), at.z())) {
                        double way = node.cost() + ring.way(at.x(), at.z(), (int) Math.floor(goalX), (int) Math.floor(goalZ));
                        if (way < total) {
                            total = way;
                            end = at;
                        }
                        continue;
                    }
                }
                if (sky && (closest == null || at.distance(goalX, goalZ) < closest.distance(goalX, goalZ)) && !(overland && stuck(at, goalX, goalZ))) closest = at;
                if (at.distance(goalX, goalZ) <= radius && (overland ? sky : Math.abs(at.y() - goalY) <= 1.5)) {
                    end = at;
                    done = true;
                    break;
                }
                for (var next : ground.getOrDefault(at, List.of())) {
                    if (!ground.containsKey(next)) continue;
                    double cost = node.cost() + Math.hypot(next.x() - at.x(), next.z() - at.z()) + Math.abs(next.y() - at.y()) * 0.5;
                    if (cost >= costs.getOrDefault(next, Double.POSITIVE_INFINITY) || overland && cost > ROUND) continue;
                    if (shut.test(at, next)) {
                        if (seen.size() < REPORTS) seen.add(new Step(at, next));
                        continue;
                    }
                    costs.put(next, cost);
                    previous.put(next, at);
                    open.add(new Node(next, cost, cost + next.distance(goalX, goalZ)));
                }
            }
            if (done) for (var step : seen) doubt(step, who);
            return done;
        }

        /** The way leads all the way there and not only nearer. */
        boolean arrives() { return end != null && end.distance(goalX, goalZ) <= radius; }

        /** The way, first stand first. Empty when no remembered path leads there. */
        List<Stand> route() {
            var route = new ArrayList<Stand>();
            for (var at = end; at != null; at = previous.get(at)) route.add(at);
            return route.reversed();
        }
    }

    Search search(double x, double y, double z, double goalX, double goalY, double goalZ, double radius) {
        return new Search(x, y, z, goalX, goalY, goalZ, radius, false, 0, null);
    }

    /** To a column, at any height where somebody stood under the open sky. When nobody has been there, to the place nearest to it,
     * unless the walk has been as near already: beside a ravine that would lead back and forth in front of it. Nor to a place from
     * which others found no way on. */
    Search overland(double x, double y, double z, double goalX, double goalZ, double radius, double nearest) {
        return new Search(x, y, z, goalX, y, goalZ, radius, true, nearest, null);
    }

    /** Out of a site on the side from which the rest of the way is shortest. */
    Search leaving(SiteRing ring, double x, double y, double z, double goalX, double goalZ) {
        return new Search(x, y, z, goalX, y, goalZ, 3, true, 0, ring);
    }
}
