package dev.olympus.server;

import dev.olympus.server.SmeltPlan.Stock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static dev.olympus.server.SmeltPlan.Material.*;
import static org.junit.jupiter.api.Assertions.*;

final class SmeltPlanTest {
    @Test void smoothQuartzConsumesOneCraftedBlockAndFuelPerCook() {
        assertEquals("quartz_block", FieldMaterials.input("smooth_quartz"));
        assertTrue(FieldMaterials.furnace().contains("smooth_quartz"));
        assertFalse(FieldMaterials.source("smooth_quartz"));
        var blocks = new Stock(QUARTZ_BLOCK, 8);
        var fuel = new Stock(COAL, 1);
        var plan = SmeltPlan.prepare("smooth_quartz", 8, List.of(blocks, fuel)).orElseThrow();
        assertEquals(8, plan.inputs().size());
        assertEquals(List.of(1), plan.fuels());
        assertTrue(SmeltPlan.prepare("smooth_quartz", 1, List.of(blocks)).isEmpty());
        assertTrue(SmeltPlan.prepare("smooth_quartz", 1, List.of(new Stock(SMOOTH_QUARTZ, 1), fuel)).isEmpty());
    }

    @Test void exactClayAndKilnRecipesRequireCorrectInputsAndFuel() {
        for (var id : FieldMaterials.GLAZED) {
            assertTrue(SmeltPlan.prepare(id, 1, List.of(new Stock(COLORED, 1), new Stock(PLANK, 1))).isPresent());
            assertTrue(SmeltPlan.prepare(id, 1, List.of(new Stock(TERRACOTTA, 1), new Stock(PLANK, 1))).isEmpty());
            assertEquals(id.replace("_glazed_", "_"), FieldMaterials.input(id));
        }
        assertTrue(SmeltPlan.prepare("terracotta", 1, List.of(new Stock(CLAY, 1), new Stock(COAL, 1))).isPresent());
        assertTrue(SmeltPlan.prepare("brick", 1, List.of(new Stock(CLAY_BALL, 1), new Stock(COAL, 1))).isPresent());
        assertTrue(SmeltPlan.prepare("brick", 1, List.of(new Stock(CLAY_BALL, 1))).isEmpty());
        assertFalse(FieldMaterials.source("iron_block"));
        assertFalse(FieldMaterials.source("blue_glazed_terracotta"));
        assertTrue(FieldMaterials.source("red_terracotta"));
    }
    @ParameterizedTest
    @CsvSource({"cooked_chicken,CHICKEN", "cooked_rabbit,RABBIT", "cooked_beef,BEEF",
            "cooked_mutton,MUTTON", "cooked_porkchop,PORKCHOP"})
    void aHuntNeedsMatchingRawMeatAndActualFuel(String recipe, SmeltPlan.Material raw) {
        var stock = List.of(new Stock(raw, 1), new Stock(PLANK, 1));
        var meal = SmeltPlan.prepare(recipe, 1, stock).orElseThrow();
        assertEquals(List.of(0), meal.inputs());
        assertEquals(List.of(1), meal.fuels());
        assertTrue(meal.fits(recipe, stock));
        assertTrue(MealPolicy.READY.contains(recipe));
        assertFalse(MealPolicy.READY.contains(recipe.substring("cooked_".length())));
        assertTrue(SmeltPlan.prepare(recipe, 1, List.of(new Stock(raw, 1))).isEmpty());
        assertTrue(SmeltPlan.prepare(recipe, 1, List.of(new Stock(COD, 1), new Stock(COAL, 1))).isEmpty());
    }

    @Test void reservesRealInputsAcrossSlotsAndPrefersPlanksForSmallBatches() {
        var stock = List.of(new Stock(COAL, 1), new Stock(LOG, 1), new Stock(OTHER, 64),
                new Stock(PLANK, 1), new Stock(LOG, 1), new Stock(PLANK, 1));
        var plan = SmeltPlan.prepare("charcoal", 2, stock).orElseThrow();
        assertEquals(List.of(1, 4), plan.inputs());
        assertEquals(List.of(3, 5), plan.fuels());
        assertTrue(plan.fits("charcoal", stock));
        assertTrue(SmeltPlan.prepare("charcoal", 3, stock).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"1,0,1", "3,0,2", "8,1,0", "9,0,6", "11,1,2", "16,2,0", "64,8,0"})
    void minimizesUnusedBurnTime(int count, int coal, int planks) {
        var stock = List.of(new Stock(RAW_IRON, 64), new Stock(CHARCOAL, 8), new Stock(PLANK, 64));
        var plan = SmeltPlan.prepare("iron_ingot", count, stock).orElseThrow();
        assertEquals(count, plan.inputs().size());
        assertEquals(coal, plan.fuels().stream().filter(slot -> slot == 1).count());
        assertEquals(planks, plan.fuels().stream().filter(slot -> slot == 2).count());
    }

    @Test void savesScarceToolWoodWhenMetalWorkersHaveSpareCoal() {
        var ore = new Stock(RAW_COPPER, 7);
        var boards = new Stock(PLANK, 11);
        var spare = List.of(ore, new Stock(COAL, 2), boards);
        assertEquals(List.of(1), SmeltPlan.prepare("copper_ingot", 7, spare).orElseThrow().fuels());
        var scarce = List.of(ore, new Stock(COAL, 1), boards);
        assertEquals(List.of(2, 2, 2, 2, 2), SmeltPlan.prepare("copper_ingot", 7, scarce).orElseThrow().fuels());
        // A single ingot, or a steak, with the last boards in the pack: coal, even if most of its heat is lost.
        for (var pair : List.of(java.util.Map.entry(RAW_IRON, "iron_ingot"), java.util.Map.entry(BEEF, "cooked_beef"))) {
            var last = List.of(new Stock(pair.getKey(), 1), new Stock(COAL, 5), new Stock(PLANK, 2));
            assertEquals(List.of(1), SmeltPlan.prepare(pair.getValue(), 1, last).orElseThrow().fuels());
            // The only piece of coal is for torches, and with plenty of wood a board does.
            assertEquals(List.of(2), SmeltPlan.prepare(pair.getValue(), 1,
                    List.of(new Stock(pair.getKey(), 1), new Stock(COAL, 1), new Stock(PLANK, 2))).orElseThrow().fuels());
            assertEquals(List.of(2), SmeltPlan.prepare(pair.getValue(), 1,
                    List.of(new Stock(pair.getKey(), 1), new Stock(COAL, 5), new Stock(PLANK, 30))).orElseThrow().fuels());
        }
    }

    @Test void exactFuelAndInputBounds() {
        var stock = List.of(new Stock(LOG, 64), new Stock(PLANK, 2));
        assertTrue(SmeltPlan.prepare("charcoal", 3, stock).isPresent());
        assertTrue(SmeltPlan.prepare("charcoal", 4, stock).isEmpty());
        assertTrue(SmeltPlan.prepare("iron_ingot", 1, stock).isEmpty());
        assertTrue(SmeltPlan.prepare("charcoal", 1, List.of(new Stock(LOG, 2), new Stock(CHARCOAL, 1))).isEmpty());
        var enough = List.of(new Stock(LOG, 65), new Stock(COAL, 9));
        for (int amount : new int[]{-1, 0, 65}) {
            assertTrue(SmeltPlan.prepare("charcoal", amount, enough).isEmpty());
        }
        assertTrue(SmeltPlan.prepare("/give", 1, enough).isEmpty());
        assertTrue(SmeltPlan.prepare("minecraft:charcoal", 1, enough).isEmpty());
    }

    @Test void countsOnlyRealCapacityInInventoryAfterTransfers() {
        var full = List.of(new Stock(RAW_IRON, 4), new Stock(PLANK, 3), new Stock(IRON_INGOT, 62));
        var plan = SmeltPlan.prepare("iron_ingot", 3, full).orElseThrow();
        assertFalse(plan.fits("iron_ingot", full));
        assertTrue(plan.fits("iron_ingot",
                List.of(new Stock(RAW_IRON, 4), new Stock(PLANK, 3), new Stock(IRON_INGOT, 61))));
        assertTrue(plan.fits("iron_ingot",
                List.of(new Stock(RAW_IRON, 4), new Stock(PLANK, 2), new Stock(OTHER, 64))));
        assertTrue(plan.fits("iron_ingot",
                List.of(new Stock(RAW_IRON, 4), new Stock(PLANK, 3), new Stock(OTHER, 0))));
        assertFalse(plan.fits("iron_ingot",
                List.of(new Stock(RAW_IRON, 4), new Stock(PLANK, 3), new Stock(OTHER, 1))));
    }

    @ParameterizedTest
    @CsvSource({"glass,SAND,GLASS", "stone,COBBLESTONE,STONE", "copper_ingot,RAW_COPPER,COPPER_INGOT"})
    void acceptsOnlyMatchingInputsForBuildingSupplies(String recipe, SmeltPlan.Material input, SmeltPlan.Material output) {
        var stock = List.of(new Stock(input, 8), new Stock(CHARCOAL, 2), new Stock(output, 63));
        var plan = SmeltPlan.prepare(recipe, 1, stock).orElseThrow();
        assertTrue(plan.fits(recipe, stock));
        assertFalse(SmeltPlan.prepare(recipe, 2, stock).orElseThrow().fits(recipe, stock));
        assertTrue(SmeltPlan.prepare(recipe, 1, stock.subList(1, 3)).isEmpty());
    }
}
