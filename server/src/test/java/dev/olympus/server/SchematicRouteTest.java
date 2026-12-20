package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

class SchematicRouteTest {
    /** A toy yard: full blocks and bottom slabs by position. Everything else is air above a floor at y = -1. */
    private static final class Yard implements SchematicRoute.Ground {
        final Map<Cell, Double> solid = new HashMap<>();

        void block(int x, int y, int z) { solid.put(new Cell(x, y, z), 1.0); }
        void slab(int x, int y, int z) { solid.put(new Cell(x, y, z), 0.5); }

        private double top(Cell p) { return solid.getOrDefault(p, p.y() < 0 ? 1.0 : 0.0); }

        @Override public boolean clear(Cell cell) { return top(cell) == 0; }

        @Override public double stand(Cell feet) {
            double here = top(feet);
            double base;
            if (here == 0) {
                if (top(feet.offset(0, -1, 0)) != 1.0) return Double.NaN;
                base = feet.y();
            } else if (here <= 0.55) base = feet.y() + here;
            else return Double.NaN;
            if (!clear(feet.offset(0, 1, 0))) return Double.NaN;
            if (base - feet.y() > 0.2 && !clear(feet.offset(0, 2, 0))) return Double.NaN;
            return base;
        }
    }

    private static final Cell MIN = new Cell(-8, -2, -8), MAX = new Cell(16, 12, 16);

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
}
