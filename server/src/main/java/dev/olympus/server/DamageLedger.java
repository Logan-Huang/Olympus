package dev.olympus.server;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which paid cells of which building are missing, and which of them a person wants as they are. A cell leaves the list when
 * its block is back, when a person changes it, or when it is given up. Time alone removes nothing. Never reads a world.
 */
final class DamageLedger {
    static final int SITES = 640, CELLS = 16_384, TOTAL = 65_536, WHY = 160;

    enum Cause { BLAST, AFTER, SEEN }

    record Loss(BlockState state, Cause cause) {}
    record Held(String why, long until) {}

    /** One building, by its box. exact says whether the states or only the blocks are known. */
    static final class Site {
        final String id, name;
        final BlockPos corner;
        final int width, height, length;
        final boolean exact;
        final Map<BlockPos, Loss> lost = new LinkedHashMap<>();
        final Set<BlockPos> kept = new HashSet<>();
        final Map<BlockPos, Held> held = new HashMap<>();
        long since;
        /** Counts what was added to {@link #lost}, so that an order worked out for it can be kept while cells only leave. */
        int added;
        /** A person has changed most of it, or it was given up as a whole. */
        boolean released;

        Site(String id, String name, BlockPos corner, int width, int height, int length, boolean exact) {
            if (id == null || !id.matches("[a-z]{1,16}:[-0-9,]{1,40}:[0-9a-zA-Z_.-]{1,64}") || name == null || name.length() > 64
                    || width < 1 || height < 1 || length < 1 || (long) width * height * length > Integer.MAX_VALUE
                    || Math.abs((long) corner.getX()) > 30_000_000 || Math.abs((long) corner.getZ()) > 30_000_000
                    || Math.abs((long) corner.getY()) > 2048) throw new IllegalArgumentException("Invalid damaged building");
            this.id = id;
            this.name = name;
            this.corner = corner.immutable();
            this.width = width;
            this.height = height;
            this.length = length;
            this.exact = exact;
        }

        boolean covers(BlockPos pos) {
            int x = pos.getX() - corner.getX(), y = pos.getY() - corner.getY(), z = pos.getZ() - corner.getZ();
            return x >= 0 && y >= 0 && z >= 0 && x < width && y < height && z < length;
        }

        private int index(BlockPos pos) {
            return ((pos.getY() - corner.getY()) * length + pos.getZ() - corner.getZ()) * width + pos.getX() - corner.getX();
        }

        private BlockPos at(int index) {
            if (index < 0 || index >= width * height * length) throw new IllegalArgumentException("Cell outside its building");
            return corner.offset(index % width, index / (width * length), index / width % length);
        }
    }

    private final Map<String, Site> sites = new LinkedHashMap<>();
    private final Map<BlockPos, Site> index = new HashMap<>();
    private long revision;

    /** Changes with every change of the record. */
    long revision() { return revision; }
    Collection<Site> sites() { return sites.values(); }
    Site site(String id) { return sites.get(id); }
    boolean empty() { return sites.isEmpty(); }
    /** The building that misses the block here, if one does. */
    Site missing(BlockPos pos) { return index.get(pos); }
    int lost() { return index.size(); }

    boolean kept(String id, BlockPos pos) {
        var site = sites.get(id);
        return site != null && (site.released || site.kept.contains(pos));
    }

    /** The entry of a building, made when something happens to it. Null when the record is full. */
    private Site entry(Site building) {
        var site = sites.get(building.id);
        if (site != null) return site;
        if (sites.size() >= SITES) return null;
        sites.put(building.id, building);
        return building;
    }

    /** True when it was new. What does not fit is not lost for good: whoever sees the hole later reports it again. */
    boolean lose(Site building, BlockPos pos, BlockState state, Cause cause, long time) {
        if (index.containsKey(pos) || !building.covers(pos) || index.size() >= TOTAL) return false;
        var site = entry(building);
        if (site == null || site.released || site.kept.contains(pos) || site.lost.size() >= CELLS) return false;
        if (site.lost.isEmpty()) site.since = time;
        var at = pos.immutable();
        site.lost.put(at, new Loss(state, cause));
        site.added++;
        index.put(at, site);
        revision++;
        return true;
    }

    /** The block is back. */
    boolean restored(BlockPos pos) {
        var site = index.remove(pos);
        if (site == null) return false;
        site.lost.remove(pos);
        site.held.remove(pos);
        if (blank(site)) sites.remove(site.id);
        revision++;
        return true;
    }

    /** A person wants the cell as it is now, or nobody will ever repair it. size is the number of paid cells, 0 if unknown. */
    void keep(Site building, BlockPos pos, int size) {
        var site = building.covers(pos) ? entry(building) : null;
        if (site == null || site.released) return;
        if (index.remove(pos, site)) {
            site.lost.remove(pos);
            site.held.remove(pos);
        } else if (site.kept.contains(pos)) return;
        site.kept.add(pos.immutable());
        // Whoever has taken half a building apart does not want it back.
        if (site.kept.size() >= CELLS || size > 0 && site.kept.size() * 2 > size) release(site);
        revision++;
    }

    /** A person has put the receipt's own block back. */
    void unkeep(String id, BlockPos pos) {
        var site = sites.get(id);
        if (site == null || !site.kept.remove(pos)) return;
        if (blank(site)) sites.remove(id);
        revision++;
    }

    boolean hold(BlockPos pos, String why, long until) {
        var site = index.get(pos);
        if (site == null) return false;
        site.held.put(pos.immutable(), new Held(why.length() > WHY ? why.substring(0, WHY) : why, until));
        revision++;
        return true;
    }

    /** The building is not repaired any more, now or later. */
    void giveUp(String id) {
        var site = sites.get(id);
        if (site == null || site.released) return;
        release(site);
        revision++;
    }

    private void release(Site site) {
        for (var pos : site.lost.keySet()) index.remove(pos, site);
        site.lost.clear();
        site.held.clear();
        site.kept.clear();
        site.released = true;
    }

    private static boolean blank(Site site) { return !site.released && site.lost.isEmpty() && site.kept.isEmpty(); }

    // ---- Saved with the world ----

    record SavedHeld(int cell, String why, long until) {}
    /** lost holds three numbers a cell: its place in the box, its state in the palette, its cause. */
    record SavedSite(String id, String name, int x, int y, int z, int width, int height, int length, boolean exact, boolean released,
                     long since, List<String> palette, List<Integer> lost, List<Integer> kept, List<SavedHeld> held) {}
    record Saved(int version, List<SavedSite> sites) {}

    Saved save() {
        var out = new ArrayList<SavedSite>();
        for (var site : sites.values()) {
            var palette = new LinkedHashMap<BlockState, Integer>();
            var lost = new ArrayList<Integer>(site.lost.size() * 3);
            site.lost.forEach((pos, loss) -> {
                lost.add(site.index(pos));
                lost.add(palette.computeIfAbsent(loss.state(), state -> palette.size()));
                lost.add(loss.cause().ordinal());
            });
            out.add(new SavedSite(site.id, site.name, site.corner.getX(), site.corner.getY(), site.corner.getZ(), site.width, site.height,
                    site.length, site.exact, site.released, site.since, palette.keySet().stream().map(BlockStateParser::serialize).toList(),
                    lost, site.kept.stream().map(site::index).toList(), site.held.entrySet().stream()
                    .map(e -> new SavedHeld(site.index(e.getKey()), e.getValue().why(), e.getValue().until())).toList()));
        }
        return new Saved(1, out);
    }

    /** Refuses a file it does not understand as a whole. Only a block another game version has renamed is left out. */
    static DamageLedger load(Saved saved) {
        if (saved == null || saved.version() != 1 || saved.sites() == null || saved.sites().size() > SITES)
            throw new IllegalArgumentException("Unknown damage record");
        var ledger = new DamageLedger();
        for (var from : saved.sites()) {
            var site = new Site(from.id(), from.name(), new BlockPos(from.x(), from.y(), from.z()), from.width(), from.height(),
                    from.length(), from.exact());
            var lost = from.lost();
            if (lost.size() % 3 != 0 || lost.size() / 3 > CELLS || from.kept().size() > CELLS || from.held().size() > CELLS
                    || ledger.sites.containsKey(site.id)) throw new IllegalArgumentException("Invalid damage record");
            var palette = from.palette().stream().map(BuildingCells::parse).toArray(BlockState[]::new);
            site.since = from.since();
            site.released = from.released();
            for (int i = 0; i < lost.size(); i += 3) {
                var pos = site.at(lost.get(i));
                var state = palette[lost.get(i + 1)];
                if (state == null || site.released || ledger.index.size() >= TOTAL || ledger.index.containsKey(pos)) continue;
                site.lost.put(pos, new Loss(state, Cause.values()[lost.get(i + 2)]));
                ledger.index.put(pos, site);
            }
            for (int cell : from.kept()) if (!site.released && !site.lost.containsKey(site.at(cell))) site.kept.add(site.at(cell));
            for (var held : from.held()) if (site.lost.containsKey(site.at(held.cell())))
                site.held.put(site.at(held.cell()), new Held(held.why().length() > WHY ? held.why().substring(0, WHY) : held.why(), held.until()));
            if (!blank(site)) ledger.sites.put(site.id, site);
        }
        return ledger;
    }
}
