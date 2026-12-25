package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.Locale;
import java.util.Objects;

/** Per-world hall receipts. Resume requires a new order for the same origin and exact design. */
final class CustomArchive implements AutoCloseable {
    // Keep the index and JSON bounded. Never evict a building to make room for another one.
    private static final int MAX_SITES = 512;
    private static final int MAX_CELLS = 2_000_000;
    private static final int MAX_BYTES = 16 * 1024 * 1024;

    record Site(int x, int y, int z, String style, int width, int depth, String wood,
                Protocol.StudioDecor decor, Protocol.Finish finish, int count, int fingerprint) {
        Site {
            if (Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || Math.abs((long) y) > 2048
                    || !CustomHouse.accepts(style, width, depth, wood, 0) || decor != null && !decor.valid()
                    || count < width * depth || count > 12 * width * depth)
                throw new IllegalArgumentException("Invalid custom house location or settings");
        }

        static Site of(CustomHouse plan, int x, int y, int z) {
            var style = plan.name().substring(0, plan.name().length() - " house".length()).toLowerCase(Locale.ROOT);
            return new Site(x, y, z, style, plan.width(), plan.depth(), plan.wood(), plan.decor(),
                    plan.finish(), plan.cells().size(), plan.fingerprint());
        }

        // Each contiguous gable bay rises one block per inward step. Protect the foundation as well.
        private int top() {
            int widest = Math.ceilDiv(width, Math.max(1, (width + 4) / 9));
            return y + 5 + (widest - 1) / 2;
        }

        boolean covers(int px, int py, int pz) {
            return px >= x && px < x + width && pz >= z && pz < z + depth && py >= y - 1 && py <= top();
        }

        boolean overlaps(Site other) {
            return x < other.x + other.width && other.x < x + width
                    && z < other.z + other.depth && other.z < z + depth
                    && y - 1 <= other.top() && other.y - 1 <= top();
        }
    }

    private record Entry(Site site, List<Integer> paid) {
        Entry {
            paid = List.copyOf(paid);
            if (paid.isEmpty() || paid.size() > site.count()) throw new IllegalArgumentException("Invalid receipt count");
            var seen = new BitSet(site.count());
            for (int index : paid) {
                if (index < 0 || index >= site.count() || seen.get(index))
                    throw new IllegalArgumentException("Invalid or duplicate custom receipt");
                seen.set(index);
            }
        }
    }

    private record Snapshot(int version, List<Entry> entries) {
        Snapshot {
            entries = List.copyOf(entries);
            if (version != 1 || entries.size() > MAX_SITES)
                throw new IllegalArgumentException("Invalid custom house archive");
        }
    }

    private final LiveSnapshotWriter<Snapshot> writer;
    private Snapshot snapshot = new Snapshot(1, List.of());
    private int cells;
    // The journal is batched. Keep the last clicks visible to the blast ledger immediately.
    private final Map<BlockPos,String> recent = new java.util.HashMap<>();
    private final LinkedHashMap<Site,CompletableFuture<Map<CustomHouse.Local,String>>> repairPlans = new LinkedHashMap<>();

    void confirmed(BlockPos at, String item) { recent.put(at.immutable(),item); }

    /** Only a matching, previously paid design can authorize an exact replacement.
     * Regenerate from immutable settings off the server thread on first damage. */
    String repairItem(BlockPos at) {
        var item = recent.get(at);
        if (item != null) return item;
        for (var entry : snapshot.entries) {
            var s = entry.site;
            if (!s.covers(at.getX(),at.getY(),at.getZ())) continue;
            var job = repairPlans.get(s);
            if (job == null) {
                if (repairPlans.size() >= 8) {
                    if (!repairPlans.firstEntry().getValue().isDone()) return null;
                    repairPlans.pollFirstEntry();
                }
                job = CompletableFuture.supplyAsync(() -> repairIndex(entry)).exceptionally(error -> Map.of());
                repairPlans.put(s,job);
            }
            return job.getNow(Map.of()).get(new CustomHouse.Local(at.getX()-s.x, at.getY()-s.y, at.getZ()-s.z));
        }
        return null;
    }

    private static Map<CustomHouse.Local,String> repairIndex(Entry entry) {
        var plan = redraw(entry.site);
        if (plan == null) return Map.of();
        var result = new java.util.HashMap<CustomHouse.Local,String>();
        for (int index : entry.paid) {
            var b = plan.cells().get(index);
            result.put(new CustomHouse.Local(b.x(),b.y(),b.z()),b.item());
        }
        return result;
    }

    CustomArchive(Path file) {
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES)
                    throw new IOException("Unexpected custom house file");
                var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                snapshot = Objects.requireNonNull(gson.fromJson(Files.readString(file), Snapshot.class));
                for (int i = 0; i < snapshot.entries.size(); i++) {
                    var site = snapshot.entries.get(i).site;
                    cells += site.count();
                    if (cells > MAX_CELLS) throw new IOException("Oversized house archive");
                    for (int j = 0; j < i; j++) if (site.overlaps(snapshot.entries.get(j).site))
                        throw new IOException("Overlapping house receipts");
                }
            } catch (IOException | RuntimeException failure) {
                throw new IllegalStateException("Invalid olympus-halls.json. Preserve the file for recovery.", failure);
            }
        }
        writer = new LiveSnapshotWriter<>(file);
    }

    boolean near(int x, int z, int margin) {
        for (var entry : snapshot.entries) {
            var site = entry.site;
            if (x >= site.x - margin && x < site.x + site.width + margin
                    && z >= site.z - margin && z < site.z + site.depth + margin) return true;
        }
        return false;
    }

    /** Every hall with a receipt, finished or not. */
    List<Site> sites() { return snapshot.entries.stream().map(Entry::site).toList(); }

    List<Site> finished() {
        return snapshot.entries.stream().filter(e -> e.paid.size() == e.site.count()).map(Entry::site).toList();
    }

    /** Changes with every receipt. The halls with their paid share, complete or not. */
    Object revision() { return snapshot; }
    void each(java.util.function.BiConsumer<Site, Boolean> receipt) {
        for (var entry : snapshot.entries) receipt.accept(entry.site, entry.paid.size() == entry.site.count());
    }

    static int rise(Site site) { return site.top() - site.y; }

    /** The drawing behind a receipt, worked out again from its settings. Null if this version draws it differently.
     * Off the server thread: a large hall takes a while. */
    static CustomHouse redraw(Site s) {
        var plan = CustomHouse.create(s.style, s.width, s.depth, s.wood, s.finish, s.decor);
        return plan.fingerprint() == s.fingerprint && plan.cells().size() == s.count ? plan : null;
    }

    boolean reserved(int x, int y, int z) {
        if (!recent.isEmpty() && recent.containsKey(new BlockPos(x,y,z))) return true;
        for (var entry : snapshot.entries) if (entry.site.covers(x, y, z)) return true;
        return false;
    }

    List<Integer> check(CustomHouse plan, BlockPos origin) {
        return check(Site.of(plan, origin.getX(), origin.getY(), origin.getZ()));
    }

    List<Integer> check(Site site) {
        for (var entry : snapshot.entries) {
            if (!entry.site.overlaps(site)) continue;
            if (!entry.site.equals(site)) throw new IllegalArgumentException("Another custom house occupies this site");
            if (entry.paid.size() == site.count()) throw new IllegalArgumentException("This custom house is complete");
            return entry.paid;
        }
        if (snapshot.entries.size() >= MAX_SITES || cells + site.count() > MAX_CELLS)
            throw new IllegalArgumentException("Custom house archive full");
        return List.of();
    }

    void record(CustomHouse plan, BlockPos origin, List<Integer> originalIndices) {
        record(Site.of(plan, origin.getX(), origin.getY(), origin.getZ()), originalIndices);
        recent.clear();
    }

    void record(Site site, List<Integer> originalIndices) {
        if (originalIndices.isEmpty()) return;
        var next = new Entry(site, originalIndices);
        repairPlans.remove(site);
        var updated = new ArrayList<>(snapshot.entries);
        for (int i = 0; i < updated.size(); i++) {
            var prior = updated.get(i);
            if (!prior.site.equals(site)) continue;
            if (prior.equals(next)) return;
            if (prior.paid.size() >= next.paid.size() || !next.paid.subList(0, prior.paid.size()).equals(prior.paid))
                throw new IllegalArgumentException("Cannot replace previously confirmed custom receipts");
            updated.set(i, next);
            publish(updated);
            return;
        }
        check(site);
        cells += site.count();
        updated.add(next);
        publish(updated);
    }

    private void publish(List<Entry> updated) {
        snapshot = new Snapshot(1, updated);
        writer.publish(snapshot);
    }

    @Override public void close() {
        if (snapshot.entries.isEmpty()) writer.discard();
        else writer.finish(snapshot);
    }
}
