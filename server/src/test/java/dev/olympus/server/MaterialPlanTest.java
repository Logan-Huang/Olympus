package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** The planner against the server's own recipe book, at the size of a megabase. */
class MaterialPlanTest {
    private static final Set<String> RAW = Set.of("oak_log", "spruce_log", "birch_log", "cobblestone", "cobbled_deepslate", "sand",
            "red_sand", "clay_ball", "white_wool", "quartz", "blackstone", "iron_ingot", "copper_ingot", "gold_ingot", "andesite",
            "diorite", "granite", "tuff", "calcite", "poppy", "dandelion", "cornflower", "lily_of_the_valley", "gravel");
    private static final Set<String> FIRED = Set.of("stone", "glass", "charcoal", "terracotta", "brick", "smooth_quartz");
    private static final List<SchematicMaterials.Recipe> BOOK = VanillaBook.RECIPES.stream()
            .filter(r -> r.kind() == SchematicMaterials.Kind.CRAFT || r.kind() == SchematicMaterials.Kind.SMELT && FIRED.contains(r.output())).toList();

    private static SchematicMaterials.Plan plan(Map<String, Integer> bill, Map<String, Integer> stock, Set<String> shut) {
        return SchematicMaterials.plan(bill, stock, SchematicMaterials.routes(BOOK, RAW, shut, SchematicPlan.SKILLS));
    }

    @Test void nobleBlocksCostWhatTheRecipeBookSays() {
        assertEquals(Map.of("gold_ingot", 90), plan(Map.of("gold_block", 10), Map.of(), Set.of()).gather());
        assertEquals(Map.of("quartz", 40), plan(Map.of("quartz_block", 10), Map.of(), Set.of()).gather());
        assertEquals(Map.of("quartz", 72), plan(Map.of("quartz_pillar", 18), Map.of(), Set.of()).gather());
        // What is in the chests comes first, and only the rest is mined.
        assertEquals(Map.of("gold_ingot", 45), plan(Map.of("gold_block", 10), Map.of("gold_block", 4, "gold_ingot", 9), Set.of()).gather());
    }

    @Test void aClosedSourceIsNamedAndNeverSilentlyReplaced() {
        var closed = plan(Map.of("quartz_block", 10, "oak_planks", 40), Map.of("quartz", 8), Set.of("quartz"));
        assertEquals(Map.of("quartz", 32), closed.shut(), "two blocks come from the chest");
        assertEquals(Map.of("oak_log", 10), closed.gather());
        assertTrue(plan(Map.of("quartz_block", 10), Map.of("quartz", 40), Set.of("quartz")).shut().isEmpty());
        // Planks of any wood do. The open wood wins over the closed one.
        assertTrue(plan(Map.of("crafting_table", 5), Map.of(), Set.of("oak_log", "birch_log")).shut().isEmpty());
    }

    @Test void aMegabaseIsPlannedInAMoment() {
        var bill = new TreeMap<String, Integer>();
        for (var recipe : BOOK) if (bill.size() < 300 && BlockFamilies.of(recipe.output()) != null) bill.put(recipe.output(), 867);
        assertEquals(300, bill.size());
        assertEquals(260_100, bill.values().stream().mapToInt(n -> n).sum());
        plan(bill, Map.of(), Set.of());
        long start = System.nanoTime();
        var plan = SchematicMaterials.plan(bill, Map.of("oak_log", 4_000), SchematicMaterials.routes(BOOK, new HashSet<>(RAW), Set.of("gravel"), SchematicPlan.SKILLS));
        double ms = (System.nanoTime() - start) / 1e6;
        System.out.printf("PLAN 260100 blocks, 300 kinds: %.1f ms, %d steps%n", ms, plan.steps().size());
        assertTrue(ms < 2_000, "took " + ms + " ms");
        // One line per recipe, not one per block.
        assertTrue(plan.steps().size() < 700, plan.steps().size() + " steps");
        // Bookkeeping adds up: a second look at the finished bill has nothing left to do.
        assertTrue(plan(bill, bill, Set.of()).gather().isEmpty());
    }
}
