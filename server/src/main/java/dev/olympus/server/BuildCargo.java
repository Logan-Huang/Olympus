package dev.olympus.server;

import java.util.List;
import java.util.Set;

/** One complete, ordinary stack available for a crew chest. */
record BuildCargo(String item, int count) {
    static final int SLOTS = 5;
    static final Set<String> RESERVED = Set.of("andesite", "granite", "tuff", "dirt");
    private static final List<String> BULK = List.of("cobblestone", "leaf_litter", "gravel", "dirt",
            "andesite", "granite", "tuff");

    /** Chest menus list the three inventory rows before the hotbar. Match
     * Transfer's first source so even a partial stack actually frees a slot.
     * Always retain deepslate and diorite, including ingredients for cut stone. */
    static BuildCargo next(List<CraftPlan.Stack> pack, Set<String> needed) {
        if (pack.size() != 36) return null;
        var totals = StorageLedger.totals(pack);
        for (var id : BULK) {
            int held = totals.getOrDefault(id, 0);
            if (held == 0) continue;
            int keep = switch (id) {
                case "cobblestone" -> 64;
                case "dirt" -> needed.contains(id) ? 64 : 24;
                default -> needed.contains(id) || needed.contains("polished_" + id) ? held : 0;
            };
            if (held <= keep) continue;
            for (int i = 0; i < pack.size(); i++) {
                var stack = pack.get((i + 9) % pack.size());
                if (!stack.id().equals(id)) continue;
                if (held - stack.count() >= keep) return new BuildCargo(id, stack.count());
                break;
            }
        }
        return null;
    }
}
