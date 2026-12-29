package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class GroundBookTest {
    @TempDir Path root;

    private static LandMap seen() {
        var land = new LandMap();
        land.seen(-9, 70, 3, "grass_block");
        land.seen(-8, 71, 2, "stone");
        land.seen(-20, 63, 40, "sand");
        land.seen(-20, 62, 41, "water");
        return land;
    }

    private LandMap reopen() {
        var land = new LandMap();
        try (var book = new GroundBook(root, land)) { return land; }
    }

    @Test void aRestartForgetsNothing() {
        LandMap land = seen(), first = new LandMap();
        try (var book = new GroundBook(root, first)) { first.restore(land.save()); }
        var back = reopen();
        assertArrayEquals(land.save(), back.save());
        assertEquals(71, back.under(-9, 3, 78));
        assertEquals(DistrictLayout.UNKNOWN, back.under(-9, 4, 78));
        assertEquals(71, back.at(-8, 2).y());
        assertTrue(back.at(-20, 40).sand() && !back.at(-20, 40).firm() && back.wet(-20, 41) && !back.wet(-20, 40));
        assertEquals(DistrictLayout.UNKNOWN, back.under(-20, 40, 78), "Sand and water have no height");
    }

    @Test void aFullMapFitsAndTheOldestGroundGoesFirstAfterARestartToo() {
        var land = new LandMap();
        try (var book = new GroundBook(root, land)) {
            for (int i = 0; i < LandMap.MOST; i++) land.seen(-29_000_000 + 4 * i, -60, 29_000_000, i % 2 == 0 ? "dirt" : "sand");
        }
        var back = reopen();
        assertEquals(LandMap.MOST, back.size());
        back.seen(0, 70, 0, "dirt");
        assertEquals(LandMap.MOST, back.size());
        assertNull(back.at(-29_000_000, 29_000_000));
        assertNotNull(back.at(-29_000_000 + 4, 29_000_000));
    }

    @Test void onlySomethingNewIsWorthWriting() throws Exception {
        var land = new LandMap();
        var file = root.resolve("olympus-ground.json");
        try (var book = new GroundBook(root, land)) {
            book.tick(0);
            land.seen(0, 70, 0, "dirt");
            book.tick(1);
            for (int i = 0; i < 400 && Files.notExists(file); i++) Thread.sleep(5);
            assertTrue(Files.readString(file).contains("[0,0,0,0,70]"));
            long news = land.news();
            land.seen(0, 70, 0, "dirt");
            land.seen(1, 69, 1, "dirt");
            land.seen(0, 72, 0, "oak_leaves");
            assertEquals(news, land.news(), "Nothing that nobody knew");
            land.seen(0, 71, 0, "dirt");
            assertNotEquals(news, land.news());
        }
        assertEquals(72, reopen().under(0, 0, 78), "The last thing seen before the end counts as well");
    }

    @Test void aFileThatIsBrokenOrFromAnotherWorldIsLeftAloneAndTheCrewKnowsNothing() throws IOException {
        var file = root.resolve("olympus-ground.json");
        var first = new LandMap();
        try (var book = new GroundBook(root, first)) { first.seen(0, 70, 0, "dirt"); }
        String good = Files.readString(file), entry = "0,0,0,0,70";
        assertTrue(good.contains("[" + entry + "]"), good);
        var many = IntStream.rangeClosed(0, LandMap.MOST).mapToObj(i -> i + ",0,0,0,70").collect(Collectors.joining(","));
        for (String bad : List.of("not json", "{}", "", good.substring(0, good.length() - 4), good.replace("\"version\":1", "\"version\":2"),
                good.replaceAll("\"world\":\"[^\"]+\"", "\"world\":\"" + UUID.randomUUID() + "\""),
                good.replace(entry, "0,0,0,0"), good.replace(entry, entry + "," + entry), good.replace(entry, many), good.replace("[" + entry + "]", "null"),
                good.replace(entry, "8000000,0,0,0,70"), good.replace(entry, "0,0,2,0,70"), good.replace(entry, "0,0,0,65536,70"), good.replace(entry, "0,0,0,0,5000"),
                good.replace(entry, "0,0,0,0,\"x\""))) {
            assertNotEquals(good, bad);
            Files.writeString(file, bad);
            var land = new LandMap();
            try (var book = new GroundBook(root, land)) {
                assertEquals(0, land.size(), bad.substring(0, Math.min(200, bad.length())));
                land.seen(4, 80, 4, "stone");
                book.tick(10_000);
                assertEquals(81, land.under(4, 4, 88), "What it sees now counts all the same");
            }
            assertEquals(bad, Files.readString(file));
        }
    }
}
