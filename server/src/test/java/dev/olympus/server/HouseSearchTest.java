package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Maps show one floor, north at the top: # wall, D door, C chest, . free. Everything seen unless {@code hidden} says otherwise. */
class HouseSearchTest {
    private static final Cell MIN = new Cell(-3, -2, -3), MAX = new Cell(12, 4, 12);

    private static class House implements SchematicRoute.Ground {
        final String[] rows;
        final Set<Cell> hidden = new HashSet<>();
        House(String... rows) { this.rows = rows; }
        char at(Cell c) {
            return c.z() < 0 || c.z() >= rows.length || c.x() < 0 || c.x() >= rows[c.z()].length() ? '.' : rows[c.z()].charAt(c.x());
        }
        boolean door(Cell c) { return known(c) && c.y() == 0 && at(c) == 'D'; }
        @Override public boolean known(Cell c) { return !hidden.contains(c); }
        @Override public boolean clear(Cell c) { return known(c) && c.y() >= 0 && (at(c) == '.' || at(c) == 'D' && c.y() < 2 || at(c) == 'C' && c.y() > 0); }
        @Override public boolean floor(Cell c) { return c.y() == 0; }
        @Override public double stand(Cell c) { return c.y() == 0 && clear(c) && clear(c.offset(0, 1, 0)) ? 0 : Double.NaN; }
        void hide(int x, int z) { for (int y = -1; y < 4; y++) hidden.add(new Cell(x, y, z)); }
    }

    private static HouseSearch.Way toward(House house, Cell from, Cell box, Set<Cell> seen) {
        return HouseSearch.toward(house, from, 0, box, c -> Math.abs(c.x() - box.x()) + Math.abs(c.z() - box.z()) == 1, house::door, seen, MIN, MAX, 2500);
    }

    @Test void goesThroughTheDoorToTheChest() {
        var house = new House("#####", "#..C#", "#...#", "##D##");
        var way = toward(house, new Cell(2, 0, 5), new Cell(3, 0, 1), Set.of());
        assertTrue(way.arrived());
        assertEquals(new Cell(2, 0, 5), way.steps().getFirst().feet());
        assertTrue(way.steps().stream().anyMatch(s -> s.feet().equals(new Cell(2, 0, 3))), "through the door");
    }

    @Test void walksToTheDoorFirstWhileTheRoomIsUnseen() {
        var house = new House("#####", "#..C#", "#...#", "##D##");
        for (int x = 1; x < 4; x++) for (int z = 1; z < 3; z++) house.hide(x, z);
        var seen = new HashSet<Cell>();
        var way = toward(house, new Cell(0, 0, 6), new Cell(3, 0, 1), seen);
        assertFalse(way.arrived());
        assertEquals(new Cell(2, 0, 3), way.steps().getLast().feet());
        // The look from the doorway showed nothing new. Another place comes next, and nobody goes round in circles.
        for (int i = 0; i < 400 && way != null; i++) {
            assertTrue(seen.add(way.steps().getLast().feet()));
            way = toward(house, new Cell(0, 0, 6), new Cell(3, 0, 1), seen);
        }
        assertNull(way);
    }

    @Test void nobodyCirclesTheRimOfWhatTheCrewCanKnow() {
        // The crew keeps a view of the house and seven blocks round it. Nothing beyond that is ever known.
        var house = new House("#####", "#..C#", "#...#", "##D##") {
            @Override public boolean known(Cell c) {
                return c.x() >= MIN.x() && c.z() >= MIN.z() && c.x() <= MAX.x() && c.z() <= MAX.z() && super.known(c);
            }
        };
        assertNull(toward(house, new Cell(-2, 0, -2), new Cell(3, 0, 1), new HashSet<>(Set.of(new Cell(2, 0, 3)))) instanceof HouseSearch.Way w && !w.arrived() ? w : null);
        // The wall with the door is still unseen from here. The next look is from a place that shows it, not from the rim.
        for (int x = -1; x < 6; x++) house.hide(x, 3);
        for (int x = 1; x < 4; x++) for (int z = 1; z < 3; z++) house.hide(x, z);
        var look = toward(house, new Cell(-2, 0, -2), new Cell(3, 0, 1), new HashSet<>());
        assertFalse(look.arrived());
        var at = look.steps().getLast().feet();
        assertTrue(at.x() > MIN.x() && at.z() > MIN.z() && at.x() < MAX.x() && at.z() < MAX.z(), at.toString());
    }

    /** What HouseWalk does from outside: search, walk, look all round, search again, with lines of sight over the ground plan. */
    private static int looksUntilTheDoor(int width, int depth, Cell door, Cell from, Set<Cell> fence) {
        Cell min = new Cell(-7, -2, -7), max = new Cell(width + 6, 4, depth + 6), box = new Cell(width / 2, 0, depth / 2);
        var rows = new String[depth];
        for (int z = 0; z < depth; z++) {
            var row = new StringBuilder();
            for (int x = 0; x < width; x++) row.append(x == door.x() && z == door.z() ? 'D' : x == 0 || z == 0 || x == width - 1 || z == depth - 1 ? '#' : '.');
            rows[z] = row.toString();
        }
        var seen = new HashSet<Cell>();
        var house = new House(rows) {
            @Override public boolean known(Cell c) { return seen.contains(c); }
            @Override public boolean clear(Cell c) { return super.clear(c) && !fence.contains(c); }
            // A door stands on a solid block. Any other floor has to be seen.
            @Override public double stand(Cell c) { return known(c.offset(0, -1, 0)) || door(c) ? super.stand(c) : Double.NaN; }
        };
        var viewed = new HouseSearch.Views();
        var here = from;
        for (int looks = 1; looks <= 24; looks++) {
            // The 900 rays of SchematicSight, 16 blocks long: evenly spread, so the ground far away is seen with gaps.
            double golden = Math.PI * (3 - Math.sqrt(5));
            for (int i = 0; i < 900; i++) {
                double dy = 1 - 2 * (i + 0.5) / 900, r = Math.sqrt(1 - dy * dy);
                if (dy > 0.6) continue;
                for (double far = 0; far < 16; far += 0.2) {
                    var at = new Cell((int) Math.floor(here.x() + 0.5 + far * r * Math.cos(golden * i)), (int) Math.floor(1.62 + far * dy),
                            (int) Math.floor(here.z() + 0.5 + far * r * Math.sin(golden * i)));
                    if (at.x() >= min.x() && at.z() >= min.z() && at.x() <= max.x() && at.z() <= max.z()) seen.add(at);
                    if (at.y() < 0 || house.at(at) != '.' && at.y() < 4) break;
                }
            }
            for (int y = -1; y <= 1; y++) seen.add(here.offset(0, y, 0));
            viewed.looked(here, c -> (c.x() < 0 || c.z() < 0 || c.x() >= width || c.z() >= depth) && !house.door(c));
            var way = HouseSearch.toward(house, here, 0, box, c -> false, house::door, viewed.seen, min, max, 2500);
            if (way == null && viewed.again()) way = HouseSearch.toward(house, here, 0, box, c -> false, house::door, viewed.seen, min, max, 2500);
            if (way == null) return -looks;
            here = way.steps().getLast().feet();
            if (here.equals(door)) return looks;
        }
        return 99;
    }

    @Test void theDoorIsFoundFromEverySideOfEveryHouse() {
        int all = 0, houses = 0;
        for (int width : new int[]{5, 7, 11, 24}) for (int depth : new int[]{5, 9, 16})
            for (var door : List.of(new Cell(width - 1, 0, 1), new Cell(0, 0, depth / 2), new Cell(width / 2, 0, 0), new Cell(width - 2, 0, depth - 1)))
                for (var from : List.of(new Cell(-6, 0, -6), new Cell(-3, 0, depth / 2), new Cell(width + 2, 0, depth / 2), new Cell(width / 2, 0, -3),
                        new Cell(width / 2, 0, depth + 2), new Cell(width + 6, 0, depth + 6), new Cell(-1, 0, 1), new Cell(width, 0, depth))) {
                    int looks = looksUntilTheDoor(width, depth, door, from, Set.of());
                    all += looks;
                    houses++;
                    assertTrue(looks > 0 && looks <= 24, width + "x" + depth + " door " + door + " from " + from + ": " + looks);
                }
        assertTrue(all <= 7 * houses, all + " looks for " + houses + " ways in");
    }

    /** A fence that one can look over runs from the wall to the edge. Only the long way round leads to the door behind it. */
    @Test void aFenceBesideTheHouseOnlyMakesTheWayLonger() {
        for (int width : new int[]{5, 11}) for (int depth : new int[]{5, 9}) {
            var fence = new HashSet<Cell>();
            for (int z = -7; z < 0; z++) fence.add(new Cell(width / 2, 0, z));
            int looks = looksUntilTheDoor(width, depth, new Cell(width - 1, 0, 1), new Cell(-3, 0, -2), fence);
            assertTrue(looks > 0 && looks <= 16, width + "x" + depth + ": " + looks);
        }
    }

    @Test void thereIsNoWayThroughWalls() {
        var house = new House("#####", "#..C#", "#...#", "#####");
        assertNull(toward(house, new Cell(2, 0, 5), new Cell(3, 0, 1), Set.of()));
    }

    @Test void theSearchEndsAtItsLimit() {
        var reach = HouseSearch.flood(new House("."), new Cell(0, 0, 0), 0, new Cell(-500, 0, -500), new Cell(500, 0, 500), 200);
        assertTrue(reach.cost.size() < 1000);
    }

    @Test void anotherChestNeverCutsTheWay() {
        // Free all round, along a wall, and in a dead end.
        assertTrue(IndoorSpot.passable(c -> true));
        assertTrue(IndoorSpot.passable(c -> c.z() >= 0));
        assertTrue(IndoorSpot.passable(c -> c.equals(new Cell(1, 0, 0))));
        // In the middle of a corridor, and in a doorway between two rooms.
        assertFalse(IndoorSpot.passable(c -> c.z() == 0));
        assertFalse(IndoorSpot.passable(c -> c.x() != 0));
        assertFalse(IndoorSpot.passable(c -> false));
    }
}
