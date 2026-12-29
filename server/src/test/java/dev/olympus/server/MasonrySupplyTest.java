package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MasonrySupplyTest {
    private static final String WALL = "mossy_cobblestone";
    private static final String MOSS = "moss_block", VINE = "vine", ROCK = "cobblestone";
    private static final Recipe GROWN = new Recipe("from_moss", Kind.CRAFT, WALL, 1, 0, 0,
            List.of(List.of(ROCK), List.of(MOSS)));
    private static final Recipe SHEARED = new Recipe("from_vine", Kind.CRAFT, WALL, 1, 0, 0,
            List.of(List.of(ROCK), List.of(VINE)));
    private static final Set<String> RAW = Set.of(ROCK, MOSS, VINE);
    private static final Set<Kind> CRAFT = Set.of(Kind.CRAFT);
    private static final Recipe GLASS = new Recipe("glass", Kind.SMELT, "glass", 1, 0, 0, List.of(List.of("sand", "red_sand")));
    private static final Recipe PANES = new Recipe("pane", Kind.CRAFT, "glass_pane", 16, 3, 2, Collections.nCopies(6, List.of("glass")));

    @Test void leaveShortFieldTripsForSomeoneWhoCanDepart() {
        assertFalse(SchematicSupply.fieldReady(7.73f, 17, false));
        assertFalse(SchematicSupply.fieldReady(10, 20, true));
        assertFalse(SchematicSupply.fieldReady(15, 11, false));
        assertFalse(SchematicSupply.fieldReady(15, 0, true));
        assertTrue(SchematicSupply.fieldReady(15, 11, true));
        assertFalse(SchematicSupply.fieldReady(15, 12, false));
        assertTrue(SchematicSupply.fieldReady(15, 13, false));
        assertFalse(SchematicSupply.fieldReady(12, 17, false));
        assertTrue(SchematicSupply.fieldReady(12, 17, true));
        assertTrue(SchematicSupply.fieldReady(11, 18, false));
        assertFalse(SchematicSupply.fieldReady(10, 13, true));
        for (int health = 1; health <= 20; health++) for (int food = 1; food <= 20; food++) {
            assertEquals(health > 10 && !MealPolicy.low(food, health), SchematicSupply.fieldReady(health, food, false));
            assertEquals(health > 10, SchematicSupply.fieldReady(health, food, true));
        }
    }

    @Test void onePieceOfRockAndOneRealPlantForEveryMossyBlock() {
        for (var book : List.of(List.of(GROWN, SHEARED), List.of(SHEARED, GROWN))) {
            var paid = SchematicMaterials.plan(Map.of(WALL, 34), Map.of(ROCK, 33, MOSS, 15, VINE, 19), book, RAW, CRAFT);
            assertEquals(Map.of(ROCK, 1), paid.gather());
            assertTrue(paid.missing().isEmpty());
            assertEquals(15, batches(paid, GROWN));
            assertEquals(19, batches(paid, SHEARED));
            var shortfall = SchematicMaterials.plan(Map.of(WALL, 34), Map.of(ROCK, 34, MOSS, 15, VINE, 18),
                    SchematicMaterials.routes(book, RAW, Set.of(MOSS), CRAFT));
            assertEquals(Map.of(VINE, 1), shortfall.gather());
            assertTrue(shortfall.shut().isEmpty());
            assertEquals(34, batches(shortfall, GROWN) + batches(shortfall, SHEARED));
        }
    }

    @Test void aWorkerStayingAtHomeCanSmeltOnlyHeldOreWithFuel() {
        var pack = Map.of("raw_iron", 10, "iron_ingot", 1, "coal", 1);
        assertEquals(1, SchematicSupply.localOre("iron_ingot", 2, pack));
        assertEquals(8, SchematicSupply.localOre("iron_ingot", 16, pack));
        assertEquals(0, SchematicSupply.localOre("iron_ingot", 1, pack));
        assertEquals(0, SchematicSupply.localOre("gold_ingot", 1, pack));
        assertEquals(0, SchematicSupply.localOre("raw_iron", 16, pack));
        assertEquals(0, SchematicSupply.localOre("copper_ingot", 1, Map.of("raw_copper", 1)));
    }

    @Test void fireClayBeforeAnotherTripAndLeaveTheFurnaceForOthersWithoutAWholeUnit() {
        var blocks = SmeltPlan.product("bricks");
        assertEquals(4, SiteKiln.brickLoad(SmeltPlan.product("brick"), 16, 4, 0));
        assertEquals(4, SiteKiln.brickLoad(blocks, 16, 7, 0));
        assertEquals(3, SiteKiln.brickLoad(blocks, 16, 3, 1));
        assertEquals(0, SiteKiln.brickLoad(blocks, 16, 3, 0));
        assertEquals(0, SiteKiln.brickLoad(blocks, 16, 0, 0));
        assertEquals(8, SiteKiln.brickLoad(SmeltPlan.product("brick_wall"), 8, 24, 0));
        assertEquals(3, SiteKiln.brickLoad(SmeltPlan.product("flower_pot"), 3, 4, 0));
    }

    @Test void thePassingClayLoadCanActuallyStartABulkSmelt() {
        var bill = Map.of("brick", 51);
        var brick = new Recipe("brick", Kind.SMELT, "brick", 1, 0, 0, List.of(List.of("clay_ball")));
        var routes = SchematicMaterials.routes(List.of(brick), Set.of("clay_ball"), SchematicPlan.BENCH);
        var want = WayWant.of(Map.of("clay_ball", 51), "spruce_log", item -> true).getFirst();
        var pack = Map.of(want.item(), want.count());
        var stock = new SupplyPlan.Stock(pack, pack, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0);
        var plan = new SupplyPlan(bill, bill, bill, stock, 25, routes, null);
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "brick", 8), plan.next(pack, load -> true));
        assertEquals(43, plan.gather().get("clay_ball"));
    }

    private static int batches(SchematicMaterials.Plan plan, Recipe recipe) {
        return plan.steps().stream().filter(s -> s.recipe().equals(recipe)).mapToInt(SchematicMaterials.Step::batches).sum();
    }

    @Test void anEquippedWorkerUsesARealNearbyVineBeforeADistantMossHint() {
        var map = new ForageMap();
        var book = List.of(GROWN, SHEARED);
        map.remember("azalea_leaves", 18, 72, 0, 20);
        map.remember(VINE, 45, 72, 0, 20);
        assertEquals(SHEARED, MossRecipes.choose(book, Map.of(), true, map, 0, 0, 21));
        assertEquals(GROWN, MossRecipes.choose(book, Map.of(), false, map, 0, 0, 21));
        assertEquals(GROWN, MossRecipes.choose(book, Map.of(MOSS, 1), true, map, 0, 0, 21));
        assertEquals(GROWN, MossRecipes.choose(List.of(GROWN), Map.of(VINE, 1), true, map, 0, 0, 21));
        map.remember(MOSS, 30, 70, 0, 22);
        assertEquals(GROWN, MossRecipes.choose(book, Map.of(), true, map, 0, 0, 23));
        map.checked(MOSS, map.lead(MOSS, 0, 0, 0, 0, 100, 23), 23);
        assertEquals(SHEARED, MossRecipes.choose(book, Map.of(), true, map, 0, 0, 24));
    }

    @Test void neitherDistantSightingsNorLookalikeRecipesInventAnAlternative() {
        var map = new ForageMap();
        map.remember(VINE, MaterialTrip.KNOWN + 1, 70, 0, 1);
        assertEquals(GROWN, MossRecipes.choose(List.of(GROWN, SHEARED), Map.of(), false, map, 0, 0, 2));
        var wrong = new Recipe("other", Kind.CRAFT, WALL, 1, 0, 0,
                List.of(List.of("stone"), List.of(VINE)));
        assertNull(MossRecipes.choose(List.of(wrong), Map.of(), true, map, 0, 0, 2));
        map.departed(VINE, 0);
        assertEquals(GROWN, MossRecipes.choose(List.of(GROWN, SHEARED), Map.of(), true, map, 0, 0, 2));
    }

    @Test void noSubstitutionWithoutTheRecipeAndNoDoubleSpending() {
        var onlyMoss = SchematicMaterials.plan(Map.of(WALL, 34), Map.of(ROCK, 34, VINE, 34),
                List.of(GROWN), RAW, CRAFT);
        assertEquals(Map.of(MOSS, 34), onlyMoss.gather());
        var reserved = SchematicMaterials.plan(Map.of(WALL, 34, MOSS, 1), Map.of(ROCK, 34, MOSS, 1, VINE, 33),
                List.of(GROWN, SHEARED), RAW, CRAFT);
        assertEquals(1, reserved.fromStock().get(MOSS));
        assertEquals(1, reserved.gather().values().stream().mapToInt(Integer::intValue).sum());
        var trellis = SchematicMaterials.plan(Map.of(WALL, 34, VINE, 1), Map.of(ROCK, 34, MOSS, 34, VINE, 1),
                List.of(SHEARED, GROWN), RAW, CRAFT);
        assertEquals(1, trellis.fromStock().get(VINE));
        assertEquals(34, batches(trellis, GROWN));
        assertTrue(trellis.gather().isEmpty());
        var noRock = SchematicMaterials.plan(Map.of(WALL, 34), Map.of(VINE, 34),
                List.of(GROWN, SHEARED), Set.of(VINE, MOSS), CRAFT);
        assertEquals(Map.of(WALL, 34), noRock.missing());
        assertTrue(noRock.steps().isEmpty());
    }

    @Test void benchWallPotAndPanesChargeWholeRunsAfterUsingStock() {
        var fired = List.of(
                new Recipe("brick", Kind.SMELT, "brick", 1, 0, 0, List.of(List.of("clay_ball"))),
                new Recipe("bricks", Kind.CRAFT, "bricks", 1, 2, 2, Collections.nCopies(4, List.of("brick"))),
                new Recipe("wall", Kind.CRAFT, "brick_wall", 6, 3, 2, Collections.nCopies(6, List.of("bricks"))),
                new Recipe("pot", Kind.CRAFT, "flower_pot", 1, 3, 2,
                        List.of(List.of("brick"), List.of(), List.of("brick"), List.of(), List.of("brick"), List.of())),
                GLASS, PANES);
        var bill = Map.of("bricks", 6, "brick_wall", 1, "flower_pot", 1, "glass_pane", 4);
        var raw = Set.of("sand", "red_sand", "clay_ball");
        var plan = SchematicMaterials.plan(bill, Map.of("glass", 2), fired, raw, SchematicPlan.BENCH);
        assertEquals(Map.of("clay_ball", 51, "sand", 4), plan.gather());
        var mixed = SchematicMaterials.plan(bill, Map.of("glass", 2, "sand", 2, "red_sand", 2, "brick", 3),
                fired, raw, SchematicPlan.BENCH);
        assertEquals(Map.of("clay_ball", 48), mixed.gather());
        assertEquals(4, batches(mixed, GLASS));
        assertEquals(List.of("sand", "red_sand"), mixed.steps().stream().filter(step -> step.recipe().equals(GLASS))
                .map(step -> step.inputs().getFirst()).toList());
    }

    @Test void aWallUsesBrickBlocksButThePotStillNeedsLooseBricks() {
        var wall = SmeltPlan.product("brick_wall");
        var pot = SmeltPlan.product("flower_pot");
        var blocks = Map.of("bricks", 6, "crafting_table", 1);
        assertEquals(wall.in(), SiteKiln.fired("brick_wall", wall, blocks));
        assertEquals(0, SiteKiln.fired("flower_pot", pot, blocks));
        var almost = Map.of("bricks", 5, "brick", 3);
        assertEquals(1, wall.in() - SiteKiln.fired("brick_wall", wall, almost));
        assertEquals(pot.in(), SiteKiln.fired("flower_pot", pot, almost));
        assertEquals(3, SiteKiln.fired("bricks", SmeltPlan.product("bricks"), almost));
        assertEquals(0, SiteKiln.fired("brick", SmeltPlan.product("brick"), almost));
    }

    @Test void subtractIntermediateStockBeforeRoundingTheNextRecipe() {
        var pack = Map.of("iron_nugget", 5, "torch", 4, "raw_iron", 3, "bricks", 5, "brick", 7);
        int nuggets = SchematicSupply.craftDue("iron_nugget", 4 * 8, 1, pack);
        assertEquals(3, Math.ceilDiv(nuggets, 9));
        assertEquals(1, SchematicSupply.craftDue("bricks", 6, 1, pack));
        assertEquals(0, SchematicSupply.craftDue("bricks", 1, 1, pack));
        assertEquals(6, SchematicSupply.craftDue("bricks", 6, 0, pack));
    }

    private static SupplyPlan.Load panes(Map<String, Integer> pack) {
        var bill = Map.of("glass_pane", 4);
        var stock = new SupplyPlan.Stock(pack, pack, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0);
        var routes = SchematicMaterials.routes(List.of(PANES, GLASS), Set.of("sand", "red_sand"), SchematicPlan.BENCH);
        return new SupplyPlan(bill, bill, bill, stock, 25, routes, null).next(pack, load -> true);
    }

    @Test void lastPanesGetOneColourPerFurnaceBeforeTheBench() {
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "glass", 2),
                panes(Map.of("glass", 2, "sand", 2, "red_sand", 2)));
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "glass", 3),
                panes(Map.of("glass", 2, "sand", 1, "red_sand", 3)));
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "glass", 1),
                panes(Map.of("glass", 5, "sand", 1)));
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.CRAFT, "glass_pane", 16), panes(Map.of("glass", 6)));
        assertEquals(SupplyPlan.Work.GATHER, panes(Map.of("glass", 2, "sand", 2, "red_sand", 1)).work());
    }

    @Test void aSmallGlassLoadRequiresAllTheRemainingSandAndBothInputsMustBeLegal() {
        var pack = Map.of("sand", 2, "red_sand", 3);
        var inputs = SmeltPlan.product("glass_pane").raw();
        assertEquals(3, SchematicMaterials.glassLoad(5, inputs, pack));
        assertEquals(1, SchematicMaterials.glassLoad(1, inputs, pack));
        assertEquals(0, SchematicMaterials.glassLoad(4, List.of("sand"), pack));
        assertEquals(0, SchematicMaterials.glassLoad(6, inputs, pack));
        assertEquals(0, SchematicMaterials.glassLoad(64, inputs, Map.of("sand", 32, "red_sand", 32)));
    }

    @Test void lampsAndWoolStairsNeedWholeRunsAndTheTwoPlantsMustMatchExactly() {
        var nugget = List.of("iron_nugget");
        var wool = List.of("white_wool");
        var blank = List.<String>of();
        var metal = new Recipe("nuggets", Kind.CRAFT, "iron_nugget", 9, 0, 0, List.of(List.of("iron_ingot")));
        var lamp = new Recipe("lantern", Kind.CRAFT, "lantern", 1, 3, 3,
                List.of(nugget, nugget, nugget, nugget, List.of("torch"), nugget, nugget, nugget, nugget));
        var stairs = new Recipe("wool", Kind.CRAFT, "white_wool_stairs", 4, 3, 3,
                List.of(wool, blank, blank, wool, wool, blank, wool, wool, wool));
        var bill = Map.of("lantern", 4, "torch", 1, "white_wool_stairs", 2, "flowering_azalea", 1, "poppy", 1);
        var held = Map.of("iron_ingot", 4, "torch", 5, "white_wool", 6, "azalea", 1, "flowering_azalea_leaves", 1);
        var plan = SchematicMaterials.plan(bill, held, List.of(metal, lamp, stairs), SchematicPlan.SOURCES, CRAFT);
        assertTrue(plan.missing().isEmpty());
        assertEquals(Map.of("poppy", 1, "flowering_azalea", 1), plan.gather());
        assertEquals(4, batches(plan, lamp));
        assertEquals(4, batches(plan, metal));
        assertEquals(1, batches(plan, stairs));

        // Wrenstep's ingots are in a pack without torches, but the same pack can make four.
        var torch = new Recipe("torch", Kind.CRAFT, "torch", 4, 1, 2,
                List.of(List.of("coal", "charcoal"), List.of("stick")));
        var local = SchematicMaterials.plan(Map.of("lantern", 4), Map.of("iron_ingot", 4, "coal", 11, "stick", 3),
                List.of(metal, torch, lamp), SchematicPlan.SOURCES, CRAFT);
        assertTrue(local.missing().isEmpty() && local.gather().isEmpty());
        assertEquals(1, batches(local, torch));
        assertEquals(4, batches(local, metal));
        assertEquals(4, batches(local, lamp));
    }
}
