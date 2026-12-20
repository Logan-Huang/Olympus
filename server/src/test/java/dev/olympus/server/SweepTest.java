package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class SweepTest {
    private static final double HALF = 0.3;

    @Test void anAxisAlignedWalkTouchesExactlyItsBoundingBoxCells() {
        for (double[] move : List.of(new double[] {1, 0}, new double[] {-0.85, 0}, new double[] {0, 2.25},
                new double[] {0, -1}, new double[] {0, 0})) {
            double x = 10.5, z = -3.5;
            assertEquals(box(x, z, move[0], move[1]), Set.copyOf(Sweep.cells(x, z, move[0], move[1], HALF)));
        }
    }

    @Test void aDiagonalWalkLeavesTheFarCornersOfItsBoundingBox() {
        double x = 0.5, z = 0.5;
        var cells = Set.copyOf(Sweep.cells(x, z, 3, 3, HALF));
        assertTrue(box(x, z, 3, 3).containsAll(cells));
        assertTrue(cells.contains(new Cell(0, 0)));
        assertTrue(cells.contains(new Cell(3, 3)));
        assertTrue(cells.contains(new Cell(1, 2)), "The body is wide enough to clip a neighbour of the line");
        assertFalse(cells.contains(new Cell(3, 0)), "The far corner beside a diagonal run is never touched");
        assertFalse(cells.contains(new Cell(0, 3)), "The far corner beside a diagonal run is never touched");
        assertTrue(cells.size() < box(x, z, 3, 3).size());
    }

    @Test void touchingACellBoundaryCountsAsTouchingThatCell() {
        // The body's east face reaches x = 1.0 exactly, as a bounding box test would report.
        var cells = Set.copyOf(Sweep.cells(0.2, 0.5, 0.5, 0, HALF));
        assertTrue(cells.contains(new Cell(1, 0)));
        assertFalse(Set.copyOf(Sweep.cells(0.2, 0.5, 0.49, 0, HALF)).contains(new Cell(1, 0)));
    }

    @Test void aStandingBodyCoversOnlyTheCellsUnderItsFootprint() {
        assertEquals(Set.of(new Cell(4, 4)), Set.copyOf(Sweep.cells(4.5, 4.5, 0, 0, HALF)));
        assertEquals(Set.of(new Cell(4, 4), new Cell(5, 4)), Set.copyOf(Sweep.cells(4.9, 4.5, 0, 0, HALF)));
    }

    @Test void rejectsNonFiniteOrNegativeInput() {
        assertThrows(IllegalArgumentException.class, () -> Sweep.cells(Double.NaN, 0, 1, 0, HALF));
        assertThrows(IllegalArgumentException.class, () -> Sweep.cells(0, 0, Double.POSITIVE_INFINITY, 0, HALF));
        assertThrows(IllegalArgumentException.class, () -> Sweep.cells(0, 0, 1, 0, -0.1));
        assertThrows(IllegalArgumentException.class, () -> Sweep.rests(0, 0, Double.NaN, 0, 0, 0, 0.1));
        assertThrows(IllegalArgumentException.class, () -> Sweep.rests(0, 0, 0, 0, 0, 0, 0.5));
    }

    @Test void aGlideRestsInACellOnlyWhenItEndsClearOfTheEdges() {
        assertTrue(Sweep.rests(2.5, 2.5, 0.3, -0.3, 2, 2, 0.1));
        assertFalse(Sweep.rests(2.5, 2.5, 0.45, 0, 2, 2, 0.1), "Ends too close to the east edge");
        assertFalse(Sweep.rests(2.5, 2.5, 0.7, 0, 2, 2, 0.1), "Glides into the next cell");
        assertFalse(Sweep.rests(-0.5, -0.5, 0, 0, 0, 0, 0.1), "Negative coordinates floor into the cell below");
        assertTrue(Sweep.rests(-0.5, -0.5, 0, 0, -1, -1, 0.1));
    }

    private static Set<Cell> box(double x, double z, double dx, double dz) {
        var cells = new HashSet<Cell>();
        int minX = (int) Math.floor(Math.min(x, x + dx) - HALF), maxX = (int) Math.floor(Math.max(x, x + dx) + HALF);
        int minZ = (int) Math.floor(Math.min(z, z + dz) - HALF), maxZ = (int) Math.floor(Math.max(z, z + dz) + HALF);
        for (int cx = minX; cx <= maxX; cx++) for (int cz = minZ; cz <= maxZ; cz++) cells.add(new Cell(cx, cz));
        return cells;
    }
}
