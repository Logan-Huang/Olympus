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
                 List<String> workers, List<Blueprint.Block> cells, List<Integer> verified, Protocol.StudioDecor decor,
                 boolean lockedWood) {
        Entry(int version, String name, String state, int x, int y, int z, int width, int depth,
              List<String> workers, List<Blueprint.Block> cells, List<Integer> verified, Protocol.StudioDecor decor) {
            this(version,name,state,x,y,z,width,depth,workers,cells,verified,decor,false);
        }
        Entry(int version, String name, String state, int x, int y, int z, int width, int depth,
              List<String> workers, List<Blueprint.Block> cells, List<Integer> verified) {
            this(version,name,state,x,y,z,width,depth,workers,cells,verified,null);
        }
        Entry {
            if (decor != null && !decor.valid()) throw new IllegalArgumentException("Invalid decoration");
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
            return view(switch (state) {
                case "built" -> "built in a previous session";
                case "halted" -> "halted in a previous session";
                default -> "interrupted before shutdown";
            });
        }

        LiveSnapshot.Project view(String status) {
            var plan = Blueprint.receipt(width, depth, cells);
            return new LiveSnapshot.Project(name, status, workers, verified.size(), cells.size(), x, y, z,
                    plan.materials(), cells.stream().map(b ->
                    new LiveSnapshot.Block(b.x(), b.y(), b.z(), b.item(), b.role().name().toLowerCase(Locale.ROOT))).toList(), verified, false).styled(decor);
        }

        /** A house with standing blocks whose crew was still on it. Its recorded plan is enough to go on. */
        boolean interrupted() {
            if (!state.equals("building") || verified.isEmpty()) return false;
            try {
                return siteLayout() != null;
            } catch (IllegalArgumentException other) {
                return false;
            }
        }

        BuildLayout siteLayout() {
            var layout = new BuildLayout(Blueprint.receipt(width, depth, cells), false,
                    lockedWood || StudioMasonry.edition(name));
            if (!layout.supported() || !layout.local().house())
                throw new IllegalArgumentException("This project has no house plan to resume.");
            return layout;
        }

        boolean covers(int worldX, int worldY, int worldZ) {
            return worldX >= x && worldX < x + width && worldZ >= z && worldZ < z + depth
                    // Validated placement order sorts all high roof tiers by increasing elevation.
                    && worldY >= y - 1 && worldY <= y + Math.max(cells.getLast().y(),
                    ForestLodge.dimensions(width, depth) ? 7 : BayHouse.dimensions(width, depth) ? 6 : 5);
        }

        /** On the ground floor inside the outer walls. */
        boolean indoors(int worldX, int worldY, int worldZ) {
            return worldY >= y && worldY <= y + 1 && worldX > x && worldX < x + width - 1 && worldZ > z && worldZ < z + depth - 1;
        }

        /** The foot of the door, once it has a receipt. */
        Blueprint.Block entrance() {
            for (int i : verified) if (cells.get(i).role() == Blueprint.Role.DOOR && cells.get(i).y() == 0) return cells.get(i);
            return null;
        }

        /** One step in through the door, x then z. */
        int[] inward(Blueprint.Block door) {
            return door.z() == 0 ? new int[]{0, 1} : door.x() == width - 1 ? new int[]{-1, 0}
                    : door.z() == depth - 1 ? new int[]{0, -1} : new int[]{1, 0};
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
    private record Extras(List<Entry> sites) {
        Extras {
            sites = List.copyOf(sites);
            if (sites.size() > 64) throw new IllegalArgumentException("Too many unfinished sites");
        }
    }
    private final LiveSnapshotWriter<Extras> extraWriter;
    private Extras extras = new Extras(List.of());
    private final Settlement settlement;
    private final CustomArchive halls;
    CustomArchive halls() { return halls; }
    Settlement settlement() { return settlement; }
    private LiveSnapshot.Project restored;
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
        var extraFile = file.resolveSibling("olympus-construction.json");
        if (Files.exists(extraFile, LinkOption.NOFOLLOW_LINKS)) {
            try {
                if (!Files.isRegularFile(extraFile, LinkOption.NOFOLLOW_LINKS) || Files.size(extraFile) > 8 * 1024 * 1024)
                    throw new IOException("Unexpected construction journal");
                extras = java.util.Objects.requireNonNull(new GsonBuilder().setStrictness(Strictness.STRICT).create()
                        .fromJson(Files.readString(extraFile), Extras.class));
            } catch (IOException | RuntimeException invalid) {
                throw new IllegalStateException("Invalid olympus-construction.json. Preserve it for recovery.", invalid);
            }
        }
        restored = last == null ? null : last.view();
        halls = new CustomArchive(file.resolveSibling("olympus-halls.json"));
        try {
            settlement = new Settlement(file.resolveSibling("olympus-settlement.json"), last);
        } catch (RuntimeException invalid) {
            halls.close();
            throw invalid;
        }
        writer = new LiveSnapshotWriter<>(file);
        extraWriter = new LiveSnapshotWriter<>(extraFile);
    }

    // Secondary crews must not overwrite the settlement's current recovery checkpoint.
    void parallel(Entry entry) {
        var sites = new java.util.ArrayList<>(extras.sites);
        sites.removeIf(e -> e.x() == entry.x() && e.y() == entry.y() && e.z() == entry.z());
        if (!entry.state().equals("built")) sites.add(entry);
        extras = new Extras(sites);
        settlement.record(entry);
        extraWriter.publish(extras);
    }

    /** A house beside the settlement's own that was going up when the server stopped. The owner's stop leaves "halted". */
    Entry interruptedBeside() {
        for (var e : extras.sites) if (e.interrupted()) return e;
        return null;
    }

    /** The settlement's own house is finished, so the crew's checkpoint moves to this one. */
    void adopt(Entry entry) {
        if (last != null && !last.state().equals("built")) throw new IllegalStateException("The settlement's own house is unfinished");
        var sites = new java.util.ArrayList<>(extras.sites);
        if (!sites.remove(entry)) throw new IllegalArgumentException("No such saved site");
        extras = new Extras(sites);
        extraWriter.publish(extras);
        record(entry);
        restored = entry.view();
    }

    void record(Entry entry) {
        last = entry;
        writer.publish(entry);
        settlement.record(entry);
    }

    void recover(Entry entry, String status) {
        record(entry);
        restored = entry.view(status);
    }

    void showRecovery(String status) {
        restored = last.view(status);
    }

    boolean reserved(int x, int y, int z) {
        return reservedExceptCustom(x, y, z) || halls.reserved(x, y, z);
    }

    boolean reservedExceptCustom(int x, int y, int z) {
        if (last != null && last.covers(x, y, z)) return true;
        for (var e : extras.sites) if (e.covers(x, y, z)) return true;
        for (var e : settlement.completed()) if (e.covers(x, y, z)) return true;
        return false;
    }

    /** Within the house that is still going up and no finished building. Wild plants there are in the builders' way. */
    boolean underConstruction(int x, int y, int z) {
        return last != null && !last.state().equals("built") && last.covers(x, y, z) && !halls.reserved(x, y, z)
                && settlement.completed().stream().noneMatch(e -> e.covers(x, y, z));
    }

    Entry forRepair(int x, int y, int z) {
        if (last != null && last.covers(x, y, z)) return last;
        for (var e : extras.sites) if (e.covers(x, y, z)) return e;
        return settlement.completed().stream().filter(e -> e.covers(x, y, z)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No recorded structure at this location"));
    }

    Entry latest() { return last; }
    /** The houses beside the settlement's own that are not finished. The same list until one of them changes. */
    List<Entry> beside() { return extras.sites; }
    LiveSnapshot.Project restored() { return restored; }

    @Override public void close() {
        halls.close();
        settlement.close();
        extraWriter.finish(extras);
        if (last == null) writer.discard();
        else writer.finish(last);
    }
}
