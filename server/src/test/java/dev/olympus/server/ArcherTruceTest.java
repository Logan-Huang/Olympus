package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ArcherTruceTest {
    private static int begins(ArcherTruce truce, int from, int to, int every) {
        for (int now = from; now < to; now++) if (truce.tick(now, now % every == 0, false, 0, 7, 0, 16)) return now;
        return -1;
    }

    @Test void aStandoffEndsAfterHalfAMinute() {
        var truce = new ArcherTruce();
        // In and out of view, as behind an edge.
        int start = begins(truce, 100, 5000, 50);
        assertEquals(100 + ArcherTruce.PATIENCE, start);
        assertTrue(truce.holds(start + 1));
        assertFalse(truce.holds(start + ArcherTruce.REST));
    }

    @Test void anArrowThatHurtsEndsTheTruce() {
        var truce = new ArcherTruce();
        int start = begins(truce, 100, 5000, 1);
        assertFalse(truce.tick(start + 10, true, false, 0, 7, 0, 16));
        assertTrue(truce.holds(start + 11));
        assertFalse(truce.tick(start + 12, true, false, 0, 7, 0, 12));
        assertFalse(truce.holds(start + 13));
        // And it takes the same patience again.
        assertTrue(begins(truce, start + 13, start + 5000, 1) >= start + 13 + ArcherTruce.PATIENCE);
    }

    @Test void aRealFightIsLeftAlone() {
        var truce = new ArcherTruce();
        for (int now = 1; now < 3000; now++) assertFalse(truce.tick(now, true, now % 400 == 0, 0, 7, 0, 20), "a blow landed");
        truce = new ArcherTruce();
        for (int now = 1; now < 3000; now++) assertFalse(truce.tick(now, true, false, 0, 7, 0, 20 - now / 400), "wounds");
        truce = new ArcherTruce();
        for (int now = 1; now < 3000; now++) assertFalse(truce.tick(now, true, false, now * 0.05, 7, 0, 20), "getting on");
        truce = new ArcherTruce();
        for (int now = 1; now < 6000; now++) assertFalse(truce.tick(now, now % 300 == 0, false, 0, 7, 0, 20), "one now and then");
    }
}
