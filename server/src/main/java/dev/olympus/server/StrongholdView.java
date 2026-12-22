package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a worker has seen of a stronghold, from a bounded fan of sight rays each tick: standing floors, End portal
 * frames and whether each holds an eye, the silverfish spawner, lava, doors and the buttons beside iron doors.
 * Nothing is recorded that a ray from the worker's eyes did not touch.
 */
final class StrongholdView {
    static final int RANGE = 24;
    private static final int LIMIT = 6000;
    private static final Vec3[] FAN = fan(1200);
    final Map<BlockPos, Boolean> frames = new HashMap<>();
    final Set<BlockPos> floors = new HashSet<>();
    final Set<BlockPos> lava = new HashSet<>();
    final Set<BlockPos> doors = new HashSet<>();
    final Set<BlockPos> buttons = new HashSet<>();
    final Set<BlockPos> portal = new HashSet<>();
    /** Cells whose centers a ray reached unobstructed, so they hold no frame. */
    final Set<BlockPos> clear = new HashSet<>();
    BlockPos spawner;
    int masonry, rays;
    private int cursor;
    private net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension;

    /** The last stronghold each worker looked over, one per worker, so a follow-up job starts from that memory. */
    private static final Map<java.util.UUID, StrongholdView> RECENT = new HashMap<>();

    static void remember(EntityPlayerMPFake p, StrongholdView view) {
        view.dimension = p.level().dimension();
        RECENT.put(p.getUUID(), view);
    }

    /** The remembered view if the worker is still in that stronghold, near what it saw; otherwise a fresh one. */
    static StrongholdView recall(EntityPlayerMPFake p) {
        var view = RECENT.get(p.getUUID());
        if (view == null || view.dimension != p.level().dimension()) return new StrongholdView();
        var center = view.frameCenter();
        if (center != null ? center.distSqr(p.blockPosition()) > 48 * 48 : view.floors.stream().noneMatch(f -> f.distSqr(p.blockPosition()) < 64))
            return new StrongholdView();
        return view;
    }

    /** Directions over the sphere, flattened toward the horizon where corridors, floors and doors are. */
    private static Vec3[] fan(int count) {
        var out = new ArrayList<Vec3>(count);
        double golden = Math.PI * (3 - Math.sqrt(5));
        for (int i = 0; i < count; i++) {
            double y = 1 - (i + 0.5) / count * 2;
            if (y > 0.55 || y < -0.92) continue;
            double r = Math.sqrt(1 - y * y), a = golden * i;
            out.add(new Vec3(Math.cos(a) * r, y, Math.sin(a) * r));
        }
        return out.toArray(Vec3[]::new);
    }

    /** Cast {@code count} rays from the eyes and record what they touch. */
    void scan(EntityPlayerMPFake p, int count) {
        var eye = p.getEyePosition();
        for (int i = 0; i < count; i++) {
            var dir = FAN[cursor++ % FAN.length];
            record(p, Sight.ray(p, eye.add(dir.scale(RANGE)), RANGE, ClipContext.Fluid.ANY));
        }
    }

    /** Look straight at known or expected cells, such as the rest of a frame ring. */
    void look(EntityPlayerMPFake p, BlockPos pos) {
        var hit = Sight.ray(p, Vec3.atCenterOf(pos), RANGE, ClipContext.Fluid.ANY);
        if (hit != null && hit.getType() == HitResult.Type.BLOCK) record(p, hit);
        else if (hit != null && hit.getType() == HitResult.Type.MISS && clear.size() < LIMIT) {
            clear.add(pos.immutable());
            frames.remove(pos);
        }
    }

    private void record(EntityPlayerMPFake p, net.minecraft.world.phys.BlockHitResult hit) {
        rays++;
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return;
        var pos = hit.getBlockPos().immutable();
        var level = p.level();
        var state = level.getBlockState(pos);
        if (state.is(Blocks.LAVA)) {
            if (lava.size() < LIMIT) lava.add(pos);
            return;
        }
        if (state.is(Blocks.END_PORTAL_FRAME)) frames.put(pos, state.getValue(EndPortalFrameBlock.HAS_EYE));
        else if (state.is(Blocks.END_PORTAL)) portal.add(pos);
        else if (state.is(Blocks.SPAWNER)) spawner = pos;
        else if (state.getBlock() instanceof DoorBlock) {
            var lower = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
            if (doors.size() < 256) doors.add(lower);
        } else if (state.getBlock() instanceof ButtonBlock) {
            if (buttons.size() < 256) buttons.add(pos);
        }
        if (Excavate.masonry(state)) masonry++;
        if (hit.getDirection() == Direction.UP && floors.size() < LIMIT
                && (state.isFaceSturdy(level, pos, Direction.UP) || state.is(Blocks.END_PORTAL_FRAME)
                || state.getBlock() instanceof net.minecraft.world.level.block.StairBlock
                || state.getBlock() instanceof net.minecraft.world.level.block.SlabBlock))
            floors.add(pos.above());
    }

    /** A floor cell beside seen lava is never a destination. */
    boolean nearLava(BlockPos feet) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 0; dy++)
            if (lava.contains(feet.offset(dx, dy, dz))) return true;
        return false;
    }

    List<FramePlan.Frame> frameList() {
        var out = new ArrayList<FramePlan.Frame>(frames.size());
        for (var e : frames.entrySet()) out.add(new FramePlan.Frame(e.getKey().getX(), e.getKey().getY(), e.getKey().getZ(), e.getValue()));
        return out;
    }

    FramePlan.Ring ring() { return FramePlan.ring(frameList()); }

    /**
     * Ring centers that fit what was seen: every seen frame is one of the center's twelve slots and no slot is a
     * cell seen to be open. At most twelve candidates once a frame is seen.
     */
    Set<BlockPos> centers() {
        var seen = frames.keySet().stream().map(f -> new FramePlan.Cell(f.getX(), f.getY(), f.getZ())).toList();
        var open = new HashSet<FramePlan.Cell>();
        for (var c : clear) open.add(new FramePlan.Cell(c.getX(), c.getY(), c.getZ()));
        var out = new HashSet<BlockPos>();
        for (var c : FramePlan.centers(seen, open)) out.add(new BlockPos(c.x(), c.y(), c.z()));
        return out;
    }

    /** Frame slots of every candidate ring that have not been seen yet, to look at directly. */
    Set<BlockPos> unseenSlots() {
        var out = new HashSet<BlockPos>();
        for (var center : centers())
            for (var slot : FramePlan.slots(center.getX(), center.getY(), center.getZ())) {
                var cell = new BlockPos(slot.x(), slot.y(), slot.z());
                if (!frames.containsKey(cell)) out.add(cell);
            }
        return out;
    }

    /** The ring's center, or the mean of the candidate centers, or the frames' centroid if nothing fits. */
    BlockPos frameCenter() {
        if (frames.isEmpty()) return null;
        var ring = ring();
        if (ring != null) return new BlockPos(ring.cx(), ring.y(), ring.cz());
        var centers = centers();
        if (!centers.isEmpty()) {
            long x = 0, y = 0, z = 0;
            for (var c : centers) {
                x += c.getX();
                y += c.getY();
                z += c.getZ();
            }
            int n = centers.size();
            return new BlockPos((int) Math.round((double) x / n), (int) Math.round((double) y / n), (int) Math.round((double) z / n));
        }
        long x = 0, y = 0, z = 0;
        for (var pos : frames.keySet()) {
            x += pos.getX();
            y += pos.getY();
            z += pos.getZ();
        }
        int n = frames.size();
        return new BlockPos((int) Math.floorDiv(x, n), (int) Math.floorDiv(y, n), (int) Math.floorDiv(z, n));
    }

    /** Seen floors near a ring that are safe to stand on, as planner cells. */
    Set<FramePlan.Cell> standable(FramePlan.Ring ring) {
        var out = new HashSet<FramePlan.Cell>();
        for (var feet : floors) {
            if (Math.abs(feet.getX() - ring.cx()) > 7 || Math.abs(feet.getZ() - ring.cz()) > 7 || nearLava(feet)) continue;
            out.add(new FramePlan.Cell(feet.getX(), feet.getY(), feet.getZ()));
        }
        return out;
    }
}
