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
                    assertEquals(1, distance(here, step.cell()));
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
            assertFalse(plan.advance(cell -> {
                probes[0]++;
                return FLAT;
            }, budget));
            assertTrue(probes[0] <= Math.min(budget, Waypoints.PER_TICK) * 4);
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
}
