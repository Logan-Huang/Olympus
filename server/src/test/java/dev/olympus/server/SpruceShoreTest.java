package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static dev.olympus.server.Skill.Outcome.FAILED;
import static dev.olympus.server.Skill.Outcome.SUCCESS;
import static org.junit.jupiter.api.Assertions.*;

/** Bot16's spruce turn. Only the endpoints were logged. The trail is a minimal
 * example and progress at block centers says nothing about bank visibility. */
class SpruceShoreTest {
    private static final BlockPos START = new BlockPos(-50, 108, 17);
    private static final BlockPos RIDGE = new BlockPos(-356, 72, 365);
    private static final BlockPos SLOPE = new BlockPos(-355, 67, 368);
    private static final BlockPos ENTRY = new BlockPos(-359, 63, 370);
    private static final BlockPos TURN = new BlockPos(-362, 63, 387);
    private static final BlockPos EXIT = new BlockPos(-376, 63, 364);
    private static final BlockPos YARD = new BlockPos(-47, 108, 12);
    private static SchematicBuild site;

    @BeforeAll static void setup() {
        ClickBench.start();
        var model = new SchematicFile.Model("schem", 1, 2, 1, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{0, 1}, 1, 0, 0, 0, 1).withSections(null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-shore.schem", model, List.of(), Map.of());
        site = new SchematicBuild(plan, YARD.below(2), List.of(new Agent("Iris", "Iris")), null, null, List.of(), null);
    }

    @Test void theDetourCrossingAdvancesItsOwnWaypointWhileReversingTheExpedition() {
        var feet = Vec3.atBottomCenterOf(new BlockPos(-268, 64, 220));
        var exit = new BlockPos(-253, 63, 179);
        var via = Vec3.atBottomCenterOf(new BlockPos(-231, 63, 197));
        var heading = Vec3.directionFromRotation(0, 33.75f);
        assertTrue(WaterCrossing.advances(feet, via, exit));
        assertTrue(Vec3.atBottomCenterOf(exit).subtract(feet).dot(heading) < -42);
    }

    @Test void emptyWideTripSpendsOneOfItsFiveWalksOnTheDeparture() {
        var attempt = new MaterialTrip.HomeAttempt();
        var trail = new ArrayList<>(List.of(START, RIDGE, SLOPE, TURN));
        int stalls = 0;
        for (var goal : List.of(SLOPE, SLOPE, RIDGE, START, RIDGE)) {
            assertEquals(goal, attempt.goal(trail, TURN, site, 0, stalls, true));
            stalls = MaterialTrip.returnMisses(stalls, FAILED, null, TURN);
        }
        assertEquals(MaterialTrip.RETURN_LIMIT, stalls);
        assertEquals(List.of(START, RIDGE), trail);
        assertTrue(WaterCrossing.advances(Vec3.atBottomCenterOf(TURN), Vec3.atBottomCenterOf(START), EXIT));
        assertNull(attempt.goal(trail, START.east(3), site, 0, 4, true));
        assertNotNull(attempt.goal(trail, YARD, site, 0, 4, true));
    }

    @Test void retreatCannotRenewTheDetourOrLeaveItsTighterRadiusOnTheTrail() {
        var attempt = new MaterialTrip.HomeAttempt();
        var trail = new ArrayList<>(List.of(START, RIDGE));
        assertEquals(START, attempt.goal(trail, TURN, site, 0, 3, true));
        var edge = Vec3.atBottomCenterOf(START).add(2.5, 1, 0);
        assertTrue(BlockPos.containing(edge).distSqr(START) > 9);
        assertFalse(Walk.arrived(edge, Vec3.atBottomCenterOf(START), attempt.radius()));
        assertEquals(RIDGE, attempt.goal(trail, TURN, site, 0, 3, true));
        assertTrue(Walk.arrived(edge, Vec3.atBottomCenterOf(START), attempt.radius()));
    }

    @Test void aReversalAfterTheSwimStillSpendsTheLastMiss() {
        var attempt = new MaterialTrip.HomeAttempt();
        var trail = new ArrayList<>(List.of(START, RIDGE));
        assertEquals(START, attempt.goal(trail, TURN, site, 0, 3, true));
        int misses = MaterialTrip.returnMisses(3, FAILED, null, EXIT);
        assertEquals(4, misses);
        assertEquals(RIDGE, attempt.goal(trail, EXIT, site, 0, misses, true));
        assertEquals(MaterialTrip.RETURN_LIMIT, MaterialTrip.returnMisses(misses, FAILED, null, TURN));
        assertEquals(0, MaterialTrip.returnMisses(misses, SUCCESS, null, RIDGE));
    }

    @Test void onlyARejoinedLandingCanShortenTheTrailAfterTheDetour() {
        var attempt = new MaterialTrip.HomeAttempt();
        var landing = RIDGE.north(24);
        var trail = new ArrayList<>(List.of(START, landing.north(20), landing, RIDGE));
        assertEquals(START, attempt.goal(trail, TURN, site, 0, 3, true));
        assertEquals(RIDGE, attempt.goal(trail, landing.below(3), site, 0, 4, true));
        assertEquals(4, trail.size());
        var rejoined = new MaterialTrip.HomeAttempt();
        assertEquals(START, rejoined.goal(trail, TURN, site, 0, 3, true));
        assertEquals(landing.north(20), rejoined.goal(trail, landing.above(), site, 0, 4, true));
        assertEquals(List.of(START, landing.north(20)), trail);
    }

    @Test void ordinaryTripsStillRetraceTheirStepsAndLoadedOnesStillNeedTheFloor() {
        var attempt = new MaterialTrip.HomeAttempt();
        var trail = new ArrayList<>(List.of(START, RIDGE, SLOPE, ENTRY, TURN));
        assertEquals(ENTRY, attempt.goal(trail, TURN, site, 0, 3, false));
        assertEquals(ENTRY, attempt.goal(trail, TURN, null, 0, 3, true));
        assertEquals(YARD, attempt.goal(trail, TURN, site, 1, 3, true));
        assertEquals(MaterialTrip.RETURN_LIMIT, MaterialTrip.returnMisses(4, SUCCESS, site, START));
        assertEquals(0, MaterialTrip.returnMisses(4, SUCCESS, site, YARD));
        assertNull(attempt.goal(trail, START, site, 0, 3, true));
        assertEquals(START, attempt.goal(trail, TURN, site, 0, 3, true));
        assertEquals(YARD, attempt.goal(trail, EXIT, site, 1, 4, true));
    }

    @Test void theLaterYardExitWouldAdvanceTheSecondGoalButNotTheFirst() {
        var feet = Vec3.atBottomCenterOf(TURN);
        assertFalse(WaterCrossing.advances(feet, Vec3.atBottomCenterOf(SLOPE), EXIT));
        assertTrue(WaterCrossing.advances(feet, Vec3.atBottomCenterOf(RIDGE), EXIT));
        assertTrue(WaterCrossing.advances(feet, Vec3.atBottomCenterOf(YARD), EXIT));
        assertTrue(WaterCrossing.advances(feet, Vec3.atBottomCenterOf(SLOPE), ENTRY));
    }
}
