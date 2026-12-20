package dev.olympus.server;

import dev.olympus.server.CraterPlan.Cell;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class CraterPlanTest {
    /** A bowl two deep over bedrock-like footing at y = 0. */
    private static List<Cell> bowl() {
        var cells = new ArrayList<Cell>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) cells.add(new Cell(x, 2, z));
        cells.add(new Cell(0, 1, 0));
        return cells;
    }

    @Test void fillsTheBottomLayerFirst() {
        var cells = bowl();
        var layer = CraterPlan.classify(cells, Set.of(), c -> c.y() == 1 || !(c.x() == 0 && c.z() == 0));
        // The cell over the deeper loss waits for it. The deepest cell is filled first.
        assertEquals(9, layer.ready().size());
        assertFalse(layer.ready().contains(new Cell(0, 2, 0)));
        assertTrue(layer.overOpening().isEmpty());
        var ready = new ArrayList<>(layer.ready());
        ready.sort(CraterPlan.order(3.5, 3.6, 0.5));
        assertEquals(new Cell(0, 1, 0), ready.getFirst());
        // Once the bottom is solid, the whole upper layer is ready.
        var upper = cells.stream().filter(c -> c.y() == 2).toList();
        var next = CraterPlan.classify(upper, Set.of(), c -> true);
        assertEquals(9, next.ready().size());
    }

    @Test void neverClosesAnOpeningTheBlastDidNotMake() {
        // A deliberate shaft under one crater cell, with nothing recorded below.
        var cells = List.of(new Cell(0, 2, 0), new Cell(1, 2, 0));
        var layer = CraterPlan.classify(cells, Set.of(), c -> !(c.x() == 0 && c.z() == 0));
        assertEquals(List.of(new Cell(1, 2, 0)), layer.ready());
        assertEquals(List.of(new Cell(0, 2, 0)), layer.overOpening());
    }

    @Test void anUnreachablePocketMayBeBridged() {
        var cells = List.of(new Cell(0, 2, 0));
        var layer = CraterPlan.classify(cells, Set.of(new Cell(0, 1, 0)), c -> false);
        assertEquals(cells, layer.ready());
    }

    @Test void ordersLowestThenNearest() {
        var cells = new ArrayList<>(List.of(new Cell(5, 3, 0), new Cell(0, 3, 0), new Cell(9, 1, 0), new Cell(1, 2, 0)));
        cells.sort(CraterPlan.order(5.5, 4.6, 0.5));
        assertEquals(List.of(new Cell(9, 1, 0), new Cell(1, 2, 0), new Cell(5, 3, 0), new Cell(0, 3, 0)), cells);
    }

    @Test void theTopOfEachColumnIsTheVisibleGround() {
        var recorded = Set.copyOf(bowl());
        assertTrue(CraterPlan.top(new Cell(0, 2, 0), recorded));
        assertFalse(CraterPlan.top(new Cell(0, 1, 0), recorded));
        assertEquals(3, CraterPlan.surface(recorded));
    }

    @Test void standsOnTheRimOrInsideAtTheWorkingLayer() {
        var pending = Set.copyOf(bowl());
        var target = new Cell(0, 1, 0);
        int surface = 3;
        assertTrue(CraterPlan.stance(new Cell(3, 3, 0), target, pending, surface));
        assertTrue(CraterPlan.stance(new Cell(1, 2, 0), target, pending, surface));
        // Never in a deliberate hole beside the crater, or on or above the target.
        assertFalse(CraterPlan.stance(new Cell(3, 1, 0), target, pending, surface));
        assertFalse(CraterPlan.stance(new Cell(0, 2, 0), target, pending, surface));
        assertFalse(CraterPlan.stance(target, target, pending, surface));
        assertFalse(CraterPlan.stance(new Cell(1, 2, 0), new Cell(1, 3, 0), Set.of(new Cell(1, 2, 0)), 4));
    }

    @Test void reachIsMeasuredToTheNearestFace() {
        assertEquals(0, CraterPlan.reach(0.5, 1.5, 0.5, new Cell(0, 1, 0)), 1e-9);
        assertEquals(1.5, CraterPlan.reach(0.5, 1.5, -1.5, new Cell(0, 1, 0)), 1e-9);
        assertEquals(Math.sqrt(2), CraterPlan.reach(-1, 3, 0.5, new Cell(0, 1, 0)), 1e-9);
    }

    @Test void homeZoneIsTheFootprintPlusMarginWithinAnElevationBand() {
        var home = new CraterPlan.Area(10, 64, 10, 5, 7);
        assertTrue(CraterPlan.near(10 - 32, 64, 10, home, 32, 16));
        assertFalse(CraterPlan.near(10 - 33, 64, 10, home, 32, 16));
        assertTrue(CraterPlan.near(15 + 31, 50, 17 + 31, home, 32, 16));
        assertFalse(CraterPlan.near(15 + 32, 64, 12, home, 32, 16));
        assertFalse(CraterPlan.near(12, 64 - 17, 12, home, 32, 16));
        assertTrue(CraterPlan.within(0, 0, 0, 32, 16, -32, 32, 16));
        assertFalse(CraterPlan.within(0, 0, 0, 33, 0, 0, 32, 16));
    }

    @Test void aSavedMemoryIsBoundedAndValidated() {
        var good = new CraterPlan.SavedCell(1, -1, 0, "grass_block");
        var cells = List.of(good, good, new CraterPlan.SavedCell(13, 0, 0, "dirt"),
                new CraterPlan.SavedCell(0, 0, 1, "oak_planks"), new CraterPlan.SavedCell(0, -2, 0, "dirt"));
        var saved = new CraterPlan.Saved(1, List.of(
                new CraterPlan.SavedCrater(0, 64, 0, 100, cells),
                new CraterPlan.SavedCrater(5, 64, 5, -10, List.of(good)),
                new CraterPlan.SavedCrater(9, 64, 9, 2000, List.of(good)),
                new CraterPlan.SavedCrater(40_000_000, 64, 9, 100, List.of(good))));
        var kept = CraterPlan.accept(saved, 1000, 1000, 32, 256);
        assertEquals(1, kept.size());
        assertEquals(List.of(good, new CraterPlan.SavedCell(0, -2, 0, "dirt")), kept.getFirst().cells());
        assertEquals(1, CraterPlan.accept(new CraterPlan.Saved(1, List.of(
                new CraterPlan.SavedCrater(0, 64, 0, 100, cells))), 1000, 1000, 32, 1).getFirst().cells().size());
        assertThrows(IllegalArgumentException.class, () -> CraterPlan.accept(new CraterPlan.Saved(2, List.of()), 0, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> CraterPlan.accept(null, 0, 1, 1, 1));
    }
}
