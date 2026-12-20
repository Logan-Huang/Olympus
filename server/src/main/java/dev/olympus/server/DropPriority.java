package dev.olympus.server;

/** Priorities are for approaching a pile, not permission to take it. */
final class DropPriority {
    private DropPriority() {}
    static int value(String item, boolean meal) {
        if (item.startsWith("netherite_") || item.startsWith("diamond") || item.equals("ancient_debris")
                || item.equals("elytra") || item.equals("totem_of_undying")) return 12;
        if (item.endsWith("_pickaxe") || item.endsWith("_axe") || item.endsWith("_sword")
                || item.endsWith("_chestplate") || item.endsWith("_helmet") || item.endsWith("_leggings")
                || item.endsWith("_boots") || item.equals("shield") || item.equals("bow") || item.equals("crossbow")) return 10;
        if (meal || item.equals("water_bucket") || item.equals("bucket")) return 8;
        if (item.endsWith("_ingot") || item.startsWith("raw_") || item.endsWith("_log") || item.endsWith("_planks")
                || item.equals("coal") || item.equals("torch") || item.equals("crafting_table") || item.equals("furnace")
                || item.equals("arrow") || item.equals("emerald")) return 5;
        // Material has a priority, never a whitelist. Even seeds, blocks and
        // ordinary mob loot get a turn when the tools and meals are safe.
        return 1;
    }
}
