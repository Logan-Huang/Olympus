package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StepLineTest {
    /** One cell to the east, from a little beside the middle, and one up. */
    private final StepLine step = new StepLine(0.4, 0.7, 1.1, -0.2, 64, 65);

    @Test void holdsAllTheWayAndALittleBeyond() {
        for (double t = 0; t <= 1; t += 0.05) assertTrue(step.holds(0.4 + 1.1 * t, 0.7 - 0.2 * t, 64, true));
        assertTrue(step.holds(1.75, 0.5, 65, true));
        assertTrue(step.holds(0.2, 0.8, 64, true));
    }

    @Test void endsForWhoeverIsPushedIntoTheNextCell() {
        assertFalse(step.holds(0.4, 1.3, 64, true));
        assertFalse(step.holds(0.4, 1.3, 64, false));
        assertFalse(step.holds(1.5, -0.2, 64, true));
        assertFalse(step.holds(2.15, 0.5, 65, true));
    }

    /** Less than 0.6 beside the way, but over other ground. */
    @Test void endsOverAnotherCellThoughItIsNear() {
        assertFalse(step.holds(1.2, 1.12, 64, true));
        assertTrue(step.holds(1.2, 0.98, 64, true));
    }

    @Test void endsForWhoeverFallsOrIsLifted() {
        assertFalse(step.holds(1.4, 0.5, 63, true));
        assertFalse(step.holds(1.4, 0.5, 66, true));
        assertTrue(step.holds(1.4, 0.5, 66, false));
    }

    @Test void aStepOnTheSpotHoldsNearIt() {
        var none = new StepLine(0.5, 0.5, 0, 0, 64, 64);
        assertTrue(none.holds(0.9, 0.5, 64, true));
        assertFalse(none.holds(1.2, 0.5, 64, true));
    }
}
