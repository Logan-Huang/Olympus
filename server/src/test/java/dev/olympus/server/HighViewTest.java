package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class HighViewTest {
    /** Like the cottage: seven by seven, a floor at zero, walls up to four, a flat roof at five and a doorway in the middle of the front. */
    private static boolean cottage(Cell c) {
        if (c.x() < 0 || c.z() < 0 || c.x() > 6 || c.z() > 6 || c.y() < 0 || c.y() > 5) return false;
        if (c.y() == 0 || c.y() == 5) return true;
        return (c.x() == 0 || c.x() == 6 || c.z() == 0 || c.z() == 6) && !(c.z() == 0 && c.x() == 3 && c.y() <= 2);
    }

    private static final Cell ROOF = new Cell(3, 5, 2);

    /** The block that a crew counted as missing for 4,900 ticks. */
    @Test void theMiddleOfAFlatRoofShowsFromTheRoomAndNotFromTheYard() {
        for (int x = -6; x < 13; x++) for (int z = -6; z < 13; z++) {
            boolean room = x > 0 && x < 6 && z > 0 && z < 6;
            if (!room && x >= 0 && x <= 6 && z >= 0 && z <= 6) continue;
            assertEquals(room, HighView.shows(new Cell(x, room ? 1 : 0, z), ROOF, HighViewTest::cottage), x + "," + z);
        }
    }

    @Test void itShowsFromAPillarAsHighAsTheRoof() {
        assertTrue(HighView.shows(new Cell(3, 5, -1), ROOF, HighViewTest::cottage));
        assertTrue(HighView.shows(new Cell(3, 6, -1), ROOF, HighViewTest::cottage));
        assertFalse(HighView.shows(new Cell(3, 3, -1), ROOF, HighViewTest::cottage));
    }

    @Test void theRimShowsFromTheYardOnItsSideAndNotFromAfar() {
        var rim = new Cell(3, 5, 0);
        assertTrue(HighView.shows(new Cell(3, 0, -3), rim, HighViewTest::cottage));
        assertFalse(HighView.shows(new Cell(3, 0, 9), rim, HighViewTest::cottage));
        assertFalse(HighView.shows(new Cell(3, 0, -20), rim, HighViewTest::cottage));
    }

    /** The floor in the corner behind the post of the doorway. */
    @Test void aFloorShowsFromTheRoomAboveIt() {
        assertTrue(HighView.shows(new Cell(4, 1, 4), new Cell(1, 0, 1), HighViewTest::cottage));
        assertTrue(HighView.shows(new Cell(1, 1, 1), new Cell(1, 0, 1), HighViewTest::cottage));
        assertFalse(HighView.shows(new Cell(-2, 0, 1), new Cell(1, 0, 1), HighViewTest::cottage));
    }

    @Test void theSecondPlaceIsSomewhereElse() {
        var places = new ArrayList<Cell>();
        places.add(new Cell(3, 0, -3));
        for (int x = 1; x < 6; x++) for (int z = 1; z < 6; z++) places.add(new Cell(x, 1, z));
        var view = new HighView(ROOF, places, HighViewTest::cottage);
        // One place a call, and the yard shows nothing.
        assertNull(view.next(1));
        assertEquals(new Cell(1, 1, 1), view.next(1));
        assertEquals(new Cell(1, 1, 4), view.next(100));
        assertFalse(view.over());
        while (!view.over()) view.next(8);
        assertNull(view.next(100));
    }
}
