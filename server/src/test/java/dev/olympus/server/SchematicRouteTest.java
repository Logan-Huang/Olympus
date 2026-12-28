package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

class SchematicRouteTest {
    /** A toy yard: full blocks and bottom slabs by position. Everything else is air above a floor at y = -1. */
    private static final class Yard implements SchematicRoute.Ground {
        final Map<Cell, Double> solid = new HashMap<>();
        final Map<Cell, SchematicRoute.Facing> rungs = new HashMap<>();
        Cell unfinished;
        Cell unknown;

        void block(int x, int y, int z) { solid.put(new Cell(x, y, z), 1.0); }
        void slab(int x, int y, int z) { solid.put(new Cell(x, y, z), 0.5); }

        private double top(Cell p) { return solid.getOrDefault(p, p.y() < 0 ? 1.0 : 0.0); }

        @Override public boolean clear(Cell cell) { return !cell.equals(unknown) && top(cell) == 0 && !rungs.containsKey(cell); }

        @Override public SchematicRoute.Facing rung(Cell cell) { return cell.equals(unknown) ? null : rungs.get(cell); }
        @Override public boolean plannedRung(Cell cell) { return rungs.containsKey(cell) || cell.equals(unfinished); }

        @Override public boolean floor(Cell feet) {
            var below = feet.offset(0, -1, 0);
            return !below.equals(unknown) && top(below) == 1.0;
        }

        @Override public double stand(Cell feet) {
            if (feet.equals(unknown) || rungs.containsKey(feet)) return Double.NaN;
            double here = top(feet);
            double base;
            if (here == 0) {
                if (!floor(feet)) return Double.NaN;
                base = feet.y();
            } else if (here <= 0.55 || here == 9.0 / 16) base = feet.y() + here;
            else return Double.NaN;
            if (!clear(feet.offset(0, 1, 0))) return Double.NaN;
            if (base - feet.y() > 0.2 && !clear(feet.offset(0, 2, 0))) return Double.NaN;
            return base;
        }
    }

    private static final Cell MIN = new Cell(-8, -2, -8), MAX = new Cell(16, 12, 16);

    private static final Cell LOWER = new Cell(0, 0, -1), UPPER = new Cell(0, 4, -1);
    private static final Cell SHAFT_MIN = new Cell(0, -1, -1), SHAFT_MAX = new Cell(0, 7, 1);

    private static Yard ladderRoom() {
        var yard = new Yard();
        // Five north-facing rungs backed by a continuous wall. Leave onto
        // carpet in front of the ladder, as in the furnished 11 x 11 cottage.
        for (int y = 0; y <= 4; y++) {
            yard.block(0, y, 1);
            yard.rungs.put(new Cell(0, y, 0), new SchematicRoute.Facing(0, -1));
        }
        yard.block(0, 3, -1);
        yard.solid.put(UPPER, 1.0 / 16);
        return yard;
    }

    @Test
    void usesOneContinuousLadderBetweenRealLandingsBothWays() {
        var yard = ladderRoom();
        var up = SchematicRoute.find(yard, LOWER, UPPER, SHAFT_MIN, SHAFT_MAX, 40);
        var down = SchematicRoute.find(yard, UPPER, LOWER, SHAFT_MIN, SHAFT_MAX, 40);
        assertEquals(2, up.size(), up.toString());
        assertEquals(2, down.size(), down.toString());
        assertEquals(4.0625, up.getLast().y());
        assertEquals(0, down.getLast().y());
        assertEquals(new Cell(0, 0, 0), up.getLast().ladder().foot());
        assertEquals(new Cell(0, 4, 0), up.getLast().ladder().top());
        assertEquals(up.getLast().ladder(), down.getLast().ladder());
        assertTrue(SchematicRoute.find(yard, LOWER, new Cell(0, 2, 0), SHAFT_MIN, SHAFT_MAX, 40).isEmpty());
        assertTrue(SchematicRoute.find(yard, LOWER, UPPER, SHAFT_MIN, SHAFT_MAX, 1).isEmpty());
    }

    @Test
    void walksOffTheHeadOfABedAcrossTheFootAndDownTheLadder() {
        var yard = ladderRoom();
        var head = new Cell(0, 4, -3);
        var foot = new Cell(0, 4, -2);
        for (var cell : java.util.List.of(head, foot)) {
            yard.solid.put(cell, 9.0 / 16);
            yard.block(cell.x(), 3, cell.z());
        }
        var down = SchematicRoute.find(yard, head, LOWER, new Cell(0, -1, -3), SHAFT_MAX, 40);
        assertEquals(java.util.List.of(head, foot, UPPER, LOWER), down.stream().map(SchematicRoute.Step::feet).toList());
        assertEquals(4.5625, down.get(1).y());
        assertEquals(new Cell(0, 4, 0), down.getLast().ladder().top());
    }

    @Test
    void reachesTheLipAboveABackingOnlyWhenTheLadderIsFinished() {
        var yard = ladderRoom();
        var lip = new Cell(0, 5, 1);
        var up = SchematicRoute.find(yard, LOWER, lip, SHAFT_MIN, SHAFT_MAX, 40);
        var down = SchematicRoute.find(yard, lip, LOWER, SHAFT_MIN, SHAFT_MAX, 40);
        assertEquals(2, up.size());
        assertEquals(2, down.size());
        assertEquals(up.getLast().ladder(), down.getLast().ladder());
        yard.unfinished = new Cell(0, 5, 0);
        assertTrue(SchematicRoute.find(yard, LOWER, lip, SHAFT_MIN, SHAFT_MAX, 40).isEmpty());
        noLadderRoute(yard);
    }

    @Test
    void routeNeedsObservedRungsHeadroomAndBothLandingsEvenWithMeasuredStart() {
        var yard = ladderRoom();
        for (var hidden : java.util.List.of(LOWER, UPPER, new Cell(0, 3, 0), new Cell(0, -1, 0), new Cell(0, 6, 0))) {
            yard.unknown = hidden;
            noLadderRoute(yard);
            assertTrue(SchematicRoute.find(yard, LOWER, 0, UPPER, SHAFT_MIN, SHAFT_MAX, 40).isEmpty());
        }
    }

    @Test
    void rejectsBrokenTurnedUnsupportedOrCappedRuns() {
        for (int y = 0; y <= 4; y++) {
            var gap = ladderRoom();
            gap.rungs.remove(new Cell(0, y, 0));
            noLadderRoute(gap);
            var turned = ladderRoom();
            turned.rungs.put(new Cell(0, y, 0), new SchematicRoute.Facing(1, 0));
            noLadderRoute(turned);
        }
        var pit = ladderRoom();
        pit.solid.put(new Cell(0, -1, 0), 0.0);
        noLadderRoute(pit);
        var lid = ladderRoom();
        lid.block(0, 5, 0);
        noLadderRoute(lid);
    }

    private static void noLadderRoute(Yard yard) {
        assertTrue(SchematicRoute.find(yard, LOWER, UPPER, SHAFT_MIN, SHAFT_MAX, 40).isEmpty());
        assertTrue(SchematicRoute.find(yard, UPPER, LOWER, SHAFT_MIN, SHAFT_MAX, 40).isEmpty());
    }

    @Test
    void entersAWalledRoomThroughItsOnlyDoorway() {
        var yard = new Yard();
        // A 5 x 5 room with walls three blocks high, a lintel and a doorway at (2, 0..1, 0).
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) for (int y = 0; y < 3; y++) {
            boolean wall = x == 0 || x == 4 || z == 0 || z == 4;
            if (wall && !(x == 2 && z == 0 && y < 2)) yard.block(x, y, z);
        }
        var route = SchematicRoute.find(yard, new Cell(2, 0, -3), new Cell(2, 0, 3), MIN, MAX, 2500);
        assertTrue(route.size() >= 7, "route " + route);
        assertTrue(route.stream().anyMatch(s -> s.feet().equals(new Cell(2, 0, 0))), "goes through the doorway");
        for (int i = 1; i < route.size(); i++) {
            var a = route.get(i - 1).feet();
            var b = route.get(i).feet();
            assertEquals(1, Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()), "one block per step");
        }
        // The same room with the doorway closed cannot be entered.
        yard.block(2, 0, 0);
        yard.block(2, 1, 0);
        assertTrue(SchematicRoute.find(yard, new Cell(2, 0, -3), new Cell(2, 0, 3), MIN, MAX, 2500).isEmpty());
    }

    @Test
    void climbsSlabStepsAndRefusesAJumpUnderALowCeiling() {
        var yard = new Yard();
        yard.slab(1, 0, 0);
        yard.block(2, 0, 0);
        var up = SchematicRoute.find(yard, new Cell(0, 0, 0), new Cell(2, 1, 0), MIN, MAX, 2500);
        assertEquals(3, up.size(), "route " + up);
        assertEquals(0.5, up.get(1).y(), 1e-9);
        assertEquals(1.0, up.get(2).y(), 1e-9);
        // A full block step with a ceiling over the takeoff needs a jump with no room for it.
        var low = new Yard();
        low.block(1, 0, 0);
        low.block(0, 2, 0);
        for (int z = -8; z <= 16; z++) if (z != 0) for (int y = 0; y < 4; y++) { low.block(0, y, z); low.block(1, y, z); }
        assertTrue(SchematicRoute.find(low, new Cell(0, 0, 0), new Cell(1, 1, 0), MIN, MAX, 2500).isEmpty());
    }

    @Test
    void startsFromWhereAWorkerActuallyStands() {
        var yard = new Yard();
        // Over the edge of a raised block: the footing rules see only a hole under the feet cell.
        yard.solid.put(new Cell(0, -1, 0), 0.0);
        assertTrue(SchematicRoute.find(yard, new Cell(0, 0, 0), new Cell(3, 0, 0), MIN, MAX, 2500).isEmpty());
        var out = SchematicRoute.find(yard, new Cell(0, 0, 0), 0.0, new Cell(3, 0, 0), MIN, MAX, 2500);
        assertEquals(4, out.size(), "route " + out);
        assertEquals(0.0, out.getFirst().y(), 1e-9);
    }

    @Test
    void dropsOffARoofOnlyAsALastResortAndNeverFromHigher() {
        // A slab roof over three blocks: the only way down is a 3.5 block drop.
        var roof = new Yard();
        for (int y = 0; y < 3; y++) roof.block(0, y, 0);
        roof.slab(0, 3, 0);
        var down = SchematicRoute.find(roof, new Cell(0, 3, 0), new Cell(3, 0, 0), MIN, MAX, 2500);
        assertEquals(4, down.size(), "route " + down);
        assertEquals(0.0, down.get(1).y(), 1e-9);
        // A stair of blocks beside it is taken instead of the drop.
        var stair = new Yard();
        for (int y = 0; y < 3; y++) stair.block(0, y, 0);
        stair.slab(0, 3, 0);
        for (int y = 0; y < 2; y++) stair.block(0, y, 1);
        stair.block(0, 0, 2);
        var steps = SchematicRoute.find(stair, new Cell(0, 3, 0), new Cell(0, 0, 3), MIN, MAX, 2500);
        assertTrue(steps.size() >= 4, "route " + steps);
        for (int i = 1; i < steps.size(); i++)
            assertTrue(steps.get(i - 1).y() - steps.get(i).y() <= SchematicRoute.SAFE_DROP, "no deep drop " + steps);
        // A way round of some twenty blocks as well: along the wall to its stair and back again.
        var wall = new Yard();
        for (int x = 0; x <= 9; x++) for (int y = 0; y < 4; y++) wall.block(x, y, 0);
        for (int x = 10; x <= 12; x++) for (int y = 0; y < 13 - x; y++) wall.block(x, y, 0);
        var round = SchematicRoute.find(wall, new Cell(0, 4, 0), new Cell(0, 0, 3), new Cell(-4, -1, -4), new Cell(16, 8, 6), 2500);
        assertTrue(round.size() > 20, "route " + round);
        assertTrue(SchematicRoute.safeDescent(round), "no deep drop " + round);
        // Four blocks is the deepest fall. Five is too far.
        var four = new Yard();
        for (int y = 0; y < 4; y++) four.block(0, y, 0);
        assertEquals(4, SchematicRoute.find(four, new Cell(0, 4, 0), new Cell(3, 0, 0), MIN, MAX, 2500).size());
        var tower = new Yard();
        for (int y = 0; y < 5; y++) tower.block(0, y, 0);
        assertTrue(SchematicRoute.find(tower, new Cell(0, 5, 0), new Cell(3, 0, 0), MIN, MAX, 2500).isEmpty());
        // Nor with anything in the fall column at the takeoff's head height.
        var eaves = new Yard();
        for (int y = 0; y < 3; y++) eaves.block(0, y, 0);
        eaves.slab(0, 3, 0);
        eaves.block(1, 4, 0);
        eaves.block(-1, 4, 0);
        eaves.block(0, 4, 1);
        eaves.block(0, 4, -1);
        assertTrue(SchematicRoute.find(eaves, new Cell(0, 3, 0), new Cell(3, 0, 0), MIN, MAX, 2500).isEmpty());
    }

    @Test
    void staysInsideItsBoundsAndBudget() {
        var yard = new Yard();
        assertTrue(SchematicRoute.find(yard, new Cell(0, 0, 0), new Cell(40, 0, 0), MIN, MAX, 2500).isEmpty());
        assertTrue(SchematicRoute.find(yard, new Cell(-8, 0, -8), new Cell(16, 0, 16), MIN, MAX, 20).isEmpty());
        assertEquals(49, SchematicRoute.find(yard, new Cell(-8, 0, -8), new Cell(16, 0, 16), MIN, MAX, 2500).size());
    }

    @Test
    void crossesAnOpenHallWithinTheMinimumExpansionBudget() {
        var from = new Cell(0, 0, 0);
        var to = new Cell(34, 0, 34);
        var yard = new Yard();
        assertEquals(69, SchematicRoute.find(yard, from, to, from, to, 69).size());
        assertTrue(SchematicRoute.find(yard, from, to, from, to, 68).isEmpty());
    }

    @Test
    void refusesARouteFromOutsideItsBounds() {
        var yard = new Yard();
        assertTrue(SchematicRoute.find(yard, new Cell(-9, 0, 0), new Cell(0, 0, 0), MIN, MAX, 500).isEmpty());
        assertFalse(SchematicRoute.find(yard, new Cell(-8, 0, 0), new Cell(0, 0, 0), MIN, MAX, 500).isEmpty());
    }

    @Test
    void rechecksChangedFootingAndTakeoffRoomBeforeTheNextStride() {
        var yard = new Yard();
        var from = new Cell(0, 0, 0);
        var to = new Cell(1, 1, 0);
        yard.block(1, 0, 0);
        var up = SchematicRoute.find(yard, from, to, MIN, MAX, 10);
        assertTrue(SchematicRoute.intact(yard, up.getFirst(), up.getLast()));
        yard.unknown = to;
        assertFalse(SchematicRoute.intact(yard, up.getFirst(), up.getLast()));
        yard.unknown = null;
        yard.slab(1, 1, 0);
        assertFalse(SchematicRoute.intact(yard, up.getFirst(), up.getLast()));
        yard.solid.remove(to);
        yard.block(0, 2, 0);
        assertFalse(SchematicRoute.intact(yard, up.getFirst(), up.getLast()));
    }

    @Test
    void aShortcutRequiresAFullClearFallColumnAndNoDamagingDrop() {
        var yard = new Yard();
        var from = new Cell(0, 2, 0);
        var to = new Cell(1, 0, 0);
        yard.slab(0, 2, 0);
        var down = SchematicRoute.find(yard, from, to, MIN, MAX, 10);
        assertTrue(SchematicRoute.safeDescent(down));
        assertTrue(SchematicRoute.intact(yard, down.getFirst(), down.getLast()));
        yard.block(1, 4, 0);
        assertFalse(SchematicRoute.intact(yard, down.getFirst(), down.getLast()));
        assertTrue(SchematicRoute.find(yard, from, to, from.offset(0, -2, 0), to.offset(0, 5, 0), 10).isEmpty());
        yard.solid.clear();
        yard.block(0, 2, 0);
        var fall = SchematicRoute.find(yard, from.offset(0, 1, 0), to, MIN, MAX, 10);
        assertEquals(2, fall.size());
        assertFalse(SchematicRoute.safeDescent(fall));
        var ladder = SchematicRoute.find(ladderRoom(), UPPER, LOWER, SHAFT_MIN, SHAFT_MAX, 40);
        assertTrue(SchematicRoute.safeDescent(ladder));
    }
}
