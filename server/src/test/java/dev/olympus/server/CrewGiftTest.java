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

    @Test void afterTheWayRoundTheHouseTheWaitCountsAnew() {
        var approach = new CrewGift.Approach();
        assertFalse(approach.stalled(5, 0));
        // Out of the door on the far side and round, forty blocks and never nearer than those five.
        approach.again(300);
        assertFalse(approach.stalled(6, 301));
        assertFalse(approach.stalled(6, 301 + CrewGift.Approach.STALL));
        assertTrue(approach.stalled(6, 302 + CrewGift.Approach.STALL));
    }

    @Test void nobodyStandsForLongBeforeTheOtherOneStirs() {
        assertEquals(60, CrewGift.patience(false, false));
        // On its way down from the roof.
        assertEquals(300, CrewGift.patience(true, false));
        assertEquals(900, CrewGift.patience(true, true));
        assertTrue(CrewGift.early(false, 61));
        assertTrue(CrewGift.early(true, 17), "the wall waits for that one, and another one is asked at once");
        assertFalse(CrewGift.early(true, 61));
        // The three who are asked in a row cost no more than the one did.
        assertTrue((1 + CrewGift.IGNORED) * CrewGift.HEARD < CrewGift.OPEN);
    }

    @Test void whoeverIsOnItsWayTurnsRoundForSomebodyClose() {
        int rested = CrewGift.AGAIN;
        assertTrue(CrewGift.turns(20, 0, rested));
        // Forty blocks back for somebody, with ten left to its own work, and the other way round.
        assertFalse(CrewGift.turns(40, 10, rested));
        assertTrue(CrewGift.turns(40, 41, rested));
        // Whoever looks for earth may do so for sixteen hundred ticks more. The last brick of a lodge was in such a pack, forty blocks away.
        assertTrue(CrewGift.turns(40, -1, rested));
        // Two who ask in turn would keep it walking to and fro.
        assertFalse(CrewGift.turns(5, 60, rested - 1));
        assertFalse(CrewGift.turns(5, -1, rested - 1));
    }
}
