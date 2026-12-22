package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GradeOrderTest {
    @Test void aPostponedCutStaysInItsOwnLayer() {
        int[] layers = {126, 126, 126, 125, 125, 124};
        assertEquals(2, GradeOrder.layerEnd(0, layers.length, i -> layers[i]));
        assertEquals(2, GradeOrder.layerEnd(2, layers.length, i -> layers[i]));
        assertEquals(4, GradeOrder.layerEnd(3, layers.length, i -> layers[i]));
        assertEquals(5, GradeOrder.layerEnd(5, layers.length, i -> layers[i]));
    }

    @Test void theSameCellIsNotTriedAgainWhileOthersAreLeft() {
        double besideMe = GradeOrder.cost(1, 1), farCorner = GradeOrder.cost(40 * 40, 0);
        assertTrue(farCorner < besideMe);
        assertTrue(GradeOrder.cost(9, 1) < GradeOrder.cost(1, 2));
        assertTrue(GradeOrder.cost(1, 1) < GradeOrder.cost(4, 1));
    }
}
