package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class HolderFirstTest {
    @Test void aRowBesideTheHolderIsLaidFirst() {
        assertTrue(HolderFirst.stays(false, 9, 12, 27, 0), "fourteen stairs, nine cells beside it, and somebody at the other end of the house");
        assertTrue(HolderFirst.stays(false, 3, 6, 9, 0));
        assertFalse(HolderFirst.stays(false, 2, 3, 27, 0), "two cells are laid on the way back as well");
        assertFalse(HolderFirst.stays(false, 15, 15, 27, 0), "enough for two");
        assertFalse(HolderFirst.stays(false, 9, 12, 8, 0), "handed over in a moment");
    }

    @Test void nobodyIsCalledAwayFromACellThatWasLeftToIt() {
        assertTrue(HolderFirst.stays(true, 0, 3, 27, 0));
        assertFalse(HolderFirst.stays(true, 0, 3, 8, 0));
    }

    @Test void whoeverHasEverythingHandsOutWhileCellsAreOpenAllOverTheHouse() {
        assertFalse(HolderFirst.stays(false, 8, 30, 27, 0), "one has all the boards, eight of thirty cells are beside it");
        assertTrue(HolderFirst.stays(false, 8, 16, 27, 0));
        assertFalse(HolderFirst.stays(false, 8, 17, 27, 0));
        assertFalse(HolderFirst.stays(true, 0, 15, 27, 0), "one cell of so many keeps nobody waiting");
    }

    @Test void nobodyWaitsForGood() {
        assertTrue(HolderFirst.stays(true, 9, 12, 27, 300));
        assertFalse(HolderFirst.stays(true, 9, 12, 27, 301), "the last boards for corners all round the house");
    }

    @Test void besideIsWhatAFewStepsReach() {
        assertTrue(HolderFirst.beside(8, 4, -2));
        assertTrue(HolderFirst.beside(-3, -6, 8));
        assertFalse(HolderFirst.beside(9, 0, 0));
        assertFalse(HolderFirst.beside(0, 7, 0));
    }

    /** The one who asks has nothing in its pack yet. */
    @Test void theHolderGoesWhenItIsNoFartherThanTheOneWithoutAPiece() {
        double none = Double.NaN;
        assertEquals(1, NearestHand.of(16 + HolderFirst.HAND, new double[]{none, 16, 20}));
        assertEquals(1, NearestHand.of(16 + HolderFirst.HAND, new double[]{none, 18, none}));
        assertEquals(-1, NearestHand.of(16 + HolderFirst.HAND, new double[]{none, 19, none}));
    }
}
