package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GrovesTest {
    @Test void freshReceiptsRenewTheRetryBudgetButRepeatedLossesStop() {
        var misses = new Groves.Misses();
        for (int tree = 0; tree < 8; tree++) {
            assertTrue(misses.retry(false, 5));
            misses.rescan(tree * 5, tree * 5 + 5);
        }
        assertTrue(misses.retry(false, 5));
        misses.rescan(40, 40);
        assertTrue(misses.retry(false, 5));
        misses.rescan(40, 39);
        assertFalse(misses.retry(false, 5));
        // Finish a standing trunk or dismantle its paid steps within the original allowance.
        for (int i = 4; i <= 7; i++) assertTrue(misses.retry(true, 8));
        assertFalse(misses.retry(true, 8));
    }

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
