package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HaulRouteTest {
    private static final BlockPos SITE = new BlockPos(-47, 108, 12);
    private static final Vec3 FLOOR = Vec3.atBottomCenterOf(SITE);

    @BeforeAll static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void aLargeDeliveryRadiusStillRequiresClimbingToTheHouseFloor() {
        for (int y : new int[]{95, 101, 104, 106, 110})
            assertFalse(Walk.arrived(FLOOR.add(0, y - 108, 0), FLOOR, 4));
        for (int y : new int[]{107, 108, 109})
            assertTrue(Walk.arrived(FLOOR.add(4, y - 108, 0), FLOOR, 4));
        assertFalse(Walk.arrived(FLOOR.add(4.01, 0, 0), FLOOR, 4));
    }

    @Test void aRetreatDuringTheSurfaceHaulMustNotSendTheCarrierBackToTheDanger() {
        var home = SITE.below();
        var shore = new BlockPos(-38, 102, 189);
        var haul = new LoadedReturn(null, home);
        assertFalse(haul.canResumeAway());
        haul.approach(shore, false, true, false, null);
        assertTrue(haul.canResumeAway(), "Tasks would otherwise start a walk back to the retreat point");
        haul.approach(shore.below(48), true, true, true, null);
        assertFalse(haul.canResumeAway(), "a surface walk must not grant mobility to a mine approach");
        var ravine = LoadedReturn.stairs(null, home).ravineBank();
        ravine.approach(shore, false, true, false, null);
        assertFalse(ravine.canResumeAway());
    }

    @Test void aLoadedCarrierCanSkirtTheFarRimOnceWithoutAimingDownTheCut() {
        double distance = Math.sqrt(SITE.below().distSqr(new BlockPos(-35, 102, 188)));
        assertTrue(distance > 112);
        var turn = Waypoints.hillside(distance, 0, true, true);
        assertNotNull(turn);
        assertEquals(0, turn.rise());
        assertNull(Waypoints.hillside(distance, distance, true, true));
        assertNull(Waypoints.hillside(distance, 0, true, false));
        assertNull(Waypoints.hillside(distance, 0, false, true));
        assertNull(Waypoints.hillside(193, 0, true, true));
    }

    @Test void aCrossingAfterFiftyFiveStalledTicksKeepsItsExitUntilUrgentOrReleased() {
        var stay = new HoleWatch.Stay();
        for (int now = 0; now <= 55; now++) {
            stay.feet(-43, 117, now);
            stay.wish(now);
        }
        assertTrue(stay.vain(55));
        assertFalse(stay.crossing(55, true, true), "urgent rescue still has priority");
        assertFalse(stay.crossing(55, false, false), "an accidental dip is not a planned crossing");
        assertTrue(stay.crossing(56, true, false));
        stay.feet(-43, 116, 57);
        assertFalse(stay.vain(57), "a dry landing starts a new walk");
        assertFalse(stay.pacing(57));
    }

    @Test void theBankSearchFollowsRealDriftAcrossLevelWaterWithoutRestartingEveryStroke() {
        var start = new BlockPos(-43, 62, 117);
        assertFalse(EmergencyExit.drifted(start, start.above(2), true));
        assertFalse(EmergencyExit.drifted(start, start.north(3), true));
        assertTrue(EmergencyExit.drifted(start, start.north(4), true));
        assertFalse(EmergencyExit.drifted(start, start.north(4), false));
        assertTrue(EmergencyExit.drifted(start, start.north(WaterCrossing.Exits.RADIUS), false));
    }

    @Test void compassGainDoesNotDependOnTheElevationAtDepartureButDeliveryDoes() {
        var from = SITE.west(44);
        var compass = new Walk(SITE, 3).crossCountry(from, null);
        var delivery = new Walk(SITE, 4).timberReturn(from, null);
        assertEquals(3, compass.distance(FLOOR.add(3, -13, 0)));
        assertEquals(13, delivery.distance(FLOOR.add(0, -13, 0)));
    }

    @Test void takeTheVisibleStepUpToTheHouseInsteadOfWalkingAlongTheFootOfTheBank() {
        var origin = new Cell(0, 0);
        var next = new Cell(1, 0);
        var yard = new Surface(95, true);
        var route = new Waypoints(origin, yard, 30.5, 108, .5, 4, List.of()).preferAscent();
        for (int i = 0; i < 50 && !route.done(); i++)
            route.advance(c -> c.equals(next) ? new Surface(96, true) : c.x() == 0 ? yard : Surface.UNKNOWN, 3);
        assertTrue(route.done());
        assertEquals(new Step(next, 96), route.path().peekFirst());
    }

    @Test void longHaulsMustGainGroundToExtendTheWalkAndRemainBounded() {
        assertEquals(0, Walk.haulTicks(256, 1));
        assertEquals(0, Walk.haulTicks(603, 604));
        assertEquals(0, Walk.haulTicks(603, 476));
        assertEquals(128 * 20, Walk.haulTicks(603, 475));
        assertEquals((603 - 256) * 20, Walk.haulTicks(603, 150));
        assertEquals((4096 - 256) * 20, Walk.haulTicks(8192, 1));
    }

    @Test void aFailedTrailOnlySuppressesTheSamePatchAndDestinationForFourHundredTicks() {
        var history = new HoleWatch.Detours();
        var shore = new BlockPos(502, 63, -25);
        assertTrue(history.tryTrail(shore, FLOOR, 10));
        history.missedTrail(shore, FLOOR, 10);
        assertFalse(history.tryTrail(shore, FLOOR, 409));
        assertFalse(history.tryTrail(shore.north(), FLOOR, 11));
        assertTrue(history.tryTrail(shore.north(2), FLOOR, 11));
        assertTrue(history.tryTrail(shore, FLOOR.add(10, 0, 0), 11));
        assertTrue(history.tryTrail(shore, FLOOR, 410));
        assertTrue(history.tryTrail(shore, FLOOR, 1));
    }

    @Test void aFailedDetourTriesTheOppositeSideOnceFromTheSameFooting() {
        var history = new HoleWatch.Detours();
        var cliff = new BlockPos(-580, 63, -102);
        assertEquals(1, history.skirtSide(cliff, FLOOR, 1));
        assertTrue(HoleWatch.Detours.samePatch(cliff, new BlockPos(-579, 63, -102)));
        // A way that somebody knew beforehand has no beginning of a detour.
        assertFalse(HoleWatch.Detours.samePatch(null, cliff));
        history.missedSkirt(cliff, FLOOR, 10, 1);
        assertEquals(-1, history.skirtSide(cliff.east(), FLOOR, 11));
        history.missedSkirt(cliff.east(), FLOOR, 20, -1);
        assertEquals(0, history.skirtSide(cliff, FLOOR, 21));
        assertEquals(1, history.skirtSide(cliff.above(), FLOOR, 21));
        assertEquals(1, history.skirtSide(cliff, FLOOR, 420));
        assertTrue(history.tryTrail(cliff, FLOOR, 21));
    }

    @Test void avoidTheSameStrollAfterRescueButKeepASolePitExitAvailable() {
        var end = new BlockPos(435, 63, -44);
        var costs = Map.of(end, 150);
        assertEquals(HolePlan.REFUSED, HoleWatch.exitCosts(costs, true).get(end));
        assertEquals(150, HoleWatch.exitCosts(costs, false).get(end));
    }

    @Test void aCompassLegMayEndInWaterButTheFarBankMustStillAdvanceTheTrip() {
        var shore = new BlockPos(502, 63, -25);
        var feet = Vec3.atBottomCenterOf(shore);
        var goal = feet.add(-12, 5, 0);
        assertEquals(23, WaterCrossing.probeLength(12));
        assertEquals(WaterCrossing.REACH, WaterCrossing.probeLength(44));
        assertTrue(WaterCrossing.advances(feet, goal, shore.west(18)));
        assertFalse(WaterCrossing.advances(feet, goal, shore.west(23)));
        assertFalse(WaterCrossing.advances(feet, goal, shore.north(4)));
    }

    @Test void haulingIsLimitedToStableNaturalStairs() {
        for (var block : List.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.STONE, Blocks.ANDESITE))
            assertTrue(HillClimb.naturalBank(block.defaultBlockState()));
        for (var block : List.of(Blocks.COBBLESTONE, Blocks.STONE_BRICKS, Blocks.SPRUCE_PLANKS,
                Blocks.SPRUCE_LOG, Blocks.IRON_ORE, Blocks.SAND, Blocks.GRAVEL, Blocks.WATER, Blocks.LAVA))
            assertFalse(HillClimb.naturalBank(block.defaultBlockState()));
    }
}
