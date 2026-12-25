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

    @Test void whatWasSomebodysOwnStaysThatAfterARepair() {
        var mate = new StorageLedger.Location(WORLD, -4, 70, 19);
        var left = new StorageLedger.Entry(HERE, "chest", 42, 3, 100, true, Map.of("coal", 12, "bread", 4), Map.of("coal", 12, "bread", 4), Map.of(), "Lodge");
        var right = new StorageLedger.Entry(mate, "chest", 43, 3, 100, true, Map.of("coal", 6), Map.of("coal", 6), Map.of(), "Lodge");
        var ledger = new StorageLedger(List.of(left, right), () -> {});
        var mark = new StorageMark() {
            @Override public long olympus$placement() { return 42; }
            @Override public long olympus$revision() { return 3; }
            @Override public boolean olympus$present() { return true; }
            @Override public void olympus$placed(long id) { throw new AssertionError(); }
            @Override public void olympus$revise() { throw new AssertionError(); }
        };
        ledger.witness(HERE, mark);
        ledger.witness(mate, mark);
        ledger.withhold(new java.util.LinkedHashSet<>(List.of(HERE, mate)), "coal", 15);
        assertEquals(Map.of("bread", 4), ledger.known(HERE).credited());
        assertEquals(Map.of("coal", 3), ledger.known(mate).credited());
        assertEquals(left.items(), ledger.known(HERE).items());
        assertEquals("Lodge", ledger.known(HERE).home());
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

    @Test void forgetsStrangersBeforeCrewBoxesAndShowsTheCrewFirst() {
        var ledger = new StorageLedger();
        ledger.put(new StorageLedger.Entry(HERE, "chest", 7, 1, 1, false, Map.of(), Map.of(), Map.of(), "Oak hall"), null);
        for (int x = 0; x < StorageLedger.LIMIT; x++) ledger.observe(WORLD, x, 64, 0, List.of());
        assertEquals(StorageLedger.LIMIT, ledger.entries().size());
        assertNotNull(ledger.known(HERE), "the oldest entry is ours and stays");
        assertNull(ledger.known(new StorageLedger.Location(WORLD, 0, 64, 0)));
        ledger.observe(WORLD, 5, 64, 0, List.of(new Stack("apple", 2)));
        ledger.observe("minecraft:the_nether", 0, 64, 0, List.of(new Stack("apple", 7)));
        var views = ledger.snapshot();
        assertEquals(StorageLedger.SHOWN, views.size());
        assertEquals("Oak hall", views.getFirst().home());
        assertNull(views.getFirst().tidy());
        assertEquals("minecraft:the_nether", views.get(1).dimension());
        assertEquals(5, views.get(2).x());
        assertNull(views.get(2).home());
    }

    @Test void aBoxGetsItsBuildingLaterAndKeepsItsReceipt() {
        var counts = Map.of("cobblestone", 8);
        var old = new StorageLedger.Entry(HERE, "chest", 42, 1, 100, true, counts, counts, Map.of());
        assertEquals("", old.home());
        assertFalse(old.mixed());
        var ledger = new StorageLedger(List.of(old), () -> {});
        ledger.rename(ledger.known(HERE), "Oak hall", null);
        var now = ledger.known(HERE);
        assertEquals("Oak hall", now.home());
        assertEquals(42, now.placement());
        assertEquals(counts, now.credited());
        assertTrue(new StorageLedger.Entry(HERE, "chest", 42, 1, 100, true, Map.of("cobblestone", 9), counts, Map.of()).mixed());
        assertTrue(new StorageLedger.Entry(HERE, "chest", 42, 1, 100, true, counts, counts, Map.of("iron_axe", 1)).mixed());
        assertThrows(IllegalArgumentException.class, () ->
                new StorageLedger.Entry(HERE, "chest", 42, 1, 1, false, Map.of(), Map.of(), Map.of(), "x".repeat(65)));
    }

    @Test void readsRecordsFromBeforeBoxesHadAHome() {
        var ops = com.mojang.serialization.JsonOps.INSTANCE;
        var codec = StockArchive.TYPE.codec();
        var before = com.google.gson.JsonParser.parseString("""
                {"boxes":[{"location":{"dimension":"minecraft:overworld","x":-5,"y":70,"z":19},"kind":"chest","placement":42,
                "revision":3,"observedAt":9,"opened":true,"items":{"oak_log":4},"credited":{"oak_log":4}}]}""");
        var ledger = codec.parse(ops, before).getOrThrow().ledger;
        assertEquals("", ledger.known(HERE).home());
        assertTrue(ledger.surveyed().isEmpty());
        ledger.rename(ledger.known(HERE), "Oak hall", null);
        ledger.surveyed("0123456789abcdef@1,2,3");
        var again = codec.parse(ops, codec.encodeStart(ops, archive(ledger)).getOrThrow()).getOrThrow().ledger;
        assertEquals(ledger.known(HERE), again.known(HERE));
        assertEquals(List.copyOf(ledger.surveyed()), List.copyOf(again.surveyed()));
    }

    @Test void anUnmarkedBoxIsTakenOverOnlyWhenItIsEmpty() {
        var empty = java.util.Collections.nCopies(BoxSlots.SIZE, Stack.EMPTY);
        var used = new java.util.ArrayList<>(empty);
        used.set(20, new Stack("dirt", 1));
        assertTrue(StorageLedger.adoptable(false, empty, false), "a chest of an older house that nobody has used");
        assertFalse(StorageLedger.adoptable(false, used, false), "one block of dirt makes it somebody's");
        assertTrue(StorageLedger.adoptable(false, used, true), "the owner has shared the house");
        assertTrue(StorageLedger.adoptable(true, used, false), "the crew set this one down");
    }

    @Test void aBoxLeftAloneIsRememberedUntilTheOwnerSharesIt() {
        var ledger = new StorageLedger();
        ledger.leave(HERE, "Oak hall");
        ledger.leave(new StorageLedger.Location(WORLD, 1, 70, 1), "Oak hall");
        var ops = com.mojang.serialization.JsonOps.INSTANCE;
        var codec = StockArchive.TYPE.codec();
        var left = ledger.left().entrySet().stream().map(e -> new StockArchive.Left(e.getKey(), e.getValue())).toList();
        var again = codec.parse(ops, codec.encodeStart(ops, new StockArchive(List.of(), List.of(), left)).getOrThrow()).getOrThrow().ledger;
        assertEquals(ledger.left(), again.left());
        assertTrue(again.entries().isEmpty(), "no record of what is inside");
        again.share(HERE);
        assertEquals(1, again.left().size());
        for (int x = 0; x < 400; x++) again.leave(new StorageLedger.Location(WORLD, x, 60, 0), "Oak hall");
        assertEquals(StorageLedger.BUILDINGS, again.left().size());
    }

    private static StockArchive archive(StorageLedger ledger) { return new StockArchive(ledger.entries(), List.copyOf(ledger.surveyed()), List.of()); }
}
