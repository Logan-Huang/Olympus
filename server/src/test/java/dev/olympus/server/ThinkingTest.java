package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThinkingTest {
    @Test void oneAloneGetsAllItWants() {
        var thinking = new Thinking();
        for (int now = 5; now < 9; now++) assertEquals(9, thinking.share(now, 9));
    }

    @Test void aCrewSharesOneTick() {
        var thinking = new Thinking();
        for (int now = 0; now < 5; now++) {
            int all = 0;
            for (int i = 0; i < 25; i++) {
                int share = thinking.share(now, 9);
                assertTrue(share >= 1);
                all += share;
            }
            // The first tick does not know yet how many will ask.
            assertTrue(all <= (now == 0 ? 3 * Thinking.TOGETHER : Thinking.TOGETHER), now + ": " + all);
        }
        assertEquals(9, thinking.share(7, 9));
    }

    @Test void onlySoManyLookFarAndTheRestInTheNextTick() {
        var thinking = new Thinking();
        for (int now = 0; now < 3; now++) {
            int looks = 0;
            for (int i = 0; i < 25; i++) if (thinking.far(now)) looks++;
            assertEquals(Thinking.FAR, looks);
        }
    }
}
