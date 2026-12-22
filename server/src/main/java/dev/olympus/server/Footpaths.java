package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;

/**
 * Ground the crew has walked on: the places its members stood and the steps they took between them. When the
 * straight way home ends at a cliff, the way someone came still leads back. Holds only what a member did, never
 * looks at the world, and forgets the oldest ground first. Pure.
 */
final class Footpaths {
    static final int MAX = 30_000;
    /** A running jump lands this far from where it began. */
    private static final int STRIDE = 5;
    private static final int LINKS = 12;

    record Stand(int x, int y, int z) {
        double distance(double px, double pz) { return Math.hypot(x + 0.5 - px, z + 0.5 - pz); }
    }

    private final int max;
    private final LinkedHashMap<Stand, List<Stand>> ground = new LinkedHashMap<>();
    private final Map<UUID, Stand> last = new HashMap<>();

    Footpaths() { this(MAX); }
    Footpaths(int max) { this.max = max; }

    int size() { return ground.size(); }

    /** A member stands here, feet at {@code y}. Call only with solid ground underfoot. */
    void step(UUID who, int x, int y, int z) {
        var here = new Stand(x, y, z);
        var from = last.put(who, here);
        if (here.equals(from)) return;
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
                oldest.next();
                oldest.remove();
            }
        }
    }

    private void link(Stand from, Stand to) {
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

    /** The remembered stand nearest to a body, or null when nobody walked within three blocks of it. */
    private Stand near(double x, double y, double z) {
        Stand best = null;
        double score = 3;
        for (var stand : ground.keySet()) {
            if (Math.abs(stand.y() - y) > 1.01) continue;
            double d = stand.distance(x, z) + Math.abs(stand.y() - y);
            if (d < score) {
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
        private final Stand start;
        private final Map<Stand, Double> costs = new HashMap<>();
        private final Map<Stand, Stand> previous = new HashMap<>();
        private final PriorityQueue<Node> open = new PriorityQueue<>(java.util.Comparator.comparingDouble(Node::estimate));
        private Stand end;
        private boolean done;

        private Search(double x, double y, double z, double goalX, double goalY, double goalZ, double radius) {
            this.goalX = goalX;
            this.goalY = goalY;
            this.goalZ = goalZ;
            this.radius = radius;
            start = near(x, y, z);
            if (start == null) done = true;
            else {
                costs.put(start, 0.0);
                open.add(new Node(start, 0, start.distance(goalX, goalZ)));
            }
        }

        /** True once the answer is known. */
        boolean advance(int steps) {
            for (int i = 0; !done && i < steps; i++) {
                var node = open.poll();
                if (node == null) {
                    done = true;
                    break;
                }
                var at = node.at();
                if (costs.getOrDefault(at, Double.POSITIVE_INFINITY) < node.cost()) continue;
                if (at.distance(goalX, goalZ) <= radius && Math.abs(at.y() - goalY) <= 1.5) {
                    end = at;
                    done = true;
                    break;
                }
                for (var next : ground.getOrDefault(at, List.of())) {
                    if (!ground.containsKey(next)) continue;
                    double cost = node.cost() + Math.hypot(next.x() - at.x(), next.z() - at.z()) + Math.abs(next.y() - at.y()) * 0.5;
                    if (cost >= costs.getOrDefault(next, Double.POSITIVE_INFINITY)) continue;
                    costs.put(next, cost);
                    previous.put(next, at);
                    open.add(new Node(next, cost, cost + next.distance(goalX, goalZ)));
                }
            }
            return done;
        }

        /** The way, first stand first. Empty when no remembered path leads there. */
        List<Stand> route() {
            var route = new ArrayList<Stand>();
            for (var at = end; at != null; at = previous.get(at)) route.add(at);
            return route.reversed();
        }
    }

    Search search(double x, double y, double z, double goalX, double goalY, double goalZ, double radius) {
        return new Search(x, y, z, goalX, goalY, goalZ, radius);
    }
}
