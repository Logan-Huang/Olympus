package dev.olympus.server;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.FilterMask;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.chat.SignedMessageBody;
import net.minecraft.network.chat.SignedMessageLink;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.UserWhiteListEntry;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Somebody with a work permit who joins a disposable test server, says a line and reads the answer. Built like the player of the
 * game's own tests: a new made-up profile and a connection without a network. The chat goes the shipped way from the chat event on,
 * with the permit, the whitelist and the answer. Only the signature is a stand-in, because the game checks it before that event.
 */
final class TestOwner {
    private final MinecraftServer server;
    private final EmbeddedChannel channel;
    private final ServerPlayer player;
    private final List<String> heard = new ArrayList<>();

    /** They appear where the world spawns its players. */
    TestOwner(MinecraftServer server) {
        this.server = server;
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "test-owner"), false);
        player = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        channel = new EmbeddedChannel(connection);
        server.getPlayerList().getWhiteList().add(new UserWhiteListEntry(player.nameAndId()));
        try {
            // The permits are read from a file when the server starts.
            var permits = Olympus.class.getDeclaredField("workers");
            permits.setAccessible(true);
            permits.set(null, Set.of(player.getUUID()));
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
    }

    void say(String text) {
        var message = new PlayerChatMessage(SignedMessageLink.root(player.getUUID(), UUID.randomUUID()), new MessageSignature(new byte[256]),
                new SignedMessageBody(text, Instant.now(), 0, LastSeenMessages.EMPTY), null, FilterMask.PASS_THROUGH);
        ServerMessageEvents.CHAT_MESSAGE.invoker().onChatMessage(message, player, ChatType.bind(ChatType.CHAT, player));
    }

    /** Everything the server told them so far. */
    List<String> heard() {
        for (Object packet; (packet = channel.readOutbound()) != null; )
            if (packet instanceof ClientboundSystemChatPacket chat) heard.add(chat.content().getString());
        return List.copyOf(heard);
    }

    void leave() {
        heard();
        server.getPlayerList().remove(player);
    }
}
