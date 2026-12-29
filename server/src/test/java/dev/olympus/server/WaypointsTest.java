package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

final class WaypointsTest {
    private static final Surface FLAT = new Surface(64, true);
    private static final Cell HOME = new Cell(0, 0);

    @Test void followAHeadingAcrossVisibleBanksWithoutAssumingADestinationHeight() {
        var next = new Cell(1, 0);
        for (var landing : List.of(new Surface(65, true), new Surface(62, true, true),
                new Surface(62, true), new Surface(60, true, true), Surface.DANGER)) {
            var search = new Waypoints(HOME, FLAT, 44, 64, .5, 3, List.of(), false, List.of(), null, true);
            for (int step = 0; step < 50; step++)
                if (search.advance(cell -> cell.equals(next) ? landing
                        : cell.x() == 0 ? FLAT : Surface.UNKNOWN, 3)) break;
            assertEquals(landing.y() == 65 || landing.y() == 62 && landing.dropClear(),
                    search.path().stream().anyMatch(s -> s.cell().equals(next)));
        }
    }

    @Test void aLongHaulCanSkirtTwoDistinctBanksButNeverCircleOneIndefinitely() {
        assertNull(Waypoints.hillside(90, 0, false), "a survey or recovery keeps its short range");
        assertNull(Waypoints.hillside(112, 0, true));
        assertTrue(Waypoints.hillside(90, 0, true).side() < 0);
        assertNull(Waypoints.hillside(78, 90, true), "no second attempt on the same ridge");
        assertNull(Waypoints.hillside(26, 90, true));
        var near = Waypoints.hillside(24, 90, true);
        assertTrue(near.side() > 0 && near.forward() > 0);
        assertEquals(0, near.rise(), "a near detour follows the contour");
        assertNull(Waypoints.hillside(18, 24, true), "no third detour");
        assertNull(Waypoints.hillside(15, 90, true), "already near home");
        assertNotNull(Waypoints.hillside(22, 0, false), "ordinary valley crossing");
        assertNull(Waypoints.hillside(22, 35, false));
    }

    @Test void aDistantCarrierCanReplanAroundTheShoreAndClimbToTheHouseFloor() {
        // A 603-block return with an impassable inlet and thirteen uphill steps.
        Function<Cell, Surface> terrain = c -> {
            if (c.x() >= 270 && c.x() <= 273 && Math.abs(c.z()) <= 9) return Surface.DANGER;
            return new Surface(95 + Math.clamp((c.x() - 560) / 2, 0, 13), true);
        };
        var walked = new ArrayDeque<Cell>();
        var here = HOME;
        boolean around = false;
        for (int leg = 0; leg < 130 && here.distance(603.5, .5) > 4; leg++) {
            var floor = terrain.apply(here);
            var route = new Waypoints(here, floor, 603.5, 108, .5, 4, walked).preferAscent();
            // A look from below cannot map the whole staircase.
            var path = finish(route, here, cell -> {
                var seen = terrain.apply(cell);
                return seen.y() > floor.y() + 1 ? Surface.UNKNOWN : seen;
            });
            assertFalse(path.isEmpty());
            for (var step : path) {
                assertEquals(1, Math.max(Math.abs(here.x() - step.cell().x()), Math.abs(here.z() - step.cell().z())));
                assertTrue(terrain.apply(step.cell()).reachableFrom(terrain.apply(here), 108));
                here = step.cell();
                if (here.x() == 270 && Math.abs(here.z()) > 9) around = true;
                walked.addLast(here);
                if (walked.size() > 64) walked.removeFirst();
            }
        }
        assertTrue(around);
        assertTrue(here.distance(603.5, .5) <= 4);
        assertEquals(108, terrain.apply(here).y());
    }

    @Test void retraceOnlySafePreviouslyOccupiedTreadsAndDoNotReverseIntoTheTrap() {
        var east = new Cell(1,0);
        var west = new Cell(-1,0);
        var trail = new ArrayDeque<>(List.of(west,HOME,east,HOME));
        assertEquals(new Step(west,64),Waypoints.backtrack(trail,HOME,c->FLAT,Set.of(),Set.of(east),64));
        assertNull(Waypoints.backtrack(trail,HOME,c->FLAT,Set.of(west),Set.of(east),64));
        for (var unsafe : List.of(Surface.UNKNOWN, Surface.DANGER, new Surface(61,true,true),new Surface(66,true)))
            assertNull(Waypoints.backtrack(trail,HOME,c->c.equals(HOME)?FLAT:unsafe,Set.of(),Set.of(),60));
        assertNull(Waypoints.backtrack(trail,HOME,c->FLAT,Set.of(),Set.of(),65));
    }

    @Test void excludesARepeatedFirstEdgeWithoutPunishingASingleBacktrack() {
        var east = new Cell(1, 0);
        var north = new Cell(0, -1);
        var visited = new ArrayDeque<>(List.of(north, HOME, east, HOME, east));
        assertNull(Waypoints.repeatedEdge(visited));
        visited.add(HOME);
        assertEquals(east, Waypoints.repeatedEdge(visited));
        visited.add(north);
        assertNull(Waypoints.repeatedEdge(visited));
    }

    @Test void distantHomeBeyondABarrierRequiresLateralProgressAndNewObservations() {
        for (Surface edge : List.of(Surface.UNKNOWN, Surface.DANGER, new Surface(60, true))) {
            Cell here = new Cell(56, 0);
            var history = new ArrayDeque<Cell>();
            history.add(here);
            boolean detoured = false;
            Function<Cell, Surface> terrain = c ->
                    c.x() >= 29 && c.x() <= 30 && Math.abs(c.z()) <= 12 ? edge : FLAT;
            for (int i = 0; i < 32 && !here.equals(HOME); i++) {
                var plan = new Waypoints(here, FLAT, 0.5, 64, 0.5, 0.2, history);
                var path = finish(plan, here, terrain);
                assertFalse(path.isEmpty());
                assertTrue(path.size() <= Waypoints.SPAN);
                for (Step step : path) {
                    var dest = step.cell();
                    assertEquals(1, Math.max(Math.abs(dest.x() - here.x()), Math.abs(dest.z() - here.z())));
                    if (dest.diagonal(here)) {
                        assertEquals(FLAT, terrain.apply(new Cell(here.x(), dest.z())));
                        assertEquals(FLAT, terrain.apply(new Cell(dest.x(), here.z())));
                    }
                    assertEquals(FLAT, terrain.apply(step.cell()));
                    here = step.cell();
                    if (Math.abs(here.z()) > 12) detoured = true;
                    history.addLast(here);
                    if (history.size() > 64) history.removeFirst();
                }
            }
            assertTrue(detoured);
            assertEquals(HOME, here);
        }
    }

    @Test void followAnOpenWallForSeveralStepsWithoutReplanningEveryBlock() {
        var trail = List.of(new Cell(0, 2), new Cell(0, 1), HOME);
        var plan = new Waypoints(HOME, FLAT, 86.5, 64, 7.5, 1.35, trail);
        var path = finish(plan, HOME, c -> c.x() >= 1 ? Surface.UNKNOWN : FLAT);
        assertEquals(new Cell(0, -1), path.getFirst().cell());
        assertTrue(path.getLast().cell().z() <= -3);
    }

    @Test void followTheEdgePastTheLastVisibleTreadInsteadOfReversingInTheNextLane() {
        var trail = List.of(new Cell(0, 3), new Cell(0, 2), new Cell(0, 1), HOME);
        var plan = new Waypoints(HOME, FLAT, 13.5, 64, 7.5, 0.2, trail);
        var path = finish(plan, HOME, cell -> cell.x() >= 1 ? Surface.UNKNOWN : FLAT);
        assertEquals(new Cell(0, -1), path.getFirst().cell());

        for (var blocked : List.of(Surface.UNKNOWN, Surface.DANGER)) {
            var corner = new Waypoints(HOME, FLAT, 13.5, 64, 7.5, 0.2, trail);
            var retreat = finish(corner, HOME, c -> c.x() >= 1 || c.z() < 0 ? blocked : FLAT);
            assertFalse(retreat.isEmpty());
            assertTrue(retreat.stream().allMatch(step -> step.cell().x() <= 0 && step.cell().z() >= 0));
        }
    }

    @Test void noDestinationBeyondTheVisibleFrontierIsAssumedReachable() {
        var plan = new Waypoints(HOME, FLAT, 101.5, 64, 0.5, 1, List.of());
        var path = finish(plan, HOME, c -> c.x() >= 1 && c.x() <= 3 && c.z() == 0 ? FLAT : Surface.UNKNOWN);
        assertEquals(new Cell(3, 0), path.getLast().cell());
        assertEquals(3, path.size());
        assertEquals(new Cell(3, 0), Waypoints.next(path, new Step(HOME, 64)).cell());
        assertTrue(path.isEmpty());
    }

    @Test void refusesHazardsAndJumpsWithoutClearance() {
        for (var floor : List.of(Surface.DANGER, Surface.UNKNOWN, new Surface(62, true), new Surface(65, true))) {
            var plan = new Waypoints(HOME, new Surface(64, false), 64, 64, 0, 1, List.of());
            assertTrue(finish(plan, HOME, c -> floor).isEmpty());
        }
    }

    @Test void deeperStepRequiresCheckedLandingAndADownhillGoal() {
        var landing = new Surface(62, true, true);
        assertTrue(landing.reachableFrom(FLAT, 62));
        assertFalse(landing.reachableFrom(FLAT, 64));
        assertFalse(new Surface(62, true).reachableFrom(FLAT, 62));
        assertTrue(new Surface(61, true, true).reachableFrom(FLAT, 61));
        assertFalse(new Surface(60, true, true).reachableFrom(FLAT, 60));
        assertFalse(FLAT.reachableFrom(landing, 64));
        var edge = new Cell(1, 0);
        var plan = new Waypoints(HOME, FLAT, 64, 62, 0, 1, List.of());
        var path = finish(plan, HOME, cell -> cell.equals(edge) ? landing : Surface.UNKNOWN);
        assertEquals(new Step(edge, 62), path.getFirst());
    }

    @Test void honorsOneExpansionUnderLoadAndCapsLargerBudgets() {
        for (int budget : List.of(1, Integer.MAX_VALUE)) {
            var plan = new Waypoints(HOME, FLAT, 64, 64, 0, 1, List.of());
            int[] probes = {0};
            boolean ready = plan.advance(cell -> {
                probes[0]++;
                return FLAT;
            }, budget);
            if (budget == 1) assertFalse(ready);
            assertTrue(probes[0] <= Math.min(budget, Waypoints.STANDING) * 4);
        }
    }

    @Test void aFinishedSearchKeepsItsAnswerAndSpendsNothingMore() {
        var plan = new Waypoints(HOME, FLAT, 3, 64, 0, 1, List.of());
        var path = finish(plan, HOME, cell -> FLAT);
        assertTrue(plan.done());
        assertFalse(path.isEmpty());
        assertTrue(plan.advance(cell -> fail("A finished search observed another cell"), Waypoints.PER_TICK));
        assertEquals(List.copyOf(path), List.copyOf(plan.path()));
    }

    @Test void theBalancedProfileBudgetIsNoLongerCappedBelowItsSetting() {
        assertTrue(Waypoints.PER_TICK >= Performance.MAXIMUM.expansions());
        var plan = new Waypoints(HOME, FLAT, 64, 64, 0, 1, List.of());
        int[] probes = {0};
        assertFalse(plan.advance(cell -> {
            probes[0]++;
            return FLAT;
        }, Performance.BALANCED.expansions()));
        assertTrue(probes[0] > Performance.ECO.expansions() * 4, "Balanced searches expand more than one node a tick");
        assertTrue(probes[0] <= Performance.BALANCED.expansions() * 4);
    }

    @Test void aPocketCoversTheUnvisitedFloorBetweenTheCellsWalkedInIt() {
        assertFalse(Waypoints.Pocket.of(List.of()).contains(HOME));
        var pocket = Waypoints.Pocket.of(List.of(new Cell(2, -3), new Cell(3, 3), new Cell(-1, 0)));
        assertTrue(pocket.contains(new Cell(0, 0)), "Never stood on, but inside the walked patch");
        assertTrue(pocket.contains(new Cell(3, -3)));
        assertFalse(pocket.contains(new Cell(4, 0)));
        assertFalse(pocket.contains(new Cell(0, 4)));
        assertEquals(4.0 / 3 + 0.5, pocket.x(), 1e-9);
        assertEquals(0.5, pocket.z(), 1e-9);
    }

    @Test void aWideSearchFromAWalkedPocketLeavesThroughItsMouth() {
        // A U of unseen wall cells open to the west. The goal lies beyond the closed east side.
        Function<Cell, Surface> sensor = cell -> {
            boolean east = cell.x() == 4 && Math.abs(cell.z()) <= 4;
            boolean side = Math.abs(cell.z()) == 4 && cell.x() >= -4 && cell.x() <= 4;
            return east || side ? Surface.UNKNOWN : FLAT;
        };
        var inside = new Cell(3, 0);
        var walked = new java.util.ArrayList<Cell>();
        for (int z = -3; z <= 3; z++) {
            walked.add(new Cell(3, z));
            walked.add(new Cell(2, z));
        }
        var narrow = new Waypoints(inside, FLAT, 16, 64, 0, 1, List.of(), false, List.of(), null);
        var end = run(narrow, sensor).getLast().cell();
        assertTrue(end.x() > -4 && end.x() < 4 && Math.abs(end.z()) < 4, "An ordinary look stays inside: " + end);

        var pocket = Waypoints.Pocket.of(walked);
        var wide = new Waypoints(inside, FLAT, 16, 64, 0, 1, walked, false, List.of(pocket), pocket);
        var path = run(wide, sensor);
        var exit = path.getLast().cell();
        assertTrue(exit.x() < -4 || Math.abs(exit.z()) > 4, "The wide look ends outside the pocket: " + exit);
        for (var step : path) assertNotEquals(Surface.UNKNOWN, sensor.apply(step.cell()));
    }

    @Test void keepsLateralAndVerticalDetoursWhenCheckingForAnOpenRun() {
        var start = new Step(HOME, 64);
        var path = new ArrayDeque<Step>();
        assertTrue(Waypoints.forward(path, start, 1, 0));
        path.addFirst(new Step(new Cell(1, 0), 64));
        assertTrue(Waypoints.forward(path, start, 20, 18));
        assertFalse(Waypoints.forward(path, start, 1, 15));
        assertFalse(Waypoints.forward(path, start, -10, 0));
        for (int y : List.of(63, 65)) {
            path.addFirst(new Step(new Cell(1, 0), y));
            assertFalse(Waypoints.forward(path, start, 20, 0));
        }
    }

    @Test void doesNotSkipCornersOrChangesOfElevation() {
        var corner = new Step(new Cell(2, 0), 64);
        var ledge = new Step(new Cell(2, 1), 64);
        var upper = new Step(new Cell(2, 2), 65);
        var path = new ArrayDeque<>(List.of(new Step(new Cell(1, 0), 64), corner, ledge, upper,
                new Step(new Cell(2, 3), 65)));
        assertEquals(corner, Waypoints.next(path, new Step(HOME, 64)));
        assertEquals(ledge, Waypoints.next(path, corner));
        assertEquals(upper, Waypoints.next(path, ledge));
        assertEquals(1, path.size());
    }

    @Test void combinesStraightLevelDiagonalsOnlyUpToTheFirstTurn() {
        var path = finish(new Waypoints(HOME, FLAT, 3.5, 64, 3.5, 0.1, List.of()), HOME, c -> FLAT);
        assertEquals(3, path.size());
        path.addLast(new Step(new Cell(4, 3), 64));
        assertEquals(new Cell(3, 3), Waypoints.next(path, new Step(HOME, 64)).cell());
        assertEquals(1, path.size());
    }

    @Test void prefersAVisibleDescentOverCirclingAboveAReportedTree() {
        var plan = new Waypoints(HOME, FLAT, 2.5, 60, 0.5, 1.0, List.of(), true);
        var landing = new Cell(-2, 0);
        var path = finish(plan, HOME, c -> {
            if (c.equals(landing)) return new Surface(62, true, true);
            if (c.z() == 0 && c.x() >= -1 && c.x() <= 4) return FLAT;
            return Surface.UNKNOWN;
        });
        assertEquals(landing, path.getLast().cell());
    }

    @Test void looksForAnotherCrownEdgeInsteadOfDroppingIntoTheSamePocket() {
        var pocket = new Cell(1, 0);
        var flank = new Cell(0, 1);
        var plan = new Waypoints(HOME, FLAT, 17.5, 57, 0.5, 2.5, List.of(pocket), true);
        var path = finish(plan, HOME, c -> {
            if (c.equals(pocket)) return new Surface(61, true, true);
            if (c.equals(flank)) return FLAT;
            return Surface.UNKNOWN;
        });
        assertEquals(flank, path.getLast().cell());
    }

    @Test void canopyDescentCanLandOnObservedGroundOneBlockBelowAWoodReport() {
        var edge = new Cell(1, 0);
        for (boolean clear : List.of(true, false)) {
            var plan = new Waypoints(HOME, FLAT, 17.5, 62, 0.5, 2.5, List.of(), true);
            var path = finish(plan, HOME, c -> c.equals(edge) ? new Surface(61, true, clear) : Surface.UNKNOWN);
            assertEquals(clear, !path.isEmpty());
        }
        for (int height : List.of(60, 61)) {
            var plan = new Waypoints(HOME, FLAT, 17.5, 63, 0.5, 2.5, List.of(), true);
            var path = finish(plan, HOME, c -> c.equals(edge) ? new Surface(height, true, true) : Surface.UNKNOWN);
            assertTrue(path.isEmpty());
        }
    }

    private static Deque<Step> run(Waypoints plan, Function<Cell, Surface> sensor) {
        for (int tick = 0; tick < Math.ceilDiv(Waypoints.WIDE_LIMIT, Performance.BALANCED.expansions()) + 2; tick++)
            if (plan.advance(sensor, Performance.BALANCED.expansions())) return plan.path();
        return fail("Search exceeded its tick budget");
    }

    private static int distance(Cell from, Cell to) {
        return Math.abs(from.x() - to.x()) + Math.abs(from.z() - to.z());
    }

    private static Deque<Step> finish(Waypoints plan, Cell origin, Function<Cell, Surface> sensor) {
        Set<Cell> seen = new HashSet<>();
        for (int tick = 0; tick < Math.ceilDiv(Waypoints.LIMIT, Waypoints.PER_TICK); tick++) {
            int before = seen.size();
            boolean done = plan.advance(cell -> {
                assertTrue(seen.add(cell), "Observed the same cell twice during one search");
                assertTrue(distance(origin, cell) <= Waypoints.SPAN);
                return sensor.apply(cell);
            }, Waypoints.PER_TICK);
            assertTrue(seen.size() - before <= Waypoints.PER_TICK * 4);
            if (done) return plan.path();
        }
        return fail("Waypoint planning exceeded its tick budget");
    }

    @Test void aLegToAColumnClimbsTheHillInFrontOfIt() {
        Function<Cell, Surface> hill = cell -> new Surface(64 + Math.max(0, cell.x()), true);
        var search = new Waypoints(HOME, hill.apply(HOME), 24.5, 64, 0.5, 3, List.of()).overland();
        while (!search.advance(hill, 5)) { }
        assertTrue(search.path().getLast().cell().x() >= Waypoints.SPAN - 1, search.path().toString());
    }
}
