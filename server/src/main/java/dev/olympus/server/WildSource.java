package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A building material that grows or lies in the open Overworld: the exact item that lands in the pack, the blocks that show
 * where it is, and what a worker has to hold to get it. Plain data without any Minecraft class, so that a design can be
 * judged and tested without a server.
 */
record WildSource(String item, Tool tool, Shape shape, Yield yield, List<String> blocks) {
    enum Tool { HAND, SHOVEL, PICK, SHEARS, SILK }
    /** How to look at it: a whole block, a small outline on the ground, a crown, or something that stands in segments. */
    enum Shape { BLOCK, LOW, CROWN, STALK, ANIMAL }
    /** SURE drops it every time, CHANCE only now and then. LEAD does as well, but nobody finds it by walking about: somebody has to have seen it. */
    enum Yield { SURE, CHANCE, LEAD }

    private static final Map<String, WildSource> ITEMS = new HashMap<>();
    private static final Map<String, List<WildSource>> BLOCKS = new HashMap<>();
    /** Sheep are born in these colours. Any other wool takes a dye. */
    static final Set<String> FLEECE = Set.of("white_wool", "black_wool", "gray_wool", "light_gray_wool", "brown_wool", "pink_wool");
    private static final List<String> TREES = List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "cherry", "pale_oak");

    static {
        each(Tool.SILK, Shape.BLOCK, Yield.SURE, "grass_block", "podzol");
        // Mushroom islands, dark forests and frozen water. Earth, a mushroom or nothing at all with any other tool.
        each(Tool.SILK, Shape.BLOCK, Yield.LEAD, "mycelium", "ice", "packed_ice");
        each(Tool.SILK, Shape.CROWN, Yield.LEAD, "brown_mushroom_block", "red_mushroom_block", "mushroom_stem");
        each(Tool.HAND, Shape.BLOCK, Yield.SURE, "moss_block", "pumpkin", "pale_moss_block", "mud", "rooted_dirt");
        each(Tool.HAND, Shape.LOW, Yield.SURE, "azalea", "flowering_azalea", "dandelion", "poppy", "cornflower", "oxeye_daisy",
                "azure_bluet", "blue_orchid", "allium", "red_tulip", "white_tulip", "orange_tulip", "pink_tulip", "lily_of_the_valley",
                "lilac", "peony", "rose_bush", "sunflower", "pink_petals", "wildflowers", "leaf_litter", "brown_mushroom", "red_mushroom",
                "closed_eyeblossom", "open_eyeblossom", "firefly_bush", "pale_moss_carpet");
        each(Tool.SHEARS, Shape.LOW, Yield.SURE, "short_grass", "fern", "dead_bush", "bush", "short_dry_grass", "tall_dry_grass");
        each(Tool.SHEARS, Shape.CROWN, Yield.SURE, "azalea_leaves", "flowering_azalea_leaves", "mangrove_leaves",
                "red_poplar_leaves", "orange_poplar_leaves", "yellow_poplar_leaves", "vine");
        // The shrub itself always drops. Its natural flowering leaves sometimes drop the same
        // plant to an empty hand. Never quote leaves as guaranteed shrubs in the site survey.
        index(new WildSource("flowering_azalea", Tool.HAND, Shape.CROWN, Yield.CHANCE, List.of("flowering_azalea_leaves")));
        each(Tool.HAND, Shape.STALK, Yield.SURE, "sugar_cane", "bamboo", "cactus");
        for (var tree : TREES) {
            each(Tool.SHEARS, Shape.CROWN, Yield.SURE, tree + "_leaves");
            add(tree + "_sapling", Tool.HAND, Shape.CROWN, Yield.CHANCE, tree + "_leaves");
        }
        add("poplar_sapling", Tool.HAND, Shape.CROWN, Yield.CHANCE, "red_poplar_leaves", "orange_poplar_leaves", "yellow_poplar_leaves");
        add("snowball", Tool.SHOVEL, Shape.BLOCK, Yield.SURE, "snow_block", "snow");
        add("melon_slice", Tool.HAND, Shape.BLOCK, Yield.SURE, "melon");
        // One tuft in eight gives a seed, and gravel is flint one time in ten.
        add("flint", Tool.SHOVEL, Shape.BLOCK, Yield.CHANCE, "gravel");
        add("wheat_seeds", Tool.HAND, Shape.LOW, Yield.CHANCE, "short_grass", "tall_grass");
        add("cocoa_beans", Tool.HAND, Shape.LOW, Yield.SURE, "cocoa");
        // One campfire and three combs a nest. The bees take days to fill it again.
        add("honeycomb", Tool.SHEARS, Shape.LOW, Yield.LEAD, "bee_nest");
        // Lush caves and mangrove swamps.
        each(Tool.HAND, Shape.LOW, Yield.LEAD, "spore_blossom", "big_dripleaf");
        each(Tool.SHEARS, Shape.LOW, Yield.LEAD, "hanging_roots", "small_dripleaf");
        add("pointed_dripstone", Tool.PICK, Shape.LOW, Yield.LEAD, "pointed_dripstone");
        each(Tool.HAND, Shape.BLOCK, Yield.SURE, "mangrove_roots");
        each(Tool.HAND, Shape.LOW, Yield.SURE, "cactus_flower");
        add("amethyst_block", Tool.PICK, Shape.BLOCK, Yield.LEAD, "amethyst_block");
        add("amethyst_shard", Tool.PICK, Shape.LOW, Yield.LEAD, "amethyst_cluster");
        for (var wool : FLEECE) add(wool, Tool.SHEARS, Shape.ANIMAL, Yield.SURE);
        add("leather", Tool.HAND, Shape.ANIMAL, Yield.SURE);
        // Squid keep to rivers and the sea. Somebody has to have seen one.
        add("ink_sac", Tool.HAND, Shape.ANIMAL, Yield.LEAD);
    }

    private static void each(Tool tool, Shape shape, Yield yield, String... items) {
        for (var item : items) add(item, tool, shape, yield, item);
    }

    private static void add(String item, Tool tool, Shape shape, Yield yield, String... blocks) {
        var source = new WildSource(item, tool, shape, yield, List.of(blocks));
        ITEMS.put(item, source);
        index(source);
    }

    private static void index(WildSource source) {
        for (var block : source.blocks()) BLOCKS.computeIfAbsent(block, b -> new ArrayList<>()).add(source);
    }

    /** Null for anything that does not grow or lie about. */
    static WildSource of(String item) { return ITEMS.get(item); }
    static Set<String> items() { return ITEMS.keySet().stream().collect(Collectors.toUnmodifiableSet()); }
    /** Everything that this block is good for. */
    static List<WildSource> at(String block) { return BLOCKS.getOrDefault(block, List.of()); }
    boolean on(String block) { return yieldOn(block) != null; }

    /** What this tool can get from the observed block for this request, or null for a mismatch. */
    Yield yieldOn(String block) {
        if (blocks.contains(block)) return yield;
        if (yield == Yield.SURE) for (var alternative : at(block))
            if (alternative.chance() && alternative.tool == tool && alternative.item.equals(item)) return alternative.yield;
        return null;
    }
    boolean animal() { return shape == Shape.ANIMAL; }
    boolean chance() { return yield == Yield.CHANCE; }

    /** One trip's load. Bamboo and snow come in small change: nine canes for a block, four balls for one. */
    int load() {
        return switch (item) {
            case "bamboo", "snowball" -> 256;
            case "melon_slice" -> 144;
            case "honeycomb" -> 9;
            case "ink_sac", "wheat_seeds" -> 12;
            default -> chance() ? 4 : 64;
        };
    }
}
