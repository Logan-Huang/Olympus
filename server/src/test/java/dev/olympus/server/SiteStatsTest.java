package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SiteStatsTest {
    @Test
    void addsUpTheHealthThatFallsCostTheCrew() {
        var stats = new SiteStats();
        stats.fell(0, 20, false);
        stats.fell(20, 15, true);
        // The same fall at the next look, food healing it, and something else that hurts.
        stats.fell(15, 15, true);
        stats.fell(15, 16, true);
        stats.fell(16, 12, false);
        stats.fell(20, 14, true);
        assertEquals("2/11", stats.falls());
    }
}
