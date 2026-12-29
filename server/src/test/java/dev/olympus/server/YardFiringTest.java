package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class YardFiringTest {
    private static final Cell SITE = new Cell(104, 64, 100), AT = new Cell(111, 64, 96);
    private static final Map<String, Integer> BILL = Map.of("spruce_log", 98, "bricks", 2, "brick_wall", 1);
    private static final Map<String, Integer> CLAY = Map.of("clay_ball", 16);
    private final KilnLoads loads = new KilnLoads();
    private final YardFiring fires = new YardFiring();
    private final KilnLoads.Kiln kiln = loads.learn(AT, SITE, SITE, false, 2);
    private final SiteKiln.YardLoad load = new SiteKiln.YardLoad(kiln,
            new SiteKiln.Charge("brick", "clay_ball", 16, new SmeltPlan.Fuel("coal", 2)), true);

    private void paid() {
        loads.closed(kiln, "brick", 0, 16, SITE, 10);
        fires.paid(load, Skill.Outcome.SUCCESS, 11);
    }

    @Test void theSecondLoadGetsOneBoundedChanceForTheReturningCarrier() {
        paid();
        assertNull(fires.next(loads, SITE, 1600, BILL, CLAY));
        assertSame(load, fires.next(loads, SITE, 2300, BILL, CLAY));
        assertSame(load, fires.next(loads, SITE, 3215, BILL, CLAY));
        assertSame(kiln, loads.ripe(SITE, "brick", SITE, 3215));
        assertFalse(loads.visited(AT));
        // A stopped furnace seen with one unfinished piece cannot renew the departure delay.
        loads.closed(kiln, "brick", 15, 1, SITE, 3216);
        assertNull(fires.next(loads, SITE, 3311, BILL, CLAY));
    }

    @Test void emptyScoutsDirectStockAndFullyCoveredOrdersCanStillLeave() {
        paid();
        assertNull(fires.next(loads, SITE, 2300, BILL, Map.of()));
        assertNull(fires.next(loads, SITE, 2300, BILL, Map.of("coal", 10)));
        assertNull(fires.next(loads, SITE, 2300, Map.of("brick_wall", 1, "clay_ball", 16), CLAY));
        assertNull(fires.next(loads, SITE, 2300, Map.of("bricks", 4), CLAY));
        assertSame(load, fires.next(loads, SITE, 2300, Map.of("bricks", 5), CLAY));
        var other = loads.learn(new Cell(113, 64, 96), SITE, SITE, false, 2000);
        loads.closed(other, "brick", 0, 16, SITE, 2100);
        assertNull(fires.next(loads, SITE, 2300, BILL, CLAY));
    }

    @Test void collectingOrLosingTheLoadReleasesTheCarrierImmediately() {
        paid();
        loads.closed(kiln, "brick", 0, 0, SITE, 2300);
        assertNull(fires.next(loads, SITE, 2301, BILL, CLAY));
        loads.closed(kiln, "brick", 14, 1, SITE, 2302);
        assertNull(fires.next(loads, SITE, 2303, BILL, CLAY));
        loads.taken(kiln, 2304);
        assertNull(fires.next(loads, SITE, 2305, BILL, CLAY));
    }

    @Test void failedPaymentsReassignmentAndAbandonedReceiptsCannotHoldWorkers() {
        loads.closed(kiln, "brick", 0, 16, SITE, 10);
        fires.paid(load, Skill.Outcome.FAILED, 11);
        assertNull(fires.next(loads, SITE, 2300, BILL, CLAY));
        paid();
        assertNull(fires.next(loads, AT, 2300, BILL, CLAY));
        assertTrue(loads.visit(kiln, this));
        assertNull(fires.next(loads, SITE, 2300, BILL, CLAY));
        assertTrue(loads.leave(kiln, this));
        loads.missed(kiln, 3215);
        assertNull(fires.next(loads, SITE, 3216, BILL, CLAY));
        loads.forget(kiln);
        var replacement = loads.learn(AT, SITE, SITE, false, 3217);
        loads.closed(replacement, "brick", 15, 1, SITE, 3218);
        assertNull(fires.next(loads, SITE, 3219, BILL, CLAY));
    }
}
