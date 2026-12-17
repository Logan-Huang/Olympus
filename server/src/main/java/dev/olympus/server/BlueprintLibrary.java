package dev.olympus.server;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** Administrator-selected local data only. A failed or pending import invalidates the previous preview. */
final class BlueprintLibrary implements AutoCloseable {
    private static final Pattern FILE = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_-]{0,47}\\.(?:json|nbt|schem|litematic)");
    private static final Pattern DEVICE = Pattern.compile("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])\\..*");
    private final Path config;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofVirtual()
            .name("Olympus preview").factory());
    private CompletableFuture<Selection> pending;
    private Selection selected;
    private String error;
    private long revision;

    long revision() { return revision; }

    record Selection(String name, Blueprint plan) {
        String state() {
            return new BuildLayout(plan, true).supported() ? "preview ready" : "preview only, unsupported work layout";
        }

        String status() {
            return name + " " + plan.width() + "x" + plan.depth() + " | " + state() + " | " + plan.materials();
        }

        LiveSnapshot.Project snapshot() {
            var cells = plan.blocks().stream().map(b ->
                    new LiveSnapshot.Block(b.x(), b.y(), b.z(), b.item(), b.role().name())).toList();
            return new LiveSnapshot.Project(name, state(), List.of(), 0, cells.size(), null, null, null,
                    plan.materials(), cells, List.of(), plan.automatic());
        }
    }

    BlueprintLibrary(Path config) { this.config = config; }

    private void begin() {
        if (pending != null) throw new IllegalStateException("A preview is still loading");
        revision++;
        selected = null;
        error = null;
    }

    String design(int width, int depth, String wood, int turns) {
        begin();
        selected = new Selection("Custom shelter", Blueprint.starter(width, depth, wood, turns));
        return selected.status();
    }

    String house(String style, int width, int depth, String wood, int turns) {
        begin();
        if (!HouseStyle.accepts(style, width, depth, wood, turns)) {
            throw new IllegalArgumentException("Use a house 5 or 7 wide and 5–7 deep, a 7×7 watchtower or a 15×9 lodge");
        }
        String name = style.equals("lodge") ? "Forest lodge" : Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
        selected = new Selection(name, Blueprint.house(style, width, depth, wood, turns));
        return selected.status();
    }

    String preview(String name) {
        begin();
        validate(name);
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                return new Selection(name, read(config, name));
            } catch (IOException | RuntimeException rejected) {
                return null;
            }
        }, worker);
        return "Loading " + name + ". Check /olympus project before building.";
    }

    String poll() {
        if (pending == null || !pending.isDone()) return null;
        selected = pending.getNow(null);
        pending = null;
        if (selected == null) error = "Blueprint rejected. Check the file, size, format and shelter rules.";
        return status();
    }

    Selection selection() { return selected; }
    boolean loading() { return pending != null; }
    void clear() {
        if (loading()) throw new IllegalStateException("Wait for the preview to finish");
        revision++;
        selected = null;
        error = null;
    }

    String status() {
        if (loading()) return "Loading blueprint";
        if (error != null) return error;
        return selected == null ? null : selected.status();
    }

    private static void validate(String name) {
        if (name == null || !FILE.matcher(name).matches() || DEVICE.matcher(name).matches()) {
            throw new IllegalArgumentException("Use a simple file name ending in .json, .nbt, .schem or .litematic");
        }
    }

    static Blueprint read(Path config, String name) throws IOException {
        validate(name);
        var folder = config.resolve("olympus-blueprints");
        var file = folder.resolve(name);
        if (!Files.isDirectory(config, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || !file.toRealPath().getParent().equals(config.toRealPath().resolve("olympus-blueprints"))) {
            throw new IOException("Expected a local blueprint");
        }
        if (!name.endsWith(".json")) return StructureImport.read(file);
        try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(BlueprintJson.MAX_BYTES + 1);
            if (bytes.length > BlueprintJson.MAX_BYTES) throw new IOException("Blueprint too large");
            return Blueprint.fromJson(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        }
    }

    @Override public void close() { worker.shutdownNow(); }
}
