package dev.olympus.server.mixin;

import carpet.helpers.EntityPlayerActionPack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Which movement keys a resident holds down at the moment. Read only. */
@Mixin(value = EntityPlayerActionPack.class, remap = false)
public interface HeldKeys {
    @Accessor("forward")
    float olympus$forward();

    @Accessor("strafing")
    float olympus$strafing();
}
