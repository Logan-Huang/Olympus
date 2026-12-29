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

    @Test void farFromHomeAPartOfALoadIsNoReasonToTurnRound() {
        // Four logs of twenty-four, 300 blocks out, and the first spot was felled already.
        assertTrue(Groves.onward(24, 4, 300, 400));
        assertTrue(Groves.onward(24, 0, 300, 1800), "as long as the way home takes");
        assertFalse(Groves.onward(24, 4, 300, 1801));
        assertTrue(Groves.onward(24, 12, 300, 900));
        assertFalse(Groves.onward(24, 12, 300, 901), "half a load does not wait for as long");
        assertFalse(Groves.onward(24, 19, 300, 0), "less than a tree is missing");
        assertFalse(Groves.onward(24, 4, 95, 0), "that close to home the next one goes");
    }

    @Test void theNextTreeDoesNotLeadFurtherAway() {
        assertTrue(Groves.onTheWay(60, 300, 300), "beside it");
        assertTrue(Groves.onTheWay(75, 375, 300), "a little further out");
        assertTrue(Groves.onTheWay(54, 140, 126), "the next tree of a row");
        assertFalse(Groves.onTheWay(200, 450, 300), "another trip would be as good");
        assertTrue(Groves.onTheWay(200, 100, 300), "on the way back");
    }

    @Test void farOutSomebodyLooksForAnotherTreeThatNobodyKnows() {
        assertTrue(Groves.ranges(45, 4, 87, 100));
        assertFalse(Groves.ranges(45, 4, 87, 262), "by now it is better to go home");
        assertFalse(Groves.ranges(45, 4, 60, 0), "close to home the crew knows its trees");
        assertFalse(Groves.ranges(45, 0, 87, 0), "a bare spot is left at once");
        assertFalse(Groves.ranges(6, 4, 300, 0), "less than a tree is missing");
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

    @Test void afterABareGroveTheSearchIsShort() {
        assertEquals(600, Groves.after(0, 1200));
        assertEquals(900, Groves.after(900, 1200), "it never gets longer again");
        assertEquals(1800, Groves.after(200, 2400), "twice as far, and the same rest");
    }

    @Test void aWayThatLeadsNowhereSaysNothingAboutTheTrees() {
        assertTrue(Groves.astray(1300, 900, 1200));
        assertFalse(Groves.astray(1300, 0, 1200), "it looked about all that time");
        assertFalse(Groves.astray(2400, 900, 1200), "it looked long enough all the same");
        assertFalse(Groves.astray(900, 900, 1200), "it was not given up");
    }

    @Test void fourOfSixIsALoad() {
        assertFalse(Groves.another(6, 4, 0, 1));
        // A bare spot closes no more than its own trees.
        assertTrue(Groves.same(10, 12));
        assertFalse(Groves.same(40, 40));
    }
}
