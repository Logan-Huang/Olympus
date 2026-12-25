package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class LiveSnapshotTest {
    @Test void captureDetachesNestedValuesFromTheServerThread() {
        var crew = new ArrayList<>(List.of("Atlas"));
        var materials = new HashMap<>(Map.of("oak_planks", 1));
        var blocks = new ArrayList<>(List.of(new LiveSnapshot.Block(0, 0, 1, "oak_planks", "WALL")));
        var project = new LiveSnapshot.Project("Shelter", "placing", crew, 0, 1, 2, 3, 4, materials, blocks, java.util.List.of(), false);
        var inventory = new ArrayList<>(List.of(new LiveSnapshot.Stack("oak_log", 4, 0)));
        var gear = new HashMap<>(Map.of("mainhand", "oak_log"));
        var member = new LiveSnapshot.Member("Atlas", new Agent("Atlas", "Atlas").id().toString(), "Atlas",
                true, "idle", false, false, 20f, 20, 1d, 2d, 3d, "minecraft:overworld", inventory, gear, "manual", "balanced", null, null);
        crew.clear();
        materials.clear();
        blocks.clear();
        inventory.clear();
        gear.clear();

        assertEquals(List.of("Atlas"), project.workers());
        assertEquals(1, project.materials().get("oak_planks"));
        assertEquals("wall", project.blocks().getFirst().role());
        assertEquals(4, member.inventory().getFirst().count());
        assertEquals("oak_log", member.equipment().get("mainhand"));
        assertThrows(UnsupportedOperationException.class, () -> project.blocks().clear());
    }

    @Test void shutdownReplacesStaleAndPendingFramesWithTheFinalOfflineState(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("olympus-live.json");
        Files.writeString(file, "old");
        var writer = new LiveSnapshotWriter<LiveSnapshot.Frame>(file);
        for (int i = 0; i < 100; i++) writer.publish(frame(i, true));
        writer.finish(frame(100, false));

        var json = Files.readString(file);
        assertTrue(json.contains("\"version\":1"));
        assertTrue(json.contains("\"timestamp\":100"));
        assertTrue(json.contains("\"online\":false"));
        assertTrue(json.contains("\"stopped\":true"));
        assertFalse(json.contains("\"project\""));
        try (var entries = Files.list(directory)) {
            assertEquals(List.of(file), entries.toList());
        }
    }

    @Test void transientSharingViolationDoesNotLoseTheLastReply(@TempDir Path directory) throws IOException {
        Path inbox = Files.writeString(directory.resolve("inbox.json"), "pending");
        Path update = Files.writeString(directory.resolve("update.tmp"), "succeeded");
        var attempts = new AtomicInteger();
        LiveSnapshotWriter.replace(() -> {
            assertEquals("pending", Files.readString(inbox));
            if (attempts.incrementAndGet() < 3) throw new AccessDeniedException(inbox.toString());
            Files.move(update, inbox, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        });
        assertEquals(3, attempts.get());
        assertEquals("succeeded", Files.readString(inbox));
    }

    @Test void retriesAreBoundedAndLimitedToAccessDenials() {
        var attempts = new AtomicInteger();
        var denied = new AccessDeniedException("inbox");
        assertSame(denied, assertThrows(AccessDeniedException.class, () -> LiveSnapshotWriter.replace(() -> {
            attempts.incrementAndGet();
            throw denied;
        })));
        assertEquals(6, attempts.get());
        attempts.set(0);
        assertThrows(IOException.class, () -> LiveSnapshotWriter.replace(() -> {
            attempts.incrementAndGet();
            throw new IOException("disk full");
        }));
        assertEquals(1, attempts.get());
    }

    private static LiveSnapshot.Frame frame(int index, boolean online) {
        return new LiveSnapshot.Frame(1, index, online, !online, "test", "minecraft:overworld",
                0, index, online ? 20 : 0, 5, 100, 512, "off",
                List.of(), List.of(), List.of(), List.of(), List.of(), null, "auto", "balanced", 0, 0, 0, null, List.of(), List.of(), 0, null, List.of(), null, List.of(), null, List.of(), null);
    }
}
