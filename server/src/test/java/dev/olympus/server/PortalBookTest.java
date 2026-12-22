package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;
import dev.olympus.server.PortalBook.Kind;
import dev.olympus.server.PortalBook.Spot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static dev.olympus.server.PortalBook.NETHER;
import static dev.olympus.server.PortalBook.OVERWORLD;
import static org.junit.jupiter.api.Assertions.*;

class PortalBookTest {
    private static final UUID SCOUT = new Agent("Atlas", "Atlas").id();
    private static final Point HERE = new Point(0, 64, 0);
    @TempDir Path root;

    private static Spot spot(Kind kind, String dimension, int x, int away, long seen) {
        return new Spot(kind, dimension, new Point(x, 64, 0), new Point(x, 64, away), SCOUT, seen);
    }

    @Test void portalsSurviveARestartInTheirOwnDimension() {
        var home = spot(Kind.PORTAL, OVERWORLD, 40, 1, 100);
        var other = spot(Kind.PORTAL, OVERWORLD, 90, 1, 100);
        var nether = spot(Kind.PORTAL, NETHER, 5, 1, 100);
        try (var book = new PortalBook(root)) {
            assertTrue(book.record(home));
            assertTrue(book.record(other));
            assertTrue(book.record(nether));
            assertTrue(book.record(spot(Kind.LAVA, OVERWORLD, 10, 3, 100)));
            assertFalse(book.record(new Spot(Kind.PORTAL, OVERWORLD, new Point(200, 64, 0), new Point(200, 64, 1),
                    UUID.randomUUID(), 1)));
        }
        try (var book = new PortalBook(root)) {
            assertEquals(home, book.nearest(Kind.PORTAL, OVERWORLD, HERE, 400, s -> true));
            assertEquals(other, book.nearest(Kind.PORTAL, OVERWORLD, HERE, 400, s -> !s.equals(home)));
            assertEquals(nether, book.nearest(Kind.PORTAL, NETHER, HERE, 400, s -> true));
            assertNull(book.nearest(Kind.PORTAL, OVERWORLD, HERE, 39, s -> true));
            book.forget(home);
        }
        try (var book = new PortalBook(root)) {
            assertEquals(other, book.nearest(Kind.PORTAL, OVERWORLD, HERE, 400, s -> true));
        }
    }

    @Test void aHousePortalIsRememberedUntilItStandsOrFailsThreeTimes() {
        var first = new PortalCourt(0, 64, 0, 7, 7, 3, 0);
        var second = new PortalCourt(60, 64, 0, 11, 7, null, null);
        try (var book = new PortalBook(root)) {
            assertFalse(book.wished());
            book.wish(true);
        }
        try (var book = new PortalBook(root)) {
            // Ordered with the house, which is still going up after a restart.
            assertTrue(book.wished());
            book.wish(false);
            book.plan(first);
            book.plan(second);
            book.plan(second);
        }
        try (var book = new PortalBook(root)) {
            assertFalse(book.wished());
            assertEquals(first, book.court(5, 5, 96));
            assertEquals(second, book.court(70, 0, 96));
            assertNull(book.court(500, 500, 96));
            book.built(first);
            assertEquals(second, book.court(5, 5, 96));
            book.missed(second);
            book.missed(book.court(5, 5, 96));
        }
        try (var book = new PortalBook(root)) {
            assertEquals(2, book.court(5, 5, 96).misses());
            book.missed(book.court(5, 5, 96));
            assertNull(book.court(5, 5, 96));
        }
    }

    @Test void aDistantGlanceNeverReplacesTheStepInFront() {
        try (var book = new PortalBook(root)) {
            assertTrue(book.record(spot(Kind.PORTAL, OVERWORLD, 40, 60, 100)));
            assertFalse(book.nearest(Kind.PORTAL, OVERWORLD, HERE, 400, s -> true).close());
            // The same portal, now from the doorstep. Not new, but better.
            assertFalse(book.record(spot(Kind.PORTAL, OVERWORLD, 41, 1, 200)));
            assertTrue(book.nearest(Kind.PORTAL, OVERWORLD, HERE, 400, s -> true).close());
            assertFalse(book.record(spot(Kind.PORTAL, OVERWORLD, 40, 80, 9000)));
            var kept = book.nearest(Kind.PORTAL, OVERWORLD, HERE, 400, s -> true);
            assertTrue(kept.close());
            assertEquals(9000, kept.seen());
        }
    }

    @Test void theBookIsBounded() {
        try (var book = new PortalBook(root)) {
            for (int i = 0; i < 80; i++) assertTrue(book.record(spot(Kind.LAVA, OVERWORLD, i * 20, 4, i)));
            // The oldest went first.
            assertEquals(32 * 20, book.nearest(Kind.LAVA, OVERWORLD, HERE, 5000, s -> true).at().x());
        }
    }

    @Test void malformedOrForeignDataIsNeverUsedOrOverwritten() throws IOException {
        var file = root.resolve("olympus-portals.json");
        try (var book = new PortalBook(root)) { book.record(spot(Kind.PORTAL, OVERWORLD, 40, 1, 100)); }
        String original = Files.readString(file);
        for (String invalid : List.of(original.replace(OVERWORLD, "minecraft:the_end"),
                original.replace(WorldIdentity.open(root).toString(), UUID.randomUUID().toString()),
                original.replace(SCOUT.toString(), UUID.randomUUID().toString()),
                original.replace("\"version\": 1", "\"version\": 2").replace("\"version\":1", "\"version\":2"),
                original.substring(0, original.length() / 2), "[]", "")) {
            assertNotEquals(original, invalid);
            Files.writeString(file, invalid);
            try (var book = new PortalBook(root)) {
                assertNull(book.nearest(Kind.PORTAL, OVERWORLD, HERE, 400, s -> true), invalid);
                // This session still remembers, without touching the file.
                assertTrue(book.record(spot(Kind.PORTAL, OVERWORLD, 20, 1, 5)));
                assertNotNull(book.nearest(Kind.PORTAL, OVERWORLD, HERE, 400, s -> true));
            }
            assertEquals(invalid, Files.readString(file));
        }
    }

    @Test void reportsAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> spot(Kind.PORTAL, "minecraft:the_end", 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> spot(Kind.PORTAL, OVERWORLD, 1, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> spot(Kind.LAVA, OVERWORLD, 1, 97, 1));
    }

    @Test void theAnswerNamesAPlaceOrTheNextStep() {
        assertTrue(PortalBook.reply(null, HERE).contains("build a nether portal"));
        assertEquals("The nearest portal we know is at 40, 64, 1, 40 blocks east. Say “go to the nether” and one of us will take it.",
                PortalBook.reply(spot(Kind.PORTAL, OVERWORLD, 40, 1, 1), HERE));
        assertTrue(PortalBook.reply(spot(Kind.PORTAL, OVERWORLD, 1, 1, 1), HERE).contains("right here."));
        assertTrue(PortalBook.reply(spot(Kind.PORTAL, OVERWORLD, 0, 1, 1), new Point(0, 64, 50)).contains("50 blocks north."));
        assertTrue(PortalBook.reply(spot(Kind.PORTAL, OVERWORLD, 0, 1, 1), new Point(50, 64, -50)).contains("southwest."));
    }
}
