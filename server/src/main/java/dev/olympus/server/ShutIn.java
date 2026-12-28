package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

/**
 * Whether a builder has no way on foot out of the few places round it, or has only not looked round yet. One look round takes 75 ticks,
 * and what the crew has read of its yard counts for forty more. On the first ticks of a house in an open field a builder knew six places.
 * That passed for a ledge, nobody counted on its pack, and a mate sawed seven logs of the house into the boards that were in there. So it
 * takes a later look from the same places that comes to no more. Pure.
 */
final class ShutIn {
    static final int LOOK = SchematicSight.ROUND + YardMemo.AGE;
    private final int most;
    /** Where and when the first of the looks was that came to a few places only, and when the last one was. */
    private Cell from;
    private int first, last;

    /** @param most so many places are still a few */
    ShutIn(int most) { this.most = most; }

    void looked(SiteWays ways, Cell here, int now) {
        if (!ways.whole() || ways.places() > most) {
            from = null;
            return;
        }
        // Somewhere else it begins anew.
        if (from == null || ways.to(from.x(), from.y(), from.z()) == null) {
            from = here;
            first = now;
        }
        last = now;
    }

    boolean sure() { return from != null && last - first >= LOOK; }
}
