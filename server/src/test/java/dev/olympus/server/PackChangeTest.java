package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PackChangeTest {
    @Test void aLogOfTheHouseThatBecomesBoardsIsNamed() {
        var change = PackChange.of(Map.of("oak_log", 3, "bread", 4), Map.of("oak_log", 2, "oak_planks", 4, "bread", 3)).out(Map.of("oak_log", 8));
        assertEquals(Map.of("oak_log", 1, "bread", 1), change.orElseThrow().took());
        assertEquals(Map.of("oak_planks", 4), change.orElseThrow().got());
    }

    @Test void whatTheHouseDoesNotTakeIsNoNews() {
        var before = Map.of("oak_log", 3);
        assertTrue(PackChange.of(before, Map.of("oak_log", 2, "oak_planks", 4)).out(Map.of("oak_log", 0, "oak_slab", 4)).isEmpty());
        // A load that comes in, and nothing at all.
        assertTrue(PackChange.of(before, Map.of("oak_log", 9)).out(Map.of("oak_log", 8)).isEmpty());
        assertTrue(PackChange.of(before, before).out(Map.of("oak_log", 8)).isEmpty());
    }
}
