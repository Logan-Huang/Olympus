package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class DarkCellsTest {
    /** Four boards are missing over the windows, ten are in the packs, and nobody has looked into the room with its floor of 77 yet. */
    @Test void aFloorThatNobodyHasSeenIsLookedAtBeforeAnybodySawsBoardsForIt() {
        assertTrue(DarkCells.first(4, 77, 10));
        assertTrue(DarkCells.first(4, 7, 10));
        assertFalse(DarkCells.first(4, 6, 10), "the packs pay for all of it");
        assertFalse(DarkCells.first(4, 0, 10));
    }

    @Test void whatIsMissingInPlainViewIsMadeWithoutALook() {
        assertFalse(DarkCells.first(11, 77, 10));
        assertFalse(DarkCells.first(1, 77, 0));
    }

    @Test void withNothingOpenInViewItGoesByTheDarkOnes() {
        assertTrue(DarkCells.first(0, 1, 0));
        assertTrue(DarkCells.first(0, 11, 10));
        assertFalse(DarkCells.first(0, 10, 10));
    }
}
