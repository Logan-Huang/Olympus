package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

class SiteStepsTest {
    /** Soil below zero on the yard side, a house from z 0 on whose floor is a block thick, walls with one doorway. */
    private static class House implements SchematicRoute.Ground {
        final Set<Cell> holes = new HashSet<>();
        int yard = 0;

        protected boolean gap(Cell c) { return false; }

        private boolean solid(Cell c) {
            if (c.z() < 0) return c.y() < yard && !holes.contains(c);
            if (c.y() <= 0) return true;
            if (gap(c)) return false;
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
    void aDoorMayBeHungEarlyOnlyWhileThereIsAnotherWayIn() {
        Cell door = new Cell(0, 1, 0), front = new Cell(0, 0, -1), back = new Cell(0, 1, 1);
        assertFalse(SiteSteps.around(new House(), door, front, back, c -> true, 600));
        // A second doorway beside a pier. It counts only while it is in the strip that is looked at.
        var two = new House() {
            @Override protected boolean gap(Cell c) { return c.x() == 2 && c.z() == 0 && c.y() <= 2; }
        };
        assertTrue(SiteSteps.around(two, door, front, back, c -> true, 600));
        assertFalse(SiteSteps.around(two, door, front, back, c -> c.x() < 2, 600));
        assertFalse(SiteSteps.around(two, door, front, back, c -> true, 3));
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

    @Test
    void theCrewSeesBeforeTheWallsAreUpThatADitchWillKeepItOut() {
        // Only the floor is laid so far. Without walls anybody walks in from the side, past the end of the ditch.
        var yard = new SchematicRoute.Ground() {
            final Set<Cell> holes = new HashSet<>();
            private boolean solid(Cell c) { return c.y() < 0 && !holes.contains(c) || c.y() == 0 && Math.abs(c.x()) <= 3 && c.z() >= 0 && c.z() <= 4; }
            @Override public boolean clear(Cell c) { return !solid(c); }
            @Override public double stand(Cell c) {
                return clear(c) && clear(c.offset(0, 1, 0)) && solid(c.offset(0, -1, 0)) && Math.abs(c.x()) < 8 && Math.abs(c.z()) < 8 ? c.y() : Double.NaN;
            }
        };
        for (int x = -2; x <= 2; x++) for (int y = 1; y <= 2; y++) yard.holes.add(new Cell(x, -y, -1));
        Function<Cell, Boolean> plan = c -> {
            if (Math.abs(c.x()) > 3 || c.z() < 0 || c.z() > 4 || c.y() < 0 || c.y() > 3) return null;
            boolean wall = c.z() == 0 || c.z() == 4 || Math.abs(c.x()) == 3;
            return c.y() == 0 || c.y() == 3 || wall && !(c.x() == 0 && c.z() == 0);
        };
        var room = new Cell(0, 1, 2);
        var start = new Cell(0, 0, -6);
        assertTrue(SiteSteps.area(yard, start, 0, true, 600).contains(room));
        var house = SiteSteps.built(yard, plan);
        var outside = SiteSteps.area(house, start, 0, true, 600);
        assertFalse(outside.contains(room));
        var inside = SiteSteps.area(house, room, Double.NaN, true, 600);
        assertEquals(List.of(new Cell(0, -1, -1)), SiteSteps.find(house, inside, outside, c -> house.clear(c) && c.z() < 0));
        // With the step in the ditch, or without a ditch, there is nothing to do.
        yard.holes.remove(new Cell(0, -1, -1));
        assertTrue(SiteSteps.area(house, start, 0, true, 600).contains(room));
    }
}
