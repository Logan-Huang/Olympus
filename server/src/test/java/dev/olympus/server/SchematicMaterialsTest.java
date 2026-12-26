package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SchematicMaterialsTest {
    @Test void extraGlassCanBurnOnlyBudgetedBoards() {
        var bag = Map.of("sand",8,"spruce_planks",14);
        assertEquals(0, SchematicMaterials.heatable("glass",8,bag,0));
        assertEquals(1, SchematicMaterials.heatable("glass",8,bag,1));
        assertEquals(3, SchematicMaterials.heatable("glass",8,bag,2));
        assertEquals(5, SchematicMaterials.heatable("glass",5,bag,8));
        assertEquals(0, SchematicMaterials.heatable("glass",8,Map.of("gravel",1),4));
    }

    @Test void shareOnlyUsableStacksAndKeepAWorkingHalf() {
        assertEquals(0, SchematicMaterials.passAlong("spruce_log",8,1));
        assertEquals(0, SchematicMaterials.passAlong("glass",3,40));
        assertEquals(2, SchematicMaterials.passAlong("glass",5,40));
        assertEquals(4, SchematicMaterials.passAlong("spruce_planks",64,32));
        assertEquals(1, SchematicMaterials.passAlong("spruce_log",6,3));
        assertEquals(0, SchematicMaterials.passAlong("diamond",16,20));
    }
    @Test void shareOnlySpareFuelForAnUnfundedBatch() {
        var coal = Map.of("coal",2);
        var sand = Map.of("sand",8);
        assertEquals("coal",SchematicMaterials.shareFuel(8,coal,sand));
        assertEquals("charcoal",SchematicMaterials.shareFuel(1,Map.of("charcoal",2),Map.of("red_sand",1)));
        assertNull(SchematicMaterials.shareFuel(0,coal,sand));
        assertNull(SchematicMaterials.shareFuel(8,Map.of("coal",1),sand));
        assertNull(SchematicMaterials.shareFuel(8,coal,Map.of("sand",8,"charcoal",1)));
        assertNull(SchematicMaterials.shareFuel(8,coal,Map.of("sand",1)));
    }

    @Test void parallelSupplyReservesOnlyRealLoads() {
        assertEquals(8, SchematicMaterials.kilnShare(64,0));
        assertEquals(2, SchematicMaterials.kilnShare(50,48));
        assertEquals(0, SchematicMaterials.kilnShare(50,51));
        var supplies = Map.of("sand",14,"cobblestone",13,"coal",1,"stone",2);
        assertEquals(8, SchematicMaterials.heatable("glass",64,supplies));
        assertEquals(6, SchematicMaterials.heatable("stone_bricks",8,supplies));
        assertEquals(2, SchematicMaterials.heatable("stone_bricks",1,supplies));
        assertEquals(0, SchematicMaterials.heatable("stone_bricks",8,Map.of("cobblestone",2,"coal",1)));
        assertEquals(0, SchematicMaterials.heatable("glass",8,Map.of("sand",12)));
        assertEquals(12, SchematicMaterials.timberTrips(25,130));
        assertEquals(1, SchematicMaterials.timberTrips(25,3));
        assertEquals(1, SchematicMaterials.timberTrips(3,130));
        assertEquals(1, SchematicMaterials.timberTrips(5,130));
    }

    @Test void eachCellCostsOneUnitAndOnlyWholeRunsAreFunded() {
        var slate = List.of("cobbled_deepslate");
        var polish = new Recipe("polish", Kind.CRAFT, "polished_deepslate", 4, 2, 2,
                List.of(slate, slate, slate, slate));
        assertEquals(slate, SchematicMaterials.allocate(polish, Map.of("cobbled_deepslate", 3)).missing());
        assertEquals(15, SchematicMaterials.allocate(polish, Map.of("cobbled_deepslate", 63)).affordable());
        assertEquals(16, SchematicMaterials.allocate(polish, Map.of("cobbled_deepslate", 64)).affordable());
        var types = List.of("oak_planks", "spruce_planks");
        var sticks = new Recipe("sticks", Kind.CRAFT, "stick", 4, 1, 2, List.of(types, types));
        assertEquals(types, SchematicMaterials.allocate(sticks, Map.of("oak_planks", 1, "spruce_planks", 1)).inputs());
    }

    @Test void stickCraftLeavesAnEntireFenceBatchInThePack() {
        var routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        for (var wood : List.of("spruce", "birch")) {
            String boards = wood + "_planks";
            String spare = wood.equals("spruce") ? "birch_planks" : "spruce_planks";
            var bill = Map.of(wood + "_fence", 3);
            var stock = new java.util.HashMap<>(Map.of(boards, 4, spare, 2));
            var quote = SchematicMaterials.plan(bill, stock, routes, wood + "_log");
            assertTrue(quote.gather().isEmpty());
            var sticks = quote.steps().stream().filter(s -> s.recipe().output().equals("stick")).findFirst().orElseThrow();
            assertEquals(List.of(spare, spare), sticks.inputs());
            var run = SchematicMaterials.allocate(sticks, stock);
            assertEquals(sticks.inputs(), run.inputs());
            assertEquals(1, run.affordable());
            for (var id : run.inputs()) stock.merge(id, -1, Integer::sum);
            stock.put("stick", sticks.recipe().count());
            var after = SchematicMaterials.plan(bill, stock, routes, wood + "_log");
            assertTrue(after.gather().isEmpty(), after.toString());
            assertEquals(1, SchematicMaterials.allocate(after.steps().getLast(), stock).affordable());
        }
    }

    @Test void identicalPacksHonorOppositeFenceOrdersAndRecheckMissingBoards() {
        var routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        var stock = Map.of("spruce_planks", 4, "birch_planks", 4);
        var spruce = SchematicMaterials.plan(Map.of("spruce_fence", 3), stock, routes).steps().getFirst();
        var birch = SchematicMaterials.plan(Map.of("birch_fence", 3), stock, routes).steps().getFirst();
        assertEquals(spruce.recipe(), birch.recipe());
        assertEquals(List.of("birch_planks", "birch_planks"), SchematicMaterials.allocate(spruce, stock).inputs());
        assertEquals(List.of("spruce_planks", "spruce_planks"), SchematicMaterials.allocate(birch, stock).inputs());
        assertEquals(1, SchematicMaterials.allocate(spruce, stock).affordable());
        var shortPack = Map.of("spruce_planks", 4, "birch_planks", 1);
        var missing = SchematicMaterials.allocate(spruce, shortPack);
        assertEquals(0, missing.affordable());
        assertEquals(List.of("birch_planks"), missing.missing());
        assertTrue(missing.inputs().isEmpty());
        assertEquals(2, SchematicMaterials.allocate(spruce.recipe(), shortPack).affordable());
    }

    @Test void boardsOwedToTheWallAreClaimedBeforeAnEarlierFenceBuysSticks() {
        var routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        var bill = Map.of("spruce_fence", 3, "spruce_planks", 2);
        var stock = Map.of("spruce_planks", 6, "birch_planks", 2);
        var quote = SchematicMaterials.plan(bill, stock, routes, "spruce_log");
        assertEquals(Map.of("spruce_planks", 2), quote.fromStock());
        assertTrue(quote.gather().isEmpty(), quote.toString());
        assertEquals(List.of("birch_planks", "birch_planks"), quote.steps().getFirst().inputs());
    }

    @Test void quartzIsGatheredRawAndChargedThroughBothRecipeSteps() {
        var raw = List.of("quartz");
        var recipes = List.of(
                new Recipe("minecraft:quartz_block", Kind.CRAFT, "quartz_block", 1, 2, 2,
                        List.of(raw, raw, raw, raw)),
                new Recipe("minecraft:smooth_quartz", Kind.SMELT, "smooth_quartz", 1, 0, 0,
                        List.of(List.of("quartz_block"))));
        var plan = SchematicMaterials.plan(Map.of("smooth_quartz", 3), Map.of("quartz_block", 1, "quartz", 2),
                recipes, Set.of("quartz"), Set.of(Kind.CRAFT, Kind.SMELT));
        assertEquals(Map.of("quartz", 6), plan.gather());
        assertTrue(plan.missing().isEmpty());
        assertFalse(SchematicMaterials.sourceable("smooth_quartz", recipes, Set.of("quartz"), Set.of(Kind.CRAFT)));
    }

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

    @Test void threeWorkersCanShareTheRemainingSandstoneWithoutOverbooking() {
        int a = SchematicMaterials.fieldShare(58, 3, 0);
        int b = SchematicMaterials.fieldShare(58, 3, a);
        int c = SchematicMaterials.fieldShare(58, 3, a + b);
        assertEquals(List.of(20, 20, 18), List.of(a,b,c));
        assertEquals(0, SchematicMaterials.fieldShare(58, 3, a + b + c));
        assertEquals(6, SchematicMaterials.fieldShare(6, 25, 0));
        assertEquals(64, SchematicMaterials.fieldShare(180, 1, 0));
    }

    @Test void reservesTimberByWholeBatchesAcrossWorkers() {
        // Sixteen stairs need four runs. Rounding up a third of the item count per worker would make six.
        int first = SchematicMaterials.share(16, 3, 0, 4);
        int second = SchematicMaterials.share(16, 3, first, 4);
        assertEquals(8, first);
        assertEquals(8, second);
        assertEquals(0, SchematicMaterials.share(16, 3, first + second, 4));
        assertEquals(3, SchematicMaterials.share(1, 3, 0, 3), "one door requires one three-door craft");
        assertEquals(0, SchematicMaterials.share(1, 3, 3, 3), "spare doors don't authorize a second craft");
        assertEquals(6, SchematicMaterials.share(16, 3, 12, 6), "a partial slab run is paid in full");
        assertEquals(30, SchematicMaterials.share(192, 3, 0, 6), "the supply skill accepts 32 items at a time");
        assertEquals(16, SchematicMaterials.share(192, 3, 0, 2), "the joinery skill makes at most eight runs");
    }

    @Test void usesRealRecipeBatchesAndPricesOnlyTheRequiredBoards() {
        var plan = SchematicMaterials.plan(Map.of("oak_stairs", 16, "oak_planks", 1), Map.of(), BOOK, SOURCES, SKILLS);
        assertEquals(Map.of("oak_log", 7), plan.gather(), "25 planks require seven logs");
        assertEquals(4, plan.steps().stream().filter(step -> step.recipe().output().equals("oak_stairs"))
                .mapToInt(SchematicMaterials.Step::batches).sum());
    }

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
