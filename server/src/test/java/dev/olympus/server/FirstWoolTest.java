package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FirstWoolTest {
    private static final String WOOL = "white_wool", STAIRS = "white_wool_stairs", IRON = "iron_ingot";
    private static final Map<String, Integer> MIXED = Map.of(STAIRS, 2, "spruce_log", 98, "cobbled_deepslate_stairs", 19);
    private static final Map<String, Integer> PAIR = Map.of(STAIRS, 2);
    private static final Map<String, Integer> KIT = Map.of(IRON, 2, "stone_pickaxe", 1, "bread", 8);
    private static final SchematicMaterials.Routes BOOK = SchematicMaterials.routes(
            SchematicPlan.executable(VanillaBook.RECIPES), SchematicPlan.SOURCES, SchematicPlan.SKILLS);

    private static SupplyPlan plan(Map<String, Integer> due, Map<String, Integer> pack, int coming) {
        var stock = new SupplyPlan.Stock(pack, pack, Map.of(), Map.of(WOOL, coming), Map.of(), 0, Map.of(), 0);
        return new SupplyPlan(due, due, due, stock, 15, BOOK, null);
    }

    private static SupplyPlan.Load first(Map<String, Integer> due, Map<String, Integer> pack, int sheep) {
        return StudioWool.firstLoad(plan(due, pack, 0), pack, false, false, need -> sheep >= need,
                () -> MossRecipes.shears(due, pack, BOOK) != null);
    }

    @Test void aVisibleFlockPaysForTheSameShortErrandWithOrWithoutStructuralCompetitors() {
        var expected = new SupplyPlan.Load(SupplyPlan.Work.GATHER, WOOL, 6, true);
        assertEquals(expected, first(MIXED, KIT, 6));
        assertEquals(expected, first(PAIR, KIT, 6));
        assertNull(first(MIXED, KIT, 5));
        assertNull(first(MIXED, KIT, 0));
        assertNotNull(plan(MIXED, KIT, 0).next(KIT, load -> !WOOL.equals(load.item())));
    }

    @Test void spareIronOnlyAndNoSecondToolForAnEquippedHand() {
        assertNull(first(MIXED, Map.of(IRON, 1), 6));
        assertNull(first(Map.of(STAIRS, 2, "lantern", 1), KIT, 6));
        assertNull(first(MIXED, Map.of(IRON, 2, "shears", 1), 6));
        assertNull(StudioWool.firstLoad(plan(MIXED, KIT, 0), KIT, false, true, n -> true, () -> true));
        var load = StudioWool.firstLoad(plan(MIXED, KIT, 0), Map.of("shears", 1), true, true,
                n -> n == 6, () -> fail("already equipped"));
        assertEquals(6, load.count());
    }

    @Test void existingOrPromisedStockReducesTheFirstBatch() {
        assertNull(first(MIXED, Map.of(IRON, 2, WOOL, 6), 6));
        assertNull(first(MIXED, Map.of(IRON, 2, STAIRS, 2), 6));
        assertNull(first(MIXED, Map.of(IRON, 2, "string", 24), 6));
        assertNull(StudioWool.firstLoad(plan(MIXED, KIT, 6), KIT, false, false,
                n -> fail("fully promised"), () -> true));
        assertEquals(2, first(MIXED, Map.of(IRON, 2, WOOL, 4), 2).count());
        assertEquals(6, first(Map.of(STAIRS, 8), KIT, 7).count());
    }
}
