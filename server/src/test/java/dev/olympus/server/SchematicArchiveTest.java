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

    /** A second after a power cut the crew chose the middle of its unfinished lodge for a small home, and nobody ever went on with the lodge. */
    @Test
    void aHouseThatWaitsForItsCrewKeepsItsGround(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        try (var archive = new SchematicArchive(dir.resolve("receipts.json"))) {
            assertFalse(archive.waiting(7, 4, 7, 7));
            archive.record(new SchematicArchive.Site("39527297756740e1", "Twin-lodge.schem", 0, -51, 0, 26, 13, 14, 1240, "", List.of(), false, true));
            assertTrue(archive.waiting(7, 4, 7, 7));
            // Three blocks to walk round the walls, as beside any other site.
            assertTrue(archive.waiting(28, 4, 7, 7));
            assertFalse(archive.waiting(29, 4, 7, 7));
            assertTrue(archive.waiting(-9, 4, 7, 7));
            assertFalse(archive.waiting(-10, 4, 7, 7));
            // One that the owner has stopped can go on later too.
            archive.record(new SchematicArchive.Site("39527297756740e1", "Twin-lodge.schem", 0, -51, 0, 26, 13, 14, 1240, "", List.of(), false, false));
            assertTrue(archive.waiting(7, 4, 7, 7));
            archive.record(new SchematicArchive.Site("39527297756740e1", "Twin-lodge.schem", 0, -51, 0, 26, 13, 14, 1240, "", List.of(), true));
            assertFalse(archive.waiting(7, 4, 7, 7));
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

    /** Such a house with a block of earth left on its roof, or with one cell of it open, or with its crew still there. */
    private static SchematicArchive.Site left(int laid, boolean running) {
        var done = new java.util.BitSet();
        done.set(0, laid);
        return new SchematicArchive.Site("0123456789abcdef", "hut.schem", 0, -60, 0, 5, 4, 5, 83, SchematicArchive.encode(done),
                List.of(List.of(2, -56, 2)), false, running);
    }

    @Test
    void aHouseWithOnlyATemporaryBlockLeftStands(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        assertTrue(left(83, false).stands());
        assertFalse(left(82, false).stands(), "a block of the plan is missing");
        assertFalse(left(83, true).stands(), "its crew is still at it");
        assertEquals("Every block is laid. 1 temporary block is left at 2, -56, 2.", left(83, false).leftover());
        org.junit.jupiter.api.Assertions.assertNull(left(82, false).leftover());
        try (var archive = new SchematicArchive(dir.resolve("receipts.json"))) {
            archive.record(left(82, false));
            assertTrue(archive.finished().isEmpty());
            assertFalse(archive.covers(2, -58, 2, true));
            archive.record(left(83, false));
            assertEquals(1, archive.finished().size());
            assertTrue(archive.covers(2, -58, 2, true));
            assertTrue(archive.finishedBeside(-3, 2, 9));
            // Whoever is told to go on still finds the block on the receipt.
            assertEquals(List.of(List.of(2, -56, 2)), archive.latestUnfinished().temporary());
            // Every block that somebody wants to dig asks for it. Only a change of the receipts makes it look again.
            var once = archive.finished();
            org.junit.jupiter.api.Assertions.assertSame(once, archive.finished());
            archive.selectHouse("0123456789abcdef");
            org.junit.jupiter.api.Assertions.assertSame(once, archive.finished());
            archive.record(left(83, true));
            assertFalse(archive.covers(2, -58, 2, true), "somebody goes on with it");
        }
    }

    @Test
    void itsChestsAreAStoreOfTheCrew() {
        var pos = new net.minecraft.core.BlockPos(2, -59, 2);
        assertTrue(HomeStores.drawn(List.of(left(83, false))).getFirst().covers(pos));
        assertTrue(HomeStores.drawn(List.of(left(82, false), left(83, true))).isEmpty());
        assertTrue(HomeReceipts.due(left(83, false), key -> false));
        assertFalse(HomeReceipts.due(left(83, false), key -> true));
        assertFalse(HomeReceipts.due(left(82, false), key -> false));
    }

    @Test
    void itCountsAsAHomeOfTheCrewsOwnDrawing(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        try (var archive = new SchematicArchive(dir.resolve("receipts.json"))) {
            archive.record(left(83, false));
            assertEquals(0, archive.homes(), "somebody else's design");
            var own = left(83, false);
            archive.record(new SchematicArchive.Site("fedcba9876543210",
                    "Astra-0f8fad5b-d9cb-469f-a165-70867728950e.schem", 40, -60, 0, 5, 4, 5, 83, own.verified(), own.temporary(), false));
            assertEquals(1, archive.homes());
        }
    }

    @Test
    void theAppSaysWhatIsLeft() {
        var view = new LiveSnapshot.Site(left(83, false));
        assertEquals("stopped", view.status());
        assertEquals("Every block is laid. 1 temporary block is left at 2, -56, 2.", view.note());
        org.junit.jupiter.api.Assertions.assertNull(new LiveSnapshot.Site(left(82, false)).note());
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
        assertEquals(2, site(List.of(List.of(1, -60, 2, 2))).temporary().getFirst().get(3));
        assertThrows(IllegalArgumentException.class, () -> site(List.of(List.of(1, -60, 2, 3))));
        assertThrows(IllegalArgumentException.class, () -> site(List.of(List.of(1, -60, 2, 1, 1))));
    }
}
