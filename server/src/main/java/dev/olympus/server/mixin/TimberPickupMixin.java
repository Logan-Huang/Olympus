package dev.olympus.server.mixin;

import dev.olympus.server.TimberPickup;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla calls this after the inventory transfer and pickup statistic. */
@Mixin(ServerPlayer.class)
abstract class TimberPickupMixin implements TimberPickup.Holder {
    @Unique private TimberPickup olympus$timber;

    @Override public TimberPickup olympus$timberPickup() { return olympus$timber; }
    @Override public void olympus$timberPickup(TimberPickup attempt) { olympus$timber = attempt; }

    @Inject(method = "onItemPickup", at = @At("RETURN"))
    private void olympus$confirmTimber(ItemEntity item, CallbackInfo callback) {
        if (olympus$timber != null && !item.isAlive()) olympus$timber.pickedUp(item.getUUID());
    }
}
