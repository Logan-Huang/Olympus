package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MusterTest {
    @Test void whoOnlyWaitsForItsTurnLacksNothing() {
        assertFalse(Muster.lacks(false, true));
        assertTrue(Muster.lacks(false, false), "looked and found nothing");
        assertTrue(Muster.lacks(true, false));
        assertTrue(Muster.lacks(true, true), "a block without material in the pack");
    }

    @Test void theCrewComesTogetherOnce() {
        var muster = new Muster();
        assertTrue(muster.waits(3, 2, 500));
        assertTrue(muster.waits(3, 2, 500 + Muster.WAIT - 1));
        assertFalse(muster.waits(3, 2, 500 + Muster.WAIT));
        assertFalse(muster.waits(3, 1, 9000));
    }

    @Test void onceEverybodyIsThereNobodyWaits() {
        var muster = new Muster();
        assertTrue(muster.waits(3, 2, 500), "the third may have it in the pack");
        assertFalse(muster.waits(3, 3, 501));
        assertFalse(new Muster().waits(5, 5, 500));
    }

    @Test void aloneThereIsNobodyToWaitFor() {
        assertFalse(new Muster().waits(1, 1, 500));
    }
}
