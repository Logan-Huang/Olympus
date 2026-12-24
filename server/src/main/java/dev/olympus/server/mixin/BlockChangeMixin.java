package dev.olympus.server.mixin;

import dev.olympus.server.SiteDamage;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every block that changes in the world passes here once, whatever changed it. */
@Mixin(LevelChunk.class)
abstract class BlockChangeMixin {
    @Shadow @Final Level level;

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void olympus$changed(BlockPos pos, BlockState now, int flags, CallbackInfoReturnable<BlockState> info) {
        var before = info.getReturnValue();
        if (before != null && level instanceof ServerLevel server) SiteDamage.changed(server, pos, before, now);
    }
}
