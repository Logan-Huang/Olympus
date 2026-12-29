package dev.olympus.server;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** What a raw material takes besides a skill: a tool, an enchantment, a way into another dimension, or a first sighting. */
final class MaterialGates {
    private MaterialGates() {}

    private static final Set<String> SOURCES = SchematicPlan.SOURCES;

    /** The tool in the pack without which nothing drops. The crew makes it when it can, so this shuts nothing by itself. */
    static final Map<String, String> TOOLS = SOURCES.stream().filter(item -> tool(item) != null)
            .collect(Collectors.toUnmodifiableMap(item -> item, MaterialGates::tool));

    private static String tool(String item) {
        return switch (item) {
            case "gold_ingot", "raw_gold", "redstone", "diamond" -> "iron_pickaxe";
            case "obsidian" -> "diamond_pickaxe";
            // Without shears the crew still gets this one from the sheep it eats.
            case "white_wool" -> null;
            default -> StudioHarvest.sheared(item) ? "shears" : null;
        };
    }

    static MaterialAccess.Skills skills(List<SchematicMaterials.Recipe> book) {
        return new MaterialAccess.Skills(SchematicPlan.executable(book), SOURCES, SchematicPlan.SKILLS, TOOLS);
    }

    /** Raw materials that lie on the ground around a site. A few odd blocks are no quarry, but one tree is timber. */
    static Set<String> near(java.util.Collection<String> ground) {
        var columns = new HashMap<String, Integer>();
        for (var block : ground) {
            var raws = new HashSet<String>();
            for (var wild : WildSource.at(block)) if (wild.tool() != WildSource.Tool.SILK && !wild.chance()) raws.add(wild.item());
            raws.add(switch (block) {
                case "stone", "cobblestone" -> "cobblestone";
                case "deepslate" -> "cobbled_deepslate";
                case "clay" -> "clay_ball";
                case "grass_block", "dirt_path" -> "dirt";
                default -> block.endsWith("_leaves") ? block.replace("_leaves", "_log") : block;
            });
            for (var raw : raws) if (SOURCES.contains(raw)) columns.merge(raw, raw.endsWith("_log") ? 3 : 1, Integer::sum);
        }
        columns.values().removeIf(count -> count < 3);
        return Set.copyOf(columns.keySet());
    }

    /** Mark uncertain sources in the estimate until someone sees one. An active build can scout for them. */
    static final List<String> LEADS = SOURCES.stream().filter(item -> FieldMaterials.BURIED.contains(item)
            || WildSource.of(item) != null && WildSource.of(item).yield() == WildSource.Yield.LEAD).sorted().toList();

    /**
     * Raw materials out of reach today, each with the reason a person can act on.
     * @param promising by the crew's notes: somebody remembers a place for one of {@link #LEADS}, or for a material
     *                  of the Nether that the last trip did not come home without it
     */
    static Map<String, String> shut(Set<String> known, boolean silk, boolean nether, Predicate<String> promising) {
        var shut = new HashMap<String, String>();
        for (var item : SOURCES) {
            var wild = WildSource.of(item);
            String why = null;
            if (HaulPlan.known(item))
                why = !nether ? "needs a Nether trip" : promising.test(item) ? null : "the last Nether trip found no " + MaterialAccess.name(item);
            else if (wild != null && wild.tool() == WildSource.Tool.SILK && !silk)
                why = item.equals("grass_block") ? "only isolated grass needs Silk Touch" : "needs Silk Touch";
            else if (unseen(item, wild, known)) why = "nobody has seen " + MaterialAccess.name(item) + " yet";
            else if (LEADS.contains(item) && !promising.test(item)) why = "no " + place(item, wild) + " found nearby";
            if (why != null) shut.put(item, why);
        }
        for (var item : HaulPlan.RAW) if (!HaulPlan.fetched(item)) shut.put(item, HaulPlan.LEFT);
        return shut;
    }

    /**
     * Those of the closed ones that somebody only has to go and look for. A designer leaves them out. For a house that a person has ordered the crew sends
     * scouts, see {@link Scouts}: in an order of the 26th December 102 posts of spruce were due, nobody had seen a spruce, and for 16,000 ticks the plan did not
     * say a word about them. Not what is too rare to walk about for.
     */
    static Set<String> searched(Map<String, String> shut, Set<String> known) {
        var open = new HashSet<String>();
        for (var item : shut.keySet()) {
            var wild = WildSource.of(item);
            if (SOURCES.contains(item) && !HaulPlan.known(item) && !LEADS.contains(item) && (wild == null || wild.tool() != WildSource.Tool.SILK) && unseen(item, wild, known)) open.add(item);
        }
        return open;
    }

    private static String place(String item, WildSource wild) {
        return item.equals("ink_sac") ? "squid" : MaterialAccess.name(wild == null || wild.blocks().isEmpty() ? item : wild.blocks().getFirst());
    }

    /** Beyond a portal of either kind. */
    static boolean far(String item) {
        String family = BlockFamilies.ofItem(item);
        return family != null && BlockFamilies.family(family).era() >= 3 && !item.endsWith("_ore");
    }

    /** The step nobody in the crew has mastered, for raw materials without a skill. Null for anything without a better word. */
    static String lacking(String item) {
        if (item.startsWith("exposed_") || item.startsWith("weathered_") || item.startsWith("oxidized_")) return "copper only turns green with time";
        if (item.endsWith("shulker_box")) return "needs shulker shells from an End city";
        if (item.contains("_coral")) return "needs a dive to a reef";
        return switch (item) {
            case "prismarine_shard", "prismarine_crystals", "wet_sponge", "sponge" -> "nobody can clear an ocean monument yet";
            case "end_stone", "chorus_fruit", "popped_chorus_fruit", "shulker_shell" -> "needs a trip to the End";
            case "blaze_rod", "nether_wart" -> "needs a Nether fortress";
            case "ochre_froglight", "verdant_froglight", "pearlescent_froglight" -> "needs a frog and magma cubes";
            case "slime_ball" -> "needs a hunt for slime balls";
            case "resin_clump" -> "needs resin from a creaking";
            case "honey_bottle" -> "needs honey from a full hive";
            case "wheat" -> "needs wheat from a field";
            case "flint" -> "needs flint from gravel";
            case "obsidian" -> "needs a diamond pickaxe";
            case "crying_obsidian" -> "only found in ruined portals and bastions";
            case "dried_kelp", "kelp" -> "needs kelp from the sea";
            default -> null;
        };
    }

    /** A block has to be seen before anybody can walk to it. Ingots and animals have other tells, and so has what no design names. */
    private static boolean unseen(String item, WildSource wild, Set<String> known) {
        // The crew lays its own copper out to weather.
        if (CopperGrid.stage(item) > 0) return !known.contains("copper_block");
        var tells = switch (item) {
            case "clay_ball" -> List.of("clay");
            // Plain ice melts and is no building block, so nobody lists it. Its packed form tells that somebody saw a frozen river.
            case "ice" -> List.of("packed_ice");
            // Underfoot nearly everywhere.
            case "grass_block" -> List.<String>of();
            default -> wild != null ? wild.blocks() : List.of(item);
        };
        return !tells.isEmpty() && tells.stream().allMatch(block -> BlockFamilies.row(block) != null && !known.contains(block));
    }
}
