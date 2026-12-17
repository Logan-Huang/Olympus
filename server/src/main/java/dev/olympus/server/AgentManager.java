package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.config.PrepareSpawnTask;
import net.minecraft.server.players.NameAndId;

import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** All operations, including spawn completion, run on the dedicated server thread. */
final class AgentManager {
    private record Login(PrepareSpawnTask task, int started) {}

    private record Session(AgentConnection connection, EntityPlayerMPFake player) {
        Session replace(EntityPlayerMPFake replacement) {
            connection.acknowledgePosition(replacement);
            return new Session(connection, replacement);
        }
    }

    private final MinecraftServer server;
    private final Roster roster;
    private final Map<Agent, Login> pending = new LinkedHashMap<>();
    private final Map<Agent, Session> active = new LinkedHashMap<>();
    private final Tasks tasks = new Tasks();
    private final Reflexes reflexes = new Reflexes();
    private final Set<Agent> paused = new HashSet<>();
    private final ControllerLink controller;
    private boolean stopped;

    AgentManager(MinecraftServer server, Roster roster) {
        this.server = server;
        this.roster = roster;
        this.controller = ControllerLink.open(server);
    }

    boolean owns(EntityPlayerMPFake player) {
        return active.values().stream().anyMatch(candidate -> candidate.player() == player);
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
                connection.acknowledgePosition(joined);
                joined.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
                paused.remove(agent);
                active.put(agent, new Session(connection, (EntityPlayerMPFake) joined));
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
            var session = entry.getValue();
            var player = session.player();
            var current = server.getPlayerList().getPlayer(agent.id());
            if (current != player) {
                interrupt(agent, player);
                // A dimension change can replace the entity while retaining the same connection.
                if (current instanceof EntityPlayerMPFake replacement && current.connection == player.connection) {
                    player = replacement;
                    entry.setValue(session.replace(player));
                } else {
                    iterator.remove();
                    continue;
                }
            }
            if (!Survival.allowed(agent, player)) {
                interrupt(agent, player);
                iterator.remove();
                disconnect(player, "Survival validation failed");
            } else if (player.isDeadOrDying()) {
                var recovery = new Recovery(player);
                interrupt(agent, player);
                Survival.inputs(player).stopAll();
                var listener = player.connection;
                listener.handleClientCommand(new ServerboundClientCommandPacket(
                        ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
                var replacement = (EntityPlayerMPFake) listener.player;
                entry.setValue(session.replace(replacement));
                listener.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
                if (!stopped && !paused.contains(agent) && Survival.allowed(agent, replacement) && recovery.available(replacement)) {
                    tasks.start(agent, replacement, UUID.randomUUID(), recovery, ignored -> {});
                }
                Olympus.LOG.info("event=respawned agent={}", agent.alias());
            } else if (stopped || paused.contains(agent)) {
                Survival.inputs(player).stopAll();
            } else if (!reflexes.tick(agent, player, tasks)) {
                tasks.tick(agent, player);
            }
        }
    }

    private void interrupt(Agent agent, EntityPlayerMPFake player) {
        reflexes.stop(agent, player);
        tasks.cancel(agent, player);
    }

    void close() {
        stop();
        if (controller != null) controller.close();
    }

    String combat(Agent agent, boolean allowed) {
        reflexes.setCombat(agent, allowed);
        return agent.alias() + " melee defense " + (reflexes.combat(agent) ? "enabled" : "disabled");
    }

    String sleep(Agent agent, BlockPos bed) {
        return start(agent, tasks.sleep(bed));
    }

    String ask(Agent agent, ServerPlayer sender, String instruction) {
        if (sender != null && !Olympus.authorized(sender)) throw new IllegalStateException("Owner access required");
        var player = ready(agent);
        UUID requestId = UUID.randomUUID();
        var decision = new Consultation(tasks, controller, requestId, agent, player, sender, instruction);
        paused.remove(agent);
        reflexes.stop(agent, player);
        tasks.start(agent, player, requestId, decision, completion -> {
            decision.finished(completion);
            if (sender != null && server.getPlayerList().getPlayer(sender.getUUID()) == sender) {
                sender.sendSystemMessage(Component.literal(agent.alias() + " " + completion.status() + " " + completion.detail()));
            }
        });
        return agent.alias() + " received the instruction";
    }

    String follow(Agent agent, String name) {
        return start(agent, tasks.follow(online(agent), name));
    }

    String gather(Agent agent, int count, BlockPos target) {
        return start(agent, tasks.gather(count, target));
    }

    String place(Agent agent, String item, BlockPos pos) {
        return start(agent, tasks.place(item, pos));
    }

    String craft(Agent agent, String recipe, int times) {
        return start(agent, tasks.craft(recipe, times));
    }

    String smelt(Agent agent, String recipe, int times, BlockPos furnace) {
        return start(agent, tasks.smelt(recipe, times, furnace));
    }

    String transfer(Agent agent, String item, int count, boolean deposit, BlockPos chest) {
        return start(agent, tasks.transfer(item, count, deposit, chest));
    }

    private EntityPlayerMPFake ready(Agent agent) {
        if (stopped) throw new IllegalStateException("Olympus is stopped. Resume it first.");
        var player = online(agent);
        if (!Survival.allowed(agent, player) || !player.isAlive()) {
            throw new IllegalStateException("Agent not ready for survival work");
        }
        return player;
    }

    private String start(Agent agent, Skill skill) {
        var player = ready(agent);
        paused.remove(agent);
        reflexes.stop(agent, player);
        tasks.start(agent, player, UUID.randomUUID(), skill, ignored -> {});
        return agent.alias() + " " + skill.detail();
    }

    String inspect(Agent agent) {
        var player = online(agent);
        return String.format(Locale.ROOT, "%s %s | %.1f HP | food=%d | %s | %s", player.getGameProfile().name(),
                player.getUUID(), player.getHealth(), player.getFoodData().getFoodLevel(),
                player.blockPosition().toShortString(), state(agent).equals("idle") ? tasks.report(agent) : state(agent));
    }

    private EntityPlayerMPFake online(Agent agent) {
        var session = active.get(agent);
        var player = session == null ? null : session.player();
        if (player == null || server.getPlayerList().getPlayer(agent.id()) != player) {
            throw new IllegalStateException(agent.alias() + " is offline");
        }
        return player;
    }

    String stop(Agent agent) {
        if (pending.containsKey(agent)) return remove(agent);
        interrupt(agent, online(agent));
        paused.add(agent);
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
        interrupt(agent, player);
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
        active.forEach((agent, session) -> interrupt(agent, session.player()));
        return "Olympus stopped. Pending joins cancelled. Players remain in survival.";
    }

    String resume() {
        paused.clear();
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
        if (stopped || paused.contains(agent)) return "stopped";
        if (!reflexes.state(agent).isEmpty()) return reflexes.state(agent);
        return tasks.state(agent);
    }

    String status() {
        return String.format(Locale.ROOT, "Olympus %s | active=%d joining=%d | server mean=%.2f ms/tick | controller=%s",
                stopped ? "stopped" : "ready", active.size(), pending.size(), server.getAverageTickTimeNanos() / 1e6,
                controller == null ? "off" : controller.ready() ? "ready" : "connecting");
    }
}
