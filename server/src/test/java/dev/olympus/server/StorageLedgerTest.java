package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class StorageLedgerTest {
    private static final String WORLD = "minecraft:overworld";
    private static final StorageLedger.Location HERE = new StorageLedger.Location(WORLD, -5, 70, 19);

    @Test void onlyVerifiedContributionsSurviveARecount() {
        var items = Map.of("oak_log", 10, "diamond", 2);
        var credit = Map.of("oak_log", 3);
        var before = new StorageLedger.Entry(HERE, "barrel", 9, 6, 100, true, items, credit, Map.of());
        assertEquals(credit, StorageLedger.reconcile(before, 6, items, "", 0));
        assertTrue(StorageLedger.reconcile(before, 7, items, "", 0).isEmpty());
        assertEquals(Map.of("oak_log", 2), StorageLedger.reconcile(before, 9,
                Map.of("oak_log", 9, "diamond", 2), "oak_log", -1));
        assertEquals(Map.of("oak_log", 4), StorageLedger.reconcile(before, 9,
                Map.of("oak_log", 11, "diamond", 2), "oak_log", 1));
        assertTrue(StorageLedger.reconcile(before, 9, Map.of("oak_log", 11), "oak_log", 1).isEmpty());
        assertThrows(IllegalArgumentException.class, () ->
                new StorageLedger.Entry(HERE, "chest", 0, 0, 100, true, items, credit, Map.of()));
        assertThrows(IllegalArgumentException.class, () ->
                new StorageLedger.Entry(HERE, "chest", 1, 0, 100, true, items, Map.of("oak_log", 11), Map.of()));
    }

    @Test void staleStockRemainsFindableButUnavailableUntilConfirmed() {
        var counts = Map.of("cobblestone", 8);
        var current = new StorageLedger.Entry(HERE, "chest", 42, 1, 100, true, counts, counts, Map.of());
        var ledger = new StorageLedger(List.of(current), () -> {});
        assertTrue(ledger.snapshot().getFirst().available().isEmpty());
        var mark = new StorageMark() {
            long revision = 1;
            boolean present = true;
            @Override public long olympus$placement() { return 42; }
            @Override public long olympus$revision() { return revision; }
            @Override public boolean olympus$present() { return present; }
            @Override public void olympus$placed(long id) { throw new AssertionError(); }
            @Override public void olympus$revise() { revision++; }
        };
        ledger.witness(HERE, mark);
        assertEquals(counts, ledger.snapshot().getFirst().available());
        mark.present = false;
        assertFalse(ledger.snapshot().getFirst().fresh());
        mark.present = true;
        mark.olympus$revise();
        assertTrue(ledger.snapshot().getFirst().available().isEmpty());
        assertEquals(counts, ledger.snapshot().getFirst().items());
        ledger.forget(HERE);
        assertTrue(ledger.snapshot().isEmpty());
    }

    @Test void asksForOnlyTheCurrentDeficitWithABoundedBatch() {
        var supplies = Map.of("oak_log", 3, "birch_planks", 40, "cobblestone", 96, "diamond", 32);
        assertEquals(new HomeChest.Gift("oak_log", 2), new StockRun.Need(2, 3, "", 0).match(supplies));
        assertEquals(new HomeChest.Gift("birch_planks", 2), new StockRun.Need(0, 2, "", 0).match(supplies));
        assertEquals(new HomeChest.Gift("cobblestone", 64), new StockRun.Need(0, 0, "cobblestone", 90).match(supplies));
        assertNull(new StockRun.Need(0, 0, "cobbled_deepslate", 5).match(supplies));
    }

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
        assertEquals(Map.of("oak_log", 12, "custom_item", 7), first.getFirst().reserved());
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
