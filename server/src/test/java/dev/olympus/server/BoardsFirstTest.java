package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BoardsFirstTest {
    @Test void whoComesHomeWithLogsSawsForTheFloor() {
        assertEquals(32, BoardsFirst.saws(129, 5, 3, 27, -80), "at a lodge of the 25th this one went to a furnace");
        assertEquals(20, BoardsFirst.saws(129, 5, 0, 5, -80), "all there is");
        assertEquals(16, BoardsFirst.saws(20, 8, 0, 27, -80), "a few more than the floor takes, for the next course");
        assertEquals(0, BoardsFirst.saws(129, 5, 0, 0, -80));
        assertEquals(0, BoardsFirst.saws(129, 40, 32, 19, -80), "those are laid first, and the posts take logs");
    }

    @Test void nobodySawsForBoardsThatAreHere() {
        assertEquals(0, BoardsFirst.saws(26, 150, 0, 27, -80));
        assertEquals(0, BoardsFirst.saws(10, 0, 0, 27, -80), "so few come out of the pack that lays them");
    }

    @Test void theLastPlacesGetBoardsFromLogsThatNoPostTakes() {
        assertEquals(12, BoardsFirst.last(9, 0, 0, 10, 7, 14), "nine places were free for 500 ticks, and ten logs lay in one pack");
        assertEquals(4, BoardsFirst.last(9, 0, 0, 1, 7, 14), "all there is");
        assertEquals(0, BoardsFirst.last(9, 0, 0, 10, -80, 200), "in the middle of a house the posts take every log");
        assertEquals(0, BoardsFirst.last(9, 9, 0, 10, 7, 14), "somebody else has sawed them");
        assertEquals(4, BoardsFirst.last(9, 0, 0, 10, 7, 3), "no more than the house takes");
        assertEquals(0, BoardsFirst.last(20, 0, 0, 10, 7, 40), "that is for the rule above");
    }

    /** From tick 6,800 to 7,200 of a lodge neither rule answered: too many places for the one, too few boards missing for the other. */
    @Test void aFewMissingBoardsAreSawnHoweverManyPlacesAreFree() {
        assertEquals(12, BoardsFirst.last(16, 7, 0, 24, 56, 40));
        assertEquals(4, BoardsFirst.last(14, 10, 0, 35, 56, 40));
        assertEquals(0, BoardsFirst.last(41, 38, 0, 20, -13, 200), "the posts take every log");
        assertEquals(0, BoardsFirst.last(24, 14, 14, 24, 56, 40), "its own go first");
    }

    @Test void outOfLogsThatNoPostTakesComesEnoughForSeveral() {
        assertEquals(45, BoardsFirst.saws(58, 13, 1, 51, 73), "32 of them kept one busy, and eleven looked for other work");
        assertEquals(64, BoardsFirst.saws(129, 5, 0, 51, 73));
        assertEquals(32, BoardsFirst.saws(58, 13, 1, 51, 5), "the posts need the rest");
    }

    @Test void whoeverHasSpareLogsLaysBesideTheOnlyPackOfBoards() {
        assertEquals(8, BoardsFirst.joins(14, 1, 5, 22), "at r3-n58a this one waited 300 ticks for the 28 boards of a mate");
        assertEquals(8, BoardsFirst.joins(14, 2, 3, 20), "the next one takes its share as well");
        assertEquals(4, BoardsFirst.joins(14, 1, 1, 22), "all there is");
        assertEquals(0, BoardsFirst.joins(2, 2, 5, 22), "each of the places has somebody");
        assertEquals(0, BoardsFirst.joins(14, 1, 5, 0), "the posts take every log");
        assertEquals(0, BoardsFirst.joins(14, 1, 5, -80));
        assertEquals(4, BoardsFirst.joins(14, 1, 5, 1), "the rest of them goes into the wall whole");
    }

    @Test void aDarkFurnaceWaitsForTheBoardsInThePackAndNoLonger() {
        assertTrue(BoardsFirst.lays(129, 32));
        assertFalse(BoardsFirst.lays(129, 3));
        assertFalse(BoardsFirst.lays(8, 32));
    }

    @Test void anOpenFloorGetsTheWoodThatNoFurnaceBurnsSoon() {
        assertEquals(24, BoardsFirst.fires(129, 280, 3), "wood for 280 pieces was kept, and two furnaces stood");
        assertEquals(5, BoardsFirst.fires(129, 5, 3));
        assertEquals(0, BoardsFirst.fires(129, 280, 0));
        assertEquals(280, BoardsFirst.fires(10, 280, 3), "with the floor laid the fire keeps its wood as before");
    }
}
