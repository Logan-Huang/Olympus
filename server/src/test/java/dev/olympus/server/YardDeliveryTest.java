package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class YardDeliveryTest {
    private static final Cell SITE = new Cell(104, -51, 100), HERE = new Cell(114, -51, 96);
    private static final Map<String, Integer> BILL = Map.of("spruce_log", 98, "bricks", 2, "brick_wall", 1, "glass_pane", 4);
    private static final Map<String, Integer> CLAY = Map.of("clay_ball", 16);
    private final Object player = new Object(), trip = new Object();
    private final YardFiring.Delivery receipt = new YardFiring.Delivery(player, trip, "clay_ball", 16, 0);
    private final YardFiring firing = new YardFiring();
    private final KilnLoads loads = new KilnLoads();

    private KilnLoads.Kiln paid(int x, String product, String raw, int count, int tick) {
        var kiln = loads.learn(new Cell(x, -51, 96), SITE, HERE, false, 2);
        var charge = new SiteKiln.Charge(product, raw, count, new SmeltPlan.Fuel("coal", Math.ceilDiv(count, 8)));
        loads.closed(kiln, product, 0, count, HERE, tick);
        firing.paid(new SiteKiln.YardLoad(kiln, charge, tick > 5), Skill.Outcome.SUCCESS, tick);
        return kiln;
    }

    @Test void onlyTheReturningScoutWithTheWholeSurplusBatchGetsOneTurn() {
        assertFalse(receipt.available(player, 626, CLAY, BILL));
        assertNull(receipt.arrived(new Object(), trip, Skill.Outcome.SUCCESS, 0, 800));
        assertNull(receipt.arrived(player, new Object(), Skill.Outcome.SUCCESS, 0, 800));
        assertNull(receipt.arrived(player, trip, Skill.Outcome.FAILED, 0, 800));
        assertNull(receipt.arrived(player, trip, Skill.Outcome.SUCCESS, 1, 800));
        var arrived = receipt.arrived(player, trip, Skill.Outcome.SUCCESS, 0, 800);
        assertTrue(arrived.available(player, 1200, CLAY, BILL));
        assertFalse(arrived.available(new Object(), 1200, CLAY, BILL));
        assertFalse(arrived.available(player, 1200, Map.of("clay_ball", 15), BILL));
        assertFalse(arrived.available(player, 1200, CLAY, Map.of("clay_ball", 1)));
        assertFalse(arrived.available(player, 2400, CLAY, BILL));
        assertNull(arrived.arrived(player, trip, Skill.Outcome.SUCCESS, 0, 2400));
    }

    @Test void glassFreesAnOvenForClayBeforeTheOtherSixteenBricksFinish() {
        var glass = paid(113, "glass", "sand", 6, 5);
        paid(111, "brick", "clay_ball", 16, 10);
        assertNull(loads.free(SITE, HERE, 800));
        assertNull(firing.next(loads, SITE, 800, BILL, CLAY));
        assertSame(glass, firing.opening(loads, SITE, HERE, 800));
        assertNull(loads.ripe(SITE, null, HERE, 1200));
        assertSame(glass, firing.opening(loads, SITE, HERE, 1210));
        assertSame(glass, loads.ripe(SITE, null, HERE, 1210));
        assertTrue(loads.visit(glass, trip));
        assertNull(loads.ripe(SITE, null, HERE, 1211));
        assertSame(glass, firing.opening(loads, SITE, HERE, 1211));
        loads.closed(glass, null, 0, 0, HERE, 1214);
        assertTrue(loads.leave(glass, trip));
        assertNull(firing.opening(loads, SITE, HERE, 1215));
        assertSame(glass, loads.free(SITE, HERE, 1215));
        assertEquals(16, loads.holding(SITE, "brick"));
    }

    @Test void noWaitingByFarForgottenReusedOrStaleFurnaces() {
        var glass = paid(113, "glass", "sand", 6, 5);
        assertNull(firing.opening(loads, SITE, HERE.offset(4, 0, 0), 800));
        assertNull(firing.opening(loads, SITE.offset(1, 0, 0), HERE, 800));
        assertNull(firing.opening(loads, SITE, HERE, 1305));
        loads.forget(glass);
        loads.closed(loads.learn(glass.at, SITE, HERE, false, 6), "glass", 0, 6, HERE, 6);
        assertNull(firing.opening(loads, SITE, HERE, 801));
    }

    @Test void priceOnlyTheMissingFuelThenRequireAFullPaidQuote() {
        assertEquals(2, receipt.coal(Map.of(), BILL));
        assertEquals(1, receipt.coal(Map.of("coal", 1), BILL));
        assertEquals(0, receipt.coal(Map.of("coal", 2), BILL));
        assertEquals(0, receipt.coal(Map.of("charcoal", 2), BILL));
        assertEquals(2, receipt.coal(Map.of("spruce_planks", 16), BILL));
        assertEquals(1, YardFiring.Fuel.spare(Map.of("coal", 3, "clay_ball", 16), BILL));
        var recipes = List.of(
                new Recipe("brick", Kind.SMELT, "brick", 1, 0, 0, List.of(List.of("clay_ball"))),
                new Recipe("bricks", Kind.CRAFT, "bricks", 1, 2, 2, Collections.nCopies(4, List.of("brick"))),
                new Recipe("brick_wall", Kind.CRAFT, "brick_wall", 6, 3, 2, Collections.nCopies(6, List.of("bricks"))),
                new Recipe("pane", Kind.CRAFT, "glass_pane", 16, 3, 2, Collections.nCopies(6, List.of("glass"))));
        var here = Map.of("brick", 16, "glass", 6, "clay_ball", 16, "coal", 10);
        var stock = new SupplyPlan.Stock(here, here, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0);
        var plan = new SupplyPlan(Map.of(), BILL, BILL, stock, 4,
                SchematicMaterials.routes(recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS), null);
        assertTrue(YardFiring.closesBatch("clay_ball", 16, BILL, here));
        assertEquals(new SiteKiln.Charge("brick", "clay_ball", 16, new SmeltPlan.Fuel("coal", 2)),
                SiteKiln.readyCharge(plan, CLAY, Map.of("coal", 2), BILL, id -> true));
    }
}
