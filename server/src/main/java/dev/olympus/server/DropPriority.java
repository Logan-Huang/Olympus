package dev.olympus.server;

/** Priorities are for approaching a pile, not permission to take it. */
final class DropPriority {
    private DropPriority() {}
    static boolean interruptsMining(String item, boolean meal) {
        return value(item, meal) >= 5;
    }
    /** Gear that takes a mine to replace, unlike wood, stone and food. */
    static boolean hardWon(String item) {
        return item.startsWith("iron_") || item.equals("raw_iron") || item.equals("shield") || value(item, false) >= 12
                || value(item, false) == 10 && !item.startsWith("wooden_") && !item.startsWith("stone_");
    }

    /** Whether to go back for the drops now. Close by it is always worth it, in the dark only with a guard up or for good gear. */
    static boolean setOut(boolean dark, boolean guarded, boolean hardWon, double distance) {
        return !dark || guarded || hardWon || distance <= 24;
    }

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
        // Favor loose enchanting supplies over rubble, without interrupting a mine shift.
        if (item.equals("obsidian") || item.equals("lapis_lazuli") || item.equals("lapis_block")) return 4;
        // Material has a priority, never a whitelist. Even seeds, blocks and
        // ordinary mob loot get a turn when the tools and meals are safe.
        return 1;
    }
}
