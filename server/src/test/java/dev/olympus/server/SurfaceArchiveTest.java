package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class SurfaceArchiveTest {
    private static final String PIXELS = Base64.getEncoder().withoutPadding().encodeToString(new byte[512]);

    @Test void latestMapSurvivesShutdownOnlyForTheSameWorld(@TempDir Path root) throws IOException {
        var archive = new SurfaceArchive(root);
        assertTrue(archive.restore().isEmpty());
        var before = new LiveSurface.Tile(-1, -4, PIXELS);
        var after = List.of(before, new LiveSurface.Tile(10, 15, PIXELS));
        archive.save(List.of(before), false);
        archive.save(after, true);
        var restart = new SurfaceArchive(root);
        assertEquals(after, restart.restore());
        restart.save(after, true);

        var file = root.resolve("olympus-surface.json");
        var good = Files.readString(file);
        Files.writeString(root.resolve("olympus-world-id"), UUID.randomUUID().toString());
        var otherWorld = new SurfaceArchive(root);
        assertTrue(otherWorld.restore().isEmpty());
        otherWorld.save(List.of(), true);
        assertEquals(good, Files.readString(file));
    }

    @Test void badCoordinatesEncodingAndRepeatedChunksNeverReachTheDesktop(@TempDir Path root) throws IOException {
        var file = root.resolve("olympus-surface.json");
        var tile = new LiveSurface.Tile(4, 6, PIXELS);
        for (var invalid : List.of(List.of(tile, tile), List.of(new LiveSurface.Tile(1_875_000, 0, PIXELS)),
                List.of(new LiveSurface.Tile(0, 0, PIXELS.substring(1))),
                List.of(new LiveSurface.Tile(0, 0, "/" + PIXELS.substring(1))))) {
            new SurfaceArchive(root).save(invalid, true);
            var bad = Files.readString(file);
            var restart = new SurfaceArchive(root);
            assertTrue(restart.restore().isEmpty());
            restart.save(List.of(tile), true);
            assertEquals(bad, Files.readString(file));
            Files.delete(file);
        }
    }

    @Test void fullMapLeavesOverOneMiBForOtherNativeTelemetry(@TempDir Path root) throws IOException {
        var tiles = IntStream.range(0, SurfaceArchive.CAPACITY)
                .mapToObj(i -> new LiveSurface.Tile(-1_875_000 + i, -1_875_000, PIXELS)).toList();
        var surface = new LiveSurface.Surface(java.util.Collections.nCopies(64, 0xffffff), tiles);
        var file = root.resolve("surface-frame.json");
        new LiveSnapshotWriter<LiveSurface.Surface>(file).finish(surface);
        assertTrue(Files.size(file) < 920 * 1024);
        new SurfaceArchive(root).save(tiles, true);
        assertTrue(Files.size(root.resolve("olympus-surface.json")) < 1_048_576);
        var restart = new SurfaceArchive(root);
        assertEquals(tiles, restart.restore());
        restart.save(tiles, true);
    }
}
