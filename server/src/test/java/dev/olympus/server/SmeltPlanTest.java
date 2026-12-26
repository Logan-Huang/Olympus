package dev.olympus.server;

import dev.olympus.server.SmeltPlan.Stock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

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
            assertTrue(SmeltPlan.prepare(id, 1, List.of(new Stock(BLOCK, 1), new Stock(PLANK, 1))).isPresent());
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

    @ParameterizedTest
    @CsvSource({"82,0,0,16", "64,0,0,8", "65,0,0,16", "130,0,0,16", "82,14,30,8", "82,40,40,2", "82,82,0,0", "82,60,60,0", "12,0,0,8", "1,0,0,1", "600,0,0,16"})
    void aBatchCoversOnlyWhatNobodyHoldsOrSmelts(int outstanding, int held, int smelting, int batch) {
        assertEquals(batch, SmeltPlan.batch(SmeltPlan.product("glass"), outstanding, held, smelting, SmeltPlan.KILNS));
    }

    @Test void theWholeOrderIsSmeltedOnceByAnyNumberOfWorkers() {
        for (var item : List.of("glass", "stone_bricks")) for (int order : new int[]{1, 12, 82, 130}) {
            var product = SmeltPlan.product(item);
            int burning = 0, loads = 0;
            for (int batch; (batch = SmeltPlan.batch(product, order, 0, product.items(burning), SmeltPlan.KILNS)) > 0; loads++) {
                assertEquals(0, batch % product.unit(), "An odd stone in " + batch);
                burning += batch;
            }
            assertEquals(product.pieces(order), burning);
            // Never one at a time, unless only one is left.
            assertTrue(loads <= Math.ceilDiv(burning, SmeltPlan.LEAST), item + " " + order + " in " + loads + " loads");
        }
    }

    @Test void smeltedPiecesForWhatIsCraftedFromThem() {
        assertEquals(132, SmeltPlan.product("stone_bricks").pieces(130));
        assertEquals(24, SmeltPlan.product("stone_brick_stairs").pieces(13));
        assertEquals(4, SmeltPlan.product("stone_brick_slab").pieces(6));
        assertEquals(12, SmeltPlan.product("glass_pane").pieces(20));
        assertEquals(12, SmeltPlan.product("stone_bricks").items(15));
        assertEquals(0, SmeltPlan.product("glass").pieces(-3));
        assertNull(SmeltPlan.product("spruce_planks"));
        assertNull(SmeltPlan.product("iron_ingot"));
        assertEquals("glass", SmeltPlan.smelted("red_sand"));
        assertNull(SmeltPlan.smelted("raw_iron"));
    }

    @Test void oneKindOfFuelCoversALoadAndSparesTheBoardsOfThePlan() {
        java.util.function.Predicate<String> plan = "spruce_planks"::equals;
        assertEquals(new SmeltPlan.Fuel("coal", 2), SmeltPlan.fuel(16, java.util.Map.of("coal", 9, "oak_planks", 64), plan).orElseThrow());
        assertEquals(new SmeltPlan.Fuel("oak_planks", 8), SmeltPlan.fuel(12, java.util.Map.of("coal", 9, "oak_planks", 64), plan).orElseThrow());
        assertEquals(new SmeltPlan.Fuel("coal", 2), SmeltPlan.fuel(12, java.util.Map.of("coal", 9, "spruce_planks", 64), plan).orElseThrow());
        assertEquals(new SmeltPlan.Fuel("spruce_planks", 8), SmeltPlan.fuel(12, java.util.Map.of("coal", 1, "spruce_planks", 64), plan).orElseThrow());
        assertTrue(SmeltPlan.fuel(16, java.util.Map.of("coal", 1, "oak_planks", 10, "sand", 64), plan).isEmpty());
        assertTrue(SmeltPlan.fuel(0, java.util.Map.of("coal", 1), plan).isEmpty());
    }

    @Test void aShortKilnLoadDoesNotSendAPaidWorkerForMoreFuel() {
        var pack = Map.of("clay_ball", 4, "birch_planks", 3);
        assertFalse(SiteKiln.fuelled(pack));
        assertTrue(SiteKiln.fuelled(pack, 4));
        for (int pieces = 1; pieces <= SmeltPlan.LEAST; pieces++) {
            for (int boards = 0; boards <= 6; boards++) {
                var held = Map.of("birch_planks", boards);
                assertEquals(SmeltPlan.fuel(pieces, held, id -> false).isPresent(), SiteKiln.fuelled(held, pieces));
            }
        }
        assertFalse(SiteKiln.fuelled(Map.of("birch_planks", 2, "oak_planks", 1), 4));
        assertFalse(SiteKiln.fuelled(Map.of("warped_planks", 3, "crimson_stem", 1), 4));
        assertFalse(SiteKiln.fuelled(pack, 0));
        assertTrue(SiteKiln.fuelled(Map.of("birch_planks", 6), 64));
        assertTrue(SiteKiln.fuelled(Map.of("coal", 1), 4));
        assertTrue(SiteKiln.fuelled(Map.of("oak_log", 1), 4));
    }

    @Test void kilnMillsSpareBirchBeforeSprucePosts() {
        var stock = List.of(new CraftPlan.Stack("birch_log", 12), new CraftPlan.Stack("spruce_log", 56));
        var cut = SiteKiln.fuelBoards(Map.of("birch_log", 12, "spruce_log", 56), 8, 8, "spruce_log"::equals);
        assertEquals(new FrameKit.Batch("planks", "birch_planks", 2, Map.of()), cut);
        var plans = CraftPlan.prepare(cut.recipe(), cut.times(), 2, cut.inputs(stock)).orElseThrow();
        assertTrue(plans.stream().allMatch(plan -> plan.output().equals("birch_planks") && plan.transfers().getFirst().inventorySlot() == 0));
        assertEquals(1, SiteKiln.fuelBoards(Map.of("spruce_log", 56, "spruce_planks", 2), 8, 64, "spruce_log"::equals).times());
        assertNull(SiteKiln.fuelBoards(Map.of("oak_log", 1, "birch_log", 1, "warped_stem", 2), 8, 8, id -> false));
        assertEquals("cherry_planks", SiteKiln.fuelBoards(Map.of("mangrove_log", 1, "cherry_log", 1), 3, 3, "mangrove_slab"::equals).output());
    }

    @Test void kilnKeepsSpruceBoardsWhenTheRemainingBillNamesSpruceCuts() {
        var held = Map.of("spruce_planks", 2, "coal", 1);
        for (var target : List.of("spruce_slab", "spruce_log", "spruce_planks", "stripped_spruce_log")) {
            java.util.function.Predicate<String> keep = id -> SiteKiln.keepFuel(id, target::equals);
            assertEquals(new SmeltPlan.Fuel("coal", 1), SmeltPlan.fuel(3, held, keep).orElseThrow());
            assertEquals(new SmeltPlan.Fuel("spruce_planks", 2), SmeltPlan.fuel(3, Map.of("spruce_planks", 2), keep).orElseThrow());
        }
        assertEquals(new SmeltPlan.Fuel("spruce_planks", 2), SmeltPlan.fuel(3, held, id -> SiteKiln.keepFuel(id, "oak_slab"::equals)).orElseThrow());
    }

    @Test void looseBricksAreCountedForEveryShape() {
        assertEquals(40, SmeltPlan.product("bricks").pieces(10));
        assertEquals("nether_brick", SmeltPlan.product("nether_bricks").id());
        assertEquals(List.of("netherrack"), SmeltPlan.product("nether_brick_stairs").raw());
        assertEquals(24, SmeltPlan.product("nether_brick_stairs").pieces(4));
        assertEquals(12, SmeltPlan.product("brick_slab").pieces(6));
        assertEquals(18, SmeltPlan.product("nether_brick_fence").pieces(6));
        assertEquals(12, SmeltPlan.product("red_nether_brick_wall").pieces(6));
        assertEquals(3, SmeltPlan.product("flower_pot").pieces(1));
    }

    @Test void colouredGlassAndClayComeInEights() {
        assertEquals(8, SmeltPlan.product("red_stained_glass").pieces(3));
        assertEquals(8, SmeltPlan.product("red_stained_glass_pane").pieces(16));
        assertEquals(8, SmeltPlan.product("cyan_terracotta").pieces(5));
        assertNull(SmeltPlan.product("orange_terracotta"), "the badlands have it");
        assertEquals(List.of("clay"), SmeltPlan.product("terracotta").raw());
        assertEquals(List.of("cobbled_deepslate"), SmeltPlan.product("deepslate").raw());
    }

    @Test void theFurnacesOfOnePackAreMadeInOneVisit() {
        assertEquals(1, SiteKiln.furnaces(20, 16, 20, true));
        assertEquals(2, SiteKiln.furnaces(64, 16, 20, true));
        assertEquals(4, SiteKiln.furnaces(128, 16, 20, true));
        assertEquals(3, SiteKiln.furnaces(128, 16, 3, true));
        // Sand pays for none. The stone of one comes the usual way.
        assertEquals(1, SiteKiln.furnaces(0, 16, 0, true));
        // Sand does not pay for the furnace.
        assertEquals(3, SiteKiln.furnaces(24, 8, 9, false));
    }

    @Test void longOrdersGetMoreFurnacesAndSmallHousesKeepEight() {
        assertEquals(400 + 40, SmeltPlan.pieces(java.util.Map.of("stone_bricks", 400, "glass", 40, "spruce_planks", 900)));
        assertEquals(8, SmeltPlan.kilns(0, 10));
        assertEquals(8, SmeltPlan.kilns(100, 10));
        assertEquals(28, SmeltPlan.kilns(440, 10));
        assertEquals(32, SmeltPlan.kilns(20_000, 25));
        // Two people do not spend the day on furnaces.
        assertEquals(8, SmeltPlan.kilns(440, 2));
        assertEquals(14, SmeltPlan.kilns(440, 4));
        // A thousand pieces in full loads, one for each furnace.
        assertEquals(16, SmeltPlan.batch(SmeltPlan.product("stone"), 1000, 0, 0, 21));
    }
}
