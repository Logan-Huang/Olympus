package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class HerdMemoryTest {
    private static final Set<String> ALL = Set.of("cow", "pig", "sheep", "chicken", "rabbit");

    @Test void leadsToFreshNearbyHerdsWithinTheTripLimit() {
        var memory = new HerdMemory();
        memory.remember("cow", 90, 64, 10, 5, 100);
        memory.remember("pig", 30, 64, 0, 3, 100);
        memory.remember("sheep", 400, 64, 0, 6, 100);
        var lead = memory.lead(0, 0, 0, 0, 120, 200, ALL, List.of());
        assertEquals("pig", lead.species());
        assertEquals("cow", memory.lead(0, 0, 0, 0, 120, 200, Set.of("cow", "sheep"), List.of()).species());
        // Visited spots are skipped and out-of-range herds are never offered.
        var visited = new ArrayList<int[]>();
        visited.add(new int[]{32, 2});
        visited.add(new int[]{88, 12});
        assertNull(memory.lead(0, 0, 0, 0, 120, 200, ALL, visited));
        // A day-old report says little about where the herd is now.
        assertNull(memory.lead(0, 0, 0, 0, 120, 200 + HerdMemory.FRESH + 1, ALL, List.of()));
    }

    @Test void mergesRepeatSightingsAndForgetsEmptyAreas() {
        var memory = new HerdMemory();
        memory.remember("cow", 90, 64, 10, 2, 100);
        memory.remember("cow", 95, 64, 12, 4, 150);
        assertEquals(1, memory.size());
        assertEquals(4, memory.lead(0, 0, 0, 0, 120, 200, ALL, List.of()).count());
        memory.checked(93, 11, 300);
        assertNull(memory.lead(0, 0, 0, 0, 120, 400, ALL, List.of()));
        // A newer report replaces the empty look.
        memory.remember("cow", 92, 64, 10, 3, 500);
        assertNotNull(memory.lead(0, 0, 0, 0, 120, 600, ALL, List.of()));
        memory.depleted("cow", 92, 10);
        assertEquals(0, memory.size());
        for (int i = 0; i < 50; i++) memory.remember("rabbit", i * 20, 64, 0, 1, i);
        assertEquals(HerdMemory.CAPACITY, memory.size());
        memory.remember("", 0, 0, 0, 1, 0);
        memory.remember("cow", 0, 0, 0, 0, 0);
        assertEquals(HerdMemory.CAPACITY, memory.size());
    }
}
