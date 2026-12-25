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
    private record Pending(Agent agent, UUID id, UUID owner, boolean desktop, boolean playerChat, String purpose,
                           ControllerLink.Ticket ticket, long start, long revision, boolean draft, UUID chat,
                           AstraHouse.Survey survey) {}

    private static final int DRAFTS = 2;
    private final java.util.function.BiFunction<Agent, String, String> workReport;
    private final MinecraftServer server;
    private final ControllerLink link;
    private final BlueprintLibrary library;
    private final StudioPalette palette;
    private final LiveSnapshot live;
    private record PreviewRequest(UUID requestId, UUID ownerId, String ownerName, String instruction,
                                  Consultation.Observation observation, boolean preview, AstraHouse.Survey house) {}
    private record StudioSlot(UUID worldId, UUID agentId, String alias, boolean studioOnly) {}
    private record StudioRequest<T>(UUID requestId, UUID ownerId, String ownerName, String instruction,
                                    T observation, StudioPalette.Choices palette, List<MaterialAccess.Line> offer) {}
    private final Inbox inbox;
    private final ChatTriage triage;
    private final java.util.function.Supplier<List<Consultation.Teammate>> team;
    private final Map<Agent, Pending> pending = new LinkedHashMap<>();
    private TechnicalDesk technical;

    /** The owner's technical-build desk. A model reply only selects a validated design code for it. */
    void technical(TechnicalDesk desk) { technical = desk; }

    Conversations(MinecraftServer server, ControllerLink link, BlueprintLibrary library,
                  java.util.function.Supplier<List<Consultation.Teammate>> team,
                  java.util.function.BiFunction<Agent, String, String> workReport, LiveSnapshot live) {
        this.live = live;
        this.palette = live.palette();
        this.workReport = workReport;
        this.team = team;
        this.server = server;
        this.link = link;
        this.library = library;
        inbox = link == null ? null : new Inbox(link.world(), Path.of("olympus-inbox.json"));
        // The controller grants this only with a usable local model. See ADR 0023.
        triage = new ChatTriage(link == null ? null : link.world(),
                link != null && "1".equals(System.getenv("OLYMPUS_CHAT_TRIAGE")),
                link == null ? message -> false : link::unanswered, System::currentTimeMillis, Olympus.LOG::warn);
    }

    ChatTriage triage() { return triage; }

    String desktop(Agent agent, EntityPlayerMPFake player, String data, boolean blocked, boolean paused) {
        if (link == null) throw new IllegalStateException("Controller required");
        var message = Inbox.decode(data, link.world());
        inbox.reserve(message, agent);
        try {
            if (paused) throw new IllegalStateException("Olympus or this agent is paused");
            if (blocked && message.purpose().equals("design") && !message.studioDraft())
                throw new IllegalStateException("Finish the current project first");
            request(agent, player, null, message, true, false);
        } catch (IllegalStateException | IllegalArgumentException refused) {
            inbox.publish(message.nonce(), agent, message.purpose(), "failed", refused.getMessage(), "server", 0);
        }
        return "Private request received";
    }

    boolean directReply(String body) {
        return PlayerChat.directReply(body, triage.enabled() && link != null && link.ready());
    }

    String ask(Agent agent, EntityPlayerMPFake player, ServerPlayer sender, String purpose, String body) {
        if (sender != null && !Olympus.authorized(sender)) throw new IllegalStateException("Owner access required");
        request(agent, player, sender, new Inbox.Message(UUID.randomUUID(), purpose, Inbox.validate(body)), false, false);
        return purpose.equals("talk") && directReply(body) ? "" : agent.alias() + " is considering your " + (purpose.equals("design") ? "design" : "message");
    }

    String playerChat(Agent agent, EntityPlayerMPFake player, ServerPlayer sender, String body) {
        if (!Olympus.canChat(sender)) throw new IllegalStateException("Player unavailable");
        request(agent, player, sender, new Inbox.Message(UUID.randomUUID(), "talk", Inbox.validate(body)), false, true);
        return directReply(body) ? "" : agent.alias() + " is typing…";
    }

    private void request(Agent agent, EntityPlayerMPFake player, ServerPlayer sender, Inbox.Message message,
                         boolean desktop, boolean playerChat) {
        // An offline Studio slot identifies the launch grant. It has no gameplay observation or powers.
        boolean studioOnly = desktop && player == null && message.studio();
        if (!studioOnly && (player == null || !player.isAlive() || !Survival.allowed(agent, player))) {
            throw new IllegalStateException("This agent is offline or paused");
        }
        if (message.purpose().equals("talk") && directReply(message.body())) {
            String text = playerChat && StockQuestion.parse(message.body()) != null
                    ? "Only the owner can ask for the shared storage records." : workReport.apply(agent, message.body());
            if (desktop) inbox.publish(message.nonce(), agent, "talk", "succeeded", text, "server", 0);
            else if (sender != null) later(agent, sender, "[" + agent.profileName() + "] " + text);
            else Olympus.LOG.info("agent={} report={}", agent.alias(), text);
            if (!desktop && sender != null) triage.answered();
            return;
        }
        if (link == null || !link.ready()) throw new IllegalStateException("Controller unavailable");
        if (pending.containsKey(agent)) throw new IllegalStateException("Still answering a previous request");
        boolean design = message.purpose().equals("design");
        long designs = pending.values().stream().filter(p -> p.purpose().equals("design")).count();
        long drafts = pending.values().stream().filter(Pending::draft).count();
        // Drafts touch nothing in the world, so two sections of a megabase may be drawn side by side.
        boolean sideBySide = desktop && message.studioDraft() && designs == drafts && drafts < DRAFTS;
        if (design && !sideBySide && (library.loading() || designs > 0)) {
            throw new IllegalStateException("Another preview is in progress");
        }
        UUID owner = sender == null ? Consultation.CONSOLE : sender.getUUID();
        UUID id = message.nonce();
        String ownerName = sender == null ? null : sender.getGameProfile().name();
        AstraHouse.Survey survey = null;
        // What the civilization knows, can get and holds. No finder, place or time goes with it.
        var access = message.studioDraft() ? live.access.current() : null;
        var offer = access == null ? null : access.offer(true);
        Object request;
        if (studioOnly) {
            var slot = new StudioSlot(link.world(), agent.id(), agent.alias(), true);
            request = new StudioRequest<>(id, owner, null, message.body(), slot, palette.choices(), offer);
        } else {
            var view = Consultation.observe(link.world(), agent, player,
                    design ? List.of("design", "wait") : List.of("speak", "wait"));
            if (!design) view = view.withTeam(team.get());
            if (design && AstraHouse.ENABLED && !message.studioDraft()) {
                if (!AstraHouse.waitingForGrant() && player.level() == server.overworld())
                    survey = AstraHouse.survey(live, player.blockPosition(), List.of(player), 0, false);
                request = new PreviewRequest(id, owner, ownerName, message.body(), view, true, survey);
            } else request = design && message.body().startsWith("Studio ")
                    ? new StudioRequest<>(id,owner,ownerName,message.body(),view,palette.choices(),offer)
                    : new Consultation.Request(id,owner,ownerName,message.body(),view);
        }
        var ticket = link.request(id, agent.id(), playerChat ? "playerChat" : design ? "architecture" : "dialogue", request);
        pending.put(agent, new Pending(agent, id, owner, desktop, playerChat, message.purpose(), ticket,
                System.nanoTime(), library.revision(), desktop && message.studioDraft(),
                desktop || sender == null ? null : triage.attach(), survey));
    }

    private record Reply(ServerPlayer recipient, String line, int due) {}
    private final java.util.ArrayDeque<Reply> outbox = new java.util.ArrayDeque<>();

    /** A person needs a moment to read and answer. Hold a quick reply for the agent's own reaction time. */
    private void later(Agent agent, ServerPlayer recipient, String line) {
        if (outbox.size() >= 64) outbox.removeFirst();
        outbox.addLast(new Reply(recipient, line, server.getTickCount() + Persona.of(agent).reaction()));
    }

    void tick() {
        while (!outbox.isEmpty() && outbox.peekFirst().due() <= server.getTickCount()) {
            var reply = outbox.removeFirst();
            if (!reply.recipient().hasDisconnected()) reply.recipient().sendSystemMessage(Component.literal(reply.line()));
        }
        triage.tick();
        var it = pending.values().iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            var reply = p.ticket().reply();
            long timeout = p.draft() ? AstraHouse.STUDIO_TIMEOUT_NS
                    : p.survey() != null ? AstraHouse.DRAWING_TIMEOUT_NS : 45_000_000_000L;
            boolean expired = System.nanoTime() - p.start() > timeout;
            boolean connected = link.connected(p.ticket());
            if (connected && !expired && reply == null) continue;
            it.remove();
            if (!connected || expired) {
                finish(p, "failed", expired ? "Response timed out" : "Controller disconnected", "server");
            } else if (!(reply instanceof Protocol.Proposal result)) {
                finish(p, "failed", "Controller declined the request", "server");
            } else if (!p.owner().equals(Consultation.CONSOLE) && !permitted(p, server.getPlayerList().getPlayer(p.owner()))) {
                finish(p, "cancelled", "Owner unavailable", "server");
            } else {
                resolve(p, result);
            }
        }
    }

    private static boolean permitted(Pending p, ServerPlayer recipient) {
        return p.playerChat() ? Olympus.canChat(recipient) : Olympus.authorized(recipient);
    }

    private void resolve(Pending p, Protocol.Proposal proposal) {
        if (!proposal.requestId().equals(p.id()) || !proposal.agentId().equals(p.agent().id())
                || !proposal.worldId().equals(link.world())) {
            finish(p, "failed", "Response did not match the current request", "server");
            return;
        }
        var action = proposal.action();
        if (p.purpose().equals("talk") && action instanceof Protocol.Speech speech) {
            finish(p, "succeeded", speech.text(), proposal.source());
            return;
        }
        if (p.purpose().equals("design") && action instanceof Protocol.Refused refused) {
            finish(p, "failed", refused.detail(), proposal.source());
            return;
        }
        if (p.draft() && action instanceof MasterPlan plan && proposal.source().equals("chatgpt")) {
            finish(p, "succeeded", plan.receipt(), proposal.source());
            return;
        }
        if (p.purpose().equals("design") && action instanceof Protocol.Drawing drawing
                && proposal.source().equals("chatgpt")) {
            if (p.draft()) finish(p, "succeeded", drawing.receipt(), proposal.source());
            else if (p.survey() == null || library.revision() != p.revision() || library.loading())
                finish(p, "cancelled", "The survey or preview changed while designing", "server");
            else {
                library.recipes(SchematicRecipes.capture(server));
                library.drawing(drawing, p.survey());
                finish(p, "succeeded", "Astra returned a new drawing. Check Projects for the survival review.", proposal.source());
            }
            return;
        }
        if (p.purpose().equals("design") && action instanceof Protocol.Design design && design.plot() == null) {
            if (AstraHouse.ENABLED) {
                finish(p, "failed", "A full Astra drawing is required. Try Generate house in Design studio.", "server");
                return;
            }
            if (p.draft() && design.studio() == null) {
                finish(p, "failed", "Expected a Studio draft", "server");
                return;
            }
            if (!p.draft() && design.concept() != null) {
                finish(p, "failed", "Concepts are Design studio drafts only", "server");
                return;
            }
            if (!p.draft() && library.revision() != p.revision()) {
                finish(p, "cancelled", "The selection changed while designing", "server");
                return;
            }
            try {
                // Draft authority is fixed when the desktop sends the request. Even if construction
                // finishes during inference, the response can never take over the next job.
                var finish = design.finish();
                if (!palette.choices().allows(finish)) throw new IllegalArgumentException("Unknown material");
                var decor = design.studio();
                var receipt = decor == null ? null : Protocol.studioReceipt(design, p.draft());
                if (!p.draft()) library.house(design.style(), design.width(), design.depth(), design.wood(),
                        design.turns(), design.roof(), finish, design.studio());
                if (receipt != null) {
                    finish(p, "succeeded", receipt, proposal.source());
                    return;
                }
                finish(p, "succeeded", "Preview ready for a " + design.width() + " × " + design.depth()
                        + " " + design.style() + " house in " + design.wood().replace('_', ' ')
                        + (design.roof() == null ? "" : " with a " + design.roof().replace('_', ' ') + " roof")
                        + (design.turns() == -1 ? " with terrain-based orientation." : ".")
                        + " Review it in Projects before building.", proposal.source());
                return;
            } catch (IllegalArgumentException | IllegalStateException rejected) {
                finish(p, "failed", "Design outside the buildable range", "server");
                return;
            }
        }
        if (p.purpose().equals("design") && !p.draft() && technical != null && action instanceof Protocol.Technical build) {
            try {
                finish(p, "succeeded", technical.preview(server, build.build()), proposal.source());
            } catch (IllegalArgumentException | IllegalStateException rejected) {
                finish(p, "failed", "Technical build unavailable: " + rejected.getMessage(), "server");
            }
            return;
        }
        if (p.draft() || p.survey() != null) {
            finish(p, "failed", "Astra did not return a valid house drawing. Check AI providers and try a simpler brief.", proposal.source());
        } else finish(p, "failed", "No supported response available", proposal.source());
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
        // A player-chat fallback is the fixed "can't answer" line, not a reply.
        boolean replied = status.equals("succeeded") && !(p.playerChat() && source.equals("fallback"));
        triage.settle(p.chat(), replied,
                status.equals("cancelled") ? "cancelled" : status.equals("succeeded") ? "fallback" : "no_reply");
        if (p.desktop()) {
            inbox.publish(p.id(), p.agent(), p.purpose(), status, text, source, elapsed);
        } else {
            var line = "[" + p.agent().profileName() + "] " + text;
            if (p.owner().equals(Consultation.CONSOLE)) Olympus.LOG.info("{}", line);
            else {
                var recipient = server.getPlayerList().getPlayer(p.owner());
                if (permitted(p, recipient)) recipient.sendSystemMessage(Component.literal(line));
            }
        }
    }

    int cancelAll() {
        int count = pending.size();
        for (var agent : List.copyOf(pending.keySet())) cancel(agent);
        return count;
    }

    @Override public void close() {
        cancelAll();
        if (inbox != null) inbox.close();
    }
}
