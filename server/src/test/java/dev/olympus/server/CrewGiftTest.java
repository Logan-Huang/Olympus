package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CrewGiftTest {
    @Test void aDonorWhoComesNoCloserIsGivenUp() {
        var approach = new CrewGift.Approach();
        // Up and down the roof, always some twelve blocks above the other one.
        for (int now = 0; now <= CrewGift.Approach.STALL; now += 10) assertFalse(approach.stalled(12 + now % 3, now));
        assertTrue(approach.stalled(12, CrewGift.Approach.STALL + 1));
    }

    @Test void everyBlockLessBetweenThemStartsTheWaitAgain() {
        var approach = new CrewGift.Approach();
        int now = 40;
        for (double away = 20; away > 4; away -= 1, now += 150) assertFalse(approach.stalled(away, now));
        // Less than a block is no progress.
        assertFalse(approach.stalled(4.5, now));
        assertTrue(approach.stalled(4.5, now + CrewGift.Approach.STALL));
    }
}
