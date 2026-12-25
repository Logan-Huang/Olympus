package dev.olympus.server;

import dev.olympus.server.FloorWay.Column;
import dev.olympus.server.FloorWay.Spot;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The house of the stalled lodge in small: 26 by 13, walls at x 2 and 23 and z 1 and 11, open floor behind a gap in the north wall. */
final class FloorWayTest {
    private static final int WIDTH = 26, LENGTH = 13;
    private static final Spot CELL = new Spot(20, 2), YARD = new Spot(17, 18);
    private final Set<Spot> open = new HashSet<>(), doors = new HashSet<>(), ditch = new HashSet<>();

    FloorWayTest() {
        for (int x = 20; x <= 22; x++) for (int z = 1; z <= 2; z++) open.add(new Spot(x, z));
    }

    private Column at(int x, int z) {
        var spot = new Spot(x, z);
        if (open.contains(spot) || ditch.contains(spot)) return Column.LOOK;
        boolean wall = (x == 2 || x == 23) && z >= 1 && z <= 11 || (z == 1 || z == 11) && x >= 2 && x <= 23;
        return wall && !doors.contains(spot) ? Column.SHUT : Column.WALK;
    }

    private List<Spot> way(Spot from, Spot cell, boolean covered) { return FloorWay.way(WIDTH, LENGTH, from, FloorWay.shows(WIDTH, LENGTH, cell, covered, this::at), this::at, Set.of()); }

    private void walkable(List<Spot> way) {
        for (var spot : way.subList(1, way.size())) assertEquals(Column.WALK, at(spot.x(), spot.z()), "Walks through " + spot);
    }

    @Test void goesRoundTheHouseToTheGapInItsWall() {
        var way = way(YARD, CELL, false);
        assertFalse(way.isEmpty());
        walkable(way);
        assertEquals(YARD, way.getFirst());
        assertTrue(way.getLast().z() < 1, "Looks in from the north, not from " + way.getLast());
        assertTrue(way.size() < 45, "A detour of " + way.size());
        assertFalse(FloorWay.straight(way.getFirst(), way.getLast(), this::at, Set.of()));
    }

    @Test void takesAnOpenDoorWhenThatIsShorter() {
        doors.add(new Spot(17, 11));
        var way = way(YARD, CELL, false);
        walkable(way);
        assertTrue(way.contains(new Spot(17, 11)));
        assertTrue(way.getLast().z() > 1 && way.getLast().z() < 11, "Stands in the room");
    }

    @Test void goesRoundADitchThatSomebodyHasSeen() {
        doors.add(new Spot(23, 6));
        var short_ = way(new Spot(28, 8), CELL, false);
        assertTrue(short_.contains(new Spot(23, 6)));
        for (int x = 24; x <= 27; x++) for (int z = 3; z <= 8; z++) ditch.add(new Spot(x, z));
        var way = way(new Spot(28, 8), CELL, false);
        walkable(way);
        assertFalse(way.contains(new Spot(23, 6)));
    }

    @Test void aCellUnderAWallShowsOnlyFromOutside() {
        open.clear();
        open.add(new Spot(10, 0));
        var way = way(new Spot(10, 6), new Spot(10, 0), true);
        assertTrue(way.isEmpty(), "Nobody gets out of a closed house");
        doors.add(new Spot(12, 1));
        way = way(new Spot(10, 6), new Spot(10, 0), true);
        walkable(way);
        assertTrue(way.getLast().z() < 0);
    }

    @Test void aLegIsStraightAndShort() {
        var here = YARD;
        for (int legs = 0; legs < 12; legs++) {
            var way = way(here, CELL, false);
            if (way.size() == 1) return;
            var leg = FloorWay.leg(way, this::at, Set.of());
            assertNotEquals(here, leg);
            assertTrue(Math.hypot(leg.x() - here.x(), leg.z() - here.z()) <= FloorWay.LEG);
            assertTrue(FloorWay.straight(here, leg, this::at, Set.of()) || way.indexOf(leg) == 1);
            here = leg;
        }
        fail("Still under way at " + here);
    }

    /** Two builders of a trial stood at the corner of the house until their time was up: the next leg was the place they stood on. */
    @Test void aLegNeverEndsWhereItStarts() {
        for (var from : List.of(new Spot(0, 1), new Spot(-19, 20), new Spot(1, 1), new Spot(24, 13), new Spot(17, 60))) {
            var here = from;
            for (int legs = 0; ; legs++) {
                assertTrue(legs < 16, "Still under way from " + from + " at " + here);
                var way = way(here, CELL, false);
                assertFalse(way.isEmpty(), "No way from " + here);
                if (way.size() == 1) break;
                var leg = FloorWay.leg(way, this::at, Set.of());
                assertNotEquals(here, leg);
                here = leg;
            }
        }
    }

    @Test void aPlaceThatFailedIsLeftOut() {
        doors.add(new Spot(17, 11));
        var way = FloorWay.way(WIDTH, LENGTH, YARD, FloorWay.shows(WIDTH, LENGTH, CELL, false, this::at), this::at, Set.of(new Spot(17, 11)));
        walkable(way);
        assertTrue(way.getLast().z() < 1);
    }

    @Test void someoneFarAwayFirstComesToTheYard() {
        var far = new Spot(17, 60);
        var way = way(far, CELL, false);
        assertEquals(far, way.getFirst());
        assertEquals(LENGTH + FloorWay.MARGIN - 1, way.get(1).z());
    }

    @Test void aHugeSiteIsNotSearched() {
        assertTrue(FloorWay.answers(WIDTH, LENGTH));
        assertFalse(FloorWay.answers(200, 200));
        assertTrue(FloorWay.way(200, 200, YARD, at -> false, (x, z) -> { throw new AssertionError("asked"); }, Set.of()).isEmpty());
    }

    @Test void nothingShowsThroughAWall() {
        FloorWay.Wall wall = (x, z) -> at(x, z) == Column.SHUT;
        assertFalse(FloorWay.looks(new Spot(10, 6), new Spot(10, 14), wall));
        assertTrue(FloorWay.looks(new Spot(10, 6), new Spot(10, 10), wall));
        // Along the wall outside, and up to the wall itself.
        assertTrue(FloorWay.looks(new Spot(4, 12), new Spot(20, 12), wall));
        assertTrue(FloorWay.looks(new Spot(10, 6), new Spot(10, 11), wall));
    }

    @Test void theYardShowsThroughADoorOnlyStraightAhead() {
        doors.add(new Spot(10, 11));
        FloorWay.Wall wall = (x, z) -> at(x, z) == Column.SHUT;
        assertTrue(FloorWay.looks(new Spot(10, 9), new Spot(10, 14), wall));
        // From the sill one sees to both sides, but not along the thickness of the wall.
        assertTrue(FloorWay.looks(new Spot(10, 11), new Spot(12, 14), wall));
        assertTrue(FloorWay.looks(new Spot(10, 11), new Spot(8, 14), wall));
        assertFalse(FloorWay.looks(new Spot(10, 11), new Spot(14, 13), wall));
        assertFalse(FloorWay.looks(new Spot(10, 9), new Spot(16, 13), wall));
        assertFalse(FloorWay.looks(new Spot(6, 9), new Spot(6, 14), wall));
    }
}
