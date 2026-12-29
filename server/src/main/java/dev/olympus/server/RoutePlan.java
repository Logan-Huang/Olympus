package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Finds the way to one goal piece by piece, each from the end of the last, so that the feet never have to wait for it. An
 * ordinary walk plans with {@link LandRoute}: as far as the eyes see, over hills, and it remembers what it saw. Steps in a
 * mine, on a roof or beside lava keep to the short search of {@link NavigationRoute}. Pure.
 */
final class RoutePlan {
    /** One look at the ground from where the body stands, good for this tick only. */
    interface Ground {
        /** A column as seen from the height of the feet. */
        Surface at(Cell cell);
        /** A column for somebody who would step in from that height. */
        LandRoute.Look across(Cell cell, double from);
        double eyes();
        /** Whether somebody stands on this ground, or will by the time a runner gets there. */
        default boolean met(Cell cell, double y) { return false; }
        /** Whether anybody is near at all. */
        default boolean company() { return false; }
        /** See {@link LandRoute.Eyes#slopes}. */
        default boolean slopes(Cell cell, double from) { return false; }
        /** Whether nobody may dig a step out of this ground. */
        default boolean fixed(Cell cell, double y) { return false; }
        /** How much of this budget is left for one of many who plan in the same tick. */
        default int share(int budget) { return budget; }
        /** From here on in this tick whoever can be pushed aside without harm is no longer in the way. */
        default void press() {}
        /** Whether there is room in this tick for one more look all the way along a line. Otherwise the next tick will do. */
        default boolean far() { return true; }
    }

    /** Better five blocks further to an end of a wall that is seen than to where a gap might be. */
    private static final double VEILED = 5;

    private final double x, y, z, radius;
    private final LandRoute wide;
    private NavigationRoute near;
    private boolean searching, reached, barren, blind, busy;
    private Deque<Step> found = new ArrayDeque<>();

    /** @param y the height of the goal, NaN when any ground in its column will do */
    RoutePlan(double x, double y, double z, double radius, boolean wide) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.radius = radius;
        this.wide = wide ? new LandRoute(x, z, radius, y, NavigationRoute.verticalTolerance(radius), VEILED) : null;
    }

    boolean wide() { return wide != null; }
    boolean searching() { return searching; }
    /** A new tick, in which nothing has been searched yet. */
    void rest() { busy = false; }
    /** The search has taken its looks in this tick. */
    boolean busy() { return busy; }
    /** A piece is done and nobody has taken it yet. */
    boolean ready() { return !searching && !found.isEmpty(); }
    /** The last piece ends at the goal. */
    boolean reached() { return reached; }
    /** The last search found nothing that leads on. */
    boolean barren() { return barren; }

    /** The end of the last piece is too far off yet to see how it goes on from there. */
    boolean blind() { return blind; }

    void drop() {
        searching = reached = barren = blind = false;
        found = new ArrayDeque<>();
        near = null;
    }

    /** Something that moves may have been in the way. */
    void reconsider() { if (wide != null) wide.reconsider(); }

    /** Something that was seen stands farther on in the straight line. */
    boolean barred(double bx, double by, double bz, double ahead, boolean tried) { return wide != null && wide.barred(bx, by, bz, ahead, tried); }

    /** Seen to be shut, see {@link LandRoute#shut}. */
    boolean shut(Footpaths.Stand from, Footpaths.Stand to) { return wide != null && wide.shut(from, to); }

    /** The walk may go lower than when it looked. */
    void deepen(double lowest) { if (wide != null) wide.deepen(lowest); }

    boolean crowded() { return wide != null && wide.crowded(); }

    /** The way that was found turned out not to be open beside the body. */
    void doubt() { if (wide != null) wide.doubt(); }

    void begin(Cell from, Surface floor, Cell blocked) {
        searching = true;
        reached = barren = blind = false;
        if (wide != null) wide.begin(from, floor);
        else near = new NavigationRoute(from, floor, x, y, z, radius, blocked, Double.isNaN(y));
    }

    /** The floor at the end of the last piece, unknown when the next one has to wait until the body is nearer. */
    Surface floor(Step end) {
        if (wide != null) return wide.floor(end);
        var seen = near == null ? null : near.floor(end.cell());
        return seen == null ? Surface.UNKNOWN : seen;
    }

    /** @param budget cells to expand, at most four new looks each. True once the piece is ready. */
    boolean advance(double bx, double bz, Ground ground, int budget) {
        budget = ground.share(budget);
        if (!searching) return true;
        busy = true;
        if (wide == null) {
            boolean ready = false;
            for (int left = budget; !ready && left > 0; left -= NavigationRoute.EXPANSIONS_PER_TICK) ready = near.advance(ground::at, left);
            if (!ready) return false;
            found = near.path();
            reached = near.reached();
        } else {
            var eyes = new LandRoute.Eyes() {
                @Override public double distance(Cell cell) { return cell.distance(bx, bz); }
                @Override public double height() { return ground.eyes(); }
                @Override public boolean met(Cell cell, double y) { return ground.met(cell, y); }
                @Override public boolean company() { return ground.company(); }
                @Override public boolean slopes(Cell cell, double from) { return ground.slopes(cell, from); }
                @Override public boolean fixed(Cell cell, double y) { return ground.fixed(cell, y); }
                @Override public LandRoute.Look look(Cell cell, double from) { return dry(ground.across(cell, from), from); }
            };
            if (!wide.advance(eyes, 4 * budget)) return false;
            found = new ArrayDeque<>();
            for (var leg : wide.path()) found.add(leg.step());
            reached = wide.reached();
            blind = wide.blind();
            if (blind) found.clear();
        }
        searching = false;
        barren = found.isEmpty() && !reached && !blind;
        return true;
    }

    /** On foot, and down more than a block only where the goal is that low: nobody climbs back up there. */
    private LandRoute.Look dry(LandRoute.Look look, double from) {
        if (look.kind() == LandRoute.Kind.WATER) return LandRoute.Look.HAZARD;
        if (look.kind() == LandRoute.Kind.FLOOR && from - look.floor().y() > 1.01 && !(y <= look.floor().y() + 0.5)) return LandRoute.Look.GAP;
        return look;
    }

    /** Where the search is heading. Empty when that is not nearer than its start. */
    Deque<Step> lead() {
        if (!searching) return new ArrayDeque<>();
        if (wide == null) return near.lead();
        Deque<Step> path = new ArrayDeque<>();
        for (var leg : wide.lead()) path.add(leg.step());
        return path;
    }

    /** Hands over the piece that was found. */
    Deque<Step> take() {
        var path = found;
        found = new ArrayDeque<>();
        return path;
    }

    /** How far it still is from the end of the last piece, see {@link LandRoute#beyond}. */
    double beyond() { return wide == null ? 0 : wide.beyond(); }

    /** How long the whole way is from the start of the last piece, unseen ground counted as open. */
    double length() { return wide == null ? 0 : wide.estimate(); }
}
