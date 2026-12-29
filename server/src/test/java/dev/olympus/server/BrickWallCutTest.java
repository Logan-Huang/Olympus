package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Work;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BrickWallCutTest {
    private static final Map<String, Integer> ONE = Map.of("brick_wall", 1);
    private static final Map<String, Integer> EMPTY = Map.of();
    private static final List<Recipe> TABLE = VanillaBook.RECIPES.stream()
            .filter(r -> r.output().equals("brick_wall") && r.kind() == Kind.CRAFT).toList();
    private static final Recipe CUT = VanillaBook.RECIPES.stream()
            .filter(r -> r.output().equals("brick_wall") && r.kind() == Kind.STONECUT).findFirst().orElseThrow();

    @Test void aSingleWallSavesFiveBlocksButDoesNotPayForAnotherCutter() {
        assertEquals(1, CUT.count());
        assertEquals(List.of(List.of("bricks")), CUT.slots());
        int saved = CutPlan.saved(CUT, item -> TABLE, 1);
        assertEquals(5, saved);
        assertTrue(CutPlan.use(CutPlan.Station.CARRIED, saved, true));
        assertFalse(CutPlan.use(CutPlan.Station.INGOT, saved, true));
        assertFalse(CutPlan.use(CutPlan.Station.NONE, saved, true));
        assertEquals(0, CutPlan.saved(CUT, item -> TABLE, 6));
        assertEquals(5, CutPlan.saved(CUT, item -> TABLE, 7));
    }

    @Test void onlyThisPackCanSpendTheSpareAfterDirectPlacements() {
        var pack = Map.of("bricks", 2);
        var one = Map.of("brick_wall", 1);
        assertFalse(Stonecutting.spareBrick(Map.of("bricks", 2, "brick_wall", 1), pack));
        assertTrue(Stonecutting.spareBrick(Map.of("bricks", 1, "brick_wall", 1), pack));
        assertTrue(Stonecutting.spareBrick(one, pack));
        assertFalse(Stonecutting.spareBrick(one, Map.of("brick", 8, "stonecutter", 1)));
        assertFalse(Stonecutting.spareBrick(one, Map.of("bricks", 2, "brick_wall", 1)));
        assertFalse(Stonecutting.spareBrick(Map.of("brick_wall", 2), pack));
        assertFalse(Stonecutting.spareBrick(Map.of("stone_brick_wall", 1), pack));
    }

    private static SupplyPlan plan(boolean cutter, Map<String, Integer> bill, Map<String, Integer> held, int coming) {
        var stock = new SupplyPlan.Stock(held, held, EMPTY, coming == 0 ? EMPTY : Map.of("clay_ball", coming),
                EMPTY, 0, coming == 0 ? EMPTY : Map.of("clay_ball", 1), 0);
        var ways = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        return new SupplyPlan(bill, bill, bill, stock, 2, ways, null, cutter);
    }

    @Test void priceOneCutBeforeDispatchAndNeverCreditAnUnmadeWall() {
        var plan = plan(true, ONE, EMPTY, 0);
        assertEquals(new Load(Work.GATHER, "clay_ball", 4), plan.next(EMPTY, l -> true));
        assertEquals(4, plan.wallClay(0, 24));
        assertEquals(4, plan.smelting("brick"));
        assertEquals(0, plan.layable(Map.of("bricks", 1)));
        assertEquals(1, plan.layable(ONE));
        assertEquals(24, plan(false, ONE, EMPTY, 0).gather().get("clay_ball"));
        assertEquals(24, plan(false, ONE, EMPTY, 0).wallClay(0, 24));
        assertFalse(Stonecutting.oneWall(ONE, SchematicMaterials.routes(TABLE, SchematicPlan.SOURCES, SchematicPlan.SKILLS)));
    }

    @Test void absentCutterKeepsTheOriginalBankControlWithOneOvenInstalled() {
        var stock = new SupplyPlan.Stock(EMPTY, EMPTY, EMPTY, EMPTY, EMPTY, 0, EMPTY, SmeltPlan.KILNS - 1);
        var ways = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        var plan = new SupplyPlan(ONE, ONE, ONE, stock, 2, ways, null, false);
        assertEquals(new Load(Work.GATHER, "clay_ball", 24), plan.next(EMPTY, l -> true));
    }

    @Test void oneTripCoversTheWallUntilThePromiseExpiresThenPayEachStep() {
        var coming = plan(true, ONE, EMPTY, 4);
        assertTrue(coming.owed("clay_ball"));
        assertNull(coming.next(EMPTY, l -> true));
        assertEquals(0, coming.wallClay(0, 24));
        var stale = new SupplyPlan.Stock(EMPTY, EMPTY, EMPTY, EMPTY, EMPTY, 0, Map.of("clay_ball", 1), 0);
        var ways = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        assertEquals(new Load(Work.GATHER, "clay_ball", 4, true),
                new SupplyPlan(ONE, ONE, ONE, stale, 2, ways, null, true).next(EMPTY, l -> true));
        assertEquals(4, plan(true, ONE, Map.of("clay_ball", 2), 0).wallClay(2, 24));
        var balls = Map.of("clay_ball", 4);
        var back = plan(true, ONE, balls, 0);
        assertFalse(back.owed("clay_ball"));
        assertEquals(new Load(Work.SMELT, "brick", 4), back.next(balls, l -> true));
        var fired = Map.of("brick", 4);
        assertEquals(new Load(Work.CRAFT, "bricks", 1), plan(true, ONE, fired, 0).next(fired, l -> true));
        assertEquals(20, plan(false, ONE, balls, 0).gather().get("clay_ball"));
        assertEquals(20, plan(false, ONE, fired, 0).gather().get("clay_ball"));
    }

    @Test void preserveDirectBlocksPotsAndExistingWalls() {
        var mixed = Map.of("bricks", 2, "brick_wall", 1, "flower_pot", 1);
        assertEquals(15, plan(true, mixed, EMPTY, 0).gather().get("clay_ball"));
        assertEquals(15, plan(true, mixed, EMPTY, 0).wallClay(0, 24));
        assertEquals(7, plan(true, mixed, Map.of("bricks", 2), 0).gather().get("clay_ball"));
        assertEquals(11, plan(true, mixed, ONE, 0).gather().get("clay_ball"));
        assertFalse(plan(true, ONE, ONE, 0).owed("clay_ball"));
        assertEquals(24, plan(true, Map.of("brick_wall", 2), EMPTY, 0).gather().get("clay_ball"));
    }
}
