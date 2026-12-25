package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;

/**
 * Ticks that this crew needs for one piece of a raw material on this ground, the way and the search included. What the code assumes
 * holds until ten loads are in. Pure, unit tested.
 */
final class GatherPace {
    /** Loads before the crew's own time counts, and the least and the most that it may be of the assumed one. */
    static final int LOADS = 10;
    private static final double LEAST = 0.5, MOST = 3;
    private static final class Sum { int loads; long pieces, ticks; }
    private final Map<String, Sum> sums = new HashMap<>();

    /** One who came back. The time of whoever has found nothing is part of the price as well. */
    void load(String item, int pieces, int ticks) {
        var sum = sums.computeIfAbsent(kind(item), k -> new Sum());
        if (pieces > 0) sum.loads++;
        sum.pieces += Math.max(0, pieces);
        sum.ticks += Math.max(0, ticks);
    }

    double ticks(String item) {
        int assumed = SchematicMaterials.gatherTicks(item);
        var sum = sums.get(kind(item));
        return sum == null || sum.loads < LOADS ? assumed : Math.clamp((double) sum.ticks / sum.pieces, LEAST * assumed, MOST * assumed);
    }

    /** One tree is like another. */
    private static String kind(String item) { return HouseEnvelope.log(item) ? "log" : item; }
}
