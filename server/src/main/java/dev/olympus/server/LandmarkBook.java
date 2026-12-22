package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import dev.olympus.server.FieldNotes.Point;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** Shared first-hand reports. These are destinations for a fresh inspection, never mining authority. */
final class LandmarkBook implements AutoCloseable {
    static final String OVERWORLD = "minecraft:overworld";
    private static final int PER_KIND = 24;
    private static final int REGION = 128;
    // Count missed walks from one ledge, even if each walk targeted a
    // different report. A successful approach clears only this miner's record.
    record BlockedApproach(Point from, int attempts, long last) {
        private boolean nearby(Point here, long now) {
            return now >= last && now - last <= 1800 && from.near(here);
        }
        static BlockedApproach miss(BlockedApproach previous, Point here, long now) {
            return previous != null && previous.nearby(here, now)
                    ? new BlockedApproach(previous.from, previous.attempts + 1, now)
                    : new BlockedApproach(here, 1, now);
        }
        boolean tryLocal(Point here, long now) { return attempts >= 3 && nearby(here, now); }
    }
    enum Kind {
        CAVE, IRON, DIAMOND, COAL, ROCK, BENCH, FURNACE, STAIR;

        boolean entrance() { return this == CAVE || this == STAIR; }
    }
    record Report(Kind kind, Point target, Point approach, UUID witness, long seen) {
        Report {
            if (kind == null || target == null || approach == null || witness == null || seen < 0
                    || Math.abs(target.x() - approach.x()) + Math.abs(target.z() - approach.z()) != 1
                    || Math.abs(target.y() - approach.y()) > 1 || kind == Kind.CAVE && target.y() > approach.y()
                    || kind == Kind.STAIR && target.y() != approach.y() - 1)
                throw new IllegalArgumentException("Bad landmark report");
        }
        boolean fresh(long now) {
            long age = now - seen;
            return age >= 0 && age <= switch (kind) {
                case CAVE, STAIR -> 30 * 24000L;
                case BENCH, FURNACE -> 7 * 24000L;
                default -> 24000L;
            };
        }
    }
    private record Archive(int version, UUID world, String dimension, List<Report> reports) {}
    private final LinkedHashMap<Point, Report> entries = new LinkedHashMap<>();
    private final HashSet<UUID> witnesses = new HashSet<>();
    private final UUID world;
    private final LiveSnapshotWriter<Archive> writer;
    private boolean dirty;
    private long flushed = -1;

    LandmarkBook(Path root) {
        var file = root.resolve("olympus-landmarks.json");
        UUID id = null;
        try {
            id = WorldIdentity.open(root);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) load(file, id);
        } catch (RuntimeException | IOException failure) {
            // Leave invalid data untouched. Current-session sightings remain usable.
            entries.clear();
            id = null;
            System.getLogger("olympus").log(System.Logger.Level.WARNING,
                    "event=landmarks_unavailable type=" + failure.getClass().getSimpleName());
        }
        world = id;
        writer = world == null ? null : new LiveSnapshotWriter<>(file);
    }

    private void load(Path file, UUID id) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 65536)
            throw new IOException("Unexpected landmark archive");
        var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
        var archive = gson.fromJson(Files.readString(file), Archive.class);
        if (archive.version != 1 || !id.equals(archive.world) || !OVERWORLD.equals(archive.dimension)
                || archive.reports.size() > PER_KIND * Kind.values().length)
            throw new IOException("Wrong world, dimension or version");
        int[] counts = new int[Kind.values().length];
        for (var entry : archive.reports) {
            if (!known(entry.witness())
                    || ++counts[entry.kind().ordinal()] > PER_KIND || entries.put(entry.target(), entry) != null)
                throw new IOException("Invalid landmark data");
        }
    }

    private boolean known(UUID witness) {
        return witnesses.contains(witness) || Roster.known(witness) && witnesses.add(witness);
    }

    boolean record(Report report) {
        if (!known(report.witness())) return false;
        var old = entries.get(report.target());
        // A direct record of cutting this tread is stronger than a later view down the shaft.
        if (old != null && old.kind() == Kind.STAIR && report.kind() == Kind.CAVE && old.fresh(report.seen()))
            return false;
        if (old != null && old.kind() == report.kind() && old.fresh(report.seen())
                && report.seen() - old.seen() < 1200) return false;
        // Several dry treads can describe the same opening. Keep one usable entrance.
        if (report.kind().entrance() && entries.values().stream().anyMatch(e -> e.kind() == report.kind()
                && !e.target().equals(report.target()) && e.target().near(report.target()) && e.fresh(report.seen())))
            return false;
        entries.remove(report.target());
        var peers = entries.values().stream().filter(e -> e.kind() == report.kind()).toList();
        if (peers.size() >= PER_KIND) entries.remove(peers.getFirst().target());
        entries.put(report.target(), report);
        dirty = true;
        return true;
    }

    void forget(Report entry) {
        if (entries.remove(entry.target(), entry)) dirty = true;
    }

    // The caller chooses one resource type at a time. No projected world/chunk coordinates
    // or interdimensional shortcuts. Distances refer to the safe approach, not the deposit.
    Report nearest(String dimension, Point here, long now, Kind kind, Predicate<Report> available) {
        if (!OVERWORLD.equals(dimension)) return null;
        Report best = null;
        long limit = (long) REGION * REGION + 1;
        for (var e : entries.values()) {
            if (e.kind() != kind || !e.fresh(now)) continue;
            long dx = here.x() - e.approach().x(), dy = here.y() - e.approach().y(), dz = here.z() - e.approach().z();
            long distance = dx * dx + dy * dy + dz * dz;
            if (Math.abs(dy) > 24 || distance >= limit || !available.test(e)) continue;
            best = e;
            limit = distance;
        }
        return best;
    }

    void flush(long now) {
        if (!dirty || writer == null || flushed >= 0 && now >= flushed && now - flushed < 100) return;
        writer.publish(snapshot());
        dirty = false;
        flushed = now;
    }

    private Archive snapshot() { return new Archive(1, world, OVERWORLD, List.copyOf(entries.values())); }

    @Override public void close() {
        if (writer != null) writer.finish(snapshot());
    }
}
