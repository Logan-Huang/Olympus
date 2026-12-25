package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComeOutTest {
    private final ComeOut out = new ComeOut();
    private int looks;

    private boolean waits(int now, boolean inside) {
        return out.waits(now, () -> {
            looks++;
            return inside;
        });
    }

    @Test
    void anEmptyHouseIsFinishedAtOnce() { assertFalse(waits(500, false)); }

    @Test
    void itWaitsForAMateInsideAndNotLonger() {
        assertTrue(waits(500, true));
        assertTrue(waits(509, false), "The next look comes after ten ticks");
        assertFalse(waits(510, false), "The mate is out");
    }

    @Test
    void theCrewIsGoneOverOnceInTenTicks() {
        for (int now = 0; now < 100; now++) waits(now, true);
        assertEquals(10, looks);
    }

    @Test
    void itEndsWithOneWhoCannotGetOut() {
        for (int now = 0; now < ComeOut.PATIENCE; now++) assertTrue(waits(now, true), "at " + now);
        assertFalse(waits(ComeOut.PATIENCE, true));
        assertFalse(waits(ComeOut.PATIENCE + 200, true), "It does not begin again with the same one");
    }

    @Test
    void whoeverIsShutInLaterGetsTheWholeTime() {
        waits(0, true);
        waits(10, false);
        assertTrue(waits(2000, true));
    }
}
