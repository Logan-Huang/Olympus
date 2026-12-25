package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

final class NavigationRouteTest {
    private static final Cell START = new Cell(0, 0);
    private static final Surface FLOOR = new Surface(64, true);

    @Test void aDirectStepUsesOneObservationEvenUnderTheLowestBudget() {
        for (var cell : List.of(new Cell(1, 0), new Cell(0, -1), new Cell(-1, 0), new Cell(0, 1))) {
            for (var landing : List.of(new Surface(65, true), new Surface(63, true), new Surface(62, true, true))) {
                var route = new NavigationRoute(START, FLOOR, cell.x() + 0.5, landing.y(), cell.z() + 0.5, 0.28);
                var sampled = new HashSet<Cell>();
                assertTrue(route.advance(c -> {
                    assertTrue(sampled.add(c));
                    return landing;
                }, 1));
                assertEquals(Set.of(cell), sampled);
                assertEquals(List.of(new NavigationRoute.Step(cell, landing.y())), List.copyOf(route.path()));
            }
        }
    }

    @Test void aMissedJumpCanBeApproachedFromAnotherTakeoff() {
        var target = new Cell(1, 0);
        var ledge = new Surface(65, true);
        var turn = new Cell(0, 1);
        var alternate = new Cell(1, 1);
        var route = new NavigationRoute(START, FLOOR, 1.5, 65, 0.5, 0.28, target);
        var sampled = new HashSet<Cell>();
        finish(route, cell -> {
            assertTrue(sampled.add(cell), "Reuse the initial observation during the detour");
            if (cell.equals(target)) return ledge;
            return cell.equals(turn) || cell.equals(alternate) ? FLOOR : Surface.UNKNOWN;
        });
        assertEquals(List.of(turn, alternate, target), route.path().stream().map(NavigationRoute.Step::cell).toList());

        var trapped = new NavigationRoute(START, FLOOR, 1.5, 65, 0.5, 0.28, target);
        finish(trapped, cell -> cell.equals(target) ? ledge : Surface.DANGER);
        assertTrue(trapped.path().isEmpty());
    }

    @Test void aBlockedDirectStepStillHonorsTheSingleExpansionSensingBudget() {
        var route = new NavigationRoute(START, FLOOR, 0.5, 64, -0.5, 0.28);
        var sampled = new HashSet<Cell>();
        assertFalse(route.advance(cell -> {
            assertTrue(sampled.add(cell));
            return cell.equals(new Cell(0, -1)) ? Surface.DANGER : FLOOR;
        }, 1));
        assertEquals(4, sampled.size());
        finish(route, cell -> {
            assertTrue(sampled.add(cell));
            return FLOOR;
        });
        assertTrue(route.path().isEmpty());
    }

    @Test void aFinishedPathNeedsNoExtraTickToRemoveTheGoalFromTheQueue() {
        var route = new NavigationRoute(START, FLOOR, 2.5, 64, 0.5, 0.28);
        Function<Cell, Surface> corridor = cell -> cell.z() == 0 && cell.x() > 0 ? FLOOR : Surface.UNKNOWN;
        assertFalse(route.advance(corridor, 1));
        assertTrue(route.advance(corridor, 1));
        assertEquals(List.of(new Cell(1, 0), new Cell(2, 0)),
                route.path().stream().map(NavigationRoute.Step::cell).toList());
    }

    @Test void takesTwoLevelDiagonalsInsteadOfFourAxisSteps() {
        for (int x : List.of(-1, 1)) for (int z : List.of(-1, 1)) {
            var route = new NavigationRoute(START, FLOOR, 0.5 + 2 * x, 64, 0.5 + 2 * z, 0.1);
            finish(route, cell -> FLOOR);
            assertEquals(List.of(new Cell(x, z), new Cell(2 * x, 2 * z)),
                    route.path().stream().map(NavigationRoute.Step::cell).toList());
        }
    }

    @Test void keepsBothCornersAndTheLandingLevelAndClear() {
        var target = new Cell(1, 1);
        for (var edge : List.of(new Cell(1, 0), new Cell(0, 1))) {
            for (var blocked : List.of(Surface.DANGER, Surface.UNKNOWN, new Surface(63, true), new Surface(65, true))) {
                var route = new NavigationRoute(START, FLOOR, 1.5, 64, 1.5, 0.1);
                finish(route, cell -> cell.equals(edge) ? blocked : FLOOR);
                assertEquals(2, route.path().size());
                assertEquals(target, route.path().getLast().cell());
            }
        }
        var jump = new NavigationRoute(START, FLOOR, 1.5, 65, 1.5, 0.1);
        finish(jump, cell -> cell.equals(target) ? new Surface(65, true) : FLOOR);
        assertEquals(2, jump.path().size());
    }

    @Test void resumesAnEightWayScanUnderASingleExpansionBudget() {
        var route = new NavigationRoute(START, FLOOR, 1.5, 64, 1.5, 0.1);
        var sampled = new HashSet<Cell>();
        for (int tick = 0; tick < 6; tick++) {
            int count = sampled.size();
            boolean ready = route.advance(cell -> {
                assertTrue(sampled.add(cell));
                return FLOOR;
            }, 1);
            assertTrue(sampled.size() - count <= 4);
            if (ready) break;
        }
        assertEquals(1, route.path().size());
    }

    @Test void budgetedSearchMakesAnOrthogonalDetourAroundBlockedCells() {
        var route = new NavigationRoute(START, FLOOR, 2.5, 64, 0.5, 0.1);
        Cell blocked = new Cell(1, 0);
        Function<Cell, Surface> sensor = cell -> blocked.equals(cell) ? Surface.UNKNOWN : FLOOR;
        assertFalse(route.advance(sensor));
        finish(route, sensor);
        assertEquals(4, route.path().size());
        var previous = START;
        for (var step : route.path()) {
            assertNotEquals(blocked, step.cell());
            assertEquals(1, Math.abs(step.cell().x() - previous.x()) + Math.abs(step.cell().z() - previous.z()));
            previous = step.cell();
        }
        assertEquals(new Cell(2, 0), previous);
    }

    @Test void anOccupiedTargetCanBeApproachedFromAnAdjacentCell() {
        var route = new NavigationRoute(START, FLOOR, 3.5, 64.5, 0.5, 1.4);
        finish(route, cell -> cell.x() == 3 ? Surface.UNKNOWN : FLOOR);
        assertEquals(new Cell(2, 0), route.path().getLast().cell());
    }

    @Test void onlyAReachableJumpOrDescentMayCrossTheLedge() {
        for (double change : List.of(-2.0, -1.0, 0.5, 1.0, 2.0)) {
            for (boolean clear : List.of(false, true)) {
                var route = new NavigationRoute(START, new Surface(64, clear), 1.5, 64 + change, 0.5, 0.1);
                finish(route, cell -> cell.equals(new Cell(1, 0)) ? new Surface(64 + change, true) : Surface.DANGER);
                assertEquals(Math.abs(change) <= 1 && (change <= 0.6 || clear), !route.path().isEmpty());
            }
        }
    }

    @Test void aBlockedFrontierCannotTriggerUnboundedScanning() {
        var route = new NavigationRoute(START, FLOOR, 8.5, 64, 0.5, 0.25);
        Set<Cell> observed = new HashSet<>();
        finish(route, cell -> {
            assertTrue(observed.add(cell), "Each cell should only be sensed once per search");
            return cell.x() > 0 ? Surface.DANGER : FLOOR;
        });
        assertTrue(route.path().isEmpty());
        assertTrue(observed.size() <= NavigationRoute.LIMIT * 4);
    }

    private static void finish(NavigationRoute route, Function<Cell, Surface> sensor) {
        for (int tick = 0; tick < NavigationRoute.LIMIT; tick++) {
            int[] calls = {0};
            boolean done = route.advance(cell -> {
                calls[0]++;
                return sensor.apply(cell);
            });
            assertTrue(calls[0] <= NavigationRoute.EXPANSIONS_PER_TICK * 4);
            if (done) return;
        }
        fail("Search did not terminate");
    }

    /** A goal at the height of the feet lies inside a hill that rises one block with every step. */
    @Test void aColumnOnAHillIsNotShunnedForItsHeight() {
        java.util.function.Function<Cell, Surface> hill = cell -> new Surface(64 + Math.max(0, cell.x()), true);
        var home = new Cell(0, 0);
        var column = new NavigationRoute(home, hill.apply(home), 20.5, 64, 0.5, 3, null, true);
        int quick = 1, slow = 1;
        while (!column.advance(hill)) quick++;
        assertTrue(column.path().getLast().cell().x() >= 2, "straight up");
        // Every step nearer is a block farther from the height of the goal, so this one looks everywhere else first.
        var point = new NavigationRoute(home, hill.apply(home), 20.5, 64, 0.5, 3, null, false);
        while (!point.advance(hill)) slow++;
        assertTrue(quick * 4 < slow, quick + " and " + slow);
    }
}
