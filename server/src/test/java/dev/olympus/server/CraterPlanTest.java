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

    @Test void nobodyMinesBesideOrUnderAHouseOrInACrater() {
        var house = List.of(new CraterPlan.Area(10, 64, 8, 11, 9));
        // The three stairs of the scene, five blocks beside the house, from their first tread to the last open one.
        for (var tread : List.of(new Cell(25, 63, 17), new Cell(25, 59, 22), new Cell(25, 59, 4), new Cell(11, 63, 22), new Cell(5, 59, 22)))
            assertTrue(CraterPlan.homeGround(tread, house, c -> false), tread.toString());
        assertTrue(CraterPlan.homeGround(new Cell(15, 50, 12), house, c -> false));
        // The slope behind the yard and a tunnel far below the cellar are free.
        assertFalse(CraterPlan.homeGround(new Cell(29, 63, 12), house, c -> false));
        assertFalse(CraterPlan.homeGround(new Cell(15, 47, 12), house, c -> false));
        // An open crater counts wherever it is, with two blocks round it, until it is filled.
        var crater = Set.of(new Cell(60, 63, 60), new Cell(60, 62, 60));
        assertTrue(CraterPlan.homeGround(new Cell(60, 62, 60), house, crater::contains));
        assertTrue(CraterPlan.homeGround(new Cell(62, 60, 58), house, crater::contains));
        assertFalse(CraterPlan.homeGround(new Cell(63, 62, 60), house, crater::contains));
        assertFalse(CraterPlan.homeGround(new Cell(60, 62, 60), house, c -> false));
        assertFalse(CraterPlan.homeGround(new Cell(0, 63, 60), List.of(), c -> false));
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
        var cells = List.of(good, good, new CraterPlan.SavedCell(25, 0, 0, "dirt"),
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

    @Test void olderSavesHoldExplosionsAndNoMarks() {
        var gson = new com.google.gson.GsonBuilder().setStrictness(com.google.gson.Strictness.STRICT).create();
        var old = gson.fromJson("{\"version\":1,\"craters\":[{\"x\":1,\"y\":64,\"z\":2,\"time\":5,\"cells\":[{\"dx\":0,\"dy\":-1,\"dz\":0,\"block\":\"dirt\"}]}]}",
                CraterPlan.Saved.class);
        var kept = CraterPlan.accept(old, 10, Long.MAX_VALUE, 32, 256);
        assertEquals(1, kept.size());
        assertEquals(CraterPlan.Kind.BLAST, CraterPlan.Kind.of(kept.getFirst().kind()));
        assertEquals(List.of(), CraterPlan.marks(old, 10, 8));
        var hole = new CraterPlan.SavedCrater(0, 64, 0, 3, List.of(new CraterPlan.SavedCell(0, -1, 0, "dirt")), "DUG");
        var marks = List.of(new CraterPlan.SavedMark(1, 2, 3, 4, true), new CraterPlan.SavedMark(1, 2, 3, 99, true),
                new CraterPlan.SavedMark(5, 2, 3, 4, false), new CraterPlan.SavedMark(40_000_000, 2, 3, 4, false));
        var read = gson.fromJson(gson.toJson(new CraterPlan.Saved(1, List.of(hole), marks)), CraterPlan.Saved.class);
        assertEquals(CraterPlan.Kind.DUG, CraterPlan.Kind.of(CraterPlan.accept(read, 10, Long.MAX_VALUE, 32, 256).getFirst().kind()));
        assertEquals(2, CraterPlan.marks(read, 10, 8).size());
        assertEquals(List.of(new CraterPlan.SavedMark(5, 2, 3, 4, false)), CraterPlan.marks(read, 10, 1));
    }
}
