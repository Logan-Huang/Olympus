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

    @Test void theLastPieceIsForTheCellThatTheWallWaitsFor() {
        assertTrue(WorkInPassing.keeps(1, 1, 4, 0));
        assertTrue(WorkInPassing.keeps(3, 3, 2, 1), "three boards for a stand with three cells");
        assertFalse(WorkInPassing.keeps(4, 3, 2, 1), "one to spare");
        assertFalse(WorkInPassing.keeps(1, 1, 2, 2), "one cell is as good as the other, and the way ends here");
        assertFalse(WorkInPassing.keeps(1, 0, 4, 0), "a different kind than the one it is on its way for");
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

    @Test void thePillarSomebodyIsAboutToStepOnStays() {
        var down = List.of(step(0, 6, 0), step(1, 6, 0), step(2, 5, 0), step(3, 4, 0), step(4, 4, 0), step(5, 4, 0), step(6, 4, 0), step(7, 4, 0));
        assertTrue(WorkInPassing.treads(down, 1, new Cell(2, 4, 0)));
        assertFalse(WorkInPassing.treads(down, 3, new Cell(2, 4, 0)), "behind");
        assertFalse(WorkInPassing.treads(down, 1, new Cell(2, 3, 0)), "the block below carries nobody");
        assertFalse(WorkInPassing.treads(down, 1, new Cell(7, 3, 0)), "far ahead there is time for another way");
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
