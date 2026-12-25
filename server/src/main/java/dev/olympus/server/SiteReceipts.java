package dev.olympus.server;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Every building the crew has a receipt for, and the blocks it paid for there: older houses, halls, paths and town walls, and
 * everything that went up from a drawing. Lookups are map reads on the server thread. Drawings are read on a thread of their own, one at a time, and a
 * copy of each stays beside the world. Holds coordinates and blocks of receipts only, never a look at the world.
 */
final class SiteReceipts implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("olympus");
    /** Blocks of all drawings in memory. The least used go first and are read again when needed. */
    private static final int BUDGET = 4_000_000;
    private static final int COPIES = 1024;

    static final class Building {
        final String id, name;
        final BlockPos corner;
        final int width, height, length;
        boolean finished;
        private BuildingCells cells;
        private List<Blueprint.Block> drawn;
        private WorksArchive.Site work;
        private final Callable<BuildingCells> source;
        private CompletableFuture<BuildingCells> loading;
        /** The drawing is gone. What stood somewhere has to speak for itself. */
        private boolean lostDrawing;
        private long used;

        private Building(String id, String name, BlockPos corner, int width, int height, int length, Callable<BuildingCells> source) {
            this.id = id;
            this.name = name.length() > 64 ? name.substring(0, 64) : name;
            this.corner = corner;
            this.width = width;
            this.height = height;
            this.length = length;
            this.source = source;
        }

        boolean covers(BlockPos pos) {
            int x = pos.getX() - corner.getX(), y = pos.getY() - corner.getY(), z = pos.getZ() - corner.getZ();
            return x >= 0 && y >= 0 && z >= 0 && x < width && y < height && z < length;
        }

        /** The drawing, or null while it is being read or when it is gone. */
        BuildingCells cells() { return cells; }
        boolean undrawn() { return lostDrawing; }
        int size() { return cells == null ? 0 : cells.size(); }
        BlockPos at(int n) { return corner.offset(cells.x(n), cells.y(n), cells.z(n)); }

        BlockState target(BlockPos pos) {
            return cells == null ? null : cells.at(pos.getX() - corner.getX(), pos.getY() - corner.getY(), pos.getZ() - corner.getZ());
        }

        DamageLedger.Site entry() {
            return new DamageLedger.Site(id, name, corner, width, height, length, cells != null && cells.exact);
        }
    }

    private final ProjectJournal journal;
    private final Supplier<SchematicArchive> archive;
    private final WorksArchive works;
    private final Path library, copies;
    private final ExecutorService reader = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("Olympus receipts").factory());
    private final Map<String, Building> buildings = new LinkedHashMap<>();
    private final Long2ObjectOpenHashMap<List<Building>> chunks = new Long2ObjectOpenHashMap<>();
    private Object[] shown = {};
    private long clock;

    /** library is the folder of the owner's drawings. Copies go beside the world's other receipts. */
    SiteReceipts(ProjectJournal journal, Supplier<SchematicArchive> archive, WorksArchive works, Path library, Path copies) {
        this.journal = journal;
        this.archive = archive;
        this.works = works;
        this.library = library;
        this.copies = copies;
    }

    java.util.Collection<Building> all() { return buildings.values(); }
    Building building(String id) { return buildings.get(id); }

    /** Those whose box holds this cell. Usually none and the answer costs one map read. */
    List<Building> near(BlockPos pos) {
        var here = chunks.get(chunk(pos.getX() >> 4, pos.getZ() >> 4));
        return here == null ? List.of() : here;
    }

    private static long chunk(int x, int z) { return (long) x << 32 | z & 0xffffffffL; }

    /** Once a tick. Does something only when a receipt changed or a drawing has arrived. Returns whether one arrived. */
    boolean refresh() {
        clock++;
        var halls = journal.halls();
        var sites = archive.get();
        var now = new Object[]{journal.latest(), journal.beside(), journal.settlement().completed(), halls.revision(),
                sites == null ? null : sites.sites(), works.sites()};
        boolean same = shown.length == now.length;
        for (int i = 0; same && i < now.length; i++) same = shown[i] == now[i];
        if (!same) {
            shown = now;
            list();
        }
        boolean arrived = false;
        for (var building : buildings.values()) {
            if (building.loading == null || !building.loading.isDone()) continue;
            building.cells = building.loading.join();
            building.lostDrawing = building.cells == null;
            building.loading = null;
            building.used = clock;
            arrived = true;
            if (building.lostDrawing) LOG.info("event=receipt_undrawn building={} name=\"{}\"", building.id, building.name);
        }
        if (arrived) trim();
        return arrived;
    }

    private void list() {
        var found = new LinkedHashMap<String, Building>();
        for (var house : journal.settlement().completed()) house(found, house);
        for (var house : journal.beside()) house(found, house);
        if (journal.latest() != null) house(found, journal.latest());
        journal.halls().each((site, finished) -> {
            var id = "hall:" + site.x() + "," + site.y() + "," + site.z() + ":" + Integer.toHexString(site.fingerprint());
            var known = buildings.get(id);
            if (known == null) known = new Building(id, "Studio " + site.style() + " hall", new BlockPos(site.x(), site.y() - 1, site.z()),
                    site.width(), CustomArchive.rise(site) + 2, site.depth(), () -> hall(site));
            known.finished = finished;
            found.put(id, known);
        });
        var drawn = archive.get();
        if (drawn != null) for (var site : drawn.sites()) {
            var id = "blueprint:" + site.x() + "," + site.y() + "," + site.z() + ":" + site.fingerprint();
            var known = buildings.get(id);
            if (known == null) known = new Building(id, site.name(), new BlockPos(site.x(), site.y(), site.z()),
                    site.width(), site.height(), site.length(), () -> drawing(site.fingerprint(), site.name()));
            // Given up with every block laid counts too. Only scaffolding was left behind there, and no crew comes back for it.
            known.finished = site.complete() || !site.running() && site.done().cardinality() == site.targets();
            found.put(id, known);
        }
        // Last, because a house can stand on an old path.
        for (var site : works.sites()) {
            var known = buildings.get(site.id());
            if (known == null || !site.equals(known.work)) {
                known = new Building(site.id(), site.name(), site.corner(), site.width(), site.height(), site.length(), null);
                known.work = site;
                known.cells = site.read();
            }
            known.finished = true;
            found.put(site.id(), known);
        }
        buildings.clear();
        buildings.putAll(found);
        chunks.clear();
        for (var building : buildings.values()) {
            for (int x = building.corner.getX() >> 4; x <= building.corner.getX() + building.width - 1 >> 4; x++)
                for (int z = building.corner.getZ() >> 4; z <= building.corner.getZ() + building.length - 1 >> 4; z++)
                    chunks.computeIfAbsent(chunk(x, z), key -> new ArrayList<>(2)).add(building);
        }
    }

    /** Footings lie one row under the floor. Later changes of the same house, such as a new roof, change its cells and not its id. */
    private void house(Map<String, Building> found, ProjectJournal.Entry house) {
        int rise = 0;
        for (var cell : house.cells()) rise = Math.max(rise, cell.y());
        int height = rise + 3;
        var id = "house:" + house.x() + "," + house.y() + "," + house.z() + ":" + house.width() + "x" + house.depth() + "x" + height;
        var known = buildings.get(id);
        if (known == null) known = new Building(id, house.name(), new BlockPos(house.x(), house.y() - 1, house.z()), house.width(), height,
                house.depth(), null);
        known.finished = house.state().equals("built");
        if (known.drawn != house.cells() && !house.cells().equals(known.drawn)) {
            var parts = house.cells().stream().map(b -> new BuildingCells.Part(b.x(), b.y() + 1, b.z(), b.item())).toList();
            known.cells = BuildingCells.of(house.width(), height, house.depth(), parts);
        }
        known.drawn = house.cells();
        found.put(id, known);
    }

    private static BuildingCells hall(CustomArchive.Site site) {
        var plan = CustomArchive.redraw(site);
        if (plan == null) return null;
        return BuildingCells.of(site.width(), CustomArchive.rise(site) + 2, site.depth(), plan.cells().stream()
                .map(b -> new BuildingCells.Part(b.x(), b.y() + 1, b.z(), b.state() == null ? b.item() : b.state())).toList());
    }

    /** The copy beside the world, else the owner's file if it is still the same drawing. Then a copy is made of it. */
    private BuildingCells drawing(String fingerprint, String name) throws IOException {
        var copy = copies.resolve(fingerprint + ".json");
        if (Files.exists(copy)) try {
            return BuildingCells.read(copy);
        } catch (IOException damaged) {
            LOG.warn("event=receipt_copy_unreadable fingerprint={}", fingerprint);
        }
        var cells = BuildingCells.read(BlueprintLibrary.locate(library, name), fingerprint);
        store(copy, cells);
        return cells;
    }

    private void store(Path copy, BuildingCells cells) {
        try {
            if (Files.isDirectory(copies)) try (var files = Files.list(copies)) {
                if (files.limit(COPIES).count() >= COPIES) return;
            }
            cells.write(copy);
        } catch (IOException | RuntimeException full) {
            LOG.warn("event=receipt_copy_failed type={}", full.getClass().getSimpleName());
        }
    }

    /** A crew starts on this drawing. Its file can change or go before the last block is laid, and substitutions are in no file. */
    void remember(SchematicPlan plan) {
        reader.execute(() -> {
            var copy = copies.resolve(plan.fingerprint + ".json");
            if (!Files.exists(copy)) store(copy, BuildingCells.of(plan.model, plan.entries));
        });
    }

    /** Ask for the drawing. The answer is there a few ticks later. */
    void load(Building building) {
        building.used = clock;
        if (building.cells != null || building.lostDrawing || building.loading != null || building.source == null) return;
        building.loading = CompletableFuture.supplyAsync(() -> {
            try {
                return building.source.call();
            } catch (Exception gone) {
                return null;
            }
        }, reader);
    }

    private void trim() {
        long total = 0;
        for (var b : buildings.values()) total += b.size();
        while (total > BUDGET) {
            Building oldest = null;
            for (var b : buildings.values()) if (b.cells != null && b.source != null && b.used < clock && (oldest == null || b.used < oldest.used)) oldest = b;
            if (oldest == null) return;
            total -= oldest.size();
            oldest.cells = null;
        }
    }

    /** A path, a town wall or a porch is finished. */
    void finished(String name, Map<BlockPos, BlockState> blocks) { works.record(name, blocks); }

    @Override public void close() {
        reader.shutdown();
        works.close();
    }
}
