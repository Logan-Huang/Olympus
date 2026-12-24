package dev.olympus.server;

import dev.olympus.server.SharedStations.Station;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class TableBookTest {
    @TempDir Path root;

    private static Station table(int x) { return new Station("minecraft:overworld", false, x, 64, -20); }

    @Test void aTableLeftBehindIsStillKnownAfterARestartAndGoneOncePacked() {
        try (var book = new TableBook(root)) {
            assertTrue(book.tables().isEmpty());
            book.write(List.of(table(10), table(50)));
        }
        try (var book = new TableBook(root)) {
            assertEquals(List.of(table(10), table(50)), book.tables());
            book.write(List.of(table(50)));
        }
        try (var book = new TableBook(root)) {
            assertEquals(List.of(table(50)), book.tables());
            book.write(List.of());
        }
        try (var book = new TableBook(root)) { assertTrue(book.tables().isEmpty()); }
    }

    @Test void aFileThatIsNotOursIsLeftAloneAndTheSessionGoesOn() throws IOException {
        var file = root.resolve("olympus-tables.json");
        try (var book = new TableBook(root)) { book.write(List.of(table(10))); }
        String good = Files.readString(file), entry = good.substring(good.indexOf("[{") + 1, good.indexOf("}]") + 1);
        var many = String.join(",", IntStream.rangeClosed(0, SharedStations.LIMIT).mapToObj(i -> entry.replace("\"x\":10", "\"x\":" + i)).toList());
        for (String bad : List.of("not json", "{}", good.replace("\"version\":1", "\"version\":2"),
                good.replaceAll("\"world\":\"[^\"]+\"", "\"world\":\"" + UUID.randomUUID() + "\""),
                good.replace("\"furnace\":false", "\"furnace\":true"), good.replace("minecraft:overworld", "../elsewhere"),
                good.replace("\"x\":10", "\"x\":2000000000"), good.replace(entry, entry + "," + entry), good.replace(entry, "null"),
                good.replace(entry, many))) {
            assertNotEquals(good, bad);
            Files.writeString(file, bad);
            try (var book = new TableBook(root)) {
                assertTrue(book.tables().isEmpty(), bad);
                book.write(List.of(table(7)));
                assertEquals(List.of(table(7)), book.tables());
            }
            assertEquals(bad, Files.readString(file));
        }
    }
}
