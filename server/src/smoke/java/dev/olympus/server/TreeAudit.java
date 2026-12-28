package dev.olympus.server;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Which natural trees a crew cut into, which of them still stand half cut, and which job made the last cut.
 * Test code only. It reads the whole loaded world, watches the ordinary block break event and never changes anything.
 * Trees are told apart by their own roots, so an untouched neighbour with touching branches is not counted as half cut.
 */
final class TreeAudit {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    /** A tree whose last cut is younger than this may still be somebody's work in hand. */
    static final int SETTLED = 600;
    private static TreeAudit listening;

    private static final class Tree {
        final List<BlockPos> roots = new ArrayList<>();
        final List<BlockPos> logs = new ArrayList<>();
        Block wood;
    }

    /** The skill objects are kept, so that the reason a cutter gives for its end can be read at the end of the run. */
    private record Cut(int tick, String worker, BlockPos from, String path, String goal, Skill cutter, Skill job) {}

    private final Tasks tasks;
    private final Initiative initiative;
    private final int radius;
    private final BlockPos centre;
    private final Set<Long> scanned = new HashSet<>();
    private final Map<BlockPos, Block> logs = new HashMap<>();
    private final Set<BlockPos> rooted = new HashSet<>();
    private final Map<BlockPos, Cut> cuts = new HashMap<>();
    private final Map<BlockPos, Integer> gone = new HashMap<>();
    private final Map<String, Integer> outside = new TreeMap<>();
    private final Map<BlockPos, Block> watched = new HashMap<>();
    /** Logs that may as well hang on a neighbour. Filled by {@link #trees}. */
    private final Set<BlockPos> either = new HashSet<>();
    private int ticks;

    TreeAudit(Tasks tasks, Initiative initiative, BlockPos centre, int radius) {
        this.tasks = tasks;
        this.initiative = initiative;
        this.centre = centre.immutable();
        this.radius = radius;
        if (listening == null) PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, entity) -> {
            if (listening != null && level instanceof ServerLevel world && player instanceof ServerPlayer worker
                    && world == world.getServer().overworld() && state.is(BlockTags.OVERWORLD_NATURAL_LOGS))
                listening.broken(worker, pos.immutable());
        });
        listening = this;
    }

    private SchematicBuild house;

    /** A trunk that stands where the drawing wants the same log is a post of the house, and nobody left it over. */
    void house(SchematicBuild built) { if (built != null) house = built; }

    void tick(ServerLevel level) {
        if (++ticks % 100 == 1) scan(level);
        if (ticks % 40 != 0) return;
        for (var entry : watched.entrySet())
            if (!gone.containsKey(entry.getKey()) && level.getChunkSource().getChunkNow(entry.getKey().getX() >> 4, entry.getKey().getZ() >> 4) != null
                    && !level.getBlockState(entry.getKey()).is(entry.getValue())) gone.put(entry.getKey(), ticks);
    }

    private void scan(ServerLevel level) {
        int cx = centre.getX() >> 4, cz = centre.getZ() >> 4;
        var pos = new BlockPos.MutableBlockPos();
        for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
            long key = ChunkPos.pack(cx + dx, cz + dz);
            if (scanned.contains(key)) continue;
            var chunk = level.getChunkSource().getChunkNow(cx + dx, cz + dz);
            if (chunk == null || !chunk.hasPrimedHeightmap(Heightmap.Types.WORLD_SURFACE)) continue;
            scanned.add(key);
            for (int i = 0; i < 256; i++) {
                int x = ((cx + dx) << 4) + (i & 15), z = ((cz + dz) << 4) + (i >> 4);
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, i & 15, i >> 4);
                for (int y = top; y >= Math.max(chunk.getMinY(), top - 40); y--) {
                    var state = chunk.getBlockState(pos.set(x, y, z));
                    if (!state.is(BlockTags.OVERWORLD_NATURAL_LOGS)) continue;
                    var log = pos.immutable();
                    // A cut before the first scan of this chunk already has its own record.
                    logs.put(log, state.getBlock());
                    watched.put(log, state.getBlock());
                    var below = chunk.getBlockState(pos.set(x, y - 1, z));
                    if (upright(state) && ground(below)) rooted.add(log);
                }
            }
        }
    }

    private static boolean upright(BlockState state) {
        return state.getOptionalValue(BlockStateProperties.AXIS).orElse(Direction.Axis.Y) == Direction.Axis.Y;
    }

    private static boolean ground(BlockState below) {
        return !below.isAir() && !below.is(BlockTags.LEAVES) && !below.is(BlockTags.LOGS) && below.getFluidState().isEmpty()
                && !below.canBeReplaced();
    }

    private void broken(ServerPlayer worker, BlockPos pos) {
        String name = worker.getScoreboardName().replaceFirst("^AI\\.", "");
        var agent = new Agent(name, name);
        var job = tasks.job(agent);
        var path = new ArrayList<Skill>();
        boolean exact = trace(job, pos, path, new IdentityHashMap<>(), 0);
        if (!exact) path.clear();
        String text = job == null ? "no job" : exact ? String.join(">", path.stream().map(TreeAudit::label).toList())
                : label(job) + ">?";
        var goal = initiative.goal(agent, "");
        var cut = new Cut(ticks, name, worker.blockPosition().immutable(), text, goal == null ? "-" : goal.objective(),
                path.isEmpty() ? job : path.getLast(), job);
        if (logs.containsKey(pos)) cuts.putIfAbsent(pos, cut);
        else outside.merge(text, 1, Integer::sum);
    }

    private static String label(Skill skill) {
        String name = skill.getClass().getName().replaceFirst("^.*\\.", "").replaceAll("\\$\\d+", "");
        return skill.getClass().isAnonymousClass() ? name + ":" + skill.skillName() : name;
    }

    /** From a worker's job down to the child that was cutting this very block. */
    private static boolean trace(Object at, BlockPos pos, List<Skill> path, IdentityHashMap<Object, Boolean> seen, int depth) {
        if (!(at instanceof Skill skill) || depth > 9 || seen.put(at, true) != null) return false;
        path.add(skill);
        var children = new ArrayList<Object>();
        for (Class<?> type = at.getClass(); type != null && type != Object.class; type = type.getSuperclass())
            for (var field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                Object value;
                try {
                    field.setAccessible(true);
                    value = field.get(at);
                } catch (ReflectiveOperationException | RuntimeException unavailable) {
                    continue;
                }
                if (value instanceof BlockPos here && here.equals(pos) && (at instanceof Gather || at instanceof SchematicBreak
                        || at instanceof BlockCut || at instanceof Excavate || at instanceof TemporarySupport)) return true;
                if (value instanceof Skill) children.add(value);
            }
        for (var child : children) if (trace(child, pos, path, seen, depth + 1)) return true;
        path.removeLast();
        return false;
    }

    /**
     * Every tree of the first scan. A trunk of two by two is one tree. The limb of a large oak belongs to the trunk it runs straight to,
     * and every other branch to its nearest root.
     */
    private List<Tree> trees() {
        either.clear();
        var owner = new HashMap<BlockPos, Tree>();
        var queue = new ArrayDeque<BlockPos>();
        var all = new ArrayList<Tree>();
        for (var root : rooted) {
            if (owner.containsKey(root)) continue;
            var tree = new Tree();
            tree.wood = logs.get(root);
            all.add(tree);
            var group = new ArrayDeque<BlockPos>();
            group.add(root);
            owner.put(root, tree);
            while (!group.isEmpty()) {
                var pos = group.remove();
                tree.roots.add(pos);
                queue.add(pos);
                for (var next : BlockPos.betweenClosed(pos.offset(-1, -2, -1), pos.offset(1, 2, 1)))
                    if (rooted.contains(next) && logs.get(next) == tree.wood && !owner.containsKey(next)) {
                        var cell = next.immutable();
                        owner.put(cell, tree);
                        group.add(cell);
                    }
            }
        }
        hang(all, owner, queue);
        spread(owner, queue);
        // A trunk over water or over a hollow has no ground below it, and a fallen log has no upright foot.
        for (var log : logs.keySet()) {
            if (owner.containsKey(log)) continue;
            var tree = new Tree();
            tree.wood = logs.get(log);
            all.add(tree);
            owner.put(log, tree);
            queue.add(log);
            spread(owner, queue);
        }
        for (var entry : owner.entrySet()) entry.getValue().logs.add(entry.getKey());
        return all;
    }

    /** Trunks first, then the limbs that only one of them can hold. A log on straight limbs of two stays open and is noted. */
    private void hang(List<Tree> all, Map<BlockPos, Tree> owner, ArrayDeque<BlockPos> queue) {
        var oaks = new HashSet<BlockPos>();
        for (var entry : logs.entrySet()) if (entry.getValue() == Blocks.OAK_LOG) oaks.add(entry.getKey());
        var trunks = new HashMap<Tree, List<BlockPos>>();
        for (var tree : all) if (tree.wood == Blocks.OAK_LOG && tree.roots.size() == 1) {
            var trunk = LimbHolder.trunk(tree.roots.getFirst(), oaks);
            trunks.put(tree, trunk);
            for (var log : trunk) if (owner.putIfAbsent(log, tree) == null) queue.add(log);
        }
        var holders = new HashMap<BlockPos, Tree>();
        for (var entry : trunks.entrySet()) for (var log : LimbHolder.limbs(entry.getValue(), oaks))
            if (!owner.containsKey(log) && holders.putIfAbsent(log, entry.getKey()) != null) either.add(log);
        for (var entry : holders.entrySet()) if (!either.contains(entry.getKey())) {
            owner.put(entry.getKey(), entry.getValue());
            queue.add(entry.getKey());
        }
    }

    private void spread(Map<BlockPos, Tree> owner, ArrayDeque<BlockPos> queue) {
        while (!queue.isEmpty()) {
            var pos = queue.remove();
            var tree = owner.get(pos);
            for (var next : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1)))
                if (logs.get(next) == tree.wood && !owner.containsKey(next)) {
                    var cell = next.immutable();
                    owner.put(cell, tree);
                    queue.add(cell);
                }
        }
    }

    /** Cells of unfinished trees that some worker still means to go back to, read out of the shipped memory. */
    private Set<BlockPos> remembered() {
        var cells = new HashSet<BlockPos>();
        collect(tasks.claims().treetops, cells, new IdentityHashMap<>(), 0);
        return cells;
    }

    private static void collect(Object at, Set<BlockPos> cells, IdentityHashMap<Object, Boolean> seen, int depth) {
        if (at == null || depth > 6 || seen.put(at, true) != null) return;
        if (at instanceof Treetops.Tree tree) {
            cells.add(tree.root);
            cells.addAll(tree.cut);
            cells.addAll(tree.seen.keySet());
        } else if (at instanceof Map<?, ?> map) for (var value : map.values()) collect(value, cells, seen, depth + 1);
        else if (at instanceof Collection<?> list) for (var value : list) collect(value, cells, seen, depth + 1);
        else if (at.getClass().getName().startsWith("dev.olympus.server.Treetops")) for (var field : at.getClass().getDeclaredFields()) try {
            if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
            field.setAccessible(true);
            collect(field.get(at), cells, seen, depth + 1);
        } catch (ReflectiveOperationException unavailable) {
            throw new AssertionError(unavailable);
        }
    }

    private static final class Count {
        int touched, complete, active, half, floating, stump, logsLeft, hanging, either;
        void add(Count other) {
            touched += other.touched; complete += other.complete; active += other.active; half += other.half;
            floating += other.floating; stump += other.stump; logsLeft += other.logsLeft; hanging += other.hanging;
            either += other.either;
        }
        @Override public String toString() {
            return String.format(Locale.ROOT, "touched=%d complete=%d active=%d half=%d floating_crowns=%d stumps=%d logs_left=%d logs_hanging=%d half_share=%.3f either=%d",
                    touched, complete, active, half, floating, stump, logsLeft, hanging,
                    touched == active ? 0 : half / (double) (touched - active), either);
        }
    }

    void report(MinecraftServer server, String when) {
        var level = server.overworld();
        for (var entry : watched.entrySet())
            if (!gone.containsKey(entry.getKey()) && !level.getBlockState(entry.getKey()).is(entry.getValue())) gone.put(entry.getKey(), ticks);
        var species = new TreeMap<String, Count>();
        var jobs = new TreeMap<String, Count>();
        var total = new Count();
        var remembered = remembered();
        int forgotten = 0, unowned = 0;
        var lines = new ArrayList<String>();
        var claims = tasks.claims();
        var anyone = server.getPlayerList().getPlayers().stream().findFirst().orElse(null);
        for (var tree : trees()) {
            BlockPos last = null;
            int count = 0, first = Integer.MAX_VALUE;
            for (var log : tree.logs) {
                if (!gone.containsKey(log) && !cuts.containsKey(log)) continue;
                count++;
                if (last == null || at(log) > at(last)) last = log;
                first = Math.min(first, at(log));
            }
            if (count == 0) continue;
            var left = tree.logs.stream().filter(log -> !gone.containsKey(log) && !cuts.containsKey(log) && (house == null || !house.finished(log))).toList();
            var one = new Count();
            one.touched = 1;
            var cut = cuts.get(last);
            // A creeper or a fire can take a log too. Name the last worker if there was one.
            if (cut == null) cut = tree.logs.stream().map(cuts::get).filter(java.util.Objects::nonNull)
                    .max(Comparator.comparingInt(Cut::tick)).orElse(null);
            String job = cut == null ? "no worker" : cut.path();
            if (cut == null) unowned++;
            if (left.isEmpty()) one.complete = 1;
            else if (ticks - at(last) < SETTLED) one.active = 1;
            else {
                one.half = 1;
                one.logsLeft = left.size();
                var held = supported(level, left);
                one.hanging = left.size() - held.size();
                one.either = (int) left.stream().filter(either::contains).count();
                if (one.hanging > 0) one.floating = 1;
                if (!held.isEmpty()) one.stump = 1;
                boolean known = tree.logs.stream().anyMatch(remembered::contains);
                if (!known) forgotten++;
                var root = tree.roots.isEmpty() ? tree.logs.stream().min(Comparator.comparingInt(BlockPos::getY)).orElseThrow() : tree.roots.getFirst();
                boolean yard = left.stream().anyMatch(claims::inYard), built = left.stream().anyMatch(claims::building);
                boolean guarded = anyone != null && left.stream().anyMatch(log -> !Protection.permits(anyone, log));
                lines.add(String.format(Locale.ROOT, "species=%s root=%s cut=%d left=%d hanging=%d first=%d last=%d worker=%s from=%s known=%s yard=%s built=%s protected=%s job=\"%s\" goal=\"%s\" cutter=\"%s\" end=\"%s\" shape=%s either=%d",
                        name(tree.wood), root.toShortString().replace(" ", ""), count, left.size(), one.hanging, first, at(last),
                        cut == null ? "-" : cut.worker(), cut == null ? "-" : cut.from().toShortString().replace(" ", ""), known, yard, built, guarded, job,
                        cut == null ? "-" : cut.goal(), detail(cut == null ? null : cut.cutter()), detail(cut == null ? null : cut.job()),
                        shape(level, tree, root), one.either));
            }
            total.add(one);
            species.computeIfAbsent(name(tree.wood), ignored -> new Count()).add(one);
            jobs.computeIfAbsent(job, ignored -> new Count()).add(one);
        }
        LOG.info("TREES when={} seed={} ticks={} {} forgotten={} without_worker={} chunks={} logs={} cut_outside_scan={}", when, level.getSeed(), ticks, total,
                forgotten, unowned, scanned.size(), logs.size(), outside);
        species.forEach((key, value) -> LOG.info("TREES_SPECIES when={} species={} {}", when, key, value));
        jobs.forEach((key, value) -> LOG.info("TREES_JOB when={} job=\"{}\" {}", when, key, value));
        for (var line : lines) LOG.info("TREES_LEFT when={} {}", when, line);
    }

    private int at(BlockPos log) {
        var cut = cuts.get(log);
        return cut != null ? cut.tick() : gone.getOrDefault(log, 0);
    }

    private static String detail(Skill skill) {
        return skill == null ? "-" : skill.detail().replace('"', '\'');
    }

    private static String name(Block block) { return BuiltInRegistries.BLOCK.getKey(block).getPath().replace("_log", ""); }

    /** Remaining logs that still lead down to solid ground through other logs that stand now. The rest hang in the air. */
    private static Set<BlockPos> supported(ServerLevel level, List<BlockPos> left) {
        var held = new HashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        for (var log : left) if (ground(level.getBlockState(log.below())) && held.add(log)) queue.add(log);
        var cells = new HashSet<>(left);
        while (!queue.isEmpty()) {
            var pos = queue.remove();
            for (var next : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1)))
                if (cells.contains(next) && !held.contains(next)) {
                    var cell = next.immutable();
                    held.add(cell);
                    queue.add(cell);
                }
        }
        return held;
    }

    /** Offsets from the root in height order: c for cut, r for remaining. */
    private String shape(ServerLevel level, Tree tree, BlockPos root) {
        var out = new StringBuilder();
        tree.logs.stream().sorted(Comparator.comparingInt(BlockPos::getY)).limit(48).forEach(pos -> out.append(gone.containsKey(pos) || cuts.containsKey(pos) ? 'c' : 'r')
                .append(pos.getX() - root.getX()).append(',').append(pos.getY() - root.getY()).append(',').append(pos.getZ() - root.getZ()).append(' '));
        return out.append("ground=").append(BuiltInRegistries.BLOCK.getKey(level.getBlockState(root.below()).getBlock()).getPath()).toString();
    }
}
