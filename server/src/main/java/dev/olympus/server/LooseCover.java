package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.MossyCarpetBlock;
import net.minecraft.world.level.block.state.BlockState;

/** What lies or grows on a block and comes away by hand at one blow: litter, grass, flowers, carpets, snow. It hides the block. */
final class LooseCover {
    private LooseCover() {}

    static boolean on(BlockState state) {
        if (state.isAir() || !state.getFluidState().isEmpty()) return false;
        if (state.is(Blocks.SNOW) || state.getBlock() instanceof CarpetBlock || state.getBlock() instanceof MossyCarpetBlock) return true;
        // Slime breaks at once, too, but nobody has laid that down by chance.
        return (state.canBeReplaced() || state.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) == 0)
                && state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
    }

    /** Below the middle of its cell. A look at the middle goes over it. A drift counts at any height. */
    static boolean flat(BlockState state) {
        if (state.is(Blocks.SNOW)) return true;
        var shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return !shape.isEmpty() && shape.max(net.minecraft.core.Direction.Axis.Y) < .5;
    }
}
