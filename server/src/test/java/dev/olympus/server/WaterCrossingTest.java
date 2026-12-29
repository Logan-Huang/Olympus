package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WaterCrossingTest {
    private static final BlockPos SHORE = new BlockPos(394, 63, -68);
    private static final Vec3 FEET = Vec3.atBottomCenterOf(SHORE);
    private static final Vec3 GOAL = FEET.add(12, 0, 0);
    private static final Identifier WORLD = Identifier.withDefaultNamespace("overworld");

    @Test void anOffsetReturnCanLookBackToItsOwnBankWhenTheRidgeGoalRepeats() {
        var from = new BlockPos(200, -51, 200);
        var feet = new Vec3(200.64485495, -51, 200.65221474);
        var bank = from.offset(-9, 0, -4);
        var ridge = new WaterCrossing.Approach(1, WORLD, from, Vec3.atBottomCenterOf(from.offset(-11, 6, 7)));
        var home = new WaterCrossing.Approach(1, WORLD, from, ridge.goal().add(0, 0, 16));
        var out = new WaterCrossing.Approach(1, WORLD, bank, feet.add(9, 0, 4));
        var outward = new WaterCrossing.Crossing(Vec3.atBottomCenterOf(bank), from, 10, 18);
        assertSame(outward, new WaterCrossing().sides(out, 400, 20, turn -> outward));
        assertTrue(WaterCrossing.advances(feet, ridge.goal(), bank));
        assertFalse(WaterCrossing.advances(feet, home.goal(), bank));

        var forward = ridge.goal().subtract(feet).horizontal();
        var back = new WaterCrossing.Crossing(feet, bank, 10, 18);
        var angles = new ArrayList<Integer>();
        assertNull(new WaterCrossing().sides(ridge, 520, forward.length(), turn -> null));
        assertNull(new WaterCrossing().sides(home, 557, home.goal().subtract(feet).horizontalDistance(), turn -> {
            assertEquals(38, Math.abs(turn), "A losing reversal must not displace the usual probes");
            return null;
        }));
        var selected = new WaterCrossing().sides(ridge, 594, forward.length(), turn -> {
            angles.add(turn);
            var ray = forward.yRot((float) Math.toRadians(turn)).normalize();
            return BlockPos.containing(feet.add(ray.scale(10))).equals(bank) ? back : null;
        });
        assertSame(back, selected, "Missed the sole advancing bank with " + angles);
        assertTrue(angles.size() <= 2);
    }

    @Test void theLaunchOnlySuggestsOneFreshLookAndCannotSupplyAnExit() {
        // A different orientation and width. The dry launch gains over two blocks on the eastward goal.
        var bank = SHORE.offset(5, 0, -7);
        var from = new WaterCrossing.Approach(60, WORLD, bank, FEET.add(-5, 0, 7));
        var at = new WaterCrossing.Approach(60, WORLD, SHORE, GOAL);
        var otherGoal = new WaterCrossing.Approach(60, WORLD, SHORE, FEET.add(-12, 0, 0));
        var crossing = new WaterCrossing.Crossing(Vec3.atBottomCenterOf(bank), SHORE, 9, 10);
        assertSame(crossing, new WaterCrossing().sides(from, 0, 17, turn -> crossing));
        assertEquals(38, firstMiss(otherGoal, 80));
        var rays = new ArrayList<Integer>();
        assertNull(new WaterCrossing().sides(at, 120, 12, turn -> {
            rays.add(turn);
            return null; // The water or the bank is no longer safe.
        }));
        assertEquals(List.of(54, -38), rays);
        assertEquals(38, firstMiss(otherGoal, 160));
        assertEquals(38, firstMiss(at, 200));
    }

    @Test void ordinarySearchSurvivesAnUnconfirmedLandingOrExpiredLaunch() {
        var bank = SHORE.offset(5, 0, -7);
        var from = new WaterCrossing.Approach(62, WORLD, bank, FEET.add(-5, 0, 7));
        var crossing = new WaterCrossing.Crossing(Vec3.atBottomCenterOf(bank), SHORE, 9, 10);
        var at = new WaterCrossing.Approach(62, WORLD, SHORE, GOAL);
        for (var candidate : List.of(new WaterCrossing.Approach(62, WORLD, SHORE.above(), GOAL),
                new WaterCrossing.Approach(62, WORLD, SHORE.east(), GOAL),
                new WaterCrossing.Approach(62, Identifier.withDefaultNamespace("the_nether"), SHORE, GOAL),
                new WaterCrossing.Approach(64, WORLD, SHORE, GOAL),
                new WaterCrossing.Approach(62, WORLD, SHORE, GOAL, true), at)) {
            assertSame(crossing, new WaterCrossing().sides(from, 0, 17, turn -> crossing));
            var prior = new WaterCrossing.Approach(candidate.entity(), candidate.dimension(), candidate.from(), FEET.add(-12, 0, 0));
            firstMiss(prior, 80);
            assertEquals(38, firstMiss(candidate, candidate == at ? 400 : 120), candidate.toString());
        }
    }

    @Test void freshWalksFromTheSameDryBankToWrenstepReachAllFourPairs() {
        var from = new BlockPos(-399, 64, 359);
        var yard = Vec3.atBottomCenterOf(new BlockPos(-47, 108, 12));
        double distance = yard.subtract(Vec3.atBottomCenterOf(from)).horizontalDistance();
        for (int cadence : new int[]{20, 40, 80}) {
            var approach = new WaterCrossing.Approach(100 + cadence, WORLD, from, yard);
            var angles = new ArrayList<Integer>();
            for (int tick = 0; tick < cadence * 4; tick += cadence) {
                var walk = new WaterCrossing();
                assertNull(walk.sides(approach, tick, distance, turn -> {
                    angles.add(turn);
                    return null;
                }));
            }
            assertEquals(List.of(38, -38, 72, -72, 18, -18, 54, -54), angles, "ticks between attempts " + cadence);
        }
    }

    @Test void onlyRecentMissesFromTheSamePlayerShoreAndDestinationCarryOver() {
        var at = new WaterCrossing.Approach(2, WORLD, SHORE, GOAL);
        var other = new WaterCrossing.Approach(4, WORLD, SHORE, GOAL);
        var next = new WaterCrossing.Approach(2, WORLD, SHORE.east(), GOAL);
        var moved = new WaterCrossing.Approach(2, WORLD, SHORE.east(), GOAL.add(1, 0, 0));
        var scan = new WaterCrossing();
        assertNull(scan.sides(at, 0, 12, angle -> null));
        assertEquals(38, firstMiss(other, 40));
        assertEquals(28, firstMiss(at, 40));
        assertEquals(38, firstMiss(next, 80));
        assertEquals(38, firstMiss(moved, 120));
        assertEquals(38, firstMiss(moved, 520));
        var seen = new WaterCrossing.Crossing(FEET, SHORE.east(8), 8, 12);
        assertSame(seen, new WaterCrossing().sides(moved, 560, 12, angle -> {
            assertEquals(28, angle);
            return seen;
        }));
        assertEquals(38, firstMiss(moved, 600));
    }

    private static int firstMiss(WaterCrossing.Approach approach, int tick) {
        var angles = new ArrayList<Integer>();
        assertNull(new WaterCrossing().sides(approach, tick, 12, angle -> {
            angles.add(angle);
            return null;
        }));
        return angles.getFirst();
    }

    @Test void twoSecondRetriesCanFindANarrowOpeningEvenWhenTheClockKeepsTheSameParity() {
        var scan = new WaterCrossing();
        var angles = new HashSet<Integer>();
        for (int second = 0; second < 8; second += 2) {
            int angle = scan.sideDegrees(second, 12);
            assertTrue(12 * (1 - Math.sin(Math.toRadians(angle))) > 1, "a short leg needs a usable angle");
            angles.add(angle);
        }
        assertTrue(angles.stream().anyMatch(angle -> angle < 25), "a narrow opening between forward and 38 degrees");
        assertEquals(4, angles.size());
    }

    @Test void aClimbableButSidewaysColumnCannotHideTheAdvancingNeighbor() {
        var scan = new WaterCrossing();
        var side = SHORE.east().north();
        var across = side.east();
        var columns = new BlockPos[]{side, across};
        assertNull(scan.select(FEET, GOAL, 0, columns, Map.of(side, side)::get), "no witnessed landing ahead");
        assertEquals(across, scan.select(FEET, GOAL, 0, columns, Map.of(side, side, across, across)::get));
    }

    @Test void theSameTwoBlockHopDoesNotUseUpThreeCrossingsInOnePocket() {
        var scan = new WaterCrossing();
        var exit = new BlockPos(396, 63, -69);
        var other = exit.south();
        var columns = new BlockPos[]{exit, other};
        var visible = Map.of(exit, exit, other, other);
        assertEquals(exit, scan.select(FEET, GOAL, 0, columns, visible::get));
        scan.planned(SHORE, exit, 0);
        assertEquals(other, scan.select(FEET, GOAL, 140, columns, visible::get));
        assertNull(scan.select(FEET, GOAL, 140, columns, Map.of(exit, exit)::get));
        assertEquals(exit, scan.select(FEET.add(-1, 0, 0), GOAL, 140, columns, visible::get));
        assertEquals(exit, scan.select(FEET, GOAL, 400, columns, visible::get));
    }

    /** The water is the block at 62. Ground flush with it is at 63, and the next one up at 64 is out of reach for whoever swims. */
    @Test void aSwimmerGetsUpOnTheLowBankAndNotOnTheHighOne() {
        assertTrue(WaterCrossing.climbs(63, 62));
        assertTrue(WaterCrossing.climbs(63.5, 62), "a slab on the low bank");
        assertFalse(WaterCrossing.climbs(64, 62));
        assertFalse(WaterCrossing.climbs(65, 62));
    }

    @Test void outOfTheWaterEveryStepIsAsBefore() { assertTrue(WaterCrossing.climbs(64, Integer.MIN_VALUE)); }
}
