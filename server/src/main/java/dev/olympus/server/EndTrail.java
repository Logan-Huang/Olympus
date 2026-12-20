package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Where an agent has stood in the End and which blocks it placed itself. The way back is the same
 * cells in reverse: every one of them was stood on, and the agent's own blocks are still where it left them.
 */
final class EndTrail {
    static final int LIMIT = 4096;

    record Point(int x, int y, int z) {
        Point below() { return new Point(x, y - 1, z); }

        int manhattan(Point other) {
            return Math.abs(x - other.x) + Math.abs(y - other.y) + Math.abs(z - other.z);
        }
    }

    private final List<Point> stops = new ArrayList<>();
    private final Set<Point> own = new HashSet<>();
    private final Set<Point> floors = new HashSet<>();
    private Point arrival;
    private Point gateway;
    private int placed;
    private int recovered;

    void arrive(Point at) {
        arrival = at;
        stand(at);
    }

    Point arrival() { return arrival; }

    void gateway(Point at) { gateway = at; }

    Point gateway() { return gateway; }

    /** Record a standing cell. Returning to an earlier cell drops the loop between, so the way back stays short. */
    boolean stand(Point at) {
        if (!stops.isEmpty() && stops.getLast().equals(at)) return true;
        floors.add(at.below());
        int earlier = stops.lastIndexOf(at);
        if (earlier >= 0) {
            stops.subList(earlier + 1, stops.size()).clear();
            return true;
        }
        if (stops.size() >= LIMIT) return false;
        stops.add(at);
        return true;
    }

    void placed(Point block) {
        if (own.add(block)) placed++;
    }

    void removed(Point block) {
        floors.remove(block);
        if (own.remove(block)) recovered++;
    }

    /** A block the agent stood on and has not removed. It was seen solid when stood on. */
    boolean stoodOn(Point block) { return floors.contains(block); }

    boolean own(Point block) { return own.contains(block); }

    int placedCount() { return placed; }

    int recoveredCount() { return recovered; }

    int size() { return stops.size(); }

    Point last() { return stops.isEmpty() ? null : stops.getLast(); }

    /** Standing cells from the latest back to the arrival, excluding where the agent is now. */
    List<Point> back(Point now) {
        var route = new ArrayList<Point>();
        int start = stops.lastIndexOf(now);
        for (int i = (start >= 0 ? start : stops.size()) - 1; i >= 0; i--) route.add(stops.get(i));
        return route;
    }
}
