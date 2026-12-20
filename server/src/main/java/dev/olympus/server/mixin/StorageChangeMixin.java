package dev.olympus.server.mixin;

import dev.olympus.server.StorageMark;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A dirty notification invalidates old menu evidence without observing any inventory. */
@Mixin(BlockEntity.class)
abstract class StorageChangeMixin {
    @Inject(method = "setChanged()V", at = @At("HEAD"))
    private void olympus$changed(CallbackInfo info) {
        if ((Object) this instanceof StorageMark mark) mark.olympus$revise();
    }
}
