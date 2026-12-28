package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Lava the player can actually see near a cell. Lava glows, so a cell counts once an eye ray
 * reaches lava there before any other block. Hidden lava behind a face stays unknown until the face
 * is opened. Sample a bounded fan of short rays and remember only their first hits.
 */
final class LavaWatch {
    private LavaWatch() {}

    /** A fresh opening can expose a thin edge of a lake. Aim just
     * through each face of that opening, without reading past a hit. */
    static BlockPos exposed(ServerPlayer p, BlockPos opening) { return exposed(p, opening, Integer.MIN_VALUE); }

    /** @param lowest as for {@link #visible(ServerPlayer, BlockPos, int, int)} */
    static BlockPos exposed(ServerPlayer p, BlockPos opening, int lowest) {
        for (var side : Direction.values()) {
            var pos = opening.relative(side);
            if (pos.getY() < lowest) continue;
            if (shows(p, opening, side, Blocks.LAVA)) return pos;
            if (side.getAxis().isHorizontal() && pos.equals(seen(p, pos))) return pos;
        }
        return null;
    }

    /** Water that can be seen at one of the sides of this cell, or null. It comes in through a fresh opening as lava does, only faster. */
    static BlockPos water(ServerPlayer p, BlockPos cell) {
        for (var side : Direction.values()) {
            if (shows(p, cell, side, Blocks.WATER)) return cell.relative(side);
        }
        return null;
    }

    /** Whether this fluid can be seen through one side of an opening. One ray, two for the side overhead. */
    private static boolean shows(ServerPlayer p, BlockPos opening, Direction side, Block fluid) {
        var pos = opening.relative(side);
        for (var point : through(p.getEyePosition(), opening, side))
            if (Sight.hits(Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY), pos)) return p.level().getBlockState(pos).is(fluid);
        return false;
    }

    /**
     * Points just through one side of an opening. Whoever stands a little back on the tread has the edge of the roof before the middle of what is overhead,
     * saw nothing and went on up into a lake. Its far part still shows from there.
     */
    static List<Vec3> through(Vec3 eye, BlockPos opening, Direction side) {
        var middle = Vec3.atCenterOf(opening).add(side.getUnitVec3().scale(0.55));
        var away = middle.subtract(eye).horizontal();
        if (side != Direction.UP || away.lengthSqr() < 0.01) return List.of(middle);
        return List.of(middle, middle.add(away.normalize().scale(0.4)));
    }

    /** The nearest visible lava within {@code radius} blocks (Chebyshev) of {@code center}, or null. */
    static BlockPos visible(ServerPlayer p, BlockPos center, int radius) { return visible(p, center, radius, Integer.MIN_VALUE); }

    /** @param lowest leave out lava below this height: under the floor it cannot run toward the player */
    static BlockPos visible(ServerPlayer p, BlockPos center, int radius, int lowest) {
        BlockPos best = null;
        double nearest = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    var pos = center.offset(dx, dy, dz);
                    var face = seen(p, pos);
                    if (face == null || face.getY() < lowest || face.distChessboard(center) > radius) continue;
                    double distance = face.distSqr(center);
                    if (distance >= nearest) continue;
                    best = face.immutable();
                    nearest = distance;
                }
            }
        }
        return best;
    }

    // Aim low in the cell: a thin flowing sheet sits near the floor of its block.
    private static BlockPos seen(ServerPlayer p, BlockPos pos) {
        for (double y : new double[]{0.1, 0.5}) {
            var hit = Sight.ray(p, new Vec3(pos.getX() + 0.5, pos.getY() + y, pos.getZ() + 0.5), Sight.RANGE,
                    ClipContext.Fluid.ANY);
            if (hit == null) return null;
            if (hit.getType() == HitResult.Type.MISS) continue;
            // The first hit may be another lava cell of the same pool. That is still visible lava.
            if (p.level().getBlockState(hit.getBlockPos()).is(Blocks.LAVA)) return hit.getBlockPos();
        }
        return null;
    }
}
