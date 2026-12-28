package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * What explosions, and the fire, water and gravity after them, took from the crew's buildings. Nothing leaves the record by
 * itself: a cell is settled when the block of its receipt is back, when a person changes it, or when the crew gives it up.
 * The record says what to rebuild and never allows anybody to look at or build something unseen. Overworld, server thread.
 */
public final class SiteDamage {
    /** Whether a cell belongs to a building. UNDECIDED while its drawing is still being read, for a few seconds after a start. */
    enum Owner { NONE, BUILDING, UNDECIDED }

    record Held(String why, long until) {}

    /**
     * One damaged building. lost is in the order it can go back: lowest row first, then what hangs on it, doors last.
     * ground are natural cells under and beside the walls that the crater crew has still to fill. An unfinished building
     * belongs to its own crew as long as one is on it.
     */
    record Site(String id, String name, BlockPos corner, int width, int height, int depth, Map<BlockPos, BlockState> lost,
                long since, boolean finished, Set<BlockPos> ground, Map<BlockPos, Held> held) {}

    private static final String FILE = "olympus-damage.json";
    private static final int MAX_BYTES = 16 << 20, WAITING = 4096, RECONCILE = 64;

    /** Natural ground, as far as anybody knows before the drawing has been read. */
    private record Ground(BlockPos pos, BlockState before, Vec3 center) {}

    record Change(BlockPos pos, BlockState before, BlockState now, ChangeOrigin.By by, long time) {}

    static final class Memory {
        final ServerLevel level;
        final SiteReceipts receipts;
        final LiveSnapshotWriter<DamageLedger.Saved> writer;
        final DamageAudit audit;
        DamageLedger ledger = new DamageLedger();
        /** Changes inside the box of a drawing that is still being read. */
        final List<Change> waiting = new ArrayList<>();
        final List<Ground> ground = new ArrayList<>();
        /** Recorded cells to compare with the world once their chunk is there: after a crash the two may differ. */
        final List<BlockPos> unchecked = new ArrayList<>();
        final Map<String, Order> orders = new HashMap<>();
        List<Site> view = List.of();
        long viewed = -1, viewTime, written;
        boolean saved;

        Memory(ServerLevel level, SiteReceipts receipts, Path file) {
            this.level = level;
            this.receipts = receipts;
            writer = new LiveSnapshotWriter<>(file);
            audit = new DamageAudit(receipts);
        }
    }

    private record Order(int added, LinkedHashMap<BlockPos, BlockState> cells) {}

    private static Memory memory;
    private static boolean listening;

    private SiteDamage() {}

    // ---- Start and stop ----

    /** Once per start, before anybody joins. library is where the owner's drawings are. */
    static void track(ServerLevel level, ProjectJournal journal, Supplier<SchematicArchive> archive, Path library) {
        var root = level.getServer().getWorldPath(LevelResource.ROOT);
        var file = root.resolve(FILE);
        var next = new Memory(level, new SiteReceipts(journal, archive, new WorksArchive(root.resolve("olympus-works.json")),
                library, root.resolve("olympus-receipts")), file);
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            next.saved = true;
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES)
                    throw new IllegalArgumentException("Unexpected damage record");
                var json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                next.ledger = DamageLedger.load(json.fromJson(Files.readString(file), DamageLedger.Saved.class));
                next.written = next.ledger.revision();
                for (var site : next.ledger.sites()) next.unchecked.addAll(site.lost.keySet());
                Olympus.LOG.info("event=damage_restored buildings={} cells={}", next.ledger.sites().size(), next.ledger.lost());
            } catch (IOException | RuntimeException failure) {
                // Kept for whoever wants to look. What it named is found again by the residents who see the holes.
                Olympus.LOG.warn("event=damage_unreadable type={}", failure.getClass().getSimpleName());
                try {
                    Files.move(file, file.resolveSibling(FILE + ".unreadable"), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException stuck) {
                    Olympus.LOG.warn("event=damage_unmovable type={}", stuck.getClass().getSimpleName());
                }
            }
        }
        if (memory != null) memory.receipts.close();
        memory = next;
        ChangeOrigin.reset();
        if (!listening) {
            listening = true;
            ServerTickEvents.START_SERVER_TICK.register(server -> ChangeOrigin.reset());
            ServerTickEvents.END_SERVER_TICK.register(server -> tick());
        }
    }

    static void close(ServerLevel level) {
        var m = of(level);
        if (m == null) return;
        memory = null;
        m.receipts.close();
        // A world whose buildings were never touched keeps no file.
        if (m.saved || !m.ledger.empty()) m.writer.finish(m.ledger.save());
        else m.writer.discard();
    }

    /** A crew starts on this drawing. A copy of it stays with the world. */
    static void remember(SchematicPlan plan) { if (memory != null) memory.receipts.remember(plan); }

    /** The crew has finished a path, a town wall, a porch. The blocks are those it has just checked itself. */
    static void finished(ServerLevel level, String name, Map<BlockPos, BlockState> blocks) {
        var m = of(level);
        if (m != null) m.receipts.finished(name, blocks);
    }

    private static Memory of(ServerLevel level) { return memory != null && memory.level == level ? memory : null; }

    // ---- Every change of a block ----

    /** From the chunk itself, after the change. Costs one map read away from buildings. */
    public static void changed(ServerLevel level, BlockPos pos, BlockState before, BlockState now) {
        TowerSteps.changed(level, pos, now.getBlock());
        var m = of(level);
        if (m == null || !level.getServer().isSameThread()) return;
        change(m, new Change(pos, before, now, ChangeOrigin.now(), level.getGameTime()), true);
    }

    /** An explosion took this block. If no building misses it, the crater crew has it, as soon as that is certain. */
    static void crater(ServerLevel level, BlockPos pos, BlockState before, Vec3 center) {
        var m = of(level);
        var owner = owner(level, pos);
        if (owner == Owner.NONE) Craters.lost(level, pos, before, center);
        else if (owner == Owner.UNDECIDED && m.ground.size() < WAITING) m.ground.add(new Ground(pos.immutable(), before, center));
    }

    private static boolean person(ChangeOrigin.By by) { return by == ChangeOrigin.By.PERSON || by == ChangeOrigin.By.SOMEONE; }

    /** Sorts one change. Looks at receipts and at the change itself, never at the world. */
    static void change(Memory m, Change c, boolean first) {
        var pos = c.pos();
        var damaged = m.ledger.missing(pos);
        if (damaged != null) {
            if (CellMatch.holds(damaged.lost.get(pos).state(), c.now(), damaged.exact)) m.ledger.restored(pos);
            else if (person(c.by()) && !clearing(c)) {
                var building = m.receipts.building(damaged.id);
                m.ledger.keep(damaged, pos, building == null ? 0 : size(building));
            }
            return;
        }
        for (var building : m.receipts.near(pos)) {
            if (!building.covers(pos)) continue;
            if (c.by() == ChangeOrigin.By.MACHINE) return;
            if (building.undrawn()) {
                undrawn(m, building, c);
                continue;
            }
            if (building.cells() == null) {
                m.receipts.load(building);
                if (first && m.waiting.size() < WAITING) m.waiting.add(new Change(pos.immutable(), c.before(), c.now(), c.by(), c.time()));
                continue;
            }
            var target = building.target(pos);
            if (target == null) continue;
            if (CellMatch.holds(target, c.now(), building.cells().exact)) m.ledger.unkeep(building.id, pos);
            else if (person(c.by())) {
                // A lid opened or a candle lit is use, not an alteration.
                if (c.before().getBlock() != c.now().getBlock() && !(CellMatch.gone(c.before()) && CellMatch.gone(c.now()))) m.ledger.keep(building.entry(), pos, size(building));
            }
            else if (!CellMatch.gone(c.now()) || !CellMatch.alike(target, c.before())) continue;
            else if (c.by() == ChangeOrigin.By.CREW) {
                // The crew moves its chests and furnaces about. Any other block it takes out it has to put back.
                if (building.finished && CellMatch.furniture(c.before())) m.ledger.keep(building.entry(), pos, size(building));
                else if (building.finished) m.audit.doubt(building, pos, c.time());
            }
            // Sand slides into the hole a person dug under it. That is their hole.
            else if (c.by() == ChangeOrigin.By.NATURE && c.before().getBlock() instanceof FallingBlock && m.ledger.kept(building.id, pos.below()))
                m.ledger.keep(building.entry(), pos, size(building));
            // An older receipt names only the block. Which way it faced is known from what stood there.
            else m.ledger.lose(building.entry(), pos, building.cells().exact ? target : c.before(), cause(c.by()), c.time());
            return;
        }
    }

    /** Somebody puts out a fire, scoops up water or shovels out what slid into the hole. They still want their wall back. */
    private static boolean clearing(Change c) {
        return CellMatch.gone(c.now()) && (CellMatch.gone(c.before()) || CellMatch.filled(c.before()));
    }

    private static DamageLedger.Cause cause(ChangeOrigin.By by) {
        return by == ChangeOrigin.By.BLAST ? DamageLedger.Cause.BLAST : DamageLedger.Cause.AFTER;
    }

    /** The drawing is lost, so every solid block in the box counts as part of the building. */
    private static void undrawn(Memory m, SiteReceipts.Building building, Change c) {
        if (!CellMatch.stood(c.before())) return;
        if (person(c.by())) m.ledger.keep(building.entry(), c.pos(), 0);
        else if (c.by() != ChangeOrigin.By.CREW && building.finished && CellMatch.gone(c.now())) m.ledger.lose(building.entry(), c.pos(), c.before(), cause(c.by()), c.time());
    }

    /** A person who clears half the plot of an unfinished house has not torn it down. */
    private static int size(SiteReceipts.Building building) { return building.finished ? building.size() : 0; }

    // ---- Once a tick ----

    private static void tick() {
        var m = memory;
        if (m == null) return;
        if (m.receipts.refresh()) {
            var waiting = List.copyOf(m.waiting);
            m.waiting.clear();
            for (var c : waiting) change(m, c, true);
            var ground = List.copyOf(m.ground);
            m.ground.clear();
            for (var g : ground) if (CellMatch.gone(m.level.getBlockState(g.pos()))) crater(m.level, g.pos(), g.before(), g.center());
        }
        for (int i = 0; i < RECONCILE && !m.unchecked.isEmpty(); i++) {
            var pos = m.unchecked.removeLast();
            var site = m.ledger.missing(pos);
            if (site == null) continue;
            if (!m.level.isLoaded(pos)) {
                m.unchecked.addFirst(pos);
                break;
            }
            if (CellMatch.holds(site.lost.get(pos).state(), m.level.getBlockState(pos), site.exact)) m.ledger.restored(pos);
        }
        m.audit.tick(m.level, m.ledger);
        if (m.ledger.revision() != m.written && m.level.getGameTime() % 20 == 0) {
            m.written = m.ledger.revision();
            m.saved = true;
            m.writer.publish(m.ledger.save());
        }
    }

    // ---- For the crews that repair ----

    static long revision(ServerLevel level) {
        var m = of(level);
        return m == null ? 0 : m.ledger.revision();
    }

    /** Every building with something missing. The same list until the record changes, the ground at most a second old. */
    static List<Site> open(ServerLevel level) {
        var m = of(level);
        if (m == null) return List.of();
        long now = level.getGameTime();
        if (m.viewed == m.ledger.revision() && now - m.viewTime < 20) return m.view;
        var out = new ArrayList<Site>();
        for (var site : m.ledger.sites()) {
            if (site.lost.isEmpty()) continue;
            var building = m.receipts.building(site.id);
            var held = new HashMap<BlockPos, Held>();
            site.held.forEach((pos, why) -> held.put(pos, new Held(why.why(), why.until())));
            out.add(new Site(site.id, site.name, site.corner, site.width, site.height, site.length, order(m, site), site.since,
                    building == null || building.finished, ground(level, site), Map.copyOf(held)));
        }
        m.orders.keySet().removeIf(id -> m.ledger.site(id) == null);
        m.viewed = m.ledger.revision();
        m.viewTime = now;
        return m.view = List.copyOf(out);
    }

    /** Worked out when something new is missing. Blocks that are back only leave it. */
    private static Map<BlockPos, BlockState> order(Memory m, DamageLedger.Site site) {
        var known = m.orders.get(site.id);
        if (known == null || known.added() != site.added || !known.cells().keySet().containsAll(site.lost.keySet())) {
            var cells = new HashMap<BlockPos, BlockState>();
            site.lost.forEach((pos, loss) -> cells.put(pos, loss.state()));
            known = new Order(site.added, RepairOrder.of(cells));
        } else {
            var left = new LinkedHashMap<>(known.cells());
            left.keySet().retainAll(site.lost.keySet());
            known = new Order(site.added, left);
        }
        m.orders.put(site.id, known);
        return java.util.Collections.unmodifiableMap(known.cells());
    }

    /** Holes in natural ground that touch the columns of this building, below what is built there. The crater crew has them. */
    private static Set<BlockPos> ground(ServerLevel level, DamageLedger.Site site) {
        var ground = new LinkedHashSet<BlockPos>();
        for (var crater : Craters.view(level)) for (var pos : crater.cells.keySet())
            if (pos.getX() >= site.corner.getX() - 1 && pos.getX() <= site.corner.getX() + site.width
                    && pos.getZ() >= site.corner.getZ() - 1 && pos.getZ() <= site.corner.getZ() + site.length
                    && pos.getY() < site.corner.getY() + site.height && !site.lost.containsKey(pos)) ground.add(pos);
        return ground;
    }

    /** The block that has to come back here, or null. */
    static BlockState target(ServerLevel level, BlockPos pos) {
        var m = of(level);
        var site = m == null ? null : m.ledger.missing(pos);
        return site == null ? null : site.lost.get(pos).state();
    }

    /** A repair that has checked its own block. Turned the wrong way it still counts as missing. */
    static void repaired(ServerLevel level, BlockPos pos) {
        var m = of(level);
        var site = m == null ? null : m.ledger.missing(pos);
        if (site != null && CellMatch.holds(site.lost.get(pos).state(), level.getBlockState(pos), site.exact)) m.ledger.restored(pos);
    }

    /** Put off, with a reason for the owner. The cell stays on the record. */
    static void defer(ServerLevel level, BlockPos pos, String why, int ticks) {
        var m = of(level);
        if (m != null) m.ledger.hold(pos, why, level.getGameTime() + ticks);
    }

    /** This cell stays as it is from now on. */
    static void retire(ServerLevel level, BlockPos pos) {
        var m = of(level);
        var site = m == null ? null : m.ledger.missing(pos);
        if (site != null) m.ledger.keep(site, pos, 0);
    }

    /** Nobody repairs this building any more. */
    static void giveUp(ServerLevel level, String id, String why) {
        var m = of(level);
        if (m == null || m.ledger.site(id) == null) return;
        Olympus.LOG.info("event=damage_given_up building={} reason=\"{}\"", id, why);
        m.ledger.giveUp(id);
    }

    static Owner owner(ServerLevel level, BlockPos pos) {
        var m = of(level);
        if (m == null) return Owner.NONE;
        if (m.ledger.missing(pos) != null) return Owner.BUILDING;
        var answer = Owner.NONE;
        for (var building : m.receipts.near(pos)) {
            if (!building.covers(pos)) continue;
            if (building.target(pos) != null) return Owner.BUILDING;
            if (building.cells() == null && !building.undrawn()) {
                m.receipts.load(building);
                answer = Owner.UNDECIDED;
            }
        }
        return answer;
    }

    /** Lost cells near somebody, in no order. */
    static List<BlockPos> nearby(ServerLevel level, BlockPos here, double range) {
        var m = of(level);
        if (m == null || m.ledger.lost() == 0) return List.of();
        var out = new ArrayList<BlockPos>();
        for (var site : m.ledger.sites()) for (var pos : site.lost.keySet()) if (pos.closerThan(here, range)) out.add(pos);
        return out;
    }

    /** For tests: the record itself. */
    static DamageLedger ledger(ServerLevel level) {
        var m = of(level);
        return m == null ? new DamageLedger() : m.ledger;
    }
}
