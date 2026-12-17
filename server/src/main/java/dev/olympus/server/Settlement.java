package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Bounded history of finished structures. No permission to build is restored from disk. */
final class Settlement implements AutoCloseable {
    static final int CAPACITY = 32;
    private static final List<String> CYCLE = List.of("medieval", "rustic", "nordic", "japanese", "watchtower");

    record Building(String name, int x, int y, int z, int width, int depth, List<String> workers, int blocks) {
        Building(ProjectJournal.Entry e) {
            this(e.name(), e.x(), e.y(), e.z(), e.width(), e.depth(), e.workers(), e.verified().size());
        }
    }

    record Archive(int version, List<ProjectJournal.Entry> entries) {
        Archive {
            entries = List.copyOf(entries);
            if (version != 1 || entries.size() > CAPACITY
                    || entries.stream().anyMatch(e -> !e.state().equals("built"))) {
                throw new IllegalArgumentException("Invalid settlement history");
            }
        }
    }

    private final LiveSnapshotWriter<Archive> writer;
    private Archive archive = new Archive(1, List.of());
    private List<Building> buildings = List.of();
    private int expansion;

    Settlement(Path path, ProjectJournal.Entry last) {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            try {
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > CAPACITY * 65536L) {
                    throw new IOException("Unexpected settlement file");
                }
                var json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                archive = Objects.requireNonNull(json.fromJson(Files.readString(path), Archive.class));
                buildings = archive.entries().stream().map(Building::new).toList();
            } catch (IOException | RuntimeException failure) {
                throw new IllegalStateException("Invalid olympus-settlement.json. Preserve for recovery.", failure);
            }
        }
        writer = new LiveSnapshotWriter<>(path);
        // Also cover worlds created before settlement history and a crash between the two atomic saves.
        if (last != null) record(last);
    }

    void record(ProjectJournal.Entry entry) {
        if (!entry.state().equals("built") || archive.entries().contains(entry)) return;
        var updated = new ArrayList<>(archive.entries());
        updated.removeIf(other -> other.x() == entry.x() && other.y() == entry.y() && other.z() == entry.z());
        updated.addFirst(entry);
        if (updated.size() > CAPACITY) updated.removeLast();
        archive = new Archive(1, updated);
        buildings = archive.entries().stream().map(Building::new).toList();
        writer.publish(archive);
    }

    List<Building> buildings() { return buildings; }
    List<ProjectJournal.Entry> completed() { return archive.entries(); }
    int pending() { return expansion; }

    String expand(int count) {
        if (count < 0 || count > 5) throw new IllegalArgumentException("Choose zero to five new projects");
        expansion = count;
        return count == 0 ? "Future settlement work cleared" : count + " houses queued for three civilization workers";
    }

    BlueprintLibrary.Selection next() {
        if (expansion < 1) throw new IllegalStateException("No pending houses");
        String style = CYCLE.stream().filter(s -> buildings.stream().noneMatch(b ->
                b.name().equalsIgnoreCase(s + " house"))).findFirst().orElse(CYCLE.get(buildings.size() % CYCLE.size()));
        String wood = switch (style) {
            case "nordic" -> "spruce";
            case "japanese" -> "cherry";
            default -> "oak";
        };
        int width = style.equals("watchtower") ? 7 : 5;
        int depth = style.equals("nordic") ? 7 : width;
        String name = Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
        return new BlueprintLibrary.Selection(name, Blueprint.house(style, width, depth, wood, -1));
    }

    void assigned() { if (expansion > 0) expansion--; }

    @Override public void close() {
        if (buildings.isEmpty()) writer.discard();
        else writer.finish(archive);
    }
}
