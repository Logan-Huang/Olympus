package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GrovesTest {
    @Test void aHalfLoadGoesOnToTheNextGrove() {
        // Thirty-two ordered, twenty-one felled, and no free trunk left around.
        assertTrue(Groves.another(32, 21, 0, 1));
        // Less than a tree is missing: home.
        assertFalse(Groves.another(26, 21, 0, 1));
        assertFalse(Groves.another(12, 14, 0, 1));
        // The last grove gave nothing, so nobody goes on from there to a third one.
        assertFalse(Groves.another(48, 21, 21, 2));
        assertFalse(Groves.another(48, 21, 14, Groves.MOST));
    }

    @Test void theNextGroveIsNeitherTheSameOneNorOnTheHorizon() {
        assertFalse(Groves.next(10, 12));
        assertTrue(Groves.next(20, 20));
        assertTrue(Groves.next(-40, 5));
        assertFalse(Groves.next(40, 40));
    }
}
