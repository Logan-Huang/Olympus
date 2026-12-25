package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LastPiecesTest {
    private static LastPieces.Count count(int mine, int left, int others) { return new LastPieces.Count(mine, left, others); }

    @Test void theLastEightPanesAreAwaited() {
        assertTrue(LastPieces.last(count(8, 8, 0)));
        assertTrue(LastPieces.last(count(8, 11, 3)));
        assertFalse(LastPieces.last(count(8, 8, 8)), "the others have enough");
        assertFalse(LastPieces.last(count(0, 8, 3)));
        assertFalse(LastPieces.last(count(3, 0, 0)));
    }

    @Test void twoStonesOfTwoHundredKeepNobodyFromAnErrand() {
        assertFalse(LastPieces.last(count(2, 202, 0)));
        assertTrue(LastPieces.awaited(count(2, 202, 0)), "but a mate with earth gets them before their owner digs some");
        assertFalse(LastPieces.awaited(count(2, 202, 5)));
        assertFalse(LastPieces.awaited(count(0, 202, 0)));
    }

    @Test void anOfferInVainIsNotRepeatedAtOnce() {
        var offered = new LastPieces();
        assertFalse(offered.stays(0));
        assertTrue(offered.offer("glass", 8650));
        assertTrue(offered.stays(8700));
        assertTrue(offered.offers("glass", 8700));
        assertFalse(offered.offers("torch", 8700));
        assertFalse(offered.offers("glass", 8650 + LastPieces.OFFER));
        assertFalse(offered.offer("glass", 9000), "then it digs its own earth");
        assertTrue(offered.offer("glass", 8650 + LastPieces.AGAIN));
    }

    @Test void whoHasHandedThemOverIsFree() {
        var offered = new LastPieces();
        offered.offer("glass", 100);
        offered.over();
        assertFalse(offered.stays(101));
        assertFalse(offered.offers("glass", 101));
    }
}
