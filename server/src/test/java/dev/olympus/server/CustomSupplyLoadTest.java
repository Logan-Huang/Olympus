package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomSupplyLoadTest {
    /** On its way for 109 stones a builder came home with 38, because 38 were more than the 32 of one step. */
    @Test void aPackWithOneStepInItIsNotTheEndOfALargerLoad() {
        assertTrue(CustomSupply.next(38, 109) > 38);
        assertEquals(70, CustomSupply.next(38, 109));
        assertEquals(109, CustomSupply.next(102, 109));
    }

    @Test void aSmallLoadIsAskedForAsItIs() {
        assertEquals(12, CustomSupply.next(0, 12));
        assertEquals(32, CustomSupply.next(0, 109));
        assertEquals(20, CustomSupply.next(15, 20));
    }
}
