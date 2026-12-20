package dev.olympus.server;

import dev.olympus.server.CustomArchive.Site;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

final class CustomArchiveTest {
    private static Site site() {
        return new Site(-12, 65, 19, "tidewest", 13, 17, "dark_oak", Protocol.StudioDecor.from(17),
                new Protocol.Finish("stone_bricks", "cobblestone"), 1300, 1045124);
    }

    @Test void savesOriginalIndicesInOrderAndKeepsCompleteSitesReserved(@TempDir Path dir) {
        var file = dir.resolve("olympus-project.json");
        var site = site();
        var receipts = new ArrayList<>(List.of(9, 2, 0));
        try (var journal = new ProjectJournal(file)) {
            var halls = journal.halls();
            assertEquals(List.of(), halls.check(site));
            halls.record(site, List.of());
            assertFalse(journal.reserved(-12, 65, 19));
            halls.record(site, receipts);
            receipts.add(21);
            assertEquals(List.of(9, 2, 0), halls.check(site));
            assertThrows(UnsupportedOperationException.class, () -> halls.check(site).add(14));
            halls.record(site, receipts);
        }
        try (var journal = new ProjectJournal(file)) {
            assertEquals(receipts, journal.halls().check(site()));
            assertTrue(journal.reserved(-12, 64, 19));
            assertTrue(journal.reserved(0, 76, 35));
            assertFalse(journal.reserved(0, 77, 35));
            assertFalse(journal.reserved(1, 66, 35));
            assertFalse(journal.reservedExceptCustom(-12, 65, 19));
            var paid = new ArrayList<>(receipts);
            IntStream.range(0, site.count()).filter(i -> !receipts.contains(i)).forEach(paid::add);
            journal.halls().record(site, paid);
            journal.halls().record(site, paid);
        }
        try (var journal = new ProjectJournal(file)) {
            assertTrue(journal.reserved(0, 67, 25));
            assertThrows(IllegalArgumentException.class, () -> journal.halls().check(site));
        }
    }

    @Test void exactSettingsAndFingerprintMustMatchBeforeResuming(@TempDir Path dir) {
        var s = site();
        try (var h = new CustomArchive(dir.resolve("halls.json"))) {
            h.record(s, List.of(15));
            for (var mismatch : List.of(
                    new Site(s.x(), s.y(), s.z(), s.style(), s.width(), s.depth(), s.wood(), s.decor(),
                            s.finish(), s.count(), s.fingerprint() - 1),
                    new Site(s.x(), s.y(), s.z(), s.style(), s.width(), s.depth(), s.wood(), s.decor(),
                            null, s.count(), s.fingerprint()),
                    new Site(s.x(), s.y(), s.z(), s.style(), s.width(), s.depth(), s.wood(), Protocol.StudioDecor.from(4),
                            s.finish(), s.count(), s.fingerprint()),
                    new Site(s.x(), s.y(), s.z(), s.style(), s.width(), s.depth(), "spruce", s.decor(),
                            s.finish(), s.count(), s.fingerprint()),
                    new Site(s.x(), s.y(), s.z(), "hearth", s.width(), s.depth(), s.wood(), s.decor(),
                            s.finish(), s.count(), s.fingerprint()),
                    new Site(0, s.y(), 35, s.style(), s.width(), s.depth(), s.wood(), s.decor(),
                            s.finish(), s.count(), s.fingerprint()))) {
                assertThrows(IllegalArgumentException.class, () -> h.check(mismatch));
                assertThrows(IllegalArgumentException.class, () -> h.record(mismatch, List.of(0)));
            }
            var adjacent = new Site(1, s.y(), 35, s.style(), s.width(), s.depth(), s.wood(), s.decor(),
                    s.finish(), s.count(), s.fingerprint());
            assertTrue(h.check(adjacent).isEmpty());
            h.record(adjacent, List.of(1, 2));
            assertTrue(h.reserved(1, 65, 35));
            assertEquals(List.of(15), h.check(s));
        }
    }

    @Test void rejectCorruptIndicesAndKeepTheExistingFileForRecovery(@TempDir Path dir) throws Exception {
        var file = dir.resolve("halls.json");
        var site = site();
        try (var h = new CustomArchive(file)) {
            h.record(site, List.of(9));
            for (var invalid : List.of(List.of(9, 9), List.of(9, -1), List.of(9, site.count()), List.of(2, 8)))
                assertThrows(IllegalArgumentException.class, () -> h.record(site, invalid));
            assertEquals(List.of(9), h.check(site));
        }
        String corrupt = Files.readString(file).replace("\"paid\":[9]", "\"paid\":[9,9]");
        Files.writeString(file, corrupt);
        assertThrows(IllegalStateException.class, () -> new CustomArchive(file));
        assertEquals(corrupt, Files.readString(file));
    }

}
