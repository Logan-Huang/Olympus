package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import carpet.patches.FakeClientConnection;
import com.mojang.authlib.GameProfile;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;

/** In-process marker. A network login can never select the simulated player factory. */
public final class AgentConnection extends FakeClientConnection {
    private EntityPlayerMPFake created;

    AgentConnection() {
        super(PacketFlow.SERVERBOUND);
    }

    public EntityPlayerMPFake create(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation info) {
        created = EntityPlayerMPFake.respawnFake(server, level, profile, info);
        return created;
    }

    void rollback(MinecraftServer server) {
        if (created != null && created.connection != null && server.getPlayerList().getPlayer(created.getUUID()) == created) {
            created.connection.onDisconnect(new DisconnectionDetails(Component.literal("Olympus login failed")));
        }
    }
}
