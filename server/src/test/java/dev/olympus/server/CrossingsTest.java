package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Reach;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** A yard of 20 by 20 with a wall from the west edge to column 15 across the middle, and somebody south of it. */
class CrossingsTest {
    private static final Cell MIN = new Cell(0, 60, 0), MAX = new Cell(19, 70, 19), SOUTH = new Cell(5, 64, 15);

    private static Map<Cell, Reach> reached() {
        var out = new HashMap<Cell, Reach>();
        for (int x = 0; x <= 19; x++) for (int z = 0; z <= 19; z++) {
            if (z == 10 && x <= 15) continue;
            boolean behind = z < 10;
            double cost = behind ? 11 + 5 + Math.abs(x - 16) + 10 - z : Math.abs(x - 5) + Math.abs(z - 15);
            out.put(new Cell(x, 64, z), new Reach(cost, SOUTH));
        }
        return out;
    }

    private static Cell end(Map<Cell, Reach> reached, Cell goal, double radius) {
        return Crossings.end(reached, goal, radius, MIN, MAX, at -> KilnSides.across(at, goal, new Cell(0, 64, 10), 16, 1));
    }

    @Test void aGoalOutsideIsLeftForOnItsOwnSide() {
        var end = end(reached(), new Cell(5, 64, -10), 1);
        assertEquals(0, end.z(), "over the edge behind the wall, not the one at the end of it on this side");
        assertTrue(end.x() >= 5 && end.x() <= 16);
        assertEquals(new Cell(5, 64, 19), end(reached(), new Cell(5, 64, 40), 1));
    }

    @Test void theEdgeInAnotherHeightIsNoBetterThanTheOneBesideIt() {
        var places = reached();
        places.remove(new Cell(5, 64, 19));
        places.put(new Cell(5, 61, 19), new Reach(9, SOUTH));
        assertNotEquals(61, end(places, new Cell(5, 64, 21), 1).y());
    }

    /** The plot of the lodge on seed 1: a house of 26 by 14 and six blocks round it, all of it level here, and a way round the house on every side. */
    private static Cell off(Cell from, int x, int z, List<BlockPos> used) {
        var min = new Cell(142, 60, 196);
        var max = new Cell(179, 80, 221);
        var reached = new HashMap<Cell, Reach>();
        var open = new ArrayDeque<Cell>(List.of(from));
        reached.put(from, new Reach(0, from));
        while (!open.isEmpty()) {
            var at = open.remove();
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                var next = new Cell(at.x() + d[0], at.y(), at.z() + d[1]);
                boolean house = next.x() >= 148 && next.x() <= 173 && next.z() >= 202 && next.z() <= 215;
                if (house || next.x() < min.x() || next.x() > max.x() || next.z() < min.z() || next.z() > max.z() || reached.containsKey(next)) continue;
                reached.put(next, new Reach(reached.get(at).cost() + 1, from));
                open.add(next);
            }
        }
        return Crossings.exit(reached, min, max, Crossings.onward(RING, x, z, used));
    }

    private static final SiteRing RING = new SiteRing(new BlockPos(148, 63, 202), new BlockPos(173, 63, 215));

    @Test void aTripLeavesTheSiteWhereItDoesNotLeadBackOverIt() {
        // From the furnaces on the south shore to a wood in the north-west. The corner of the ring lies behind the inlet.
        var from = new Cell(161, 63, 221);
        assertEquals(new BlockPos(140, 63, 223), RING.next(new BlockPos(161, 63, 221), 136, 189));
        var exit = off(from, 136, 189, List.of());
        assertTrue(exit.x() < 148 && exit.z() < 215, "west of the house, not over the shore: " + exit);
        assertNull(RING.next(new BlockPos(exit.x(), 63, exit.z()), 136, 189));
        // And from in front of the house to one in the north-east.
        var other = off(new Cell(165, 63, 201), 202, 168, List.of());
        assertTrue(other.z() == 196 || other.x() == 179, "" + other);
        assertNull(RING.next(new BlockPos(other.x(), 63, other.z()), 202, 168));
    }

    /** At a lodge ten trips went along the edge from one exit to the next, since each way ended three blocks short of it. */
    @Test void whoeverHasJustLeftDoesNotLookForAnotherExit() {
        assertTrue(Crossings.again(new BlockPos(150, 66, 202), List.of()));
        assertFalse(Crossings.again(new BlockPos(176, 72, 201), List.of(new BlockPos(179, 72, 201))));
        assertTrue(Crossings.again(new BlockPos(168, 66, 201), List.of(new BlockPos(179, 72, 201))), "it has come back");
    }

    @Test void nobodyLeavesTwiceByTheSamePlace() {
        var from = new Cell(161, 63, 221);
        var used = new ArrayList<BlockPos>();
        for (int time = 0; time < 3; time++) {
            var exit = off(from, 136, 189, used);
            if (exit == null) break;
            for (var before : used) assertTrue(Math.hypot(exit.x() - before.getX(), exit.z() - before.getZ()) >= 6);
            used.add(new BlockPos(exit.x(), exit.y(), exit.z()));
        }
        assertTrue(used.size() >= 2, "there is another edge to try");
        // Shut in on all sides, or everything tried.
        assertNull(Crossings.exit(Map.of(from, new Reach(0, from)), new Cell(142, 60, 196), new Cell(179, 80, 230), Crossings.onward(RING, 136, 189, List.of())));
        assertNull(Crossings.exit(Map.of(from, new Reach(0, from)), new Cell(142, 60, 196), new Cell(179, 80, 221), Crossings.onward(RING, 136, 189, List.of())));
    }

    @Test void aGoalOnTheSiteIsReachedOrThereIsNoWay() {
        assertEquals(new Cell(5, 64, 5), end(reached(), new Cell(5, 64, 5), 0.6));
        // In front of a furnace it is the side with the shortest way.
        assertEquals(new Cell(6, 64, 6), end(reached(), new Cell(5, 64, 5), 1.9));
        // Up on a roof that no known way leads to.
        assertNull(end(reached(), new Cell(5, 69, 5), 1.9));
        assertNull(end(Map.of(), new Cell(5, 64, 40), 1));
    }
}
