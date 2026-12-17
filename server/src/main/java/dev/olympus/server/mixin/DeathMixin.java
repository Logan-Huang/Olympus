package dev.olympus.server.mixin;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.Olympus;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityPlayerMPFake.class)
abstract class DeathMixin {
    // Carpet normally refills health and food and disconnects at the death site.
    // After vanilla death processing, leave our players dead for a real respawn request.
    @Inject(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;die(Lnet/minecraft/world/damagesource/DamageSource;)V",
            shift = At.Shift.AFTER), cancellable = true)
    private void olympus$keepDeath(DamageSource damage, CallbackInfo callback) {
        if (Olympus.owns((EntityPlayerMPFake) (Object) this)) callback.cancel();
    }
}
