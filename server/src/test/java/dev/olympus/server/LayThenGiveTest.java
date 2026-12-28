package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LayThenGiveTest {
    @Test void theNearerOneComesFirst() {
        // r7-n57a: boards for a cell twelve blocks on with two others behind it, and a log for a mate 24 blocks back. Then the same cell again, five blocks on.
        assertTrue(LayThenGive.first(12, 24, 2, 1));
        assertTrue(LayThenGive.first(5, 23, 0, 3));
        // The mate stands beside it, and its own cell is at the other end of the house.
        assertFalse(LayThenGive.first(20, 4, 9, 0));
        assertFalse(LayThenGive.first(10, 10, 9, 0));
    }

    @Test void whatTheWallWaitsForGoesOverFirstUnlessItsOwnIsRightHere() {
        assertFalse(LayThenGive.first(15, 24, 0, 5));
        assertTrue(LayThenGive.first(15, 24, 5, 5));
        assertTrue(LayThenGive.first(2, 24, 0, 5));
    }

    @Test void nobodyIsKeptWaitingForAWholeWall() {
        assertTrue(LayThenGive.here(0));
        assertFalse(LayThenGive.here(LayThenGive.HERE));
        // The one who asks waits for longer than that once it has heard of it.
        assertTrue(LayThenGive.HERE < CrewGift.OPEN - CrewGift.HEARD);
    }
}
