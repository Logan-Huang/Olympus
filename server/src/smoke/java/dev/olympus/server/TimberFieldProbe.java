package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Wood benchmark on unmodified generated terrain (phase 220). Empty crews in the
 * production civilization defaults cut wood around spawn for a fixed number of ticks.
 * The fixture only observes, except for two test-only measures that never reach the
 * shipped jar: it postpones the automatic first-house survey so the crew stays on
 * timber, and it banks surplus logs from a worker between timber jobs so the
 * priority-wood threshold never ends the shift. The optional ridge variant starts
 * the empty crew on the northern hillside instead of at spawn before counting ticks.
 *
 * <p>With {@code timberHouses} neither measure applies, so the crew founds homes and gathers for them as on the
 * live server. {@link TreeAudit} prints which trees are left half cut and which job made the last cut.
 */
public final class TimberFieldProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> ROSTER = java.util.stream.Stream.concat(
            java.util.stream.Stream.of("Atlas", "Athena", "Hermes", "Hestia", "Apollo", "Iris"), Roster.SLOTS.stream()).distinct().toList();
    private static final int RESERVE = 3;
    private static final int RADIUS_CHUNKS = 9;
    private static final int SETTLED = 600;

    private final int crewSize = Math.clamp(Integer.getInteger("olympus.test.timberCrew", 4), 3, ROSTER.size());
    private final int duration = Integer.getInteger("olympus.test.timberTicks", 7200);
    private final boolean ridge = "ridge".equals(System.getProperty("olympus.test.timberPriority"));
    private final String priority = ridge ? "wood" : System.getProperty("olympus.test.timberPriority", "wood");
    private boolean positioned;
    /** Production behaviour: first homes are surveyed, and nobody's surplus logs are taken away. */
    private final boolean houses = Boolean.getBoolean("olympus.test.timberHouses");
    private final boolean bank = priority.equals("wood") && !houses;
    private final boolean trace = Boolean.getBoolean("olympus.test.timberTrace");
    private final List<String> crew = ROSTER.subList(0, crewSize);

    private Tasks tasks;
    private Object manager;
    private TreeAudit audit;
    private java.lang.reflect.Field survey;
    private Initiative initiative;
    private Reflexes reflexes;
    private int ticks;
    private BlockPos centre;
    private final Set<Long> scanned = new HashSet<>();
    private final Map<BlockPos, Block> logs = new HashMap<>();
    private final Map<BlockPos, Integer> felled = new HashMap<>();
    private final PatchWatch patches = new PatchWatch();
    private final Map<String, Integer> idle = new HashMap<>();
    private final Map<String, Integer> present = new HashMap<>();
    private final Map<String, Integer> banked = new HashMap<>();
    private final Map<String, Integer> jumps = new HashMap<>();
    private final Map<String, Integer> stillJumps = new HashMap<>();
    private final Map<String, Vec3> takeoff = new HashMap<>();
    private final Map<String, Vec3> footing = new HashMap<>();
    private final Map<String, Boolean> grounded = new HashMap<>();
    private final List<Item> logItems = new ArrayList<>();
    private final List<Block> logBlocks = new ArrayList<>();

    public static int limit() { return Integer.getInteger("olympus.test.timberTicks", 7200) + 6000; }

    public List<String> crew() { return crew; }

    public boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var players = new ArrayList<ServerPlayer>();
        for (var name : crew) {
            var p = server.getPlayerList().getPlayerByName("AI." + name);
            if (p != null) players.add(p);
        }
        if (ticks == 0 && (players.size() < crewSize || players.stream().anyMatch(p -> !p.onGround()))) return false;
        if (ridge && !positioned) {
            for (int i = 0; i < players.size(); i++) {
                var p = players.get(i);
                var start = server.overworld().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,
                        new BlockPos(-8 + i * 3, 104, -25));
                p.snapTo(Vec3.atBottomCenterOf(start));
                p.connection.resetPosition();
            }
            positioned = true;
            return false;
        }
        if (++ticks == 1) start(server, players, command);
        if (!houses) try {
            survey.setInt(manager, Integer.MAX_VALUE / 2);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
        var level = server.overworld();
        audit.tick(level);
        if (ticks % 100 == 1) scanChunks(level);
        if (ticks % 20 == 0) observeLogs(level);
        for (var name : crew) {
            var p = server.getPlayerList().getPlayerByName("AI." + name);
            if (!(p instanceof EntityPlayerMPFake fake) || !p.isAlive()) continue;
            present.merge(name, 1, Integer::sum);
            var job = tasks.job(new Agent(name, name));
            if (job == null) idle.merge(name, 1, Integer::sum);
            jumps(name, p, job);
            var reflex = reflexes.state(new Agent(name, name));
            patches.tick(name, p, !reflex.isEmpty() ? reflex : job == null ? "idle" : tasks.state(new Agent(name, name)), ticks);
            if (bank && !timberJob(job)) bank(name, fake);
            if (trace && ticks % 20 == 0) LOG.info("TIMBER_TRACE t={} {} at={} ground={} hand={} job={}", ticks, name,
                    String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f", p.getX(), p.getY(), p.getZ()), p.onGround(),
                    BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath(), job == null ? "-" : job.detail());
        }
        if (ticks % 1200 == 0) LOG.info("TIMBER_PROGRESS ticks={} felled={} scanned={} logs={}", ticks, felled.size(), scanned.size(), logs.size());
        if (ticks < duration) return false;
        observeLogs(level);
        report(server);
        audit.report(server, "end");
        patches.report(crewSize, ticks);
        return true;
    }

    private void start(MinecraftServer server, List<ServerPlayer> players, Consumer<String> command) {
        for (var p : players) ServerScenarioCheck.check(p.getInventory().isEmpty(), "Crew must start empty");
        try {
            var field = Olympus.class.getDeclaredField("manager");
            field.setAccessible(true);
            manager = field.get(null);
            var taskField = AgentManager.class.getDeclaredField("tasks");
            taskField.setAccessible(true);
            tasks = (Tasks) taskField.get(manager);
            survey = AgentManager.class.getDeclaredField("nextSurvey");
            survey.setAccessible(true);
            var initiativeField = AgentManager.class.getDeclaredField("initiative");
            initiativeField.setAccessible(true);
            initiative = (Initiative) initiativeField.get(manager);
            var reflexField = AgentManager.class.getDeclaredField("reflexes");
            reflexField.setAccessible(true);
            reflexes = (Reflexes) reflexField.get(manager);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Benchmark cannot observe the task table", e);
        }
        server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.timberRate", 60));
        for (var name : crew) command.accept("priority " + name + " " + priority);
        double x = 0, z = 0;
        for (var p : players) { x += p.getX(); z += p.getZ(); }
        centre = BlockPos.containing(x / players.size(), players.getFirst().getY(), z / players.size());
        audit = new TreeAudit(tasks, initiative, centre, 14);
        for (var item : BuiltInRegistries.ITEM) if (item.getDefaultInstance().is(ItemTags.LOGS)) logItems.add(item);
        for (var block : BuiltInRegistries.BLOCK) if (block.defaultBlockState().is(BlockTags.OVERWORLD_NATURAL_LOGS)) logBlocks.add(block);
        LOG.info("TIMBER_START seed={} crew={} priority={} ticks={} centre={} rate={}", server.overworld().getSeed(),
                crew, priority, duration, centre.toShortString(), server.tickRateManager().tickrate());
    }

    private static boolean timberJob(Skill job) {
        if (job == null) return false;
        if (job instanceof Gather) return true;
        var name = job.skillName();
        var detail = job.detail();
        return "forage".equals(name) || detail.startsWith("recovering") || detail.startsWith("collecting")
                || detail.startsWith("scouting for wood") || detail.startsWith("checking a shared timber");
    }

    /** Test-only: remove logs above a small reserve so the wood priority keeps the worker cutting. */
    private void bank(String name, EntityPlayerMPFake p) {
        var inv = p.getInventory();
        int held = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(ItemTags.LOGS)) held += inv.getItem(i).getCount();
        int surplus = held - RESERVE;
        if (surplus <= 0) return;
        for (int i = 0; i < inv.getContainerSize() && surplus > 0; i++) {
            var stack = inv.getItem(i);
            if (!stack.is(ItemTags.LOGS)) continue;
            int take = Math.min(surplus, stack.getCount());
            stack.shrink(take);
            surplus -= take;
            banked.merge(name, take, Integer::sum);
        }
        inv.setChanged();
    }

    /** A jump that lands back where it took off, no higher than one tread, made no progress. */
    private void jumps(String name, ServerPlayer p, Skill job) {
        boolean ground = p.onGround();
        boolean was = grounded.getOrDefault(name, true);
        if (ground) footing.put(name, p.position());
        if (was && !ground && p.getDeltaMovement().y > 0.2 && !p.isInLiquid()) {
            takeoff.put(name, footing.getOrDefault(name, p.position()));
            jumps.merge(name, 1, Integer::sum);
        }
        if (!was && ground) {
            var from = takeoff.remove(name);
            if (from != null && Math.hypot(from.x - p.getX(), from.z - p.getZ()) < 0.6 && p.getY() - from.y < 0.5) {
                stillJumps.merge(name, 1, Integer::sum);
                if (trace) LOG.info("TIMBER_STILL t={} {} at={} job={}", ticks, name, p.blockPosition().toShortString(),
                        job == null ? "-" : job.detail());
            }
        }
        grounded.put(name, ground);
    }

    private void scanChunks(ServerLevel level) {
        int cx = centre.getX() >> 4, cz = centre.getZ() >> 4;
        var pos = new BlockPos.MutableBlockPos();
        for (int dx = -RADIUS_CHUNKS; dx <= RADIUS_CHUNKS; dx++) for (int dz = -RADIUS_CHUNKS; dz <= RADIUS_CHUNKS; dz++) {
            long key = net.minecraft.world.level.ChunkPos.pack(cx + dx, cz + dz);
            if (scanned.contains(key)) continue;
            var chunk = level.getChunkSource().getChunkNow(cx + dx, cz + dz);
            if (chunk == null || !chunk.hasPrimedHeightmap(Heightmap.Types.WORLD_SURFACE)) continue;
            scanned.add(key);
            for (int i = 0; i < 256; i++) {
                int x = ((cx + dx) << 4) + (i & 15), z = ((cz + dz) << 4) + (i >> 4);
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, i & 15, i >> 4);
                for (int y = top; y >= Math.max(chunk.getMinY(), top - 40); y--) {
                    var state = chunk.getBlockState(pos.set(x, y, z));
                    if (state.is(BlockTags.OVERWORLD_NATURAL_LOGS)) logs.put(pos.immutable(), state.getBlock());
                }
            }
        }
    }

    private void observeLogs(ServerLevel level) {
        for (var entry : logs.entrySet()) {
            var pos = entry.getKey();
            if (felled.containsKey(pos) || level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) continue;
            if (!level.getBlockState(pos).is(entry.getValue())) felled.put(pos, ticks);
        }
    }

    private void report(MinecraftServer server) throws IOException {
        var level = server.overworld();
        // Trees: 26-connected components of the same natural log in the first scan.
        var seen = new HashSet<BlockPos>();
        int touched = 0, complete = 0, settledPartial = 0, active = 0, left = 0, floating = 0, extra = 0;
        var leftovers = new ArrayList<String>();
        for (var origin : logs.keySet()) {
            if (seen.contains(origin)) continue;
            var block = logs.get(origin);
            var component = new ArrayList<BlockPos>();
            var queue = new ArrayDeque<BlockPos>();
            queue.add(origin);
            seen.add(origin);
            while (!queue.isEmpty()) {
                var pos = queue.poll();
                component.add(pos);
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    var next = pos.offset(dx, dy, dz);
                    if (logs.get(next) == block && seen.add(next)) queue.add(next);
                }
            }
            int cut = 0, last = 0;
            for (var pos : component) if (felled.containsKey(pos)) { cut++; last = Math.max(last, felled.get(pos)); }
            if (cut == 0) continue;
            touched++;
            if (cut == component.size()) {
                complete++;
            } else if (ticks - last < SETTLED) {
                active++;
            } else {
                settledPartial++;
                int remaining = component.size() - cut;
                left += remaining;
                int hanging = 0;
                for (var pos : component) {
                    if (felled.containsKey(pos)) continue;
                    var below = level.getBlockState(pos.below());
                    if (below.isAir() || below.is(BlockTags.LEAVES) || felled.containsKey(pos.below())) hanging++;
                }
                floating += hanging;
                if (leftovers.size() < 12) leftovers.add(component.getFirst().toShortString() + " cut=" + cut + " left=" + remaining
                        + " hanging=" + hanging + " shape=" + shape(level, component));
            }
            // Pillar steps or crown blocks that a worker placed and did not recover.
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (var pos : component) {
                minX = Math.min(minX, pos.getX()); minY = Math.min(minY, pos.getY()); minZ = Math.min(minZ, pos.getZ());
                maxX = Math.max(maxX, pos.getX()); maxY = Math.max(maxY, pos.getY()); maxZ = Math.max(maxZ, pos.getZ());
            }
            for (var pos : BlockPos.betweenClosed(minX - 1, minY - 1, minZ - 1, maxX + 1, maxY + 1, maxZ + 1)) {
                var state = level.getBlockState(pos);
                if (state.is(BlockTags.LOGS) && !logs.containsKey(pos)) extra++;
            }
        }
        // Loose logs and saplings left on the ground or caught in the canopy.
        int looseLogs = 0, canopyLogs = 0, looseSaplings = 0;
        var box = new AABB(centre).inflate(RADIUS_CHUNKS * 16, 96, RADIUS_CHUNKS * 16);
        for (var item : level.getEntitiesOfClass(ItemEntity.class, box, ItemEntity::isAlive)) {
            var stack = item.getItem();
            if (stack.is(ItemTags.SAPLINGS)) looseSaplings += stack.getCount();
            if (!stack.is(ItemTags.LOGS)) continue;
            looseLogs += stack.getCount();
            if (level.getBlockState(item.getBlockPosBelowThatAffectsMyMovement()).is(BlockTags.LEAVES)
                    || level.getBlockState(item.blockPosition()).is(BlockTags.LEAVES)) canopyLogs += stack.getCount();
        }
        // Per-agent statistics. Stats survive respawn.
        int picked = 0, mined = 0, placed = 0, deaths = 0, idleTicks = 0, agentTicks = 0, jumpsAll = 0, stillAll = 0, bankedAll = 0;
        for (var name : crew) {
            var p = server.getPlayerList().getPlayerByName("AI." + name);
            int pk = 0, mn = 0, pl = 0, dt = 0;
            if (p != null) {
                var stats = p.getStats();
                for (var item : logItems) {
                    pk += stats.getValue(Stats.ITEM_PICKED_UP, item);
                    pl += stats.getValue(Stats.ITEM_USED, item);
                }
                for (var block : logBlocks) mn += stats.getValue(Stats.BLOCK_MINED, block);
                dt = stats.getValue(Stats.CUSTOM, Stats.DEATHS);
            }
            int held = 0;
            if (p != null) for (var stack : p.getInventory().getNonEquipmentItems()) if (stack.is(ItemTags.LOGS)) held += stack.getCount();
            picked += pk; mined += mn; placed += pl; deaths += dt;
            idleTicks += idle.getOrDefault(name, 0);
            agentTicks += present.getOrDefault(name, 0);
            jumpsAll += jumps.getOrDefault(name, 0);
            stillAll += stillJumps.getOrDefault(name, 0);
            bankedAll += banked.getOrDefault(name, 0);
            LOG.info("TIMBER_AGENT name={} picked={} mined={} placed={} banked={} held={} deaths={} idle={}/{} jumps={} stillJumps={}",
                    name, pk, mn, pl, banked.getOrDefault(name, 0), held, dt, idle.getOrDefault(name, 0),
                    present.getOrDefault(name, 0), jumps.getOrDefault(name, 0), stillJumps.getOrDefault(name, 0));
        }
        double minutes = ticks / 1200.0;
        var outcomes = outcomes();
        LOG.info(String.format(java.util.Locale.ROOT,
                "TIMBER_FIELD crew=%d priority=%s ticks=%d minutes=%.1f picked=%d picked_per_agent_min=%.2f mined=%d placed=%d felled_scan=%d "
                        + "trees_touched=%d trees_complete=%d trees_active=%d trees_abandoned=%d logs_left=%d floating=%d placed_left=%d "
                        + "loose_logs=%d canopy_logs=%d loose_saplings=%d idle_share=%.3f jumps=%d still_jumps=%d deaths=%d banked=%d %s",
                crewSize, priority, ticks, minutes, picked, picked / (double) crewSize / minutes, mined, placed, felled.size(),
                touched, complete, active, settledPartial, left, floating, extra, looseLogs, canopyLogs, looseSaplings,
                agentTicks == 0 ? 0 : idleTicks / (double) agentTicks, jumpsAll, stillAll, deaths, bankedAll, outcomes));
        for (var line : leftovers) LOG.info("TIMBER_LEFT {}", line);
    }

    /** Offsets from the lowest log: cut cells as c, remaining cells as r with the block below. */
    private String shape(ServerLevel level, List<BlockPos> component) {
        var low = component.stream().min(java.util.Comparator.comparingInt(BlockPos::getY)).orElseThrow();
        var out = new StringBuilder();
        component.stream().sorted(java.util.Comparator.comparingInt(BlockPos::getY)).forEach(pos -> {
            out.append(felled.containsKey(pos) ? 'c' : 'r').append(pos.getX() - low.getX()).append(',')
                    .append(pos.getY() - low.getY()).append(',').append(pos.getZ() - low.getZ());
            if (!felled.containsKey(pos)) {
                var below = level.getBlockState(pos.below());
                out.append('/').append(below.isAir() ? "air" : below.is(BlockTags.LEAVES) ? "leaf" : BuiltInRegistries.BLOCK.getKey(below.getBlock()).getPath());
            }
            out.append(' ');
        });
        var base = level.getBlockState(low.below());
        return out.append("ground=").append(BuiltInRegistries.BLOCK.getKey(base.getBlock()).getPath()).toString().trim();
    }

    /** Task outcomes for this crew from the server log, normalised without numbers. */
    private String outcomes() throws IOException {
        var file = Path.of("logs", "latest.log");
        if (!Files.exists(file)) return "outcomes=unavailable";
        int started = 0, succeeded = 0, failed = 0, cancelled = 0;
        var reasons = new TreeMap<String, Integer>();
        for (var line : Files.readAllLines(file)) {
            int at = line.indexOf("event=task_");
            if (at < 0) continue;
            String agent = field(line, "agent=");
            if (agent == null || !crew.contains(agent)) continue;
            if (line.contains("event=task_start")) { started++; continue; }
            if (!line.contains("event=task_end")) continue;
            String status = field(line, "status=");
            if ("succeeded".equals(status)) { succeeded++; continue; }
            if ("failed".equals(status)) failed++;
            else if ("cancelled".equals(status)) cancelled++;
            int detail = line.indexOf("detail=");
            String text = detail < 0 ? "" : line.substring(detail + 7).replaceAll("-?\\d+", "n");
            reasons.merge(status + " | " + text, 1, Integer::sum);
        }
        var top = new LinkedHashMap<String, Integer>();
        reasons.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(14)
                .forEach(e -> top.put(e.getKey(), e.getValue()));
        for (var e : top.entrySet()) LOG.info("TIMBER_OUTCOME {} x{}", e.getKey(), e.getValue());
        return "tasks=" + started + " succeeded=" + succeeded + " failed=" + failed + " cancelled=" + cancelled;
    }

    private static String field(String line, String key) {
        int at = line.indexOf(key);
        if (at < 0) return null;
        int end = line.indexOf(' ', at);
        return line.substring(at + key.length(), end < 0 ? line.length() : end);
    }

    private static final class ServerScenarioCheck {
        static void check(boolean valid, String message) {
            if (!valid) throw new AssertionError(message);
        }
    }
}
