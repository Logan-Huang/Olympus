package dev.olympus.smoke.mixin;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.WayNotes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Leaves a note for the count of ways, in tests only. */
@Mixin(targets = {"dev.olympus.server.Walk", "dev.olympus.server.Trek", "dev.olympus.server.HouseWalk", "dev.olympus.server.RoundWalk",
        "dev.olympus.server.SchematicBuild$Follow", "dev.olympus.server.SchematicBuild$Hop"}, remap = false)
abstract class WalkNote {
    @Inject(method = "<init>*", at = @At("RETURN"))
    private void olympus$built(CallbackInfo made) { WayNotes.built(this); }

    @Inject(method = "tick", at = @At("HEAD"))
    private void olympus$begins(EntityPlayerMPFake p, CallbackInfoReturnable<?> result) { WayNotes.begins(this, p); }

    @Inject(method = "tick", at = @At("RETURN"))
    private void olympus$ends(EntityPlayerMPFake p, CallbackInfoReturnable<?> result) { WayNotes.ends(this, p, String.valueOf(result.getReturnValue())); }
}
