package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

class SiteStepsTest {
    /** Soil below zero on the yard side, a house from z 0 on whose floor is a block thick, walls with one doorway. */
    private static final class House implements SchematicRoute.Ground {
        final Set<Cell> holes = new HashSet<>();
        int yard = 0;

        private boolean solid(Cell c) {
            if (c.z() < 0) return c.y() < yard && !holes.contains(c);
            if (c.y() <= 0) return true;
            boolean wall = c.z() == 0 || c.z() == 4 || Math.abs(c.x()) >= 3;
            return wall && c.y() <= 3 && !(c.x() == 0 && c.z() == 0 && c.y() <= 2);
        }
        @Override public boolean clear(Cell c) { return !solid(c); }
        @Override public double stand(Cell c) {
            return clear(c) && clear(c.offset(0, 1, 0)) && solid(c.offset(0, -1, 0)) && Math.abs(c.x()) < 8 && c.z() > -8 ? c.y() : Double.NaN;
        }
        List<Cell> steps() {
            var outside = SiteSteps.area(this, new Cell(0, yard, -6), yard, false, 600);
            var inside = SiteSteps.area(this, new Cell(0, 1, 2), Double.NaN, true, 200);
            assertFalse(outside.contains(new Cell(0, 1, 2)));
            return SiteSteps.find(this, inside, outside, c -> clear(c) && c.z() < 0);
        }
    }

    @Test
    void anOpenDoorNeedsNoStep() {
        var house = new House();
        assertTrue(SiteSteps.area(house, new Cell(0, 0, -6), 0, false, 600).contains(new Cell(0, 1, 2)));
    }

    @Test
    void aDitchInFrontOfTheDoorIsBridgedLevelWithTheGround() {
        var house = new House();
        for (int x = -8; x <= 8; x++) for (int y = 1; y <= 2; y++) house.holes.add(new Cell(x, -y, -1));
        assertEquals(List.of(new Cell(0, -1, -1)), house.steps());
        // Two cells wide: the first block against the house, so that there is a face to click.
        for (int x = -8; x <= 8; x++) for (int y = 1; y <= 2; y++) house.holes.add(new Cell(x, -y, -2));
        var steps = house.steps();
        assertEquals(2, steps.size());
        assertEquals(-1, steps.getFirst().z());
    }

    @Test
    void aDoorAboveAHollowGetsAStair() {
        var house = new House();
        house.yard = -2;
        var steps = house.steps();
        assertEquals(new Cell(0, -1, -1), steps.getFirst());
        assertEquals(List.of(-1, -2), steps.stream().map(Cell::y).toList());
        assertEquals(1, Math.abs(steps.getLast().x()) + Math.abs(steps.getLast().z() + 1), "The next step lies beside it");
        house.yard = -5;
        assertTrue(house.steps().isEmpty(), "Too high for a few blocks");
    }
}
