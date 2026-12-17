package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class DesignPlanTest {
    @Test void emptyInventoryUnlitShelterIncludesTableAndOneDoorBatch() {
        var b = Blueprint.starter("oak", false);
        var plan = b.plan(Map.of(), false, false);
        assertEquals(Map.of("oak_log", 10), plan.missing());
        assertEquals(List.of(new DesignPlan.Craft("planks", 10, "oak_planks"),
                new DesignPlan.Craft("crafting_table", 1, "crafting_table"),
                new DesignPlan.Craft("oak_door", 1, "oak_door")), plan.crafts());
        assertTrue(plan.smelts().isEmpty());
        assertTrue(b.plan(plan.missing(), false, false).missing().isEmpty());
    }

    @Test void lightRequiresARealFuelLogPickaxeAndFurnaceFromEmpty() {
        var b = Blueprint.starter("birch");
        var plan = b.plan(Map.of(), false, false);
        assertEquals(Map.of("birch_log", 13, "cobblestone", 8), plan.missing());
        assertEquals(Map.of("charcoal", 1), plan.smelts());
        assertEquals(List.of("planks", "crafting_table", "birch_door", "sticks", "wooden_pickaxe", "furnace", "torch"),
                plan.crafts().stream().map(DesignPlan.Craft::recipe).toList());
        assertEquals(12, plan.crafts().getFirst().times());
        assertTrue(b.plan(plan.missing(), false, false).missing().isEmpty());
    }

    @Test void existingStationsCoalAndToolsRemoveOnlyTheirDependencies() {
        var b = Blueprint.starter("spruce");
        var stations = b.plan(Map.of("stick", 1, "coal", 1), true, true);
        assertEquals(Map.of("spruce_log", 9), stations.missing());
        assertEquals(List.of("planks", "spruce_door", "torch"),
                stations.crafts().stream().map(DesignPlan.Craft::recipe).toList());
        assertTrue(stations.smelts().isEmpty());
        var pick = b.plan(Map.of("stone_pickaxe", 1, "blackstone", 3), true, false);
        assertEquals(Map.of("spruce_log", 11, "cobblestone", 5), pick.missing());
        assertFalse(pick.crafts().stream().anyMatch(c -> c.recipe().endsWith("_pickaxe")));
    }

    @Test void mixedWallsReserveSameSpeciesDoorPlanksAndReuseCurrentStock() {
        var b = Blueprint.starter("birch", false);
        var stock = Map.of("oak_planks", 24, "birch_planks", 5, "spruce_log", 2);
        var plan = b.plan(stock, true, false);
        assertEquals(Map.of("birch_log", 1), plan.missing());
        assertEquals(List.of("spruce_planks", "birch_planks", "birch_door"),
                plan.crafts().stream().map(DesignPlan.Craft::output).toList());
        assertEquals(Map.of("oak_planks", 24, "birch_planks", 3, "spruce_planks", 3, "birch_door", 1),
                plan.blueprint().materials());
        assertEquals(Map.of("birch_planks", 30, "birch_door", 1), b.materials());
    }

    @Test void actualPlanksResolveACompleteBudgetAndDisallowShortages() {
        var b = Blueprint.starter("oak");
        var mixed = b.withPlanks(Map.of("birch_planks", 24, "oak_planks", 6));
        assertEquals(Map.of("birch_planks", 24, "oak_planks", 6, "oak_door", 1, "torch", 1), mixed.materials());
        var plan = mixed.plan(mixed.materials(), false, false);
        assertTrue(plan.crafts().isEmpty());
        assertTrue(plan.smelts().isEmpty());
        assertTrue(plan.missing().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> b.withPlanks(Map.of("oak_planks", 29)));
        assertThrows(IllegalArgumentException.class, () -> b.withPlanks(Map.of("unknown_planks", 30)));
        assertThrows(IllegalArgumentException.class, () -> b.plan(Map.of("oak_log", -2), false, false));
    }

    @Test void largeBatchesAreSplitAndBambooNeedsTwiceAsManyBlocks() {
        var b = Blueprint.starter(16, 16, "bamboo", 1, false);
        var plan = b.plan(Map.of(), true, false);
        assertEquals(Map.of("bamboo_block", 190), plan.missing());
        assertTrue(plan.crafts().stream().allMatch(c -> c.times() > 0 && c.times() <= 64));
        assertEquals(190, plan.crafts().stream().filter(c -> c.recipe().equals("planks"))
                .mapToInt(DesignPlan.Craft::times).sum());
    }
}
