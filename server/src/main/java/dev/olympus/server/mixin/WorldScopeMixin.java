package dev.olympus.server.mixin;

import dev.olympus.server.ChangeOrigin;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** What the world does by itself: falling sand, spreading fluid and fire, random ticks, mobs. Machines count apart. */
@Mixin(ServerLevel.class)
abstract class WorldScopeMixin {
    @Inject(method = "tickBlock", at = @At("HEAD"))
    private void olympus$block(BlockPos pos, Block block, CallbackInfo info) { ChangeOrigin.enter(ChangeOrigin.By.NATURE); }
    @Inject(method = "tickBlock", at = @At("RETURN"))
    private void olympus$blockEnd(BlockPos pos, Block block, CallbackInfo info) { ChangeOrigin.leave(); }

    @Inject(method = "tickFluid", at = @At("HEAD"))
    private void olympus$fluid(BlockPos pos, Fluid fluid, CallbackInfo info) { ChangeOrigin.enter(ChangeOrigin.By.NATURE); }
    @Inject(method = "tickFluid", at = @At("RETURN"))
    private void olympus$fluidEnd(BlockPos pos, Fluid fluid, CallbackInfo info) { ChangeOrigin.leave(); }

    @Inject(method = "tickChunk", at = @At("HEAD"))
    private void olympus$chunk(LevelChunk chunk, int speed, CallbackInfo info) { ChangeOrigin.enter(ChangeOrigin.By.NATURE); }
    @Inject(method = "tickChunk", at = @At("RETURN"))
    private void olympus$chunkEnd(LevelChunk chunk, int speed, CallbackInfo info) { ChangeOrigin.leave(); }

    @Inject(method = "tickNonPassenger", at = @At("HEAD"))
    private void olympus$entity(Entity entity, CallbackInfo info) {
        if (entity instanceof Player player) ChangeOrigin.enter(player);
        else ChangeOrigin.enter(ChangeOrigin.By.NATURE);
    }
    @Inject(method = "tickNonPassenger", at = @At("RETURN"))
    private void olympus$entityEnd(Entity entity, CallbackInfo info) { ChangeOrigin.leave(); }

    @Inject(method = "runBlockEvents", at = @At("HEAD"))
    private void olympus$events(CallbackInfo info) { ChangeOrigin.enter(ChangeOrigin.By.MACHINE); }
    @Inject(method = "runBlockEvents", at = @At("RETURN"))
    private void olympus$eventsEnd(CallbackInfo info) { ChangeOrigin.leave(); }
}
