package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NetherNotesTest {
    @TempDir Path root;

    @Test void anEmptyTripIsNotRepeatedAtOnceAndTheNextPauseIsLonger() {
        var notes = new NetherNotes();
        assertFalse(notes.resting("quartz", 0));
        notes.returned(Map.of("quartz", 0, "netherrack", 200), 1000);
        assertTrue(notes.resting("quartz", 1001));
        assertFalse(notes.resting("netherrack", 1001));
        assertEquals(NetherNotes.PAUSE, notes.pause("quartz", 1000));
        assertFalse(notes.resting("quartz", 1000 + NetherNotes.PAUSE));
        long now = 1000;
        for (long pause : new long[]{2, 4, 8, 8}) {
            now += 100_000;
            notes.returned(Map.of("quartz", 0), now);
            assertEquals(pause * NetherNotes.PAUSE, notes.pause("quartz", now));
        }
        notes.returned(Map.of("quartz", 12), now + 5);
        assertFalse(notes.resting("quartz", now + 6));
        // The first miss after a good trip counts as the first again.
        notes.returned(Map.of("quartz", 0), now + 10);
        assertEquals(NetherNotes.PAUSE, notes.pause("quartz", now + 10));
        // A clock set back does not lock the material away.
        assertFalse(notes.resting("quartz", -1_000_000));
    }

    @Test void findsAreBoundedSpreadOutAndForgottenOnceVisited() {
        var notes = new NetherNotes();
        for (int i = 0; i < 40; i++) notes.left("quartz", new Point(i * 20, 60, 0));
        assertEquals(NetherNotes.PER_ITEM, notes.finds().size());
        notes.left("quartz", new Point(39 * 20 + 3, 60, 0));
        assertEquals(NetherNotes.PER_ITEM, notes.finds().size());
        notes.left("glowstone_dust", new Point(39 * 20 + 3, 60, 0));
        notes.left("diamond", new Point(0, 60, 0));
        assertEquals(NetherNotes.PER_ITEM + 1, notes.finds().size());
        var here = new Point(39 * 20, 60, 0);
        assertEquals(List.of(new Point(780, 60, 0), new Point(760, 60, 0)), notes.near(here, 25, "quartz"::equals));
        notes.visited(here);
        assertEquals(List.of(new Point(760, 60, 0)), notes.near(here, 25, "quartz"::equals));
        assertTrue(notes.near(here, 25, "glowstone_dust"::equals).isEmpty());
    }

    @Test void theyAreKeptWithThePortalsAndOlderFilesStillLoad() throws Exception {
        try (var book = new PortalBook(root)) {
            book.notes().left("quartz", new Point(5, 60, 5));
            book.notes().returned(Map.of("glowstone_dust", 0), 50);
            book.noted();
        }
        Path file;
        try (var files = Files.walk(root)) { file = files.filter(f -> f.getFileName().toString().equals("olympus-portals.json")).findFirst().orElseThrow(); }
        try (var book = new PortalBook(root)) {
            assertEquals(1, book.notes().finds().size());
            assertTrue(book.notes().resting("glowstone_dust", 60));
        }
        var tree = com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        tree.remove("finds");
        tree.remove("misses");
        Files.writeString(file, tree.toString());
        try (var book = new PortalBook(root)) {
            assertTrue(book.notes().finds().isEmpty());
            assertFalse(book.notes().resting("glowstone_dust", 60));
        }
    }
}
