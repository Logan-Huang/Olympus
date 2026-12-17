package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Feedback never owns movement or menu inputs. A design is a preview and cannot start any work. */
final class Conversations implements AutoCloseable {
    private record Pending(Agent agent, UUID id, UUID owner, boolean desktop, String purpose,
                           ControllerLink.Ticket ticket, long start, long revision) {}

    private final MinecraftServer server;
    private final ControllerLink link;
    private final BlueprintLibrary library;
    private final Inbox inbox;
    private final java.util.function.Supplier<List<Consultation.Teammate>> team;
    private final Map<Agent, Pending> pending = new LinkedHashMap<>();

    Conversations(MinecraftServer server, ControllerLink link, BlueprintLibrary library,
                  java.util.function.Supplier<List<Consultation.Teammate>> team) {
        this.team = team;
        this.server = server;
        this.link = link;
        this.library = library;
        inbox = link == null ? null : new Inbox(link.world(), Path.of("olympus-inbox.json"));
    }

    String desktop(Agent agent, EntityPlayerMPFake player, String data, boolean blocked) {
        if (link == null) throw new IllegalStateException("Controller required");
        var message = Inbox.decode(data, link.world());
        inbox.reserve(message, agent);
        try {
            if (blocked && message.purpose().equals("design")) throw new IllegalStateException("Finish the current project first");
            request(agent, player, null, message, true);
        } catch (IllegalStateException | IllegalArgumentException refused) {
            inbox.publish(message.nonce(), agent, message.purpose(), "failed", refused.getMessage(), "server", 0);
        }
        return "Private request received";
    }

    String ask(Agent agent, EntityPlayerMPFake player, ServerPlayer sender, String purpose, String body) {
        if (sender != null && !Olympus.authorized(sender)) throw new IllegalStateException("Owner access required");
        request(agent, player, sender, new Inbox.Message(UUID.randomUUID(), purpose, Inbox.validate(body)), false);
        return agent.alias() + " is considering your " + (purpose.equals("design") ? "design" : "message");
    }

    private void request(Agent agent, EntityPlayerMPFake player, ServerPlayer sender, Inbox.Message message,
                         boolean desktop) {
        if (link == null || !link.ready()) throw new IllegalStateException("Controller unavailable");
        if (player == null || !player.isAlive() || !Survival.allowed(agent, player)) {
            throw new IllegalStateException("This agent is offline or paused");
        }
        if (pending.containsKey(agent)) throw new IllegalStateException("Still answering a previous request");
        boolean design = message.purpose().equals("design");
        if (design && (library.loading() || pending.values().stream().anyMatch(p -> p.purpose().equals("design")))) {
            throw new IllegalStateException("Another preview is in progress");
        }
        UUID owner = sender == null ? Consultation.CONSOLE : sender.getUUID();
        UUID id = message.nonce();
        var view = Consultation.observe(link.world(), agent, player,
                design ? List.of("design", "wait") : List.of("speak", "wait"));
        if (!design) view = view.withTeam(team.get());
        var request = new Consultation.Request(id, owner, sender == null ? null : sender.getGameProfile().name(),
                message.body(), view);
        var ticket = link.request(id, agent.id(), design ? "architecture" : "dialogue", request);
        pending.put(agent, new Pending(agent, id, owner, desktop, message.purpose(), ticket, System.nanoTime(), library.revision()));
    }

    void tick() {
        var it = pending.values().iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            var reply = p.ticket().reply();
            boolean expired = System.nanoTime() - p.start() > 45_000_000_000L;
            boolean connected = link.connected(p.ticket());
            if (connected && !expired && reply == null) continue;
            it.remove();
            if (!connected || expired) {
                finish(p, "failed", expired ? "Response timed out" : "Controller disconnected", "server");
            } else if (!(reply instanceof Protocol.Proposal result)) {
                finish(p, "failed", "Controller declined the request", "server");
            } else if (!p.owner().equals(Consultation.CONSOLE) && !Olympus.authorized(server.getPlayerList().getPlayer(p.owner()))) {
                finish(p, "cancelled", "Owner unavailable", "server");
            } else {
                resolve(p, result);
            }
        }
    }

    private void resolve(Pending p, Protocol.Proposal proposal) {
        var action = proposal.action();
        if (p.purpose().equals("talk") && action instanceof Protocol.Speech speech) {
            finish(p, "succeeded", speech.text(), proposal.source());
            return;
        }
        if (p.purpose().equals("design") && action instanceof Protocol.Design design) {
            if (library.revision() != p.revision()) {
                finish(p, "cancelled", "The selection changed while designing", "server");
                return;
            }
            try {
                library.house(design.style(), design.width(), design.depth(), design.wood(), design.turns());
                finish(p, "succeeded", "Preview ready for a " + design.width() + " × " + design.depth()
                        + " " + design.style() + " house in " + design.wood().replace('_', ' ')
                        + (design.turns() == -1 ? " with terrain-based orientation." : ".")
                        + " Review it in Projects before building.", proposal.source());
                return;
            } catch (IllegalArgumentException | IllegalStateException rejected) {
                finish(p, "failed", "Design outside the buildable range", "server");
                return;
            }
        }
        finish(p, "failed", "No supported response available", proposal.source());
    }

    boolean pending(Agent agent) { return pending.containsKey(agent); }

    boolean cancel(Agent agent) {
        var p = pending.remove(agent);
        if (p == null) return false;
        finish(p, "cancelled", "Request cancelled", "server");
        return true;
    }

    private void finish(Pending p, String status, String text, String source) {
        long elapsed = (System.nanoTime() - p.start()) / 1_000_000L;
        p.ticket().finish(new Tasks.Completion(p.id(), p.agent(), status, "Private " + p.purpose() + " " + status));
        Olympus.LOG.info("event=reply agent={} kind={} status={} source={} elapsedMs={}",
                p.agent().alias(), p.purpose(), status, source, elapsed);
        if (p.desktop()) {
            inbox.publish(p.id(), p.agent(), p.purpose(), status, text, source, elapsed);
        } else {
            var line = "[" + p.agent().profileName() + "] " + text;
            if (p.owner().equals(Consultation.CONSOLE)) Olympus.LOG.info("{}", line);
            else {
                var recipient = server.getPlayerList().getPlayer(p.owner());
                if (Olympus.authorized(recipient)) recipient.sendSystemMessage(Component.literal(line));
            }
        }
    }

    @Override public void close() {
        for (var agent : List.copyOf(pending.keySet())) cancel(agent);
        if (inbox != null) inbox.close();
    }
}
