package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class YardReachTest {
    private static final Cell MIN = new Cell(-8, 60, -8), MAX = new Cell(16, 76, 16);

    /** Level ground at 64 with these full blocks on it. Nobody has seen the cells of the second set. */
    private static Ground ground(Set<Cell> blocks, Set<Cell> dark) {
        return new Ground() {
            private boolean solid(Cell c) { return c.y() < 64 || blocks.contains(c); }
            @Override public boolean known(Cell c) { return !dark.contains(c); }
            @Override public boolean clear(Cell c) { return known(c) && !solid(c); }
            @Override public double stand(Cell c) {
                var below = c.offset(0, -1, 0);
                return clear(c) && clear(c.offset(0, 1, 0)) && known(below) && solid(below) ? c.y() : Double.NaN;
            }
        };
    }

    /** A room of 5 x 5 inside walls of three blocks. */
    private static Set<Cell> walls() {
        var out = new HashSet<Cell>();
        for (int x = 0; x <= 6; x++) for (int z = 0; z <= 6; z++) if (x == 0 || z == 0 || x == 6 || z == 6)
            for (int y = 64; y < 67; y++) out.add(new Cell(x, y, z));
        return out;
    }

    private static YardReach from(Ground ground, Cell feet) { return YardReach.from(ground, feet, Double.NaN, MIN, MAX); }

    @Test void aClosedRoomEndsAtItsWalls() {
        var reach = from(ground(walls(), Set.of()), new Cell(3, 64, 3));
        assertTrue(reach.whole());
        assertEquals(25, reach.cells().size());
        var in = new Cell(1, 64, 1);
        var out = List.of(new Cell(-1, 64, 1), new Cell(-1, 64, 2), new Cell(-1, 64, 3), in, new Cell(-1, 64, 4));
        // The place inside comes first. Two of the others stay, in case the walker sees what the crew does not know.
        assertEquals(List.of(in, out.get(0), out.get(1)), reach.order(out, Function.identity(), (at, far) -> far));
    }

    @Test void aDoorwayLeadsOut() {
        var walls = walls();
        walls.remove(new Cell(0, 64, 3));
        walls.remove(new Cell(0, 65, 3));
        var reach = from(ground(walls, Set.of()), new Cell(3, 64, 3));
        assertTrue(reach.cells().contains(new Cell(-1, 64, 1)));
        assertTrue(reach.cells().contains(new Cell(7, 64, 3)));
    }

    /** Out through the doorway in the west and round to the north wall: the place right behind that wall is the farthest. */
    @Test void aPlaceBehindTheWallIsAsFarAsTheWayRound() {
        var walls = walls();
        walls.remove(new Cell(0, 64, 3));
        walls.remove(new Cell(0, 65, 3));
        var reach = from(ground(walls, Set.of()), new Cell(5, 64, 1));
        Cell behind = new Cell(5, 64, -1), door = new Cell(-1, 64, 3), room = new Cell(2, 64, 4);
        assertEquals(List.of(room, door, behind), reach.order(List.of(behind, door, room), Function.identity(), (at, far) -> far));
        // Something else can still weigh more than the way.
        assertEquals(List.of(behind, room, door), reach.order(List.of(door, room, behind), Function.identity(), (at, far) -> far - (at.equals(behind) ? 20 : 0)));
    }

    @Test void whatNobodyHasSeenMayLeadOut() {
        var walls = walls();
        var gap = Set.of(new Cell(0, 64, 3), new Cell(0, 65, 3));
        walls.removeAll(gap);
        var reach = from(ground(walls, gap), new Cell(3, 64, 3));
        assertFalse(reach.whole());
        assertEquals(25, reach.cells().size());
        var out = List.of(new Cell(-1, 64, 1), new Cell(-1, 64, 2), new Cell(-1, 64, 3));
        assertEquals(out, reach.order(out, Function.identity(), (at, far) -> far));
    }

    /** The air in the doorway is seen from afar, the floor under it is not. */
    @Test void anUnseenFloorMayLeadOut() {
        var walls = walls();
        walls.remove(new Cell(0, 64, 3));
        walls.remove(new Cell(0, 65, 3));
        var reach = from(ground(walls, Set.of(new Cell(0, 63, 3))), new Cell(3, 64, 3));
        assertEquals(25, reach.cells().size());
        assertFalse(reach.whole());
    }

    /** From a step of two blocks. The ground at its foot has not been seen on any side. */
    @Test void anUnseenDropMayLeadDown() {
        var step = Set.of(new Cell(3, 64, 3), new Cell(3, 65, 3));
        var dark = new HashSet<Cell>();
        for (int x = 2; x <= 4; x++) for (int z = 2; z <= 4; z++) if (x != 3 || z != 3) dark.add(new Cell(x, 63, z));
        var reach = from(ground(step, dark), new Cell(3, 66, 3));
        assertEquals(1, reach.cells().size());
        assertFalse(reach.whole());
    }

    /** A single block in the doorway to step up on, and nobody knows whether there is room for the head. */
    @Test void anUnseenLintelMayLeadOver() {
        var walls = walls();
        walls.remove(new Cell(0, 65, 3));
        walls.remove(new Cell(0, 66, 3));
        assertFalse(from(ground(walls, Set.of(new Cell(0, 66, 3))), new Cell(3, 64, 3)).whole());
        walls.add(new Cell(0, 66, 3));
        assertTrue(from(ground(walls, Set.of()), new Cell(3, 64, 3)).whole());
    }

    @Test void aTallPillarHasNoWayDown() {
        var tower = new HashSet<Cell>();
        for (int y = 64; y < 70; y++) tower.add(new Cell(3, y, 3));
        var reach = from(ground(tower, Set.of()), new Cell(3, 70, 3));
        assertEquals(Set.of(new Cell(3, 70, 3)), reach.cells());
        for (int y = 66; y < 70; y++) tower.remove(new Cell(3, y, 3));
        assertTrue(from(ground(tower, Set.of()), new Cell(3, 66, 3)).cells().contains(new Cell(2, 64, 3)));
    }
}
