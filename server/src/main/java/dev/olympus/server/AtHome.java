package dev.olympus.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What lies ready in the houses of the crew for a site, as {@link SupplyPlan} counts it beside the packs. The trips to the trees went by the packs alone: at a lodge
 * of the 26th three were out for 205 of the last 208 logs, 361 lay in the box, and six more left for the trees, 3,700 ticks for fifty logs. Pure, unit tested.
 * @param due what visitors still bring, @param left what lies there and nobody is out for
 */
record AtHome(Map<String, Integer> due, Map<String, Integer> left) {
    static final AtHome NONE = new AtHome(Map.of(), Map.of());
    /** Ticks for a log at the tree: the fastest tenth of 695 trips for two dozen took 46 with the way. And for a block of the way there and back, and at the door and the box. */
    static final int FELL = 40, WAY = 8, DOOR = 100;

    /** Somebody who is out for the store. @param due what is still to come out of the boxes, @param stuck gets no nearer to them */
    record Visitor(Map<String, Integer> due, boolean stuck) {}

    /**
     * What those bring who get on, and what is left for the next one. A load whose carrier is stuck still lies in the box, and it counts there and not on the way as well:
     * twice the same 64 bricks would have been all that 128 cells wait for. @param there all that lies in the houses
     */
    static AtHome of(Map<String, Integer> there, List<Visitor> visitors) {
        var due = new HashMap<String, Integer>();
        for (var visitor : visitors) if (!visitor.stuck()) visitor.due().forEach((item, count) -> due.merge(item, count, Integer::sum));
        var left = new HashMap<>(there);
        left.replaceAll((item, count) -> count - due.getOrDefault(item, 0));
        left.values().removeIf(count -> count <= 0);
        return new AtHome(due, left);
    }

    /** The same while nobody gets into the houses. */
    AtHome shut() { return new AtHome(due, Map.of()); }

    boolean none() { return due.isEmpty() && left.isEmpty(); }

    /** What nobody has to gather any more. */
    Map<String, Integer> covers() {
        var covers = new HashMap<>(left);
        due.forEach((item, count) -> covers.merge(item, count, Integer::sum));
        return covers;
    }

    /**
     * Whether so many logs are less work out of a box than from the trees: a stack in one walk there, and four trees in one here.
     * @param way blocks from the site to the box, @param tree blocks to the nearest one of this wood that somebody has seen, or null
     */
    static boolean nearer(int logs, int way, Integer tree) {
        return tree == null || Math.ceilDiv(logs, HouseStock.STACK) * (DOOR + WAY * way) <= FELL * logs + Math.ceilDiv(logs, 4 * SupplyPlan.TREE) * WAY * tree;
    }
}
