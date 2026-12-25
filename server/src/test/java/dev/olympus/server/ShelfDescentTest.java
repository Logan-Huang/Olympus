package dev.olympus.server;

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
    void keepsEnoughHealthForWhatComesNext() {
        assertFalse(ShelfDescent.bears(15, 17, 4, 7, StuckUp.LEFT));
        assertFalse(ShelfDescent.bears(17, 20, 6, 9, StuckUp.LEFT));
        assertTrue(ShelfDescent.bears(13, 20, 1, 4, StuckUp.LEFT));
        assertFalse(ShelfDescent.bears(20, 11, 4, 7, StuckUp.LEFT), "hungry, so it would not heal below either");
        assertFalse(ShelfDescent.bears(20, 20, 8, 7, StuckUp.LEFT), "a fall that costs more than usual");
    }
}
