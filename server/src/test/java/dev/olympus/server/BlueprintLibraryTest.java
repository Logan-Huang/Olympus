package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

final class BlueprintLibraryTest {
    @Test void allHeadingsAgreeAndTheWorkerBudgetsIncludeEveryCellExactlyOnce() {
        for (int width = 3; width <= 7; width++) for (int depth = 4; depth <= 7; depth++) {
            for (int heading = 0; heading < 4; heading++) {
                var plan = Blueprint.starter(width, depth, "birch", heading);
                var work = new BuildLayout(plan, true);
                assertTrue(work.supported());
                var budget = new TreeMap<String, Integer>();
                var cells = new HashSet<Blueprint.Block>();
                for (int i = 0; i < 3; i++) {
                    work.cost(i).forEach((item, count) -> budget.merge(item, count, Integer::sum));
                    for (var x : work.columns(i)) {
                        for (var b : work.local().blocks()) if (x == b.x()) assertTrue(cells.add(work.world(b)));
                    }
                }
                assertEquals(new HashSet<>(plan.blocks()), cells);
                assertEquals(plan.materials(), budget);
                assertEquals(depth + 2, work.plankCount(0));
            }
        }
        assertFalse(new BuildLayout(Blueprint.starter(8, 8, "birch", 0), true).supported());
    }

    @Test void fileSelectionIsClosedAndBounded(@TempDir Path config) throws IOException {
        var dir = Files.createDirectory(config.resolve("olympus-blueprints"));
        for (var file : List.of("/file.json", "../file.json", "a/b.json", "a\\b.json", "file.nbt.json",
                "nul.json", "COM1.schem", "a.jar", " ", "a".repeat(49) + ".json")) {
            assertThrows(IllegalArgumentException.class, () -> BlueprintLibrary.read(config, file), file);
        }
        Files.write(dir.resolve("oversize.json"), new byte[BlueprintJson.MAX_BYTES + 1]);
        Files.write(dir.resolve("invalid.json"), new byte[]{(byte) 0xff});
        assertThrows(IOException.class, () -> BlueprintLibrary.read(config, "oversize.json"));
        assertThrows(IOException.class, () -> BlueprintLibrary.read(config, "invalid.json"));
    }

    @Test @DisabledOnOs(OS.WINDOWS)
    void bothFolderAndFileLinksAreRejected(@TempDir Path root) throws IOException {
        var config = Files.createDirectory(root.resolve("config"));
        var external = Files.createDirectory(root.resolve("other"));
        var file = Files.writeString(external.resolve("oak.json"), Blueprint.starter("oak").toJson());
        var dir = Files.createSymbolicLink(config.resolve("olympus-blueprints"), external);
        assertThrows(IOException.class, () -> BlueprintLibrary.read(config, "oak.json"));
        Files.delete(dir);
        Files.createDirectory(dir);
        Files.createSymbolicLink(dir.resolve("oak.json"), file);
        assertThrows(IOException.class, () -> BlueprintLibrary.read(config, "oak.json"));
    }

    @Test void previewIsAnImmutableChoiceAndRejectedFilesCannotRunOldWork(@TempDir Path config)
            throws IOException, InterruptedException {
        var dir = Files.createDirectory(config.resolve("olympus-blueprints"));
        var file = Files.writeString(dir.resolve("oak.json"), Blueprint.starter("oak").toJson());
        try (var library = new BlueprintLibrary(config)) {
            library.preview("oak.json");
            assertThrows(IllegalStateException.class, () -> library.preview("oak.json"));
            await(library);
            Files.delete(file);
            assertEquals(Blueprint.starter("oak").blocks(), library.selection().plan().blocks());
            library.preview("oak.json");
            assertNull(library.selection());
            await(library);
            assertNull(library.selection());
            assertTrue(library.status().contains("rejected"));
            assertTrue(library.design(12, 6, "birch", 1).contains("preview only"));
        }
    }

    private void await(BlueprintLibrary library) throws InterruptedException {
        long start = System.nanoTime();
        while (library.poll() == null) {
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(3));
            Thread.sleep(5);
        }
    }
}
