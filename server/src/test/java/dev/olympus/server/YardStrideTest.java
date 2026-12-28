package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import dev.olympus.server.SchematicRoute.Step;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class YardStrideTest {
    /** A floor from -2 to 12 with some cells that carry nobody. */
    private static Ground floor(Set<Cell> gone) {
        return new Ground() {
            @Override public double stand(Cell c) {
                return c.y() == 64 && c.x() >= -2 && c.z() >= -2 && c.x() <= 12 && c.z() <= 12 && !gone.contains(c) ? 64 : Double.NaN;
            }
            @Override public boolean clear(Cell c) { return !gone.contains(c); }
        };
    }

    private static Step step(int x, int z) { return new Step(new Cell(x, 64, z), 64, null); }

    @Test void aStraightWayIsOneStride() {
        var steps = IntStream.rangeClosed(0, 6).mapToObj(x -> step(x, 0)).toList();
        assertEquals(6, YardStride.reach(floor(Set.of()), steps, 1, 0.5, 64, 0.5));
        assertEquals(3, YardStride.reach(floor(Set.of(new Cell(4, 64, 0))), steps, 1, 0.5, 64, 0.5));
        // Its next step it takes in any case. The walk itself looks at that one.
        assertEquals(1, YardStride.reach(floor(Set.of(new Cell(1, 64, 0))), steps, 1, 0.5, 64, 0.5));
    }

    @Test void aCornerIsCutOnlyOverFooting() {
        var steps = List.of(step(0, 0), step(1, 0), step(2, 0), step(2, 1), step(2, 2));
        assertEquals(4, YardStride.reach(floor(Set.of()), steps, 1, 0.5, 64, 0.5));
        assertEquals(2, YardStride.reach(floor(new HashSet<>(List.of(new Cell(1, 64, 1), new Cell(0, 64, 1)))), steps, 1, 0.5, 64, 0.5));
    }

    @Test void aStepUpEndsTheStride() {
        var steps = List.of(step(0, 0), step(1, 0), step(2, 0), new Step(new Cell(3, 65, 0), 65, null), new Step(new Cell(4, 65, 0), 65, null));
        assertEquals(2, YardStride.reach(floor(Set.of()), steps, 1, 0.5, 64, 0.5));
        assertEquals(3, YardStride.reach(floor(Set.of()), steps, 3, 2.5, 64, 0.5));
    }

    @Test void aFastBodySlidesPastTheMiddle() {
        assertTrue(YardStride.rests(0.2, 0, 0, 0, YardStride.REST));
        assertTrue(YardStride.rests(0.25, 0, 0.1, 0, YardStride.REST));
        assertFalse(YardStride.rests(0.2, 0, 0.25, 0, YardStride.REST));
        assertFalse(YardStride.rests(0.5, 0, 0.1, 0, YardStride.REST));
        assertFalse(YardStride.rests(0.2, 0, 0, 0, YardStride.COLUMN));
    }

    @Test void aJumpFromAWalkEndsInItsCell() {
        assertTrue(YardStride.takeoff(0.19, 0, 0, 0));
        assertTrue(YardStride.takeoff(0.1, 0, 0.045, 0));
        assertFalse(YardStride.takeoff(0, 0, 0.1, 0));
        assertFalse(YardStride.takeoff(0.25, 0, 0.045, 0));
        // Whatever comes to rest under a pillar may jump at once when it stands still.
        assertTrue(YardStride.takeoff(YardStride.COLUMN, YardStride.COLUMN, 0, 0));
    }

    @Test void whoeverSlipsOffTheFootOfAColumnStepsBack() {
        assertTrue(YardStride.stepsBack(0, 1, true, 0));
        assertTrue(YardStride.stepsBack(-1, 0, true, YardStride.BACK - 1));
        assertFalse(YardStride.stepsBack(-1, 0, true, YardStride.BACK), "it does not come back");
        assertFalse(YardStride.stepsBack(1, 1, true, 0), "round a corner");
        assertFalse(YardStride.stepsBack(0, 1, false, 0), "a block of the column stands there already");
    }

    @Test void onlyAWallInBetweenNeedsAWayAround() {
        var wall = new HashSet<Cell>();
        for (int z = -2; z <= 5; z++) wall.add(new Cell(3, 64, z));
        assertTrue(YardStride.open(floor(Set.of()), new Cell(6, 64, 0), 0.5, 64, 0.5));
        assertFalse(YardStride.open(floor(wall), new Cell(6, 64, 0), 0.5, 64, 0.5));
        // The next cell the navigator finds at once.
        assertTrue(YardStride.open(floor(wall), new Cell(3, 64, 0), 2.5, 64, 0.5));
    }
}
