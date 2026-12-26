package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class YardFuelTest {
    private static final Cell SITE = new Cell(104, 64, 100), AT = new Cell(111, 64, 96);
    private static final Map<String, Integer> BILL = Map.of("spruce_log", 98, "bricks", 2, "brick_wall", 1);
    private static final Map<String, Integer> COAL = Map.of("coal", 10);
    private final KilnLoads loads = new KilnLoads();
    private final KilnLoads.Kiln kiln = loads.learn(AT, SITE, SITE, false, 2);
    private final YardFiring.Fuel fuel = new YardFiring.Fuel(new SiteKiln.YardLoad(kiln,
            new SiteKiln.Charge("brick", "clay_ball", 16, new SmeltPlan.Fuel("coal", 2)), true), 11);

    @Test void aRealReturnCanRequestOnlyItsOneOutstandingBatch() {
        loads.closed(kiln, "brick", 0, 16, SITE, 10);
        int pieces = fuel.pieces(loads, SITE, 1426, BILL, COAL);
        assertEquals(16, pieces);
        assertEquals(2, fuel.offer(pieces, BILL, COAL, Map.of("clay_ball", 16)));
        assertEquals(2, fuel.offer(pieces, BILL, COAL, Map.of("clay_ball", 64)));
        assertEquals(1, fuel.offer(pieces, BILL, COAL, Map.of("clay_ball", 8)));
        assertEquals(0, fuel.offer(pieces, BILL, COAL, Map.of("sand", 16)));
        assertEquals(0, fuel.offer(pieces, BILL, COAL, Map.of()));
        assertEquals(16, loads.holding(SITE, "brick"));
        assertFalse(loads.visited(AT));
    }

    @Test void noWaitingThroughAnUnknownOrFailedSearch() {
        var run = new SupplyPlan.Load(SupplyPlan.Work.GATHER, "clay_ball", 16);
        assertFalse(fuel.expecting(67, null, false));
        assertTrue(fuel.assembling("incoming", 67, true, false, 100));
        assertFalse(fuel.assembling("incoming", 411, true, false, 100));
        assertTrue(fuel.expecting(716, run, false));
        assertFalse(fuel.expecting(716, new SupplyPlan.Load(SupplyPlan.Work.GATHER, "spruce_log", 46), false));
        assertFalse(fuel.expecting(820, null, false));
        assertTrue(fuel.expecting(1426, null, true));
        assertFalse(fuel.expecting(1611, run, true));
    }

    @Test void theApproachCanEndBeforeMusterAndTheFirstAssignment() {
        assertTrue(fuel.assembling("arrival", 292, true, false, 100));
        assertTrue(fuel.assembling("arrival", 302, false, true, 100));
        assertFalse(fuel.assembling("other", 302, false, true, 100));
        assertFalse(fuel.assembling("arrival", 312, false, false, 100));
        assertTrue(fuel.assembling("arrival", 402, false, true, 100));
        assertTrue(fuel.expecting(411, new SupplyPlan.Load(SupplyPlan.Work.GATHER, "clay_ball", 16), false));
        assertFalse(fuel.assembling("arrival", 422, false, true, 100));
        assertFalse(fuel.assembling("late", 500, true, false, 100));
    }

    @Test void staleOrUnrelatedHandoffsLeaveOrdinaryCoalAvailable() {
        loads.closed(kiln, "brick", 0, 16, SITE, 10);
        int active = fuel.pieces(loads, SITE, 302, BILL, COAL);
        var clay = Map.of("clay_ball", 16);
        assertEquals(2, fuel.available(10, active, BILL, COAL, clay));
        assertEquals(10, fuel.available(10, active, BILL, COAL, Map.of("sand", 16)));
        assertEquals(10, fuel.available(10, active, Map.of("clay_ball", 16), COAL, clay));
        assertEquals(10, fuel.available(10, fuel.pieces(loads, SITE, 1611, BILL, COAL), BILL, COAL, clay));
    }

    @Test void losingTheOriginalOvenStillAllowsAnOrdinaryLocalCoalDonor() {
        loads.closed(kiln, "brick", 0, 16, SITE, 10);
        loads.taken(kiln, 320);
        int pieces = fuel.pieces(loads, SITE, 321, BILL, COAL);
        int spare = fuel.available(SiteKiln.spare(COAL, "coal"), pieces, BILL, COAL, Map.of("sand", 8));
        var donor = new CrewStock.Hand<>("local", true, 3, 1, false, spare,
                CrewStock.HOLD + 1, CrewStock.Promise.NONE, 0, 0);
        assertSame(donor, CrewStock.donor(List.of(donor), 1, CrewStock.YARD));
        assertNull(CrewStock.donor(List.of(donor), 1, CrewStock.YARD, hand -> false));
    }

    @Test void protectionOfDonorFuelAndRawBuildingStock() {
        loads.closed(kiln, "brick", 0, 16, SITE, 10);
        var clay = Map.of("clay_ball", 16);
        assertEquals(0, fuel.offer(16, Map.of("clay_ball", 16), COAL, clay));
        assertEquals(0, fuel.offer(16, BILL, Map.of("coal", 1, "sand", 6), clay));
        assertEquals(1, fuel.offer(16, BILL, Map.of("coal", 2, "sand", 6), clay));
        assertEquals(0, fuel.pieces(loads, SITE, 100, Map.of("bricks", 8, "coal", 10), COAL));
        assertEquals(0, fuel.pieces(loads, SITE, 100, BILL, Map.of()));
    }

    @Test void keepTheLightingBillAndDeclineWhenOtherRecipesNeedCoal() {
        var lights = Map.of("coal", 1, "torch", 1, "lantern", 4);
        var clay = Map.of("clay_ball", 16);
        assertEquals(0, fuel.offer(16, lights, Map.of("coal", 3), clay));
        assertEquals(1, fuel.offer(16, lights, Map.of("coal", 4), clay));
        assertEquals(2, fuel.offer(16, lights, COAL, clay));
        var block = new SchematicMaterials.Recipe("coal_block", SchematicMaterials.Kind.CRAFT, "coal_block",
                1, 3, 3, java.util.Collections.nCopies(9, List.of("coal")));
        assertFalse(YardFiring.Fuel.otherUses(lights, List.of(block)));
        assertTrue(YardFiring.Fuel.otherUses(Map.of("coal_block", 1), List.of(block)));
    }

    @Test void releaseWhenTheBillOrOwnedFireNoLongerSupportsAnotherLoad() {
        assertEquals(0, fuel.pieces(loads, SITE, 9, BILL, COAL));
        loads.closed(kiln, "brick", 0, 16, SITE, 10);
        assertEquals(0, fuel.pieces(loads, AT, 300, BILL, COAL));
        assertEquals(0, fuel.pieces(loads, SITE, 300, Map.of("bricks", 4), COAL));
        assertEquals(4, fuel.pieces(loads, SITE, 300, Map.of("bricks", 5), COAL));
        assertTrue(loads.visit(kiln, this));
        assertEquals(0, fuel.pieces(loads, SITE, 301, BILL, COAL));
        assertTrue(loads.leave(kiln, this));
        assertEquals(0, fuel.pieces(loads, SITE, 1611, BILL, COAL));
        loads.taken(kiln, 320);
        assertEquals(0, fuel.pieces(loads, SITE, 321, BILL, COAL));
    }
}
