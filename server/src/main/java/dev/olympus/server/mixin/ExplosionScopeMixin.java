package dev.olympus.server.mixin;

import dev.olympus.server.ChangeOrigin;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every explosion, whatever set it off, with the doors, torches and carpets that drop in the same moment. */
@Mixin(ServerExplosion.class)
abstract class ExplosionScopeMixin {
    @Inject(method = "explode", at = @At("HEAD"))
    private void olympus$blast(CallbackInfoReturnable<Integer> info) { ChangeOrigin.enter(ChangeOrigin.By.BLAST); }
    @Inject(method = "explode", at = @At("RETURN"))
    private void olympus$blastEnd(CallbackInfoReturnable<Integer> info) { ChangeOrigin.leave(); }
}
