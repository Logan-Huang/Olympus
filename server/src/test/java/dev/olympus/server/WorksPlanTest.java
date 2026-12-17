package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WorksPlanTest {
    @Test void demandCountsRealPlacements() {
        assertEquals(Map.of("log", 4, "planks", 7, "torch", 2), WorksPlan.create("porch", 5).demand());
        assertThrows(IllegalArgumentException.class, () -> WorksPlan.create("porch", 6));
        assertThrows(IllegalArgumentException.class, () -> WorksPlan.create("balcony", 6));
        for (int width : new int[] {5, 7}) {
            var deck = WorksPlan.create("balcony", width);
            assertEquals(Map.of("log", 5, "planks", width * 3, "ladder", 2,
                    "fence", width * 2 + 1, "dirt", 1), deck.demand());
            assertFalse(deck.steps().stream().anyMatch(s -> s.along() == width / 2 && s.depth() == 2 && s.height() == 2));
            int support = deck.steps().indexOf(new WorksPlan.Step(0, 0, "dirt", 1));
            assertTrue(support > 0);
            assertEquals(new WorksPlan.Step(0, 1, "planks", 1), deck.steps().get(support + 1));
        }
        assertEquals(Map.of("planks", 7), WorksPlan.create("bridge", 7).demand());
        assertEquals(Map.of("log", 6, "torch", 3), WorksPlan.create("lamps", 12).demand());
        assertEquals(Map.of("cobblestone", 13), WorksPlan.create("wall", 5).demand());
        assertEquals(Map.of("crafting_table", 1, "planks", 1, "torch", 1, "chest", 1),
                WorksPlan.create("workshop", 3).demand());
    }

    @Test void columnOrderAndBoundedCoordinates() {
        for (var kind : WorksPlan.KINDS) {
            var plan = WorksPlan.create(kind, kind.equals("workshop") ? 3 :
                    kind.equals("porch") || kind.equals("balcony") ? 7 : 12);
            var placed = new HashSet<Integer>();
            for (var s : plan.steps()) {
                assertTrue(s.along() >= 0 && s.along() < plan.length());
                int index = s.depth() * 100 + s.along() * 8 + s.height();
                if (s.material().equals("ladder")) assertTrue(placed.contains(index - 100));
                else if (s.height() > 0) assertTrue(placed.contains(index - 1) || placed.contains(index - 8));
                assertTrue(placed.add(index));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> WorksPlan.create("road", 0));
        assertThrows(IllegalArgumentException.class, () -> WorksPlan.create("garden", 13));
        assertThrows(IllegalArgumentException.class, () -> WorksPlan.create("workshop", 12));
        assertThrows(IllegalArgumentException.class, () -> WorksPlan.create("anything", 3));
    }
}
