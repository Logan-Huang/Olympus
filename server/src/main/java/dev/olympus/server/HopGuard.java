package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Remember repeated attempts at one step across navigator resets. Give a different
 * approach a chance before exhausting the whole spot's budget. Server thread only,
 * one entry per player at most.
 */
final class HopGuard {
    /** Takeoffs allowed from one spot before the step is reported as stuck. */
    static final int LIMIT = 4;
    /** Ticks without a takeoff there after which the spot is tried afresh. */
    static final int WINDOW = 200;
    private static final double SPOT = 0.6;
    private static final int AIRTIME = 8;

    enum Verdict { JUMP, LAST, WAIT, BLOCKED }

    private record Hop(double x, double y, double z, int count, int tick, Cell landing, int consecutive) {}
    private final Map<UUID, Hop> hops = new HashMap<>();

    /** Check only on the ground. A real climb or leaving the spot clears the misses. */
    Cell missed(UUID player, double x, double y, double z, int tick) {
        var hop = here(player, x, y, z, tick);
        return hop != null && hop.consecutive >= 2 && tick - hop.tick >= AIRTIME ? hop.landing : null;
    }

    private Hop here(UUID player, double x, double y, double z, int tick) {
        var hop = hops.get(player);
        if (hop != null && (tick - hop.tick > WINDOW || tick - hop.tick < 0
                || Math.abs(hop.y - y) > 0.1 || Math.abs(hop.x - x) > SPOT || Math.abs(hop.z - z) > SPOT)) {
            hops.remove(player);
            return null;
        }
        return hop;
    }

    Verdict takeoff(UUID player, double x, double y, double z, Cell landing, int tick, boolean grounded, int limit) {
        if (!grounded) return Verdict.WAIT;
        var hop = here(player, x, y, z, tick);
        if (hop == null) hop = new Hop(x, y, z, 0, tick - AIRTIME, landing, 0);
        if (hop.count >= limit) return Verdict.BLOCKED;
        if (tick - hop.tick < AIRTIME) return Verdict.WAIT;
        hop = new Hop(hop.x, hop.y, hop.z, hop.count + 1, tick, landing,
                landing.equals(hop.landing) ? hop.consecutive + 1 : 1);
        hops.put(player, hop);
        return hop.count >= limit ? Verdict.LAST : Verdict.JUMP;
    }
}
