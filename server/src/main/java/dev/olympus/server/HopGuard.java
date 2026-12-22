package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Step-up jumps that keep landing where they took off. The bob up and down resets a
 * navigator's stall timer, and callers replace or reset their navigator on each retry,
 * so the count is kept per player and per takeoff spot. Server thread only; one
 * entry per player who has ever stepped up.
 */
final class HopGuard {
    /** Takeoffs allowed from one spot before the step is reported as stuck. */
    static final int LIMIT = 4;
    /** Ticks without a takeoff there after which the spot is tried afresh. */
    static final int WINDOW = 200;
    private static final double SPOT = 0.6;
    private static final int AIRTIME = 8;

    enum Verdict { JUMP, LAST, BLOCKED }

    private record Hop(double x, double z, int count, int tick) {}
    private final Map<UUID, Hop> hops = new HashMap<>();

    /** Called each tick a step-up jump is wanted. A takeoff counts only from the ground. */
    Verdict takeoff(UUID player, double x, double z, int tick, boolean grounded) {
        return takeoff(player, x, z, tick, grounded, LIMIT);
    }

    Verdict takeoff(UUID player, double x, double z, int tick, boolean grounded, int limit) {
        var hop = hops.get(player);
        if (hop == null || tick - hop.tick() > WINDOW || Math.abs(hop.x() - x) > SPOT || Math.abs(hop.z() - z) > SPOT)
            hop = new Hop(x, z, 0, tick - AIRTIME);
        if (hop.count() >= limit) {
            hops.put(player, hop);
            return Verdict.BLOCKED;
        }
        if (grounded && tick - hop.tick() >= AIRTIME) hop = new Hop(hop.x(), hop.z(), hop.count() + 1, tick);
        hops.put(player, hop);
        return hop.count() >= limit ? Verdict.LAST : Verdict.JUMP;
    }
}
