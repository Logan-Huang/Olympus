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
    private static final List<String> CYCLE = List.of("medieval", "rustic", "nordic", "lodge", "fantasy", "gothic");

    record Building(String name, int x, int y, int z, int width, int depth, List<String> workers, int blocks,
                    Integer doorX, Integer doorZ) {
        Building(ProjectJournal.Entry e) {
            this(e, e.cells().stream().filter(b -> b.role() == Blueprint.Role.DOOR && b.y() == 0).findFirst().orElse(null));
        }

        private Building(ProjectJournal.Entry e, Blueprint.Block door) {
            this(e.name(), e.x(), e.y(), e.z(), e.width(), e.depth(), e.workers(), e.verified().size(),
                    door == null ? null : e.x() + door.x(), door == null ? null : e.z() + door.z());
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

    /** Keep the small emergency shelter for a three-person crew. A town starts with a real home. */
    static BlueprintLibrary.Selection foundingHome(int residents, int attempts) {
        if (residents < 6) return null;
        if (residents > 10) return new BlueprintLibrary.Selection("Hearth house",
                Blueprint.cottage("hearth", 7, 7, "oak", -1));
        if (attempts < 2) return new BlueprintLibrary.Selection("Medieval house",
                Blueprint.cottage("medieval", BayHouse.WIDTH, BayHouse.DEPTH, "oak", -1));
        return new BlueprintLibrary.Selection("Rustic house", Blueprint.cottage("rustic", 7, 7, "oak", -1));
    }

    BlueprintLibrary.Selection next() {
        return next(0);
    }

    // A full household needs space for another storage bay and beds. Bound
    // growth by the actual population even when a quarry keeps filling chests.
    static int homesFor(int residents, boolean full) {
        if (residents < 3) return 0;
        return Math.min(CAPACITY, Math.ceilDiv(residents, full ? 2 : 3));
    }

    /** Back off after the first three crews. Never replace a paid plot on this schedule. */
    static int surveyDelay(int attempts, boolean noPlot) {
        return attempts < 3 ? 600 : noPlot ? Math.min(6000, 1200 * (attempts - 1)) : -1;
    }

    /** Only a new autonomous commission may adapt after two surveys found no plot.
     * Explicit plans and work already started keep their original dimensions. */
    BlueprintLibrary.Selection next(int missedPlots) {
        if (expansion < 1) throw new IllegalStateException("No pending houses");
        int houses = (int) buildings.stream().filter(b -> b.name().endsWith(" house") || b.name().equals("Forest lodge")).count();
        String style = CYCLE.get(houses % CYCLE.size());
        String wood = Townscape.wood(completed());
        if (buildings.stream().anyMatch(b -> StudioHouses.STYLES.contains(b.name().split(" ")[0].toLowerCase(java.util.Locale.ROOT)))) {
            int span = missedPlots >= 2 ? 7 : houses >= 3 && houses % 3 == 0 ? 15 : 11;
            String edition = List.of("hearthwest", "tide", "briarwest", "briar", "tidewest", "hearth").get(houses % 6);
            String title = Character.toUpperCase(edition.charAt(0)) + edition.substring(1) + " house";
            return new BlueprintLibrary.Selection(title, Blueprint.cottage(edition, span, span == 15 ? 9 : 7, wood, -1), true);
        }
        // The first shelter can be modest. Once a home exists, commission a full gallery or lodge.
        if (style.equals("lodge")) return new BlueprintLibrary.Selection("Forest lodge",
                Blueprint.house(style, ForestLodge.WIDTH, ForestLodge.DEPTH, wood, -1), true);
        int width = buildings.isEmpty() ? 5 : BayHouse.WIDTH;
        int depth = buildings.isEmpty() ? 5 : BayHouse.DEPTH;
        String name = Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
        return new BlueprintLibrary.Selection(name, Blueprint.cottage(style, width, depth, wood, -1), true);
    }

    void assigned() { if (expansion > 0) expansion--; }

    @Override public void close() {
        if (buildings.isEmpty()) writer.discard();
        else writer.finish(archive);
    }
}
