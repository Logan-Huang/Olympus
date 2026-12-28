package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ShelfDescentTest {
    @Test
    void stepsOffTheHouseAgainWithTheBruisesOfTheLastTime() {
        // Seven blocks down with eighteen health and seventeen food, which heals nobody.
        assertTrue(ShelfDescent.bears(18, 17, 4, 7, StuckUp.LEFT));
        assertTrue(ShelfDescent.bears(16, 17, 4, 7, StuckUp.LEFT));
        assertTrue(ShelfDescent.bears(18, 17, 6, 9, StuckUp.LEFT));
    }

    @Test
    void aBuilderStepsOffOnlyWhenItHealsAgainByItself() {
        assertTrue(ShelfDescent.leaps(16, 18, false, 0));
        assertFalse(ShelfDescent.leaps(15, 20, false, 0));
        assertFalse(ShelfDescent.leaps(20, 17, false, 0), "that heals nobody");
        assertFalse(ShelfDescent.leaps(20, 20, true, 0), "a monster in sight");
        // The deepest one from the least health leaves twelve.
        assertTrue(ShelfDescent.bears(ShelfDescent.SOUND, ShelfDescent.FED, ShelfDescent.LEAP - 3, ShelfDescent.LEAP, StuckUp.LEFT));
    }

    /** Artemis on the lower half of a stair at the eaves with the last three logs, seven and a half blocks over the yard. */
    @Test
    void theLowerHalfOfAStairCountsAsAWholeBlockMore() {
        assertEquals(8, ShelfDescent.fall(-43.5, -51));
        assertEquals(7, ShelfDescent.fall(-44, -51));
        int fall = ShelfDescent.fall(-43.5, -51);
        assertTrue(ShelfDescent.bears(20, 20, fall - 3, fall, StuckUp.LEFT));
        assertTrue(ShelfDescent.bears(17, 20, fall - 3, fall, StuckUp.LEFT));
        assertFalse(ShelfDescent.bears(16, 20, fall - 3, fall, StuckUp.LEFT), "that leaves eleven");
    }

    /** Athena on an eave eight blocks over the yard, with the last two logs and no earth, for 3,400 ticks. */
    @Test
    void anEaveOneBlockTooHighIsNoPlaceForGood() {
        assertEquals(7, ShelfDescent.deepest(0, false));
        assertEquals(7, ShelfDescent.deepest(StuckUp.PATIENCE - 1, false), "there may be another way");
        assertEquals(9, ShelfDescent.deepest(StuckUp.PATIENCE, false));
        assertEquals(7, ShelfDescent.deepest(StuckUp.MINUTE, true), "a mate is bringing earth");
        assertTrue(ShelfDescent.bears(20, 20, 5, 8, ShelfDescent.left(8, StuckUp.PATIENCE)));
        assertTrue(ShelfDescent.bears(18, 20, 6, 9, ShelfDescent.left(9, StuckUp.PATIENCE)));
        // After a minute seven will do for the usual drops, but not for these.
        assertFalse(ShelfDescent.bears(16, 20, 5, 8, ShelfDescent.left(8, StuckUp.MINUTE)), "nobody goes hurt");
        assertTrue(ShelfDescent.bears(12, 20, 4, 7, ShelfDescent.left(7, StuckUp.MINUTE)));
    }

    /** Eight tries from the high half of an eave stair ended on its low half, seven blocks up, as if that were the yard. */
    @Test
    void theLowHalfOfTheStairIsNoFallYet() {
        assertTrue(ShelfDescent.steps(.5, true));
        assertTrue(ShelfDescent.steps(.2, true), "on the way there");
        assertFalse(ShelfDescent.steps(0, true), "still on the high half");
        assertFalse(ShelfDescent.steps(.7, true), "past the low half, so over the edge");
        assertFalse(ShelfDescent.steps(8, true));
        assertFalse(ShelfDescent.steps(.5, false), "a shelf or a crown has no stairs");
    }

    @Test
    void keepsEnoughHealthForWhatComesNext() {
        assertFalse(ShelfDescent.bears(15, 17, 4, 7, StuckUp.LEFT));
        assertFalse(ShelfDescent.bears(17, 20, 6, 9, StuckUp.LEFT));
        assertTrue(ShelfDescent.bears(13, 20, 1, 4, StuckUp.LEFT));
        assertFalse(ShelfDescent.bears(20, 11, 4, 7, StuckUp.LEFT), "hungry, so it would not heal below either");
        assertFalse(ShelfDescent.bears(20, 20, 8, 7, StuckUp.LEFT), "a fall that costs more than usual");
    }
}
