package dev.olympus.server;

import java.util.Map;
import java.util.function.Predicate;

/**
 * Whether somebody lays blocks before clearing the next piece of ground. The ground came first, and only finished blocks within reach went
 * in on the way. At a lodge of the 25th thirty places of the floor were free from tick 400 to 2,800, and the diggers beside them had up to
 * 61 logs in the packs, four boards each. A board in its place takes five ticks and a cell of sand twenty.
 */
final class LayFirst {
    /** Free places for each one who lays. With fewer it is a walk for a handful of clicks. */
    static final int PLACES = 12;

    private LayFirst() {}

    /** Earth goes in after the ground is gone, and nearly everybody has some of it. What only dresses the house waits as well. */
    static boolean counts(String item) { return !item.equals("dirt") && !item.equals("grass_block") && !Trim.late(item); }

    /**
     * @param places blocks that could go in at this moment, by item, @param pays whether this pack has the item or can be made into it
     * @param laying others who are laying
     */
    static boolean goes(Map<String, Integer> places, Predicate<String> pays, int laying) {
        int due = PLACES * (laying + 1), sum = 0;
        if (places.values().stream().mapToInt(count -> count).sum() < due) return false;
        for (var e : places.entrySet()) if (pays.test(e.getKey()) && (sum += e.getValue()) >= due) return true;
        return false;
    }
}
