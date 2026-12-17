package dev.olympus.server.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.authlib.GameProfile;
import dev.olympus.server.AgentConnection;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.server.network.config.PrepareSpawnTask$Ready")
abstract class SpawnMixin {
    // Preserve the vanilla spawn finder, chunk preparation, save load and join packet sequence.
    @WrapOperation(method = "spawn", at = @At(value = "NEW", target = "net/minecraft/server/level/ServerPlayer"))
    private ServerPlayer olympus$construct(MinecraftServer server, ServerLevel level, GameProfile profile,
            ClientInformation info, Operation<ServerPlayer> original, @Local(argsOnly = true) Connection connection) {
        if (connection instanceof AgentConnection agent) {
            return agent.create(server, level, profile, info);
        }
        return original.call(server, level, profile, info);
    }
}
