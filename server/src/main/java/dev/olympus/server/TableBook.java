package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import dev.olympus.server.SharedStations.Station;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * Crafting tables the residents of one world set up off every building site and could not take along yet. Without it a
 * restart leaves them standing for good. A place to go and look again, never leave to break what stands there now.
 */
final class TableBook implements AutoCloseable {
    private record Archive(int version, UUID world, List<Station> tables) {}

    private final UUID world;
    private final LiveSnapshotWriter<Archive> writer;
    private List<Station> tables = List.of();

    TableBook(Path folder) {
        var file = folder.resolve("olympus-tables.json");
        UUID id = null;
        try {
            id = WorldIdentity.open(folder);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) tables = load(file, id);
        } catch (RuntimeException | IOException failure) {
            // Leave unreadable data untouched. Tables left in this session are still packed up in it.
            id = null;
            System.getLogger("olympus").log(System.Logger.Level.WARNING,
                    "event=tables_unavailable type=" + failure.getClass().getSimpleName());
        }
        world = id;
        writer = world == null ? null : new LiveSnapshotWriter<>(file);
    }

    private static List<Station> load(Path file, UUID id) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 65_536)
            throw new IOException("Unexpected table archive");
        var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
        var archive = gson.fromJson(Files.readString(file), Archive.class);
        if (archive == null || archive.version != 1 || !id.equals(archive.world) || archive.tables == null
                || archive.tables.size() > SharedStations.LIMIT || archive.tables.contains(null)
                || new HashSet<>(archive.tables).size() != archive.tables.size()) throw new IOException("Wrong world or version");
        for (var t : archive.tables)
            if (t.furnace() || t.dimension() == null || !t.dimension().matches("[a-z0-9_.-]{1,64}:[a-z0-9_/.-]{1,64}")
                    || Math.abs((long) t.x()) > 30_000_000 || Math.abs((long) t.z()) > 30_000_000 || Math.abs((long) t.y()) > 4096)
                throw new IOException("Bad table");
        return List.copyOf(archive.tables);
    }

    /** The oldest first. */
    List<Station> tables() { return tables; }

    void write(List<Station> left) {
        if (left.equals(tables)) return;
        tables = List.copyOf(left);
        if (writer != null) writer.publish(new Archive(1, world, tables));
    }

    @Override public void close() {
        if (writer != null) writer.finish(new Archive(1, world, tables));
    }
}
