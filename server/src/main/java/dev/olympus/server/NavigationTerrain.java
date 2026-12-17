package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/** A one-tick view. Sample only exposed surfaces reached by an unobstructed ray from the eyes. */
final class NavigationTerrain {
    private static final double[] LEVELS = {0, 1, 0.5, -0.5, -1};
    private final EntityPlayerMPFake player;
    private final ServerLevel level;
    private final Vec3 eye;
    private final Map<Cell, Surface> observations = new HashMap<>();

    NavigationTerrain(EntityPlayerMPFake player) {
        this.player = player;
        this.level = player.level();
        this.eye = player.getEyePosition();
    }

    Surface at(Cell cell) {
        return observations.computeIfAbsent(cell, this::observe);
    }

    // Guard the entire ray, including intervening chunks on a diagonal.
    static boolean loaded(ServerLevel level, BlockPos from, BlockPos to) {
        for (int x = Math.min(from.getX(), to.getX()) >> 4; x <= Math.max(from.getX(), to.getX()) >> 4; x++) {
            for (int z = Math.min(from.getZ(), to.getZ()) >> 4; z <= Math.max(from.getZ(), to.getZ()) >> 4; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) return false;
            }
        }
        return true;
    }

    private Surface observe(Cell cell) {
        BlockPos pos = new BlockPos(cell.x(), player.getBlockY(), cell.z());
        if (!loaded(level, player.blockPosition(), pos) || !level.getWorldBorder().isWithinBounds(pos)) {
            return Surface.UNKNOWN;
        }
        double x = cell.x() + 0.5;
        double z = cell.z() + 0.5;
        for (double offset : LEVELS) {
            var hit = cast(x, player.getY() + offset - 0.005, z);
            if (hit.getType() != HitResult.Type.BLOCK) continue;
            var support = hit.getBlockPos();
            if (support.getX() != cell.x() || support.getZ() != cell.z()) continue;
            var block = level.getBlockState(support);
            if (dangerous(block) || Protection.blocked(level, support)) return Surface.DANGER;
            if (hit.getDirection() != Direction.UP) continue;
            if (!block.isCollisionShapeFullBlock(level, support) && !block.is(BlockTags.SLABS)) {
                return Surface.UNKNOWN;
            }
            double y = hit.getLocation().y;
            if (!clear(x, y + 0.2, z) || !clear(x, y + 1.1, z) || !clear(x, y + 1.85, z)) {
                return Surface.UNKNOWN;
            }
            var space = new AABB(x - 0.33, y, z - 0.33, x + 0.33, y + 1.8, z + 0.33);
            if ((cell.x() != player.getBlockX() || cell.z() != player.getBlockZ())
                    && !level.getEntities(player, space, e -> e.isPushable() && e.isAlive()
                    && !e.isInvisibleTo(player) && player.hasLineOfSight(e)).isEmpty()) return Surface.UNKNOWN;
            return new Surface(y, clear(x, y + 2.1, z) && clear(x, y + 3.1, z));
        }
        return Surface.UNKNOWN;
    }

    private boolean clear(double x, double y, double z) {
        BlockPos pos = BlockPos.containing(x, y, z);
        if (Protection.blocked(level, pos)) return false;
        if (cast(x, y, z).getType() != HitResult.Type.MISS) return false;
        var state = level.getBlockState(pos);
        return state.isAir() || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)
                || (state.is(BlockTags.SLABS) && pos.getY() + 0.5 <= y);
    }

    private BlockHitResult cast(double x, double y, double z) {
        return level.clip(new ClipContext(eye, new Vec3(x, y, z),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, player));
    }

    private static boolean dangerous(BlockState state) {
        return !state.getFluidState().isEmpty() || state.getBlock().getFriction() > 0.65F
                || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.SLIME_BLOCK)
                || state.is(BlockTags.ICE) || state.is(BlockTags.CAMPFIRES)
                || PathType.DAMAGING.isForState(state) || PathType.FIRE.isForState(state);
    }
}
