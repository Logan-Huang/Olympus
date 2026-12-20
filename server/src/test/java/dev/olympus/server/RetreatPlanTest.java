package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class RetreatPlanTest {
    private final RetreatPlan plan = new RetreatPlan();
    private final Cell origin = new Cell(0, 0);

    @Test void aStairWorksWhereMovingDirectlyBackIsImpossible() {
        var step = new Cell(1, 0);
        var terrain = Map.of(origin, new Surface(46, true), step, new Surface(47, true),
                new Cell(0, -1), Surface.DANGER, new Cell(-1, 0), new Surface(44, true, true),
                new Cell(0, 1), new Surface(46, true));
        var choice = plan.detour(1, origin, 0.5, 0.5, 0.5, 4.5, c -> terrain.getOrDefault(c, Surface.UNKNOWN));
        assertEquals(new NavigationRoute.Step(step, 47), choice);
        // Don't try an immediately failed turn or take a drop or a step closer.
        assertNull(plan.detour(2, origin, 0.5, 0.5, 0.5, 4.5, c -> terrain.getOrDefault(c, Surface.UNKNOWN)));
        assertEquals(choice, plan.detour(61, origin, 0.5, 0.5, 0.5, 4.5, c -> terrain.getOrDefault(c, Surface.UNKNOWN)));
    }

    @Test void noJumpThroughLowCeilings() {
        assertNull(plan.detour(1, origin, 0.5, 0.5, 0.5, 4.5,
                c -> c.equals(origin) ? new Surface(46, false) : new Surface(47, true)));
    }

    @Test void aQuietOpponentOnlyReleasesWorkAfterSustainedObservationAndRepeatedFailure() {
        for (int t = 1; t <= 121; t += 4) {
            assertFalse(plan.observe(t, 2, 8, 46, 10, 16, true));
            if (t == 1 || t == 5) plan.blocked();
        }
        plan.blocked();
        assertTrue(plan.observe(125, 2, 8, 46, 10, 16, true));
        assertFalse(plan.observe(129, 2, 8, 46, 10, 9, true));
        assertFalse(plan.watching());
    }

    @Test void renewedMovementLostSightANewOpponentOrADangerousFoeRestartsTheWatch() {
        for (int change = 0; change < 4; change++) {
            var watch = new RetreatPlan();
            for (int t = 1; t <= 120; t++) {
                assertFalse(watch.observe(t, 1, 8, 46, 10, 16, true));
                if (t % 30 == 0) watch.blocked();
            }
            assertTrue(watch.observe(121, 1, 8, 46, 10, 16, true));
            assertFalse(watch.observe(change == 1 ? 130 : 122, change == 2 ? 2 : 1,
                    change == 0 ? 8.4 : 8, 46, 10, 16, change != 3));
        }
    }
}
