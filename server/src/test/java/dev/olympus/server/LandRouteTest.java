package dev.olympus.server;

import dev.olympus.server.LandRoute.Look;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import org.junit.jupiter.api.Test;

import java.util.function.IntBinaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class LandRouteTest {
    /** Heights by column. A walker sees any column within range that is not hidden behind something two blocks higher. */
    private static class Land implements LandRoute.Eyes {
        final IntBinaryOperator height;
        final java.util.function.BiPredicate<Integer, Integer> water;
        java.util.function.BiPredicate<Integer, Integer> lava = (x, z) -> false;
        double x = 0.5, z = 0.5, y;
        int looks;

        Land(IntBinaryOperator height, java.util.function.BiPredicate<Integer, Integer> water) {
            this.height = height;
            this.water = water;
            y = height.applyAsInt(0, 0);
        }

        @Override public double height() { return y + 1.62; }
        @Override public double distance(Cell cell) { return cell.distance(x, z); }

        @Override public Look look(Cell cell, double from) {
            looks++;
            double dx = cell.x() + 0.5 - x, dz = cell.z() + 0.5 - z;
            int top = height.applyAsInt(cell.x(), cell.z()), steps = (int) Math.ceil(Math.hypot(dx, dz) * 2);
            for (int i = 1; i < steps; i++) {
                int cx = (int) Math.floor(x + dx * i / steps), cz = (int) Math.floor(z + dz * i / steps);
                if (cx == cell.x() && cz == cell.z()) break;
                double ray = y + 1.62 + (top - y - 1.62) * i / steps;
                if (height.applyAsInt(cx, cz) > ray) return Look.UNSEEN;
            }
            if (lava.test(cell.x(), cell.z())) return Look.HAZARD;
            if (water.test(cell.x(), cell.z())) return Look.water(top);
            double rise = top - from;
            if (rise > 1) return Look.BARRIER;
            // The top of a block above the eyes cannot be seen, only its side.
            if (top > height()) return Look.UNSEEN;
            return rise < -3 ? Look.BARRIER : Look.floor(new Surface(top, true, true));
        }
    }

    /** Walk the plans until the goal. Returns blocks walked, or -1 when no plan leads on. */
    private static double walk(Land land, double goalX, double goalZ, int plans) {
        var route = new LandRoute(goalX, goalZ, 2);
        double walked = 0;
        for (int i = 0; i < plans; i++) {
            var here = new Cell((int) Math.floor(land.x), (int) Math.floor(land.z));
            route.begin(here, new Surface(land.y, true));
            for (int tick = 0; !route.advance(land, 18); tick++) assertTrue(tick < 400, "Planning never ends");
            assertFalse(route.blind(), "A walker sees around its own feet");
            if (route.path().isEmpty()) return route.reached() ? walked : -1;
            for (var leg : route.path()) {
                var step = leg.step();
                assertTrue(step.y() - land.y <= 1 && land.y - step.y() <= 3, "Impossible step");
                walked += Math.hypot(step.cell().x() + 0.5 - land.x, step.cell().z() + 0.5 - land.z);
                land.x = step.cell().x() + 0.5;
                land.z = step.cell().z() + 0.5;
                land.y = step.y();
            }
            if (route.reached()) return walked;
        }
        return fail("Still walking after " + walked + " blocks at " + land.x + ", " + land.z);
    }

    /** A slope of one in one between two walls, on which a walk may go three blocks below its feet. */
    @Test void aLimitThatFollowsTheFeetDownIsNoWallAnyMore() {
        var land = new Land((x, z) -> Math.abs(z) == 3 ? 80 : 64 - Math.clamp(x, 0, 12), (x, z) -> false);
        double[] lowest = {61};
        int[] walls = {0};
        var eyes = new LandRoute.Eyes() {
            @Override public double height() { return land.height(); }
            @Override public double distance(Cell cell) { return land.distance(cell); }
            @Override public Look look(Cell cell, double from) {
                var look = land.look(cell, from);
                if (Math.abs(cell.z()) == 3) walls[0]++;
                return look.kind() == LandRoute.Kind.FLOOR && look.floor().y() < lowest[0] ? Look.low(look.floor()) : look;
            }
        };
        // Three blocks below somebody who has gone down three already.
        var route = new LandRoute(6.5, 0.5, 0.4);
        land.x = 3.5;
        land.y = 61;
        route.begin(new Cell(3, 0), new Surface(61, true));
        while (!route.advance(eyes, 100)) {}
        assertFalse(route.reached(), "not below the limit");
        int seen = walls[0];
        lowest[0] = 58;
        route.deepen(58);
        route.begin(new Cell(3, 0), new Surface(61, true));
        while (!route.advance(eyes, 100)) {}
        assertTrue(route.reached());
        assertTrue(walls[0] - seen <= 20, "looked at the walls again " + (walls[0] - seen) + " times after " + seen);
        assertTrue(route.path().stream().allMatch(leg -> Math.abs(leg.step().cell().z()) < 3), "a wall is still a wall");
    }

    @Test void openGroundIsCrossedInAStraightLineAndFewPlans() {
        double walked = walk(new Land((x, z) -> 64, (x, z) -> false), 100.5, 0.5, 6);
        assertEquals(98, walked, 1.5);
    }

    @Test void aHillIsClimbedAndDescendedInsteadOfCircled() {
        // A ridge twelve high across the whole way, one block up for each two along.
        double walked = walk(new Land((x, z) -> 64 + Math.max(0, 12 - Math.abs(x - 40) / 2), (x, z) -> false), 80.5, 0.5, 20);
        assertTrue(walked > 0 && walked < 90, "Walked " + walked);
    }

    @Test void aSteepStaircaseIsClimbedOneViewAtATime() {
        // One up for each one along: from any step only the next one shows its top.
        double walked = walk(new Land((x, z) -> Math.abs(z) > 2 ? 90 : 64 + Math.clamp(x - 3, 0, 14), (x, z) -> false), 30.5, 0.5, 40);
        assertTrue(walked > 0 && walked < 45, "Walked " + walked);
    }

    @Test void aSteepWayDownIsNotTakenForAWallBecauseItsLipHidesIt() {
        // A summit one block wide with slopes of two down for each one along, on every side.
        double walked = walk(new Land((x, z) -> Math.max(64, 90 - 2 * Math.max(Math.abs(x), Math.abs(z))), (x, z) -> false), 40.5, 0.5, 60);
        // Each step shows only the next, so the way down winds a little.
        assertTrue(walked > 0 && walked < 80, "Walked " + walked);
    }

    @Test void aDeadEndIsLeftOnceAndNotEnteredAgain() {
        // A canyon open to the west, thirty deep, with a cliff at its end. The way on is around it.
        IntBinaryOperator canyon = (x, z) -> (x >= 10 && x <= 42 && Math.abs(z) == 6 || x == 42 && Math.abs(z) <= 6) ? 80 : 64;
        double walked = walk(new Land(canyon, (x, z) -> false), 70.5, 0.5, 40);
        assertTrue(walked > 0 && walked < 190, "Walked " + walked);
    }

    @Test void nobodyPacesBetweenTheSameTwoViews() {
        var land = new Land((x, z) -> 64, (x, z) -> false);
        var route = new LandRoute(100.5, 0.5, 2);
        route.begin(new Cell(0, 0), new Surface(64, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 20_000);
        var first = route.path().getLast().step().cell();
        // It went there, nothing led on, and it is back where it started.
        route.begin(first, new Surface(64, true));
        route.begin(new Cell(0, 0), new Surface(64, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 40_000);
        var second = route.path().getLast().step().cell();
        assertTrue(second.distance(first.x() + 0.5, first.z() + 0.5) >= 3, first + " again: " + second);
    }

    @Test void aRiverIsSwumWhereTheFarBankIsInView() {
        var land = new Land((x, z) -> 63, (x, z) -> x >= 20 && x < 28);
        var route = new LandRoute(50.5, 0.5, 2);
        route.begin(new Cell(0, 0), new Surface(63, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 20_000);
        // From the start the far bank is out of range, so the first plan stops at the near one or beyond.
        land.x = 18.5;
        route.begin(new Cell(18, 0), new Surface(63, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 20_000);
        var path = route.path();
        assertEquals(8, path.stream().filter(LandRoute.Leg::water).count(), "Swim straight across");
        assertFalse(path.getLast().water(), "Never stop in the water");
        assertTrue(path.getLast().step().cell().x() > 28);
    }

    @Test void aHighBankIsNoWayOutOfTheWater() {
        // The far bank stands two above the water. Far to one side it is low, and a slope leads up behind it.
        var land = new Land((x, z) -> x < 14 || z > 16 ? 63 : z > 14 ? 64 : 65, (x, z) -> x >= 8 && x < 14);
        double walked = walk(land, 30.5, 0.5, 30);
        // It may try the wrong side of an endless river first, but it does not pace up and down.
        assertTrue(walked > 40 && walked < 180, "Walked " + walked);
    }

    @Test void lavaIsKeptAtADistance() {
        var land = new Land((x, z) -> 64, (x, z) -> false);
        land.lava = (x, z) -> x >= 10 && x <= 14 && Math.abs(z) <= 3;
        var route = new LandRoute(24.5, 0.5, 1);
        route.begin(new Cell(0, 0), new Surface(64, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 20_000);
        for (var leg : route.path()) {
            var cell = leg.step().cell();
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (dx == 0 || dz == 0)
                assertFalse(land.lava.test(cell.x() + dx, cell.z() + dz), "Beside the lava at " + cell);
        }
        assertTrue(route.reached());
    }

    @Test void aWallThatWasSeenShutsTheStepsThroughIt() {
        // One block thick at x 5, and a step up at x -3.
        var land = new Land((x, z) -> x == 5 && Math.abs(z) < 8 ? 3 : x <= -3 ? 1 : 0, (x, z) -> false);
        var route = new LandRoute(20.5, 0.5, 2);
        route.begin(new Cell(0, 0), new Surface(0, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 5000);
        assertTrue(route.shut(new Footpaths.Stand(4, 0, 0), new Footpaths.Stand(5, 0, 0)));
        assertTrue(route.shut(new Footpaths.Stand(4, 0, 0), new Footpaths.Stand(6, 0, 0)), "and the jump over it");
        assertFalse(route.shut(new Footpaths.Stand(2, 0, 0), new Footpaths.Stand(4, 0, 0)));
        assertFalse(route.shut(new Footpaths.Stand(-2, 0, 0), new Footpaths.Stand(-3, 1, 0)));
        assertFalse(route.shut(new Footpaths.Stand(4, 0, 40), new Footpaths.Stand(6, 0, 40)), "never seen");
        assertFalse(route.shut(new Footpaths.Stand(4, 9, 0), new Footpaths.Stand(6, 9, 0)), "seen from another height");
        route.reconsider();
        assertFalse(route.shut(new Footpaths.Stand(4, 0, 0), new Footpaths.Stand(5, 0, 0)), "forgotten");
    }

    @Test void aDitchThatOneJumpsOverShutsNoStep() {
        // One block wide at x 5, two wide at x 9.
        var land = new Land((x, z) -> 0, (x, z) -> false) {
            @Override public Look look(Cell cell, double from) {
                looks++;
                return cell.x() == 5 || cell.x() == 9 || cell.x() == 10 ? Look.GAP : Look.floor(new Surface(0, true, true));
            }
        };
        for (int x : new int[]{0, 7}) {
            var route = new LandRoute(20.5, 0.5, 2);
            route.begin(new Cell(x, 0), new Surface(0, true));
            while (!route.advance(land, 18)) assertTrue(land.looks < 5000);
            if (x == 0) {
                assertFalse(route.shut(new Footpaths.Stand(4, 0, 0), new Footpaths.Stand(6, 0, 0)), "jumped");
                assertTrue(route.shut(new Footpaths.Stand(4, 0, 0), new Footpaths.Stand(5, 0, 0)), "down into it");
            } else assertTrue(route.shut(new Footpaths.Stand(8, 0, 0), new Footpaths.Stand(11, 0, 0)), "too wide");
        }
    }

    @Test void walledInMeansNoWayOn() {
        assertEquals(-1, walk(new Land((x, z) -> Math.max(Math.abs(x), Math.abs(z)) == 5 ? 70 : 64, (x, z) -> false), 40.5, 0.5, 30));
    }

    @Test void aPlanFromFarAheadWaitsForACloserLook() {
        // A wall hides everything behind the place the walker is heading for.
        var land = new Land((x, z) -> x == 9 && Math.abs(z) < 4 ? 70 : 64, (x, z) -> false);
        var route = new LandRoute(60.5, 0.5, 2);
        route.begin(new Cell(11, 0), new Surface(64, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 20_000);
        assertTrue(route.blind());
        assertTrue(route.path().isEmpty());
    }

    @Test void aRefusedStepIsAvoidedAndCanBeReconsidered() {
        var land = new Land((x, z) -> z == 0 && x >= -1 || x > 6 ? 64 : 70, (x, z) -> false);
        var route = new LandRoute(20.5, 0.5, 2);
        route.begin(new Cell(0, 0), new Surface(64, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 20_000);
        assertTrue(route.reached());
        route.refuse(new Cell(3, 0));
        route.begin(new Cell(0, 0), new Surface(64, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 20_000);
        // The walls ahead are half hidden from here, so it may step closer to look. It never takes the refused step.
        assertFalse(route.reached());
        assertTrue(route.path().stream().allMatch(leg -> leg.step().cell().x() < 3));
        route.reconsider();
        route.begin(new Cell(0, 0), new Surface(64, true));
        while (!route.advance(land, 18)) assertTrue(land.looks < 20_000);
        assertTrue(route.reached());
    }
}
