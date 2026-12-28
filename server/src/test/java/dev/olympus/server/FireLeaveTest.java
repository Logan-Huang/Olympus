package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FireLeaveTest {
    @Test void nobodyGoesForAFewStones() {
        assertFalse(FireLeave.takes(7, 0, false, true));
        assertTrue(FireLeave.takes(8, 0, false, true));
    }

    @Test void oneIsEnoughForTheRow() {
        assertFalse(FireLeave.takes(25, 1, false, true), "twenty-five furnaces with one each");
        assertTrue(FireLeave.takes(72, 1, false, true), "more than one pack of them");
        assertFalse(FireLeave.takes(72, 2, false, true));
        assertFalse(FireLeave.takes(3, 1, false, false), "the last ones, and somebody is on the way for them");
    }

    @Test void theWallThatStandsStillGetsEveryBrick() {
        assertTrue(FireLeave.takes(4, 0, true, true));
        assertFalse(FireLeave.takes(3, 0, true, true), "no brick comes of three");
        assertFalse(FireLeave.takes(4, 1, true, true), "somebody brings it already");
    }

    @Test void whoeverHasBricksForTheWallLaysThemFirst() {
        assertTrue(FireLeave.lays(8, 0));
        assertTrue(FireLeave.lays(76, 300));
        assertFalse(FireLeave.lays(7, 0), "a few go along on the next round");
        assertFalse(FireLeave.lays(76, 301), "nobody stands there for good with bricks that it finds no way with");
    }

    @Test void theLastOnesComeOut() { assertTrue(FireLeave.takes(3, 0, false, false)); }
}
