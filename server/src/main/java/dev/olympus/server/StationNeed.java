package dev.olympus.server;

import java.util.Map;

/** Which station the next step toward a building material needs, judged from the item and the pack alone. Pure. */
enum StationNeed {
    NONE, FURNACE, TABLE;

    /** @param tableCraft whether the pack already pays for a recipe of this item that needs a table */
    static StationNeed of(String item, Map<String, Integer> held, boolean tableCraft) {
        if (item.equals("glass") || item.equals("stone") || item.equals("charcoal") || FieldMaterials.input(item) != null) return FURNACE;
        if (tableCraft) return TABLE;
        // Both are cut from something that has to be smelted first.
        if (item.startsWith("stone_brick") && !held.containsKey("stone") && !held.containsKey("stone_bricks")
                || item.equals("glass_pane") && held.getOrDefault("glass", 0) < 6) return FURNACE;
        return NONE;
    }
}
