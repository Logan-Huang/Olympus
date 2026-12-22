package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Lava the player can actually see near a cell. Lava glows, so a cell counts once an eye ray
 * reaches lava there before any other block. Hidden lava behind a face stays unknown until the face
 * is opened. At most (2r+1)^3 fluid reads per check, and rays only toward lava cells.
 */
final class LavaWatch {
    private LavaWatch() {}

    /** The nearest visible lava within {@code radius} blocks (Chebyshev) of {@code center}, or null. */
    static BlockPos visible(ServerPlayer p, BlockPos center, int radius) { return visible(p, center, radius, Integer.MIN_VALUE); }

    /** @param lowest leave out lava below this height: under the floor it cannot run toward the player */
    static BlockPos visible(ServerPlayer p, BlockPos center, int radius, int lowest) {
        var level = p.level();
        BlockPos best = null;
        double nearest = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    var pos = center.offset(dx, dy, dz);
                    if (pos.getY() < lowest || !level.isLoaded(pos) || !level.getBlockState(pos).is(Blocks.LAVA)) continue;
                    double distance = pos.distSqr(center);
                    if (distance >= nearest || !seen(p, pos)) continue;
                    best = pos.immutable();
                    nearest = distance;
                }
            }
        }
        return best;
    }

    // Aim low in the cell: a thin flowing sheet sits near the floor of its block.
    private static boolean seen(ServerPlayer p, BlockPos pos) {
        for (double y : new double[]{0.1, 0.5}) {
            var hit = Sight.ray(p, new Vec3(pos.getX() + 0.5, pos.getY() + y, pos.getZ() + 0.5), Sight.RANGE,
                    ClipContext.Fluid.ANY);
            if (hit == null) continue;
            if (hit.getType() == HitResult.Type.MISS) continue;
            // The first hit may be another lava cell of the same pool. That is still visible lava.
            if (hit.getBlockPos().equals(pos) || p.level().getBlockState(hit.getBlockPos()).is(Blocks.LAVA)) return true;
        }
        return false;
    }
}
