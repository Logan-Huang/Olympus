package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import dev.olympus.server.FieldNotes.Point;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/**
 * The trees of one world that somebody began to fell, or found hanging, and that still need finishing. A page holds only
 * cells a worker saw or cut. It is a place to go and look again, never leave to break what stands there now.
 */
final class TreeBook implements AutoCloseable {
    static final int LIMIT = 64;
    /** Ten days. By then the place has changed too much for old notes. */
    static final long KEPT = 240_000;
    private static final int CELLS = TreeShape.LIMIT, STEPS = 28, REACH = 16, RISE = 40;
    /** Pauses after visits that cut nothing. A crown nobody can reach costs one walk every few days. */
    private static final int[] PAUSES = {0, 200, 400, 1200, 6000, 24000, 72000};

    static long pause(int misses) { return PAUSES[Math.clamp(misses, 0, PAUSES.length - 1)]; }

    /**
     * Whether somebody who needs wood now finishes this tree on the way. After a visit that cut nothing it is left to those who have time for it. For the last
     * log of an oak a builder of the 25th walked 500 ticks and did not get there, tried again 200 ticks later, and then a mate went.
     */
    static boolean onTheWay(int misses) { return misses == 0; }

    /** Logs of the same wood the worker needs in the pack to raise themselves until the lowest log is in reach. */
    static int lifts(int foot, int lowest) { return Math.max(0, lowest - foot - 6); }

    /** Clearing up after others never takes more than a quarter of the crew. */
    static int helpers(int crew) { return Math.clamp(crew / 4, 1, 4); }

    static boolean near(int dx, int dy, int dz) {
        return dx >= -REACH && dx <= REACH && dz >= -REACH && dz <= REACH && dy >= -RISE && dy <= RISE;
    }

    /** Offsets from {@code root}, three numbers each. {@code worker} is null for a crown found hanging. */
    record Page(String wood, Point root, int[] cut, int[] seen, int[] steps, int[] base, int[] stance,
                UUID worker, int misses, long retry, long expires) {
        Page {
            if (wood == null || wood.length() > 64 || !wood.matches("[a-z0-9_.-]+:[a-z0-9_/.-]+") || root == null
                    || misses < 0 || misses > 1000 || retry < 0 || expires < 0) throw new IllegalArgumentException("Bad tree");
            cells(cut, CELLS);
            cells(seen, CELLS);
            cells(steps, STEPS);
            single(base);
            single(stance);
        }

        private static void single(int[] offset) {
            if (offset != null && offset.length != 3) throw new IllegalArgumentException("Bad cell");
            if (offset != null) cells(offset, 1);
        }

        private static void cells(int[] offsets, int limit) {
            if (offsets == null || offsets.length % 3 != 0 || offsets.length > limit * 3) throw new IllegalArgumentException("Bad cells");
            for (int i = 0; i < offsets.length; i += 3)
                if (!near(offsets[i], offsets[i + 1], offsets[i + 2])) throw new IllegalArgumentException("Cell outside the tree");
        }
    }

    private record Archive(int version, UUID world, List<Page> trees) {}

    private final UUID world;
    private final LiveSnapshotWriter<Archive> writer;
    private List<Page> pages = List.of();

    TreeBook(Path folder) {
        var file = folder.resolve("olympus-trees.json");
        UUID id = null;
        try {
            id = WorldIdentity.open(folder);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) pages = load(file, id);
        } catch (RuntimeException | IOException failure) {
            // Leave unreadable data untouched. Trees left standing in this session are still finished in it.
            id = null;
            System.getLogger("olympus").log(System.Logger.Level.WARNING,
                    "event=trees_unavailable type=" + failure.getClass().getSimpleName());
        }
        world = id;
        writer = world == null ? null : new LiveSnapshotWriter<>(file);
    }

    private static List<Page> load(Path file, UUID id) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 1_048_576)
            throw new IOException("Unexpected tree archive");
        var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
        var archive = gson.fromJson(Files.readString(file), Archive.class);
        if (archive == null || archive.version != 1 || !id.equals(archive.world) || archive.trees == null
                || archive.trees.size() > LIMIT || archive.trees.contains(null)) throw new IOException("Wrong world or version");
        for (var page : archive.trees)
            if (page.worker() != null && !Roster.known(page.worker())) throw new IOException("Unknown worker");
        return List.copyOf(archive.trees);
    }

    List<Page> pages() { return pages; }

    void write(List<Page> trees) {
        pages = List.copyOf(trees);
        if (writer != null) writer.publish(new Archive(1, world, pages));
    }

    @Override public void close() {
        if (writer != null) writer.finish(new Archive(1, world, pages));
    }
}
