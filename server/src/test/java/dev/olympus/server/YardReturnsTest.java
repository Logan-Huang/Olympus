package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class YardReturnsTest {
    private static final BlockPos FLOOR = new BlockPos(-47, 108, 12);
    private static final BlockPos APRON = new BlockPos(-43, 96, 28);

    private static SchematicBuild probe, east;

    @BeforeAll static void registry() {
        ClickBench.start();
        var cells = new short[37 * 29 * 14];
        cells[37 * 29 * 13] = 1;
        var model = new SchematicFile.Model("schem", 37, 14, 29, List.of("minecraft:air", "minecraft:stone"),
                cells, 1, 0, 0, 0, 1).withSections(null, 13);
        var plan = SchematicPlan.analyze("Studio-Site-apron.schem", model, List.of(), Map.of());
        var crew = List.of(new Agent("Iris", "Iris"));
        probe = new SchematicBuild(plan, new BlockPos(130, -53, 86), crew, null, null, List.of(), null);
        // Put APRON two cells beyond an east edge so APRON.east() is a step farther out.
        east = new SchematicBuild(plan, APRON.offset(-38, -2, -14), crew, null, null, List.of(), null);
    }

    @Test void identicalReturnsOnlyCoverOneLateralStepOnTheSameStraightApron() {
        var trips = probe.new YardReturns();
        var north = new BlockPos(148, -51, 84);
        trips.begin(north, true);
        trips.arrived(527, 0);
        assertFalse(trips.repeats(north.west(), null, false, 646, 0));
        trips.begin(north, true);
        trips.arrived(959, 0);
        assertTrue(trips.repeats(north.west(), null, false, 1054, 0));
        assertTrue(trips.repeats(north.east(), null, false, 1054, 0));
        assertFalse(trips.repeats(north.north(), null, false, 1054, 0));
        assertFalse(trips.repeats(north.south(), null, false, 1054, 0));
        assertFalse(trips.repeats(north.west(2), null, false, 1054, 0));
        assertFalse(trips.repeats(north.west().above(), null, false, 1054, 0));
        assertFalse(trips.repeats(north.west(), "brick", false, 1054, 0));
        assertFalse(trips.repeats(north.west(), null, true, 1054, 0));
        assertFalse(trips.repeats(north.west(), null, false, 1054, 1));
        assertFalse(trips.repeats(north.west(), null, false, 2159, 0));
    }

    @Test void theSideEndsAtTheCornerAndDoesNotExtendBeyondTheApron() {
        for (int distance : new int[]{1, 2, 3, 4}) {
            var trips = probe.new YardReturns();
            var corner = new BlockPos(130, -51, 86 - distance);
            trips.begin(corner, true);
            trips.arrived(100, 0);
            trips.begin(corner, true);
            trips.arrived(200, 0);
            assertEquals(distance == 2 || distance == 3, trips.repeats(corner.east(), null, false, 201, 0));
            assertFalse(trips.repeats(corner.west(), null, false, 201, 0));
        }
    }

    @Test void aSideStepAlongTheSameLowApronDoesNotBuyAThirdEmptyReturn() {
        var trips = probe.new YardReturns();
        var first = new BlockPos(148, -51, 84);
        var second = first.west();
        var third = first.east();
        trips.begin(first, true);
        trips.arrived(527, 0);
        assertFalse(trips.repeats(second, null, false, 617, 0));
        trips.begin(second, true);
        assertFalse(trips.repeats(third, null, false, 793, 0));
        trips.arrived(936, 0);
        trips.reset();
        assertTrue(trips.repeats(third, null, false, 1028, 0));
        assertTrue(trips.repeats(first, null, false, 1028, 0));
        assertTrue(trips.repeats(second, null, false, 1028, 0));
        assertFalse(trips.repeats(first.north(), null, false, 1028, 0));
        assertFalse(trips.repeats(third.above(), null, false, 1028, 0));
        assertFalse(trips.repeats(third.east(), null, false, 1028, 0));
        assertFalse(trips.repeats(third, "brick", false, 1028, 0));
        assertFalse(trips.repeats(third, null, true, 1028, 0));
        assertFalse(trips.repeats(third, null, false, 1028, 1));
        assertFalse(trips.repeats(third, null, false, 2136, 0));
    }

    @Test void onlyAdjacentUnpaidCarrierArrivalsOnOneLevelEstablishAnApron() {
        var trips = east.new YardReturns();
        trips.begin(APRON, true);
        trips.arrived(100, 0);
        trips.begin(APRON.above(), true);
        trips.arrived(200, 0);
        assertFalse(trips.repeats(APRON.above(), null, false, 201, 0));
        trips.begin(APRON, true);
        trips.arrived(300, 0);
        trips.begin(APRON.south(2), true);
        trips.arrived(400, 0);
        assertFalse(trips.repeats(APRON.south(), null, false, 401, 0));
        trips.begin(APRON.south(), true);
        trips.arrived(500, 1);
        assertFalse(trips.repeats(APRON.south(), null, false, 501, 1));
        trips.begin(APRON, true);
        trips.arrived(600, 1);
        assertTrue(trips.repeats(APRON.north(), null, false, 601, 1));
        trips.begin(APRON.south(), true);
        trips.arrived(1800, 1);
        assertFalse(trips.repeats(APRON, null, false, 1801, 1));
    }

    @Test void aCarrierDoesNotImmediatelyWalkBackToTheSameLowApronWithoutWork() {
        var trips = east.new YardReturns();
        trips.begin(APRON, true);
        assertFalse(trips.repeats(APRON, null, false, 90, 2), "an attempt is not an arrival");
        trips.arrived(100, 2);
        assertFalse(trips.repeats(APRON, null, false, 101, 2), "one return is not a loop");
        trips.begin(APRON, true);
        trips.arrived(500, 2);
        trips.reset(); // normal job selection resets the approach budget
        assertTrue(trips.repeats(APRON, null, false, 501, 2));
        assertFalse(trips.repeats(APRON, "brick", false, 501, 2), "an explicit errand may leave");
        assertFalse(trips.repeats(APRON, null, true, 501, 2), "clear space or leave a failed descent");
        assertFalse(trips.repeats(APRON, null, false, 501, 3), "paid work between visits");
        assertFalse(trips.repeats(APRON.east(), null, false, 501, 2));
        assertTrue(trips.repeats(APRON.south(), null, false, 501, 2));
        assertFalse(trips.repeats(APRON, null, false, 1700, 2), "eventually retry");
        trips.begin(APRON, false);
        trips.arrived(600, 2);
        assertFalse(trips.repeats(APRON, null, false, 601, 2));
    }

    @Test void retreatReplansAnUnstartedOrUndergroundHaulWithoutErasingRealFailures() {
        var trips = east.new YardReturns();
        assertEquals(1, trips.begin(APRON, true)); // real failed walk
        for (int i = 0; i < 3; i++) {
            assertEquals(2, trips.begin(APRON, true));
            var haul = new LoadedReturn(null, FLOOR);
            if (i > 0) haul.approach(APRON, true, true, true, null);
            assertNull(trips.yielded(haul, haul), "never resume a stale mine checkpoint");
        }
        assertEquals(2, trips.begin(APRON, true));
        var fourth = new LoadedReturn(null, FLOOR);
        assertNull(trips.yielded(fourth, fourth));
        assertEquals(3, trips.begin(APRON, true), "interruption allowance is finite");
        assertEquals(4, trips.begin(APRON, true), "three charged walks exhaust the route");
        trips.arrived(100, 0);
        assertEquals(1, trips.begin(APRON, true));
        assertNull(trips.yielded(fourth, fourth));
        assertEquals(1, trips.begin(APRON, true));
    }

    @Test void onlyADiscardedActiveHaulCanGiveAnAttemptBack() {
        var trips = east.new YardReturns();
        var walk = new Walk(FLOOR, 4);
        var haul = new LoadedReturn(null, FLOOR);
        assertEquals(1, trips.begin(APRON, true));
        assertNull(trips.yielded(haul, walk));
        assertNull(trips.yielded(null, haul));
        assertSame(walk, trips.yielded(walk, walk));
        haul.approach(APRON, false, true, false, null);
        assertSame(haul, trips.yielded(haul, haul));
        assertEquals(2, trips.begin(APRON, true));
    }
}
