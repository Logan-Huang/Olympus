package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LooseTableTest {
    @Test void whoSeesItGoWaitsNoLonger() {
        var table = new LooseTable();
        assertFalse(table.taken(false, false, 5), "it has not been seen at all yet");
        table.seen(10);
        assertFalse(table.taken(true, false, 11), "it lies there");
        assertTrue(table.taken(false, false, 11));
        assertFalse(table.taken(false, true, 11), "another one lies there, as after two of them have become one stack");
    }

    @Test void whatWentOutOfSightMayStillLieSomewhere() {
        var table = new LooseTable();
        table.seen(10);
        assertTrue(table.taken(false, false, 10 + LooseTable.FRESH));
        assertFalse(table.taken(false, false, 11 + LooseTable.FRESH));
    }
}
