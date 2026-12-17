package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.mojang.authlib.GameProfile;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.config.PrepareSpawnTask;
import net.minecraft.server.players.NameAndId;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** All operations, including spawn completion, run on the dedicated server thread. */
final class AgentManager {
    private record Login(PrepareSpawnTask task, int started) {}

    private final MinecraftServer server;
    private final Roster roster;
    private final Map<Agent, Login> pending = new LinkedHashMap<>();
    private final Map<Agent, EntityPlayerMPFake> active = new LinkedHashMap<>();
    private final Map<Agent, Follow> following = new LinkedHashMap<>();
    private boolean stopped;

    AgentManager(MinecraftServer server, Roster roster) {
        this.server = server;
        this.roster = roster;
    }

    boolean owns(EntityPlayerMPFake player) {
        return active.values().stream().anyMatch(candidate -> candidate == player);
    }

    String spawn(Agent agent) {
        if (stopped) throw new IllegalStateException("Olympus is stopped. Resume it first.");
        if (pending.containsKey(agent) || active.containsKey(agent)) {
            throw new IllegalStateException(agent.alias() + " is already active or joining");
        }
        Survival.checkSlot(server, agent);
        var task = new PrepareSpawnTask(server, new NameAndId(agent.id(), agent.profileName()));
        task.start(packet -> {});
        pending.put(agent, new Login(task, server.getTickCount()));
        return "Preparing " + agent.profileName() + " (" + agent.id() + ")";
    }

    private void advanceLogins() {
        // Allow at most one expensive join per tick, even after a burst of ten commands.
        var iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var agent = entry.getKey();
            var login = entry.getValue();
            AgentConnection connection = null;
            try {
                if (server.getTickCount() - login.started() > 1200) {
                    throw new IllegalStateException("Spawn timed out");
                }
                if (!login.task().tick()) continue;
                Survival.checkSlot(server, agent);
                var profile = new GameProfile(agent.id(), agent.profileName());
                connection = new AgentConnection();
                var joined = login.task().spawnPlayer(connection,
                        CommonListenerCookie.createInitial(profile, false));
                if (!Survival.allowed(agent, joined)) {
                    throw new IllegalStateException("Invalid survival profile or abilities");
                }
                joined.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
                active.put(agent, (EntityPlayerMPFake) joined);
                Olympus.LOG.info("event=joined agent={} uuid={}", agent.alias(), agent.id());
            } catch (RuntimeException e) {
                // A join hook may fail after vanilla inserted our player into the list.
                if (connection != null) connection.rollback(server);
                Olympus.LOG.error("event=login_failed agent={}", agent.alias(), e);
            }
            login.task().close();
            iterator.remove();
            break;
        }
    }

    void tick() {
        advanceLogins();
        var iterator = active.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var agent = entry.getKey();
            var player = entry.getValue();
            var current = server.getPlayerList().getPlayer(agent.id());
            if (current != player) {
                // A dimension change can replace the entity while retaining the same connection.
                if (current instanceof EntityPlayerMPFake replacement && current.connection == player.connection) {
                    player = replacement;
                    entry.setValue(player);
                } else {
                    following.remove(agent);
                    iterator.remove();
                    continue;
                }
            }
            if (!Survival.allowed(agent, player)) {
                following.remove(agent);
                iterator.remove();
                disconnect(player, "Survival validation failed");
            } else if (player.isDeadOrDying()) {
                following.remove(agent);
                Survival.inputs(player).stopAll();
                var listener = player.connection;
                listener.handleClientCommand(new ServerboundClientCommandPacket(
                        ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
                listener.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
                entry.setValue((EntityPlayerMPFake) listener.player);
                Olympus.LOG.info("event=respawned agent={}", agent.alias());
            } else if (stopped) {
                Survival.inputs(player).stopAll();
            } else if (following.containsKey(agent)) {
                var result = following.get(agent).tick(player);
                if (result != Follow.Result.WALKING && result != Follow.Result.NEARBY) {
                    following.remove(agent);
                    Olympus.LOG.info("event=follow_ended agent={} reason={}", agent.alias(), result);
                }
            }
        }
    }

    String follow(Agent agent, String name) {
        if (stopped) throw new IllegalStateException("Olympus is stopped. Resume it first.");
        var player = online(agent);
        if (!Survival.allowed(agent, player) || !player.isAlive()) {
            throw new IllegalStateException("Agent not ready for survival movement");
        }
        var task = new Follow(player, server.getPlayerList().getPlayerByName(name));
        Survival.inputs(player).stopAll();
        following.put(agent, task);
        return agent.alias() + " following " + task.name();
    }

    private EntityPlayerMPFake online(Agent agent) {
        var player = active.get(agent);
        if (player == null || server.getPlayerList().getPlayer(agent.id()) != player) {
            throw new IllegalStateException(agent.alias() + " is offline");
        }
        return player;
    }

    String stop(Agent agent) {
        if (pending.containsKey(agent)) return remove(agent);
        Survival.inputs(online(agent)).stopAll();
        following.remove(agent);
        return "Stopped " + agent.alias();
    }

    String remove(Agent agent) {
        var login = pending.remove(agent);
        if (login != null) {
            login.task().close();
            return "Cancelled join for " + agent.alias();
        }
        var player = online(agent);
        active.remove(agent);
        following.remove(agent);
        disconnect(player, "Removed by Olympus");
        return "Removed " + agent.profileName();
    }

    private static void disconnect(EntityPlayerMPFake player, String reason) {
        Survival.inputs(player).stopAll();
        player.connection.onDisconnect(new DisconnectionDetails(Component.literal(reason)));
    }

    String stop() {
        stopped = true;
        pending.values().forEach(login -> login.task().close());
        pending.clear();
        following.clear();
        active.values().forEach(player -> Survival.inputs(player).stopAll());
        return "Olympus stopped. Pending joins cancelled. Players remain in survival.";
    }

    String resume() {
        stopped = false;
        return "Olympus ready. Cancelled actions will not restart.";
    }

    String list() {
        return roster.members().stream().map(agent -> agent.alias() + " " + state(agent))
                .collect(Collectors.joining(", "));
    }

    private String state(Agent agent) {
        if (pending.containsKey(agent)) return "joining";
        if (!active.containsKey(agent)) return "offline";
        if (stopped) return "stopped";
        if (following.containsKey(agent)) return "following " + following.get(agent).name();
        return "idle";
    }

    String status() {
        return String.format(Locale.ROOT, "Olympus %s | active=%d joining=%d | server mean=%.2f ms/tick",
                stopped ? "stopped" : "ready", active.size(), pending.size(), server.getAverageTickTimeNanos() / 1e6);
    }
}
