package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Facing;
import dev.olympus.server.SchematicRoute.Ladder;
import dev.olympus.server.SchematicRoute.Step;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkInPassingTest {
    private static Step step(int x, int y, int z) { return new Step(new Cell(x, y, z), y, null); }

    @Test void theWayAheadStaysFreeAndTheWallBesideItGoesUp() {
        var steps = List.of(step(0, 0, 0), step(1, 0, 0), step(2, 0, 0), step(3, 0, 0));
        assertTrue(WorkInPassing.crosses(steps, 1, new Cell(2, 0, 0)));
        assertTrue(WorkInPassing.crosses(steps, 1, new Cell(3, 1, 0)));
        assertFalse(WorkInPassing.crosses(steps, 1, new Cell(2, 2, 0)), "over the head there is room for a lintel");
        assertFalse(WorkInPassing.crosses(steps, 1, new Cell(2, 0, 1)));
        assertFalse(WorkInPassing.crosses(steps, 1, new Cell(2, -1, 0)), "the floor under the feet");
    }

    @Test void whatLiesBehindIsFree() {
        var steps = List.of(step(0, 0, 0), step(1, 0, 0), step(2, 0, 0), step(3, 0, 0));
        assertFalse(WorkInPassing.crosses(steps, 3, new Cell(1, 0, 0)));
        assertTrue(WorkInPassing.crosses(steps, 3, new Cell(2, 0, 0)), "a heel may still be there");
    }

    @Test void aStepUpOrDownNeedsRoomOverTheLowerPlace() {
        var steps = List.of(step(0, 0, 0), step(1, 1, 0), step(2, 0, 0));
        assertTrue(WorkInPassing.crosses(steps, 1, new Cell(0, 2, 0)));
        assertTrue(WorkInPassing.crosses(steps, 1, new Cell(2, 2, 0)));
        assertFalse(WorkInPassing.crosses(steps, 1, new Cell(0, 3, 0)));
        assertFalse(WorkInPassing.crosses(steps, 1, new Cell(1, 0, 0)), "that is what the feet go over");
    }

    @Test void aShaftStaysOpenFromFootToTop() {
        var shaft = new Ladder(new Cell(1, 0, 0), new Cell(1, 5, 0), new Facing(1, 0));
        var steps = List.of(step(0, 0, 0), new Step(new Cell(2, 6, 0), 6, shaft));
        assertTrue(WorkInPassing.crosses(steps, 1, new Cell(1, 4, 0)));
        assertFalse(WorkInPassing.crosses(steps, 1, new Cell(1, 4, 1)));
    }

    @Test void aStraightLineTakesTheCornersItCuts() {
        assertTrue(WorkInPassing.crosses(0.5, 0, 0.5, 3.5, 0, 3.5, new Cell(2, 1, 2)));
        assertTrue(WorkInPassing.crosses(0.5, 0, 0.5, 3.5, 0, 3.5, new Cell(1, 0, 2)), "half a body wide");
        assertFalse(WorkInPassing.crosses(0.5, 0, 0.5, 3.5, 0, 3.5, new Cell(0, 0, 3)));
        assertFalse(WorkInPassing.crosses(0.5, 0, 0.5, 3.5, 0, 3.5, new Cell(2, 2, 2)));
    }
}
