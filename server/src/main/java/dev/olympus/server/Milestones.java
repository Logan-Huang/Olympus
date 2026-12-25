package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Which first-hand evidence teaches the civilization a family of building blocks. Pure tables, looked up by plain ids. */
final class Milestones {
    /** Something seen that belongs to a family without teaching it yet. */
    record Clue(String family, String note) {}

    private static final Map<String, String> SEEN = new HashMap<>();
    private static final Map<String, String> HELD = new HashMap<>();
    private static final Map<String, Clue> CLUES = new HashMap<>();
    private static final Map<String, String> PLACES = Map.of(
            "minecraft:the_nether", "nether", "minecraft:the_end", "end_stone");
    /** Learned from an item in somebody's hands. Seeing the ore or a finished block is only a clue. */
    private static final Set<String> OBTAIN = Set.of("wool", "dyes", "coal", "iron", "gold", "redstone", "lapis", "diamond",
            "books", "bone", "slime", "resin", "quartz", "froglight");

    static {
        for (var family : BlockFamilies.all()) {
            if (family.start()) continue;
            Predicate<String> proof = proof(family.id());
            for (var block : BlockFamilies.blocks(family.id())) {
                var item = BlockFamilies.row(block).item();
                if (OBTAIN.contains(family.id())) {
                    HELD.put(item, family.id());
                    CLUES.put(block, new Clue(family.id(), "A finished block was seen. Nobody has obtained the material yet"));
                } else if (proof.test(block)) {
                    SEEN.put(block, family.id());
                    HELD.put(item, family.id());
                }
            }
        }
        // Natural forms that no design may name.
        see("honey", "bee_nest", "beehive");
        see("amethyst", "budding_amethyst", "small_amethyst_bud", "medium_amethyst_bud", "large_amethyst_bud");
        see("copper", "copper_ore", "deepslate_copper_ore");
        see("snow", "powder_snow");
        see("ice", "ice");
        see("sulfur", "potent_sulfur", "sulfur_spike");
        see("bamboo", "bamboo_sapling");
        see("ocean", "kelp", "kelp_plant", "tube_coral_block", "brain_coral_block", "bubble_coral_block",
                "fire_coral_block", "horn_coral_block");
        see("farm", "pumpkin_stem", "melon_stem", "attached_pumpkin_stem", "attached_melon_stem");

        hold("iron", "raw_iron", "iron_ingot", "iron_nugget", "iron_ore", "deepslate_iron_ore");
        hold("gold", "raw_gold", "gold_ingot", "gold_nugget", "gold_ore", "deepslate_gold_ore", "nether_gold_ore");
        hold("copper", "raw_copper", "copper_ingot", "copper_nugget", "copper_ore", "deepslate_copper_ore");
        hold("quartz", "quartz", "nether_quartz_ore");
        hold("coal", "coal", "charcoal", "coal_ore", "deepslate_coal_ore");
        hold("redstone", "redstone", "redstone_ore", "deepslate_redstone_ore");
        hold("lapis", "lapis_lazuli", "lapis_ore", "deepslate_lapis_ore");
        hold("diamond", "diamond", "diamond_ore", "deepslate_diamond_ore");
        hold("books", "book", "enchanted_book", "writable_book");
        hold("bone", "bone", "bone_meal");
        hold("slime", "slime_ball");
        hold("resin", "resin_clump", "resin_brick");
        hold("honey", "honeycomb", "honey_bottle");
        hold("clay", "clay_ball", "brick");
        hold("amethyst", "amethyst_shard");
        hold("prismarine", "prismarine_shard", "prismarine_crystals");
        hold("nether_brick", "nether_brick");
        hold("snow", "snowball");
        hold("ocean", "kelp", "dried_kelp");
        hold("purpur", "popped_chorus_fruit");
        for (var dye : StudioPalette.DYES) hold("dyes", dye + "_dye");

        ore("iron", "Iron ore seen. One iron ingot or raw iron is still needed", "iron_ore", "deepslate_iron_ore");
        ore("gold", "Gold ore seen. One gold ingot or raw gold is still needed", "gold_ore", "deepslate_gold_ore", "nether_gold_ore");
        ore("quartz", "Quartz ore seen. One piece of Nether quartz is still needed", "nether_quartz_ore");
        ore("coal", "Coal ore seen. One piece of coal is still needed", "coal_ore", "deepslate_coal_ore");
        ore("redstone", "Redstone ore seen. Some redstone is still needed", "redstone_ore", "deepslate_redstone_ore");
        ore("lapis", "Lapis ore seen. One lapis lazuli is still needed", "lapis_ore", "deepslate_lapis_ore");
        ore("diamond", "Diamond ore seen. One diamond is still needed", "diamond_ore", "deepslate_diamond_ore");
        ore("nether", "Netherrack seen. Somebody still has to enter the Nether", "netherrack");
        ore("end_stone", "End portal seen. Somebody still has to step through", "end_portal_frame", "end_portal");
    }

    private static final Set<String> MASONRY = Set.of("andesite", "diorite", "granite", "clay", "mud", "tuff", "red_sand", "calcite",
            "sulfur", "cinnabar", "resin", "quartz", "nether_brick", "basalt", "blackstone", "prismarine", "end_stone", "purpur");

    private Milestones() {}

    /** Timber, stone and brick, which a crew works from one raw material. */
    static boolean masonry(String family) { return MASONRY.contains(family) || CraftPlan.woods().contains(family); }

    /** The blocks of a family whose sight proves it. The others also turn up elsewhere. */
    private static Predicate<String> proof(String family) {
        return switch (family) {
            // Villages, mineshafts and wrecks are full of joinery. A tree or its timber counts.
            case "oak", "birch", "spruce", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "poplar", "pale_oak" ->
                    block -> (block.endsWith("_log") || block.endsWith("_wood") || block.endsWith("_leaves") || block.endsWith("_planks")
                            || block.startsWith("pale_moss") || block.endsWith("mangrove_roots")) && !block.startsWith("potted_");
            case "bamboo" -> block -> Set.of("bamboo", "bamboo_block", "bamboo_planks").contains(block);
            case "crimson", "warped" -> block -> block.endsWith("_stem") || block.endsWith("_hyphae") || block.endsWith("_planks")
                    || block.endsWith("_nylium") || block.equals("warped_wart_block");
            // Small mushrooms grow in every cave.
            case "mushroom" -> block -> block.equals("mycelium") || block.endsWith("mushroom_block") || block.equals("mushroom_stem");
            // Geodes have a shell of smooth basalt.
            case "basalt" -> block -> !block.equals("smooth_basalt");
            // Village churches and igloos have a brewing stand.
            case "nether_brick" -> block -> !block.equals("brewing_stand");
            // A ruined portal has a few blocks of the Nether around it.
            case "nether", "end_stone" -> block -> block.startsWith("end_stone");
            case "obsidian" -> block -> block.equals("obsidian");
            case "purpur" -> block -> !block.endsWith("shulker_box") || block.equals("shulker_box");
            case "moss" -> block -> !block.startsWith("potted_") && !block.equals("rooted_dirt");
            case "clay" -> block -> !block.equals("flower_pot") && !block.equals("decorated_pot");
            case "farm" -> block -> !block.equals("farmland") && !block.equals("composter");
            default -> block -> !block.startsWith("potted_");
        };
    }

    private static void see(String family, String... blocks) {
        for (var block : blocks) SEEN.put(block, family);
    }

    private static void hold(String family, String... items) {
        for (var item : items) HELD.put(item, family);
    }

    private static void ore(String family, String note, String... blocks) {
        for (var block : blocks) CLUES.put(block, new Clue(family, note));
    }

    /** The family this block teaches to whoever sees it, or null. */
    static String seen(String block) { return SEEN.get(block); }
    /** The family this item teaches to whoever holds it, or null. */
    static String held(String item) { return HELD.get(item); }
    /** The family that standing in this dimension teaches, or null. */
    static String place(String dimension) { return PLACES.get(dimension); }
    static Clue clue(String block) { return CLUES.get(block); }

    /** What has to be known before this family can turn up, with the note for when it is. Null when nothing stands before it. */
    static Clue within(String family) {
        return switch (family) {
            case "quartz", "nether_brick", "crimson", "warped", "basalt", "blackstone", "froglight" ->
                    new Clue("nether", "The crew has been to the Nether, where it can be found");
            case "purpur" -> new Clue("end_stone", "The crew has reached the End. Cities stand on its outer islands");
            default -> null;
        };
    }

    /** For worlds saved before discoveries had a record: what a known block says about its family. */
    static String earlier(String block) {
        String seen = SEEN.get(block);
        if (seen != null) return seen;
        String family = BlockFamilies.of(block);
        return family != null && OBTAIN.contains(family) || block.equals("glowstone") ? family : null;
    }
}
