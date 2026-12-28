package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class SmallOrderTest {
    @Test void aLargeTreeIsWelcomeForALongLoadOnly() {
        assertTrue(SmallOrder.picky(6, 0));
        assertTrue(SmallOrder.picky(18, 12));
        assertFalse(SmallOrder.picky(18, 5));
        assertTrue(SmallOrder.picky(16, 5), "the lodge of the 26th: 28 logs came home, 3,300 ticks after it had left");
        assertFalse(SmallOrder.picky(24, 5, true));
        assertTrue(SmallOrder.picky(24, 0, false), "by hand it is nobody's first choice");
    }

    @Test void fiveOfSixGoHomeAndNoneOfSixDoesNot() {
        assertTrue(SmallOrder.enough(6, 5));
        assertTrue(SmallOrder.enough(18, 14));
        assertFalse(SmallOrder.enough(6, 0));
        assertFalse(SmallOrder.enough(6, 2));
        assertFalse(SmallOrder.enough(18, 9));
        assertFalse(SmallOrder.enough(16, 8));
    }

    @Test void twoTreesInThePackLeaveTheLargeOneToSomebodyElse() {
        assertFalse(SmallOrder.laden(11));
        assertTrue(SmallOrder.laden(15), "the lodge of the 25th: fifteen of 24, and 2,000 ticks more for the oak");
    }

    @Test void whoeverIsCalledLeavesTheRestOfALargeTreeForLater() {
        assertTrue(SmallOrder.hurries(true, false, 18, 10), "the lodge of the 26th: 18 logs in the pack, ten free cells and none at the site");
        assertTrue(SmallOrder.hurries(true, false, 4, 3));
        assertFalse(SmallOrder.hurries(true, false, 4, 10), "not for less than two trees");
        assertTrue(SmallOrder.hurries(true, false, 12, 30));
        assertFalse(SmallOrder.hurries(true, false, 18, 0), "the site has logs for all free cells");
        assertFalse(SmallOrder.hurries(true, false, 18, -14), "somebody else is on the way down with enough");
        assertTrue(SmallOrder.hurries(true, true, 48, 0), "the lodge r6-n51a: 48 of 30, called, and nobody lacked one at that moment");
        assertFalse(SmallOrder.hurries(false, true, 48, 0), "nobody has called");
        assertTrue(SmallOrder.hurries(false, true, 24, 6));
        assertFalse(SmallOrder.hurries(false, true, 24, 5), "nobody has called, and less than a tree is missing");
        assertFalse(SmallOrder.hurries(false, false, 18, 20));
    }

    @Test void theLastLogsOfATreeComeDownBeforeTheWayHome() {
        assertFalse(SmallOrder.leaves(3));
        assertTrue(SmallOrder.leaves(4));
        assertFalse(SmallOrder.leaves(2, false));
        assertTrue(SmallOrder.leaves(2, true), "the lodge r6-n51a: two on a limb, eleven blocks up");
        assertFalse(SmallOrder.leaves(0, true));
        assertTrue(SmallOrder.leaves(4, false));
    }

    @Test void nobodyStaysAtTheTreesForEver() {
        assertFalse(SmallOrder.late(1400, 20, 24));
        assertTrue(SmallOrder.late(1600, 4, 12));
        assertFalse(SmallOrder.late(1600, 0, 12), "with nothing in the pack the search has its own limit");
        assertFalse(SmallOrder.late(2300, 17, 24), "a load of 24 takes that long");
        assertTrue(SmallOrder.late(2500, 17, 24));
    }

    @Test void aLimbBelongsToTheTreeUnderIt() {
        assertTrue(SmallOrder.limb(-3, 6, 2));
        assertFalse(SmallOrder.limb(-7, 6, 2));
        assertFalse(SmallOrder.limb(0, 0, 1));
        assertFalse(SmallOrder.limb(2, 40, 2));
    }
}
