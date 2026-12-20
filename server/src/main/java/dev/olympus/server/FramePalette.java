package dev.olympus.server;

import java.util.Set;

/** Vanilla full cubes and simple joinery with no inventories, gravity, ticking effects or block data. */
final class FramePalette {
    private static final Set<String> SOLIDS = Set.of("stone", "cobblestone", "mossy_cobblestone", "smooth_stone",
            "stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks", "chiseled_stone_bricks", "bricks",
            "andesite", "polished_andesite", "granite", "polished_granite", "diorite", "polished_diorite",
            "cobbled_deepslate", "polished_deepslate", "deepslate_bricks", "deepslate_tiles",
            "sandstone", "smooth_sandstone", "cut_sandstone", "red_sandstone", "smooth_red_sandstone",
            "blackstone", "polished_blackstone", "polished_blackstone_bricks", "nether_bricks", "red_nether_bricks",
            "quartz_block", "smooth_quartz", "quartz_bricks", "terracotta", "packed_mud", "mud_bricks");
    private static final Set<String> CUT = Set.of("stone", "cobblestone", "mossy_cobblestone", "stone_brick",
            "mossy_stone_brick", "brick", "andesite", "polished_andesite", "granite", "polished_granite",
            "diorite", "polished_diorite", "cobbled_deepslate", "polished_deepslate", "deepslate_brick",
            "deepslate_tile", "sandstone", "smooth_sandstone", "red_sandstone", "smooth_red_sandstone",
            "blackstone", "polished_blackstone", "polished_blackstone_brick", "nether_brick", "red_nether_brick",
            "quartz", "smooth_quartz", "mud_brick", "tuff", "polished_tuff", "tuff_brick",
            "prismarine", "dark_prismarine", "prismarine_brick", "resin_brick", "end_stone_brick",
            "cut_copper", "exposed_cut_copper", "weathered_cut_copper", "oxidized_cut_copper","purpur",
            "waxed_cut_copper","waxed_exposed_cut_copper","waxed_weathered_cut_copper","waxed_oxidized_cut_copper");
    private static final Set<String> COLORS = Set.of("white", "orange", "magenta", "light_blue", "yellow", "lime",
            "pink", "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    private FramePalette() {}

    static boolean panel(String id) {
        return HouseEnvelope.family(id, "_planks") || SOLIDS.contains(id)
                || colored(id, "_terracotta") || colored(id, "_concrete");
    }

    static boolean post(String id) { return CraftPlan.logFamily(id) != null; }
    static boolean pane(String id) { return id.equals("glass_pane") || colored(id, "_stained_glass_pane"); }
    static boolean window(String id) {
        return HouseEnvelope.family(id, "_fence") || pane(id) || id.equals("glass")
                || id.equals("tinted_glass") || colored(id, "_stained_glass");
    }
    static boolean stair(String id) { return cut(id, "_stairs"); }
    static boolean slab(String id) { return cut(id, "_slab") || id.equals("smooth_stone_slab"); }

    private static boolean cut(String id, String suffix) {
        return HouseEnvelope.family(id, suffix) || id.endsWith(suffix)
                && CUT.contains(id.substring(0, id.length() - suffix.length()));
    }

    private static boolean colored(String id, String suffix) {
        return id.endsWith(suffix) && COLORS.contains(id.substring(0, id.length() - suffix.length()));
    }
}
