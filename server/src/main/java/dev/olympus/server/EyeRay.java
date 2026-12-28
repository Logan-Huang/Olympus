package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A look through the world, cell by cell along the same line as the game goes and with the same answer. Every resident casts about forty of them in a tick, of up
 * to 96 blocks, and most of that is air. For each cell the game finds the chunk twice, once for the block and once for the fluid in it, and tries to hit the empty
 * shape of the air. Here the part of the chunk is found once for all cells in it, air is passed, and in a part that is all air nobody asks for the cells.
 */
final class EyeRay {
    interface Cells {
        BlockState at(int x, int y, int z);
        /** The whole part of the chunk that the last cell was in, sixteen each way, is air. */
        default boolean bare() { return false; }
        /** The last cell is in a chunk that is not loaded. */
        default boolean cut() { return false; }
    }

    private EyeRay() {}

    /** Null if a chunk on the way is not loaded. A look never loads one, and nobody knows what stands there. */
    static BlockHitResult clip(ServerLevel level, ClipContext look) { return clip(level, look, new Loaded(level)); }

    static BlockHitResult clip(BlockGetter level, ClipContext look, Cells cells) {
        Vec3 a = look.getFrom(), b = look.getTo();
        if (a.equals(b)) return miss(look);
        // The game begins and ends a hair outside the line.
        double fx = Mth.lerp(-1e-7, a.x, b.x), fy = Mth.lerp(-1e-7, a.y, b.y), fz = Mth.lerp(-1e-7, a.z, b.z);
        double dx = Mth.lerp(-1e-7, b.x, a.x) - fx, dy = Mth.lerp(-1e-7, b.y, a.y) - fy, dz = Mth.lerp(-1e-7, b.z, a.z) - fz;
        int x = Mth.floor(fx), y = Mth.floor(fy), z = Mth.floor(fz), sx = Mth.sign(dx), sy = Mth.sign(dy), sz = Mth.sign(dz);
        // How much of the line one cell takes each way, and where on it the next one begins.
        double stepX = sx == 0 ? Double.MAX_VALUE : sx / dx, stepY = sy == 0 ? Double.MAX_VALUE : sy / dy, stepZ = sz == 0 ? Double.MAX_VALUE : sz / dz;
        double nextX = stepX * (sx > 0 ? 1 - Mth.frac(fx) : Mth.frac(fx)), nextY = stepY * (sy > 0 ? 1 - Mth.frac(fy) : Mth.frac(fy)), nextZ = stepZ * (sz > 0 ? 1 - Mth.frac(fz) : Mth.frac(fz));
        var pos = new BlockPos.MutableBlockPos();
        while (true) {
            var state = cells.at(x, y, z);
            if (cells.cut()) return null;
            var hit = state.isAir() ? null : hit(level, look, pos.set(x, y, z), state);
            if (hit != null) return hit;
            boolean bare = cells.bare();
            int px = x >> 4, py = y >> 4, pz = z >> 4;
            do {
                if (nextX > 1 && nextY > 1 && nextZ > 1) return miss(look);
                if (nextX < nextY && nextX < nextZ) { x += sx; nextX += stepX; }
                else if (nextX >= nextY && nextY < nextZ) { y += sy; nextY += stepY; }
                else { z += sz; nextZ += stepZ; }
            } while (bare && x >> 4 == px && y >> 4 == py && z >> 4 == pz);
        }
    }

    private static BlockHitResult miss(ClipContext look) {
        var back = look.getFrom().subtract(look.getTo());
        return BlockHitResult.miss(look.getTo(), Direction.getApproximateNearest(back.x, back.y, back.z), BlockPos.containing(look.getTo()));
    }

    /** The block or the fluid in this cell, whichever is nearer. */
    private static BlockHitResult hit(BlockGetter level, ClipContext ray, BlockPos pos, BlockState state) {
        var solid = level.clipWithInteractionOverride(ray.getFrom(), ray.getTo(), pos, ray.getBlockShape(state, level, pos), state);
        var fluid = state.getFluidState();
        var wet = fluid.isEmpty() ? null : ray.getFluidShape(fluid, level, pos).clip(ray.getFrom(), ray.getTo(), pos);
        if (solid == null || wet == null) return solid == null ? wet : solid;
        return ray.getFrom().distanceToSqr(solid.getLocation()) <= ray.getFrom().distanceToSqr(wet.getLocation()) ? solid : wet;
    }

    /** The cells of a world in one moment. Remembers the part of a chunk that the last one was in. */
    private static final class Loaded implements Cells {
        private static final BlockState AIR = Blocks.AIR.defaultBlockState();
        private final ServerLevel level;
        private LevelChunk chunk;
        private LevelChunkSection part;
        private int x, y, z;

        Loaded(ServerLevel level) { this.level = level; }

        @Override public boolean bare() { return part == null; }
        @Override public boolean cut() { return chunk == null; }

        @Override public BlockState at(int bx, int by, int bz) {
            int cx = bx >> 4, cy = by >> 4, cz = bz >> 4;
            if (chunk == null || cx != x || cz != z || cy != y) {
                if (chunk == null || cx != x || cz != z) chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) return AIR;
                x = cx;
                y = cy;
                z = cz;
                int index = chunk.getSectionIndex(by);
                part = index < 0 || index >= chunk.getSections().length ? null : chunk.getSections()[index];
                if (part != null && part.hasOnlyAir()) part = null;
            }
            // Above and below the world there is nothing either.
            return part == null ? AIR : part.getBlockState(bx & 15, by & 15, bz & 15);
        }
    }
}
