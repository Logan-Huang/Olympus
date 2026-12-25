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

/**
 * What the crew knows about its large bases: where each one stands, whether the owner lets it go on and how far every
 * section is. The blocks themselves are in the receipts of {@link SchematicArchive}, the drawing is in the blueprint folder.
 */
final class MegabaseStore implements AutoCloseable {
    static final int MAX_BASES = 8;
    private static final int MAX_BYTES = 1024 * 1024;

    /**
     * @param step  0 nothing yet, 1 the bottom layer lies, 2 finished
     * @param paused the owner holds this section back
     * @param first sections the owner moved to the front, the latest with the highest number, 0 for the usual order
     * @param open  a crew was at it when this was written
     * @param tries how often a crew had to give up here
     * @param held  why nobody is working here, or what was left behind in a finished section, in plain words, or null
     */
    record Progress(int step, boolean paused, int first, boolean open, int tries, String held) {
        static final Progress NEW = new Progress(0, false, 0, false, 0, null);
        Progress {
            if (step < 0 || step > 2 || first < 0 || tries < 0 || held != null && held.length() > 200)
                throw new IllegalArgumentException("Invalid section state");
        }
        boolean done() { return step == 2; }
        Progress step(int value) { return new Progress(value, paused, first, false, 0, null); }
        /** Every block of the drawing stands. A step or a bench of the crew is still there. */
        Progress left(String what) { return new Progress(2, paused, first, false, tries, what.length() > 200 ? what.substring(0, 200) : what); }
        Progress paused(boolean value) { return new Progress(step, value, first, false, value ? tries : 0, null); }
        Progress first(int value) { return new Progress(step, false, value, open, 0, null); }
        Progress open(boolean value) { return new Progress(step, paused, first, value, tries, value ? null : held); }
        Progress failed(String why) {
            return new Progress(step, paused, first, false, tries + 1, why.length() > 200 ? why.substring(0, 200) : why);
        }
    }

    /**
     * One base. {@code running} is the owner's word: a stop keeps it false until the owner starts it again.
     * @param depot number of the section whose chests everybody shares, -1 before there is one
     * @param swaps blocks the owner let the crew replace, as in the approved preview
     */
    record Base(String file, String fingerprint, int x, int y, int z, int width, int height, int length,
                boolean running, boolean complete, int depot, java.util.Map<String, String> swaps, List<Progress> sections) {
        Base {
            sections = List.copyOf(sections);
            swaps = swaps == null ? java.util.Map.of() : java.util.Map.copyOf(swaps);
            if (!BlueprintLibrary.valid(file) || fingerprint == null || !fingerprint.matches("[0-9a-f]{16}")
                    || Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || Math.abs((long) y) > 2048
                    || width < 1 || height < 1 || length < 1 || width > SchematicFile.MAX_SIDE || length > SchematicFile.MAX_SIDE
                    || height > SchematicFile.MAX_HEIGHT || sections.isEmpty() || sections.size() > MegabasePlan.MAX_PARTS
                    || swaps.size() > 64 || depot < -1 || depot >= sections.size() || running && complete)
                throw new IllegalArgumentException("Invalid megabase record");
        }
        boolean at(String print, int ox, int oy, int oz) { return fingerprint.equals(print) && x == ox && y == oy && z == oz; }
        Base running(boolean value) {
            return new Base(file, fingerprint, x, y, z, width, height, length, value, complete, depot, swaps, sections);
        }
        Base finished() { return new Base(file, fingerprint, x, y, z, width, height, length, false, true, depot, swaps, sections); }
        Base depot(int section) {
            return new Base(file, fingerprint, x, y, z, width, height, length, running, complete, section, swaps, sections);
        }
        Base with(int section, Progress next) {
            var list = new ArrayList<>(sections);
            list.set(section, next);
            return new Base(file, fingerprint, x, y, z, width, height, length, running, complete, depot, swaps, list);
        }
    }

    private record Snapshot(int version, List<Base> bases) {
        Snapshot {
            bases = List.copyOf(bases);
            if (version != 1 || bases.size() > MAX_BASES) throw new IllegalArgumentException("Invalid megabase file");
        }
    }

    private final LiveSnapshotWriter<Snapshot> writer;
    private Snapshot snapshot = new Snapshot(1, List.of());

    MegabaseStore(Path file) {
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES)
                    throw new IOException("Unexpected megabase file");
                var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                snapshot = Objects.requireNonNull(gson.fromJson(Files.readString(file), Snapshot.class));
            } catch (IOException | RuntimeException failure) {
                throw new IllegalStateException("Invalid olympus-megabases.json. Preserve the file for recovery.", failure);
            }
        }
        writer = new LiveSnapshotWriter<>(file);
    }

    List<Base> bases() { return snapshot.bases; }

    Base find(String fingerprint, int x, int y, int z) {
        for (var base : snapshot.bases) if (base.at(fingerprint, x, y, z)) return base;
        return null;
    }

    /** Finished bases make room for a new one, the oldest first. An unfinished one is never dropped. */
    void record(Base next) {
        var list = new ArrayList<Base>();
        for (var base : snapshot.bases) if (!base.at(next.fingerprint(), next.x(), next.y(), next.z())) list.add(base);
        list.add(next);
        while (list.size() > MAX_BASES) {
            int victim = -1;
            for (int i = 0; i < list.size() - 1 && victim < 0; i++) if (list.get(i).complete()) victim = i;
            if (victim < 0) throw new IllegalStateException("Finish one of the " + MAX_BASES + " open bases first");
            list.remove(victim);
        }
        snapshot = new Snapshot(1, list);
        writer.publish(snapshot);
    }

    @Override public void close() { writer.finish(snapshot); }
}
