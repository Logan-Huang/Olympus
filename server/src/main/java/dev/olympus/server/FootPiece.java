package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Which blocks of a house can be the lowest step of a climb. At a lodge of the 26th somebody with 14 logs in the pack stood in the open cell of a post, laid
 * earth there twice to get up from it, and the post was the last block but four. Pure.
 */
final class FootPiece {
    private FootPiece() {}

    /** A whole block that ends up as the plan wants it when it goes under the feet in a jump. Logs then stand upright, and nothing may have a front. */
    static boolean fits(BlockState want) {
        return want.equals(want.getBlock().defaultBlockState()) && want.getProperties().stream().allMatch(property -> property == BlockStateProperties.AXIS)
                && want.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }
}
