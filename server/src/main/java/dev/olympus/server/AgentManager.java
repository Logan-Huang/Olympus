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
    final Performance performance = Performance.fromEnvironment();
    private final Map<Agent, Login> pending = new LinkedHashMap<>();
    private final Map<Agent, Session> active = new LinkedHashMap<>();
    private final Tasks tasks;
    private final Initiative initiative;
    private final ProjectJournal journal;
    private final LiveSnapshot live;
    private final Reflexes reflexes = new Reflexes();
    private final Maintenance maintenance = new Maintenance();
    private final Set<Agent> paused = new HashSet<>();
    private final ControllerLink controller;
    private final Conversations conversations;
    private final PeerCouncil peers;
    private final BlueprintLibrary library = new BlueprintLibrary(
            net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
    private BaseProject project;
    private boolean stopped;
    private boolean planningEnabled = true;

    AgentManager(MinecraftServer server, Roster roster) {
        this.server = server;
        this.roster = roster;
        this.journal = new ProjectJournal(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("olympus-project.json"));
        this.controller = ControllerLink.open(server);
        this.conversations = new Conversations(server, controller, library, this::team);
        this.initiative = new Initiative(server);
        this.live = new LiveSnapshot(server, roster, initiative, performance, journal.settlement());
        this.tasks = new Tasks(live, controller, journal);
        this.peers = new PeerCouncil(server, live, initiative, tasks, controller);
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
        String loaded = library.poll();
        if (loaded != null) {
            Olympus.LOG.info("event=preview result={}", loaded);
            live.event(null, loaded, library.selection() == null ? "rejected" : "preview");
        }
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
            session.connection().acknowledgePosition(player);
            if (!Survival.allowed(agent, player)) {
                interrupt(agent, player);
                iterator.remove();
                disconnect(player, "Survival validation failed");
            } else if (player.isDeadOrDying()) {
                if (controller != null) controller.experience(agent, UUID.randomUUID(), "survival", "died",
                        "Died and requested respawn", player.level().dimension().identifier().toString(),
                        player.blockPosition(), java.util.List.of());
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
        conversations.tick();
        if (server.getTickCount() % 20 == 0) {
            var runtime = Runtime.getRuntime();
            performance.sample(server.getAverageTickTimeNanos() / 1e6,
                    (runtime.totalMemory() - runtime.freeMemory()) / (double) runtime.maxMemory());
        }
        if (!stopped && server.getTickCount() % performance.active().decisionInterval() == 0) {
            try {
                if (planningEnabled && (project == null || !project.active()) && server.getTickCount() % 20 == 0) {
                    peers.round(active.keySet().stream().filter(a -> !paused.contains(a) && initiative.independent(a)
                            && !tasks.busy(a) && reflexes.state(a).isEmpty() && !conversations.pending(a)).toList(),
                            this::online, journal.latest());
                }
                plan();
            } catch (RuntimeException failure) {
                // Suspend new decisions on unexpected errors. Ongoing skills still tick normally.
                planningEnabled = false;
                Olympus.LOG.error("event=planning_suspended", failure);
                live.event(null, "Automatic decisions suspended after an error", "failed");
            }
        }
        live.tick(stopped, tasks.activeCount(), tasks.storage(), controller, agent -> active.containsKey(agent) ? active.get(agent).player() : null,
                this::state, reflexes::combat, () -> library.selection() != null ? library.selection().snapshot()
                        : project == null ? journal.restored() : project.snapshot());
    }

    private void interrupt(Agent agent, EntityPlayerMPFake player) {
        peers.forget(agent);
        conversations.cancel(agent);
        reflexes.stop(agent, player);
        tasks.cancel(agent, player);
    }

    void close() {
        stop();
        conversations.close();
        if (controller != null) controller.close();
        library.close();
        journal.close();
        live.close();
        initiative.close();
    }

    private void plan() {
        if (!planningEnabled) return;
        int tick = server.getTickCount();
        var idle = active.keySet().stream().filter(a -> !paused.contains(a) && !tasks.busy(a)
                && reflexes.state(a).isEmpty() && initiative.due(a, tick)
                && active.get(a).player().isAlive() && active.get(a).player().onGround()
                && !Protection.blocked(active.get(a).player().level(), active.get(a).player().blockPosition())).toList();
        if (idle.isEmpty()) return;
        var crew = idle.stream().filter(a -> initiative.mode(a).equals("civilization")).limit(3).toList();
        var settlement = journal.settlement();
        if (settlement.pending() > 0 && (project == null || !project.active()) && library.status() == null
                && !library.loading() && crew.size() == 3) {
            try {
                var plan = settlement.next();
                startProject(crew.get(0), crew.get(1), crew.get(2), null, plan);
                settlement.assigned();
                live.event(null, "Settlement crew selected " + plan.name(), "started");
            } catch (IllegalStateException blocked) {
                crew.forEach(worker -> initiative.delay(worker, tick));
                live.event(null, blocked.getMessage(), "deferred");
            }
            return;
        }
        if (project == null && journal.latest() == null && library.status() == null && crew.size() == 3) {
            try {
                base(crew.get(0), crew.get(1), crew.get(2), null);
            } catch (IllegalStateException blocked) {
                crew.forEach(worker -> initiative.delay(worker, tick));
                live.event(null, blocked.getMessage(), "deferred");
            }
            return;
        }
        // Start at most one independent skill per decision round, with bounded retry after a failure.
        for (var agent : idle) {
            if (initiative.mode(agent).equals("civilization")
                    && (project == null ? journal.latest() == null : project.active())) continue;
            var player = online(agent);
            initiative.delay(agent, tick);
            Skill skill = initiative.mode(agent).equals("civilization")
                    ? maintenance.inspect(agent, player, settlement.completed(), tasks, tick) : null;
            if (skill == null) skill = initiative.choose(agent, player, tasks);
            if (skill == null) {
                if (controller == null || !controller.canReason(agent) || performance.active() == Performance.ECO) continue;
                String trigger = initiative.review(agent, tick);
                if (trigger == null) continue;
                UUID id = UUID.randomUUID();
                try {
                    var review = new Consultation(tasks, controller, id, agent, player, trigger);
                    tasks.start(agent, player, id, review, review::finished);
                } catch (IllegalStateException unavailable) {
                    live.event(agent, "Controller unavailable for review", "deferred");
                }
            } else {
                String kind = skill.skillName();
                tasks.start(agent, player, UUID.randomUUID(), skill, result -> {
                    initiative.outcome(result, server.getTickCount());
                    peers.observed(kind, result);
                });
            }
            return;
        }
    }

    String profile(String name) {
        performance.configure(name);
        live.event(null, "Performance profile " + name, "changed");
        return "Performance profile " + name;
    }

    String mode(Agent agent, String level) {
        initiative.mode(agent, level, server.getTickCount());
        planningEnabled = true;
        if (active.containsKey(agent)) interrupt(agent, online(agent));
        return agent.alias() + " autonomy " + level;
    }

    String priority(Agent agent, String focus) {
        initiative.priority(agent, focus);
        return agent.alias() + " priority " + focus;
    }

    String setHome(Agent agent) { return initiative.remember(agent, online(agent)); }
    String home(Agent agent) { return start(agent, initiative.returnHome(agent, online(agent))); }

    String resume(Agent agent) {
        if (stopped) throw new IllegalStateException("Resume Olympus globally first");
        online(agent);
        paused.remove(agent);
        return "Resumed " + agent.alias();
    }

    String combat(Agent agent, boolean allowed) {
        reflexes.setCombat(agent, allowed);
        return agent.alias() + " melee defense " + (reflexes.combat(agent) ? "enabled" : "disabled");
    }

    String equip(Agent agent) { return start(agent, new Equipment()); }

    String sleep(Agent agent, BlockPos bed) {
        return start(agent, tasks.sleep(bed));
    }

    String starterRequest(ServerPlayer sender, String text) {
        Agent leader = active.keySet().stream().filter(other -> !tasks.busy(other) && !paused.contains(other))
                .findFirst().orElseThrow(() -> new IllegalStateException("Need an idle leader"));
        return ask(leader, sender, text);
    }

    String projectStatus() {
        var preview = library.status();
        if (preview != null) return preview;
        if (project != null) return project.status();
        var prior = journal.restored();
        return prior == null ? "No project" : prior.name() + " " + prior.status() + " | " + prior.completed()
                + "/" + prior.total() + " placements at " + prior.x() + ", " + prior.y() + ", " + prior.z();
    }

    String design(int width, int depth, String wood, int turns) {
        if (project != null && project.active()) throw new IllegalStateException("Finish the active project first");
        return library.design(width, depth, wood, turns);
    }

    String house(String style, int width, int depth, String wood, int turns) {
        if (project != null && project.active()) throw new IllegalStateException("Finish the active project first");
        return library.house(style, width, depth, wood, turns);
    }

    String preview(String file) {
        if (project != null && project.active()) throw new IllegalStateException("Finish the active project first");
        return library.preview(file);
    }

    String build(Agent leader, Agent left, Agent right, ServerPlayer sender) {
        if (library.selection() == null) throw new IllegalStateException("Preview a valid blueprint first");
        return startProject(leader, left, right, sender, library.selection());
    }

    String base(Agent leader, Agent left, Agent right, ServerPlayer sender) {
        return startProject(leader, left, right, sender, null);
    }

    private String startProject(Agent leader, Agent left, Agent right, ServerPlayer sender,
                                BlueprintLibrary.Selection selection) {
        if (library.loading()) throw new IllegalStateException("Wait for the preview to finish");
        if (project != null && project.active()) throw new IllegalStateException("A starter project is already active");
        var crew = java.util.List.of(leader, left, right);
        if (new HashSet<>(crew).size() != 3) throw new IllegalArgumentException("Choose three different workers");
        var foreman = ready(leader);
        for (var worker : crew) {
            var player = ready(worker);
            if (player.level() != server.overworld() || foreman.distanceToSqr(player) > 24 * 24
                    || !player.onGround() || tasks.busy(worker) || !reflexes.state(worker).isEmpty()) {
                throw new IllegalStateException("Need three idle workers on the ground within 24 overworld blocks");
            }
        }
        project = new BaseProject(server, tasks, crew, sender, controller, selection, journal, live);
        library.clear();
        for (var worker : crew) {
            paused.remove(worker);
            tasks.start(worker, online(worker), UUID.randomUUID(), project.member(worker), project::finished);
        }
        return project.status();
    }

    String expand(int count) {
        if (count > 0 && stopped) throw new IllegalStateException("Resume Olympus before scheduling work");
        return journal.settlement().expand(count);
    }

    String maintain(Agent agent, boolean enabled) { return maintenance.set(agent, enabled); }

    String repair(Agent agent, BlockPos pos) {
        if (project != null && project.active()) throw new IllegalStateException("Finish the active project first");
        var receipt = journal.forRepair(pos.getX(), pos.getY(), pos.getZ());
        var player = ready(agent);
        if (player.level() != server.overworld() || !Protection.permits(player, pos)
                || !player.isWithinBlockInteractionRange(pos, 0)) {
            throw new IllegalStateException("Stand within reach of an authorized overworld repair");
        }
        var block = receipt.receipt(pos.getX(), pos.getY(), pos.getZ());
        var repair = tasks.place(block.item(), pos);
        if (block.item().endsWith("_stairs") || block.role() == Blueprint.Role.LADDER) {
            var door = receipt.cells().stream().filter(b -> b.role() == Blueprint.Role.DOOR).findFirst().orElseThrow();
            var facing = door.x() == 0 ? net.minecraft.core.Direction.WEST
                    : door.x() == receipt.width() - 1 ? net.minecraft.core.Direction.EAST
                    : door.z() == 0 ? net.minecraft.core.Direction.NORTH : net.minecraft.core.Direction.SOUTH;
            if (block.role() == Blueprint.Role.LADDER) repair.ladder(facing);
            else if (facing.getStepX() == 0) repair.slope(block.x() < door.x()
                    ? net.minecraft.core.Direction.EAST : net.minecraft.core.Direction.WEST);
            else repair.slope(block.z() < door.z() ? net.minecraft.core.Direction.SOUTH : net.minecraft.core.Direction.NORTH);
        }
        return start(agent, repair.timber(false));
    }

    String works(Agent agent, String kind, BlockPos pos, String direction, int length) {
        return start(agent, tasks.works(WorksPlan.create(kind, length), pos, direction));
    }

    String farm(Agent agent, BlockPos pos) { return start(agent, tasks.farm(pos)); }
    String feed(Agent agent, BlockPos pos) { return start(agent, tasks.feed(pos)); }

    String quarry(Agent agent, int count) {
        return start(agent, tasks.quarry(count));
    }

    private java.util.List<Consultation.Teammate> team() {
        return active.keySet().stream().map(a -> new Consultation.Teammate(a.alias(),
                paused.contains(a) ? "paused" : !reflexes.state(a).isEmpty() ? "survival" : tasks.skill(a))).toList();
    }

    String inbox(Agent agent, String encoded) {
        var session = active.get(agent);
        var player = stopped || paused.contains(agent) || session == null ? null : session.player();
        return conversations.desktop(agent, player, encoded, project != null && project.active());
    }

    String architect(Agent agent, ServerPlayer sender, String brief) {
        if (project != null && project.active()) throw new IllegalStateException("Finish the active project first");
        if (paused.contains(agent)) throw new IllegalStateException("Resume this agent first");
        return conversations.ask(agent, ready(agent), sender, "design", brief);
    }

    String mention(Agent agent, ServerPlayer sender, String instruction) {
        return switch (ChatIntent.parse(instruction)) {
            case DESIGN -> architect(agent, sender, instruction);
            case ORDER -> ask(agent, sender, instruction);
            case CHAT -> talk(agent, sender, instruction);
        };
    }

    String talk(Agent agent, ServerPlayer sender, String instruction) {
        if (paused.contains(agent)) throw new IllegalStateException("Resume this agent first");
        return conversations.ask(agent, ready(agent), sender, "talk", instruction);
    }

    String ask(Agent agent, ServerPlayer sender, String instruction) {
        if (ChatIntent.parse(instruction) == ChatIntent.DESIGN) return architect(agent, sender, instruction);
        if (sender != null && !Olympus.authorized(sender)) throw new IllegalStateException("Owner access required");
        if (BaseProject.requested(instruction)) {
            var helpers = active.keySet().stream().filter(other -> !other.equals(agent) && !tasks.busy(other)
                    && !paused.contains(other)).limit(2).toList();
            if (helpers.size() != 2) throw new IllegalStateException("Need two additional idle teammates");
            return base(agent, helpers.get(0), helpers.get(1), sender);
        }
        var player = ready(agent);
        UUID requestId = UUID.randomUUID();
        var decision = new Consultation(tasks, controller, requestId, agent, player, sender, instruction,
                !initiative.mode(agent).equals("manual"));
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
        return start(agent, initiative.mode(agent).equals("manual") ? tasks.craft(recipe, times)
                : tasks.assistedCraft(online(agent), recipe, times));
    }

    String smelt(Agent agent, String recipe, int times, BlockPos furnace) {
        return start(agent, tasks.smelt(recipe, times, furnace));
    }

    String stock() {
        var ledger = tasks.storage().snapshot();
        if (ledger.isEmpty()) return "No chests observed in this session";
        return ledger.size() + " known chests | last observed " + ledger.stream().limit(3).map(c ->
                c.dimension() + " " + c.x() + ", " + c.y() + ", " + c.z() + " " + c.items())
                .collect(Collectors.joining(" | "));
    }

    String share(Agent donor, Agent recipient, String item, int count, BlockPos chest) {
        if (donor.equals(recipient)) throw new IllegalArgumentException("Choose two different agents");
        var first = ready(donor);
        var second = ready(recipient);
        if (first.level() != second.level() || !first.onGround() || !second.onGround()
                || tasks.busy(donor) || tasks.busy(recipient) || !reflexes.state(donor).isEmpty()
                || !reflexes.state(recipient).isEmpty() || paused.contains(donor) || paused.contains(recipient)) {
            throw new IllegalStateException("Need two idle players in the same dimension");
        }
        var handoff = tasks.share(item, count, chest);
        var completion = peers.ownerShare(donor, first, recipient, item, chest);
        tasks.start(donor, first, UUID.randomUUID(), handoff.donor(), completion);
        tasks.start(recipient, second, UUID.randomUUID(), handoff.recipient(), completion);
        return donor.alias() + " sharing " + count + " " + item + " with " + recipient.alias();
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

    String cancel(Agent agent) {
        var player = online(agent);
        boolean cancelled = conversations.cancel(agent);
        if (!tasks.busy(agent) && !cancelled) throw new IllegalStateException("No active task for " + agent.alias());
        tasks.cancel(agent, player);
        initiative.delay(agent, server.getTickCount());
        return agent.alias() + " order cancelled";
    }

    String cancelAll() {
        journal.settlement().expand(0);
        int count = 0;
        for (var agent : active.keySet()) {
            if (!tasks.busy(agent) && !conversations.pending(agent)) continue;
            cancel(agent);
            count++;
        }
        return "Cancelled " + count + " active orders";
    }

    String group(java.util.function.Function<Agent, String> request) {
        if (active.isEmpty()) throw new IllegalStateException("No active agents");
        var responses = new java.util.ArrayList<String>();
        for (var agent : active.keySet()) {
            try {
                responses.add(request.apply(agent));
            } catch (IllegalStateException | IllegalArgumentException refused) {
                responses.add(agent.alias() + " skipped (" + refused.getMessage() + ")");
            }
        }
        return String.join(" | ", responses);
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
        journal.settlement().expand(0);
        pending.values().forEach(login -> login.task().close());
        pending.clear();
        active.forEach((agent, session) -> interrupt(agent, session.player()));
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
