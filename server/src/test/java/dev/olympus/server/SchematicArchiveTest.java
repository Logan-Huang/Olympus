package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class SchematicArchiveTest {
    private static SchematicArchive.Site site(List<List<Integer>> temporary) {
        return new SchematicArchive.Site("0123456789abcdef", "hut.schem", 0, -60, 0, 5, 4, 5, 83, "", temporary, false);
    }

    /** A sapling stood four blocks from a finished cottage, because its yard was gone. */
    @Test
    void onlyAHouseThatStandsKeepsTreesAway(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        try (var archive = new SchematicArchive(dir.resolve("receipts.json"))) {
            archive.record(new SchematicArchive.Site("0123456789abcdef", "cottage.schem", 23, -51, 17, 7, 6, 7, 142, "", List.of(), false));
            assertFalse(archive.finishedBeside(19, 21, 9));
            archive.record(new SchematicArchive.Site("0123456789abcdef", "cottage.schem", 23, -51, 17, 7, 6, 7, 142, "", List.of(), true));
            assertTrue(archive.finishedBeside(19, 21, 9));
            // Nine free blocks on each side, the first and the last cell of the house included.
            assertTrue(archive.finishedBeside(14, 21, 9));
            assertFalse(archive.finishedBeside(13, 21, 9));
            assertTrue(archive.finishedBeside(38, 21, 9));
            assertFalse(archive.finishedBeside(39, 21, 9));
            assertFalse(archive.finishedBeside(26, 7, 9));
            assertFalse(archive.finishedBeside(26, 33, 9));
        }
    }

    @Test
    void keepsTheCrewsOwnCraftingTableAmongTemporaryBlocks() {
        var receipt = site(List.of(List.of(1, -60, -2), List.of(7, -60, 2, 1)));
        assertEquals(2, receipt.temporary().size());
        assertEquals(List.of(7, -60, 2, 1), receipt.temporary().get(1));
    }

    /** Other workers ask this before they cut or place. While a crew holds the yard, only finished houses count. */
    @Test
    void coversAWaitingHouseAndAFinishedOne(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        try (var archive = new SchematicArchive(dir.resolve("receipts.json"))) {
            org.junit.jupiter.api.Assertions.assertFalse(archive.covers(3, -59, 0, false));
            archive.record(site(List.of()));
            org.junit.jupiter.api.Assertions.assertTrue(archive.covers(3, -59, 0, false));
            org.junit.jupiter.api.Assertions.assertFalse(archive.covers(3, -59, 0, true));
            archive.record(new SchematicArchive.Site("0123456789abcdef", "hut.schem", 0, -60, 0, 5, 4, 5, 83, "", List.of(), true));
            org.junit.jupiter.api.Assertions.assertTrue(archive.covers(3, -59, 0, true));
            org.junit.jupiter.api.Assertions.assertTrue(archive.covers(4, -57, 4, true));
            for (var out : List.of(List.of(5, -59, 0), List.of(3, -56, 0), List.of(3, -61, 0), List.of(3, -59, -1)))
                org.junit.jupiter.api.Assertions.assertFalse(archive.covers(out.get(0), out.get(1), out.get(2), true), out.toString());
        }
    }

    @Test
    void restoresOnlyAnOrderedHouseWithARealReceipt(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var file = dir.resolve("receipts.json");
        java.nio.file.Files.writeString(file, "{\"version\":1,\"sites\":[]}");
        var ordered = site(List.of());
        try (var archive = new SchematicArchive(file)) {
            org.junit.jupiter.api.Assertions.assertFalse(archive.hasOwnerHouse());
            archive.selectHouse(ordered.fingerprint());
            org.junit.jupiter.api.Assertions.assertFalse(archive.hasOwnerHouse());
            archive.record(ordered);
        }
        try (var archive = new SchematicArchive(file)) {
            org.junit.jupiter.api.Assertions.assertTrue(archive.hasOwnerHouse());
            assertEquals(ordered, archive.unfinishedHouse());
            archive.selectHouse("fedcba9876543210");
            org.junit.jupiter.api.Assertions.assertFalse(archive.hasOwnerHouse());
        }
    }

    @Test
    void sameDesignKeepsSeparateSiteReceipts(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        var file = dir.resolve("receipts.json");
        var first = site(List.of());
        var second = new SchematicArchive.Site(first.fingerprint(), first.name(), 14, -60, 0,
                5, 4, 5, 83, "AQ==", List.of(), false);
        try (var archive = new SchematicArchive(file)) {
            archive.record(first);
            archive.record(second);
        }
        try (var archive = new SchematicArchive(file)) {
            assertEquals(first, archive.resume(first.fingerprint(), 0, -60, 0));
            assertEquals(second, archive.resume(first.fingerprint(), 14, -60, 0));
            org.junit.jupiter.api.Assertions.assertTrue(archive.occupied(first.fingerprint(), 13, -60, 0, 5, 4, 5));
            org.junit.jupiter.api.Assertions.assertFalse(archive.occupied(first.fingerprint(), 14, -60, 0, 5, 4, 5));
        }
    }

    @Test
    void legacySitesWaitForStartAndOnlyRunningSitesReopen(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var file = dir.resolve("receipts.json");
        var old = site(List.of());
        try (var archive = new SchematicArchive(file)) { archive.record(old); }
        var json = java.nio.file.Files.readString(file);
        java.nio.file.Files.writeString(file, json.replaceFirst(",\\s*\"running\"\\s*:\\s*false", ""));
        try (var archive = new SchematicArchive(file)) {
            assertEquals(old, archive.resume(old.fingerprint()));
            archive.record(old.running(true));
        }
        try (var archive = new SchematicArchive(file)) {
            assertEquals(old.running(true), archive.resume(old.fingerprint()));
            archive.record(old.running(false));
        }
        try (var archive = new SchematicArchive(file)) { assertEquals(old, archive.resume(old.fingerprint())); }
    }

    @Test
    void rejectsMalformedTemporaryEntries() {
        assertThrows(IllegalArgumentException.class, () -> site(List.of(List.of(1, -60))));
        assertThrows(IllegalArgumentException.class, () -> site(List.of(List.of(1, -60, 2, 2))));
        assertThrows(IllegalArgumentException.class, () -> site(List.of(List.of(1, -60, 2, 1, 1))));
    }
}
