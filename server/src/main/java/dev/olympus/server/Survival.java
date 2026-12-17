package dev.olympus.server;

import carpet.fakes.ServerPlayerInterface;
import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.GameType;

final class Survival {
    private Survival() {}

    static void checkSlot(MinecraftServer server, Agent agent) {
        var players = server.getPlayerList();
        if (!server.usesAuthentication() || server.isHardcore() || server.getDefaultGameType() != GameType.SURVIVAL) {
            throw new IllegalStateException("Olympus requires online-mode and ordinary survival");
        }
        if (players.getPlayer(agent.id()) != null || players.getPlayerByName(agent.profileName()) != null
                || EntityPlayerMPFake.isSpawningPlayer(agent.profileName())) {
            throw new IllegalStateException("Player identity already in use");
        }
        if (players.isOp(new NameAndId(agent.id(), agent.profileName()))) {
            throw new IllegalStateException("An Olympus profile must never be an operator");
        }
        if (players.getPlayerCount() >= players.getMaxPlayers()) {
            throw new IllegalStateException("Server full");
        }
    }

    static boolean allowed(Agent agent, ServerPlayer player) {
        var abilities = player.getAbilities();
        return player instanceof EntityPlayerMPFake fake && !fake.isAShadow
                && agent.id().equals(player.getUUID()) && agent.profileName().equals(player.getGameProfile().name())
                && player.gameMode() == GameType.SURVIVAL
                && !abilities.flying && !abilities.mayfly && !abilities.instabuild && !abilities.invulnerable
                && !player.level().getServer().getPlayerList().isOp(player.nameAndId());
    }

    static EntityPlayerActionPack inputs(EntityPlayerMPFake player) {
        return ((ServerPlayerInterface) player).getActionPack();
    }
}
