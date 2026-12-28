package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BeamWalkTest {
    @Test void theBodyAtTheEndKeepsOnlyTheLastBlockOpen() {
        // Before the first step the cell before the row counts as well.
        assertEquals(-1, BeamWalk.from(0, 0));
        // Four blocks stand and the body leans over the end of the fourth.
        assertEquals(3, BeamWalk.from(4.62, 4));
        assertEquals(3, BeamWalk.from(4.1, 4));
    }

    /** Six blocks stood and the body was over the first one. One of the next course over the second was allowed, and shut the way for 521 ticks. */
    @Test void cellsBetweenTheBodyAndABlockThatAMateHasLaidStayOpen() {
        assertEquals(1, BeamWalk.from(1, 6));
        assertEquals(1, BeamWalk.from(1.4, 6));
        assertEquals(2, BeamWalk.from(1.6, 6));
        assertEquals(5, BeamWalk.from(6.3, 6));
    }
}
