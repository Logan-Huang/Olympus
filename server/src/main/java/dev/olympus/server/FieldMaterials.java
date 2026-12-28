package dev.olympus.server;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Exact inputs that can be brought back from an exposed bank or outcrop. */
final class FieldMaterials {
    private FieldMaterials() {}

    static final Set<String> CLAYS = Set.of("terracotta", "orange_terracotta", "yellow_terracotta",
            "white_terracotta", "light_gray_terracotta", "brown_terracotta", "red_terracotta");
    static final Set<String> ROCK = Set.of("andesite", "diorite", "granite", "calcite", "tuff",
            "dripstone_block", "sandstone", "red_sandstone", "cinnabar", "sulfur");
    /** Rock of deep caves only. Nobody walks about on the surface for it. */
    static final Set<String> BURIED = Set.of("cinnabar", "sulfur");
    static final Set<String> BANK = Set.of("clay_ball", "sand", "red_sand", "gravel");
    static final Set<String> GLAZED = StudioPalette.DYES.stream().map(dye -> dye + "_glazed_terracotta")
            .collect(Collectors.toUnmodifiableSet());

    /** What the mine gives. {@link Procurement} knows the pickaxe, the furnace and the way down for each. */
    static final Set<String> ORES = Set.of("iron_ingot", "copper_ingot", "gold_ingot", "coal", "lapis_lazuli", "redstone", "diamond",
            "raw_iron", "raw_copper", "raw_gold");
    /** What monsters carry. One hand of the crew hunts for it by night, see {@link MobDropOrder}. */
    static final Set<String> GAME = Set.of("string", "bone");
    /** What a crew sows or lays out for itself and comes back for, see {@link WheatField} and {@link CopperYard}. */
    static final Set<String> GROWN = Stream.concat(Stream.of("wheat"), CopperGrid.aged().stream()).collect(Collectors.toUnmodifiableSet());

    /** One trip down. A vein of the common ores fills more of an order than one of gold or diamonds. */
    static int oreBatch(String item) {
        return switch (item) {
            case "diamond" -> 3;
            case "gold_ingot", "raw_gold" -> 9;
            case "iron_ingot", "raw_iron" -> 16;
            default -> 32;
        };
    }

    /** How much of an ore to have after one way down: a batch on top of what is in the pack, or up to what is wanted. */
    static int dig(String item, int have, int wanted) { return Math.clamp(wanted, 1, have + oreBatch(item)); }

    static boolean source(String item) { return CLAYS.contains(item) || ROCK.contains(item) || BANK.contains(item); }
    static String substitute(String item) {
        return switch (item) {
            case "terracotta" -> "clay_ball";
            case "sandstone" -> "sand";
            case "red_sandstone" -> "red_sand";
            default -> "";
        };
    }
    /** Blocks out of so many pieces of the loose material that stands for them. All of these take four. */
    static int pressed(int loose) { return loose / 4; }
    /** One block or dye out of a furnace and what goes in. Stone, glass and charcoal take several inputs and stand apart. */
    static final Map<String, String> FIRED;
    static {
        var fired = new java.util.TreeMap<String, String>();
        for (String[] pair : new String[][] {{"terracotta", "clay"}, {"brick", "clay_ball"}, {"smooth_quartz", "quartz_block"},
                {"smooth_stone", "stone"}, {"smooth_sandstone", "sandstone"}, {"smooth_red_sandstone", "red_sandstone"},
                {"smooth_basalt", "basalt"}, {"deepslate", "cobbled_deepslate"}, {"cracked_stone_bricks", "stone_bricks"},
                {"cracked_deepslate_bricks", "deepslate_bricks"}, {"cracked_deepslate_tiles", "deepslate_tiles"},
                {"cracked_polished_blackstone_bricks", "polished_blackstone_bricks"}, {"nether_brick", "netherrack"},
                {"cracked_nether_bricks", "nether_bricks"}, {"popped_chorus_fruit", "chorus_fruit"},
                {"resin_brick", "resin_clump"}, {"green_dye", "cactus"}, {"lime_dye", "sea_pickle"}, {"sponge", "wet_sponge"}})
            fired.put(pair[0], pair[1]);
        for (var glazed : GLAZED) fired.put(glazed, glazed.replace("_glazed_", "_"));
        FIRED = java.util.Collections.unmodifiableMap(fired);
    }
    static String input(String output) { return FIRED.get(output); }
    /** What a miner makes far below from water and lava, see {@link LavaMine}. */
    static final Set<String> CAST = Set.of("obsidian");
    static Set<String> sources(String... basic) {
        return Stream.of(Set.of(basic), CLAYS, ROCK, BANK, ORES, GAME, GROWN, CAST, WildSource.items(), HaulPlan.RAW)
                .flatMap(Set::stream).filter(raw -> !HaulPlan.known(raw) || HaulPlan.fetched(raw)).collect(Collectors.toUnmodifiableSet());
    }
    static Set<String> furnace() {
        return Stream.concat(Stream.of("stone", "glass", "charcoal"), FIRED.keySet().stream())
                .collect(Collectors.toUnmodifiableSet());
    }
}
