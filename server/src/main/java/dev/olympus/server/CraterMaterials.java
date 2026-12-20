package dev.olympus.server;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure choice of fill for one blast cell. Names are vanilla block and item paths.
 * Only natural ground qualifies. A structure, plant, light or ore is never refilled here. */
final class CraterMaterials {
    enum Family { SOIL, SAND, RED_SAND, GRAVEL, STONE, DEEPSLATE, SANDSTONE, RED_SANDSTONE, CLAY, SNOW, MUD, TERRACOTTA }

    private CraterMaterials() {}

    private static final List<String> SOIL = List.of("dirt", "coarse_dirt", "rooted_dirt");
    private static final List<String> STONE = List.of("cobblestone", "andesite", "diorite", "granite", "tuff", "stone",
            "mossy_cobblestone", "calcite");
    private static final List<String> SLATE = List.of("cobbled_deepslate", "deepslate", "tuff");
    // Anything below the restored surface. Never a gravity block over air.
    private static final List<String> BURIED = List.of("dirt", "coarse_dirt", "rooted_dirt", "cobblestone",
            "cobbled_deepslate", "andesite", "diorite", "granite", "tuff", "stone", "deepslate", "sandstone",
            "red_sandstone", "gravel", "sand", "red_sand");
    private static final Set<String> GRAVITY = Set.of("sand", "red_sand", "gravel");
    // Only these may be placed back as themselves. Grass, paths and farmland come back as dirt.
    private static final Set<String> OWNABLE = Set.of("dirt", "coarse_dirt", "rooted_dirt", "podzol", "mycelium",
            "moss_block", "pale_moss_block", "grass_block", "sand", "red_sand", "gravel", "stone", "cobblestone",
            "mossy_cobblestone", "andesite", "diorite", "granite", "tuff", "calcite", "deepslate", "cobbled_deepslate",
            "sandstone", "red_sandstone", "clay", "snow_block", "mud", "terracotta");
    private static final Map<String, Integer> RESERVE = Map.of("cobblestone", 3, "dirt", 2);

    static Family family(String block) {
        if (block == null) return null;
        switch (block) {
            case "grass_block", "dirt", "coarse_dirt", "podzol", "mycelium", "rooted_dirt", "dirt_path", "farmland",
                 "moss_block", "pale_moss_block" -> { return Family.SOIL; }
            case "sand", "suspicious_sand" -> { return Family.SAND; }
            case "red_sand" -> { return Family.RED_SAND; }
            case "gravel", "suspicious_gravel" -> { return Family.GRAVEL; }
            case "stone", "cobblestone", "mossy_cobblestone", "andesite", "diorite", "granite", "tuff", "calcite",
                 "coal_ore", "iron_ore", "copper_ore", "gold_ore", "redstone_ore", "lapis_ore", "diamond_ore",
                 "emerald_ore" -> { return Family.STONE; }
            case "deepslate", "cobbled_deepslate", "deepslate_coal_ore", "deepslate_iron_ore", "deepslate_copper_ore",
                 "deepslate_gold_ore", "deepslate_redstone_ore", "deepslate_lapis_ore", "deepslate_diamond_ore",
                 "deepslate_emerald_ore" -> { return Family.DEEPSLATE; }
            case "sandstone" -> { return Family.SANDSTONE; }
            case "red_sandstone" -> { return Family.RED_SANDSTONE; }
            case "clay" -> { return Family.CLAY; }
            case "snow_block" -> { return Family.SNOW; }
            case "mud" -> { return Family.MUD; }
            default -> {
                return block.equals("terracotta") || block.endsWith("_terracotta") && !block.endsWith("glazed_terracotta")
                        ? Family.TERRACOTTA : null;
            }
        }
    }

    static boolean natural(String block) { return family(block) != null; }

    static boolean gravity(String item) { return GRAVITY.contains(item); }

    /** Every item this job may ever place. All are plain full blocks. */
    static Set<String> placeable() {
        var all = new LinkedHashSet<String>(OWNABLE);
        all.addAll(BURIED);
        return Set.copyOf(all);
    }

    static List<String> fills(String before, boolean top, boolean raised) { return fills(before, top, raised, true); }

    /** Ordered preference. The original block comes first when it can be carried, then the same
     * layer. Only once no more of that layer can be found may a buried cell take any ordinary
     * fill, and a bare stone or sand top take soil. Above the blast's own footing (a bank, a wall
     * or a pillar) only the same family ever fits. */
    static List<String> fills(String before, boolean top, boolean raised, boolean fallback) {
        var family = family(before);
        if (family == null) return List.of();
        var order = new LinkedHashSet<String>();
        String original = before.startsWith("suspicious_") ? before.substring("suspicious_".length()) : before;
        if (OWNABLE.contains(original)) order.add(original);
        switch (family) {
            case SOIL -> order.addAll(SOIL);
            case SAND -> order.addAll(List.of("sand", "red_sand", "sandstone"));
            case RED_SAND -> order.addAll(List.of("red_sand", "sand", "red_sandstone"));
            case GRAVEL -> { order.add("gravel"); order.addAll(STONE); }
            case STONE -> { order.addAll(STONE); order.addAll(SLATE); }
            case DEEPSLATE -> { order.addAll(SLATE); order.addAll(STONE); }
            case SANDSTONE -> { order.addAll(List.of("sandstone", "sand")); order.addAll(STONE); }
            case RED_SANDSTONE -> { order.addAll(List.of("red_sandstone", "red_sand")); order.addAll(STONE); }
            case CLAY, SNOW, MUD -> order.addAll(SOIL);
            case TERRACOTTA -> { order.add("terracotta"); order.addAll(List.of("red_sandstone", "red_sand")); }
        }
        if (raised || !fallback) return List.copyOf(order);
        // A bare stone or sand top is still better as walkable soil than as a pit.
        if (top && family != Family.SOIL) order.addAll(SOIL);
        if (!top) order.addAll(BURIED);
        return List.copyOf(order);
    }

    /** Keep a few blocks brought from elsewhere for tools and emergency climbs. Drops found on the job are spendable. */
    static int spendable(String item, int count, int broughtAtStart) {
        int keep = Math.min(Math.max(broughtAtStart, 0), RESERVE.getOrDefault(item, 0));
        return Math.max(0, count - keep);
    }

    /** Choose the first fill that is owned and stable. In fallback, buried soil cells leave the
     * carried soil for the visible top when there is not enough for both. */
    static String choose(String before, boolean top, boolean raised, boolean supported,
                         Map<String, Integer> spendable, int soilForTops, boolean fallback) {
        var order = new ArrayList<>(fills(before, top, raised, fallback));
        if (fallback && !top && family(before) == Family.SOIL) {
            int soil = 0;
            for (var item : SOIL) soil += spendable.getOrDefault(item, 0);
            if (soil <= soilForTops) {
                // Move soil behind every other ordinary fill but keep it as a last resort.
                order.removeAll(SOIL);
                order.addAll(SOIL);
            }
        }
        for (var item : order) {
            if (spendable.getOrDefault(item, 0) <= 0 || !supported && gravity(item)) continue;
            return item;
        }
        return null;
    }

    static boolean soil(String item) { return SOIL.contains(item); }

    /** A surface restored as dirt can be finished with a normal tool use. */
    static String finish(String before) {
        return switch (before) {
            case "dirt_path" -> "shovel";
            case "farmland" -> "hoe";
            default -> null;
        };
    }
}
