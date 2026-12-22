package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;
import dev.olympus.server.LandmarkBook.Kind;
import dev.olympus.server.LandmarkBook.Report;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static dev.olympus.server.LandmarkBook.OVERWORLD;
import static org.junit.jupiter.api.Assertions.*;

class LandmarkBookTest {
    @Test void switchToLocalWorkAfterThreeFruitlessWalksFromOnePerch() {
        var perch = new Point(68, 124, 2);
        var side = new Point(68, 124, 5);
        var next = new Point(69, 124, 6);
        var failed = LandmarkBook.BlockedApproach.miss(null, perch, 100);
        failed = LandmarkBook.BlockedApproach.miss(failed, side, 900);
        assertFalse(failed.tryLocal(perch, 910));
        failed = LandmarkBook.BlockedApproach.miss(failed, perch, 1400);
        assertTrue(failed.tryLocal(side, 1500));
        assertFalse(failed.tryLocal(next, 1500));
        assertFalse(failed.tryLocal(perch, 3201));
        assertEquals(1, LandmarkBook.BlockedApproach.miss(failed, next, 1500).attempts());
    }

    private static final UUID SCOUT = new Agent("Atlas", "Atlas").id();
    private static final Point HERE = new Point(0, 64, 0);
    @TempDir Path root;

    private static Report sight(Kind kind, int x) {
        return new Report(kind, new Point(x + 1, 64, 0), new Point(x, 64, 0), SCOUT, 100);
    }

    @Test void sharedMineHasARealDescentAndIsDistinctFromNaturalCaves() {
        assertThrows(IllegalArgumentException.class, () -> sight(Kind.STAIR, 0));
        var mine = new Report(Kind.STAIR, new Point(1, 63, 0), HERE, SCOUT, 100);
        try (var book = new LandmarkBook(root)) {
            assertTrue(book.record(mine));
            assertFalse(book.record(new Report(Kind.STAIR, new Point(2, 62, 0), mine.target(), SCOUT, 120)));
            assertTrue(book.record(sight(Kind.CAVE, 1)));
        }
        try (var book = new LandmarkBook(root)) {
            assertEquals(mine, book.nearest(OVERWORLD, HERE, 24001, Kind.STAIR, r -> true));
            assertEquals(sight(Kind.CAVE, 1), book.nearest(OVERWORLD, HERE, 24001, Kind.CAVE, r -> true));
            assertNull(book.nearest(OVERWORLD, HERE, 720101, Kind.STAIR, r -> true));
        }
    }

    @Test void reloadAndChooseTheClosestEligibleSite() {
        var a = sight(Kind.CAVE, 6);
        var b = sight(Kind.CAVE, 26);
        try (var book = new LandmarkBook(root)) {
            assertFalse(book.record(new Report(Kind.CAVE, new Point(1, 64, 0), HERE, UUID.randomUUID(), 1)));
            assertTrue(book.record(a));
            assertFalse(book.record(sight(Kind.CAVE, 7)));
            assertTrue(book.record(b));
            assertTrue(book.record(sight(Kind.IRON, 5)));
            book.flush(120);
        }
        try (var book = new LandmarkBook(root)) {
            assertEquals(a, book.nearest(OVERWORLD, HERE, 120, Kind.CAVE, r -> true));
            assertEquals(b, book.nearest(OVERWORLD, HERE, 120, Kind.CAVE, r -> !r.equals(a)));
            assertNull(book.nearest("minecraft:the_nether", HERE, 120, Kind.CAVE, r -> true));
            assertNull(book.nearest(OVERWORLD, new Point(0, -41, 0), 120, Kind.CAVE, r -> true));
            assertNull(book.nearest(OVERWORLD, new Point(0, 64, 129), 120, Kind.CAVE, r -> true));
            assertNull(book.nearest(OVERWORLD, HERE, 99, Kind.CAVE, r -> true));
            assertNull(book.nearest(OVERWORLD, HERE, 24101, Kind.IRON, r -> true));
            assertNull(book.nearest(OVERWORLD, HERE, 720101, Kind.CAVE, r -> true));
            book.forget(a);
        }
        try (var book = new LandmarkBook(root)) {
            assertEquals(b, book.nearest(OVERWORLD, HERE, 120, Kind.CAVE, r -> true));
        }
    }

    @Test void aViewDownAnExcavatedStairDoesNotRelabelItAsANaturalCave() {
        var cut = new Report(Kind.STAIR, new Point(1, 63, 0), HERE, SCOUT, 100);
        var sight = new Report(Kind.CAVE, cut.target(), HERE, SCOUT, 2500);
        try (var book = new LandmarkBook(root)) {
            assertTrue(book.record(cut));
            assertFalse(book.record(sight));
            assertEquals(cut, book.nearest(OVERWORLD, HERE, 2500, Kind.STAIR, r -> true));
            assertNull(book.nearest(OVERWORLD, HERE, 2500, Kind.CAVE, r -> true));
        }
    }

    @Test void malformedForeignOrUnownedDataIsNeverUsedOrOverwritten() throws IOException {
        var file = root.resolve("olympus-landmarks.json");
        try (var book = new LandmarkBook(root)) { book.record(sight(Kind.CAVE, 6)); }
        String original = Files.readString(file);
        for (String invalid : List.of(original.replace(OVERWORLD, "minecraft:the_end"),
                original.replace(WorldIdentity.open(root).toString(), UUID.randomUUID().toString()),
                original.replace(SCOUT.toString(), UUID.randomUUID().toString()),
                original.replace("\"x\":7", "\"x\":99"), "{", " ".repeat(65537))) {
            assertNotEquals(original, invalid);
            Files.writeString(file, invalid);
            try (var book = new LandmarkBook(root)) {
                assertNull(book.nearest(OVERWORLD, HERE, 120, Kind.CAVE, r -> true));
                assertTrue(book.record(sight(Kind.CAVE, 26)));
            }
            assertEquals(invalid, Files.readString(file));
        }
    }

    @Test void boundedReportsAndWalkableApproaches() {
        assertThrows(IllegalArgumentException.class, () -> new Report(Kind.CAVE, HERE, HERE, SCOUT, 1));
        assertThrows(IllegalArgumentException.class, () ->
                new Report(Kind.CAVE, new Point(1, 65, 0), HERE, SCOUT, 1));
        try (var book = new LandmarkBook(root)) {
            book.record(sight(Kind.BENCH, -1));
            for (int x = 0; x < 80; x++) book.record(sight(Kind.ROCK, x));
            assertEquals(sight(Kind.ROCK, 56), book.nearest(OVERWORLD, HERE, 100, Kind.ROCK, r -> true));
            assertEquals(sight(Kind.BENCH, -1), book.nearest(OVERWORLD, HERE, 100, Kind.BENCH, r -> true));
        }
    }
}
