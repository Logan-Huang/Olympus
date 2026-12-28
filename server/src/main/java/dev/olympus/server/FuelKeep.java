package dev.olympus.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Wood that stays out of the wall for stones that the wall waits for. At a lodge of the 25th the packs at the site held 204 boards' worth 600 ticks
 * before the first sixty-four stones came up from the pit. Then all of it was laid, and three people with 125 stones walked to the trees.
 */
final class FuelKeep {
    private FuelKeep() {}

    /** @param raw pieces in it that the wall waits for, @param here whether it is at the site */
    record Pack<T>(T who, Map<String, Integer> held, int raw, boolean here) {}

    /**
     * How many boards' worth of wood each pack keeps. Those with stones light their own, and the fullest packs at the site keep what is missing
     * then, so that one gift is enough and all others lay what they have. One pass over the crew and one sort.
     * @param pieces that still have to burn for the house, no matter how many lie there
     * @param cold pieces that lie in the furnaces without wood
     */
    static <T> Map<T, Integer> keep(List<Pack<T>> packs, int pieces, int cold) {
        var kept = new HashMap<T, Integer>();
        int left = SmeltPlan.boards(cold);
        for (var pack : packs) {
            int raw = Math.min(pack.raw(), Math.max(0, pieces));
            pieces -= raw;
            int need = SmeltPlan.boards(Math.max(0, raw - pack.held().getOrDefault("coal", 0) * SmeltPlan.LEAST)), own = Math.min(need, wood(pack.held()));
            if (own > 0) kept.put(pack.who(), own);
            left += need - own;
        }
        for (var pack : packs.stream().filter(pack -> pack.here() && pack.raw() == 0).sorted((a, b) -> wood(b.held()) - wood(a.held())).toList()) {
            int part = Math.min(left, wood(pack.held()));
            if (part <= 0) break;
            kept.put(pack.who(), part);
            left -= part;
        }
        return kept;
    }

    /** Boards that the wood of a pack is worth. */
    static int wood(Map<String, Integer> held) { return held.entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum(); }

    /** The pack without so many boards' worth of wood, boards before logs. */
    static Map<String, Integer> without(Map<String, Integer> held, int boards) {
        var rest = new TreeMap<>(held);
        int left = boards;
        for (int worth : new int[] {1, 4}) for (var e : List.copyOf(rest.entrySet())) {
            if (left <= 0 || ToolWood.worth(e.getKey()) != worth) continue;
            int kept = Math.min(e.getValue(), Math.ceilDiv(left, worth));
            left -= kept * worth;
            if (kept == e.getValue()) rest.remove(e.getKey());
            else rest.put(e.getKey(), e.getValue() - kept);
        }
        return rest;
    }
}
