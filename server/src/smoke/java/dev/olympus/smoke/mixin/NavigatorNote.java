package dev.olympus.smoke.mixin;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.WayNotes;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Deque;

/** What the walk asked of the feet in this tick, in tests only. */
@Mixin(targets = "dev.olympus.server.Navigator", remap = false)
abstract class NavigatorNote {
    @Inject(method = "tick(Lcarpet/patches/EntityPlayerMPFake;Lnet/minecraft/world/phys/Vec3;DZZ)Ldev/olympus/server/Navigator$Result;", at = @At("HEAD"))
    private void olympus$steers(EntityPlayerMPFake p, Vec3 goal, double radius, boolean emergency, boolean run, CallbackInfoReturnable<?> result) {
        WayNotes.steers(this, p, goal, radius, emergency, run);
    }

    @Inject(method = "along", at = @At("HEAD"))
    private void olympus$along(EntityPlayerMPFake p, Deque<?> way, boolean more, CallbackInfoReturnable<?> result) {
        WayNotes.along(this, p, way);
    }

    @Inject(method = "openLane", at = @At("RETURN"))
    private void olympus$lane(EntityPlayerMPFake p, Vec3 delta, double radius, CallbackInfoReturnable<Boolean> open) {
        if (open.getReturnValueZ()) WayNotes.lane(this, p);
    }
}
