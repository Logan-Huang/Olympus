package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;

/**
 * Per-world receipts for general schematic builds. A restart resumes only the exact decoded content at
 * the recorded origin. Verified cells are rechecked against the world before they count again.
 */
final class SchematicArchive implements AutoCloseable {
    private static final int MAX_SITES = 64;
    private static final int MAX_BYTES = 24 * 1024 * 1024;

    record Site(String fingerprint, String name, int x, int y, int z, int width, int height, int length, int targets,
                String verified, List<List<Integer>> temporary, boolean complete) {
        Site {
            temporary = temporary == null ? List.of() : temporary.stream().map(List::copyOf).toList();
            if (fingerprint == null || !fingerprint.matches("[0-9a-f]{16}") || name == null || name.length() > 64
                    || Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || Math.abs((long) y) > 2048
                    || width < 1 || height < 1 || length < 1 || targets < 0 || verified == null || verified.length() > 4 * 1024 * 1024
                    // x, y, z, and a trailing 1 for the crew's own crafting table.
                    || temporary.size() > 8192 || temporary.stream().anyMatch(p -> p.size() != 3 && !(p.size() == 4 && p.get(3) == 1)))
                throw new IllegalArgumentException("Invalid schematic receipt");
        }
        BitSet done() {
            var bits = BitSet.valueOf(Base64.getDecoder().decode(verified));
            if (bits.length() > targets) throw new IllegalArgumentException("Receipt exceeds its plan");
            return bits;
        }
        boolean overlaps(int ox, int oy, int oz, int w, int h, int l) {
            return x < ox + w && ox < x + width && z < oz + l && oz < z + length && y < oy + h && oy < y + height;
        }
    }

    private record Snapshot(int version, List<Site> sites) {
        Snapshot {
            sites = List.copyOf(sites);
            if (version != 1 || sites.size() > MAX_SITES) throw new IllegalArgumentException("Invalid schematic archive");
        }
    }

    private final LiveSnapshotWriter<Snapshot> writer;
    private Snapshot snapshot = new Snapshot(1, List.of());

    SchematicArchive(Path file) {
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES)
                    throw new IOException("Unexpected schematic archive");
                var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                snapshot = Objects.requireNonNull(gson.fromJson(Files.readString(file), Snapshot.class));
                for (var site : snapshot.sites) site.done();
            } catch (IOException | RuntimeException failure) {
                throw new IllegalStateException("Invalid olympus-schematics.json. Preserve the file for recovery.", failure);
            }
        }
        writer = new LiveSnapshotWriter<>(file);
    }

    /** The unfinished receipt for this exact content, if any. */
    Site resume(String fingerprint) {
        for (var site : snapshot.sites) if (site.fingerprint().equals(fingerprint) && !site.complete()) return site;
        return null;
    }

    /** The newest unfinished receipt. Sites are kept in the order they were last recorded. */
    Site latestUnfinished() {
        for (int i = snapshot.sites.size() - 1; i >= 0; i--) if (!snapshot.sites.get(i).complete()) return snapshot.sites.get(i);
        return null;
    }

    List<Site> finished() { return snapshot.sites.stream().filter(Site::complete).toList(); }

    /** Refuse a new site over a different recorded build. */
    boolean occupied(String fingerprint, int x, int y, int z, int w, int h, int l) {
        for (var site : snapshot.sites)
            if (!site.fingerprint().equals(fingerprint) && site.overlaps(x, y, z, w, h, l)) return true;
        return false;
    }

    boolean covers(int x, int y, int z) {
        for (var site : snapshot.sites) if (site.overlaps(x, y, z, 1, 1, 1)) return true;
        return false;
    }

    void record(Site next) {
        var updated = new ArrayList<Site>();
        for (var site : snapshot.sites) {
            if (site.fingerprint().equals(next.fingerprint()) && site.x() == next.x() && site.y() == next.y()
                    && site.z() == next.z()) continue;
            updated.add(site);
        }
        updated.add(next);
        // Completed receipts are the oldest to give up. Never drop an unfinished one.
        while (updated.size() > MAX_SITES) {
            int victim = -1;
            for (int i = 0; i < updated.size(); i++) if (updated.get(i).complete()) { victim = i; break; }
            if (victim < 0) throw new IllegalStateException("Schematic archive full");
            updated.remove(victim);
        }
        snapshot = new Snapshot(1, updated);
        writer.publish(snapshot);
    }

    /** Drop the receipt of a site where the crew never placed a block, so the design can go somewhere else. */
    void forget(String fingerprint, int x, int y, int z) {
        var kept = snapshot.sites.stream().filter(s -> !s.fingerprint().equals(fingerprint) || s.complete()
                || s.x() != x || s.y() != y || s.z() != z || !s.temporary().isEmpty()).toList();
        if (kept.size() == snapshot.sites.size()) return;
        snapshot = new Snapshot(1, kept);
        writer.publish(snapshot);
    }

    static String encode(BitSet bits) { return Base64.getEncoder().encodeToString(bits.toByteArray()); }

    @Override public void close() { writer.finish(snapshot); }
}
