package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/**
 * Holes in natural ground where the crew lives: what an explosion took, what residents dug for loose earth beside a
 * building, and what fell in afterwards. Any solid placement retires a cell. A human who digs beside a crater holds the
 * work up, and one who goes on digging takes the whole hole over. What a human dug near a building is never filled.
 * A damage record never gives permission to inspect or build unseen cells.
 */
final class Craters {
    static final int MAX = 64;
    static final int CELLS = 512;
    /** Five in-game days of world time. Beside a building a hole is remembered until it is filled. */
    static final long LIFETIME = 120_000;
    /** What a worker had to leave open gets another try after three in-game days. */
    private static final long AGAIN = 72_000;
    private static final int MARKS = 2048;
    /** Blocks a human digs beside a crater, within two minutes of each other, before the hole is theirs. */
    private static final int THEIRS = 4, THEIR_PAUSE = 1200, THEIR_TIME = 2400;
    /** Earth taken this near to other loose earth belongs to the same dig. */
    private static final int DIG = 8;
    private static final int RANGE = 48;
    private static final String FILE = "olympus-craters.json";

    static final class Crater {
        final BlockPos center;
        final CraterPlan.Kind kind;
        long time;
        final LinkedHashMap<BlockPos, String> cells = new LinkedHashMap<>();
        UUID worker;
        long lease;
        long retryAt;
        int failures;
        /** What stopped the last one who tried. */
        private String stopped;
        /** Grows with every cell that joins, so that a worker on the job notices. */
        int grown;
        /** Cells came in since the last look for neighbours. */
        private boolean fresh = true;
        /** Not now: a crew still digs or builds here, or a human is at it. Renewed on the planning interval. */
        private boolean waits;
        private int dug;
        private long dugAt = Long.MIN_VALUE / 2;

        Crater(BlockPos center, CraterPlan.Kind kind, long time) {
            this.center = center.immutable();
            this.kind = kind;
            this.time = time;
        }

        /** The next one may take it, with every cell that is still open. Soon, or after a while when it did not work. */
        void free(long now, boolean failed) { free(now, failed ? "" : null); }

        /** @param why what stopped the worker, or null when nothing did */
        void free(long now, String why) {
            worker = null;
            lease = 0;
            retryAt = now + (why == null ? 100 : HoleChore.rest(failures++, chore() && !why.isEmpty() && why.equals(stopped)));
            stopped = why;
        }

        /** No creeper did this. It can wait for somebody with time and earth. */
        boolean chore() { return kind != CraterPlan.Kind.BLAST; }

        int surface() {
            int top = Integer.MIN_VALUE;
            for (var pos : cells.keySet()) top = Math.max(top, pos.getY());
            return top == Integer.MIN_VALUE ? center.getY() : top + 1;
        }
    }

    private static final class Memory {
        final ServerLevel level;
        final ProjectJournal journal;
        final Claims claims;
        final FoundingSite founding;
        final Supplier<List<SchematicArchive.Site>> sites;
        final List<Crater> craters = new ArrayList<>();
        /** Ground that stays as it is: when it was marked, or {@code HUMAN} for what a human dug. */
        final LinkedHashMap<BlockPos, Long> marks = new LinkedHashMap<>();
        final Map<BlockPos, Crater> index = new HashMap<>();
        final LiveSnapshotWriter<CraterPlan.Saved> writer;
        boolean dirty, saved;
        long blastTime = Long.MIN_VALUE;
        Vec3 blastCenter;
        Crater blast;
        final YardWatch watch = new YardWatch();
        private List<CraterPlan.Area> areas = List.of();
        private long areasAt = Long.MIN_VALUE / 2;

        Memory(ServerLevel level, ProjectJournal journal, Claims claims, FoundingSite founding,
               Supplier<List<SchematicArchive.Site>> sites, Path file) {
            this.level = level;
            this.journal = journal;
            this.claims = claims;
            this.founding = founding;
            this.sites = sites;
            writer = new LiveSnapshotWriter<>(file);
        }

        /** The footprint of every building the crew has a receipt for, finished or not. Two seconds old at most. */
        List<CraterPlan.Area> areas() {
            long now = level.getGameTime();
            if (now >= areasAt && now - areasAt < 40) return areas;
            areasAt = now;
            var all = new ArrayList<CraterPlan.Area>();
            for (var home : journal.settlement().completed()) all.add(area(home));
            if (journal.latest() != null) all.add(area(journal.latest()));
            for (var hall : journal.halls().sites()) all.add(new CraterPlan.Area(hall.x(), hall.y(), hall.z(), hall.width(), hall.depth()));
            for (var site : sites.get()) all.add(area(site));
            return areas = List.copyOf(all);
        }

        /** Beside or under a building. */
        boolean yard(BlockPos pos) {
            for (var area : areas()) if (CraterPlan.near(pos.getX(), pos.getY(), pos.getZ(), area, CraterPlan.YARD, CraterPlan.RISE)) return true;
            return false;
        }

        /** Within so many blocks of a site where a crew is at work now. It still needs its loose earth. */
        boolean crewNear(BlockPos pos, int margin) {
            for (var site : sites.get()) if (site.running()
                    && CraterPlan.near(pos.getX(), pos.getY(), pos.getZ(), area(site), margin, CraterPlan.RISE)) return true;
            var latest = journal.latest();
            return latest != null && latest.state().equals("building")
                    && CraterPlan.near(pos.getX(), pos.getY(), pos.getZ(), area(latest), margin, CraterPlan.RISE);
        }
    }

    private static final long HUMAN = Long.MAX_VALUE;

    private static final Map<ServerLevel, Memory> MEMORY = new WeakHashMap<>();
    private static boolean listening;

    private Craters() {}

    /** Server thread, once per start. A damaged save is reported and replaced, never trusted. */
    static void track(ServerLevel level, ProjectJournal journal, Claims claims, FoundingSite founding,
                      Supplier<List<SchematicArchive.Site>> sites) {
        var file = level.getServer().getWorldPath(LevelResource.ROOT).resolve(FILE);
        var memory = new Memory(level, journal, claims, founding, sites, file);
        MEMORY.put(level, memory);
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            memory.saved = true;
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 4 << 20)
                    throw new IllegalArgumentException("Unexpected crater file");
                var json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                var saved = json.fromJson(Files.readString(file), CraterPlan.Saved.class);
                for (var record : CraterPlan.accept(saved, level.getGameTime(), Long.MAX_VALUE, MAX, CELLS)) {
                    var crater = new Crater(new BlockPos(record.x(), record.y(), record.z()), CraterPlan.Kind.of(record.kind()), record.time());
                    for (var cell : record.cells()) {
                        var pos = crater.center.offset(cell.dx(), cell.dy(), cell.dz());
                        if (memory.index.containsKey(pos)) continue;
                        crater.cells.put(pos, cell.block());
                        memory.index.put(pos, crater);
                    }
                    if (!crater.cells.isEmpty()) memory.craters.add(crater);
                }
                for (var mark : CraterPlan.marks(saved, level.getGameTime(), MARKS))
                    memory.marks.put(new BlockPos(mark.x(), mark.y(), mark.z()), mark.human() ? HUMAN : mark.time());
                Olympus.LOG.info("event=craters_restored craters={} cells={}", memory.craters.size(), memory.index.size());
            } catch (java.io.IOException | RuntimeException failure) {
                Olympus.LOG.warn("event=craters_unreadable type={}", failure.getClass().getSimpleName());
                memory.craters.clear();
                memory.index.clear();
                memory.marks.clear();
                memory.dirty = true;
            }
        }
        if (!listening) {
            listening = true;
            PlayerBlockBreakEvents.AFTER.register(Craters::broken);
            ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
                if (entity instanceof FallingBlockEntity falling) fallen(world, falling.getStartPos(), falling.getBlockState());
            });
        }
    }

    static void close(ServerLevel level) {
        var memory = MEMORY.remove(level);
        if (memory == null) return;
        // A world that never had a crater keeps no file.
        if (memory.saved || memory.dirty) memory.writer.finish(snapshot(memory));
        else memory.writer.discard();
    }

    /** Explosion callback only. One explosion forms or extends one crater near home. */
    static void lost(ServerLevel level, BlockPos pos, BlockState before, Vec3 center) {
        var memory = MEMORY.get(level);
        if (memory == null || level != level.getServer().overworld()) return;
        var key = BuiltInRegistries.BLOCK.getKey(before.getBlock());
        if (!key.getNamespace().equals("minecraft") || !CraterMaterials.natural(key.getPath())) return;
        long now = level.getGameTime();
        if (memory.blastTime != now || !center.equals(memory.blastCenter)) {
            memory.blastTime = now;
            memory.blastCenter = center;
            memory.blast = null;
            var origin = BlockPos.containing(center);
            if (inZone(memory, origin)) {
                memory.blast = memory.craters.stream().filter(c -> c.kind == CraterPlan.Kind.BLAST && c.center.closerThan(origin, 6))
                        .findFirst().orElse(null);
                if (memory.blast == null) memory.blast = open(memory, origin, CraterPlan.Kind.BLAST);
                memory.blast.time = now;
                Olympus.LOG.info("event=crater_seen at={}", origin.toShortString());
            }
        }
        // Sandstone and stone are ground outside and walls inside. A wall is never patched up with earth.
        if (memory.blast != null && !indoors(memory, pos)) add(memory, memory.blast, pos, key.getPath());
    }

    /** On the floor plan of a building, from its lowest row upwards. */
    private static boolean indoors(Memory memory, BlockPos pos) {
        for (var a : memory.areas()) if (pos.getY() >= a.y() && pos.getY() < a.y() + 128 && pos.getX() >= a.x()
                && pos.getX() < a.x() + a.width() && pos.getZ() >= a.z() && pos.getZ() < a.z() + a.depth()) return true;
        return false;
    }

    private static Crater open(Memory memory, BlockPos center, CraterPlan.Kind kind) {
        if (memory.craters.size() >= MAX) {
            // Give up what can be found again, then what lies away from the buildings, then the oldest.
            var least = memory.craters.stream().filter(c -> c.worker == null).min(Comparator
                    .comparing((Crater c) -> c.kind != CraterPlan.Kind.FOUND).thenComparing(c -> memory.yard(c.center))
                    .thenComparingLong(c -> c.time)).orElse(memory.craters.getFirst());
            forget(memory, least, "evicted");
        }
        var crater = new Crater(center, kind, memory.level.getGameTime());
        memory.craters.add(crater);
        return crater;
    }

    private static boolean add(Memory memory, Crater crater, BlockPos pos, String before) {
        if (crater.cells.size() >= CELLS || memory.index.containsKey(pos) || far(crater, pos)) return false;
        var cell = pos.immutable();
        crater.cells.put(cell, before);
        memory.index.put(cell, crater);
        crater.grown++;
        crater.fresh = memory.dirty = true;
        return true;
    }

    private static boolean far(Crater crater, BlockPos pos) {
        return Math.abs(pos.getX() - crater.center.getX()) > CraterPlan.SPREAD
                || Math.abs(pos.getY() - crater.center.getY()) > CraterPlan.SPREAD
                || Math.abs(pos.getZ() - crater.center.getZ()) > CraterPlan.SPREAD;
    }

    /** A resident has taken this block for loose earth. Beside a building the hole is put right again once no crew works there. */
    static void borrowed(ServerLevel level, BlockPos pos, BlockState before) {
        var memory = MEMORY.get(level);
        if (memory == null || level != level.getServer().overworld() || !level.getServer().isSameThread()) return;
        var key = BuiltInRegistries.BLOCK.getKey(before.getBlock());
        if (!key.getNamespace().equals("minecraft") || !CraterMaterials.natural(key.getPath()) || !memory.yard(pos)) return;
        Crater dig = null;
        for (var side : Direction.values()) {
            var beside = memory.index.get(pos.relative(side));
            if (beside != null && !far(beside, pos)) dig = beside;
        }
        if (dig == null) dig = memory.craters.stream().filter(c -> c.kind == CraterPlan.Kind.DUG && c.center.closerThan(pos, DIG)
                && c.cells.size() < CELLS).findFirst().orElse(null);
        if (dig == null) dig = open(memory, pos, CraterPlan.Kind.DUG);
        if (add(memory, dig, pos, key.getPath())) Olympus.LOG.info("event=earth_borrowed at={} from={} cells={}", pos.toShortString(),
                dig.center.toShortString(), dig.cells.size());
    }

    /** One more open cell of a hole somebody has looked into. */
    static boolean extend(ServerLevel level, Crater crater, BlockPos pos, String before) {
        var memory = MEMORY.get(level);
        return memory != null && memory.craters.contains(crater) && CraterMaterials.natural(before) && !memory.marks.containsKey(pos)
                && add(memory, crater, pos, before);
    }

    /** Sand or gravel over a lost cell slides in and leaves its own place open. */
    private static void fallen(ServerLevel level, BlockPos from, BlockState state) {
        var memory = MEMORY.get(level);
        if (memory == null || memory.index.isEmpty() || !level.getServer().isSameThread()) return;
        var before = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (!CraterMaterials.gravity(before) || memory.index.containsKey(from)) return;
        for (int down = 1; down <= CraterPlan.SPREAD; down++) {
            var crater = memory.index.get(from.below(down));
            if (crater == null) continue;
            add(memory, crater, from, before);
            return;
        }
    }

    /** A solid placement retires the cell, including a player's deliberate change. Snow, grass, water and fire fill nothing. */
    static void repaired(ServerLevel level, BlockPos pos) {
        var memory = MEMORY.get(level);
        if (memory == null || !memory.index.containsKey(pos) && !memory.marks.containsKey(pos) || level.getBlockState(pos).canBeReplaced()) return;
        if (memory.marks.remove(pos) != null) memory.dirty = true;
        // What was seen of this column is out of date. The same hole was found again from it, and somebody came to look.
        memory.watch.forget(pos);
        drop(memory, pos);
    }

    private static void drop(Memory memory, BlockPos pos) {
        var crater = memory.index.remove(pos);
        if (crater == null) return;
        crater.cells.remove(pos);
        memory.dirty = true;
        if (crater.cells.isEmpty()) memory.craters.remove(crater);
    }

    private static void mark(Memory memory, BlockPos pos, long until) {
        if (memory.marks.getOrDefault(pos, 0L) != HUMAN) memory.marks.putLast(pos.immutable(), until);
        if (memory.marks.size() > MARKS) memory.marks.pollFirstEntry();
        memory.dirty = true;
    }

    /** A human has dug here, or a worker gave the cell up not long ago. */
    static boolean kept(ServerLevel level, BlockPos pos) {
        var memory = MEMORY.get(level);
        if (memory == null) return false;
        var at = memory.marks.get(pos);
        return at != null && (at == HUMAN || level.getGameTime() - at < AGAIN);
    }

    /** A human at work beside a crater comes first. After a few blocks the hole is theirs and stays open. A teammate
     * grading beside it has no reason to abandon the original blast cells. */
    private static void broken(Level world, Player player, BlockPos pos, BlockState state,
                               net.minecraft.world.level.block.entity.BlockEntity entity) {
        if (!(world instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        var memory = MEMORY.get(level);
        if (memory == null) return;
        if (player instanceof carpet.patches.EntityPlayerMPFake && Roster.known(player.getUUID())) return;
        var key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (!CraterMaterials.natural(key.getPath())) return;
        if (memory.yard(pos)) mark(memory, pos, HUMAN);
        long now = level.getGameTime();
        for (var near : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
            var crater = memory.index.get(near);
            if (crater == null || player.getUUID().equals(crater.worker)) continue;
            crater.dug = now - crater.dugAt > THEIR_TIME ? 1 : crater.dug + 1;
            crater.dugAt = now;
            crater.waits = true;
            if (crater.dug < THEIRS) return;
            Olympus.LOG.info("event=crater_left at={} reason=dug player={} cell={}", crater.center.toShortString(),
                    player.getScoreboardName(), pos.toShortString());
            for (var cell : crater.cells.keySet()) mark(memory, cell, HUMAN);
            forget(memory, crater, null);
            return;
        }
    }

    /** Every cell that has to stay as it is for now: dug by a human, given up, or already somebody's job. */
    static List<BlockPos> untouchable(ServerLevel level) {
        var memory = MEMORY.get(level);
        if (memory == null) return List.of();
        var all = new ArrayList<>(memory.index.keySet());
        for (var at : memory.marks.keySet()) if (kept(level, at)) all.add(at);
        return all;
    }

    /** A hole seen beside a building that no record explains. Refused when a human dug any of it, or it was given up lately. */
    static boolean found(ServerLevel level, List<BlockPos> cells, String top) {
        var memory = MEMORY.get(level);
        if (memory == null || cells.isEmpty() || cells.size() > CELLS) return false;
        int rim = Integer.MIN_VALUE;
        for (var at : cells) {
            if (memory.index.containsKey(at) || kept(level, at) || plot(memory, at)) return false;
            rim = Math.max(rim, at.getY());
        }
        var middle = cells.get(cells.size() / 2);
        var hole = open(memory, new BlockPos(middle.getX(), rim + 1, middle.getZ()), CraterPlan.Kind.FOUND);
        for (var at : cells) add(memory, hole, at, at.getY() == rim ? top : "dirt");
        Olympus.LOG.info("event=hole_found at={} cells={} top={}", hole.center.toShortString(), hole.cells.size(), top);
        return true;
    }

    /** Under the floor of a building, where a blast from outside may have reached. */
    static boolean under(ServerLevel level, BlockPos pos) {
        var memory = MEMORY.get(level);
        if (memory == null) return false;
        for (var a : memory.areas()) if (pos.getY() < a.y() && pos.getY() >= a.y() - CraterPlan.RISE && pos.getX() >= a.x()
                && pos.getX() < a.x() + a.width() && pos.getZ() >= a.z() && pos.getZ() < a.z() + a.depth()) return true;
        return false;
    }

    private static boolean theirs(Crater crater, long now) { return now - crater.dugAt < THEIR_PAUSE; }

    /** A human digs beside it right now. */
    static boolean interrupted(ServerLevel level, Crater crater) { return theirs(crater, level.getGameTime()); }

    private static void forget(Memory memory, Crater crater, String reason) {
        memory.craters.remove(crater);
        for (var pos : crater.cells.keySet()) memory.index.remove(pos, crater);
        memory.dirty = true;
        if (reason != null) Olympus.LOG.info("event=crater_dropped at={} reason={} cells={}",
                crater.center.toShortString(), reason, crater.cells.size());
    }

    static boolean remembered(ServerLevel level, Crater crater) {
        var memory = MEMORY.get(level);
        return memory != null && memory.craters.contains(crater);
    }

    static boolean recorded(ServerLevel level, BlockPos pos) {
        var memory = MEMORY.get(level);
        return memory != null && memory.index.containsKey(pos);
    }

    /** No place for a stair, a tunnel, a quarry or a way into a cave. Everybody who picks one asks here. It reads receipts and
     * the list of craters, never the terrain. */
    static boolean homeGround(Level world, BlockPos pos) {
        var memory = world instanceof ServerLevel level ? MEMORY.get(level) : null;
        return memory != null && CraterPlan.homeGround(new CraterPlan.Cell(pos.getX(), pos.getY(), pos.getZ()), memory.areas(),
                memory.craters.stream().noneMatch(c -> c.center.closerThan(pos, 24)) ? c -> false
                        : c -> memory.index.containsKey(new BlockPos(c.x(), c.y(), c.z())));
    }

    /** Where the crew lives or works: homes, an active yard or the founding meeting point. Coordinates only. */
    static boolean inZone(ServerLevel level, BlockPos pos) {
        var memory = MEMORY.get(level);
        return memory != null && inZone(memory, pos);
    }

    /** A hole blown into a cave far below all homes is nobody's eyesore. Miners left their shafts again and again to fill one. */
    private static boolean deep(Memory memory, int y) {
        int lowest = Integer.MAX_VALUE;
        for (var home : memory.areas()) lowest = Math.min(lowest, home.y());
        var meeting = memory.claims.meetingPoint();
        if (meeting != null) lowest = Math.min(lowest, meeting.getY());
        if (memory.founding != null) lowest = Math.min(lowest, memory.founding.y());
        return lowest != Integer.MAX_VALUE && y < lowest - CraterPlan.RISE;
    }

    private static boolean buried(Memory memory, BlockPos pos) {
        if (!deep(memory, pos.getY())) return false;
        for (var home : memory.areas())
            if (CraterPlan.near(pos.getX(), pos.getY(), pos.getZ(), home, CraterPlan.RADIUS, CraterPlan.RISE)) return false;
        return true;
    }

    private static boolean inZone(Memory memory, BlockPos pos) {
        if (memory.level != memory.level.getServer().overworld()) return false;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        for (var home : memory.areas()) if (CraterPlan.near(x, y, z, home, CraterPlan.RADIUS, CraterPlan.RISE)) return true;
        if (deep(memory, y)) return false;
        if (memory.journal.halls().near(x, z, CraterPlan.RADIUS) || memory.claims.nearSettlement(pos)) return true;
        var meeting = memory.claims.meetingPoint();
        if (meeting != null && CraterPlan.within(x, y, z, meeting.getX(), meeting.getY(), meeting.getZ(),
                CraterPlan.RADIUS, CraterPlan.RISE)) return true;
        var site = memory.founding;
        return site != null && CraterPlan.within(x, y, z, site.x(), site.y(), site.z(), CraterPlan.RADIUS, CraterPlan.RISE);
    }

    private static CraterPlan.Area area(SchematicArchive.Site s) {
        return new CraterPlan.Area(s.x(), s.y(), s.z(), s.width(), s.length());
    }

    private static CraterPlan.Area area(ProjectJournal.Entry e) {
        return new CraterPlan.Area(e.x(), e.y(), e.z(), e.width(), e.depth());
    }

    /** The nearest home footprint centre, used only to choose a direction out of town. */
    static BlockPos home(ServerLevel level, BlockPos from) {
        var memory = MEMORY.get(level);
        return memory == null ? null : memory.areas().stream().map(e -> new BlockPos(e.x() + e.width() / 2, e.y(), e.z() + e.depth() / 2))
                .min(Comparator.comparingDouble(p -> p.distSqr(from))).orElse(null);
    }

    /** Persistence and expiry cannot depend on a worker getting a personal planning turn. */
    static boolean pending(ServerLevel level) {
        var memory = MEMORY.get(level);
        if (memory == null) return false;
        long now = level.getGameTime();
        for (var crater : List.copyOf(memory.craters))
            if (now - crater.time >= LIFETIME && !memory.yard(crater.center)) forget(memory, crater, "expired");
        join(memory, now);
        memory.watch.step(level, memory.areas(), now);
        for (var crater : memory.craters) crater.waits = waits(memory, crater, now);
        flush(memory);
        return available(level);
    }

    /** Blasts in one another, and a hole found beside one, are one job with one rim. */
    private static void join(Memory memory, long now) {
        for (var crater : List.copyOf(memory.craters)) {
            if (!crater.fresh || crater.kind == CraterPlan.Kind.DUG || !memory.craters.contains(crater)) continue;
            crater.fresh = false;
            var beside = new LinkedHashSet<Crater>();
            for (var at : crater.cells.keySet()) for (var side : Direction.values()) {
                var other = memory.index.get(at.relative(side));
                if (other != null && other != crater && other.kind != CraterPlan.Kind.DUG) beside.add(other);
            }
            var into = crater;
            for (var other : beside) {
                // The upper one of two centers tells where the ground was before the second blast went off in the first hole.
                var keep = other.center.getY() > into.center.getY() || other.center.getY() == into.center.getY() && other.time < into.time ? other : into;
                var gone = keep == into ? other : into;
                if (gone.lease > now && gone.worker != null || keep.cells.size() + gone.cells.size() > CELLS
                        || gone.cells.keySet().stream().anyMatch(at -> far(keep, at))) continue;
                memory.craters.remove(gone);
                gone.cells.forEach((at, before) -> {
                    keep.cells.put(at, before);
                    memory.index.put(at, keep);
                });
                keep.grown++;
                keep.time = Math.max(keep.time, gone.time);
                memory.dirty = true;
                Olympus.LOG.info("event=craters_joined at={} other={} cells={}", keep.center.toShortString(), gone.center.toShortString(), keep.cells.size());
                into = keep;
            }
        }
    }

    private static boolean waits(Memory memory, Crater crater, long now) {
        if (theirs(crater, now) || buried(memory, crater.center)) return true;
        // Whoever fills a hole while the crew still digs earth there does it for nothing.
        if (crater.kind != CraterPlan.Kind.BLAST && memory.crewNear(crater.center, CraterPlan.YARD + 8)) return true;
        return crater.cells.keySet().stream().allMatch(at -> plot(memory, at));
    }

    /** Ground plan of a site where a crew is at work, down to three below its floor. The crew sees to that ground itself. */
    static boolean plot(ServerLevel level, BlockPos pos) {
        var memory = MEMORY.get(level);
        return memory != null && plot(memory, pos);
    }

    private static boolean plot(Memory memory, BlockPos pos) {
        for (var site : memory.sites.get()) if (site.running() && pos.getX() >= site.x() && pos.getX() < site.x() + site.width()
                && pos.getZ() >= site.z() && pos.getZ() < site.z() + site.length()
                && pos.getY() >= site.y() - 3 && pos.getY() < site.y() + site.height()) return true;
        return false;
    }

    // Fast check between paid clicks. Expiry and persistence stay on the planning interval.
    static boolean available(ServerLevel level) { return available(level, false); }

    /** A crater of a creeper is worth a break for somebody at work on a house. Any other hole is not. */
    static boolean urgent(ServerLevel level) { return available(level, true); }

    private static boolean available(ServerLevel level, boolean urgent) {
        var memory = MEMORY.get(level);
        if (memory == null) return false;
        long now = level.getGameTime();
        for (var c : memory.craters) if (!c.waits && c.retryAt <= now && c.lease <= now && !(urgent && c.chore())) return true;
        return false;
    }

    /** Lost ground inside this box that somebody is still going to fill. What has been given up does not count. */
    static int open(ServerLevel level, AABB area) {
        var memory = MEMORY.get(level);
        if (memory == null) return 0;
        int open = 0;
        for (var crater : memory.craters) if (reaches(crater, area))
            for (var at : crater.cells.keySet()) if (inside(area, at)) open++;
        return open;
    }

    private static boolean reaches(Crater crater, AABB area) {
        return area.inflate(CraterPlan.SPREAD + 1).contains(Vec3.atCenterOf(crater.center));
    }

    private static boolean inside(AABB area, BlockPos at) { return area.contains(Vec3.atCenterOf(at)); }

    static boolean hasSoil(net.minecraft.world.entity.player.Player p) {
        int soil = 0;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(net.minecraft.world.item.Items.DIRT)) soil += stack.getCount();
        }
        return CraterMaterials.spendable("dirt", soil, soil) > 0;
    }

    /** One crater for one idle, healthy and fed Civilization worker nearby. Never during a fight,
     * an emergency or a meal: those workers are busy or below the thresholds. */
    static Skill offer(Agent agent, EntityPlayerMPFake p, Tasks tasks) { return offer(agent, p, tasks, null, false); }

    /** For somebody at work on a house, see {@link #urgent}. */
    static Skill offerUrgent(Agent agent, EntityPlayerMPFake p, Tasks tasks) { return offer(agent, p, tasks, null, true); }

    /** The same for the crew that repairs a building: ground that touches this box, also under the floor it works on. */
    static Skill offer(Agent agent, EntityPlayerMPFake p, Tasks tasks, AABB area) { return offer(agent, p, tasks, area, false); }

    private static Skill offer(Agent agent, EntityPlayerMPFake p, Tasks tasks, AABB area, boolean urgent) {
        var level = p.level();
        var memory = MEMORY.get(level);
        if (memory == null || level != level.getServer().overworld()) return null;
        long now = level.getGameTime();
        if (memory.craters.isEmpty()) return null;
        if (!p.onGround() || !Farm.ready(p) || p.getHealth() < 12 || p.getFoodData().getFoodLevel() < 10
                || p.getInventory().getFreeSlot() < 0 && !hasSoil(p) || !Protection.permits(p, p.blockPosition())) return null;
        var here = p.blockPosition();
        Crater chosen = null;
        double least = Double.POSITIVE_INFINITY;
        boolean daylight = level.canSeeSky(here.above());
        Map<String, Integer> pack = null;
        for (var crater : memory.craters) {
            if (crater.worker != null && !crater.worker.equals(p.getUUID()) && crater.lease > now) continue;
            if (now < crater.retryAt || theirs(crater, now) || Math.abs(crater.center.getY() - here.getY()) > 16
                    || crater.center.atY(here.getY()).distSqr(here) > RANGE * RANGE) continue;
            if (area == null ? crater.waits : !reaches(crater, area) || crater.cells.keySet().stream().noneMatch(at -> inside(area, at))) continue;
            // What a blast tore open beside a building comes first, a crew's own shallow digs last.
            double cost = Math.sqrt(crater.center.distSqr(here)) + (memory.yard(crater.center) ? 0 : RANGE)
                    + (crater.kind == CraterPlan.Kind.DUG ? RANGE / 2.0 : 0);
            if (cost >= least) continue;
            if (area == null && crater.chore()) {
                if (urgent || HoleChore.below(here.getY(), daylight, crater.surface())) continue;
                if (crater.cells.size() <= HoleChore.SMALL) {
                    if (pack == null) pack = CraterFill.spendable(p, null);
                    if (!HoleChore.enough(crater.cells, pack)) continue;
                }
            }
            chosen = crater;
            least = cost;
        }
        if (chosen == null) return null;
        chosen.worker = p.getUUID();
        chosen.lease = now + 100;
        Olympus.LOG.info("event=crater_claimed agent={} at={} kind={} cells={}", agent.alias(),
                chosen.center.toShortString(), chosen.kind, chosen.cells.size());
        return new CraterFill(tasks, agent, chosen, area != null);
    }

    static void renew(ServerLevel level, Crater crater, UUID worker) {
        if (worker.equals(crater.worker)) crater.lease = level.getGameTime() + 100;
    }

    /** A blocked route or a material shortage can clear while a project is being built. */
    static void release(ServerLevel level, Crater crater, UUID worker, String why) {
        if (worker.equals(crater.worker)) crater.free(level.getGameTime(), why);
    }

    /** Nothing more to do here: only cells nobody may or can fill remain. Nobody comes back for them soon. */
    static void settle(ServerLevel level, Crater crater, String reason) {
        var memory = MEMORY.get(level);
        if (memory == null || !memory.craters.contains(crater)) return;
        for (var at : crater.cells.keySet()) mark(memory, at, level.getGameTime());
        forget(memory, crater, reason);
    }

    /** One cell that stays open: a way into a cave, out of reach, or not ours to fill. The rest of the crater goes on. */
    static void leave(ServerLevel level, Crater crater, BlockPos pos) {
        var memory = MEMORY.get(level);
        if (memory == null || memory.index.get(pos) != crater) return;
        mark(memory, pos, level.getGameTime());
        drop(memory, pos);
    }

    /** Never more than one queued frame. The writer thread does the disk work. */
    private static void flush(Memory memory) {
        if (!memory.dirty) return;
        memory.dirty = false;
        memory.saved = true;
        memory.writer.publish(snapshot(memory));
    }

    private static CraterPlan.Saved snapshot(Memory memory) {
        var craters = new ArrayList<CraterPlan.SavedCrater>();
        for (var crater : memory.craters) {
            var cells = new ArrayList<CraterPlan.SavedCell>();
            for (var cell : crater.cells.entrySet()) {
                var d = cell.getKey().subtract(crater.center);
                cells.add(new CraterPlan.SavedCell(d.getX(), d.getY(), d.getZ(), cell.getValue()));
            }
            craters.add(new CraterPlan.SavedCrater(crater.center.getX(), crater.center.getY(), crater.center.getZ(),
                    crater.time, cells, crater.kind.name()));
        }
        long now = memory.level.getGameTime();
        var marks = memory.marks.entrySet().stream().map(e -> new CraterPlan.SavedMark(e.getKey().getX(), e.getKey().getY(),
                e.getKey().getZ(), e.getValue() == HUMAN ? now : e.getValue(), e.getValue() == HUMAN)).toList();
        return new CraterPlan.Saved(1, craters, marks);
    }

    /** Test inspection of the remembered craters. */
    static List<Crater> view(ServerLevel level) {
        var memory = MEMORY.get(level);
        return memory == null ? List.of() : List.copyOf(memory.craters);
    }
}
