package dev.olympus.smoke.mixin;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.WayNotes;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Whether the planned way wanted a run in this tick, and whether the view allowed it, in tests only. */
@Mixin(targets = "dev.olympus.server.YardPace", remap = false)
abstract class PressNote {
    @Inject(method = "press", at = @At("RETURN"))
    private static void olympus$press(EntityPlayerMPFake p, Vec3 gap, @Coerce Object push, boolean run, CallbackInfoReturnable<Boolean> runs) {
        WayNotes.pressed(p, run, runs.getReturnValueZ());
    }
}
