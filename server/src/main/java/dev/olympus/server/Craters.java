package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Creeper damage to natural ground where the crew lives. Only the explosion callback may add a
 * cell. Any placement there retires it. A human digging beside it takes over the whole crater.
 * A damage record never gives permission to inspect or build unseen cells. */
final class Craters {
    static final int MAX = 32;
    static final int CELLS = 256;
    /** Five in-game days of world time. */
    static final long LIFETIME = 120_000;
    private static final int RANGE = 48;
    private static final String FILE = "olympus-craters.json";

    static final class Crater {
        final BlockPos center;
        long time;
        final LinkedHashMap<BlockPos, String> cells = new LinkedHashMap<>();
        UUID worker;
        long lease;
        long retryAt;
        int failures;

        Crater(BlockPos center, long time) {
            this.center = center.immutable();
            this.time = time;
        }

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
        final List<Crater> craters = new ArrayList<>();
        final Map<BlockPos, Crater> index = new HashMap<>();
        final LiveSnapshotWriter<CraterPlan.Saved> writer;
        boolean dirty, saved;
        long blastTime = Long.MIN_VALUE;
        Vec3 blastCenter;
        Crater blast;

        Memory(ServerLevel level, ProjectJournal journal, Claims claims, FoundingSite founding, Path file) {
            this.level = level;
            this.journal = journal;
            this.claims = claims;
            this.founding = founding;
            writer = new LiveSnapshotWriter<>(file);
        }
    }

    private static final Map<ServerLevel, Memory> MEMORY = new WeakHashMap<>();
    private static boolean listening;

    private Craters() {}

    /** Server thread, once per start. A damaged save is reported and replaced, never trusted. */
    static void track(ServerLevel level, ProjectJournal journal, Claims claims, FoundingSite founding) {
        var file = level.getServer().getWorldPath(LevelResource.ROOT).resolve(FILE);
        var memory = new Memory(level, journal, claims, founding, file);
        MEMORY.put(level, memory);
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            memory.saved = true;
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 1 << 20)
                    throw new IllegalArgumentException("Unexpected crater file");
                var json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                var saved = json.fromJson(Files.readString(file), CraterPlan.Saved.class);
                for (var record : CraterPlan.accept(saved, level.getGameTime(), LIFETIME, MAX, CELLS)) {
                    var crater = new Crater(new BlockPos(record.x(), record.y(), record.z()), record.time());
                    for (var cell : record.cells()) {
                        var pos = crater.center.offset(cell.dx(), cell.dy(), cell.dz());
                        if (memory.index.containsKey(pos)) continue;
                        crater.cells.put(pos, cell.block());
                        memory.index.put(pos, crater);
                    }
                    if (!crater.cells.isEmpty()) memory.craters.add(crater);
                }
                Olympus.LOG.info("event=craters_restored craters={} cells={}", memory.craters.size(), memory.index.size());
            } catch (java.io.IOException | RuntimeException failure) {
                Olympus.LOG.warn("event=craters_unreadable type={}", failure.getClass().getSimpleName());
                memory.craters.clear();
                memory.index.clear();
                memory.dirty = true;
            }
        }
        if (!listening) {
            listening = true;
            PlayerBlockBreakEvents.AFTER.register(Craters::broken);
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
            if (!deep(memory, origin.getY()) && inZone(memory, origin)) {
                memory.blast = memory.craters.stream().filter(c -> c.center.closerThan(origin, 6))
                        .findFirst().orElse(null);
                if (memory.blast == null) {
                    if (memory.craters.size() >= MAX) forget(memory, memory.craters.getFirst(), "evicted");
                    memory.blast = new Crater(origin, now);
                    memory.craters.add(memory.blast);
                }
                memory.blast.time = now;
                Olympus.LOG.info("event=crater_seen at={}", origin.toShortString());
            }
        }
        var crater = memory.blast;
        if (crater == null || crater.cells.size() >= CELLS || memory.index.containsKey(pos)
                || Math.abs(pos.getX() - crater.center.getX()) > CraterPlan.SPREAD
                || Math.abs(pos.getY() - crater.center.getY()) > CraterPlan.SPREAD
                || Math.abs(pos.getZ() - crater.center.getZ()) > CraterPlan.SPREAD) return;
        var cell = pos.immutable();
        crater.cells.put(cell, key.getPath());
        memory.index.put(cell, crater);
        memory.dirty = true;
    }

    /** Any non-fluid placement retires the cell, including a player's deliberate change. */
    static void repaired(ServerLevel level, BlockPos pos) {
        var memory = MEMORY.get(level);
        if (memory == null) return;
        var crater = memory.index.remove(pos);
        if (crater == null) return;
        crater.cells.remove(pos);
        memory.dirty = true;
        if (crater.cells.isEmpty()) memory.craters.remove(crater);
    }

    /** A human excavating the rim takes ownership of the hole. A teammate
     * grading beside it has no reason to abandon the original blast cells. */
    private static void broken(Level world, Player player, BlockPos pos, BlockState state,
                               net.minecraft.world.level.block.entity.BlockEntity entity) {
        if (!(world instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        var memory = MEMORY.get(level);
        if (memory == null || memory.index.isEmpty()) return;
        if (player instanceof carpet.patches.EntityPlayerMPFake && Roster.known(player.getUUID())) return;
        var key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (!CraterMaterials.natural(key.getPath())) return;
        for (var near : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
            var crater = memory.index.get(near);
            if (crater == null || player.getUUID().equals(crater.worker)) continue;
            Olympus.LOG.info("event=crater_left at={} reason=dug player={} cell={}", crater.center.toShortString(),
                    player.getScoreboardName(), pos.toShortString());
            forget(memory, crater, null);
            return;
        }
    }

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

    /** Where the crew lives or works: homes, an active yard or the founding meeting point. Coordinates only. */
    static boolean inZone(ServerLevel level, BlockPos pos) {
        var memory = MEMORY.get(level);
        return memory != null && inZone(memory, pos);
    }

    /** A hole blown into a cave far below all homes is nobody's eyesore. Miners left their shafts again and again to fill one. */
    private static boolean deep(Memory memory, int y) {
        int lowest = Integer.MAX_VALUE;
        for (var home : memory.journal.settlement().completed()) lowest = Math.min(lowest, home.y());
        var latest = memory.journal.latest();
        if (latest != null) lowest = Math.min(lowest, latest.y());
        var meeting = memory.claims.meetingPoint();
        if (meeting != null) lowest = Math.min(lowest, meeting.getY());
        if (memory.founding != null) lowest = Math.min(lowest, memory.founding.y());
        return lowest != Integer.MAX_VALUE && y < lowest - CraterPlan.RISE;
    }

    private static boolean inZone(Memory memory, BlockPos pos) {
        if (memory.level != memory.level.getServer().overworld()) return false;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        for (var home : memory.journal.settlement().completed())
            if (CraterPlan.near(x, y, z, area(home), CraterPlan.RADIUS, CraterPlan.RISE)) return true;
        var latest = memory.journal.latest();
        if (latest != null && CraterPlan.near(x, y, z, area(latest), CraterPlan.RADIUS, CraterPlan.RISE)) return true;
        if (memory.journal.halls().near(x, z, CraterPlan.RADIUS) || memory.claims.nearSettlement(pos)) return true;
        var meeting = memory.claims.meetingPoint();
        if (meeting != null && CraterPlan.within(x, y, z, meeting.getX(), meeting.getY(), meeting.getZ(),
                CraterPlan.RADIUS, CraterPlan.RISE)) return true;
        var site = memory.founding;
        return site != null && CraterPlan.within(x, y, z, site.x(), site.y(), site.z(), CraterPlan.RADIUS, CraterPlan.RISE);
    }

    private static CraterPlan.Area area(ProjectJournal.Entry e) {
        return new CraterPlan.Area(e.x(), e.y(), e.z(), e.width(), e.depth());
    }

    /** The nearest home footprint centre, used only to choose a direction out of town. */
    static BlockPos home(ServerLevel level, BlockPos from) {
        var memory = MEMORY.get(level);
        if (memory == null) return null;
        var homes = new ArrayList<ProjectJournal.Entry>(memory.journal.settlement().completed());
        if (memory.journal.latest() != null) homes.add(memory.journal.latest());
        return homes.stream().map(e -> new BlockPos(e.x() + e.width() / 2, e.y(), e.z() + e.depth() / 2))
                .min(Comparator.comparingDouble(p -> p.distSqr(from))).orElse(null);
    }

    /** Persistence and expiry cannot depend on a worker getting a personal planning turn. */
    static boolean pending(ServerLevel level) {
        var memory = MEMORY.get(level);
        if (memory == null) return false;
        long now = level.getGameTime();
        for (var crater : List.copyOf(memory.craters))
            if (now - crater.time >= LIFETIME) forget(memory, crater, "expired");
        flush(memory);
        return available(level);
    }

    // Fast check between paid clicks. Expiry and persistence stay on the planning interval.
    static boolean available(ServerLevel level) {
        var memory = MEMORY.get(level);
        if (memory == null) return false;
        long now = level.getGameTime();
        for (var c : memory.craters)
            if (!deep(memory, c.center.getY()) && c.retryAt <= now && c.lease <= now && now - c.time < LIFETIME) return true;
        return false;
    }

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
    static Skill offer(Agent agent, EntityPlayerMPFake p, Tasks tasks) {
        var level = p.level();
        var memory = MEMORY.get(level);
        if (memory == null || level != level.getServer().overworld()) return null;
        long now = level.getGameTime();
        if (memory.craters.isEmpty()) return null;
        if (!p.onGround() || !Farm.ready(p) || p.getHealth() < 12 || p.getFoodData().getFoodLevel() < 10
                || p.getInventory().getFreeSlot() < 0 && !hasSoil(p) || !Protection.permits(p, p.blockPosition())) return null;
        var here = p.blockPosition();
        Crater chosen = null;
        for (var crater : memory.craters) {
            if (crater.worker != null && !crater.worker.equals(p.getUUID()) && crater.lease > now) continue;
            if (deep(memory, crater.center.getY()) || now - crater.time >= LIFETIME || now < crater.retryAt || Math.abs(crater.center.getY() - here.getY()) > 16
                    || crater.center.atY(here.getY()).distSqr(here) > RANGE * RANGE) continue;
            if (chosen == null || crater.center.distSqr(here) < chosen.center.distSqr(here)) chosen = crater;
        }
        if (chosen == null) return null;
        chosen.worker = p.getUUID();
        chosen.lease = now + 100;
        Olympus.LOG.info("event=crater_claimed agent={} at={} cells={}", agent.alias(),
                chosen.center.toShortString(), chosen.cells.size());
        return new CraterFill(tasks, agent, chosen);
    }

    static void renew(ServerLevel level, Crater crater, UUID worker) {
        if (worker.equals(crater.worker)) crater.lease = level.getGameTime() + 100;
    }

    /** A blocked route or a material shortage can clear while a project is being built. */
    static void release(ServerLevel level, Crater crater, UUID worker, boolean failed) {
        if (!worker.equals(crater.worker)) return;
        crater.worker = null;
        crater.lease = 0;
        long now = level.getGameTime();
        if (failed) {
            crater.retryAt = now + 600L * Math.min(++crater.failures, 4);
        } else crater.retryAt = now + 100;
    }

    /** Nothing more to do here: only cells nobody may or can fill remain. */
    static void settle(ServerLevel level, Crater crater, String reason) {
        var memory = MEMORY.get(level);
        if (memory != null && memory.craters.contains(crater)) forget(memory, crater, reason);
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
                    crater.time, cells));
        }
        return new CraterPlan.Saved(1, craters);
    }

    /** Test inspection of the remembered craters. */
    static List<Crater> view(ServerLevel level) {
        var memory = MEMORY.get(level);
        return memory == null ? List.of() : List.copyOf(memory.craters);
    }
}
