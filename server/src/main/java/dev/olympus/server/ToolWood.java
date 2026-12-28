package dev.olympus.server;

import java.util.Collection;
import java.util.Map;

/**
 * Wood for the first pickaxe. A crew with empty packs sent five residents for stone at once, and each of them looked for a
 * tree of its own while others at the site had the logs in their packs.
 * The rules are pure and unit tested.
 */
final class ToolWood {
    private ToolWood() {}

    static final String PICK = "wooden_pickaxe", AXE = "wooden_axe", SHOVEL = "wooden_shovel";

    /** Boards for the head, for two sticks and for a bench. */
    private static final int HEAD = 3, HANDLE = 2, BENCH = 4;
    /** Logs that stay out of the wall until there is one, and the ticks after which the wall gets them all the same. */
    static final int KEPT = 3, HOLD = 600;

    /** Whether somebody makes one before anybody is sent for rock. For a few pieces only whoever goes for them makes one. */
    static boolean early(int rock) { return rock >= SupplyPlan.LEAST; }

    /**
     * How somebody without a pickaxe gets on whom the plan would send for rock: make one, leave that to a mate who has the wood
     * and nothing to do, take the wood from a pack here, or fell a tree.
     */
    enum Way { MAKE, MATE, GIFT, TREE }

    /**
     * Boards in a pack at the site come before any tree. At the lodge of the 25th eight went to the grove for a pickaxe each
     * while 173 boards lay in the packs of those who waited for their stone.
     * @param bench whether a crafting table stands in sight, @param free packs of those here without a pickaxe who have nothing to lay
     * @param here all other packs at the site
     */
    static Way way(Map<String, Integer> own, boolean bench, Collection<Map<String, Integer>> free, Collection<Map<String, Integer>> here) {
        int lacking = boards(own, bench);
        if (lacking == 0) return Way.MAKE;
        if (free.stream().anyMatch(pack -> boards(pack, false) == 0)) return Way.MATE;
        return here.stream().anyMatch(pack -> pack.entrySet().stream().anyMatch(e -> e.getValue() * worth(e.getKey()) >= lacking)) ? Way.GIFT : Way.TREE;
    }

    /** Boards that one of these is, whatever wood it is of. */
    static int worth(String item) { return item.endsWith("_planks") ? 1 : CraftPlan.logFamily(item) != null ? 4 : 0; }

    /** The pack without the logs that stay out of the wall. Whichever kind comes first by name is kept. */
    static Map<String, Integer> spare(Map<String, Integer> held) {
        var free = new java.util.TreeMap<>(held);
        int left = KEPT;
        for (var e : java.util.List.copyOf(free.entrySet())) {
            if (left == 0) break;
            if (CraftPlan.logFamily(e.getKey()) == null) continue;
            int kept = Math.min(left, e.getValue());
            left -= kept;
            if (kept == e.getValue()) free.remove(e.getKey());
            else free.put(e.getKey(), e.getValue() - kept);
        }
        return free;
    }

    /** Logs of any kind in this pack. */
    static int logs(Map<String, Integer> held) {
        int logs = 0;
        for (var e : held.entrySet()) if (CraftPlan.logFamily(e.getKey()) != null) logs += e.getValue();
        return logs;
    }

    /** Whether nobody gets this out of the ground without a pickaxe. */
    static boolean rock(String item) { return "pickaxe".equals(LoadTools.kind(item)); }

    /**
     * Whether somebody digs down to the rock by hand meanwhile. Only for a pit that a crew begins at once, only until the first pickaxe is there or
     * being made, and only when as many are out for the wood as there are pickaxes to make. No second hole for a few stones. Those who go in case one of them fails go after that. At the
     * cottage of the 25th 48 of 56 logs were left over, and the first stair was begun 1,000 ticks after the order.
     * @param rock stones that are still to be dug, @param begun stairs that somebody has gone for before
     */
    static boolean digs(boolean armed, int rock, int due, int out, int begun) {
        return !armed && early(rock) && begun < Math.min(StonePits.BEGUN, Math.ceilDiv(rock, StonePits.EACH)) && out >= Math.max(1, due);
    }

    /** Logs that this pack still lacks for a wooden pickaxe. */
    static int logs(Map<String, Integer> held, boolean bench) { return Math.ceilDiv(boards(held, bench), 4); }

    /**
     * Boards that this pack still lacks for a wooden pickaxe, with its logs counted as boards.
     * @param bench whether a crafting table stands in sight
     */
    static int boards(Map<String, Integer> held, boolean bench) { return boards(held, bench, HEAD, 2); }

    /**
     * The same with what turns the first three stones into a better one down in the pit: two sticks more and a bench to carry.
     * One digs a stone in 12 ticks and not in 23. Two boards are four sticks, so this only matters to whoever has used up some for an axe.
     */
    static int kit(Map<String, Integer> held) { return boards(held, false, HEAD, 4); }

    /**
     * The same with a shovel, which is one board and two sticks. Three logs pay for all of it. The stair to the first stone goes through five to
     * nine blocks of soil at four cells each, 15 ticks a cell by hand and 8 with a shovel.
     */
    static int outfit(Map<String, Integer> held) { return boards(held, false, HEAD + 1, 6); }

    /** Whether this pack also pays for a shovel at the bench of the pickaxe, and has none yet. */
    static boolean shovel(Map<String, Integer> held) { return outfit(held) == 0 && held.keySet().stream().noneMatch(item -> item.endsWith("_shovel")); }

    private static int boards(Map<String, Integer> held, boolean bench, int heads, int sticks) {
        int boards = whole(held, bench, heads, sticks);
        for (var e : held.entrySet()) boards -= e.getValue() * worth(e.getKey());
        return Math.max(0, boards);
    }

    /** Boards that go into the tool, whether the pack has them or not. */
    private static int whole(Map<String, Integer> held, boolean bench, int heads, int sticks) {
        return heads + HANDLE * handles(held, sticks) + (bench || held.containsKey("crafting_table") ? 0 : BENCH);
    }

    /** How often two boards become four sticks until there are so many. */
    private static int handles(Map<String, Integer> held, int sticks) { return Math.ceilDiv(Math.max(0, sticks - held.getOrDefault("stick", 0)), 4); }

    /** A hand takes 60 ticks for a log and the simplest axe 30. */
    private static final int SAVED = 30;
    /** Ticks for an axe at a bench that stands there, with a bench of one's own that is packed again, and for boards from a mate, both together. */
    private static final int THERE = 60, OWN = 110, GIFT = 200;
    /** An axe of stone takes 15 ticks less for a log than one of wood, and three stones are 20 ticks each out of a pit. */
    private static final int STONE = 15, STONES = 60;
    /** Ticks for a board: a quarter of a log, with the way to it. */
    private static final int BOARD = 10;

    /**
     * Whether an axe pays for itself on this load alone: from four logs on at a bench that stands there, from seven on with nothing
     * but logs in the pack, and from eleven on when a mate has to come with the boards.
     */
    static boolean axePays(int logs, Map<String, Integer> held, boolean bench, boolean gift) {
        return logs * SAVED > (bench ? THERE : OWN) + whole(held, bench, HEAD, 2) * BOARD + (gift ? GIFT : 0);
    }

    /**
     * Whether somebody with an axe of wood makes one of stone before so many logs. With the bench of the site in sight from nine logs on, and with one of
     * its own from sixteen on. The boards for it have to be boards already.
     */
    static boolean stoneAxe(int logs, Map<String, Integer> held, boolean bench) {
        int boards = (bench || held.containsKey("crafting_table") ? 0 : BENCH) + (held.getOrDefault("stick", 0) >= 2 ? 0 : HANDLE);
        int planks = 0;
        for (var e : held.entrySet()) if (e.getKey().endsWith("_planks")) planks += e.getValue();
        return held.getOrDefault("cobblestone", 0) >= 3 && planks >= boards && logs * STONE > (bench ? THERE : OWN) + boards * BOARD + STONES;
    }

    /**
     * Logs that somebody at the trees would cut with an axe made now: the rest of this load and those of the next way. In the first wave of a lodge
     * on the 25th six of sixteen cut all by hand, because the axe did not pay for the last six logs of twelve. Nobody makes one for the last log.
     */
    static int axeLogs(int logs, int ahead) { return logs < 2 ? logs : logs + ahead; }

    /** The pack without the wood for an axe at the bench of the site. Boards from a mate are not for the wall. */
    static Map<String, Integer> withoutAxe(Map<String, Integer> held) {
        var rest = new java.util.TreeMap<>(held);
        rest.computeIfPresent("stick", (id, count) -> count > 2 ? count - 2 : null);
        return FuelKeep.without(rest, whole(held, true, HEAD, 2));
    }

    /**
     * Boards that somebody with a wooden pickaxe still lacks for the bench and the two sticks of one of stone. At the bench of the site two logs
     * are a pickaxe and leave one board too few. Five of the first seven loads of a lodge on the 25th were cut at 27 ticks a stone for that and not at 17.
     */
    static int bench(Map<String, Integer> held) {
        int boards = benchWood(held);
        for (var e : held.entrySet()) boards -= e.getValue() * worth(e.getKey());
        return Math.max(0, boards);
    }

    private static int benchWood(Map<String, Integer> held) { return (held.containsKey("crafting_table") ? 0 : BENCH) + (held.getOrDefault("stick", 0) >= 2 ? 0 : HANDLE); }

    /** The pack without the bench and the two sticks for the pickaxe of stone, or the wood for them. They are not for the wall and not for a mate. */
    static Map<String, Integer> withoutKit(Map<String, Integer> held) {
        var rest = FuelKeep.without(held, benchWood(held));
        rest.computeIfPresent("crafting_table", (id, count) -> count > 1 ? count - 1 : null);
        rest.computeIfPresent("stick", (id, count) -> count > 2 ? count - 2 : null);
        return rest;
    }

    record Step(String recipe, int times) {}

    /**
     * The next craft from logs to a wooden pickaxe: all boards at once, the sticks, the bench, the tool. With enough wood it also
     * leaves {@link #kit} in the pack, and the wood for a {@link #shovel}. Null when wood is missing.
     * @param bench whether a crafting table stands in sight
     */
    static Step step(Map<String, Integer> held, boolean bench) { return step(held, bench, kit(held) == 0, shovel(held), PICK); }

    /** The same for an axe, which needs as much wood. */
    static Step axe(Map<String, Integer> held, boolean bench) { return step(held, bench, false, false, AXE); }

    private static Step step(Map<String, Integer> held, boolean bench, boolean kit, boolean shovel, String tool) {
        if (logs(held, bench) > 0) return null;
        int handles = handles(held, shovel ? 6 : kit ? 4 : 2);
        boolean table = bench && !kit || held.containsKey("crafting_table");
        int boards = HEAD + (shovel ? 1 : 0) + HANDLE * handles + (table ? 0 : BENCH);
        for (var e : held.entrySet()) if (e.getKey().endsWith("_planks")) boards -= e.getValue();
        if (boards > 0) return new Step("planks", Math.ceilDiv(boards, 4));
        return handles > 0 ? new Step("sticks", handles) : new Step(table ? tool : "crafting_table", 1);
    }
}
