package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import dev.olympus.server.DoorRooms.Door;
import dev.olympus.server.DoorRooms.Way;
import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

class DoorRoomsTest {
    /** A hall and a chamber under one flat roof, three high, and a porch without walls in front, one step lower. Seen from above, z downwards. */
    private static final String[] HOUSE = {
            ".........",
            "###D#####",
            "#...#...#",
            "#...E...#",
            "#...#...#",
            "#########"};
    private static final Door FRONT = new Door(new Cell(3, 1, 1), 0, 1), INNER = new Door(new Cell(4, 1, 3), 1, 0);
    private static final Cell HALL = new Cell(2, 1, 3), CHAMBER = new Cell(6, 1, 3), YARD = new Cell(4, 0, -6), PORCH = new Cell(1, 0, 0);

    private static SchematicRoute.Ground ground() {
        return new SchematicRoute.Ground() {
            private boolean solid(Cell c) {
                if (c.z() == 0) return c.y() < 0;
                if (c.y() <= 0) return true;
                return c.y() == 4 || c.y() < 4 && HOUSE[c.z()].charAt(c.x()) != '.';
            }
            @Override public boolean clear(Cell c) { return !solid(c); }
            @Override public double stand(Cell c) {
                return clear(c) && clear(c.offset(0, 1, 0)) && !clear(c.offset(0, -1, 0)) ? c.y() : Double.NaN;
            }
        };
    }

    private static boolean within(Cell c) { return c.x() >= 0 && c.x() < 9 && c.z() >= 0 && c.z() < 6; }

    private final DoorRooms rooms = new DoorRooms(ground(), List.of(FRONT, INNER), DoorRoomsTest::within);

    private Way way(Cell from, Cell to, Set<Cell> open, Set<Cell> stuck) { return rooms.toward(from, to, open::contains, stuck::contains); }
    private Way way(Cell from, Cell to) { return way(from, to, Set.of(), Set.of()); }

    private static final Way IN = new Way(FRONT.foot(), new Cell(3, 0, 0), new Cell(3, 1, 2));

    @Test
    void whoIsOutsideGoesInByTheFrontDoor() {
        assertEquals(IN, way(YARD, HALL));
        assertEquals(IN, way(PORCH, HALL), "The porch belongs to the drawing and still is outside");
        assertEquals(IN, way(YARD, HALL.offset(0, 2, 0)), "A block that hangs in the room");
    }

    /** At a house of the 26th somebody was pushed into the frame of the shut door, counted as neither inside nor outside and stayed there for 1,500 ticks. */
    @Test
    void whoStandsInTheFrameGoesOutThroughThatDoor() {
        assertEquals(way(new Cell(3, 1, 2), YARD), way(FRONT.foot(), YARD));
        assertNull(way(FRONT.foot(), HALL), "The room is on its side of the leaf");
        assertNull(way(FRONT.foot(), YARD, Set.of(FRONT.foot()), Set.of()), "Nobody opens an open door");
        assertEquals(FRONT.foot(), way(INNER.foot(), YARD, Set.of(INNER.foot()), Set.of()).door());
    }

    @Test
    void whoIsInsideGoesOutTheSameWay() {
        assertEquals(new Way(FRONT.foot(), IN.to(), IN.from()), way(HALL, null));
        assertEquals(new Way(FRONT.foot(), IN.to(), IN.from()), way(HALL, YARD));
        assertNull(way(YARD, null));
        assertNull(way(PORCH, null));
    }

    @Test
    void aPillarUnderTheEavesIsOutAndOneInTheHallIsNot() {
        assertTrue(rooms.outdoors(PORCH));
        assertTrue(rooms.outdoors(PORCH.offset(0, 3, 0)), "the top of a pillar right under the eave");
        assertTrue(rooms.outdoors(YARD));
        assertFalse(rooms.outdoors(HALL));
        assertFalse(rooms.outdoors(HALL.offset(0, 2, 0)));
        assertFalse(rooms.outdoors(CHAMBER.offset(0, 1, 0)));
        assertTrue(rooms.outdoors(new Cell(4, 5, 3)), "nor does a door shut in what stands on the roof");
        assertTrue(rooms.outdoors(PORCH), "and the same a second time");
    }

    @Test
    void whoIsOnAPillarInTheHouseCanLeaveAfterTheDoorsAreIn() {
        assertTrue(rooms.leadsOut(HALL));
        assertTrue(rooms.leadsOut(HALL.offset(0, 2, 0)), "Two blocks of a pillar are under these feet");
        assertTrue(rooms.leadsOut(CHAMBER), "By way of the hall");
        assertFalse(rooms.leadsOut(HALL.offset(0, 4, 0)), "The roof is no room");
        assertFalse(new DoorRooms(ground(), List.of(FRONT), DoorRoomsTest::within).leadsOut(CHAMBER), "An iron door is not among the doors");
    }

    @Test
    void aDoorThatAMateIsWalkingThroughIsNoWayOut() {
        Predicate<Cell> open = Set.of(FRONT.foot(), INNER.foot())::contains;
        assertNull(rooms.toward(HALL, null, DoorRooms.lasting(open, Set.of()), c -> false), "It stands open for good");
        var out = new Way(FRONT.foot(), IN.to(), IN.from());
        assertEquals(out, rooms.toward(HALL, null, DoorRooms.lasting(open, Set.of(FRONT.foot())), c -> false));
        assertEquals(out, rooms.toward(CHAMBER, null, DoorRooms.lasting(open, Set.of(FRONT.foot())), c -> false), "Also from the room behind");
        assertNull(rooms.toward(HALL, null, DoorRooms.lasting(open, Set.of(INNER.foot())), c -> false), "Another door does not matter");
        assertNull(rooms.toward(YARD, null, DoorRooms.lasting(open, Set.of(FRONT.foot())), c -> false), "Nor to those who are outside");
    }

    @Test
    void oneDoorAfterTheOther() {
        assertEquals(IN, way(YARD, CHAMBER));
        assertEquals(new Way(INNER.foot(), new Cell(3, 1, 3), new Cell(5, 1, 3)), way(HALL, CHAMBER));
        assertEquals(new Way(INNER.foot(), new Cell(5, 1, 3), new Cell(3, 1, 3)), way(CHAMBER, null));
    }

    @Test
    void nobodyTouchesADoorWithAnOpenWayIn() {
        assertNull(way(HALL, HALL.offset(1, 0, 0)), "The same room");
        assertNull(way(YARD, HALL, Set.of(FRONT.foot()), Set.of()), "The door is open");
        assertEquals(INNER.foot(), way(YARD, CHAMBER, Set.of(FRONT.foot()), Set.of()).door(), "Only the second one is shut");
    }

    @Test
    void ofTwoDoorsTheNearerOne() {
        var two = new DoorRooms(ground(), List.of(new Door(new Cell(1, 1, 1), 0, 1), FRONT), DoorRoomsTest::within);
        assertEquals(1, two.toward(new Cell(0, 0, -3), HALL, c -> false, c -> false).door().x());
        assertEquals(3, two.toward(YARD, HALL, c -> false, c -> false).door().x());
    }

    @Test
    void outByTheDoorOnTheSideOfTheErrand() {
        var two = new DoorRooms(ground(), List.of(new Door(new Cell(1, 1, 1), 0, 1), FRONT), DoorRoomsTest::within);
        assertEquals(1, two.toward(new Cell(2, 1, 3), new Cell(-6, 0, -1), c -> false, c -> false).door().x());
        assertEquals(3, two.toward(new Cell(2, 1, 3), new Cell(9, 0, -1), c -> false, c -> false).door().x());
    }

    @Test
    void whoeverWaitsStepsOffTheDoorstep() {
        var one = new DoorRooms(ground(), List.of(FRONT), DoorRoomsTest::within);
        int x = FRONT.foot().x(), z = FRONT.foot().z(), y = IN.from().y();
        assertTrue(one.doorstep(IN.from()));
        assertTrue(one.doorstep(new Cell(x, y, z - 2)), "Somebody behind them could not get to the door");
        assertTrue(one.doorstep(IN.to()));
        assertTrue(one.doorstep(FRONT.foot()), "Nobody gets past somebody in the opening itself");
        assertFalse(one.doorstep(new Cell(x + 1, y, z - 1)));
        assertFalse(one.doorstep(new Cell(x, y, z - 3)));
    }

    @Test
    void aDoorThatStaysShutIsLeftAlone() {
        assertNull(way(YARD, HALL, Set.of(), Set.of(FRONT.foot())));
        assertNull(way(YARD, CHAMBER, Set.of(), Set.of(INNER.foot())));
    }

    @Test
    void fromTheRoofNoDoorHelps() {
        assertNull(way(new Cell(2, 5, 3), HALL));
        assertNull(way(YARD, new Cell(2, 5, 3)), "Work on the roof is none of the room below");
        assertNull(new DoorRooms(ground(), List.of(), DoorRoomsTest::within).toward(YARD, HALL, c -> false, c -> false), "No door at all");
    }
}
