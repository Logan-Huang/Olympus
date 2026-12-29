package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.UUID;

/**
 * The ground that the crew of one world has seen, see {@link LandMap}. Most orders come soon after a start, and by then nobody has been back under
 * the trees: without this the plot search would know a wood by its leaves again. A help to choose a place, never proof of what lies there now.
 */
final class GroundBook implements AutoCloseable {
    private record Archive(int version, UUID world, int[] ground) {}

    /** Ticks between two times that something new is written. */
    private static final int EVERY = 600;

    private final UUID world;
    private final LiveSnapshotWriter<Archive> writer;
    private final LandMap land;
    private long written;
    private int next;

    /** Gives the map back what was saved, and writes it from now on. */
    GroundBook(Path folder, LandMap land) {
        this.land = land;
        var file = folder.resolve("olympus-ground.json");
        UUID id = null;
        try {
            id = WorldIdentity.open(folder);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) land.restore(load(file, id));
        } catch (RuntimeException | IOException failure) {
            // Leave unreadable data untouched. The crew begins with nothing known, as in a new world.
            id = null;
            System.getLogger("olympus").log(System.Logger.Level.WARNING,
                    "event=ground_unavailable type=" + failure.getClass().getSimpleName());
        }
        world = id;
        writer = world == null ? null : new LiveSnapshotWriter<>(file);
        written = land.news();
    }

    private static int[] load(Path file, UUID id) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 262_144)
            throw new IOException("Unexpected ground archive");
        var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
        var archive = gson.fromJson(Files.readString(file), Archive.class);
        if (archive == null || archive.version != 1 || !id.equals(archive.world) || archive.ground == null
                || archive.ground.length % LandMap.SAVED != 0 || archive.ground.length > LandMap.MOST * LandMap.SAVED)
            throw new IOException("Wrong world or version");
        var places = new HashSet<Long>();
        for (int at = 0; at < archive.ground.length; at += LandMap.SAVED) {
            int x = archive.ground[at], z = archive.ground[at + 1], sand = archive.ground[at + 2], wet = archive.ground[at + 3], y = archive.ground[at + 4];
            if (Math.abs((long) x) > 7_500_000 || Math.abs((long) z) > 7_500_000 || !places.add((long) x << 32 | z & 0xffffffffL)
                    || (sand & ~1) != 0 || (wet & ~0xffff) != 0 || y != LandMap.NONE && Math.abs((long) y) > 4096)
                throw new IOException("Bad ground");
        }
        return archive.ground;
    }

    /** Hands a copy to the writer now and then, when somebody has seen something new. */
    void tick(int tick) {
        if (writer == null || tick < next || land.news() == written) return;
        next = tick + EVERY;
        written = land.news();
        writer.publish(new Archive(1, world, land.save()));
    }

    @Override public void close() {
        if (writer != null) writer.finish(new Archive(1, world, land.save()));
    }
}
