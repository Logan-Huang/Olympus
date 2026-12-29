package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class YardCargoTest {
    private static final List<Recipe> BOOK = List.of(
            new Recipe("glass", Kind.SMELT, "glass", 1, 0, 0, List.of(List.of("sand", "red_sand"))),
            new Recipe("pane", Kind.CRAFT, "glass_pane", 16, 3, 2, Collections.nCopies(6, List.of("glass"))),
            new Recipe("brick", Kind.SMELT, "brick", 1, 0, 0, List.of(List.of("clay_ball"))),
            new Recipe("bricks", Kind.CRAFT, "bricks", 1, 2, 2, Collections.nCopies(4, List.of("brick"))));
    private static final Map<String, Integer> PACK = Map.of("sand", 6, "clay_ball", 16, "coal", 13);
    private static final Map<String, Integer> PANES = Map.of("glass_pane", 4);
    private static final Map<String, Integer> COAL = Map.of("coal", 13);

    private static final Cell SITE = new Cell(104, 64, 100), A = new Cell(113, 64, 96), B = new Cell(111, 64, 96);
    private static final SiteKiln.Charge GLASS = new SiteKiln.Charge("glass", "sand", 6, new SmeltPlan.Fuel("coal", 1));

    @Test void glassReceiptAllowsOneFreshClayQuoteAtTheOtherFreeOven() {
        var loads = new KilnLoads();
        var a = loads.learn(A, SITE, SITE, false, 2);
        var b = loads.learn(B, SITE, SITE, false, 2);
        var first = new SiteKiln.YardLoad(a, GLASS, false);
        loads.closed(a, "glass", 0, 6, SITE, 5);
        assertTrue(first.mayFollow(loads, SITE, Skill.Outcome.SUCCESS));
        assertSame(b, loads.free(SITE, A, 6));
        assertFalse(first.distinct(A, "brick"));
        assertFalse(first.distinct(B, "glass"));

        var bill = Map.of("spruce_log", 98, "glass_pane", 4, "bricks", 4);
        var here = Map.of("glass", 6, "clay_ball", 16, "coal", 12);
        var pack = Map.of("clay_ball", 16, "coal", 12);
        var charge = SiteKiln.readyCharge(plan(bill, here, Map.of()), pack, Map.of("coal", 12), bill,
                id -> first.distinct(b.at, id));
        assertEquals(new SiteKiln.Charge("brick", "clay_ball", 16, new SmeltPlan.Fuel("coal", 2)), charge);
        var last = new SiteKiln.YardLoad(b, charge, true);
        loads.closed(b, "brick", 0, 16, SITE, 10);
        loads.learn(new Cell(109, 64, 96), SITE, SITE, false, 10);
        assertNotNull(loads.free(SITE, B, 11));
        assertFalse(last.mayFollow(loads, SITE, Skill.Outcome.SUCCESS));
    }

    @Test void failedBusyOrPartialFirstVisitCannotBypassRetry() {
        var loads = new KilnLoads();
        var a = loads.learn(A, SITE, SITE, false, 2);
        var first = new SiteKiln.YardLoad(a, GLASS, false);
        assertFalse(first.mayFollow(loads, SITE, Skill.Outcome.SUCCESS));
        loads.closed(a, "glass", 0, 3, SITE, 4);
        assertFalse(first.mayFollow(loads, SITE, Skill.Outcome.SUCCESS));
        loads.closed(a, "glass", 0, 6, SITE, 5);
        assertFalse(first.mayFollow(loads, SITE, Skill.Outcome.FAILED));
        assertFalse(first.mayFollow(loads, B, Skill.Outcome.SUCCESS));
        assertTrue(loads.visit(a, this));
        assertFalse(first.mayFollow(loads, SITE, Skill.Outcome.SUCCESS));
        assertTrue(loads.leave(a, this));
        assertNull(loads.free(SITE, A, 6));
        var b = loads.learn(B, SITE, SITE, false, 6);
        assertTrue(loads.visit(b, this));
        assertNull(loads.free(SITE, A, 6));
    }

    @Test void anotherLoadStillNeedsSpareRawStockAndUsableFuel() {
        var first = new SiteKiln.YardLoad(new KilnLoads().learn(A, SITE, SITE, false, 2), GLASS, false);
        var pack = Map.of("clay_ball", 16, "spruce_planks", 16);
        var bill = Map.of("bricks", 4, "spruce_trapdoor", 1);
        assertNull(SiteKiln.readyCharge(plan(bill, pack, Map.of()), pack, Map.of("spruce_planks", 16), bill,
                id -> first.distinct(B, id)));
        var reserved = Map.of("glass_pane", 4, "sand", 6);
        var brick = new SiteKiln.Charge("brick", "clay_ball", 16, new SmeltPlan.Fuel("coal", 2));
        var reverse = new SiteKiln.YardLoad(first.kiln(), brick, false);
        assertNull(SiteKiln.readyCharge(plan(reserved, PACK, Map.of()), PACK, COAL, reserved, id -> reverse.distinct(B, id)));
    }

    private static SupplyPlan plan(Map<String, Integer> bill, Map<String, Integer> here, Map<String, Integer> out) {
        var stock = new SupplyPlan.Stock(here, here, Map.of(), Map.of(), Map.of(), 0, out, 0);
        return new SupplyPlan(Map.of(), bill, bill, stock, 4,
                SchematicMaterials.routes(BOOK, SchematicPlan.SOURCES, SchematicPlan.SKILLS), null);
    }

    @Test void aTimberBillStillQuotesOnlyOnePaidLoadAndRespectsTheOtherProductsRetry() {
        var bill = Map.of("spruce_log", 98, "glass_pane", 4, "bricks", 4);
        var plan = plan(bill, PACK, Map.of());
        var glass = new SiteKiln.Charge("glass", "sand", 6, new SmeltPlan.Fuel("coal", 1));
        var brick = new SiteKiln.Charge("brick", "clay_ball", 16, new SmeltPlan.Fuel("coal", 2));
        assertTrue(List.of(glass, brick).contains(SiteKiln.readyCharge(plan, PACK, COAL, bill, id -> true)));
        assertEquals(glass, SiteKiln.readyCharge(plan, PACK, COAL, bill, "glass"::equals));
        assertEquals(brick, SiteKiln.readyCharge(plan, PACK, COAL, bill, "brick"::equals));
        assertNull(SiteKiln.readyCharge(plan, PACK, COAL, bill, id -> false));
    }

    @Test void noTripDelayForEmptyHandsOrAnotherWorkersFuel() {
        var plan = plan(PANES, PACK, Map.of());
        assertNull(SiteKiln.readyCharge(plan, Map.of(), Map.of(), PANES, id -> true));
        assertNull(SiteKiln.readyCharge(plan, Map.of("sand", 6), Map.of(), PANES, id -> true));
        assertNull(SiteKiln.readyCharge(plan, COAL, COAL, PANES, id -> true));
    }

    @Test void noSecondCookForAClaimedOrCoveredBatch() {
        var claimed = plan(PANES, PACK, Map.of("glass", 1));
        assertNull(SiteKiln.readyCharge(claimed, PACK, COAL, PANES, id -> true));
        var covered = plan(PANES, Map.of("glass", 6, "sand", 6), Map.of());
        assertNull(SiteKiln.readyCharge(covered, PACK, COAL, PANES, id -> true));
    }

    @Test void protectDirectInputsAndBoardsReservedForTheBuild() {
        var raw = Map.of("glass_pane", 4, "sand", 6);
        assertNull(SiteKiln.readyCharge(plan(raw, PACK, Map.of()), PACK, COAL, raw, id -> true));
        var boards = Map.of("glass_pane", 4, "spruce_fence", 1);
        var pack = Map.of("sand", 6, "spruce_planks", 8);
        assertNull(SiteKiln.readyCharge(plan(boards, pack, Map.of()), pack, Map.of("spruce_planks", 8), boards, id -> true));
    }

    @Test void skipAnUnaffordableFireForACompleteSmallLoad() {
        var bill = Map.of("bricks", 4, "glass_pane", 4);
        var pack = Map.of("clay_ball", 16, "red_sand", 6, "birch_planks", 4);
        assertEquals(new SiteKiln.Charge("glass", "red_sand", 6, new SmeltPlan.Fuel("birch_planks", 4)),
                SiteKiln.readyCharge(plan(bill, pack, Map.of()), pack, Map.of("birch_planks", 4), bill, id -> true));
    }

    @Test void oneCoalBuysAnEightPieceLoadWithoutLookingForMoreFuel() {
        var bill = Map.of("bricks", 20);
        var pack = Map.of("clay_ball", 64, "coal", 1);
        assertEquals(new SiteKiln.Charge("brick", "clay_ball", 8, new SmeltPlan.Fuel("coal", 1)),
                SiteKiln.readyCharge(plan(bill, pack, Map.of()), pack, Map.of("coal", 1), bill, id -> true));
    }
}
