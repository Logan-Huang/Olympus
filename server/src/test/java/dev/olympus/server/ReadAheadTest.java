package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class ReadAheadTest {
    private static int ran;

    static final class Quiet {
        static { ran++; }
        static int number() { return 7; }
    }

    @Test void readsAClassAndRunsNothingOfIt() {
        assertTrue(ReadAhead.check(ReadAheadTest.class.getName() + "$Quiet"));
        assertEquals(0, ran);
        assertEquals(7, Quiet.number());
        assertEquals(1, ran);
    }

    @Test void aClassThatIsNotThereStopsNothing() {
        assertFalse(ReadAhead.check("dev.olympus.server.NobodyHome"));
    }
}
