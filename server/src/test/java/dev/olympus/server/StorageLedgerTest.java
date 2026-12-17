package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class StorageLedgerTest {
    private static final String WORLD = "minecraft:overworld";

    @Test void aggregatesOrdinaryStacksAndForgetsOldValuesWithoutLeakingModifiedItems() {
        var ledger = new StorageLedger();
        var slots = new ArrayList<>(List.of(Stack.EMPTY, new Stack("oak_log", 3), new Stack("oak_log", 64),
                new Stack("reserved:minecraft:oak_log", 12), new Stack("other:custom", 7), new Stack("stick", 4)));
        long before = System.currentTimeMillis();
        ledger.observe(WORLD, 2, 64, -3, slots);
        var first = ledger.snapshot();
        slots.clear();
        ledger.observe(WORLD, 2, 64, -3, slots);
        assertEquals(1, first.size());
        assertEquals(Map.of("oak_log", 67, "stick", 4), first.getFirst().items());
        assertTrue(first.getFirst().observedAt() >= before);
        assertThrows(UnsupportedOperationException.class, () -> first.getFirst().items().clear());
        assertThrows(UnsupportedOperationException.class, first::clear);
        assertEquals(1, ledger.snapshot().size());
        assertTrue(ledger.snapshot().getFirst().items().isEmpty());
    }

    @Test void retainsOnlyThe128MostRecentlySeenLocationsIncludingDimension() {
        var ledger = new StorageLedger();
        for (int x = 0; x < 128; x++) ledger.observe(WORLD, x, 64, 0, List.of());
        ledger.observe(WORLD, 0, 64, 0, List.of(new Stack("apple", 2)));
        ledger.observe("minecraft:the_nether", 0, 64, 0, List.of(new Stack("apple", 7)));
        var views = ledger.snapshot();
        assertEquals(128, views.size());
        assertEquals("minecraft:the_nether", views.getFirst().dimension());
        assertEquals(WORLD, views.get(1).dimension());
        assertEquals(7, views.getFirst().items().get("apple"));
        assertEquals(2, views.get(1).items().get("apple"));
        assertEquals(2, views.getLast().x());
        assertFalse(views.stream().anyMatch(chest -> chest.x() == 1));
    }
}
