package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class HomeWaitTest {
    private final HomeWait waits = new HomeWait();

    @Test void oneOfTheCrewGoesAfterALongWaitAndNotAll() {
        int went = 0;
        // Six builders who ask every 100 ticks each.
        for (int now = 0; now <= HomeWait.LONG; now += 100) for (int who = 0; who < 6; who++) if (waits.goes("oak_log", 9, now + who, now + who)) went++;
        assertEquals(1, went);
        assertFalse(waits.goes("oak_log", 9, HomeWait.LONG + 100, HomeWait.LONG + 100), "the time begins anew");
    }

    @Test void aWaitThatEndedByItselfDoesNotCount() {
        assertFalse(waits.goes("glass", 9, 0, 0));
        assertFalse(waits.goes("glass", 9, 200, 200));
        assertFalse(waits.goes("glass", 9, 200 + HomeWait.GAP + 400, 200 + HomeWait.GAP + 400), "somebody had laid some meanwhile");
    }

    @Test void whoeverIsOnTheWayEndsIt() {
        for (int now = 0; now < HomeWait.LONG; now += 100) assertFalse(waits.goes("glass", 9, now, now));
        waits.over("glass");
        assertFalse(waits.goes("glass", 9, HomeWait.LONG, HomeWait.LONG));
        assertFalse(waits.goes("oak_log", 9, HomeWait.LONG, HomeWait.LONG), "each kind has its own time");
    }

    /** The one with the boards is up on a pillar. After 400 ticks nobody waits for that one any more, and 200 later somebody goes home. */
    @Test void theTimeForAMateCounts() {
        assertFalse(waits.goes("oak_door", 9, 0, SupplyPlan.PATIENCE + 1));
        assertFalse(waits.goes("oak_door", 9, 0, SupplyPlan.PATIENCE + 101));
        assertTrue(waits.goes("oak_door", 9, 0, HomeWait.LONG));
        assertFalse(waits.goes("oak_door", 9, 0, HomeWait.LONG + 100), "one is enough");
    }

    /** Eleven panes at the site for the last ones, and somebody lays them one after the other. */
    @Test void nobodyGoesWhileTheWallGetsPiecesOfTheKind() {
        for (int now = 0, left = 11; left > 5; now += 200, left--) assertFalse(waits.goes("glass", left, now, now));
        // Then nothing goes in any more.
        for (int now = 1200; now < 1000 + HomeWait.LONG; now += 100) assertFalse(waits.goes("glass", 6, now, now));
        assertTrue(waits.goes("glass", 6, 1000 + HomeWait.LONG, 1000 + HomeWait.LONG), "whoever has them does not come");
    }
}
