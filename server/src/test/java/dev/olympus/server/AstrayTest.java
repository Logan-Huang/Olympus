package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class AstrayTest {
    private final Astray astray = new Astray();

    @Test void whoeverIsLongAwayWithNothingToFetchIsGone() {
        assertFalse(astray.gone("Atlas", true, 100));
        assertFalse(astray.gone("Atlas", false, 100 + Astray.LONG));
        assertTrue(astray.gone("Atlas", false, 101 + Astray.LONG));
        assertFalse(astray.gone("Atlas", true, 102 + Astray.LONG), "it is back");
        assertFalse(astray.gone("Atlas", false, 200 + Astray.LONG));
    }

    @Test void aLongTimeWithoutAStoneIsNoWayHome() {
        assertFalse(Astray.stuck(Astray.LONG));
        assertTrue(Astray.stuck(Astray.LONG + 1));
    }

    @Test void whoeverComesFromFarOffHasTimeForTheWay() {
        assertFalse(astray.gone("Iris", false, 5000));
        assertFalse(astray.gone("Iris", false, 5000 + Astray.LONG));
        assertTrue(astray.gone("Iris", false, 5001 + Astray.LONG));
        assertFalse(astray.gone("Hermes", false, 5001 + Astray.LONG));
    }
}
