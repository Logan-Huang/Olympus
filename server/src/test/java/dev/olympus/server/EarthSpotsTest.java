package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EarthSpotsTest {
    private final EarthSpots spots = new EarthSpots();

    @Test void sendsABuilderToTheNearestEarth() {
        spots.dug(new Cell(20, 64, 0), 0);
        spots.dug(new Cell(8, 64, 0), 0);
        assertEquals(new Cell(8, 64, 0), spots.nearest(new Cell(0, 64, 0), at -> true));
        assertEquals(new Cell(20, 64, 0), spots.nearest(new Cell(0, 64, 0), at -> at.x() > 10));
        assertNull(spots.nearest(new Cell(0, 64, 0), at -> false));
    }

    @Test void aPlaceThatIsUsedUpIsNotOfferedAgain() {
        spots.dug(new Cell(8, 64, 0), 0);
        spots.bare(new Cell(9, 64, 1), 100);
        assertNull(spots.nearest(new Cell(0, 64, 0), at -> true));
        assertTrue(spots.isBare(new Cell(8, 64, 0), 101));
        assertFalse(spots.isBare(new Cell(14, 64, 1), 101), "far enough for another look");
        assertFalse(spots.isBare(new Cell(9, 70, 1), 101), "ground on another level is another place");
    }

    @Test void aSideOfTheSiteIsBareAtWhateverHeightSomebodyStoodThere() {
        spots.bare(new Cell(33, 68, 23), 100);
        assertFalse(spots.isBare(new Cell(33, 63, 21), 101), "the height of the yard, inside the hill");
        assertTrue(spots.isBareAt(33, 21, 101));
        assertFalse(spots.isBareAt(33, 7, 101), "the next side");
        assertFalse(spots.isBareAt(33, 21, 100 + EarthSpots.FORGET));
    }

    @Test void aBarePlaceDoesNotSpoilTheGoodOneBesideIt() {
        spots.dug(new Cell(8, 64, 0), 0);
        spots.bare(new Cell(11, 64, 0), 100);
        assertEquals(new Cell(8, 64, 0), spots.nearest(new Cell(0, 64, 0), at -> true));
    }

    @Test void aBarePlaceGetsAnotherLookLater() {
        spots.bare(new Cell(0, 64, 0), 100);
        assertTrue(spots.isBare(new Cell(0, 64, 0), 100 + EarthSpots.FORGET - 1));
        assertFalse(spots.isBare(new Cell(0, 64, 0), 100 + EarthSpots.FORGET));
    }

    @Test void aBlockThatDoesNotComeOutRestsForTheWholeCrew() {
        spots.refused(new Cell(3, 63, 0), 100);
        assertTrue(spots.isRefused(new Cell(3, 63, 0), 100 + EarthSpots.REST - 1));
        assertFalse(spots.isRefused(new Cell(3, 63, 0), 100 + EarthSpots.REST));
        assertFalse(spots.isRefused(new Cell(4, 63, 0), 101), "only that block");
        for (int i = 0; i < 500; i++) spots.refused(new Cell(i, 63, 9), 101);
        assertFalse(spots.isRefused(new Cell(3, 63, 0), 102), "the list stays short");
    }

    @Test void nobodyDigsInTheWayOutOfADoor() {
        spots.keep(at -> at.x() == 7);
        assertTrue(spots.isRefused(new Cell(7, 63, -4), 0));
        assertFalse(spots.isRefused(new Cell(9, 63, -4), 0));
    }

    @Test void theMemoryStaysSmallAndDropsTheOldest() {
        for (int i = 0; i < 500; i++) {
            spots.bare(new Cell(10 * i, 64, 1000), i);
            spots.dug(new Cell(10 * i, 64, 0), i);
        }
        assertFalse(spots.isBare(new Cell(0, 64, 1000), 500));
        assertTrue(spots.isBare(new Cell(4990, 64, 1000), 500));
        assertEquals(new Cell(10 * (500 - EarthSpots.KEPT), 64, 0), spots.nearest(new Cell(0, 64, 0), at -> true));
    }
}
