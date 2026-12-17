package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import carpet.patches.FakeClientConnection;
import com.mojang.authlib.GameProfile;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;

/** In-process marker. A network login can never select the simulated player factory. */
public final class AgentConnection extends FakeClientConnection {
    private EntityPlayerMPFake created;

    private Integer positionId;

    @Override
    public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        if (packet instanceof ClientboundPlayerPositionPacket position) positionId = position.id();
    }

    // Only acknowledge pending server-issued positions, including login, respawn and leaving a bed.
    void acknowledgePosition(ServerPlayer player) {
        if (positionId == null) return;
        // In-process joins can finish before the listener's first tick has recorded its baseline.
        player.connection.resetPosition();
        player.connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(
                positionId, player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()));
        positionId = null;
    }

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
