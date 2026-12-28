package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;
import dev.olympus.server.TreeBook.Page;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TreeBookTest {
    private static final UUID WORKER = new Agent("Atlas", "Atlas").id();
    private static final int[] TRUNK = {0, 0, 0, 0, 1, 0}, CROWN = {0, 5, 0, 1, 6, -1}, NONE = {};
    @TempDir Path root;

    private static Page page(UUID worker, int x) {
        return new Page("minecraft:acacia_log", new Point(x, 64, -20), TRUNK, CROWN, new int[]{0, 2, 0},
                new int[]{0, 0, 0}, new int[]{2, 0, 1}, worker, 2, 1200, 90_000);
    }

    @Test void aHalfCutTreeSurvivesARestartWithEverythingTheWorkerSaw() {
        try (var book = new TreeBook(root)) {
            assertTrue(book.pages().isEmpty());
            book.write(List.of(page(WORKER, 10), page(null, 50)));
        }
        try (var book = new TreeBook(root)) {
            assertEquals(2, book.pages().size());
            var tree = book.pages().getFirst();
            assertEquals("minecraft:acacia_log", tree.wood());
            assertEquals(new Point(10, 64, -20), tree.root());
            assertArrayEquals(TRUNK, tree.cut());
            assertArrayEquals(CROWN, tree.seen());
            assertArrayEquals(new int[]{0, 2, 0}, tree.steps());
            assertArrayEquals(new int[]{0, 0, 0}, tree.base());
            assertArrayEquals(new int[]{2, 0, 1}, tree.stance());
            assertEquals(WORKER, tree.worker());
            assertEquals(2, tree.misses());
            assertEquals(1200, tree.retry());
            assertEquals(90_000, tree.expires());
            assertNull(book.pages().getLast().worker());
            book.write(List.of());
        }
        try (var book = new TreeBook(root)) { assertTrue(book.pages().isEmpty()); }
    }

    @Test void anOldWorldWithoutTheFileStartsEmpty() throws IOException {
        Files.writeString(root.resolve("olympus-world-id"), UUID.randomUUID().toString());
        try (var book = new TreeBook(root)) { assertTrue(book.pages().isEmpty()); }
        assertTrue(Files.isRegularFile(root.resolve("olympus-trees.json")));
    }

    @Test void aDamagedOrForeignFileIsLeftAloneAndTheSessionGoesOn() throws IOException {
        var file = root.resolve("olympus-trees.json");
        String good;
        try (var book = new TreeBook(root)) { book.write(List.of(page(WORKER, 10))); }
        good = Files.readString(file);
        for (var bad : List.of("", "{", "null", "[]", good.substring(0, good.length() / 2),
                good.replace("\"version\":1", "\"version\":2"),
                good.replace(Files.readString(root.resolve("olympus-world-id")), UUID.randomUUID().toString()),
                good.replace(WORKER.toString(), UUID.randomUUID().toString()),
                good.replace("minecraft:acacia_log", "minecraft:acacia log"),
                good.replace("\"cut\":[0,0,0,0,1,0]", "\"cut\":[0,0,0,0,1]"),
                good.replace("\"seen\":[0,5,0,1,6,-1]", "\"seen\":[0,5,0,900,6,-1]"),
                good.replace("\"seen\":[0,5,0,1,6,-1]", "\"seen\":null"),
                good.replace("\"misses\":2", "\"misses\":-2"))) {
            assertNotEquals(good, bad);
            Files.writeString(file, bad);
            try (var book = new TreeBook(root)) {
                assertTrue(book.pages().isEmpty(), bad);
                book.write(List.of(page(WORKER, 30)));
                assertEquals(1, book.pages().size());
            }
            assertEquals(bad, Files.readString(file), "Overwrote a file nobody could read");
        }
        Files.writeString(file, good);
        try (var book = new TreeBook(root)) { assertEquals(1, book.pages().size()); }
    }

    @Test void theBookStaysSmall() {
        try (var book = new TreeBook(root)) { book.write(Collections.nCopies(TreeBook.LIMIT, page(WORKER, 1))); }
        try (var book = new TreeBook(root)) { assertEquals(TreeBook.LIMIT, book.pages().size()); }
        assertThrows(IllegalArgumentException.class, () -> new Page("minecraft:oak_log", new Point(0, 64, 0),
                new int[3 * (TreeShape.LIMIT + 1)], NONE, NONE, null, null, null, 0, 0, 0));
    }

    @Test void aBookFullOfGiantTreesStillOpens() {
        // The longest numbers a page can hold, in every cell it can hold.
        var cells = new int[3 * TreeShape.LIMIT];
        for (int i = 0; i < cells.length; i++) cells[i] = i % 3 == 1 ? -40 : -16;
        var full = new Page("minecraft:dark_oak_log", new Point(-29_999_999, -63, -29_999_999), cells, cells,
                java.util.Arrays.copyOf(cells, 3 * 28), new int[] {-16, -40, -16}, new int[] {-16, -40, -16}, WORKER, 1000,
                Long.MAX_VALUE, Long.MAX_VALUE);
        try (var book = new TreeBook(root)) { book.write(Collections.nCopies(TreeBook.LIMIT, full)); }
        try (var book = new TreeBook(root)) { assertEquals(TreeBook.LIMIT, book.pages().size()); }
    }

    @Test void aTripForWoodTakesNoTreeThatNobodyGotTo() {
        assertTrue(TreeBook.onTheWay(0), "a tree that somebody was called away from");
        assertFalse(TreeBook.onTheWay(1));
        assertFalse(TreeBook.onTheWay(3));
    }

    @Test void fruitlessVisitsGetRarer() {
        assertEquals(0, TreeBook.pause(0));
        for (int i = 1; i < 6; i++) assertTrue(TreeBook.pause(i) < TreeBook.pause(i + 1));
        assertEquals(TreeBook.pause(6), TreeBook.pause(500));
        // All visits to a crown nobody can reach, until its page expires.
        long spent = 0;
        int visits = 0;
        while (spent < TreeBook.KEPT) spent += TreeBook.pause(++visits);
        assertTrue(visits <= 9, "visits=" + visits);
    }

    @Test void onlyACrownOutOfReachNeedsLogsToClimb() {
        assertEquals(0, TreeBook.lifts(64, 66));
        assertEquals(0, TreeBook.lifts(64, 70));
        assertEquals(1, TreeBook.lifts(64, 71));
        assertEquals(4, TreeBook.lifts(64, 74));
    }

    @Test void mostOfTheCrewKeepsItsOwnWork() {
        assertEquals(1, TreeBook.helpers(1));
        assertEquals(1, TreeBook.helpers(5));
        assertEquals(2, TreeBook.helpers(10));
        assertEquals(4, TreeBook.helpers(26));
    }
}
