package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClickPaceTest {
    @Test void aBuilderWithEverythingInReachPlacesAtMostEverySecondTick() {
        var hand = new ClickPace();
        int clicks = 0, last = -100;
        for (int tick = 0; tick < 100; tick++) {
            if (!hand.ready(tick)) continue;
            assertTrue(tick - last >= 2);
            hand.clicked(tick);
            last = tick;
            clicks++;
        }
        assertEquals(50, clicks);
    }

    @Test void theFirstClickAndOneAfterAPauseDoNotWait() {
        var hand = new ClickPace();
        assertTrue(hand.ready(0));
        hand.clicked(7);
        assertFalse(hand.ready(8));
        assertTrue(hand.ready(9));
        assertTrue(hand.ready(500));
    }
}
