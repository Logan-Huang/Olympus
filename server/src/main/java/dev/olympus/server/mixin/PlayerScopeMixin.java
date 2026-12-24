package dev.olympus.server.mixin;

import dev.olympus.server.ChangeOrigin;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** What a player breaks, places or uses, and everything that drops from it in the same moment, is that player's doing. */
@Mixin(ServerPlayerGameMode.class)
abstract class PlayerScopeMixin {
    @Shadow @Final protected ServerPlayer player;

    @Inject(method = "destroyBlock", at = @At("HEAD"))
    private void olympus$break(BlockPos pos, CallbackInfoReturnable<Boolean> info) { ChangeOrigin.enter(player); }
    @Inject(method = "destroyBlock", at = @At("RETURN"))
    private void olympus$breakEnd(BlockPos pos, CallbackInfoReturnable<Boolean> info) { ChangeOrigin.leave(); }

    @Inject(method = "useItemOn", at = @At("HEAD"))
    private void olympus$click(ServerPlayer user, Level level, ItemStack stack, InteractionHand hand, BlockHitResult hit,
                               CallbackInfoReturnable<InteractionResult> info) { ChangeOrigin.enter(player); }
    @Inject(method = "useItemOn", at = @At("RETURN"))
    private void olympus$clickEnd(ServerPlayer user, Level level, ItemStack stack, InteractionHand hand, BlockHitResult hit,
                                  CallbackInfoReturnable<InteractionResult> info) { ChangeOrigin.leave(); }

    @Inject(method = "useItem", at = @At("HEAD"))
    private void olympus$use(ServerPlayer user, Level level, ItemStack stack, InteractionHand hand,
                             CallbackInfoReturnable<InteractionResult> info) { ChangeOrigin.enter(player); }
    @Inject(method = "useItem", at = @At("RETURN"))
    private void olympus$useEnd(ServerPlayer user, Level level, ItemStack stack, InteractionHand hand,
                                CallbackInfoReturnable<InteractionResult> info) { ChangeOrigin.leave(); }
}
