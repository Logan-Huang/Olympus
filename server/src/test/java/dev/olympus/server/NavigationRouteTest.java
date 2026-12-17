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
}
