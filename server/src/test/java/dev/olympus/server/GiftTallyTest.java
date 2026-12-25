package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GiftTallyTest {
    @Test void eachGiftCountsOnceWhenItHasEnded() {
        var tally = new GiftTally();
        var first = new Boolean[1];
        tally.asked(() -> first[0]);
        tally.asked(() -> false);
        assertEquals("gifts=2 given=0 failed=1", tally.toString());
        first[0] = true;
        assertEquals("gifts=2 given=1 failed=1", tally.toString());
        assertEquals("gifts=2 given=1 failed=1", tally.toString());
    }
}
