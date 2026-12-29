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
            for (int batch; (batch = SmeltPlan.batch(product, order, 0, burning, SmeltPlan.KILNS)) > 0; loads++) {
                assertEquals(0, batch % product.unit(), "An odd stone in " + batch);
                burning += batch;
            }
            assertEquals(product.pieces(order), burning);
            // Never one at a time, unless only one is left.
            assertTrue(loads <= Math.ceilDiv(burning, SmeltPlan.LEAST), item + " " + order + " in " + loads + " loads");
        }
    }

    /** The last brick of a lodge takes four stones. Three of them burnt already, and three more went in. */
    @Test void stonesThatBurnCountOneByOne() {
        var bricks = SmeltPlan.product("stone_bricks");
        int inPack = 1;
        assertEquals(3, SmeltPlan.open(bricks, 1, 0, 0) - inPack);
        assertEquals(0, SmeltPlan.open(bricks, 1, 0, 3) - inPack);
        assertEquals(1, SmeltPlan.open(bricks, 1, 0, 3));
        assertEquals(0, SmeltPlan.open(bricks, 1, 0, 6));
        assertEquals(0, SmeltPlan.open(bricks, 1, 4, 0));
        // Loads that others share end with the last stone, whatever their size.
        for (int order = 1; order <= 24; order++) for (int load = 1; load <= 9; load++) {
            int burning = 0;
            for (int open; (open = SmeltPlan.open(bricks, order, 0, burning)) > 0; ) burning += Math.min(open, load);
            assertEquals(bricks.pieces(order), burning, order + " bricks in loads of " + load);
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

    /** The first load of an ordinary house: twenty-six stones and eight boards, while the others carried 24, 40, 19 and 52. */
    @Test void theBoardsInThePackLightWhatTheyCan() {
        java.util.function.Predicate<String> none = item -> false;
        assertEquals(12, SmeltPlan.lit(16, 4, java.util.Map.of("oak_planks", 8), none));
        assertEquals(new SmeltPlan.Fuel("oak_planks", 8), SmeltPlan.fuel(12, java.util.Map.of("oak_planks", 8), none).orElseThrow());
        assertEquals(15, SmeltPlan.lit(16, 1, java.util.Map.of("coal", 1, "oak_planks", 10), none));
        assertEquals(16, SmeltPlan.lit(16, 1, java.util.Map.of("coal", 2), none), "all of it when there is enough");
        assertEquals(6, SmeltPlan.lit(12, 6, java.util.Map.of("oak_planks", 6), none), "panes come in sixes");
        // Six boards are one coal's worth. With fewer the crew is asked.
        assertEquals(0, SmeltPlan.lit(16, 1, java.util.Map.of("oak_planks", 5), none));
        assertEquals(3, SmeltPlan.lit(3, 1, java.util.Map.of("oak_planks", 5), none), "a small load needs no more than that");
        assertEquals(0, SmeltPlan.lit(16, 1, java.util.Map.of("cobblestone", 26), none));
        assertEquals(0, SmeltPlan.lit(0, 1, java.util.Map.of("coal", 1), none));
    }

    @Test void theCrewIsAskedForBoardsBeforeAnybodyWalksToTheGrove() {
        // Largest spare of each kind in one pack. 26 stones want 18 boards.
        assertEquals(List.of(java.util.Map.entry("oak_planks", 18), java.util.Map.entry("oak_log", 5)),
                SiteKiln.wood(java.util.Map.of("oak_planks", 52, "oak_log", 15), 26));
        // Nineteen boards light a load and a half of the four. That is no reason to walk 75 blocks.
        assertEquals(List.of(java.util.Map.entry("oak_planks", 43)), SiteKiln.wood(java.util.Map.of("oak_planks", 19), 64));
        assertEquals(List.of(java.util.Map.entry("spruce_planks", 43), java.util.Map.entry("birch_planks", 43)),
                SiteKiln.wood(java.util.Map.of("birch_planks", 8, "spruce_planks", 30, "oak_log", 1), 64), "the fullest pack first");
        assertEquals(List.of(), SiteKiln.wood(java.util.Map.of("oak_planks", 5), 26));
        assertEquals(List.of(java.util.Map.entry("oak_planks", 2)), SiteKiln.wood(java.util.Map.of("oak_planks", 2), 3));
    }

    /** Ground course of the cottage: sixty-four stone bricks. The whole house takes some 230 pieces through the fire. */
    @ParameterizedTest
    @CsvSource({"64,1,0,15,5", "64,4,0,15,8", "230,1,0,15,9", "230,4,0,15,15", "230,0,0,15,9", "230,4,0,8,8",
            // Never one that eight pieces do not fill, but the two of the drawing are free.
            "16,4,0,15,2", "8,4,0,15,1", "1,9,0,15,1", "8,1,2,15,2", "0,4,0,15,1", "230,1,9,8,8"})
    void aFurnaceIsMadeWhenItSavesMoreThanItsStonesCost(int due, int diggers, int drawn, int most, int row) {
        assertEquals(row, SmeltPlan.row(due, diggers, drawn, most));
    }

    @Test void aWallThatWaitsGetsEightIntoEveryFurnace() {
        var stone = SmeltPlan.product("stone_bricks");
        assertEquals(8, SmeltPlan.split(16, stone, 26, 2, false));
        assertEquals(8, SmeltPlan.split(16, stone, 34, 1, true));
        assertEquals(16, SmeltPlan.split(16, stone, 26, 1, false), "with a single furnace all of it goes in");
        assertEquals(8, SmeltPlan.split(8, stone, 26, 2, false));
        assertEquals(12, SmeltPlan.split(18, SmeltPlan.product("glass_pane"), 40, 2, false), "panes come in sixes");
        // Ten stones for two furnaces: four in each and none of the other two, which would make no brick.
        assertEquals(4, SmeltPlan.split(8, SmeltPlan.product("stone"), 10, 2, false));
        assertEquals(4, SmeltPlan.split(8, SmeltPlan.product("stone"), 6, 1, false));
        assertEquals(8, SmeltPlan.split(8, SmeltPlan.product("stone"), 2, 1, false), "too few for one brick, so there is no fire yet");
        assertEquals(5, SmeltPlan.split(8, SmeltPlan.product("glass"), 10, 2, false));
    }

    /** Five diggers of a scene come with 47 stones: three furnaces and 23 for them, and not two with 31 on top of each other. */
    @Test void twelveStonesPayForAFurnaceWhileTheWallWaits() {
        assertEquals(12, SmeltPlan.price(true, 19));
        assertEquals(16, SmeltPlan.price(true, 20), "twenty are enough");
        assertEquals(16, SmeltPlan.price(false, 0));
        int more = SmeltPlan.price(false, 0) - SmeltPlan.price(true, 0);
        assertEquals(1, SiteKiln.furnaces(12 + more, 8, 20, true));
        assertEquals(1, SiteKiln.furnaces(24 + more, 8, 20, true), "sixteen are left for it, and not four for each of two");
        assertEquals(2, SiteKiln.furnaces(28 + more, 8, 20, true));
        assertEquals(3, SiteKiln.furnaces(47 + more, 8, 20, true));
        var stone = SmeltPlan.product("stone");
        assertEquals(4, SmeltPlan.split(8, stone, 23, 3, false));
        assertEquals(8, SmeltPlan.split(8, stone, 19, 2, false));
        assertEquals(8, SmeltPlan.split(8, stone, 11, 1, false));
    }

    /** Half of all loads at a lodge of the 25th were four stones, with a hundred more at the site. */
    @Test void stonesWithoutWoodGoInByFours() {
        var stone = SmeltPlan.product("stone");
        assertEquals(8, SmeltPlan.unlit(stone, 11, 60, 0, 8));
        assertEquals(4, SmeltPlan.unlit(stone, 7, 60, 0, 8));
        assertEquals(3, SmeltPlan.unlit(stone, 3, 60, 0, 8), "a few are better there than down in the pit");
        assertEquals(4, SmeltPlan.unlit(stone, 7, 60, 3, 16), "three of a load are left, and the fourth one is done");
        assertEquals(4, SmeltPlan.unlit(stone, 11, 2, 0, 8), "no more bricks than still have to burn");
        assertEquals(3, SmeltPlan.unlit(stone, 3, 1, 2, 8), "in one go, though the others have promised all but one");
        assertEquals(0, SmeltPlan.unlit(stone, 11, 60, 14, 16), "nine would stay in the pack");
        assertEquals(1, SmeltPlan.unlit(stone, 1, 60, 5, 8), "a rest goes to the others");
        assertEquals(3, SmeltPlan.unlit(SmeltPlan.product("glass"), 11, 60, 5, 8), "every pane counts");
        assertEquals(0, SmeltPlan.unlit(stone, 11, 0, 0, 8));
        assertEquals(0, SmeltPlan.unlit(stone, 11, 60, 16, 16));
        assertEquals(4, SmeltPlan.fours(stone, 7));
        assertEquals(3, SmeltPlan.fours(stone, 3));
        assertEquals(7, SmeltPlan.fours(SmeltPlan.product("glass"), 7));
        assertEquals(4, SmeltPlan.burns("oak_planks", 3, 0, 0));
        assertEquals(8, SmeltPlan.burns("coal", 1, 0, 0));
        assertEquals(1, SmeltPlan.burns("oak_planks", 0, 1, 0), "just lit, and half of it is left for the next one");
        assertEquals(3, SmeltPlan.burns("oak_planks", 1, 2 / 3f, 0.5f), "a second board on top wastes nothing");
        assertEquals(0, SmeltPlan.burns("oak_planks", 0, 1 / 3f, 0), "the last flame gets no stone through");
        assertEquals(0, SmeltPlan.burns(null, 0, 0, 0));
        assertEquals(901, SmeltPlan.slot("oak_planks", 4, 0), "the fourth one begins to burn, and the slot is empty");
        assertEquals(0, SmeltPlan.slot("oak_planks", 0, 0.5f));
    }

    /** Everybody had some thirty sand out of the plot in the pack, so nobody passed for one without stones, and three furnaces stayed in the packs. */
    @Test void theSandOfThePlotIsNoStone() {
        var held = java.util.Map.of("sand", 31, "red_sand", 2, "cobblestone", 3, "furnace", 1);
        assertEquals(3, SiteKiln.raw(held, SmeltPlan.product("stone")));
        assertEquals(33, SiteKiln.raw(held, SmeltPlan.product("glass")));
        assertEquals(36, SiteKiln.raw(held));
    }

    @Test void theLastStonesGoIntoTheWholeRow() {
        var stone = SmeltPlan.product("stone");
        assertEquals(4, SmeltPlan.last(12, stone, 11));
        assertEquals(4, SmeltPlan.last(1, stone, 11));
        assertEquals(8, SmeltPlan.last(45, stone, 11));
        assertEquals(20, SmeltPlan.last(184, stone, 11), "no limit while much is left");
        assertEquals(12, SmeltPlan.last(12, stone, 1));
        assertEquals(2, SmeltPlan.last(12, SmeltPlan.product("glass"), 6));
    }

    @Test void whereMuchLiesEveryFurnaceGetsAFullCoalAndMore() {
        var stone = SmeltPlan.product("stone_bricks");
        assertTrue(SmeltPlan.crowded(118, 4, 3));
        assertFalse(SmeltPlan.crowded(54, 4, 3), "seven furnaces take fifty-six");
        assertFalse(SmeltPlan.crowded(0, 0, 0));
        assertEquals(8, SmeltPlan.full(100, stone, 11, 4, 6), "and not four into each of two");
        assertEquals(12, SmeltPlan.full(100, stone, 54, 4, 6), "all of the pack at once");
        assertEquals(16, SmeltPlan.full(100, stone, 54, 1, 6));
        assertEquals(8, SmeltPlan.full(100, stone, 54, 1, 16), "its share of the last hundred");
        assertEquals(8, SmeltPlan.full(10, stone, 54, 1, 6), "no more than the house takes, in whole bricks");
        assertEquals(4, SmeltPlan.full(100, stone, 5, 1, 6));
        assertEquals(2, SmeltPlan.full(2, SmeltPlan.product("glass"), 30, 3, 6));
    }

    @Test void stonesTooManyBecomeFurnacesWhileTheWallWaits() {
        assertEquals(15, SmeltPlan.spare(15, 150, 0, 15));
        assertEquals(15, SmeltPlan.spare(15, 150, -40, 15), "the wall needs them all");
        assertEquals(19, SmeltPlan.spare(15, 150, 39, 15), "four for thirty-two");
        assertEquals(19, SmeltPlan.spare(15, 150, 116, 15), "a hundred and fifty pieces fill no more");
        assertEquals(32, SmeltPlan.spare(28, 2000, 400, 28));
        assertEquals(8, SmeltPlan.spare(8, 20, 100, 8), "nor does the end of the house");
        assertEquals(15, SmeltPlan.spare(15, 150, 39, 11), "four are not made yet, and they take thirty-two");
        assertEquals(16, SmeltPlan.spare(15, 150, 40, 11));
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
        assertEquals(8, SmeltPlan.kilns(80, 10));
        assertEquals(9, SmeltPlan.kilns(100, 10));
        assertEquals(25, SmeltPlan.kilns(298, 25), "a lodge");
        assertEquals(32, SmeltPlan.kilns(440, 10));
        assertEquals(32, SmeltPlan.kilns(20_000, 25));
        // Two people do not spend the day on furnaces.
        assertEquals(8, SmeltPlan.kilns(440, 2));
        assertEquals(14, SmeltPlan.kilns(440, 4));
        // A thousand pieces in full loads, one for each furnace.
        assertEquals(16, SmeltPlan.batch(SmeltPlan.product("stone"), 1000, 0, 0, 21));
    }

    @Test void whoeverHasBurntStonesMakesAllTheBricksThatTheHouseTakes() {
        // Twenty-two stones beside a log, 111 bricks open and thirteen in the packs. They stayed stones for a thousand ticks.
        assertEquals(20, SmeltPlan.byHand(22 / 4, 4, 111, 13));
        assertEquals(4, SmeltPlan.byHand(1, 4, 111, 13), "four are a craft, whatever is open");
        assertEquals(0, SmeltPlan.byHand(0, 4, 111, 13), "three are not");
        assertEquals(4, SmeltPlan.byHand(5, 4, 15, 13), "two are missing, and four come out of one craft");
        assertEquals(0, SmeltPlan.byHand(5, 4, 13, 13), "a mate has the last ones");
        assertEquals(0, SmeltPlan.byHand(5, 4, 9, 13));
        // Four of clay make one block.
        assertEquals(2, SmeltPlan.byHand(8 / 4, 1, 30, 0));
    }

    @Test void onlyWhatIsMadeByFoursIsMadeInTheHand() {
        for (var item : List.of("stone_bricks", "bricks", "nether_bricks")) assertTrue(SmeltPlan.whole(SmeltPlan.product(item).id()), item);
        assertFalse(SmeltPlan.whole(SmeltPlan.product("glass_pane").id()));
    }

    @Test void theWoodForTheFireGoesAlongToTheRock() {
        assertEquals(22, SiteKiln.unlit(java.util.Map.of(), "cobblestone", 45, 200), "the other half becomes furnaces");
        assertEquals(12, SiteKiln.unlit(java.util.Map.of(), "cobblestone", 45, 12), "and some is for the wall as it is");
        assertEquals(0, SiteKiln.unlit(java.util.Map.of(), "cobblestone", 45, 0));
        assertEquals(30, SiteKiln.unlit(java.util.Map.of(), "sand", 30, 96));
        assertEquals(32, SiteKiln.unlit(java.util.Map.of(), "sand", 64, 96), "no more than four furnaces take at first");
        assertEquals(10, SiteKiln.unlit(java.util.Map.of("oak_log", 2), "cobblestone", 45, 200));
        assertEquals(0, SiteKiln.unlit(java.util.Map.of("oak_planks", 10), "cobblestone", 45, 200), "seven more are not worth a stop");
        assertEquals(0, SiteKiln.unlit(java.util.Map.of("coal", 2), "cobblestone", 45, 200));
        assertEquals(0, SiteKiln.unlit(java.util.Map.of(), "cobblestone", 8, 8));
        assertEquals(0, SiteKiln.unlit(java.util.Map.of(), "oak_log", 45, 0), "wood is not burnt for itself");
    }

    @Test void whoeverHandsAFurnaceOverHasItsOwnFireFirst() {
        // Sixty-seven stones, two trees and three furnaces: all of them are lit by the same hands.
        assertEquals(0, SiteKiln.spare(java.util.Map.of("cobblestone", 43, "oak_log", 8, "furnace", 3), "furnace"));
        assertEquals(0, SiteKiln.spare(java.util.Map.of("cobblestone", 43, "oak_log", 1, "furnace", 2), "furnace"), "mates light what this one has no wood for");
        assertEquals(1, SiteKiln.spare(java.util.Map.of("cobblestone", 20, "oak_log", 3, "furnace", 3), "furnace"));
        assertEquals(1, SiteKiln.spare(java.util.Map.of("cobblestone", 8, "coal", 5, "furnace", 2), "furnace"));
        assertEquals(0, SiteKiln.spare(java.util.Map.of("cobblestone", 43, "furnace", 1), "furnace"));
        assertEquals(1, SiteKiln.spare(java.util.Map.of("cobblestone", 6, "furnace", 1), "furnace"), "six stones are no load");
        assertEquals(1, SiteKiln.spare(java.util.Map.of("oak_log", 5, "furnace", 1), "furnace"));
        assertEquals(0, SiteKiln.spare(java.util.Map.of("sand", 4, "furnace", 1), "furnace"));
        // Fuel is counted as before.
        assertEquals(3, SiteKiln.spare(java.util.Map.of("cobblestone", 16, "coal", 5), "coal"));
        assertEquals(8, SiteKiln.spare(java.util.Map.of("cobblestone", 16, "oak_planks", 19), "oak_planks"));
    }

    @Test void theAnswerForAnItemIsWorkedOutOnce() {
        assertSame(SmeltPlan.product("stone_brick_stairs"), SmeltPlan.product("stone_brick_stairs"));
        assertNotNull(SmeltPlan.product("stone_brick_stairs"));
        assertNull(SmeltPlan.product("oak_planks"));
        assertNull(SmeltPlan.product("oak_planks"));
    }
}
