package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The shore that a swimmer makes for: the nearest place just over the water where one of the crew has stood. When it comes no nearer, the next one that lies
 * somewhere else. Asks once for each of them and not every tick. Pure.
 */
final class Shoreward {
    static final double FAR = 96;
    /** Ticks without coming nearer, places that are tried, and blocks around one that are no better. */
    private static final int PATIENCE = 80, MOST = 8;
    private static final double BESIDE = 8;

    interface Known { Footpaths.Stand nearest(double x, double z, Predicate<Footpaths.Stand> not); }

    private final Known known;
    private final List<Footpaths.Stand> tried = new ArrayList<>();
    private Footpaths.Stand shore;
    private boolean none;
    private double best;
    private int still;

    Shoreward(Known known) { this.known = known; }

    /** Once a tick. Null when the crew knows none, or none of them could be reached. */
    Footpaths.Stand toward(double x, double z) {
        if (shore != null) {
            double left = shore.distance(x, z);
            if (left < best - 0.5) {
                best = left;
                still = 0;
            } else if (++still > PATIENCE) shore = null;
        }
        if (shore == null && !none) {
            shore = tried.size() < MOST ? known.nearest(x, z, at -> tried.stream().anyMatch(old -> Math.hypot(old.x() - at.x(), old.z() - at.z()) < BESIDE)) : null;
            none = shore == null;
            if (none) return null;
            tried.add(shore);
            best = shore.distance(x, z);
            still = 0;
        }
        return shore;
    }
}
