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

    @Test void aLostLogDoesNotEndTheLoadInAFullWood() {
        assertTrue(Groves.same(48, 4, 0, false, 0));
        assertFalse(Groves.same(48, 4, 0, true, 0), "no tree is left here");
        assertFalse(Groves.same(48, 4, 4, false, 0), "the last look at these trees gave nothing");
        assertFalse(Groves.same(48, 45, 38, false, 0), "less than a tree is missing");
        assertFalse(Groves.same(48, 20, 14, false, Groves.SPILLS));
    }

    @Test void theNextGroveIsNeitherTheSameOneNorOnTheHorizon() {
        assertFalse(Groves.next(10, 12));
        assertTrue(Groves.next(20, 20));
        assertTrue(Groves.next(-40, 5));
        assertFalse(Groves.next(40, 40));
    }

    @Test void fourOfSixIsALoad() {
        assertFalse(Groves.another(6, 4, 0, 1));
        // A bare spot closes no more than its own trees.
        assertTrue(Groves.same(10, 12));
        assertFalse(Groves.same(40, 40));
    }
}
