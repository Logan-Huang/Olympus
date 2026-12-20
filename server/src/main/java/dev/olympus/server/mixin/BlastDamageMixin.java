package dev.olympus.server.mixin;

import dev.olympus.server.BlastDamage;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BiConsumer;

@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class BlastDamageMixin {
    @Inject(method = "onExplosionHit", at = @At("RETURN"))
    private void olympus$blast(ServerLevel level, BlockPos pos, Explosion explosion,
                               BiConsumer<ItemStack, BlockPos> drops, CallbackInfo info) {
        if (explosion.getDirectSourceEntity() instanceof Creeper)
            BlastDamage.lost(level, pos, (BlockState) (Object) this, explosion.center());
    }

    @Inject(method = "onPlace", at = @At("HEAD"))
    private void olympus$restored(Level level, BlockPos pos, BlockState oldState, boolean moving, CallbackInfo info) {
        var state = (BlockState) (Object) this;
        if (level instanceof ServerLevel server && server.getServer().isSameThread() && !state.isAir()) {
            BlastDamage.repaired(server, pos);
            BlastDamage.refilled(server, pos, state);
        }
    }
}
