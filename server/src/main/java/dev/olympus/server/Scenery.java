package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;

/**
 * The blocks of a level for the rays of one body in one tick. A ray asks for each block twice, as a block and as a fluid, and
 * the level looks the chunk up each time. This keeps the last block and the last chunk. It answers just what the level does,
 * so a ray meets the same things. Never keep it for a second tick.
 */
final class Scenery implements BlockGetter {
    private final ServerLevel level;
    private LevelChunk chunk;
    private int chunkX, chunkZ, x, y, z;
    private BlockState state;

    Scenery(ServerLevel level) { this.level = level; }

    @Override public BlockState getBlockState(BlockPos pos) {
        if (state != null && pos.getX() == x && pos.getY() == y && pos.getZ() == z) return state;
        if (!level.isInValidBounds(pos)) return level.getBlockState(pos);
        int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
        if (chunk == null || cx != chunkX || cz != chunkZ) {
            chunk = level.getChunk(cx, cz);
            chunkX = cx;
            chunkZ = cz;
        }
        x = pos.getX();
        y = pos.getY();
        z = pos.getZ();
        return state = chunk.getBlockState(pos);
    }

    @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
    @Override public BlockEntity getBlockEntity(BlockPos pos) { return level.getBlockEntity(pos); }
    @Override public int getHeight() { return level.getHeight(); }
    @Override public int getMinY() { return level.getMinY(); }
}
