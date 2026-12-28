package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FireLogTest {
    private static final FireLog.Pack ARES = new FireLog.Pack("Ares", 97, 97, 0, true, "waiting for wood"), IRIS = new FireLog.Pack("Iris", 12, 5, 9, true, "laying oak_planks");

    @Test void everyEmptyFurnaceHasAReason() {
        var packs = List.of(IRIS, ARES, new FireLog.Pack("Zeus", 20, 16, 4, false, "digging"), new FireLog.Pack("Hera", 0, 0, 40, true, "laying"));
        assertEquals(List.of("Ares 97 no wood, waiting for wood", "Iris 12 with 5 stones laying oak_planks", "3 without anything to burn at the site, 1 away with some"), FireLog.why(packs, 5));
        assertEquals("raw=109+20 stone=102+16 wood=49 kept=9 furnaces=6/15 burning=2 done=1 empty=1 cold=8 why=\"Ares 97 no wood, waiting for wood\"",
                FireLog.line(packs, new FireLog.Row(6, 2, 1, 1, 8), 15, 9));
    }

    @Test void nothingToExplainWithoutAnEmptyFurnace() {
        assertFalse(FireLog.line(List.of(ARES), new FireLog.Row(3, 3, 0, 0, 0), 15, 0).contains("why"));
        assertEquals(List.of("2 without anything to burn at the site, 0 away with some"), FireLog.why(List.of(), 2));
    }

    @Test void theLineNamesWhoCouldMakeAnotherFurnace() {
        var busy = new FireLog.Row(4, 4, 0, 0, 0);
        assertTrue(FireLog.line(List.of(IRIS, ARES), busy, 15, 0).endsWith(" more=\"Ares 97 waiting for wood\""));
        assertFalse(FireLog.line(List.of(IRIS, ARES), busy, 4, 0).contains("more"), "enough stand");
        // Whoever is still in the pit makes none, and sand makes none either.
        var sand = new FireLog.Pack("Hera", 64, 0, 40, true, "laying");
        assertEquals("nobody at the site has 8 stones, the most is 5", FireLog.more(List.of(IRIS, sand, new FireLog.Pack("Zeus", 20, 16, 4, false, "digging"))));
        assertEquals("nobody at the site has 8 stones, the most is 0", FireLog.more(List.of()));
    }
}
