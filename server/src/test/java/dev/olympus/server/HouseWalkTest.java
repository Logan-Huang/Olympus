package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HouseWalkTest {
    /** In the depot of the full houses everybody served one box from the cell diagonally behind the door, and it stayed open 18 to 28 times a house. */
    @Test void nobodyWorksRightBesideADoor() {
        var door = new Cell(138, 72, 137);
        assertTrue(HouseWalk.beside(new Cell(138, 72, 138), door::equals));
        assertTrue(HouseWalk.beside(new Cell(137, 72, 138), door::equals));
        assertFalse(HouseWalk.beside(new Cell(137, 72, 139), door::equals));
        assertFalse(HouseWalk.beside(new Cell(136, 72, 138), door::equals));
        assertFalse(HouseWalk.beside(new Cell(138, 73, 138), door::equals));
    }
}
