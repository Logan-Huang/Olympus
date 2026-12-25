package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.HashMap;
import java.util.Map;

/**
 * What a runner has just seen of the ground some way ahead. A look costs six rays and more, and a line of nine blocks was
 * looked over afresh in every tick. Farther off than a run needs to stop, a look now holds for a few ticks. The ground
 * right ahead is always looked at anew. Pure.
 */
final class Glances {
    /** Nearer than this nothing is remembered. A run stops within two thirds of a block, the width of the body included. */
    static final double FRESH = 1.75;
    /** A look holds three to five ticks, so that not all of them run out at once. A runner gets 1.4 blocks on in that time. */
    private static final int LEAST = 3, SPREAD = 3;
    private static final int ROOM = 256;

    private record Glance(Surface surface, double from, int until) {}

    private final Map<Cell, Glance> seen = new HashMap<>();

    /**
     * @param distance from the feet to the middle of the cell
     * @param from the height the feet are at. From another one the same column looks different.
     * @return null when it has to be looked at
     */
    Surface recall(Cell cell, double distance, double from, int now) {
        if (distance < FRESH) return null;
        var glance = seen.get(cell);
        return glance == null || glance.from != from || now >= glance.until || glance.until - now > LEAST + SPREAD ? null : glance.surface;
    }

    void keep(Cell cell, Surface surface, double from, int now) {
        if (seen.size() >= ROOM) seen.clear();
        seen.put(cell, new Glance(surface, from, now + LEAST + Math.floorMod(cell.x() * 31 + cell.z() * 17, SPREAD)));
    }

    void clear() { seen.clear(); }
}
