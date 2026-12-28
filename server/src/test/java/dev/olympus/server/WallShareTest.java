package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WallShareTest {
    @Test void oneBuilderWithAllTheBoardsGivesSomeOfThemAway() {
        assertTrue(WallShare.goes(41, 1));
        assertEquals(21, WallShare.part(41, 1));
        assertTrue(WallShare.goes(41, 4));
        assertFalse(WallShare.goes(41, 6), "enough hands for all of it");
    }

    @Test void nobodyAsksForWhatIsLaidInAMoment() {
        assertFalse(WallShare.goes(8, 1));
        assertTrue(WallShare.goes(9, 1));
        assertFalse(WallShare.goes(20, 0), "nobody has any");
    }

    @Test void whoeverHasMostOfItGivesHalfToAMateBesideIt() {
        assertFalse(WallShare.goes(28, 7), "enough hands by their number");
        assertTrue(WallShare.halves(54, 28, 7));
        assertTrue(WallShare.halves(27, 28, 8), "what is left of it once more");
        assertTrue(WallShare.halves(17, 14, 5), "panes out of the furnaces in one hand");
        assertFalse(WallShare.halves(8, 28, 7), "it lays those itself");
        assertFalse(WallShare.halves(54, 7, 1), "less than one builder's work");
        assertFalse(WallShare.halves(54, 13, 7));
        assertFalse(WallShare.halves(0, 28, 7), "nobody beside it has any");
    }

    /** 22 stairs for fourteen free cells of a lodge, all with one who was laying boards. */
    @Test void aWholeLoadInOnePackIsNotTheWorkOfOne() {
        assertTrue(WallShare.alone(22, 0, 0, 14, 0));
        assertTrue(WallShare.alone(19, 1, 1, 12, 0), "one or two of it are no second load");
        assertFalse(WallShare.alone(11, 11, 11, 14, 0), "shared out already");
        assertFalse(WallShare.alone(8, 0, 0, 14, 0), "it lays those itself");
        assertTrue(WallShare.alone(21, 0, 0, 7, 0), "the logs of another lodge");
        assertFalse(WallShare.alone(22, 0, 0, 3, 0), "hardly any cell is free yet");
    }

    /** Hades had 84 boards for 25 free cells, one had twelve and another one three. */
    @Test void smallPacksThatDoNotCoverTheFreeCellsAreNoSecondLoad() {
        assertTrue(WallShare.alone(84, 12, 15, 25, 0));
        assertFalse(WallShare.alone(90, 14, 29, 20, 0), "the others have enough for all that is free");
        assertFalse(WallShare.alone(32, 32, 32, 40, 0), "both have a load, and each of them gives when somebody beside it asks");
        assertFalse(WallShare.alone(24, 12, 12, 25, 0));
        assertFalse(WallShare.alone(84, 12, 15, 3, 0), "hardly any cell is free");
    }

    @Test void theFirstOneWhoAsksGetsHalfOfTheOnlyLoad() {
        assertTrue(WallShare.alone(56, 0, 0, 3, 3), "a whole load for a few cells with more on top of them");
        assertFalse(WallShare.alone(56, 0, 0, 3, 0), "all of them in reach");
        assertEquals(28, WallShare.gift(5, 28, true));
        assertEquals(5, WallShare.gift(5, 28, false));
        assertEquals(3, WallShare.gift(5, 3, false));
        assertEquals(64, WallShare.gift(5, 90, true), "one stack");
    }

    /** Hades had seventeen boards for seven cells and four panes for three, on four sides of the house. */
    @Test void amongTheLastBlocksAFewAreEnough() {
        assertTrue(WallShare.alone(4, 0, 0, 3, 10));
        assertFalse(WallShare.alone(4, 0, 0, 3, 4), "it lays those itself");
        assertFalse(WallShare.alone(4, 1, 1, 3, 10), "somebody else can go");
        assertFalse(WallShare.alone(1, 0, 0, 3, 10), "no half of one");
        assertFalse(WallShare.alone(4, 0, 0, 1, 10), "one cell is one way");
    }

    @Test void theHolderDoesNotComeDownForIt() {
        assertTrue(WallShare.near(7.5, 1));
        assertFalse(WallShare.near(7.5, 5));
        assertFalse(WallShare.near(9, 0));
    }

    @Test void aGiftGoesOverTheRoofAndNotThroughTheYard() {
        assertTrue(WallShare.over(20, 9));
        assertFalse(WallShare.over(0, 9), "no way is known");
        assertFalse(WallShare.over(20, 0), "it leads through the yard");
        assertFalse(WallShare.over(WallShare.OVER + 1, 9));
    }

    @Test void theDonorLaysItsOwnFirstUnlessAWholeRowWaits() {
        assertTrue(WallShare.first(1, 1, true, 0));
        assertTrue(WallShare.first(3, 8, true, 0));
        assertFalse(WallShare.first(1, RowHold.LEAST, true, 0));
        assertFalse(WallShare.first(0, 1, true, 5), "it is on the way to something else");
        // Two logs in the middle of the work, and a mate close by who can go on with five.
        assertFalse(WallShare.first(2, 5, false, 0));
        // Fifteen other cells hang on the first of them.
        assertTrue(WallShare.first(2, 5, false, 15));
        assertTrue(WallShare.first(1, 8, true, 10));
    }

    /** Eight climbed down from a roof for slabs that lay in a pack on the same roof. */
    @Test void whoeverIsUpThereWithThePiecesIsAskedFromThere() {
        assertTrue(WallShare.bothUp(11, 12));
        assertTrue(WallShare.bothUp(8, 11));
        assertFalse(WallShare.bothUp(4, 12), "one at the eaves, one on the ridge");
        assertFalse(WallShare.bothUp(11, 1), "that one is in the yard");
        assertFalse(WallShare.bothUp(1, 1), "nobody has to climb there");
    }

    @Test void insideTheHouseOnlySomebodyAFewStepsAwayIsAskedFirst() {
        assertTrue(WallShare.beside(10));
        assertFalse(WallShare.beside(11));
        assertFalse(WallShare.beside(0), "no known way");
        assertFalse(WallShare.beside(-1));
    }

    /** At a lodge of the 26th twelve stairs were at the trees for 3,778 ticks. */
    @Test void piecesThatTheHouseMissesDoNotGoAlongToTheTrees() {
        assertTrue(WallShare.along(12, 36, 8, 0));
        assertFalse(WallShare.along(4, 36, 8, 0), "four of them are worth no change");
        assertFalse(WallShare.along(12, 0, 0, 0), "the house has all of them");
        assertFalse(WallShare.along(12, 20, 16, 0), "the others here have enough but for four");
        // A bench and tools are made of twelve boards or three logs.
        assertFalse(WallShare.along(12, 600, 40, 1));
        assertTrue(WallShare.along(36, 330, 100, 1));
        assertFalse(WallShare.along(7, 250, 0, 4));
        assertTrue(WallShare.along(8, 250, 0, 4));
    }

    @Test void missesOnlyWhatFreeCellsTakeAndNobodyElseHas() {
        assertEquals(23, WallShare.missed(23, 84, 41), "every one of them");
        assertEquals(5, WallShare.missed(28, 30, 25));
        assertEquals(0, WallShare.missed(23, 20, 20), "the others have enough");
        assertEquals(0, WallShare.missed(23, 0, 0), "their turn has not come");
        assertEquals(0, WallShare.missed(0, 12, 0));
    }
}
