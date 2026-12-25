package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GatherPaceTest {
    @Test void theCrewsOwnTimeCountsFromTheTenthLoadOn() {
        var pace = new GatherPace();
        for (int i = 0; i < 9; i++) pace.load("oak_log", 6, 1200);
        assertEquals(140, pace.ticks("oak_log"));
        pace.load("oak_log", 0, 1200);
        assertEquals(140, pace.ticks("oak_log"), "that was no load");
        pace.load("birch_log", 6, 1200);
        // Eleven ways of 1,200 ticks for sixty logs of any kind.
        assertEquals(220, pace.ticks("oak_log"));
        assertEquals(220, pace.ticks("spruce_log"));
        assertEquals(70, pace.ticks("cobblestone"));
    }

    @Test void oneBadHourDoesNotTurnTheWholeCrewRound() {
        var slow = new GatherPace();
        var quick = new GatherPace();
        for (int i = 0; i < 10; i++) {
            slow.load("sand", 1, 5000);
            quick.load("sand", 64, 100);
        }
        assertEquals(120, slow.ticks("sand"));
        assertEquals(20, quick.ticks("sand"));
    }
}
