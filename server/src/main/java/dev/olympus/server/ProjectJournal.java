package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** Durable placement receipts. Recovery is observational and never replays player inputs. */
final class ProjectJournal implements AutoCloseable {
    record Entry(int version, String name, String state, int x, int y, int z, int width, int depth,
                 List<String> workers, List<Blueprint.Block> cells, List<Integer> verified) {
        Entry {
            if (version != 1 || name == null || !name.matches("[a-zA-Z0-9_ .-]{1,64}")
                    || state == null || !List.of("building", "halted", "built").contains(state)
                    || Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || Math.abs((long) y) > 2048) {
                throw new IllegalArgumentException("Invalid project header");
            }
            workers = List.copyOf(workers);
            if (workers.size() != 3 || new HashSet<>(workers).size() != 3
                    || workers.stream().anyMatch(w -> !w.matches("[a-zA-Z0-9_]{1,13}"))) {
                throw new IllegalArgumentException("Invalid workers");
            }
            cells = List.copyOf(cells);
            verified = List.copyOf(verified);
            var plan = Blueprint.receipt(width, depth, cells);
            if (!plan.blocks().equals(cells) || new HashSet<>(verified).size() != verified.size()
                    || state.equals("built") && cells.size() != verified.size()) {
                throw new IllegalArgumentException("Invalid placement receipts");
            }
            for (int n : verified) if (n < 0 || n >= cells.size()) throw new IllegalArgumentException("Invalid receipt");
        }

        LiveSnapshot.Project view() {
            var plan = Blueprint.receipt(width, depth, cells);
            String status = switch (state) {
                case "built" -> "built in a previous session";
                case "halted" -> "halted in a previous session";
                default -> "interrupted before shutdown";
            };
            return new LiveSnapshot.Project(name, status, workers, verified.size(), cells.size(), x, y, z,
                    plan.materials(), cells.stream().map(b ->
                    new LiveSnapshot.Block(b.x(), b.y(), b.z(), b.item(), b.role().name().toLowerCase(Locale.ROOT))).toList(), verified, false);
        }

        boolean covers(int worldX, int worldY, int worldZ) {
            return worldX >= x && worldX < x + width && worldZ >= z && worldZ < z + depth
                    && worldY >= y - 1 && worldY <= y + (ForestLodge.dimensions(width, depth) ? 7 : 5);
        }

        Blueprint.Block receipt(int worldX, int worldY, int worldZ) {
            for (int n : verified) {
                var b = cells.get(n);
                if (worldX == x + b.x() && worldY == y + b.y() && worldZ == z + b.z()) return b;
            }
            throw new IllegalArgumentException("No previously verified placement at this position");
        }
    }

    private final LiveSnapshotWriter<Entry> writer;
    private final Settlement settlement;
    Settlement settlement() { return settlement; }
    private final LiveSnapshot.Project restored;
    private Entry last;

    ProjectJournal(Path file) {
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 65536) {
                    throw new IOException("Expected a small regular file");
                }
                var json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                last = java.util.Objects.requireNonNull(json.fromJson(Files.readString(file), Entry.class));
            } catch (IOException | RuntimeException failure) {
                throw new IllegalStateException("Invalid olympus-project.json. Preserve the file for recovery.", failure);
            }
        }
        restored = last == null ? null : last.view();
        settlement = new Settlement(file.resolveSibling("olympus-settlement.json"), last);
        writer = new LiveSnapshotWriter<>(file);
    }

    void record(Entry entry) {
        last = entry;
        writer.publish(entry);
        settlement.record(entry);
    }

    boolean reserved(int x, int y, int z) {
        if (last != null && last.covers(x, y, z)) return true;
        for (var e : settlement.completed()) if (e.covers(x, y, z)) return true;
        return false;
    }

    Entry forRepair(int x, int y, int z) {
        if (last != null && last.covers(x, y, z)) return last;
        return settlement.completed().stream().filter(e -> e.covers(x, y, z)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No recorded structure at this location"));
    }

    Entry latest() { return last; }
    LiveSnapshot.Project restored() { return restored; }

    @Override public void close() {
        settlement.close();
        if (last == null) writer.discard();
        else writer.finish(last);
    }
}
