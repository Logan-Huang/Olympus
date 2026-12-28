package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;

/**
 * Stairs, slabs, doors and whatever else a bench makes of wood for a house: one person makes all that the wall lacks of a kind, in one visit and before the first cell for
 * it is free. At the lodge r1-n103-idle 36 stairs were due from the first tick. Five people made four to twelve each, one after the other from tick 2,859 to 4,250, out of the few
 * boards that each had left, while somebody with 63 logs laid boards. Up to 27 cells stood free for them, and seven of the last fifteen blocks waited 380 to 600 ticks for one.
 * Pure, unit tested.
 */
final class ShapesFirst {
    /** Ticks for which nobody else begins with a kind when somebody here has the wood for all of it. Counted once for each kind. */
    static final int WAITS = 100;

    private ShapesFirst() {}

    /**
     * Whether the packs of the whole crew are known. At the 246 blocks of resume-a somebody made three fences, three ladders and four stairs in the first tick though the others
     * had them already, and the wall lacked four logs at the end. One who never gets a turn holds this up for no longer than {@link #WAITS}.
     * @param silent members who have had no turn yet, @param ticks since the crew began here
     */
    static boolean heard(int silent, int ticks) { return silent == 0 || ticks > WAITS; }

    /** What of a pack goes to the bench: all but the boards for which a cell is free. Those lie in the wall sooner than anybody makes something of them. */
    static Map<String, Integer> bench(Map<String, Integer> held, Map<String, Integer> free) {
        var bench = new HashMap<>(held);
        bench.replaceAll((item, count) -> item.endsWith("_planks") ? Math.max(0, count - free.getOrDefault(item, 0)) : count);
        bench.values().removeIf(count -> count <= 0);
        return bench;
    }

    /** The wood in that, in boards. */
    static int wood(Map<String, Integer> bench) { return bench.entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum(); }

    /**
     * How many of a kind somebody makes now. Whoever has the wood for all of them does. Where nobody has, the one with the most wood begins once a cell waits for it.
     * @param due pieces that the house lacks and that nobody has or makes, @param own so many of them this pack pays for, @param wood what is in it,
     * @param most what is in the best of the other packs at the site, @param open a cell for it is free
     */
    static int makes(int due, int own, int wood, int most, boolean open) {
        if (due <= 0 || own <= 0) return 0;
        return own >= due ? due : open && wood >= most ? own : 0;
    }
}
