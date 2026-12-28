package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClaimTimeTest {
    private static boolean ticks(ClaimTime claim, int block, int ticks, boolean still) {
        boolean over = false;
        for (int i = 0; i < ticks; i++) over = claim.over(block, still);
        return over;
    }

    @Test void whoeverStandsAboutLosesTheBlock() {
        var claim = new ClaimTime();
        // The first tick is the one in which it takes the block.
        assertFalse(ticks(claim, 7, ClaimTime.STANDS + 1, true));
        assertTrue(claim.over(7, true));
    }

    @Test void aLongWayIsNoStanding() {
        var claim = new ClaimTime();
        assertFalse(ticks(claim, 7, 1_000, false));
        // It stands twice in between, and that adds up.
        assertFalse(ticks(claim, 7, 60, true));
        assertFalse(ticks(claim, 7, 200, false));
        assertTrue(ticks(claim, 7, ClaimTime.STANDS - 59, true));
    }

    @Test void theNextBlockStartsAnew() {
        var claim = new ClaimTime();
        assertTrue(ticks(claim, 7, ClaimTime.STANDS + 2, true));
        assertFalse(claim.over(8, true));
        assertFalse(ticks(claim, -1, 1_000, true), "without a claim nothing runs out");
        assertFalse(ticks(claim, 7, ClaimTime.STANDS + 1, true), "taken again after somebody else gave it back");
    }
}
