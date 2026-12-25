package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Visible water between a walker and its destination, and the banks a swimmer can climb out on. Every fact comes
 * from a ray from the eyes: the water surface it meets, the top face of a bank, clear air above it. Lava, bubble
 * columns, magma and protected ground end the search.
 */
final class WaterCrossing {
    static final int REACH = 56;
    /** A crossing found from the near bank: walk into the water at {@code entry}, climb out at {@code exit}. */
    record Crossing(Vec3 entry, BlockPos exit, double length, double detour) {}

    private WaterCrossing() {}

    /** A swim straight toward the goal when water blocks the way and a bank is visible on the far side. */
    static Crossing find(EntityPlayerMPFake player, Vec3 goal, boolean blocked) {
        if (!player.onGround() || player.isInLiquid() || player.isOnFire()) return null;
        var feet = player.position();
        var bearing = goal.subtract(feet).horizontal();
        var direct = along(player,feet,bearing,blocked);
        if (direct != null || !blocked || bearing.length() < 8) return direct;
        // A floe or a headland can hide the bank straight ahead. Try two
        // oblique rays at a time. Each still needs a visible, safe exit.
        float angle = (float) Math.toRadians(((player.level().getServer().getTickCount()/20 + player.getId()) & 1)==0 ? 38 : 72);
        for (float turn : new float[]{angle,-angle}) {
            var side = along(player,feet,bearing.yRot(turn),true);
            if (side == null) continue;
            var exit = Vec3.atBottomCenterOf(side.exit());
            if (exit.subtract(goal).horizontalDistance()+1 < bearing.length()) return side;
        }
        return null;
    }

    /** The crossing straight ahead, whether or not it is worth it. The same look as {@link #find}, once. */
    static Crossing ahead(EntityPlayerMPFake player, Vec3 goal) {
        if (!player.onGround() || player.isInLiquid() || player.isOnFire()) return null;
        return along(player, player.position(), goal.subtract(player.position()).horizontal(), true);
    }

    private static Crossing along(EntityPlayerMPFake player, Vec3 feet, Vec3 bearing, boolean blocked) {
        double total = bearing.length();
        if (total < 4) return null;
        bearing = bearing.scale(1 / total);
        var eye = player.getEyePosition();
        int start = -1;
        double level = Double.NaN;
        for (int k = 1; k <= 4 && start < 0; k++) {
            var cell = BlockPos.containing(feet.x + bearing.x * k, feet.y, feet.z + bearing.z * k);
            var hit = SkyView.clip(player, eye, new Vec3(cell.getX() + 0.5, feet.y - 1.6, cell.getZ() + 0.5));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) return null;
            var state = player.level().getBlockState(hit.getBlockPos());
            if (state.is(Blocks.LAVA)) return null;
            if (!state.is(Blocks.WATER)) continue;
            // A low look meets the surface a little short of the cell it aimed at. The surface starts there.
            start = Math.max(1, (int) Math.ceil(hit.getLocation().subtract(feet).horizontalDistance()));
            level = hit.getLocation().y;
        }
        if (start < 0 || level < feet.y - 2.2 || level > feet.y) return null;
        Olympus.LOG.info("event=swim_search agent={} from={} water={} entry={}", player.getScoreboardName(),
                player.blockPosition().toShortString(), String.format(java.util.Locale.ROOT, "%.2f", level), start);
        int water = (int) Math.floor(level - 0.001);
        for (int k = start + 1; k <= REACH && k < total + 2; k++) {
            var cell = BlockPos.containing(feet.x + bearing.x * k, water, feet.z + bearing.z * k);
            if (!NavigationTerrain.loaded(player.level(), player.blockPosition(), cell)) return null;
            var surface = SkyView.clip(player, eye, new Vec3(cell.getX() + 0.5, level - 0.03, cell.getZ() + 0.5));
            // Running water slopes down with the current: look into the top water block itself.
            if (surface != null && surface.getType() == HitResult.Type.MISS)
                surface = SkyView.clip(player, eye, new Vec3(cell.getX() + 0.5, water + 0.05, cell.getZ() + 0.5));
            if (surface == null) return null;
            if (surface.getType() == HitResult.Type.BLOCK) {
                var state = player.level().getBlockState(surface.getBlockPos());
                if (!safeWater(player, surface.getBlockPos(), state)) {
                    if (!state.getFluidState().isEmpty()) return null;
                    // Land: the far bank, or something in the way. The first land column seen comes first.
                    var seen = surface.getBlockPos();
                    int sx = (int) Math.round(-bearing.z), sz = (int) Math.round(bearing.x);
                    for (var column : new BlockPos[]{seen, cell, seen.offset(sx, 0, sz), seen.offset(-sx, 0, -sz)}) {
                        var exit = bank(player, column.getX(), column.getZ(), water);
                        if (exit != null) return crossing(player, feet, bearing, start, k, water, level, exit, blocked);
                    }
                    Olympus.LOG.info("event=swim_search agent={} bank=none at={}", player.getScoreboardName(), seen.toShortString());
                    return null;
                }
            } else return null;
        }
        return null;
    }

    private static Crossing crossing(EntityPlayerMPFake player, Vec3 feet, Vec3 bearing, int start, int end,
                                     int water, double level, BlockPos exit, boolean blocked) {
        double length = end - start + 1;
        // Measure how far the water runs to either side along the near shore, up to the swim length.
        var eye = player.getEyePosition();
        var entry = feet.add(bearing.scale(start));
        double[] extent = new double[2];
        for (int s = 0; s < 2; s++) {
            int sign = s == 0 ? 1 : -1;
            extent[s] = 32;
            for (int reach : new int[]{3, 6, 10, 16, 24, 32}) {
                var probe = entry.add(-bearing.z * sign * reach, 0, bearing.x * sign * reach);
                var cell = BlockPos.containing(probe.x, water, probe.z);
                var hit = SkyView.clip(player, eye, new Vec3(cell.getX() + 0.5, level - 0.03, cell.getZ() + 0.5));
                if (hit == null) break;
                if (hit.getType() != HitResult.Type.BLOCK || !player.level().getBlockState(hit.getBlockPos()).is(Blocks.WATER)) {
                    extent[s] = reach;
                    break;
                }
            }
        }
        double detour = SwimPlan.detour(length, extent[0], extent[1]);
        if (!blocked && !SwimPlan.preferSwim(length, detour)) {
            Olympus.LOG.info("event=swim_declined agent={} length={} detour={}", player.getScoreboardName(), (int) length, (int) detour);
            return null;
        }
        return new Crossing(entry, exit, length, detour);
    }

    /** Water a swimmer may enter: not lava, not a bubble column, not over magma or soul sand, not protected. */
    static boolean safeWater(EntityPlayerMPFake player, BlockPos pos, BlockState state) {
        if (!state.is(Blocks.WATER) || Protection.blocked(player.level(), pos)) return false;
        var level = player.level();
        for (int depth = 1; depth <= 3; depth++) {
            var below = level.getBlockState(pos.below(depth));
            if (below.is(Blocks.BUBBLE_COLUMN) || below.is(Blocks.MAGMA_BLOCK) || below.is(Blocks.SOUL_SAND)
                    || !below.getFluidState().isEmpty() && !below.is(Blocks.WATER)) return false;
            if (!below.is(Blocks.WATER)) break;
        }
        return true;
    }

    /**
     * Feet position of a climbable bank in this column beside water whose block top is at {@code water}: the top face
     * seen at the water's top plus one, firm, dry and with standing room. Null otherwise.
     */
    static BlockPos bank(EntityPlayerMPFake player, int x, int z, int water) {
        // Only a flush bank. Jump held against a wall lifts a swimmer at most about 1.04 above the surface
        // (0.34 on the last stroke, then 0.3 coasting up in air), short of the top of a block one layer higher.
        return bank(player, new BlockPos(x, water + 1, z));
    }

    private static BlockPos bank(EntityPlayerMPFake player, BlockPos feet) {
        var level = player.level();
        int x = feet.getX(), z = feet.getZ();
        var support = feet.below();
        if (!NavigationTerrain.loaded(level, player.blockPosition(), feet) || Protection.blocked(level, support)
                || Protection.blocked(level, feet)) return null;
        var eye = player.getEyePosition();
        var top = SkyView.clip(player, eye, new Vec3(x + 0.5, feet.getY() - 0.02, z + 0.5));
        // From far across the water the top face is seen at a grazing angle: its near edge counts.
        if (!Sight.hits(top, support) || top.getDirection() != Direction.UP
                && !(top.getDirection().getAxis().isHorizontal() && top.getLocation().y > support.getY() + 0.85)) return null;
        var state = level.getBlockState(support);
        if (!state.isCollisionShapeFullBlock(level, support) || !state.getFluidState().isEmpty() || state.is(BlockTags.LEAVES)
                || state.getBlock().getFriction() > 0.65F && !NavigationTerrain.solidIce(state)
                || state.is(Blocks.MAGMA_BLOCK) || state.is(BlockTags.CAMPFIRES)
                || PathType.DAMAGING.isForState(state) || PathType.FIRE.isForState(state)) return null;
        for (double height : new double[]{0.3, 1.3}) {
            var point = new Vec3(x + 0.5, feet.getY() + height, z + 0.5);
            var ray = SkyView.clip(player, eye, point);
            if (ray == null || ray.getType() != HitResult.Type.MISS) return null;
            var air = level.getBlockState(BlockPos.containing(point));
            if (!(air.isAir() || NavigationTerrain.cover(air))) return null;
        }
        return feet;
    }

    /** Height of the water surface in the swimmer's own column, or NaN when not in water. */
    static int waterTop(EntityPlayerMPFake player) {
        var pos = player.blockPosition();
        var level = player.level();
        if (!level.getBlockState(pos).is(Blocks.WATER) && !level.getBlockState(pos.below()).is(Blocks.WATER))
            return Integer.MIN_VALUE;
        var top = level.getBlockState(pos).is(Blocks.WATER) ? pos : pos.below();
        for (int i = 0; i < 24 && level.getBlockState(top.above()).is(Blocks.WATER); i++) top = top.above();
        return top.getY();
    }

    /** Ring search for a climbable bank around a swimmer, a few cells per tick, nearest and most on-course first. */
    static final class Exits {
        static final int RADIUS = 12;
        static final int PER_TICK = 6;
        private final List<BlockPos> cells = new ArrayList<>();
        private final Set<BlockPos> refused = new HashSet<>();
        private final int water;
        private int next;

        Exits(EntityPlayerMPFake player, int water, Vec3 toward) {
            this.water = water;
            var here = player.blockPosition();
            var bias = toward == null ? Vec3.ZERO : toward.horizontal().normalize();
            for (int dx = -RADIUS; dx <= RADIUS; dx++) for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                if (dx * dx + dz * dz > RADIUS * RADIUS || dx == 0 && dz == 0) continue;
                cells.add(new BlockPos(here.getX() + dx, water + 1, here.getZ() + dz));
            }
            cells.sort(Comparator.comparingDouble(cell -> {
                double dx = cell.getX() + 0.5 - player.getX(), dz = cell.getZ() + 0.5 - player.getZ();
                double distance = Math.hypot(dx, dz);
                return distance - (distance > 0 ? 0.6 * (dx * bias.x + dz * bias.z) : 0);
            }));
        }

        int water() { return water; }
        boolean exhausted() { return next >= cells.size(); }
        void refuse(BlockPos exit) { refused.add(exit); }

        /** The next qualifying bank, or null when this tick's share found none. */
        BlockPos search(EntityPlayerMPFake player) {
            for (int budget = 0; budget < PER_TICK && next < cells.size(); budget++) {
                var cell = cells.get(next++);
                if (refused.contains(cell)) continue;
                var exit = bank(player, cell.getX(), cell.getZ(), water);
                if (exit != null) return exit;
            }
            return null;
        }
    }

    static BlockHitResult look(EntityPlayerMPFake player, Vec3 point) {
        return SkyView.clip(player, player.getEyePosition(), point);
    }
}
