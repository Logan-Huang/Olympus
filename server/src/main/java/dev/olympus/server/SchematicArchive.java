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
    /** A large base leaves one receipt for each of its sections. */
    private static final int MAX_SITES = 512;
    private static final int MAX_BYTES = 24 * 1024 * 1024;

    // Temporary entries are x,y,z, optionally followed by the kind of recoverable work.
    static final int BENCH = 1, GRASS_BRIDGE = 2;
    static boolean validStep(List<Integer> p) {
        return p.size() == 3 || p.size() == 4 && (p.get(3) == BENCH || p.get(3) == GRASS_BRIDGE);
    }

    record Site(String fingerprint, String name, int x, int y, int z, int width, int height, int length, int targets,
                String verified, List<List<Integer>> temporary, boolean complete, boolean running) {
        // Legacy receipts and explicit stops stay paused until an owner issues Start.
        Site(String fingerprint, String name, int x, int y, int z, int width, int height, int length, int targets,
             String verified, List<List<Integer>> temporary, boolean complete) {
            this(fingerprint, name, x, y, z, width, height, length, targets, verified, temporary, complete, false);
        }
        Site running(boolean value) {
            return new Site(fingerprint, name, x, y, z, width, height, length, targets, verified, temporary, complete, value);
        }
        Site {
            if (complete && running) throw new IllegalArgumentException("Completed site cannot run");
            temporary = temporary == null ? List.of() : temporary.stream().map(List::copyOf).toList();
            if (fingerprint == null || !fingerprint.matches("[0-9a-f]{16}") || name == null || name.length() > 64
                    || Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || Math.abs((long) y) > 2048
                    || width < 1 || height < 1 || length < 1 || targets < 0 || verified == null || verified.length() > 4 * 1024 * 1024
                    // x, y, z, and a trailing 1 for the crew's own crafting table.
                    || temporary.size() > 8192 || temporary.stream().anyMatch(p -> !validStep(p)))
                throw new IllegalArgumentException("Invalid schematic receipt");
        }
        BitSet done() {
            var bits = BitSet.valueOf(Base64.getDecoder().decode(verified));
            if (bits.length() > targets) throw new IllegalArgumentException("Receipt exceeds its plan");
            return bits;
        }
        /**
         * The house stands: finished, or given up or stopped with every block laid. Then only temporary blocks are left, which stay
         * on the receipt until somebody goes on. Its chests, its doors and its rooms are there for everybody all the same.
         */
        boolean stands() { return complete || !running && done().cardinality() == targets; }
        /** What is left of a house that stands and is not complete, or null. */
        String leftover() {
            if (complete || !stands()) return null;
            if (temporary.isEmpty()) return "Every block is laid.";
            var at = temporary.getFirst();
            return "Every block is laid. " + temporary.size() + (temporary.size() == 1 ? " temporary block is left at " : " temporary blocks are left, the first at ")
                    + at.get(0) + ", " + at.get(1) + ", " + at.get(2) + ".";
        }
        boolean overlaps(int ox, int oy, int oz, int w, int h, int l) {
            return x < ox + w && ox < x + width && z < oz + l && oz < z + length && y < oy + h && oy < y + height;
        }
    }

    private record Snapshot(int version, List<Site> sites, String ownerHouse) {
        Snapshot {
            sites = List.copyOf(sites);
            if (ownerHouse != null && !ownerHouse.matches("[0-9a-f]{16}"))
                throw new IllegalArgumentException("Invalid owner house fingerprint");
            if (version != 1 || sites.size() > MAX_SITES) throw new IllegalArgumentException("Invalid schematic archive");
        }
    }

    private final LiveSnapshotWriter<Snapshot> writer;
    private Snapshot snapshot = new Snapshot(1, List.of(), null);
    /** The houses that stand, and the receipts this was worked out from. */
    private List<Site> standing, counted;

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

    List<Site> sites() { return snapshot.sites; }

    /** The unfinished receipt for this exact content, if any. */
    Site resume(String fingerprint) {
        for (var site : snapshot.sites) if (site.fingerprint().equals(fingerprint) && !site.complete()) return site;
        return null;
    }

    Site resume(String fingerprint, int x, int y, int z) {
        for (var site : snapshot.sites) if (!site.complete() && site.fingerprint().equals(fingerprint)
                && site.x() == x && site.y() == y && site.z() == z) return site;
        return null;
    }

    // Persist only once the builder records a real site. A rejected preview or a lost
    // request during startup must never suppress founding a settlement on its own.
    void selectHouse(String fingerprint) {
        snapshot = new Snapshot(1, snapshot.sites, fingerprint);
    }

    boolean hasOwnerHouse() {
        return snapshot.ownerHouse != null && snapshot.sites.stream()
                .anyMatch(site -> site.fingerprint().equals(snapshot.ownerHouse));
    }

    Site unfinishedHouse() {
        return snapshot.ownerHouse == null ? null : resume(snapshot.ownerHouse);
    }

    /** The newest unfinished receipt. Sites are kept in the order they were last recorded. */
    Site latestUnfinished() {
        for (int i = snapshot.sites.size() - 1; i >= 0; i--)
            if (!snapshot.sites.get(i).complete() && !MegabaseLoader.owns(snapshot.sites.get(i).name())) return snapshot.sites.get(i);
        return null;
    }

    /** Whether a plot would crowd a house that is begun and not complete. */
    boolean waiting(int x, int z, int width, int depth) {
        for (var s : snapshot.sites) if (!s.complete()
                && Townscape.crowds(s.x(), s.z(), s.x() + s.width(), s.z() + s.length(), x, z, width, depth)) return true;
        return false;
    }

    /** Worked out once for each change of the receipts. Every block that somebody wants to dig asks for this, and a receipt is a long text to decode. */
    List<Site> finished() {
        if (counted != snapshot.sites) {
            standing = snapshot.sites.stream().filter(Site::stands).toList();
            counted = snapshot.sites;
        }
        return standing;
    }

    /** Homes of the crew's own drawing that stand. */
    int homes() { return (int) finished().stream().filter(s -> AstraHouse.authored(s.name())).count(); }

    /** Within so many blocks of the outer wall of a house that stands, whatever the height. */
    boolean finishedBeside(int x, int z, int margin) {
        for (var site : finished()) if (x >= site.x() - margin && x < site.x() + site.width() + margin
                && z >= site.z() - margin && z < site.z() + site.length() + margin) return true;
        return false;
    }

    /** Whether something else than this base stands or is planned in the box. */
    boolean occupiedBeside(String base, int x, int y, int z, int w, int h, int l) {
        for (var site : snapshot.sites) if (site.overlaps(x, y, z, w, h, l) && !site.name().startsWith(base + "#")) return true;
        return false;
    }

    /** Refuse a new site over a different recorded build. */
    boolean occupied(String fingerprint, int x, int y, int z, int w, int h, int l) {
        for (var site : snapshot.sites)
            if (site.overlaps(x, y, z, w, h, l) && (!site.fingerprint().equals(fingerprint)
                    || site.x() != x || site.y() != y || site.z() != z)) return true;
        return false;
    }

    /** Inside a house built from a drawing. Bounded by {@link #MAX_SITES}. */
    boolean covers(int x, int y, int z, boolean finished) {
        for (var site : finished ? finished() : snapshot.sites) if (site.overlaps(x, y, z, 1, 1, 1)) return true;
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
        snapshot = new Snapshot(1, updated, snapshot.ownerHouse);
        writer.publish(snapshot);
    }

    /** The receipts of one section of a base: its floor, which can lie on a terrace further down, and all of it. */
    List<Site> parts(String prefix, int x, int z) {
        return snapshot.sites.stream().filter(s -> s.x() == x && s.z() == z && s.name().startsWith(prefix)).toList();
    }

    /** The receipt of a finished floor goes once the job for the whole section has taken over its blocks. */
    void retire(Site old) {
        var rest = new ArrayList<>(snapshot.sites);
        if (!rest.remove(old)) return;
        snapshot = new Snapshot(1, rest, snapshot.ownerHouse);
        writer.publish(snapshot);
    }

    static String encode(BitSet bits) { return Base64.getEncoder().encodeToString(bits.toByteArray()); }

    @Override public void close() { writer.finish(snapshot); }
}
