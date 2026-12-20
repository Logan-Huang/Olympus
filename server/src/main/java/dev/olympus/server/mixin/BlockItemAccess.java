package dev.olympus.server.mixin;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Read-only access to the state vanilla would place for a context. Never used to set a block. */
@Mixin(BlockItem.class)
public interface BlockItemAccess {
    @Invoker("getPlacementState")
    BlockState olympus$placementState(BlockPlaceContext context);

    @Invoker("canPlace")
    boolean olympus$canPlace(BlockPlaceContext context, BlockState state);
}
