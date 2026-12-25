package dev.olympus.server;

import java.util.List;
import java.util.Set;
import java.util.LinkedHashSet;

/** A sighting unlocks a design material, never an inventory credit. */
final class StudioPalette {
    private static final Set<String> EXCLUDED = Set.of("netherite_block", "beacon", "diamond_block",
            "emerald_block", "ancient_debris", "dragon_egg", "conduit", "heavy_core", "lodestone",
            "bedrock", "air", "cave_air", "void_air", "barrier", "structure_void", "command_block",
            "chain_command_block", "repeating_command_block", "structure_block", "jigsaw",
            "end_portal_frame", "end_portal", "nether_portal", "spawner", "trial_spawner", "vault",
            "tnt", "fire", "water", "lava", "light", "reinforced_deepslate");
    private static final Set<String> PANELS = Set.of("calcite", "dripstone_block", "moss_block",
            "pale_moss_block", "bricks", "mud_bricks", "packed_mud", "tuff", "polished_tuff",
            "tuff_bricks", "bone_block", "amethyst_block", "prismarine", "dark_prismarine",
            "prismarine_bricks", "glowstone", "sea_lantern", "shroomlight", "end_stone",
            "purpur_block", "end_stone_bricks", "clay", "obsidian", "resin_bricks", "red_nether_bricks",
            "basalt", "smooth_basalt", "polished_basalt", "deepslate",
            "copper_block", "weathered_copper", "oxidized_copper", "cut_copper", "oxidized_cut_copper",
            "weathered_cut_copper", "exposed_cut_copper", "bookshelf", "bamboo_mosaic", "chiseled_stone_bricks",
            "exposed_copper","iron_block","gold_block","coal_block","lapis_block","raw_iron_block","raw_copper_block",
            "raw_gold_block","glass","tinted_glass",
            "gilded_blackstone","cracked_polished_blackstone_bricks","chiseled_polished_blackstone",
            "chiseled_deepslate","cracked_deepslate_tiles","cracked_deepslate_bricks","chiseled_sandstone",
            "chiseled_red_sandstone","chiseled_tuff","chiseled_tuff_bricks","chiseled_nether_bricks",
            "cracked_nether_bricks","chiseled_quartz_block","chiseled_resin_bricks","quartz_pillar",
            "waxed_copper_block","waxed_oxidized_copper","waxed_exposed_copper","waxed_weathered_copper",
            "waxed_cut_copper","waxed_exposed_cut_copper","waxed_weathered_cut_copper","waxed_oxidized_cut_copper",
            "netherrack","soul_soil","mushroom_stem","red_mushroom_block","brown_mushroom_block",
            "hay_block","dried_kelp_block","nether_wart_block","warped_wart_block",
            "honeycomb_block","snow_block","blue_ice","packed_ice","melon","pumpkin","crying_obsidian");
    static final Set<String> DYES = Set.of("white", "light_gray", "gray", "black", "brown",
            "red", "orange", "yellow", "lime", "green", "cyan", "light_blue", "blue", "purple",
            "magenta", "pink");
    private static final List<String> MASONRY = List.of("stone", "cobblestone", "stone_bricks",
            "cobbled_deepslate", "deepslate_bricks", "deepslate_tiles", "polished_deepslate",
            "sandstone", "smooth_sandstone");

    static boolean allowed(String id) {
        return id != null && id.length() <= 64 && id.matches("[a-z][a-z0-9_]*") && !EXCLUDED.contains(id);
    }

    static boolean solid(String id) {
        return id != null && !id.endsWith("_planks") && (FramePalette.panel(id) || PANELS.contains(id)
                || colored(id,"_wool") || colored(id,"_stained_glass") || colored(id,"_glazed_terracotta"));
    }

    private static boolean colored(String id,String suffix) {
        return id.endsWith(suffix) && DYES.contains(id.substring(0,id.length()-suffix.length()));
    }

    static String cut(String block) {
        return switch (block) {
            case "quartz_block" -> "quartz";
            case "purpur_block" -> "purpur";
            case "bricks", "stone_bricks", "deepslate_bricks", "deepslate_tiles", "polished_blackstone_bricks",
                 "mossy_stone_bricks", "mud_bricks", "nether_bricks", "red_nether_bricks", "prismarine_bricks",
                 "end_stone_bricks", "resin_bricks", "tuff_bricks" -> block.substring(0,block.length()-1);
            default -> block;
        };
    }

    static boolean roof(String id) {
        return solid(id) && FramePalette.stair(cut(id)+"_stairs") && FramePalette.slab(cut(id)+"_slab");
    }

    // Only append. Numeric desktop selections keep referring to the same material as the map grows.
    private final LinkedHashSet<String> known = new LinkedHashSet<>();
    private List<String> cached;
    private Choices choices;
    private boolean changed;

    StudioPalette() {
        for (var id : MASONRY) observe(id);
        for (var id : List.of("sand","glass","glass_pane","deepslate","smooth_stone","chiseled_stone_bricks",
                "cracked_stone_bricks","cut_sandstone","stone_brick_wall","cobblestone_wall",
                "torch","furnace","crafting_table","chest","barrel")) observe(id);
        changed = false;
    }

    /** The numbering of an earlier session, exactly as it was. Whatever this version adds goes behind it. */
    void restore(List<String> saved) {
        var added = List.copyOf(known);
        known.clear();
        known.addAll(saved);
        known.addAll(added);
        cached = null;
        choices = null;
        // A newer version may imply more from the same sightings.
        for (var id : saved) imply(id);
    }

    int size() { return known.size(); }

    void observe(String id) {
        if (known.contains(id) || !allowed(id)) return;
        known.add(id);
        changed = true;
        cached = null;
        choices = null;
        imply(id);
    }

    private void imply(String id) {
        if (roof(id)) {
            known.add(cut(id)+"_stairs");
            known.add(cut(id)+"_slab");
        }
        if (id.equals("red_sand")) observe("red_sandstone");
        if (id.equals("clay")) { observe("bricks"); observe("terracotta"); }
        if (id.equals("mud")) { observe("packed_mud"); observe("mud_bricks"); }
        if (id.equals("tuff")) { observe("polished_tuff"); observe("tuff_bricks"); }
        if (id.endsWith("_leaves") || id.endsWith("_log") || id.endsWith("_stem")
                || id.endsWith("_planks") || id.equals("bamboo_block") || id.equals("bamboo")) {
            String wood = id.equals("bamboo") ? id : id.substring(0,id.lastIndexOf('_'));
            if (!CraftPlan.woods().contains(wood)) return;
            known.add(wood+(wood.equals("bamboo")?"_block":wood.equals("warped")||wood.equals("crimson")?"_stem":"_log"));
            for (var piece : List.of("planks","slab","stairs","door","trapdoor","fence","fence_gate","button","sign"))
                known.add(wood + "_" + piece);
        }
    }

    List<String> blocks() {
        if (cached == null) cached = List.copyOf(known);
        return cached;
    }

    boolean takeChange() {
        boolean dirty = changed;
        changed = false;
        return dirty;
    }

    record Choices(List<String> panels, List<String> tiles, List<String> woods) {
        boolean allows(Protocol.Finish finish) {
            return finish == null || (finish.panel().equals("mixed") || panels.contains(finish.panel()))
                    && (finish.tile().equals("mixed") || tiles.contains(finish.tile()));
        }
    }

    Choices choices() {
        if (choices == null) choices = new Choices(blocks().stream().filter(StudioPalette::solid).toList(),
                blocks().stream().filter(StudioPalette::roof).toList(),
                CraftPlan.woods().stream().filter(w -> known.contains(w + "_planks")).toList());
        return choices;
    }

    Protocol.Finish select(int panel, int tile) {
        var ids = blocks();
        if (panel < 0 || tile < 0 || panel > ids.size() || tile > ids.size())
            throw new IllegalArgumentException("Unknown choice");
        var finish = new Protocol.Finish(panel == 0 ? "mixed" : ids.get(panel-1), tile == 0 ? "mixed" : ids.get(tile-1));
        if (!choices().allows(finish)) throw new IllegalArgumentException("Not a valid block for this shape");
        return finish;
    }
}
