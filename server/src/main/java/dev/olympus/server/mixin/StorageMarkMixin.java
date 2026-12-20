package dev.olympus.server.mixin;

import dev.olympus.server.StorageMark;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Store a placement receipt with the block entity so that replacing the block
 * at a remembered position, even while the crew is offline, loses that receipt. */
@Mixin(BaseContainerBlockEntity.class)
abstract class StorageMarkMixin implements StorageMark {
    @Unique private long olympus$placement;
    @Unique private long olympus$revision;

    @Override public long olympus$placement() { return olympus$placement; }
    @Override public long olympus$revision() { return olympus$revision; }
    @Override public boolean olympus$present() { return !((BaseContainerBlockEntity) (Object) this).isRemoved(); }
    @Override public void olympus$placed(long id) { olympus$placement = id; }
    @Override public void olympus$revise() { if (olympus$placement != 0) olympus$revision++; }

    @Inject(method = "saveAdditional", at = @At("RETURN"))
    private void olympus$writeMark(ValueOutput out, CallbackInfo info) {
        if (olympus$placement == 0) return;
        out.putLong("olympus_placement", olympus$placement);
        out.putLong("olympus_revision", olympus$revision);
    }

    @Inject(method = "loadAdditional", at = @At("RETURN"))
    private void olympus$readMark(ValueInput in, CallbackInfo info) {
        olympus$placement = in.getLongOr("olympus_placement", 0);
        olympus$revision = in.getLongOr("olympus_revision", 0);
    }

    @Inject(method = "removeComponentsFromTag", at = @At("TAIL"))
    private void olympus$stripMark(ValueOutput out, CallbackInfo info) {
        out.discard("olympus_placement");
        out.discard("olympus_revision");
    }

    @Inject(method = "clearContent", at = @At("HEAD"))
    private void olympus$clear(CallbackInfo info) { olympus$revise(); }

    @Inject(method = "removeItemNoUpdate", at = @At("RETURN"))
    private void olympus$remove(int slot, CallbackInfoReturnable<ItemStack> info) {
        if (!info.getReturnValue().isEmpty()) olympus$revise();
    }
}
