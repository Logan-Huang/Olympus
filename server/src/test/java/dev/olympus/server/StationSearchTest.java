package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StationSearchTest {
    @Test void searchesOutwardsWithinItsReach() {
        int last = 0;
        for (var o : StationSearch.COLUMNS) {
            int d = o[0] * o[0] + o[1] * o[1];
            assertTrue(d >= last && d > 0 && d <= StationSearch.REACH * StationSearch.REACH);
            last = d;
        }
        // All of it takes a few ticks of coordinate checks.
        assertTrue(StationSearch.COLUMNS.size() <= 700, "columns=" + StationSearch.COLUMNS.size());
    }
}
