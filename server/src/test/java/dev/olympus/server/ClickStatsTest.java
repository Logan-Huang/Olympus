package dev.olympus.server;

import dev.olympus.server.ClickStats.Miss;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClickStatsTest {
    @Test void attemptsPlacementsAndReasonsAddUp() {
        var stats = new ClickStats();
        stats.search(Miss.NONE, 3);
        stats.search(Miss.COVERED, 45);
        stats.search(Miss.FORBIDDEN, 0);
        stats.click(Miss.NONE);
        stats.click(Miss.MATE);
        stats.stale();
        assertEquals(3, stats.searches());
        assertEquals(1, stats.found());
        assertEquals(48, stats.rays());
        assertEquals(2, stats.clicks());
        assertEquals(1, stats.placed());
        assertEquals(1, stats.missed(Miss.MATE));
        assertEquals(1, stats.searched(Miss.STALE));
        assertEquals("searches=3 found=1 rays=48 clicks=2 placed=1 unfound=[covered:1,stale:1,forbidden:1] missed=[mate:1]", stats.line());
    }

    /** The reason goes into the count of a site, which cuts out the numbers of cells and nothing else. */
    @Test void reasonsAreWordsOnly() {
        for (var miss : Miss.values()) assertFalse(miss.words.matches(".*[0-9*].*"), miss.words);
    }
}
