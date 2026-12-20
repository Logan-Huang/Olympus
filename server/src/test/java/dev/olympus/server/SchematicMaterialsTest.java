package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SchematicMaterialsTest {
    private static final List<String> PLANKS = List.of("oak_planks", "spruce_planks");
    // A small slice of the vanilla recipe book, in the shape the server snapshot produces.
    private static final List<Recipe> BOOK = List.of(
            new Recipe("minecraft:oak_planks", Kind.CRAFT, "oak_planks", 4, 0, 0, List.of(List.of("oak_log"))),
            new Recipe("minecraft:spruce_planks", Kind.CRAFT, "spruce_planks", 4, 0, 0, List.of(List.of("spruce_log"))),
            new Recipe("minecraft:stick", Kind.CRAFT, "stick", 4, 1, 2, List.of(PLANKS, PLANKS)),
            new Recipe("minecraft:oak_stairs", Kind.CRAFT, "oak_stairs", 4, 3, 3, List.of(
                    List.of("oak_planks"), List.of(), List.of(),
                    List.of("oak_planks"), List.of("oak_planks"), List.of(),
                    List.of("oak_planks"), List.of("oak_planks"), List.of("oak_planks"))),
            new Recipe("minecraft:torch", Kind.CRAFT, "torch", 4, 1, 2, List.of(List.of("coal", "charcoal"), List.of("stick"))),
            new Recipe("minecraft:charcoal", Kind.SMELT, "charcoal", 1, 0, 0, List.of(List.of("oak_log", "spruce_log"))),
            new Recipe("minecraft:glass", Kind.SMELT, "glass", 1, 0, 0, List.of(List.of("sand"))),
            new Recipe("minecraft:glass_pane", Kind.CRAFT, "glass_pane", 16, 3, 2, List.of(
                    List.of("glass"), List.of("glass"), List.of("glass"), List.of("glass"), List.of("glass"), List.of("glass"))),
            new Recipe("minecraft:lantern", Kind.CRAFT, "lantern", 1, 3, 3, List.of(
                    List.of("iron_nugget"), List.of("iron_nugget"), List.of("iron_nugget"),
                    List.of("iron_nugget"), List.of("torch"), List.of("iron_nugget"),
                    List.of("iron_nugget"), List.of("iron_nugget"), List.of("iron_nugget"))),
            new Recipe("minecraft:iron_nugget", Kind.CRAFT, "iron_nugget", 9, 0, 0, List.of(List.of("iron_ingot"))),
            new Recipe("minecraft:stone_bricks_from_stonecutting", Kind.STONECUT, "stone_bricks", 1, 0, 0, List.of(List.of("stone"))),
            // A pair that only makes each other must not loop or count as sourceable.
            new Recipe("minecraft:a", Kind.CRAFT, "copper_block", 1, 0, 0, List.of(List.of("copper_ingot"))),
            new Recipe("minecraft:b", Kind.CRAFT, "copper_ingot", 9, 0, 0, List.of(List.of("copper_block"))));
    private static final Set<String> SOURCES = Set.of("oak_log", "spruce_log", "sand", "cobblestone");
    private static final Set<Kind> SKILLS = Set.of(Kind.CRAFT, Kind.SMELT);

    @Test void tracesEveryItemToGatherableSourcesWithRealYields() {
        var plan = SchematicMaterials.plan(Map.of("oak_stairs", 8, "torch", 4), Map.of(), BOOK, SOURCES, SKILLS);
        assertTrue(plan.missing().isEmpty(), plan.missing().toString());
        // Eight stairs take two batches of six planks. Four torches take a stick and a charcoal.
        int planks = plan.steps().stream().filter(s -> s.recipe().output().equals("oak_planks")).mapToInt(SchematicMaterials.Step::batches).sum();
        assertEquals(4, planks, "12 stair planks + 1 for sticks fit in four craft batches of four");
        assertEquals(1, plan.steps().stream().filter(s -> s.recipe().output().equals("charcoal")).count());
        assertTrue(plan.gather().get("oak_log") >= 5);
        assertTrue(plan.effortTicks() > 12 * SchematicMaterials.PLACE_TICKS);
    }

    @Test void usesStockFirstAndReportsWhatOnlySuppliesCanProvide() {
        var plan = SchematicMaterials.plan(Map.of("lantern", 2, "glass_pane", 20), Map.of("glass_pane", 4), BOOK, SOURCES, SKILLS);
        assertEquals(4, plan.fromStock().get("glass_pane"));
        assertEquals(Map.of("lantern", 2), plan.missing(), "the report names the block the owner must bring");
        assertFalse(plan.acquirable().contains("lantern"));
        assertTrue(plan.acquirable().contains("glass_pane"));
        assertEquals(6, plan.gather().get("sand"), "16 panes need one batch of six glass");
    }

    @Test void heldIngredientsMakeOtherwiseUnsourceableItemsCraftable() {
        var plan = SchematicMaterials.plan(Map.of("lantern", 1), Map.of("iron_nugget", 8), BOOK, SOURCES, SKILLS);
        assertTrue(plan.missing().isEmpty(), plan.missing().toString());
        assertTrue(plan.acquirable().contains("lantern"));
        assertNotNull(SchematicMaterials.recipe("lantern", Map.of("iron_nugget", 8, "torch", 1), BOOK, SOURCES, SKILLS));
        assertNull(SchematicMaterials.recipe("lantern", Map.of(), BOOK, SOURCES, SKILLS));
    }

    @Test void cyclesAndUnexecutableKindsAreNotSources() {
        assertFalse(SchematicMaterials.sourceable("copper_block", BOOK, SOURCES, SKILLS));
        assertFalse(SchematicMaterials.sourceable("stone_bricks", BOOK, SOURCES, SKILLS));
        assertTrue(SchematicMaterials.sourceable("stick", BOOK, SOURCES, SKILLS));
        var only = SchematicMaterials.sourcing(BOOK, SOURCES, Set.of(Kind.CRAFT));
        assertFalse(only.test("torch"), "without a furnace skill there is no charcoal");
        assertTrue(only.test("oak_stairs"));
        var plan = SchematicMaterials.plan(Map.of("copper_block", 3), Map.of(), BOOK, SOURCES, SKILLS);
        assertEquals(Map.of("copper_block", 3), plan.missing());
    }

    @Test void validatesRecipeYields() {
        assertThrows(IllegalArgumentException.class, () -> new Recipe("x", Kind.CRAFT, "x", 0, 0, 0, List.of()));
        assertTrue(BOOK.get(3).table());
        assertFalse(BOOK.get(2).table());
        assertFalse(BOOK.get(0).table());
    }
}
