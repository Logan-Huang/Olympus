package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraterPlan.Area;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Residents who pass a building look at the ground round it. What they see is kept by column, and {@link GroundHoles} looks
 * for holes in it away from the server thread. Nothing here reads a block no ray has met. The map is gathered anew after a
 * restart. Only a hole that is still there at a later look becomes a job in {@link Craters}.
 */
final class YardWatch {
    /** Rays in one planning round for everybody together, columns kept, and ticks between two looks for holes. */
    private static final int RAYS = 24, KEPT = 6000, EVERY = 400, RANGE = 9, MARGIN = GroundHoles.BESIDE + 2, NAMED = 64;
    private static final List<int[]> OFFSETS = offsets();

    private final LinkedHashMap<Long, GroundHoles.Column> columns = new LinkedHashMap<>();
    private final Map<UUID, Integer> cursors = new HashMap<>();
    /** Holes of the last look, by their lowest cell. */
    private Set<CraterPlan.Cell> before = Set.of();
    private CompletableFuture<List<GroundHoles.Hole>> job;
    private long next;
    private int turn;
    private boolean changed;

    void step(ServerLevel level, List<Area> buildings, long now) {
        if (buildings.isEmpty()) return;
        look(level, buildings);
        if (job != null) {
            if (!job.isDone()) return;
            var holes = job.getNow(List.of());
            job = null;
            var seen = new HashSet<CraterPlan.Cell>();
            for (var hole : holes) {
                var lowest = hole.cells().getFirst();
                var cells = hole.cells().stream().map(c -> new BlockPos(c.x(), c.y(), c.z())).toList();
                if (!before.contains(lowest)) seen.add(lowest);
                else if (!Craters.found(level, cells, hole.top())) seen.add(lowest);
            }
            before = Set.copyOf(seen);
        }
        if (!changed && before.isEmpty() || now < next) return;
        next = now + EVERY;
        changed = false;
        var seen = List.copyOf(columns.values());
        var kept = new HashSet<CraterPlan.Cell>();
        for (var at : Craters.untouchable(level)) kept.add(new CraterPlan.Cell(at.getX(), at.getY(), at.getZ()));
        job = CompletableFuture.supplyAsync(() -> GroundHoles.find(seen, buildings, kept::contains)).exceptionally(failure -> List.of());
    }

    private void look(ServerLevel level, List<Area> buildings) {
        var there = new ArrayList<EntityPlayerMPFake>();
        for (var player : level.players()) {
            if (!(player instanceof EntityPlayerMPFake p) || !Roster.known(p.getUUID()) || !p.isAlive() || p.isSpectator() || p.isSleeping()
                    || !p.onGround() || !level.canSeeSky(p.blockPosition().above()) || area(p.getBlockX(), p.getBlockY(), p.getBlockZ(), buildings, MARGIN + RANGE) == null) continue;
            there.add(p);
        }
        for (int n = 0; n < RAYS && !there.isEmpty(); n++) {
            var p = there.get(Math.floorMod(turn++, there.size()));
            int cursor = cursors.merge(p.getUUID(), 1, Integer::sum);
            var offset = OFFSETS.get(cursor % OFFSETS.size());
            if (area(p.getBlockX() + offset[0], p.getBlockY(), p.getBlockZ() + offset[1], buildings, MARGIN) != null)
                observe(level, p, offset, buildings);
        }
        if (cursors.size() > NAMED) cursors.clear();
    }

    /** Through the ground at that place and on to six blocks below the feet: whatever stops the ray is in sight. */
    private void observe(ServerLevel level, EntityPlayerMPFake p, int[] offset, List<Area> buildings) {
        var eye = p.getEyePosition();
        var aim = new Vec3(p.getBlockX() + offset[0] + 0.5, p.getY() - 0.01, p.getBlockZ() + offset[1] + 0.5);
        var end = eye.add(aim.subtract(eye).scale((eye.y - p.getY() + 6) / (eye.y - aim.y)));
        if (!NavigationTerrain.loaded(level, BlockPos.containing(eye), BlockPos.containing(end))) return;
        var hit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, p));
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return;
        var pos = hit.getBlockPos();
        if (hit.getDirection() == Direction.UP) {
            var block = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
            // A thin layer or a tuft lies in the open cell. The ground under it begins one lower and stays unknown.
            boolean lies = block.equals("snow") || GroundHoles.cover(block);
            put(new GroundHoles.Column(pos.getX(), pos.getZ(), lies ? pos.getY() - 1 : pos.getY(), block, true), buildings);
        } else if (hit.getDirection() != Direction.DOWN) {
            // The far wall of a hole. The cell in front of it is open, and that is all anybody can tell from here.
            var open = pos.relative(hit.getDirection());
            var known = columns.get(key(open));
            if (open.getY() < p.getBlockY() && (known == null || known.y() >= open.getY()))
                put(new GroundHoles.Column(open.getX(), open.getZ(), open.getY() - 1, "unseen", false), buildings);
        } else return;
    }

    private void put(GroundHoles.Column column, List<Area> buildings) {
        if (area(column.x(), column.y(), column.z(), buildings, MARGIN) == null) return;
        long key = (long) column.x() << 32 | column.z() & 0xffffffffL;
        if (!column.equals(columns.get(key))) changed = true;
        columns.putLast(key, column);
        if (columns.size() > KEPT) columns.pollFirstEntry();
    }

    /** Somebody has filled something there. The column counts again as soon as it is seen again. */
    void forget(BlockPos pos) { if (columns.remove(key(pos)) != null) changed = true; }

    private static long key(BlockPos pos) { return (long) pos.getX() << 32 | pos.getZ() & 0xffffffffL; }

    private static Area area(int x, int y, int z, List<Area> buildings, int margin) {
        for (var a : buildings) if (CraterPlan.near(x, y, z, a, margin, CraterPlan.RISE / 2)) return a;
        return null;
    }

    private static List<int[]> offsets() {
        var all = new ArrayList<int[]>();
        for (int x = -RANGE; x <= RANGE; x++) for (int z = -RANGE; z <= RANGE; z++)
            if (x * x + z * z <= RANGE * RANGE && (x != 0 || z != 0)) all.add(new int[]{x, z});
        // Scattered, so that a resident who walks past still sees some of every side.
        java.util.Collections.shuffle(all, new java.util.Random(11));
        return List.copyOf(all);
    }
}
