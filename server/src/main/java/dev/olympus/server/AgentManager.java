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
    private final DistrictJobs district;
    private final Initiative initiative;
    private final ProjectJournal journal;
    private final FoundingSite founding;
    private final Map<Agent, Integer> approachFailures = new LinkedHashMap<>();
    private final LiveSnapshot live;
    private final WorkBoard jobs = new WorkBoard();
    private final CrewSupplies supplies;
    private final Map<UUID, Rally> rallies = new LinkedHashMap<>();
    private final Reflexes reflexes = new Reflexes();
    private final Maintenance maintenance = new Maintenance();
    private final Set<Agent> paused = new HashSet<>();
    private final ControllerLink controller;
    private final Conversations conversations;
    private final PeerCouncil peers;
    private final ChatStyle chat = new ChatStyle();
    private final Idle idle;
    private final Routine routine;
    private final BlueprintLibrary library = new BlueprintLibrary(
            net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
    private final TechnicalDesk technical = new TechnicalDesk(
            net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
    private long technicalShown = -1;
    private BaseProject project;
    private CustomBuild custom;
    private SchematicBuild schematic;
    private SchematicArchive schematics;
    private boolean building() { return project != null && project.active() || custom != null && custom.active()
            || schematic != null && schematic.active(); }
    private ProjectJournal.Entry interruptedGallery;
    private ProjectJournal.Entry inspectedGallery;
    private int inspectedSide;
    private String galleryPause;
    private final GalleryRetry galleryRetries = new GalleryRetry();
    private int galleryRetry;
    private int assemblingSince = -1;
    private boolean roofing;
    private boolean stopped;
    private final MealRequests meals = new MealRequests();
    private final ReliefScout reliefScout = new ReliefScout();
    private final Map<Agent, Integer> stoneCooldown = new LinkedHashMap<>();
    private final Map<Agent, Integer> meetingTrips = new LinkedHashMap<>();
    private final Map<Agent, UUID> independentForage = new LinkedHashMap<>();
    // Requests: jobs the agent chose for itself in the decision loop. A player's supply order may preempt these.
    private final Map<Agent, UUID> autonomous = new LinkedHashMap<>();
    private Agent returningBuilder;
    private final DecisionTurns turns = new DecisionTurns();
    private int nextSurvey;
    private int surveyRotation;
    private boolean autoProject;
    private boolean ownerExpansion;
    private int civicHouses;
    private int nextDistrict;
    private boolean houseSurvey;
    private boolean planningEnabled = true;
    // An unexpected error pauses decisions instead of ending them for the session.
    private int planningResumes, planningErrors;
    private final HouseDuty duty = new HouseDuty();
    private final SetAside setAside;
    /** A house while it has no block yet: the design, the place and who asked. Nobody asked for a first home. */
    private record Wanted(BlueprintLibrary.Selection plan, FoundingSite site, UUID owner) {}
    private Wanted wanted;
    /** The owner's Studio order until its first block stands. */
    private SiteOrder wish;
    /** Crews that found no way to where the house was asked for. */
    private int cutOff;
    /** Residents called to a house on hold, until this tick. They finish what they are doing and start nothing new. */
    private final Map<Agent, Integer> standby = new java.util.HashMap<>();
    /** Where the last crew was sent, while the next one should go there too, and how often one of them missed it. */
    private BlockPos chosen;
    private int strays;
    /** Where the next crew is to look, worked out for this many failed places, until this tick. */
    private BlockPos spot;
    private int spotDue, spotTried;
    /** Places the crew already tried in vain for this house. */
    private final java.util.List<StudioSite.Origin> tried = new java.util.ArrayList<>();
    /** The current build is the crew's own return to an older house, so a new order from the owner comes first. */
    private boolean ownReturn;
    private Agent lost;
    /** Where a builder stood who found no way to the site, and when. */
    private record DeadEnd(BlockPos at, int tick) {}
    private final Map<Agent, DeadEnd> deadEnds = new java.util.HashMap<>();
    private final Map<Agent, Integer> nextDescent = new java.util.HashMap<>();
    /** Since when nobody has worked on a first home, or -1. */
    private int homeless = -1;
    private String houseNote = "";
    private int houseNoteAt;

    AgentManager(MinecraftServer server, Roster roster) {
        this.server = server;
        this.roster = roster;
        this.journal = new ProjectJournal(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("olympus-project.json"));
        BlastDamage.track(server.overworld(), journal);
        if (GalleryEntrance.paid(journal.latest()) != null) interruptedGallery = journal.latest();
        this.setAside = new SetAside(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("olympus-set-aside.json"));
        // A house left unfinished by the last session is taken up again once the crew has joined.
        if (unfinishedHouse() != null || unfinishedStudio() != null) duty.restored(server.getTickCount() + 600);
        this.founding = FoundingSite.read(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir()
                .resolve("olympus-site.txt"), server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));
        this.controller = ControllerLink.open(server);
        this.initiative = new Initiative(server);
        this.live = new LiveSnapshot(server, roster, initiative, performance, journal.settlement());
        this.conversations = new Conversations(server, controller, library, this::team, this::answerQuestion, live.palette());
        conversations.technical(technical);
        this.tasks = new Tasks(live, controller, journal, StockArchive.of(server.overworld()),
                new PortalBook(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)));
        Craters.track(server.overworld(), journal, tasks.claims(), founding);
        // Requests: a registered job (for example "diamonds") can obtain an item before the hand-over.
        this.supplies = new CrewSupplies(tasks, (id, agent, p, count) -> {
            if (!WorkOrder.ids().contains(id)) return null;
            var work = WorkOrder.named(id);
            if (work == WorkOrder.DIAMONDS) diamondCount(count);
            return jobs.make(work, tasks, agent, p);
        });
        this.district = new DistrictJobs(server,tasks,live);
        this.tasks.claims().vision.sharePalette(live.palette());
        this.peers = new PeerCouncil(server, live, initiative, tasks, controller, chat);
        this.idle = new Idle(p -> p instanceof EntityPlayerMPFake fake && owns(fake), this::greeted);
        this.routine = new Routine(server, tasks, initiative, reflexes);
    }

    /** A spoken hello now and then for the owner, after the agent's own wave. */
    private void greeted(Agent agent, ServerPlayer person) {
        if (Olympus.authorized(person) && chat.mayGreet(agent, server.getTickCount()))
            person.sendSystemMessage(Component.literal("[" + agent.profileName() + "] " + chat.line(agent, ChatStyle.Topic.OWNER_HELLO)));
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
        // Allow at most one expensive join per tick, even when the entire crew joins together.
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
                initiative.joined(agent, server.getTickCount());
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

    void protectDrops(net.minecraft.server.level.ServerPlayer player) {
        tasks.claims().salvage.protect(player);
    }

    void tick() {
        String loaded = library.poll();
        if (loaded != null) {
            Olympus.LOG.info("event=preview result={}", loaded);
            live.event(null, loaded, library.hasPlan() ? "preview" : "rejected");
        }
        if (siteOrder != null && !library.loading() && server.getTickCount() >= siteDue) startSiteOrder();
        if (technical.revision() != technicalShown || server.getTickCount() % 100 == 0) {
            technicalShown = technical.revision();
            live.technical(technical.view(server));
        }
        advanceLogins();
        if (!rallies.isEmpty()) advanceRallies();
        long day = Math.floorDiv(server.overworld().getOverworldClockTime(), 24000L);
        var iterator = active.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var agent = entry.getKey();
            var session = entry.getValue();
            var player = session.player();
            var current = server.getPlayerList().getPlayer(agent.id());
            if (current != player) {
                // A dimension change can replace the entity while retaining the same connection.
                if (current instanceof EntityPlayerMPFake replacement && current.connection == player.connection) {
                    if (!tasks.expectedArrival(agent, replacement)) interrupt(agent, player);
                    else Survival.inputs(player).stopAll();
                    player = replacement;
                    entry.setValue(session.replace(player));
                } else {
                    interrupt(agent, player);
                    iterator.remove();
                    continue;
                }
            }
            session.connection().acknowledgePosition(player);
            TrailWalk.observe(player);
            if (!Survival.allowed(agent, player)) {
                interrupt(agent, player);
                iterator.remove();
                disconnect(player, "Survival validation failed");
            } else if (player.isDeadOrDying()) {
                if (controller != null) controller.experience(agent, UUID.randomUUID(), "survival", "died",
                        "Died and requested respawn", player.level().dimension().identifier().toString(),
                        player.blockPosition(), java.util.List.of());
                var recovery = tasks.claims().salvage.witness(player, initiative.mode(agent).equals("civilization"));
                boolean onShift = !stopped && houseSurvey && !ownerExpansion && project != null
                        && project.working(agent) && initiative.mode(agent).equals("civilization");
                initiative.respawn(agent);
                if (onShift) project.teammateLost(agent);
                if (custom != null) custom.teammateLost(agent);
                if (schematic != null) schematic.teammateLost(agent);
                lost = agent;
                interrupt(agent, player);
                lost = null;
                // Death has already stopped all interactions and checkpointed the paid frame.
                // A manual stop, a launch preview or an ordinary task cancellation never reaches this path.
                if (onShift && project != null && !project.active() && GalleryEntrance.paid(journal.latest()) != null) {
                    interruptedGallery = journal.latest();
                    galleryPause = agent.alias() + " died";
                    galleryRetry = server.getTickCount() + 120;
                    Olympus.LOG.info("event=gallery_interrupted worker={} receipts={}",
                            agent.alias(), interruptedGallery.verified().size());
                    journal.showRecovery("crew recovering after " + galleryPause);
                    live.event(agent, "The house is saved. We'll regroup after " + agent.alias() + " respawns.", "deferred");
                    project = null;
                    houseSurvey = false;
                }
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
                // A stop in mid-flight lands the glide first. Only then are the keys released.
                if (!Glide.recover(player)) Survival.inputs(player).stopAll();
            } else if (Glide.recover(player)) {
                // A glide with nobody at the controls lands before any reflex or task.
            } else {
                idle.release(agent, player);
                if (!reflexes.tick(agent, player, tasks, initiative.mode(agent).equals("civilization"), journal.settlement())) {
                    initiative.observe(agent, player, tasks);
                    if (initiative.mode(agent).equals("civilization"))
                        reliefScout.observe(player, tasks.claims(), journal.settlement());
                    tasks.tick(agent, player);
                    boolean free = !tasks.busy(agent) && !conversations.pending(agent);
                    idle.tick(agent, player, free || tasks.loitering(agent), free && initiative.independent(agent),
                            server.getTickCount(), day);
                }
            }
        }
        if (!stopped) supplies.tick(server.getTickCount(), this::carrier);
        conversations.tick();
        if (server.getTickCount() % 20 == 0) {
            var runtime = Runtime.getRuntime();
            performance.sample(server.getAverageTickTimeNanos() / 1e6,
                    (runtime.totalMemory() - runtime.freeMemory()) / (double) runtime.maxMemory());
        }
        if (!planningEnabled && server.getTickCount() >= planningResumes) planningEnabled = true;
        if (!stopped && server.getTickCount() % performance.active().decisionInterval() == 0) {
            try {
                if (planningEnabled && !building() && server.getTickCount() % 20 == 0) {
                    peers.round(active.keySet().stream().filter(a -> !paused.contains(a) && initiative.independent(a)
                            && !tasks.busy(a) && reflexes.state(a).isEmpty() && !conversations.pending(a)).toList(),
                            this::online, journal.latest());
                }
                district.tick(active.keySet().stream().filter(a -> !paused.contains(a) && !tasks.busy(a)
                        && reflexes.state(a).isEmpty() && !conversations.pending(a) && !initiative.onExpedition(a)
                        && online(a).level() == server.overworld() && online(a).isAlive() && online(a).onGround()
                        && online(a).getHealth() >= 8 && online(a).getFoodData().getFoodLevel() > 6
                        && !online(a).isInLiquid() && !online(a).isOnFire() && Survival.allowed(a,online(a))).toList(),this::online);
                plan();
            } catch (RuntimeException failure) {
                // Pause new decisions on unexpected errors, longer each time. Ongoing skills still tick normally.
                planningEnabled = false;
                int pause = Math.min(6000, 200 << Math.min(5, planningErrors++));
                planningResumes = server.getTickCount() + pause;
                Olympus.LOG.error("event=planning_suspended ticks={}", pause, failure);
                live.event(null, "Automatic decisions paused for " + pause / 20 + " seconds after an error", "failed");
            }
        }
        live.tick(stopped, tasks.activeCount(), tasks.storage(), controller, agent -> active.containsKey(agent) ? active.get(agent).player() : null,
                this::state, reflexes::combat, a -> !stopped && !paused.contains(a) && reflexes.state(a).isEmpty()
                        && tasks.surveyingTimber(a, independentForage.get(a)),
                this::projectView);
    }

    private LiveSnapshot.Project projectView() {
        if (library.custom() != null) return library.custom().preview();
        if (library.schematic() != null) return library.schematic().preview();
        if (library.selection() != null) return library.selection().snapshot();
        if (schematic != null && project == null) return schematic.snapshot();
        if (custom != null && project == null) return custom.snapshot();
        // A house with no block yet keeps its last survey on show while the next crew gets ready.
        var view = project == null ? journal.restored() : project.snapshot();
        var home = journal.latest();
        if (view != null && duty.pending() && !building() && !view.status().startsWith("built"))
            view = view.withStatus("halted · " + clip(duty.reason(), 90));
        if (view == null || home == null || view.x() == null || view.y() == null || view.z() == null
                || view.x() != home.x() || view.y() != home.y() || view.z() != home.z()
                || !view.name().equals(home.name())
                || home.cells().stream().noneMatch(b -> b.role() == Blueprint.Role.DOOR)) return view;
        var receipts = initiative.finishes(tasks, home);
        var furnished = view.withFinishes(receipts);
        if ((project == null || !project.active()) && !home.state().equals("built"))
            furnished = furnished.withPaidSide(paidSide(home));
        var expected = Interior.planned(home);
        if (expected.isEmpty()) return furnished;
        var installed = receipts.stream().filter(r -> r.role().equals("furniture")
                && r.item().equals(expected.get(new BlockPos(r.x(),r.y(),r.z()))))
                .map(r -> new BlockPos(r.x(),r.y(),r.z())).distinct().count();
        return furnished.withRoom(new LiveSnapshot.Room(expected.size(),(int)installed));
    }

    private void interrupt(Agent agent, EntityPlayerMPFake player) {
        peers.forget(agent);
        idle.forget(agent);
        routine.forget(agent);
        conversations.cancel(agent);
        reflexes.stop(agent, player);
        tasks.cancel(agent, player);
    }

    void close() {
        stop();
        conversations.close();
        if (controller != null) controller.close();
        library.close();
        if (schematics != null) schematics.close();
        setAside.close();
        Craters.close(server.overworld());
        journal.close();
        live.close();
        initiative.close();
        tasks.portals.close();
    }

    private java.util.List<Agent> availableBuilders(java.util.List<Agent> idle) {
        var candidates = new java.util.ArrayList<>(idle.stream().filter(a -> initiative.mode(a).equals("civilization")
                && online(a).level() == server.overworld() && !CaveAscent.underBank(online(a))).toList());
        // Do not pull someone out of a mine to carry lumber if the rest of town can staff a shift.
        if (active.keySet().stream().filter(a -> !paused.contains(a) && initiative.mode(a).equals("civilization")
                && !Civilization.miner(a) && online(a).level() == server.overworld()).count() >= 3)
            candidates.removeIf(a -> Civilization.miner(a) && initiative.onExpedition(a));
        if (candidates.size() < 3) return java.util.List.of();
        java.util.Collections.rotate(candidates, -surveyRotation);
        candidates.sort(java.util.Comparator.comparing(Civilization::miner));
        return candidates;
    }

    // Lumber crews can finish in different groves. Walk to a known landmark before surveying.
    private boolean regroup(java.util.List<Agent> available, Settlement settlement) {
        if (available.size() < 3 || returningBuilder != null || settlement.completed().isEmpty()) return false;
        var home = settlement.completed().getFirst();
        var landmark = new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2);
        var volunteer = available.stream().filter(a -> !Civilization.miner(a) && meetingTrips.getOrDefault(a, 0) < 2)
                .filter(a -> {
                    double distance = online(a).blockPosition().distSqr(landmark);
                    return distance > 10 * 10 && distance <= 96 * 96 && Math.abs(online(a).getBlockY() - home.y()) <= 16;
                }).min(java.util.Comparator.comparingDouble(a -> {
                    double distance = online(a).blockPosition().distSqr(landmark);
                    // Prefer the missing third member over moving someone already in the district.
                    return distance <= 24 * 24 ? 96 * 96 + distance : distance;
                })).orElse(null);
        if (volunteer == null) return false;
        releaseScouts(java.util.List.of(volunteer));
        returningBuilder = volunteer;
        meetingTrips.merge(volunteer, 1, Integer::sum);
        initiative.building(volunteer, 0, "Meeting the crew near " + home.name());
        var returning = new Walk(landmark, 8).surfaceTrip(online(volunteer).blockPosition());
        tasks.start(volunteer, online(volunteer), UUID.randomUUID(), returning, result -> {
            returningBuilder = null;
            initiative.finishBuilding(volunteer, server.getTickCount());
            initiative.outcome(result, server.getTickCount());
        });
        return true;
    }

    private void clearMeeting() {
        if (returningBuilder != null) tasks.cancel(returningBuilder, online(returningBuilder));
        meetingTrips.clear();
    }

    private java.util.List<Agent> nearbyCrew(java.util.List<Agent> candidates, Agent required) {
        for (var leader : candidates) {
            var team = new java.util.ArrayList<Agent>();
            team.add(leader);
            for (var other : candidates) {
                if (other != leader && online(leader).distanceToSqr(online(other)) <= 24 * 24) team.add(other);
                if (team.size() == 3 && (required == null || team.contains(required))) return team;
            }
        }
        return java.util.List.of();
    }

    private boolean requestsFood(Agent a) {
        return active.containsKey(a) && !paused.contains(a) && initiative.mode(a).equals("civilization")
                && (reflexes.requestsFood(a) || reflexes.state(a).isEmpty() && MealRequests.needs(online(a)));
    }

    private final DecisionTurns collectors = new DecisionTurns();

    private boolean collectDrops(int tick) {
        int checks = 0;
        // Check between jobs, including the travel-only part of an automatic
        // timber search. Never interrupt a payment, a cut, or a player's order.
        for (var worker : collectors.order(roster.members(), java.util.List.copyOf(active.keySet()))) {
            if (!initiative.mode(worker).equals("civilization") || paused.contains(worker)
                    || !reflexes.state(worker).isEmpty() || requestsFood(worker)
                    || tasks.busy(worker) && !tasks.surveyingTimber(worker, independentForage.get(worker))
                    || conversations.pending(worker) || project != null && project.active() && project.working(worker)) continue;
            var player = online(worker);
            if (++checks > 2) break;
            collectors.dispatched(worker);
            var pickup = tasks.claims().salvage.plan(player, tasks.claims());
            if (pickup == null) continue;
            releaseScouts(java.util.List.of(worker));
            initiative.nextDecision(worker, tick);
            initiative.salvage(worker);
            tasks.start(worker, player, UUID.randomUUID(), pickup, result -> initiative.outcome(result, server.getTickCount()));
            return true;
        }
        return false;
    }

    private boolean deliverMeal(java.util.List<Agent> idle, int tick) {
        var hungry = active.keySet().stream().filter(a -> meals.ready(a, tick, requestsFood(a)))
                .sorted(java.util.Comparator.comparing((Agent a) -> !reflexes.requestsFood(a))
                        .thenComparingDouble(a -> online(a).getHealth() + online(a).getFoodData().getFoodLevel())).toList();
        for (var patient : hungry) {
            var recipient = online(patient);
            boolean urgent = reflexes.requestsFood(patient);
            boolean available = !urgent && (!tasks.busy(patient)
                    || tasks.surveyingTimber(patient, independentForage.get(patient))) && recipient.onGround()
                    && !conversations.pending(patient) && (project == null || !project.working(patient));
            if (available) {
                var own = meals.forage(patient, recipient, tasks, journal.settlement(), reflexes.combat(patient), tick);
                if (own != null) {
                    meals.start(patient);
                    releaseScouts(java.util.List.of(patient));
                    initiative.provision(patient, own.detail());
                    tasks.start(patient, recipient, UUID.randomUUID(), own, result -> {
                        int now = server.getTickCount();
                        meals.finish(patient, patient, now, result.status().equals("succeeded"));
                        initiative.outcome(result, now);
                        if (result.status().equals("succeeded")) initiative.nextDecision(patient, now);
                    });
                    return true;
                }
            }
            // Patients with uncooked safe food try cooking first and keep their own reserve.
            if (!urgent && MealRun.portions(recipient) > 0) continue;
            // Helping a neighbour need not wait for the next work-preference timer.
            var helpers = active.keySet().stream().filter(a -> !a.equals(patient) && !paused.contains(a)
                    && meals.canBring(a, tick) && reflexes.state(a).isEmpty() && online(a).onGround()
                    && (idle.contains(a) || !tasks.busy(a) || urgent && tasks.surveyingTimber(a, independentForage.get(a))))
                    .sorted(java.util.Comparator.comparingDouble(a -> recipient.distanceToSqr(online(a)))).toList();
            for (boolean gather : new boolean[]{false, true}) for (var donor : helpers) {
                var player = online(donor);
                if (!initiative.mode(donor).equals("civilization") || !Farm.ready(player)
                        || project != null && project.working(donor)
                        || player.level() != recipient.level() || player.distanceToSqr(recipient) > 64 * 64
                        || Math.abs(player.getY() - recipient.getY()) > 10 || recipient.isInvisibleTo(player)
                        || conversations.pending(donor) || initiative.onExpedition(donor)
                        || !Protection.permits(player, player.blockPosition())) continue;
                java.util.function.BooleanSupplier requested = () -> requestsFood(patient) && online(patient) == recipient
                        && initiative.mode(donor).equals("civilization");
                Skill delivery;
                if (gather) {
                    if (!urgent || Civilization.miner(donor) || !initiative.priority(donor).equals("balanced")) continue;
                    delivery = reliefScout.plan(player, tasks, journal.settlement(), recipient, requested, reflexes.combat(donor));
                    if (delivery == null) continue;
                } else {
                    if (!MealRun.spare(player)) continue;
                    delivery = new MealRun(recipient, requested);
                }
                releaseScouts(java.util.List.of(donor));
                meals.start(patient);
                if (urgent && delivery instanceof MealRun) reflexes.meeting(patient, player);
                meals.ask(patient, recipient, donor, live, tick);
                if (available && delivery instanceof MealRun handoff && player.distanceToSqr(recipient) < 24*24) {
                    releaseScouts(java.util.List.of(patient));
                    tasks.start(patient, recipient, UUID.randomUUID(), handoff.receive(player),
                            result -> initiative.nextDecision(patient, server.getTickCount()));
                }
                initiative.relief(donor, patient, gather);
                tasks.start(donor, player, UUID.randomUUID(), delivery, result -> {
                    int now = server.getTickCount();
                    reflexes.meeting(patient, null);
                    meals.finish(patient, donor, now, result.status().equals("succeeded"));
                    initiative.outcome(result, now);
                });
                return true;
            }
            // Nobody nearby could help. Look farther afield for game, cook it and come home.
            var trip = available ? meals.expedition(patient, recipient, tasks, journal.settlement(),
                    reflexes.combat(patient), initiative.home(patient), tick) : null;
            if (trip != null) {
                meals.start(patient);
                meals.tripStarted(patient);
                releaseScouts(java.util.List.of(patient));
                initiative.provision(patient, trip.detail());
                tasks.start(patient, recipient, UUID.randomUUID(), trip, result -> {
                    int now = server.getTickCount();
                    boolean fed = result.status().equals("succeeded");
                    meals.tripFinished(patient, now, fed);
                    meals.finish(patient, patient, now, fed);
                    initiative.outcome(result, now);
                    if (fed) initiative.nextDecision(patient, now);
                });
                return true;
            }
            if (urgent || available) meals.ask(patient, recipient, null, live, tick);
        }
        return false;
    }

    /** Only after the normal trip home and storage check could not find a usable chest. */
    private boolean shareStone(Agent miner, EntityPlayerMPFake donor, Settlement town, int tick) {
        if (!Civilization.miner(miner) || !initiative.mode(miner).equals("civilization")
                || !initiative.priority(miner).equals("balanced") || initiative.onExpedition(miner)
                || town.completed().isEmpty() || !QuarryShare.available(donor)
                || donor.level() != server.overworld() || donor.getInventory().getFreeSlot() >= 0
                || conversations.pending(miner)) return false;
        boolean nearHome = town.completed().stream().anyMatch(home -> Math.abs(home.y() - donor.getY()) <= 4
                && new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2)
                .distSqr(donor.blockPosition()) <= 24 * 24);
        if (!nearHome) return false;
        var supply = MenuActions.inventory(donor);
        var receiver = stoneCooldown.getOrDefault(miner, 0) > tick || HomeChest.stoneForCrew(supply) < 0 ? null
                : active.keySet().stream().filter(a -> !Civilization.miner(a) && !paused.contains(a)
                && initiative.mode(a).equals("civilization") && initiative.priority(a).equals("balanced")
                && !initiative.onExpedition(a) && !conversations.pending(a) && reflexes.state(a).isEmpty()
                && (project == null || !project.working(a)) && (!tasks.busy(a)
                || tasks.surveyingTimber(a, independentForage.get(a))) && QuarryShare.accepts(donor, online(a)))
                .min(java.util.Comparator.comparingDouble(a -> donor.distanceToSqr(online(a))
                        + (online(a).getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE) >= 8 ? 64 : 0)))
                .orElse(null);
        if (receiver == null) {
            var current = journal.latest();
            boolean keepWood = tasks.claims().keepTimber(miner) && (WoodPool.rank(donor) > 0
                    || current != null && current.workers().contains(miner.alias()));
            var packing = PackRoom.plan(supply, keepWood);
            if (packing == null) return false;
            initiative.packRock(miner, packing.purpose());
            tasks.start(miner, donor, UUID.randomUUID(), packing.craft(tasks, supply), result ->
                    initiative.outcome(result, server.getTickCount()));
            return true;
        }
        var delivery = new QuarryShare(donor, online(receiver));
        releaseScouts(java.util.List.of(receiver));
        stoneCooldown.put(miner, tick + 300);
        initiative.shareRock(miner, receiver);
        tasks.start(receiver, online(receiver), UUID.randomUUID(), delivery.receive(), result ->
                initiative.nextDecision(receiver, server.getTickCount()));
        tasks.start(miner, donor, UUID.randomUUID(), delivery, result ->
                initiative.nextDecision(miner, server.getTickCount()));
        return true;
    }

    /** Three idle timers need not align. Only pause the individual workers selected for this shift. */
    private void releaseScouts(java.util.List<Agent> crew) {
        for (var agent : crew)
            if (tasks.surveyingTimber(agent, independentForage.get(agent))) tasks.cancel(agent, online(agent));
    }

    private final Map<Agent,Integer> nextContribution = new java.util.HashMap<>();

    /** Public work is interruptible only at the same safe checkpoints as a crew shift. */
    private boolean helpOnSite() {
        if (!building()) return false;
        int tick = server.getTickCount();
        for (var helper : active.keySet()) {
            if (tick < nextContribution.getOrDefault(helper, 0) || paused.contains(helper)
                    || !initiative.mode(helper).equals("civilization") || initiative.onExpedition(helper)
                    || conversations.pending(helper) || !reflexes.state(helper).isEmpty() || requestsFood(helper)
                    || tasks.busy(helper) && !tasks.surveyingTimber(helper, independentForage.get(helper))) continue;
            var p = online(helper);
            if (p.level() != server.overworld() || !Farm.ready(p) || !p.onGround() || p.getHealth()<10
                    || p.getFoodData().getFoodLevel()<10
                    || !Protection.permits(p, p.blockPosition()) || CaveAscent.underBank(p)) continue;
            // A Studio design or other schematic has neither: its crew is topped up with whole builders.
            var work = project != null ? project.offerFrame(helper, p) : custom != null ? custom.volunteer(helper,p) : null;
            if (work == null && project == null && custom == null && schematic != null
                    && p.blockPosition().distSqr(schematic.center()) <= 90 * 90) {
                var build = schematic;
                var shift = build.join(helper);
                if (shift == null) return false;
                releaseScouts(java.util.List.of(helper));
                tasks.start(helper, p, UUID.randomUUID(), shift, result -> siteWorker(build, result));
                live.event(helper, "Taking an open place on " + build.snapshot().name() + ".", "started");
                return true;
            }
            if (work == null) continue;
            releaseScouts(java.util.List.of(helper));
            initiative.contribute(helper);
            tasks.start(helper, p, UUID.randomUUID(), work, result -> {
                int now = server.getTickCount();
                if (!result.status().equals("succeeded")) nextContribution.put(helper,now+120);
                initiative.outcome(result,now);
            });
            return true;
        }
        return false;
    }

    /** A free resident can fill a shortage even between personal decision rounds. */
    private boolean helpBuilders() {
        if (project == null || !project.seekingTimber()) return false;
        var candidates = new java.util.ArrayList<Agent>();
        var spare = new java.util.HashMap<Agent, Integer>();
        for (var helper : active.keySet()) {
            if (paused.contains(helper) || project.working(helper) || !initiative.mode(helper).equals("civilization")
                    || initiative.onExpedition(helper) || conversations.pending(helper)
                    || !reflexes.state(helper).isEmpty() || requestsFood(helper)
                    || tasks.busy(helper) && !tasks.surveyingTimber(helper, independentForage.get(helper))) continue;
            int capacity = WoodPool.rank(online(helper));
            if (capacity <= 0 || CaveAscent.underBank(online(helper))) continue;
            spare.put(helper, capacity);
            candidates.add(helper);
        }
        candidates.sort(java.util.Comparator.<Agent>comparingInt(spare::get).reversed());
        for (var helper : candidates) {
            var previous = project.volunteer(helper, online(helper), worker -> initiative.mode(worker).equals("civilization")
                    && active.containsKey(worker) && !paused.contains(worker) && reflexes.state(worker).isEmpty());
            if (previous == null) continue;
            releaseScouts(java.util.List.of(helper));
            tasks.cancel(previous, online(previous));
            initiative.finishBuilding(previous, server.getTickCount());
            assignBuilder(project, helper);
            live.event(helper, "Taking over " + previous.alias() + "’s wing with the materials I have.", "started");
            return true;
        }
        for (var helper : candidates) {
            var player = online(helper);
            var delivery = project.offerWood(player);
            if (delivery == null) continue;
            releaseScouts(java.util.List.of(helper));
            initiative.contribute(helper);
            tasks.start(helper, player, UUID.randomUUID(), delivery, result -> initiative.outcome(result, server.getTickCount()));
            return true;
        }
        return false;
    }

    /** A new Civilization shift or a death on an automatic shift can resume a verified frame.
     * Never replay an explicit cancellation, a pending build order or an ongoing personal action. */
    private boolean returnToGallery(int tick) {
        var entry = interruptedGallery;
        if (entry == null || tick < galleryRetry || building() || project != null || entry != journal.latest()
                || roofing || ownerExpansion || journal.settlement().pending() > 0
                || library.loading() || library.hasPlan()) return false;
        // Check at decision boundaries while recruiting. Otherwise a free worker
        // can start another long errand between two crew availability checks.
        galleryRetry = tick + performance.active().decisionInterval();
        if (assemblingSince < 0) assemblingSince = tick;
        var crew = replacementCrew(entry, tick - assemblingSince, false);
        if (crew.size() != 3) return false;
        boolean reassembling = galleryPause != null;
        try {
            continueHouse(entry, crew);
        } catch (IllegalStateException | IllegalArgumentException busy) {
            // An unavailable worker can return later. The desktop has the same explicit continuation path.
            return false;
        }
        houseSurvey = true;
        if (!reassembling) civicHouses++;
        var names = project.builders().stream().map(Agent::alias).toList();
        Olympus.LOG.info("event=gallery_rejoined receipts={} workers={} original={}", entry.verified().size(), names, entry.workers());
        live.event(null, String.join(", ", names) + " are resupplying the unfinished " + entry.name() + ".", "started");
        return true;
    }

    private java.util.List<Agent> replacementCrew(ProjectJournal.Entry entry, int waited, boolean requested) {
        var at = new BlockPos(entry.x(), entry.y(), entry.z());
        var candidates = new java.util.ArrayList<GalleryEntrance.Candidate>();
        for (var agent : active.keySet()) {
            if (paused.contains(agent) || !initiative.mode(agent).equals("civilization")
                    && !(requested && entry.workers().contains(agent.alias()))) continue;
            var p = online(agent);
            boolean available = p.isAlive() && p.level() == server.overworld() && p.onGround() && !p.isInLiquid()
                    && !p.isOnFire() && !Protection.blocked(p.level(), p.blockPosition()) && !walledIn(agent, p)
                    && !initiative.onExpedition(agent) && !conversations.pending(agent) && reflexes.state(agent).isEmpty()
                    && (!tasks.busy(agent) || tasks.surveyingTimber(agent, independentForage.get(agent)))
                    && p.containerMenu == p.inventoryMenu && MenuActions.canUseMenu(p) && !CaveAscent.underBank(p);
            candidates.add(new GalleryEntrance.Candidate(agent, p.getHealth(), p.getFoodData().getFoodLevel(),
                    p.blockPosition().distSqr(at), p.getBlockY() - at.getY(), available, MenuActions.inventory(p)));
        }
        return GalleryEntrance.recruit(entry.workers(), candidates, waited, paidSide(entry), roster);
    }

    // A receipt is immutable. Only price a saved wing once while waiting for a crew.
    private int paidSide(ProjectJournal.Entry entry) {
        if (inspectedGallery != entry) {
            var entrance = GalleryEntrance.paid(entry);
            inspectedSide = entrance == null ? 0 : entrance.paidSide();
            inspectedGallery = entry;
        }
        return inspectedSide;
    }

    private void plan() {
        if (!planningEnabled) return;
        int tick = server.getTickCount();
        routine.tick(tick, active.keySet().stream().filter(a -> !paused.contains(a)).toList(), this::onlineOrNull,
                a -> conversations.pending(a) || project != null && project.working(a) || requestsFood(a));
        if (returnToGallery(tick) || returnToHouse(tick)) return;
        callFoundingCrew(tick);
        if (project != null && project.active()) project.reportGoals(initiative);
        if (houseSurvey && !ownerExpansion && project != null && (project.rejectedSurvey() || project.supplyFailure()) && civicHouses < 3) {
            houseSurvey = false;
            surveyRotation++;
            nextSurvey = tick + 600;
            journal.settlement().expand(1);
            live.event(null, "House preparation stalled. A different crew will try after resupplying.", "deferred");
        }
        // A founding crew that stopped before its first block, for any reason, makes way for another crew.
        if (autoProject && project != null && !project.active() && !project.built() && project.placed() == 0
                && journal.latest() == null && duty.due(tick)) {
            project = null;
            autoProject = false;
            surveyRotation++;
            nextSurvey = tick;
            duty.started();
        }
        var idle = active.keySet().stream().filter(a -> !paused.contains(a) && (!tasks.busy(a) || routine.onShift(a)) && !routine.holding(a)
                && reflexes.state(a).isEmpty() && initiative.due(a, tick)
                && active.get(a).player().isAlive() && active.get(a).player().onGround()
                && !Protection.blocked(active.get(a).player().level(), active.get(a).player().blockPosition())).toList();
        var settlement = journal.settlement();
        // Dispatch the lead climber first. A delivery must never take priority
        // over freeing the only way out for the workers immediately behind.
        boolean priorityStarted = false;
        for (var worker : idle.stream().sorted(java.util.Comparator.comparingInt(
                (Agent a) -> online(a).getBlockY()).reversed()).toList()) {
            if (conversations.pending(worker) || project != null && project.working(worker)) continue;
            var player = online(worker);
            var climb = initiative.clearStairs(worker, player, tasks, settlement);
            if (climb == null) continue;
            initiative.nextDecision(worker, tick);
            tasks.start(worker, player, UUID.randomUUID(), climb, result -> initiative.outcome(result, server.getTickCount()));
            priorityStarted = true;
            break;
        }
        // Someone who joined on top of a tree comes down before anything else. Up there no walk leads anywhere.
        for (var worker : idle) {
            var player = online(worker);
            if (tasks.busy(worker) || conversations.pending(worker) || project != null && project.working(worker)
                    || tick < nextDescent.getOrDefault(worker, 0) || !TreeDescent.stranded(player)) continue;
            initiative.nextDecision(worker, tick);
            tasks.start(worker, player, UUID.randomUUID(), new TreeDescent(tasks.claims()), result ->
                    nextDescent.put(worker, server.getTickCount() + (result.status().equals("succeeded") ? 0 : 600)));
        }
        for (var worker : idle) {
            var player = online(worker);
            if (tasks.busy(worker) || conversations.pending(worker) || project != null && project.working(worker)
                    || tick < nextDescent.getOrDefault(worker, 0)) continue;
            var exit = SiteExit.plan(player, journal.latest(), tasks.claims());
            if (exit == null) continue;
            initiative.nextDecision(worker, tick);
            tasks.start(worker, player, UUID.randomUUID(), exit, result ->
                    nextDescent.put(worker, server.getTickCount() + (result.status().equals("succeeded") ? 0 : 600)));
        }
        idle = idle.stream().filter(a -> !tasks.busy(a) || routine.onShift(a)).toList();
        boolean needsCrew = tick >= nextSurvey && !roofing && !library.loading() && !library.hasPlan()
                && !building() && (settlement.pending() > 0
                || (founding != null || surveyRotation > 0) && project == null && journal.latest() == null);
        // A repeatedly blocked miner used to consume every decision round.
        // Reserve an independent turn for the rest of the roster, even on Eco.
        if (priorityStarted) idle = idle.stream().filter(a -> !tasks.busy(a)
                && !CaveAscent.minePassage(online(a)) && !CaveAscent.underBank(online(a))).toList();
        boolean helping = deliverMeal(idle, tick);
        // One successful meal delivery must not monopolize every collection turn.
        helping |= collectDrops(tick);
        helping |= helpOnSite() || helpBuilders();
        if (helping) idle = idle.stream().filter(a -> !tasks.busy(a)).toList();
        if (idle.isEmpty() && !needsCrew) return;
        // Availability for a cooperative shift is independent of the next personal decision timer.
        var available = availableBuilders(active.keySet().stream().filter(a -> !paused.contains(a)
                && (!tasks.busy(a) || routine.onShift(a) || needsCrew && tasks.surveyingTimber(a, independentForage.get(a)))
                && reflexes.state(a).isEmpty() && online(a).isAlive() && online(a).onGround()
                && !Protection.blocked(online(a).level(), online(a).blockPosition())).toList());
        // Do not keep borrowing the same trapped scouts to test a building footprint
        // inside their hollow. Give them time to climb, including immediately after a restart.
        if (journal.latest() == null && available.size() >= 3 && !building()) {
            available = available.stream().filter(a -> !CaveAscent.enclosed(online(a))).toList();
        }
        var crew = nearbyCrew(available, null);
        if (founding != null && project == null && journal.latest() == null && settlement.pending() == 0) {
            var point = founding.point();
            crew = available.stream().filter(a -> online(a).blockPosition().distSqr(point) <= 96 * 96
                    && Math.abs(online(a).getY() - point.getY()) <= 16 && online(a).getHealth() > 8
                    && !online(a).isInLiquid() && !online(a).isOnFire())
                    .sorted(java.util.Comparator.comparingDouble(a -> {
                        var p = online(a);
                        int lumber = 0;
                        for (var stack : p.getInventory().getNonEquipmentItems()) {
                            if (stack.is(net.minecraft.tags.ItemTags.LOGS)) lumber += stack.getCount() * 4;
                            if (stack.is(net.minecraft.tags.ItemTags.PLANKS)) lumber += stack.getCount();
                        }
                        return Math.sqrt(p.blockPosition().distSqr(point)) - Math.min(lumber, 48)
                                + 45 * approachFailures.getOrDefault(a, 0);
                    })).limit(3).toList();
        }
        int residents = (int) active.keySet().stream().filter(a -> initiative.mode(a).equals("civilization")
                && !paused.contains(a) && online(a).level() == server.overworld()).count();
        // Give the finishers time at home. A senior crew can form a small district even if the
        // first chest is temporarily inaccessible. Never supersede an explicit plan or an unfinished site.
        boolean established = project == null && journal.latest() != null && journal.latest().state().equals("built")
                || (autoProject || houseSurvey) && project != null && project.built();
        if (established && !building() && residents >= 6 && tick >= nextDistrict && !ownerExpansion && civicHouses < 3
                && (initiative.provisioned() || tick >= nextDistrict + 1800)
                && settlement.pending() == 0 && !settlement.completed().isEmpty()
                && settlement.completed().size() < Math.min(4, (residents + 2) / 3)
                && library.status() == null && !library.loading()) {
            autoProject = false;
            settlement.expand(1);
            live.event(null, "The next households need space. The crew will survey a larger house.", "started");
        }
        boolean pendingHouse = !roofing && (ownerExpansion || tick >= nextSurvey) && settlement.pending() > 0
                && !building() && library.status() == null && !library.loading();
        if (pendingHouse && !settlement.completed().isEmpty()) {
            var home = settlement.completed().getFirst();
            var center = new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2);
            crew = nearbyCrew(available.stream().filter(a -> online(a).blockPosition().distSqr(center) <= 24 * 24)
                    .sorted(java.util.Comparator.comparingDouble(a -> online(a).blockPosition().distSqr(center))).toList(), null);
        }
        if (pendingHouse && crew.isEmpty() && regroup(available, settlement)) return;
        if (pendingHouse && crew.size() == 3) {
            try {
                var plan = StudioHouses.commission(settlement.next(), live.palette().choices().woods());
                releaseScouts(crew);
                startProject(crew.get(0), crew.get(1), crew.get(2), null, plan);
                project.allowSettlementStyle();
                if (portalWorthwhile(online(crew.getFirst()))) project.offerPortal();
                settlement.assigned();
                if (!ownerExpansion) {
                    houseSurvey = true;
                    civicHouses++;
                }
                live.event(null, "Settlement crew selected " + plan.name(), "started");
            } catch (IllegalStateException blocked) {
                crew.forEach(worker -> initiative.delay(worker, tick));
                live.event(null, blocked.getMessage(), "deferred");
            }
            return;
        }
        // The owner's own house order replaces the automatic founding home for this session.
        if (tick >= nextSurvey && !ownerHouse && wanted == null && !building() && project == null && journal.latest() == null
                && library.status() == null && crew.size() == 3) {
            try {
                var firstHome = StudioHouses.commission(Settlement.foundingHome(residents, surveyRotation),
                        live.palette().choices().woods());
                releaseScouts(crew);
                startProject(crew.get(0), crew.get(1), crew.get(2), null, firstHome, founding);
                project.allowSettlementStyle();
                if (portalWorthwhile(online(crew.getFirst()))) project.offerPortal();
                autoProject = true;
            } catch (IllegalStateException blocked) {
                crew.forEach(worker -> initiative.delay(worker, tick));
                live.event(null, blocked.getMessage(), "deferred");
            }
            return;
        }
        // Keep coordinated work and controller consultations exclusive. Multiple local
        // tasks can start together, so a large crew needn't queue for a full round each.
        int launches = DecisionTurns.personal(active.size(), performance.active(), priorityStarted, helping);
        for (var agent : turns.order(roster.members(), idle)) {
            if (tasks.busy(agent) && !routine.onShift(agent) || project != null && project.working(agent)
                    || standby.getOrDefault(agent, 0) > tick) continue;
            // Allow group login to settle. A missing third player must not suspend work indefinitely.
            if (tick < 200 && initiative.priority(agent).equals("balanced")
                    && initiative.mode(agent).equals("civilization") && !Civilization.miner(agent) && !agent.slot().equals("Demeter")
                    && project == null && journal.latest() == null && active.keySet().stream()
                    .filter(a -> initiative.mode(a).equals("civilization")).count() < 3) {
                initiative.building(agent, 0, "Forming a three-player crew");
                continue;
            }
            var player = online(agent);
            if (initiative.mode(agent).equals("civilization")) initiative.nextDecision(agent, tick);
            else initiative.delay(agent, tick);
            Skill skill = initiative.mode(agent).equals("civilization")
                    ? maintenance.inspect(agent, player, settlement.completed(), tasks, tick) : null;
            if (skill == null && initiative.mode(agent).equals("civilization") && !requestsFood(agent))
                skill = tasks.claims().kilns.collect(tasks, player);
            if (skill == null) skill = initiative.choose(agent, player, tasks, settlement, reflexes.combat(agent));
            if (skill == null) {
                if (shareStone(agent, player, settlement, tick)) return;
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
                UUID id = UUID.randomUUID();
                if (skill instanceof Gather || skill instanceof Relocate || skill instanceof SurveyTrip || kind.equals("forage"))
                    independentForage.put(agent, id);
                autonomous.put(agent, id);
                tasks.start(agent, player, id, skill, result -> {
                    independentForage.remove(agent, id);
                    autonomous.remove(agent, id);
                    initiative.outcome(result, server.getTickCount());
                    peers.observed(kind, result);
                });
            }
            turns.dispatched(agent);
            if (skill == null || --launches == 0) return;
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
        // Let a player-assigned crew finish its paid placements before starting independent work.
        boolean finishingOrder = level.equals("civilization") && project != null && project.working(agent);
        if (active.containsKey(agent) && !finishingOrder) interrupt(agent, online(agent));
        return agent.alias() + " autonomy " + level;
    }

    String priority(Agent agent, String focus) {
        initiative.priority(agent, focus);
        return agent.alias() + " priority " + focus;
    }

    String setHome(Agent agent) { return initiative.remember(agent, online(agent)); }
    String home(Agent agent) { return start(agent, initiative.returnHome(agent, online(agent))); }

    /** Go to a place the owner names. Long trips are flown when the agent carries an elytra and rockets. */
    String travel(Agent agent, BlockPos destination) { return start(agent, new Walk(destination, 2.5).homeward()); }

    String resume(Agent agent) {
        if (stopped) throw new IllegalStateException("Resume Olympus globally first");
        online(agent);
        paused.remove(agent);
        return "Resumed " + agent.alias();
    }

    String combat(Agent agent, boolean allowed) {
        if (!allowed && (tasks.skill(agent).equals("spar") || tasks.skill(agent).equals("hunt")
                || tasks.skill(agent).equals("gunpowder") || tasks.skill(agent).equals("drops"))) tasks.cancel(agent, online(agent));
        reflexes.setCombat(agent, allowed);
        return agent.alias() + " melee defense " + (reflexes.combat(agent) ? "enabled" : "disabled");
    }

    private EntityPlayerMPFake fighter(Agent agent) {
        var p = ready(agent);
        if (!reflexes.combat(agent) || paused.contains(agent) || tasks.busy(agent) || !reflexes.state(agent).isEmpty()
                || project != null && project.working(agent))
            throw new IllegalStateException(agent.alias() + " needs to be idle with melee defense enabled.");
        return p;
    }

    String spar(Agent first, Agent second) {
        var a = fighter(first);
        var b = fighter(second);
        var round = new Sparring.Round(a,b);
        start(first, new Sparring(round,b));
        start(second, new Sparring(round,a));
        return "First hit practice starts in two seconds.";
    }

    private final Map<UUID, Agent> challengers = new LinkedHashMap<>();

    String challenge(ServerPlayer sender, String alias, boolean cancel) {
        if (!Olympus.canRequest(sender)) throw new IllegalStateException("Request permit required");
        var existing = challengers.get(sender.getUUID());
        if (cancel) {
            if (existing == null) return "No active spar.";
            tasks.cancel(existing, online(existing));
            return "Practice stopped.";
        }
        if (existing != null) throw new IllegalStateException("Already sparring. Crouch or type stop sparring.");
        if (alias == null) throw new IllegalStateException("Address one player, for example @Ares spar with me");
        var agent = roster.find(alias).orElseThrow(() -> new IllegalArgumentException("Unknown training partner."));
        var p = fighter(agent);
        var round = new Sparring.Round(p,sender);
        tasks.start(agent, p, UUID.randomUUID(), new Sparring(round,sender), result -> {
            challengers.remove(sender.getUUID(), agent);
            if (server.getPlayerList().getPlayer(sender.getUUID()) == sender && Olympus.canChat(sender))
                sender.sendSystemMessage(Component.literal(result.detail()));
        });
        challengers.put(sender.getUUID(), agent);
        return agent.alias() + " will spar empty-handed in two seconds. Real damage, first hit ends it. Crouch to stop.";
    }

    String equip(Agent agent) { return start(agent, new Equipment()); }

    String sleep(Agent agent, BlockPos bed) {
        // Phantoms only come to a player who hasn't slept for days. Never undo that order with a nap.
        if (tasks.job(agent) instanceof NightWork work && work.sleepless())
            throw new IllegalStateException(agent.alias() + " is staying awake for " + tasks.state(agent) + ". Cancel that first.");
        return start(agent, tasks.sleep(bed));
    }

    /** Requests: idle, or only doing work it chose for itself, which a player's request may interrupt. */
    private boolean free(Agent a) {
        return !tasks.busy(a) || tasks.current(a, autonomous.get(a));
    }

    String starterRequest(ServerPlayer sender, String text) {
        Agent leader = active.keySet().stream().filter(other -> free(other) && !paused.contains(other))
                .findFirst().orElseThrow(() -> new IllegalStateException("Need an idle leader"));
        return ask(leader, sender, text);
    }

    String projectStatus() {
        var preview = library.status();
        if (preview != null) return preview;
        var hold = holdReport();
        if (hold != null) return hold;
        if (project != null) return project.status();
        if (schematic != null) return schematic.status();
        if (custom != null) return custom.status();
        var prior = journal.restored();
        return prior == null ? "No project" : prior.name() + " " + prior.status() + " | " + prior.completed()
                + "/" + prior.total() + " placements at " + prior.x() + ", " + prior.y() + ", " + prior.z();
    }

    String design(int width, int depth, String wood, int turns) {
        if (roofing || building()) throw new IllegalStateException("Finish the active project first");
        return library.design(width, depth, wood, turns);
    }

    String house(String style, int width, int depth, String wood, int turns) {
        if (roofing || building()) throw new IllegalStateException("Finish the active project first");
        return library.house(style, width, depth, wood, turns);
    }

    String house(String style, int width, int depth, String wood, int turns, int panel, int tile) {
        return house(style, width, depth, wood, turns, panel, tile, null);
    }
    String house(String style, int width, int depth, String wood, int turns, int panel, int tile, Protocol.StudioDecor decor) {
        if (roofing || building()) throw new IllegalStateException("Finish the active project first");
        if (!StudioHouses.accepts(style,width,depth) && !CustomHouse.accepts(style,width,depth,wood,turns))
            throw new IllegalArgumentException("Choose a Studio edition or a north-facing 7–64 block rectangle");
        return library.house(style,width,depth,wood,turns,null,live.palette().select(panel,tile),decor);
    }

    String technicalPreview(String code) { return technical.preview(server, code); }

    String technicalApprove() { return technical.approve(); }

    String technicalClear() { return technical.clear(); }

    String technicalSpawners() { return technical.spawners(server); }

    /** Finish mobs at the kill window of the approved spawner farm. */
    String technicalKill(Agent agent) { return start(agent, technical.killSpot()); }
    String technicalGenerator(Agent agent, BlockPos cell, int count) {
        return start(agent, new GeneratorShift(tasks.claims(), cell, count));
    }

    String preview(String file) {
        if (roofing || building()) throw new IllegalStateException("Finish the active project first");
        library.recipes(SchematicRecipes.capture(server));
        return library.preview(file);
    }

    String build(Agent leader, Agent left, Agent right, ServerPlayer sender) {
        if (library.custom() != null) return customBuild(java.util.List.of(leader,left,right),ready(leader).blockPosition());
        if (library.schematic() != null) return schematicBuild(java.util.List.of(leader,left,right),ready(leader).blockPosition());
        var selected = library.selection();
        if (selected == null) throw new IllegalStateException("Preview a valid blueprint first");
        var at = ready(leader).blockPosition();
        String status = startProject(leader, left, right, sender, selected);
        want(selected, new FoundingSite(at.getX(), at.getY(), at.getZ()), sender == null ? null : sender.getUUID());
        return status;
    }

    String buildNear(Agent leader, Agent left, Agent right, ServerPlayer sender, BlockPos point) {
        if (library.custom() != null) return customBuild(java.util.List.of(leader,left,right),point);
        if (library.schematic() != null) return schematicBuild(java.util.List.of(leader,left,right),point);
        var selected = library.selection();
        if (selected == null || !selected.plan().house() || selected.plan().imported()
                || !StudioHouses.STYLES.contains(selected.name().split(" ")[0].toLowerCase(Locale.ROOT)))
            throw new IllegalStateException("Select a Studio house preview first");
        if (Math.abs((long)point.getX()) > 29_999_900 || Math.abs((long)point.getZ()) > 29_999_900
                || point.getY() < -63 || point.getY() > 319) throw new IllegalArgumentException("Invalid meeting point");
        var site = new FoundingSite(point.getX(), point.getY(), point.getZ());
        String status = startProject(leader, left, right, sender, selected, site);
        want(selected, site, sender == null ? null : sender.getUUID());
        return status;
    }

    String base(Agent leader, Agent left, Agent right, ServerPlayer sender) {
        return startProject(leader, left, right, sender, null);
    }

    String hallCrew(String names, BlockPos center) {
        if (names.length()>14*Roster.SLOTS.size()) throw new IllegalArgumentException("Crew list too long");
        var workers=java.util.Arrays.stream(names.split("[+]",-1)).map(name -> roster.find(name)
                .orElseThrow(() -> new IllegalArgumentException("Choose an existing worker"))).toList();
        var site = center == null ? ready(workers.getFirst()).blockPosition() : center;
        return library.schematic() != null ? schematicBuild(workers, site) : customBuild(workers, site);
    }

    /** Owner-approved replacement for a block the crew cannot place. Never applied automatically. */
    String substitute(String from, String to) {
        if (roofing || building()) throw new IllegalStateException("Finish the active project first");
        library.recipes(SchematicRecipes.capture(server));
        return library.substitute(from, to);
    }

    SchematicBuild schematicBuild() { return schematic; }

    // The owner chose these builders for a Studio design. Autonomous work at a safe checkpoint
    // (no open menu, pending click or other unrepeatable step) gives way, as a person would stop.
    private boolean interruptible(Agent worker, EntityPlayerMPFake p) {
        if (tasks.surveyingTimber(worker, independentForage.get(worker))) return true;
        var job = tasks.job(worker);
        return job != null && !projectMember(worker) && !conversations.pending(worker) && job.yieldForRetreat(p);
    }

    private void interrupt(java.util.List<Agent> crew) {
        for (var worker : crew) if (tasks.busy(worker)) tasks.cancel(worker, online(worker));
    }

    private String schematicBuild(java.util.List<Agent> crew, BlockPos center) {
        if (roofing || building()) throw new IllegalStateException("Finish the active project first");
        var plan = library.schematic();
        if (plan == null) throw new IllegalStateException("Preview a schematic first");
        if (crew.isEmpty() || crew.size() > SchematicBuild.MAX_WORKERS || new HashSet<>(crew).size() != crew.size())
            throw new IllegalArgumentException("Choose one to fifteen distinct workers");
        if (schematics == null) schematics = new SchematicArchive(server.getWorldPath(
                net.minecraft.world.level.storage.LevelResource.ROOT).resolve("olympus-schematics.json"));
        // An approved spawner farm only works around the spawner it was designed for, whatever site was chosen.
        var anchor = technical.anchor(plan.name, plan.width(), plan.height(), plan.length());
        if (anchor != null) {
            if (!anchor.equals(center)) Olympus.LOG.info("event=technical_anchor file={} site={}", plan.name, anchor.toShortString());
            center = anchor;
        }
        var resume = schematics.resume(plan.fingerprint);
        var origin = resume != null ? new BlockPos(resume.x(), resume.y(), resume.z())
                : center.offset(-(plan.width() - 1) / 2, 0, -(plan.length() - 1) / 2);
        if (Math.abs((long) origin.getX()) > 29_999_000 || Math.abs((long) origin.getZ()) > 29_999_000
                || origin.getY() < -63 || origin.getY() + plan.height() > 319) throw new IllegalArgumentException("Invalid schematic site");
        if (schematics.occupied(plan.fingerprint, origin.getX(), origin.getY(), origin.getZ(), plan.width(), plan.height(), plan.length()))
            throw new IllegalStateException("Another schematic build occupies this site");
        for (var corner : java.util.List.of(origin, origin.offset(plan.width() - 1, plan.height() - 1, plan.length() - 1))) {
            var p = ready(crew.getFirst());
            if (!Protection.permits(p, corner)) throw new IllegalStateException("The site overlaps a protected area");
        }
        var focus = origin.offset(plan.width() / 2, 0, plan.length() / 2);
        for (var worker : crew) {
            var p = ready(worker);
            if (p.level() != server.overworld() || p.blockPosition().distSqr(focus) > 96 * 96 || !p.onGround()
                    || !reflexes.state(worker).isEmpty() || tasks.busy(worker)
                    && !interruptible(worker, p))
                throw new IllegalStateException(worker.alias() + " needs to be free on solid ground within 96 Overworld blocks");
        }
        var assignment = new SchematicBuild(plan, origin, crew, tasks, schematics, library.recipesBook(), resume);
        releaseScouts(crew);
        interrupt(crew);
        clearMeeting();
        autoProject = houseSurvey = false;
        project = null;
        custom = null;
        schematic = assignment;
        tasks.claims().reserveYard(assignment.area());
        library.clear();
        Olympus.LOG.info("event=schematic_start name={} origin={} workers={} targets={} resume={}", plan.name,
                origin.toShortString(), crew.size(), plan.targets.size(), resume != null);
        wanted = null;
        if (wish != null && !wish.file().equals(plan.name)) wish = null;
        duty.started();
        ownReturn = false;
        for (var worker : crew) tasks.start(worker, online(worker), UUID.randomUUID(), assignment.member(worker),
                result -> siteWorker(assignment, result));
        if (resume == null) tasks.portals.wish(false);
        return assignment.status();
    }

    private String customBuild(java.util.List<Agent> crew, BlockPos center) {
        if (roofing || building()) throw new IllegalStateException("Finish the active project first");
        var plan=library.custom();
        if (plan==null) throw new IllegalStateException("Review a custom Studio plan first");
        if (crew.isEmpty() || crew.size()>roster.members().size() || new HashSet<>(crew).size()!=crew.size())
            throw new IllegalArgumentException("Choose distinct workers");
        if (Math.abs((long)center.getX())>29_999_900 || Math.abs((long)center.getZ())>29_999_900
                || center.getY() < -63 || center.getY()>308) throw new IllegalArgumentException("Invalid custom site");
        for (var worker:crew) {
            var p=ready(worker);
            if (p.level()!=server.overworld() || p.blockPosition().distSqr(center)>96*96 || !p.onGround()
                    || !reflexes.state(worker).isEmpty() || tasks.busy(worker)
                    && !interruptible(worker, p))
                throw new IllegalStateException(worker.alias()+" needs to be free on solid ground within 96 Overworld blocks");
        }
        var assignment=new CustomBuild(plan,center,crew,tasks);
        schematic=null;
        releaseScouts(crew);
        interrupt(crew);
        clearMeeting();
        autoProject=houseSurvey=false;
        project=null;
        wanted=null;
        duty.drop();
        custom=assignment;
        tasks.claims().reserveYard(plan.origin(center),plan);
        tasks.portals.wish(false);
        library.clear();
        for(var worker:crew) {
            tasks.start(worker,online(worker),UUID.randomUUID(),assignment.member(worker),result -> {
                assignment.finished(result);
                if (assignment.built()) portalNext(assignment.court());
            });
        }
        return assignment.status();
    }

    private String startProject(Agent leader, Agent left, Agent right, ServerPlayer sender,
                                BlueprintLibrary.Selection selection) {
        return startProject(leader, left, right, sender, selection, null);
    }

    private String startProject(Agent leader, Agent left, Agent right, ServerPlayer sender,
                                BlueprintLibrary.Selection selection, FoundingSite site) {
        if (library.loading()) throw new IllegalStateException("Wait for the preview to finish");
        if (roofing || building()) throw new IllegalStateException("A building project is already active");
        var crew = java.util.List.of(leader, left, right);
        if (new HashSet<>(crew).size() != 3) throw new IllegalArgumentException("Choose three different workers");
        var foreman = ready(leader);
        int range = site != null || selection != null && selection.plan().house() ? 96 : 24;
        boolean regroup = false;
        for (var worker : crew) {
            var player = ready(worker);
            regroup |= foreman.distanceToSqr(player) > 24 * 24;
            if (player.level() != server.overworld() || (site == null ? foreman.distanceToSqr(player)
                    : player.blockPosition().distSqr(site.point())) > range * range
                    || !player.onGround() || !reflexes.state(worker).isEmpty()
                    || tasks.busy(worker) && (selection == null || !selection.plan().house()
                    || !tasks.surveyingTimber(worker, independentForage.get(worker)))) {
                throw new IllegalStateException("Need three available workers on the ground within " + range + " overworld blocks");
            }
        }
        releaseScouts(crew);
        clearMeeting();
        autoProject = false;
        houseSurvey = false;
        wanted = null;
        wish = null;
        duty.started();
        ownReturn = false;
        project = new BaseProject(server, tasks, crew, sender, controller, selection, journal, live);
        if (site != null) project.foundNear(site);
        else if (regroup) project.meetAt(foreman.blockPosition());
        // A new house starts plain. Whoever orders or votes for a portal sets this again.
        tasks.portals.wish(false);
        library.clear();
        return assignProject();
    }

    // ---- Owner house orders (house fix, 2026-12-19) ----------------------------------------
    // "build a house near me", "finish the house" and the desktop Replace button end here.
    // Server thread only. Reading a design file stays on the library's worker thread.
    static final int SITE_CREW = 5;
    private static final java.util.List<String> NEAR_HOMES =
            java.util.List.of("tide", "briar", "hearth", "tidewest", "briarwest", "hearthwest");
    private record SiteOrder(UUID owner, String file, BlockPos stand, net.minecraft.core.Direction facing, boolean resume, boolean own,
                             boolean portal) {}
    private SiteOrder siteOrder;
    private static final String PORTAL_AFTER = " The Nether portal goes up beside it once the house is finished.";

    /** The house is finished. If it was ordered or voted for with a portal, that is the crew's next job here. */
    private void portalNext(PortalCourt court) {
        if (!tasks.portals.wished()) return;
        tasks.portals.wish(false);
        tasks.portals.plan(court);
        Olympus.LOG.info("event=portal_planned x={} z={}", court.x(), court.z());
        live.event(null, "The house is finished. Next, someone will build its Nether portal beside it.", "started");
    }

    /** Offer a portal with the crew's own next house: none is known nearby and somebody can mine obsidian. */
    private boolean portalWorthwhile(EntityPlayerMPFake p) {
        return Portals.nearest(tasks.portals, p, PortalBook.Kind.PORTAL, 400, spot -> true) == null
                && tasks.portals.court(p.getX(), p.getZ(), 400) == null
                && active.keySet().stream().anyMatch(a -> initiative.mode(a).equals("civilization")
                        && online(a).level() == server.overworld() && FieldKit.diamondPick(online(a)));
    }

    /** The nearest finished building within 96 blocks: a crew house, a custom plan or a Studio design. */
    private PortalCourt nearestHouse(BlockPos from) {
        var courts = new java.util.ArrayList<PortalCourt>();
        for (var house : journal.settlement().buildings()) courts.add(PortalCourt.of(house));
        for (var hall : tasks.claims().halls().finished()) courts.add(new PortalCourt(hall.x(), hall.y(), hall.z(), hall.width(),
                hall.depth(), hall.x() + hall.width() / 2, hall.z()));
        for (var site : schematicArchive().finished())
            courts.add(new PortalCourt(site.x(), site.y(), site.z(), site.width(), site.length(), null, null));
        return courts.stream().filter(c -> Math.hypot(c.centerX() - from.getX(), c.centerZ() - from.getZ()) <= 96)
                .min(java.util.Comparator.comparingDouble(c -> Math.hypot(c.centerX() - from.getX(), c.centerZ() - from.getZ())))
                .orElse(null);
    }

    /** "add a nether portal to the house". */
    String portalBeside(ServerPlayer sender, String alias) {
        if (sender.level() != server.overworld()) throw new IllegalStateException("Ask me that in the Overworld, near the house.");
        var house = nearestHouse(sender.blockPosition());
        if (house == null) return "I don't know a finished house within 96 blocks of you. Say “build a nether portal here” "
                + "for one where you are, or “build a house with a nether portal” for both.";
        var middle = LandmarkSight.point(BlockPos.containing(house.centerX(), house.y(), house.centerZ()));
        var standing = tasks.portals.nearest(PortalBook.Kind.PORTAL, Portals.dimension(sender), middle,
                Math.max(house.width(), house.depth()) / 2.0 + PortalCourt.REACH, spot -> true);
        if (standing != null) return "That house already has one. " + PortalBook.reply(standing, LandmarkSight.point(sender.blockPosition()));
        var builder = tasks.portalBuilder();
        if (builder != null) return builder.alias() + " is already out working on a portal.";
        String reply = request(sender, alias, WorkOrder.NETHER_PORTAL, 0, null, 0, house);
        // A named agent who is busy says so instead of starting.
        if (tasks.portalBuilder() == null) return reply;
        // Kept until it stands: the crew returns to it if this attempt is interrupted.
        tasks.portals.plan(house);
        return reply + ". It goes beside the house.";
    }

    private boolean ownerHouse;
    private int nearHomes;

    private boolean projectMember(Agent agent) {
        if (project != null && project.working(agent)) return true;
        if (schematic != null && schematic.active() && schematic.snapshot().workers().contains(agent.alias())) return true;
        return custom != null && custom.active() && custom.snapshot().workers().contains(agent.alias());
    }

    private String activeProjectName() {
        if (project != null && project.active()) return project.snapshot().name();
        if (schematic != null && schematic.active()) return schematic.snapshot().name();
        return custom != null && custom.active() ? custom.snapshot().name() : "the project";
    }

    /** Stop the active project for the owner's own build. Placed blocks and receipts stay for "finish the house". */
    String replaceProject() {
        if (!building()) throw new IllegalStateException("No active project");
        String name = activeProjectName();
        autoProject = houseSurvey = false;
        ownerHouse = true;
        var crew = active.keySet().stream().filter(this::projectMember).toList();
        // Cancelling one builder ends a house and frees the rest, so count the crew first.
        int stopped = crew.size();
        boolean house = project != null && project.active(), design = schematic != null && schematic.active();
        boolean begun = house && project.placed() > 0 || design && schematic.verified() > 0;
        callOff(() -> {
            for (var agent : crew) if (projectMember(agent) && tasks.busy(agent)) tasks.cancel(agent, online(agent));
        });
        // The crew returns to an unfinished house by itself. Not to one the owner replaced.
        var entry = journal.latest();
        if (house && entry != null && project != null && project.recorded(entry)) setAside.add(entry.x(), entry.y(), entry.z());
        if (design) setAside.add(schematic.corner().getX(), schematic.corner().getY(), schematic.corner().getZ());
        Olympus.LOG.info("event=project_replaced name={} stopped={} active={}", name, stopped, building());
        return "Stopped " + name + " and freed " + (stopped == 1 ? "its builder" : "its " + stopped + " builders") + ". "
                + (begun ? "Its placed blocks stay. Say \"finish the house\" to return to it later." : "It had no blocks yet.");
    }

    /** From this far away residents still come back to a house on hold. The walk takes about a minute. */
    private static final int RETURN_REACH = 128;
    /** Somebody with a load of timber is worth waiting a little longer for than starting to look for trees again. */
    private static final int LOADED_REACH = 192;
    private java.util.List<Agent> recruit(BlockPos center, int max) { return recruit(center, max, 1, false); }

    /**
     * Free residents near a site, rather idle ones. Autonomous work is taken only at a safe checkpoint, and only when
     * at least {@code min} can come. Someone who carries timber is asked first, someone up in a tree, underground or
     * who failed a house before last.
     * @param own the crew's own return to a house. It leaves residents alone who are not in Civilization mode.
     */
    private java.util.List<Agent> recruit(BlockPos center, int max, int min, boolean own) {
        var ranked = new java.util.ArrayList<Agent>();
        var occupied = new java.util.ArrayList<Agent>();
        // The crew's own return can wait for people who work farther out.
        int reach = own ? RETURN_REACH : 90;
        for (var agent : active.keySet()) {
            if (own && !initiative.mode(agent).equals("civilization")) continue;
            if (paused.contains(agent) || conversations.pending(agent) || !reflexes.state(agent).isEmpty()
                    || initiative.onExpedition(agent) || projectMember(agent)) continue;
            var p = online(agent);
            if (walledIn(agent, p)) continue;
            if (p.level() != server.overworld() || !p.onGround() || p.isInLiquid() || p.getHealth() <= 6
                    || Protection.blocked(p.level(), p.blockPosition())) continue;
            int far = own && HouseTimber.boards(MenuActions.inventory(p)) >= HouseDuty.LOAD ? LOADED_REACH : reach;
            if (p.blockPosition().distSqr(center) > far * far) continue;
            if (tasks.busy(agent) && !tasks.surveyingTimber(agent, independentForage.get(agent))) {
                var job = tasks.job(agent);
                if (job == null || !job.yieldForRetreat(p)) {
                    occupied.add(agent);
                    continue;
                }
            }
            ranked.add(agent);
        }
        ranked.sort(java.util.Comparator.comparingDouble(a -> (tasks.busy(a) ? 20 : 0)
                + HouseDuty.effort(Math.sqrt(online(a).blockPosition().distSqr(center)),
                        approachFailures.getOrDefault(a, 0), TreeDescent.stranded(online(a)), !surfaced(online(a)),
                        HouseTimber.boards(MenuActions.inventory(online(a))))));
        if (ranked.size() < min) {
            // Three busy people are hardly ever between two steps in the same tick. Ask the nearest to wait for each other.
            if (own && ranked.size() + occupied.size() >= min) {
                occupied.sort(java.util.Comparator.comparingDouble(a -> Math.sqrt(online(a).blockPosition().distSqr(center))
                        + (surfaced(online(a)) ? 0 : 120)));
                java.util.stream.Stream.concat(ranked.stream(), occupied.stream()).limit(min)
                        .forEach(a -> standby.put(a, server.getTickCount() + 3 * HouseDuty.RECHECK));
            }
            return java.util.List.of();
        }
        if (own) standby.clear();
        var crew = java.util.List.copyOf(ranked.subList(0, Math.min(max, ranked.size())));
        for (var agent : crew) if (tasks.busy(agent)) tasks.cancel(agent, online(agent));
        return crew;
    }

    /** Found no way to a site from about here. Such a builder is not asked again before getting out. */
    private boolean walledIn(Agent agent, ServerPlayer p) {
        var end = deadEnds.get(agent);
        if (end == null) return false;
        if (HouseDuty.stillStuck(p.blockPosition().distSqr(end.at()), server.getTickCount() - end.tick())) return true;
        deadEnds.remove(agent);
        return false;
    }

    private static java.nio.file.Path blueprints() { return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir(); }

    /**
     * "build a house near me". The owner's newest Studio export is built in front of them by up to
     * five free residents. Without one, three residents build a generated Studio cottage nearby,
     * rotating Tide, Briar, Hearth and their west-door variants. An automatic settlement house yields.
     *
     * @param portal put a Nether portal beside it once it is finished
     */
    String houseNear(ServerPlayer owner, boolean simple, boolean portal) {
        if (!Olympus.canRequest(owner) || owner.isSpectator() || !owner.isAlive() || owner.level() != server.overworld())
            throw new IllegalStateException("A living Overworld player with a work permit can order a house.");
        if (stopped) throw new IllegalStateException("Agents are stopped. Resume them first.");
        checkChatRate(owner, false);
        // A flying owner means the ground under them.
        var stand = owner.onGround() ? owner.blockPosition() : ground(owner.blockPosition(), 0, 64);
        if (stand == null) throw new IllegalStateException("Stand or fly over the dry ground where the house should go.");
        return orderHouse(owner.getUUID(), stand, owner.getDirection(), simple, portal);
    }

    /** The order itself, after the owner's permission checks. The smoke suite starts here. */
    private String orderHouse(UUID requester, BlockPos stand, net.minecraft.core.Direction facing) {
        return orderHouse(requester, stand, facing, false, false);
    }

    private String orderHouse(UUID requester, BlockPos stand, net.minecraft.core.Direction facing, boolean simple, boolean portal) {
        if (building() && !autoProject && !ownReturn) return "The crew is building " + activeProjectName()
                + ". Finish it, or stop it with Replace in Projects, before ordering another house.";
        if (library.loading()) throw new IllegalStateException("Wait for the current plan to finish loading");
        admitRequest(requester);
        String replaced = building() ? replaceProject() + " " : "";
        ownerHouse = true;
        siteOrder = null; // an earlier order that was still waiting for builders
        wanted = null;
        wish = null;
        duty.drop();
        var owner = server.getPlayerList().getPlayer(requester);
        var design = simple ? null : StudioDesigns.newest(blueprints());
        if (design != null) {
            library.recipes(SchematicRecipes.capture(server));
            library.preview(design);
            siteOrder = new SiteOrder(requester, design, stand, facing, false, false, portal);
            wish = siteOrder;
            tried.clear();
            cutOff = 0;
            siteDue = siteTries = 0;
            Olympus.LOG.info("event=house_near design={} at={} facing={}", design, stand.toShortString(), facing.getName());
            return replaced + "Checking your Studio design " + StudioDesigns.title(design)
                    + ". The crew builds it in front of you as soon as the plan is ready."
                    + (portal ? PORTAL_AFTER : "");
        }
        String style = NEAR_HOMES.get(Math.floorMod(journal.settlement().completed().size() + nearHomes++, NEAR_HOMES.size()));
        String title = Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
        var choice = StudioHouses.commission(new BlueprintLibrary.Selection(title, Blueprint.cottage(style, 7, 7, "oak", -1)),
                live.palette().choices().woods());
        // The crew meets on the ground there, not at the owner's height above or inside a slope.
        var ahead = ground(stand.relative(facing, 8), 8, 8);
        var at = ahead == null ? stand : ahead;
        // On a slope or beside the protected spawn, the levelest ground mapped nearby saves the crew a wasted search.
        tried.clear();
        var level = levelGround(at, 13, 24);
        if (level != null) at = level;
        var site = new FoundingSite(at.getX(), at.getY(), at.getZ());
        if (library.hasPlan()) library.clear();
        Olympus.LOG.info("event=house_near design={} at={}", title, at.toShortString());
        var crew = recruit(at, 3, 3, false);
        if (crew.size() < 3) {
            want(choice, site, requester);
            tasks.portals.wish(portal);
            duty.waiting("it needs three free builders on solid ground within 90 blocks", server.getTickCount());
            return replaced + "A " + title + " is planned near you. It starts as soon as three builders are free within 90 blocks."
                    + (portal ? PORTAL_AFTER : "");
        }
        String status = startProject(crew.get(0), crew.get(1), crew.get(2), owner, choice, site);
        want(choice, site, requester);
        tasks.portals.wish(portal);
        return replaced + (simple ? "" : "No Studio design is saved, so ") + String.join(", ", crew.stream().map(Agent::alias).toList())
                + " will build a " + title + " near you. " + status + (portal ? PORTAL_AFTER : "");
    }

    /** Dry standable ground in this column, looking up at most {@code up} and down at most {@code down} blocks. */
    private BlockPos ground(BlockPos at, int up, int down) {
        var level = server.overworld();
        for (int i = 0; i <= Math.max(up, down); i++) for (int dy : i == 0 ? new int[]{0} : new int[]{-i, i}) {
            if (dy > up || -dy > down) continue;
            var feet = at.above(dy);
            if (!level.isLoaded(feet) || !level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.below()).isEmpty()) continue;
            if (level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), net.minecraft.core.Direction.UP)
                    && level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                    && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()) return feet.immutable();
        }
        return null;
    }

    // ---- An unfinished house stays the crew's job (house fix, 2026-12-21) -------------------

    /** Remember a player's house until its first block stands. After that its receipts say where to continue. */
    private void want(BlueprintLibrary.Selection plan, FoundingSite site, UUID owner) {
        if (plan == null || !plan.plan().house()) return;
        duty.drop();
        wanted = new Wanted(plan, site, owner);
        cutOff = strays = 0;
        chosen = spot = null;
        tried.clear();
    }

    private boolean callingOff;

    /** Cancel builders on a player's word. The house does not look for another crew. */
    private void callOff(Runnable cancel) {
        boolean nested = callingOff;
        callingOff = true;
        try {
            cancel.run();
        } finally {
            callingOff = nested;
        }
        wanted = null;
        wish = null;
        siteOrder = null;
        duty.drop();
    }

    /** The latest house with a recorded site that is not finished, unless the owner set it aside. */
    private ProjectJournal.Entry unfinishedHouse() {
        var entry = journal.latest();
        return entry == null || entry.state().equals("built") || setAside.contains(entry.x(), entry.y(), entry.z())
                || entry.cells().stream().noneMatch(b -> b.role() == Blueprint.Role.DOOR) ? null : entry;
    }

    /** The owner's latest unfinished Studio design, or a schematic that stopped in this session. */
    private SchematicArchive.Site unfinishedStudio() {
        SchematicArchive.Site site;
        try {
            site = schematicArchive().latestUnfinished();
        } catch (IllegalStateException unreadable) {
            return null; // reported when the owner uses the archive
        }
        if (site == null || setAside.contains(site.x(), site.y(), site.z())) return null;
        return site.name().startsWith("Studio-") || schematic != null && !schematic.active() && !schematic.built() ? site : null;
    }

    /** Tell the owner in chat and in the live feed. The same line is not repeated within a minute. */
    private void tellHouse(String text) {
        int tick = server.getTickCount();
        if (text.equals(houseNote) && tick - houseNoteAt < 1200) return;
        houseNote = text;
        houseNoteAt = tick;
        live.event(null, clip(text, 200), "deferred");
        for (var player : server.getPlayerList().getPlayers())
            if (Olympus.authorized(player)) player.sendSystemMessage(Component.literal(text));
    }

    private static String clip(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length - 3).strip() + "...";
    }

    /** A crew ended short of a finished house. Say why, and have another crew take over after a pause. */
    private void houseStopped(BaseProject house, Tasks.Completion result) {
        if (callingOff || stopped) return;
        int tick = server.getTickCount();
        String who = result.agent().alias();
        boolean died = result.agent().equals(lost);
        // Whoever is walled in or cut off gets no nearer by being asked again. Prefer people from farther away.
        if (result.status().equals("failed")) approachFailures.merge(result.agent(), HouseDuty.lost(result.detail()) ? 3 : 1, Integer::sum);
        var stuck = died || !result.status().equals("failed") || !HouseDuty.unreachable(result.detail()) ? null
                : onlineOrNull(result.agent());
        if (stuck != null) deadEnds.put(result.agent(), new DeadEnd(stuck.blockPosition(), tick));
        var entry = journal.latest();
        boolean recorded = entry != null && house.recorded(entry);
        if (recorded) wanted = null;
        else if (wanted != null && house.sought() != null) {
            boolean lostWay = !died && HouseDuty.unreachable(result.detail());
            chosen = house.sought();
            // A place somebody else did get to is fine. Look elsewhere when it has no room or nobody found a way.
            if (!died && house.rejectedSurvey() || lostWay && (!house.reached() || ++strays > 2)) {
                if (lostWay) cutOff++;
                tried.add(new StudioSite.Origin(chosen.getX(), chosen.getY(), chosen.getZ()));
                chosen = null;
                strays = 0;
            }
        }
        if (wanted == null && !(recorded && house.house()) && !(autoProject && entry == null)) {
            tellHouse(house.title() + " stopped at " + house.placed() + " of " + house.total() + " blocks: "
                    + HouseDuty.explain(who, result.status(), result.detail(), died) + ".");
            return;
        }
        duty.stopped(who, result.status(), result.detail(), died, house.placed(), tick);
        Olympus.LOG.info("event=house_on_hold house=\"{}\" placed={} total={} attempts={} reason=\"{}\"", house.title(),
                house.placed(), house.total(), duty.attempts(), duty.reason());
        tellHouse(duty.notice(house.title(), house.placed(), house.total(), tick));
    }

    /** One worker on a Studio design or other schematic is done. The last one leaving it unfinished puts it on hold. */
    private void siteWorker(SchematicBuild build, Tasks.Completion result) {
        boolean died = result.agent().equals(lost);
        build.finished(result);
        if (result.status().equals("failed")) approachFailures.merge(result.agent(), 1, Integer::sum);
        if (build.active() || build != schematic || callingOff || stopped) return;
        if (build.built()) {
            duty.drop();
            approachFailures.clear();
            portalNext(build.court());
            return;
        }
        int tick = server.getTickCount();
        if (build.clicks() > 0) wish = null;
        else if (wish != null && !build.reached()) {
            tried.add(new StudioSite.Origin(build.center().getX(), build.center().getY(), build.center().getZ()));
            cutOff += 2; // a whole crew looked for a way, not one builder
        }
        boolean material = build.reason().startsWith("needs supplied ");
        duty.stopped(result.agent().alias(), "failed", build.reason().isEmpty() ? result.detail() : build.reason(),
                died, build.verified(), tick);
        if (material) duty.because(build.handouts().isEmpty()
                ? "the crew found no " + build.reason().substring(15).replaceFirst(" x\\d+$", "").replace('_', ' ') + " nearby"
                : HouseDuty.shopping(build.handouts()).replaceFirst("\\.$", ""));
        else if (!died) duty.because(duty.reason() + (build.handouts().isEmpty() ? ""
                : ". " + HouseDuty.shopping(build.handouts()).replaceFirst("\\.$", "")));
        if (!died && !build.scarce().isEmpty()) duty.because(duty.reason() + ". It found no "
                + String.join(" or ", build.scarce()).replace('_', ' ') + " nearby");
        Olympus.LOG.info("event=house_on_hold house=\"{}\" placed={} total={} attempts={} reason=\"{}\"", build.title(),
                build.verified(), build.total(), duty.attempts(), duty.reason());
        tellHouse(duty.notice(build.title(), build.verified(), build.total(), tick));
    }

    /** Another crew takes over the house on hold: the owner's order, the recorded site, or the Studio design. */
    private boolean returnToHouse(int tick) {
        if (!duty.due(tick) || building() || roofing || stopped || interruptedGallery != null || siteOrder != null
                || library.loading() || library.hasPlan() || autoProject && journal.latest() == null) return false;
        duty.retry(tick);
        try {
            if (wanted != null) {
                var order = wanted;
                var place = order.site().point();
                // Nobody asked for a first home at one place, so it goes where the ground and the builders are.
                boolean fresh = chosen == null, anywhere = order.owner() == null && founding == null;
                if (fresh && (spot == null || tick >= spotDue || spotTried != tried.size() + cutOff)) {
                    // The search reads thousands of columns. While the crew gathers, one answer serves for half a minute.
                    spot = nextPlace(place, 13, anywhere);
                    spotDue = tick + 600;
                    spotTried = tried.size() + cutOff;
                }
                var at = fresh ? spot : chosen;
                var crew = recruit(at, 3, 3, true);
                // Somebody found no way there already, and the others have wandered off. Do not wait for them to come back.
                if (crew.size() < 3 && cutOff >= 1 && active.keySet().stream().filter(a -> !paused.contains(a)
                        && initiative.mode(a).equals("civilization") && online(a).level() == server.overworld()
                        && online(a).blockPosition().distSqr(at) <= RETURN_REACH * RETURN_REACH).count() < 3) {
                    cutOff = Math.max(2, cutOff);
                    chosen = null;
                }
                if (crew.size() < 3) throw new IllegalStateException("it needs three free builders on solid ground within "
                        + RETURN_REACH + " blocks");
                boolean portal = tasks.portals.wished();
                startProject(crew.get(0), crew.get(1), crew.get(2),
                        order.owner() == null ? null : server.getPlayerList().getPlayer(order.owner()),
                        order.plan(), new FoundingSite(at.getX(), at.getY(), at.getZ()));
                tasks.portals.wish(portal);
                wanted = order;
                if (order.owner() == null) {
                    project.allowSettlementStyle();
                    ownReturn = true;
                }
                Olympus.LOG.info("event=house_resumed house=\"{}\" at={} attempt={} workers={}", order.plan().name(),
                        at.toShortString(), duty.attempts(), crew.stream().map(Agent::alias).toList());
                if (fresh && order.owner() != null && at.distSqr(place) > 16 * 16) tellHouse(moved(order.plan().name(), at, place));
                else live.event(null, String.join(", ", crew.stream().map(Agent::alias).toList()) + " are taking over the "
                        + order.plan().name() + ".", "started");
                return true;
            }
            if (wish != null && schematic != null && schematic.abandon()) {
                var order = wish;
                var at = nextPlace(order.stand(), 17, false);
                library.recipes(SchematicRecipes.capture(server));
                library.preview(order.file());
                siteOrder = new SiteOrder(order.owner(), order.file(), at, order.facing(), false, true, order.portal());
                siteDue = siteTries = 0;
                duty.started();
                if (at.distSqr(order.stand()) > 16 * 16) tellHouse(moved(StudioDesigns.title(order.file()), at, order.stand()));
                return true;
            }
            var entry = unfinishedHouse();
            if (entry != null) {
                var crew = GalleryEntrance.paid(entry) == null ? java.util.List.<Agent>of() : replacementCrew(entry, 300, false);
                if (crew.size() == 3) continueHouse(entry, crew);
                else resumeSite(entry, true);
                ownReturn = true;
                Olympus.LOG.info("event=house_resumed house=\"{}\" receipts={} attempt={} workers={}", entry.name(),
                        entry.verified().size(), duty.attempts(), project.builders().stream().map(Agent::alias).toList());
                live.event(null, String.join(", ", project.builders().stream().map(Agent::alias).toList())
                        + " are taking over the unfinished " + entry.name() + ".", "started");
                return true;
            }
            var site = unfinishedStudio();
            if (site == null) {
                duty.drop();
                return false;
            }
            reopenStudio(null, site);
            duty.started();
            return true;
        } catch (IllegalArgumentException impossible) {
            duty.drop();
            tellHouse("The unfinished house can't be continued: " + impossible.getMessage());
        } catch (IllegalStateException busy) {
            duty.waiting(busy.getMessage().replaceFirst("\\.$", ""), tick);
        }
        return false;
    }

    /**
     * The first home waits for three residents who happen to be free side by side. When two such crews found no plot,
     * or none came together for a while, call three to the levelest ground they know, as for a house the owner ordered.
     */
    private void callFoundingCrew(int tick) {
        long residents = active.keySet().stream().filter(a -> !paused.contains(a) && initiative.mode(a).equals("civilization")
                && online(a).level() == server.overworld()).count();
        if (stopped || ownerHouse || roofing || wanted != null || wish != null || siteOrder != null || building()
                || journal.latest() != null || interruptedGallery != null || library.loading() || library.status() != null
                || custom != null || schematic != null || journal.settlement().pending() > 0 || residents < 6) {
            homeless = -1;
            return;
        }
        if (homeless < 0) homeless = tick;
        if (!HouseDuty.callCrew(surveyRotation, tick - homeless)) return;
        tried.clear();
        long began = System.nanoTime();
        var place = founding == null ? nearBuilders(BlockPos.containing(meanPlace()), 13) : founding.point();
        if (place == null) return;
        want(StudioHouses.commission(Settlement.foundingHome((int) residents, 2), live.palette().choices().woods()),
                new FoundingSite(place.getX(), place.getY(), place.getZ()), null);
        homeless = -1;
        project = null;
        autoProject = false;
        duty.waiting("it needs three free builders on solid ground within " + RETURN_REACH + " blocks", tick);
        Olympus.LOG.info("event=founding_crew_called at={} crews={} micros={}", place.toShortString(), surveyRotation,
                (System.nanoTime() - began) / 1000);
        tellHouse(wanted.plan().name() + ": the crew is meeting near " + place.toShortString() + " to build the first home.");
    }

    private net.minecraft.world.phys.Vec3 meanPlace() {
        var residents = active.keySet().stream().map(this::online).filter(p -> p.level() == server.overworld()).toList();
        var sum = net.minecraft.world.phys.Vec3.ZERO;
        for (var p : residents) sum = sum.add(p.position());
        return sum.scale(1.0 / Math.max(1, residents.size()));
    }

    /** Columns where the crew may build: outside protected areas and the protected spawn. */
    private StudioSite.Allowed allowed(int y) {
        var level = server.overworld();
        var someone = active.keySet().stream().map(this::online).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        return (x, z) -> {
            var pos = new BlockPos(x, y, z);
            return !Protection.blocked(level, pos) && (someone == null || !server.isUnderSpawnProtection(level, pos, someone));
        };
    }

    private String moved(String title, BlockPos at, BlockPos asked) {
        return (cutOff > 0 ? "Nobody found a way to where you asked. " : "There was no room where you asked. ") + "The crew will try to build "
                + title + " at " + at.toShortString() + " instead, " + (int) Math.sqrt(at.distSqr(asked)) + " blocks from there.";
    }

    /**
     * Where the next crew looks: the place the owner asked for, then level ground further round it. When two crews
     * found no way there, level ground near where three builders are close together, because those do reach it.
     */
    private BlockPos nextPlace(BlockPos asked, int size, boolean anywhere) {
        if (tried.isEmpty()) return asked;
        if (anywhere || cutOff > 1) {
            var at = nearBuilders(asked, size);
            if (at != null) return at;
        }
        var at = levelGround(asked, size, 24 + 8 * Math.min(5, tried.size()));
        if (at != null) return at;
        var shift = HouseDuty.around(tried.size());
        return charted(asked.offset(shift[0], 0, shift[1]));
    }

    /** Level ground near where three builders are close together, or a builder's own place. Null when all are away. */
    private BlockPos nearBuilders(BlockPos asked, int size) {
        var builders = active.keySet().stream().filter(a -> !paused.contains(a) && initiative.mode(a).equals("civilization")
                        && !walledIn(a, online(a)))
                .map(this::online).filter(p -> p != null && p.onGround() && p.level() == server.overworld() && !TreeDescent.stranded(p)
                        && !Protection.blocked(p.level(), p.blockPosition())
                        // A miner's height says nothing about the ground above.
                        && surfaced(p))
                .map(ServerPlayer::blockPosition).toList();
        builders = StudioSite.company(builders, asked, (a, b) -> Math.sqrt(a.distSqr(b)));
        for (var builder : builders.subList(0, Math.min(4, builders.size()))) {
            var at = levelGround(builder, size, 48);
            if (at != null) return at;
        }
        // Nothing level is mapped yet. The survey looks round a different builder each time.
        return builders.isEmpty() ? null : builders.get(tried.size() % builders.size());
    }

    /** Level ground for a house, from the shared map of what the crew has seen. Null when none is mapped in reach. */
    private BlockPos levelGround(BlockPos near, int size, int reach) {
        var homes = journal.settlement().buildings().stream()
                .map(b -> new StudioSite.Area(b.x(), b.z(), b.width(), b.depth())).toList();
        var spot = StudioSite.level(live.districtChart(), near.getX(), near.getY(), near.getZ(), size, reach, tried, homes, allowed(near.getY()));
        return spot == null ? null : new BlockPos(spot.x(), spot.y(), spot.z());
    }

    /** Not in a mine or a cave, as far as the crew's map tells. The way out of one can take minutes or fail. */
    private boolean surfaced(EntityPlayerMPFake p) {
        return !CaveAscent.minePassage(p) && Math.abs(charted(p.blockPosition()).getY() - p.getBlockY()) <= 3;
    }

    /** The recorded surface height of this column, or the given height where the crew has not looked yet. */
    private BlockPos charted(BlockPos at) {
        int feet = live.districtChart().feet(at.getX(), at.getZ());
        return feet == DistrictLayout.UNKNOWN || feet == DistrictLayout.WATER || feet == DistrictLayout.HAZARD ? at : at.atY(feet);
    }

    private void reopenStudio(UUID requester, SchematicArchive.Site site) {
        try {
            BlueprintLibrary.locate(blueprints(), site.name());
        } catch (java.io.IOException missing) {
            throw new IllegalArgumentException(StudioDesigns.title(site.name()) + " is no longer in the blueprint library.");
        }
        library.recipes(SchematicRecipes.capture(server));
        library.preview(site.name());
        siteOrder = new SiteOrder(requester, site.name(),
                new BlockPos(site.x() + site.width() / 2, site.y(), site.z() + site.length() / 2), null, true, requester == null, false);
        siteDue = siteTries = 0;
    }

    private int siteDue, siteTries;

    private void startSiteOrder() {
        var order = siteOrder;
        siteOrder = null;
        var owner = order.owner() == null ? null : server.getPlayerList().getPlayer(order.owner());
        String title = StudioDesigns.title(order.file());
        String reply;
        try {
            var plan = library.schematic();
            if (plan == null) throw new IllegalStateException(String.valueOf(library.status()));
            if (building()) throw new IllegalStateException("Another project started first");
            // In front of the owner on the levelest ground the crew has mapped within 12 blocks, the bottom
            // layer replacing the surface. With too little of the ground mapped, flush with the owner's ground.
            var center = order.resume() ? order.stand() : order.own() ? order.stand().below() : site(order, plan.width(), plan.length());
            var crew = recruit(center, SITE_CREW, 1, order.own());
            if (crew.isEmpty()) {
                // The order stands. Someone usually finishes a job within a minute or two.
                if (siteTries++ < 120) {
                    siteOrder = order;
                    siteDue = server.getTickCount() + HouseDuty.RECHECK;
                    if (siteTries == 1) tellHouse(title + " waits for a free builder on solid ground within 90 blocks of the site.");
                    return;
                }
                throw new IllegalStateException("Nobody is free on solid ground within 90 blocks of the site");
            }
            schematicBuild(crew, center);
            ownReturn = order.own() && order.resume();
            if (order.portal()) tasks.portals.wish(true);
            var handouts = schematic.handouts();
            reply = (order.resume() ? "Back to " : "Building ") + title + " with "
                    + String.join(", ", crew.stream().map(Agent::alias).toList()) + " at " + schematic.center().toShortString() + ". "
                    + (handouts.isEmpty() ? "The crew can make every material." : HouseDuty.shopping(handouts)
                    + (order.resume() ? "" : " For a house the crew makes by itself, say \"build a simple house near me\"."));
        } catch (IllegalArgumentException | IllegalStateException blocked) {
            // The preview stays in Projects, where the owner can choose a crew by hand.
            reply = "I couldn't start " + title + ". " + blocked.getMessage();
            if (order.own()) {
                // The crew's own return must not leave a preview standing that nobody asked for.
                library.clear();
                duty.restored(server.getTickCount() + HouseDuty.LONGEST);
            }
        }
        Olympus.LOG.info("event=site_order file={} resume={} result=\"{}\"", order.file(), order.resume(), reply);
        live.event(null, clip(reply, 200), building() ? "started" : "deferred");
        if (owner != null) owner.sendSystemMessage(Component.literal(reply));
    }

    private BlockPos site(SiteOrder order, int w, int l) {
        var ahead = order.stand().relative(order.facing(), Math.max(w, l) / 2 + 3);
        var homes = journal.settlement().buildings().stream()
                .map(b -> new StudioSite.Area(b.x(), b.z(), b.width(), b.depth())).toList();
        var origin = StudioSite.pick(live.districtChart(), order.stand().getX(), order.stand().getY(), order.stand().getZ(),
                ahead.getX(), ahead.getZ(), w, l, homes, allowed(order.stand().getY()));
        Olympus.LOG.info("event=studio_site stand={} origin={}", order.stand().toShortString(), origin == null ? "unmapped" : origin);
        if (origin == null) return ahead.below();
        return new BlockPos(origin.x() + (w - 1) / 2, origin.y(), origin.z() + (l - 1) / 2);
    }

    private SchematicArchive schematicArchive() {
        if (schematics == null) schematics = new SchematicArchive(server.getWorldPath(
                net.minecraft.world.level.storage.LevelResource.ROOT).resolve("olympus-schematics.json"));
        return schematics;
    }

    /** The schematic to resume: one stopped this session, else the newest unfinished receipt with no later house. */
    private SchematicArchive.Site unfinishedSchematic(ProjectJournal.Entry house) {
        var site = schematicArchive().latestUnfinished();
        if (site == null) return null;
        boolean stoppedHere = schematic != null && !schematic.active() && !schematic.built();
        return stoppedHere || house == null || house.state().equals("built") ? site : null;
    }

    private String resumeSchematic(ServerPlayer sender, SchematicArchive.Site site) {
        var center = new BlockPos(site.x() + site.width() / 2, site.y(), site.z() + site.length() / 2);
        String title = StudioDesigns.title(site.name());
        if (sender.blockPosition().distSqr(center) > 96 * 96)
            return title + " stopped at " + center.toShortString() + ". Come within 96 blocks to restart the crew.";
        if (library.loading()) throw new IllegalStateException("Wait for the current plan to finish loading");
        admitRequest(sender.getUUID());
        try {
            reopenStudio(sender.getUUID(), site);
        } catch (IllegalArgumentException missing) {
            return title + " stopped, but its design file is no longer in the blueprint library.";
        }
        setAside.remove(site.x(), site.y(), site.z());
        return "Returning to " + title + " at " + center.toShortString() + ". The crew keeps every placed block.";
    }

    /** Any halted house: return to its recorded site with free residents and lay only the unreceipted blocks. */
    private String resumeSite(ProjectJournal.Entry entry) { return resumeSite(entry, false); }

    private String resumeSite(ProjectJournal.Entry entry, boolean own) {
        if (stopped || roofing || building() || library.loading())
            throw new IllegalStateException("Wait for the current work to finish.");
        var layout = new BuildLayout(Blueprint.receipt(entry.width(), entry.depth(), entry.cells()), false,
                entry.lockedWood() || StudioMasonry.edition(entry.name()));
        if (!layout.supported() || !layout.local().house()) throw new IllegalArgumentException("This project has no house plan to resume.");
        var at = new BlockPos(entry.x(), entry.y(), entry.z());
        var crew = recruit(at, 3, 3, own);
        if (crew.size() < 3) throw new IllegalStateException(own ? "it needs three free builders on solid ground within " + RETURN_REACH + " blocks"
                : "Need three free builders on solid ground within 90 blocks of the house.");
        releaseScouts(crew);
        clearMeeting();
        autoProject = houseSurvey = false;
        if (library.hasPlan()) library.clear();
        var plan = new BlueprintLibrary.Selection(entry.name(), layout.plan(), false, null, entry.decor(), entry.lockedWood());
        project = new BaseProject(server, tasks, crew, null, controller, plan, journal, live);
        project.continueSite(entry);
        String status = assignProject();
        return "I've called " + String.join(", ", crew.stream().map(Agent::alias).toList()) + " back to " + entry.name()
                + " at " + at.toShortString() + ". " + status;
    }

    String finishHome(ServerPlayer sender) {
        if (!Olympus.canRequest(sender) || sender.isSpectator() || !sender.isAlive() || sender.level() != server.overworld())
            throw new IllegalStateException("A living Overworld player with a work permit can resume a house.");
        checkChatRate(sender, false);
        var entry = journal.latest();
        // A design or other schematic stopped this session, or one with no later house, resumes from its receipts.
        var stoppedSchematic = building() ? null : unfinishedSchematic(entry);
        if (stoppedSchematic != null) return resumeSchematic(sender, stoppedSchematic);
        if (entry == null || entry.state().equals("built") || building()) return houseReport();
        if (sender.blockPosition().distSqr(new BlockPos(entry.x(), entry.y(), entry.z())) > 96 * 96)
            return houseReport() + " Come within 96 blocks to restart the crew.";
        admitRequest(sender.getUUID());
        setAside.remove(entry.x(), entry.y(), entry.z());
        try {
            var foreman = roster.find(entry.workers().getFirst()).orElseThrow(() -> new IllegalStateException("Missing foreman"));
            var response = continueGallery(foreman, entry.verified().size());
            if (project == null) return response;
            return "I've called " + String.join(", ", project.builders().stream().map(Agent::alias).toList())
                    + " back to the house. " + project.houseReport();
        } catch (IllegalArgumentException | IllegalStateException blocked) {
            // Not an entrance or gallery checkpoint, or its crew is busy: return to the recorded site
            // with any free residents and lay only the blocks without a receipt.
            Olympus.LOG.info("event=site_return_fallback reason=\"{}\"", blocked.getMessage());
            try {
                return resumeSite(entry, false);
            } catch (IllegalArgumentException | IllegalStateException also) {
                return houseReport() + " I couldn't restart it. " + also.getMessage();
            }
        }
    }

    String continueGallery(Agent leader, int expected) {
        var entry = journal.latest();
        if (stopped || entry == null || roofing || building() || library.loading() || library.hasPlan()
                || !entry.workers().getFirst().equals(leader.alias()) || entry.verified().size() != expected)
            throw new IllegalStateException("Check the latest project, foreman and placement count");
        var crew = entry.workers().stream().map(name -> roster.find(name)
                .orElseThrow(() -> new IllegalStateException("Original builder missing"))).toList();
        // The original name and count identify the approved record. When it
        // has a verified entrance, any free resident may relieve a busy worker.
        if (GalleryEntrance.paid(entry) != null) {
            var available = replacementCrew(entry, 300, true);
            if (!available.isEmpty()) crew = available;
            else if (!ownerExpansion && journal.settlement().pending()==0 && active.keySet().stream()
                    .filter(a -> !paused.contains(a) && initiative.mode(a).equals("civilization")).count() >= (paidSide(entry) == 0 ? 3 : 2)
                    && crew.stream().anyMatch(a -> !active.containsKey(a) || paused.contains(a)
                        || tasks.busy(a) || !reflexes.state(a).isEmpty())) {
                // A request to resume should survive a meal, fight or recovery.
                // Keep the original receipt as the authority and leave current orders alone.
                interruptedGallery=entry;
                galleryPause="Waiting for available builders";
                galleryRetry=server.getTickCount();
                assemblingSince=Math.max(0,galleryRetry-300);
                galleryRetries.reset();
                project=null;
                autoProject=houseSurvey=false;
                journal.showRecovery("Regrouping available builders at the saved house");
                return houseReport();
            }
        }
        var status = continueHouse(entry, crew);
        houseSurvey = project.builders().stream().allMatch(a -> initiative.mode(a).equals("civilization"));
        return status;
    }

    private String continueHouse(ProjectJournal.Entry entry, java.util.List<Agent> crew) {
        var entrance = entry.width() == 7 && entry.depth() == 7 ? EntranceReturn.from(entry) : GalleryEntrance.paid(entry);
        int side = entrance == null ? 0 : entrance.paidSide();
        var required = side == 0 ? crew : java.util.List.of(crew.getFirst(), crew.get(3 - side));
        var players = required.stream().map(this::ready).toList();
        var at = new BlockPos(entry.x(), entry.y(), entry.z());
        for (var member : required) {
            var p = online(member);
            if (paused.contains(member) || tasks.busy(member) && !tasks.surveyingTimber(member, independentForage.get(member))
                    || conversations.pending(member) || !reflexes.state(member).isEmpty()
                    || p.level() != server.overworld() || !p.onGround() || p.isInLiquid() || p.getHealth() <= 6
                    || p.blockPosition().distSqr(at) > 96 * 96 || Protection.blocked(p.level(), p.blockPosition()))
                throw new IllegalStateException(member.alias() + " must be free, healthy and on solid ground within 96 blocks.");
        }
        var trip = entrance == null ? GalleryReturn.from(entry, players) : null;
        releaseScouts(required);
        clearMeeting();
        autoProject = false;
        houseSurvey = false;
        var plan = new BlueprintLibrary.Selection(entry.name(), entrance == null ? trip.layout().plan() : entrance.layout().plan(),
                false, null, entry.decor(), entry.lockedWood());
        project = new BaseProject(server, tasks, crew, null, controller, plan, journal, live);
        if (entrance != null) project.continueEntrance(entrance, GalleryEntrance.lamps(MenuActions.inventory(players.getFirst())));
        else project.continueGallery(trip);
        return assignProject();
    }

    private String assignProject() {
        if (galleryPause == null) galleryRetries.reset();
        assemblingSince = -1;
        interruptedGallery = null;
        galleryPause = null;
        wanted = null;
        duty.started();
        ownReturn = false;
        for (var worker : project.builders()) assignBuilder(project, worker);
        return project.status();
    }

    private void assignBuilder(BaseProject assignment, Agent worker) {
        paused.remove(worker);
        tasks.start(worker, online(worker), UUID.randomUUID(), assignment.member(worker), result -> {
            boolean wasActive = assignment.active();
            assignment.finished(result);
            if (result.status().equals("succeeded")) initiative.finishBuilding(worker, server.getTickCount());
            if (wasActive && !assignment.active()) {
                for (var member : assignment.builders()) initiative.finishBuilding(member, server.getTickCount());
                if (assignment.built()) {
                    if (journal.latest() != null) portalNext(PortalCourt.of(new Settlement.Building(journal.latest())));
                    nextDistrict = server.getTickCount() + 1400;
                    wanted = null;
                    duty.drop();
                    approachFailures.clear();
                    meetingTrips.clear();
                    assignment.reportGoals(initiative);
                } else if (project == assignment && (houseSurvey || autoProject) && !ownerExpansion && !stopped
                        && initiative.mode(worker).equals("civilization") && GalleryEntrance.paid(journal.latest()) != null) {
                    var saved = journal.latest();
                    var reason = assignment.regroupAfterRoof()
                            ? galleryRetries.afterRoof(saved.verified().size())
                            : galleryRetries.schedule(saved.verified().size(), result.status(), result.detail());
                    if (reason != null) {
                        interruptedGallery = saved;
                        galleryPause = worker.alias() + " " + reason;
                        galleryRetry = server.getTickCount() + galleryRetries.delay();
                        journal.showRecovery(galleryPause + ". Regrouping at the saved house");
                        live.event(worker, galleryPause + ". We'll resume from block " + saved.verified().size() + ".", "deferred");
                        Olympus.LOG.info("event=gallery_regroup worker={} receipts={} delay={}",
                                worker.alias(), saved.verified().size(), galleryRetries.delay());
                        houseSurvey = false;
                        autoProject = false;
                        project = null;
                    }
                }
                if (project == assignment && !assignment.built()) houseStopped(assignment, result);
            }
        });
    }

    String expand(int count) {
        if (count > 0 && stopped) throw new IllegalStateException("Resume Olympus before scheduling work");
        String result = journal.settlement().expand(count);
        clearMeeting();
        ownerExpansion = true;
        return result;
    }

    String finishRoof(Agent agent) {
        var player = ready(agent);
        if (roofing || building() || library.loading() || library.hasPlan()
                || conversations.pending(agent) || tasks.busy(agent) || !reflexes.state(agent).isEmpty()
                || paused.contains(agent) || Protection.blocked(player.level(), player.blockPosition()))
            throw new IllegalStateException("Need an idle original builder with no other project or preview");
        var job = new RoofRecovery(tasks, journal, agent.alias(), player);
        project = null;
        roofing = true;
        journal.showRecovery("build");
        tasks.start(agent, player, UUID.randomUUID(), job, result -> {
            roofing = false;
            journal.showRecovery(journal.latest().state().equals("built") ? "built" : "halted during roof work");
            Olympus.LOG.info("event=roof_end agent={} status={} verified={}/{}", agent.alias(), result.status(),
                    journal.latest().verified().size(), journal.latest().cells().size());
        });
        return agent.alias() + " resuming the recorded roof";
    }

    String maintain(Agent agent, boolean enabled) { return maintenance.set(agent, enabled); }

    String packFurnace(ServerPlayer operator) {
        if (stopped || operator == null || operator instanceof EntityPlayerMPFake || !operator.isAlive()
                || operator.isSpectator() || operator.level() != server.overworld())
            throw new IllegalStateException("Resume the crew and aim at a field furnace in the Overworld.");
        return tasks.claims().kilns.authorize(tasks.claims(),operator);
    }

    String repair(Agent agent, BlockPos pos) {
        if (roofing || building()) throw new IllegalStateException("Finish the active project first");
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
        var player = ready(agent);
        if (paused.contains(agent) || !reflexes.state(agent).isEmpty() || project != null && project.working(agent))
            throw new IllegalStateException("Choose a free builder first.");
        if (!paused.contains(agent) && reflexes.state(agent).isEmpty()) releaseScouts(java.util.List.of(agent));
        if (tasks.busy(agent)) throw new IllegalStateException("This worker is busy. Pick a free builder.");
        return district.direct(agent,player,kind,pos,direction,length);
    }

    String district(ServerPlayer sender, String focus) {
        if (!Olympus.authorized(sender)) throw new IllegalStateException("Town planning needs the local owner.");
        if (focus.equals("stop")) {
            district.stop(this::online);
            return "Town projects stopped.";
        }
        if (focus.equals("status")) return district.status();
        if (stopped || sender.level() != server.overworld() || !sender.isAlive())
            throw new IllegalStateException("Start the crew and select a site in the Overworld.");
        if (district.pending()) throw new IllegalStateException("Astra is reviewing a site already.");
        checkChatRate(sender,false);
        var at = sender.blockPosition();
        var layout = DistrictLayout.survey(focus,at,sender.getDirection(),journal.settlement().buildings(),live.districtChart());
        var architect = active.keySet().stream().filter(a -> !paused.contains(a) && online(a).level() == server.overworld()
                && online(a).isAlive() && !conversations.pending(a))
                .min(java.util.Comparator.comparingDouble(a -> online(a).blockPosition().distSqr(at)))
                .orElseThrow(() -> new IllegalStateException("Bring a builder online first."));
        district.submit(new DistrictReview(controller,architect,online(architect),sender.getUUID(),layout,live,
                active.keySet().stream().map(this::online).filter(p -> p.level() == server.overworld()).toList()));
        return "Astra is reviewing the " + focus + " site at " + at.toShortString() + ". Say “stop town work” to cancel.";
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

    ChatTriage triage() { return conversations.triage(); }

    String inbox(Agent agent, String encoded) {
        var session = active.get(agent);
        var player = stopped || paused.contains(agent) || session == null ? null : session.player();
        return conversations.desktop(agent, player, encoded, roofing || building());
    }

    String architect(Agent agent, ServerPlayer sender, String brief) {
        if (roofing || building()) throw new IllegalStateException("Finish the active project first");
        if (paused.contains(agent)) throw new IllegalStateException("Resume this agent first");
        return conversations.ask(agent, ready(agent), sender, "design", brief);
    }

    private int nextSpeaker;
    private final Map<java.util.UUID, Integer> lastChat = new LinkedHashMap<>();

    String greet(ServerPlayer sender, String body) {
        var members = roster.members();
        for (int i = 0; i < members.size(); i++) {
            int index = (nextSpeaker + i) % members.size();
            Agent agent = members.get(index);
            if (!active.containsKey(agent) || paused.contains(agent) || (conversations.pending(agent) && !PlayerChat.factual(body))) continue;
            var player = active.get(agent).player();
            if (player == null || server.getPlayerList().getPlayer(agent.id()) != player
                    || !player.isAlive() || !Survival.allowed(agent, player)) continue;
            nextSpeaker = (index + 1) % members.size();
            return Olympus.authorized(sender) ? talk(agent, sender, body) : playerChat(agent, sender, body);
        }
        throw new IllegalStateException("No one is free to talk right now");
    }

    String rally(ServerPlayer sender, String alias) {
        if (!Olympus.canRequest(sender)) throw new IllegalStateException("Meeting up needs a local request permit.");
        if (stopped || !sender.isAlive() || sender.isSpectator() || sender.level() != server.overworld()
                || !sender.onGround() || sender.isInLiquid() || sender.isOnFire()
                || Protection.blocked(sender.level(), sender.blockPosition()))
            return "Choose a safe spot on solid ground in the Overworld while work is enabled.";
        var owner = sender.getUUID();
        var current = rallies.get(owner);
        if (current != null) return current.status() + " Say cancel my request to move the meeting.";
        boolean group = alias == null || alias.equalsIgnoreCase("everyone") || alias.equalsIgnoreCase("crew");
        var rally = new Rally(sender, server.getTickCount());
        for (Agent agent : active.keySet()) {
            if (!paused.contains(agent) && (group || agent.alias().equalsIgnoreCase(alias))) rally.waiting.add(agent);
        }
        if (rally.waiting.isEmpty()) return "No requested teammate is online and unpaused.";
        admitRequest(owner);
        rallies.put(owner, rally);
        invite(rally);
        return rally.status() + " Say my request for progress or cancel my request to release us.";
    }

    private void invite(Rally rally) {
        for (var agent : java.util.List.copyOf(rally.waiting)) {
            if (!active.containsKey(agent) || paused.contains(agent)) {
                rally.waiting.remove(agent);
                continue;
            }
            var p = active.get(agent).player();
            if (server.getPlayerList().getPlayer(agent.id()) != p || !p.isAlive() || !Survival.allowed(agent, p)
                    || p.level() != server.overworld() || p.blockPosition().distSqr(rally.point) > 96 * 96
                    || !p.onGround() || p.getHealth() <= 6 || p.isInLiquid() || p.isOnFire()
                    || p.containerMenu != p.inventoryMenu || Protection.blocked(p.level(), p.blockPosition())
                    || !reflexes.state(agent).isEmpty() || project != null && project.working(agent)
                    || tasks.busy(agent) && !tasks.surveyingTimber(agent, independentForage.get(agent))) continue;
            var id = UUID.randomUUID();
            tasks.start(agent, p, id, rally.join(agent, id), result -> {
                rally.finish(agent);
                initiative.nextDecision(agent, server.getTickCount());
            });
        }
    }

    private void advanceRallies() {
        int tick = server.getTickCount();
        for (var owner : java.util.List.copyOf(rallies.keySet())) {
            var rally = rallies.get(owner);
            var sender = server.getPlayerList().getPlayer(owner);
            boolean valid = !stopped && rally.valid(sender, tick);
            if (!valid || rally.complete(tick) && rally.traveling.isEmpty()) {
                releaseRally(owner, rally);
                if (sender != null && Olympus.canRequest(sender) && !stopped)
                    sender.sendSystemMessage(Component.literal("Meeting ended. " + rally.status()));
            } else if (tick % 10 == 0 && !rally.waiting.isEmpty()) invite(rally);
        }
    }

    private void releaseRally(UUID owner, Rally rally) {
        rallies.remove(owner);
        rally.closeInvites();
        for (var agent : java.util.List.copyOf(rally.traveling.keySet()))
            if (tasks.current(agent, rally.traveling.get(agent)) && active.containsKey(agent))
                tasks.cancel(agent, active.get(agent).player());
    }

    private void admitRequest(UUID owner) {
        if (supplies.active(owner)) throw new IllegalStateException(supplies.status(owner)+" · Say cancel my request to stop.");
        if (rallies.containsKey(owner)) throw new IllegalStateException("We're regrouping. Say cancel my request to release us.");
        jobs.admit(owner, server.getTickCount());
    }

    /** Bind a movement request to the actual signed speaker, never a name supplied by a model. */
    String escort(ServerPlayer sender, String alias, boolean end) {
        if (!Olympus.canRequest(sender)) throw new IllegalStateException("Following needs a local request permit.");
        boolean any = alias == null || alias.equalsIgnoreCase("everyone") || alias.equalsIgnoreCase("crew");
        var named = any ? null : roster.find(alias).orElseThrow(() -> new IllegalArgumentException("Unknown crew member."));
        var requester = sender.getUUID();
        var assigned = jobs.current(requester);
        if (end) {
            if (assigned == null || !any && !assigned.equals(named) || !tasks.skill(assigned).equals("follow"))
                return "I couldn't find a matching follow request from you.";
            return requestStatus(sender, true);
        }
        if (stopped || !sender.isAlive() || sender.isSpectator()) throw new IllegalStateException("Work is stopped or player unavailable.");
        admitRequest(requester);
        Agent selected = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (var agent : active.keySet()) {
            if (!any && !agent.equals(named)) continue;
            var p = active.get(agent).player();
            if (paused.contains(agent) || !reflexes.state(agent).isEmpty() || project != null && project.working(agent)
                    || tasks.busy(agent) && !tasks.current(agent, independentForage.get(agent))
                    || !p.onGround() || !Survival.allowed(agent, p) || !Follow.visible(p, sender)
                    || Protection.blocked(p.level(), p.blockPosition()) || p.containerMenu != p.inventoryMenu) continue;
            if (p.distanceToSqr(sender) < nearest) {
                nearest = p.distanceToSqr(sender);
                selected = agent;
            }
        }
        if (selected == null) return (named == null ? "No available teammate." : named.alias() + " is busy or out of sight.")
                + " Stand in sight within 32 blocks on safe ground and try again.";
        var agent = selected;
        var player = ready(agent);
        var action = tasks.follow(player, sender);
        jobs.started(requester, agent);
        tasks.start(agent, player, UUID.randomUUID(), action, result -> {
            jobs.finished(requester, agent);
            initiative.outcome(result, server.getTickCount());
            if (result.status().equals("failed") && server.getPlayerList().getPlayer(requester) == sender
                    && Olympus.canRequest(sender)) sender.sendSystemMessage(Component.literal(
                    agent.alias() + " stopped following you · " + result.detail()));
        });
        return agent.alias() + " is following you. Stay in sight. Say stop following me to finish.";
    }

    String requestStatus(ServerPlayer sender, boolean cancel) {
        if (!Olympus.canRequest(sender)) throw new IllegalStateException("Request permit required");
        var id=sender.getUUID();
        if (supplies.active(id)) return cancel?supplies.cancel(id):supplies.status(id);
        var rally = rallies.get(sender.getUUID());
        if (rally != null) {
            if (!cancel) return rally.status();
            releaseRally(sender.getUUID(), rally);
            return "Meeting cancelled. I've released the group.";
        }
        var agent = jobs.current(sender.getUUID());
        if (agent == null) return "No active request.";
        if (cancel) {
            tasks.cancel(agent, online(agent));
            return "Stopped your request for " + agent.alias() + ".";
        }
        return agent.alias() + " · " + state(agent);
    }

    private EntityPlayerMPFake carrier(Agent a) {
        // Requests: a player's supply order may interrupt work the agent picked for itself, never assigned work.
        if (!active.containsKey(a) || paused.contains(a) || !reflexes.state(a).isEmpty()
                || !free(a) && !tasks.surveyingTimber(a,independentForage.get(a))
                || project!=null && project.working(a)) return null;
        var p=active.get(a).player();
        return Survival.allowed(a,p) && Farm.ready(p) && p.onGround() && Protection.permits(p,p.blockPosition())
                && p.containerMenu==p.inventoryMenu?p:null;
    }

    String supply(ServerPlayer sender, String alias, SupplyRequest request) {
        if (!Olympus.canRequest(sender)) throw new IllegalStateException("Request permit required");
        if (stopped || !sender.isAlive() || sender.isSpectator())
            throw new IllegalStateException("Work is stopped or player unavailable.");
        var order=new CrewSupplies.Order(sender,request,server.getTickCount());
        boolean crew=alias==null || alias.equalsIgnoreCase("everyone") || alias.equalsIgnoreCase("crew");
        for (var a:active.keySet()) if (!paused.contains(a) && (crew || a.alias().equalsIgnoreCase(alias)))
            order.consider(a,active.get(a).player());
        // Requests: a mob drop nobody carries is hunted by the existing counted drop order instead.
        if (request.kind()==SupplyRequest.Kind.GIVE && order.carried()<request.count() && MobDrops.TABLE.containsKey(request.item())
                && request.count()<=MobDrops.MAX)
            return "Nobody is carrying "+request.label()+". "+drops(sender,alias,new MobDrops.Request(request.item(),request.count()));
        admitRequest(sender.getUUID());
        return supplies.submit(order,this::carrier,server.getTickCount());
    }

    /** A set or a list of items. One item keeps the single order and its replies. */
    String supply(ServerPlayer sender, String alias, SupplyKit kit) {
        if (kit.parts().size()==1 && kit.missed().isEmpty()) return supply(sender,alias,kit.parts().getFirst());
        if (!Olympus.canRequest(sender)) throw new IllegalStateException("Request permit required");
        if (stopped || !sender.isAlive() || sender.isSpectator())
            throw new IllegalStateException("Work is stopped or player unavailable.");
        boolean crew=alias==null || alias.equalsIgnoreCase("everyone") || alias.equalsIgnoreCase("crew");
        admitRequest(sender.getUUID());
        return supplies.submit(sender,kit,order->{
            for (var a:active.keySet()) if (!paused.contains(a) && (crew || a.alias().equalsIgnoreCase(alias)))
                order.consider(a,active.get(a).player());
        },this::carrier,server.getTickCount());
    }

    String request(ServerPlayer sender, String alias, WorkOrder order) {
        return request(sender, alias, order, 0);
    }

    /** A work order with an optional count for counted jobs such as pearls or eyes; 0 keeps the default. */
    String request(ServerPlayer sender, String alias, WorkOrder order, int count) {
        return request(sender, alias, java.util.Objects.requireNonNull(order), 0, null, count, null);
    }

    String gunpowder(ServerPlayer sender, String alias, int count) {
        if (count < 1 || count > 64) throw new IllegalArgumentException("Request 1 to 64 gunpowder.");
        return request(sender, alias, null, count, null, 0, null);
    }

    /** A counted mob-drop order from chat. Gunpowder keeps its own daytime order. */
    String drops(ServerPlayer sender, String alias, MobDrops.Request want) {
        if (want.item().equals("gunpowder")) return gunpowder(sender, alias, want.count());
        return request(sender, alias, null, 0, java.util.Objects.requireNonNull(want), 0, null);
    }

    /** The same order for one named agent, without a requesting player. */
    String drops(Agent agent, MobDrops.Request want) {
        return work(agent, null, null, want.item().equals("gunpowder") ? want.count() : 0,
                want.item().equals("gunpowder") ? null : want, 0, null);
    }

    /** Where the nearest portal is, from what the crew has seen for itself, or how to get one. */
    String portal(ServerPlayer sender) {
        var here = LandmarkSight.point(sender.blockPosition());
        var spot = tasks.portals.nearest(PortalBook.Kind.PORTAL, sender.level().dimension().identifier().toString(), here,
                4096, s -> true);
        return PortalBook.reply(spot, here);
    }

    /** A counted blaze rod order from chat. The count only sizes the job. */
    String rods(ServerPlayer sender, String alias, int count) {
        NetherRules.rods(count);
        return request(sender, alias, WorkOrder.BLAZE_RODS, 0, null, count, null);
    }

    private String request(ServerPlayer sender, String alias, WorkOrder order, int powder, MobDrops.Request drops, int count,
                           PortalCourt beside) {
        if (!Olympus.canRequest(sender)) throw new IllegalStateException("Request permit required");
        if (stopped || !sender.isAlive() || sender.isSpectator()) throw new IllegalStateException("Work is stopped or player unavailable.");
        admitRequest(sender.getUUID());
        boolean crew = alias == null || alias.equalsIgnoreCase("crew") || alias.equalsIgnoreCase("everyone");
        if (!crew && roster.find(alias).isEmpty()) throw new IllegalArgumentException("Unknown crew member");
        Agent selected = null;
        double best = Double.NEGATIVE_INFINITY;
        for (var agent : active.keySet()) {
            if (!crew && !agent.alias().equalsIgnoreCase(alias)) continue;
            if (paused.contains(agent) || tasks.busy(agent) && !tasks.current(agent, independentForage.get(agent))
                    || !reflexes.state(agent).isEmpty() || project != null && project.working(agent)) continue;
            var p = active.get(agent).player();
            if (p.level() != sender.level() || !p.isAlive() || !p.onGround() || !Survival.allowed(agent, p)
                    || p.distanceToSqr(sender) > 96 * 96 || Protection.blocked(p.level(), p.blockPosition())) continue;
            double fit = drops != null ? MobDropOrder.fit(p, drops) + (reflexes.combat(agent) ? 5 : -100)
                    : powder > 0
                    ? Math.min(powder, p.getInventory().countItem(net.minecraft.world.item.Items.GUNPOWDER)) * 15
                        + (reflexes.combat(agent) ? 5 : 0)
                    : jobs.score(order, p);
            double weight = fit - p.distanceTo(sender) * 0.25;
            if (selected == null || weight > best) {
                selected = agent;
                best = weight;
            }
        }
        if (selected == null && !crew) {
            var named = roster.find(alias).orElseThrow();
            if (!active.containsKey(named)) return named.alias() + " is offline.";
            var actor = active.get(named).player();
            var why = paused.contains(named) ? "I'm paused." : !actor.isAlive() ? "I'm respawning."
                    : actor.level() != sender.level() || actor.distanceToSqr(sender) > 96 * 96
                    ? "I need to be within 96 blocks of you." : tasks.busy(named) || !reflexes.state(named).isEmpty()
                    ? workReport(named) : "I need safe footing outside protected ground.";
            return "[" + named.profileName() + "] I haven't started that order. " + why;
        }
        if (selected == null) throw new IllegalStateException("No free worker on solid ground within 96 blocks. Try again after the current shift.");
        if (order == WorkOrder.NETHER && sender.level().dimension() == net.minecraft.world.level.Level.NETHER)
            return "We're already in the Nether. Say “return to the overworld” when you want to head home.";
        if (order == WorkOrder.BED) {
            var actor = ready(selected);
            var missing = BedOrder.missing(actor);
            if (!missing.isEmpty()) return "[" + selected.profileName() + "] I can't make a bed yet. " + missing;
        }
        return work(selected, order, sender, powder, drops, count, beside);
    }

    String work(Agent agent, WorkOrder order, ServerPlayer sender) {
        return work(agent, order, sender, 0, null, 0, null);
    }

    String work(Agent agent, WorkOrder order, ServerPlayer sender, int count) {
        return work(agent, java.util.Objects.requireNonNull(order), sender, 0, null, count, null);
    }

    /** A counted diamond order (1 to 64) for one agent, or for a chat request about to be matched this tick. */
    String diamonds(Agent agent, int count, ServerPlayer sender) {
        diamondCount(count);
        return work(agent, WorkOrder.DIAMONDS, sender, 0, null, 0, null);
    }

    void diamondCount(int count) {
        jobs.diamonds(DiamondOrder.checked(count), server.getTickCount());
    }

    private String work(Agent agent, WorkOrder order, ServerPlayer sender, int powder, MobDrops.Request drops, int count,
                        PortalCourt beside) {
        var player = ready(agent);
        if (paused.contains(agent) || !reflexes.state(agent).isEmpty()
                || tasks.busy(agent) && (sender == null || !tasks.current(agent, independentForage.get(agent)))
                || project != null && project.working(agent) || Protection.blocked(player.level(), player.blockPosition()))
            throw new IllegalStateException(agent.alias() + " is busy, paused or in a protected area.");
        Skill job;
        String title;
        boolean dark = player.level() == server.overworld() && MobDrops.night(player.level().getOverworldClockTime());
        if (powder > 0 && dark && reflexes.combat(agent)) drops = new MobDrops.Request("gunpowder", powder);
        if (drops != null) {
            // After dark, gunpowder comes from creepers met by creeper defense near home. By day the bow order applies.
            var home = initiative.home(agent);
            var base = home != null && home.dimension().equals(player.level().dimension().identifier().toString())
                    && home.position().distSqr(player.blockPosition()) <= 64 * 64 ? home.position() : player.blockPosition();
            var hunt = new MobDropOrder(tasks.claims(), drops, base, reflexes.combat(agent));
            initiative.collectRequested(agent, drops.title(), hunt);
            job = hunt;
            title = drops.title();
        } else if (powder > 0) {
            var collect = new GunpowderOrder(tasks.claims(), powder, reflexes.combat(agent));
            initiative.powderRequested(agent, powder, collect);
            job = collect;
            title = "Collect " + powder + " gunpowder";
        } else {
            // Endermen are hunted at night beside other hostiles; the general fight reflex must cover the hunter.
            if (order == WorkOrder.ENDER_PEARLS && !reflexes.combat(agent))
                throw new IllegalStateException(agent.alias() + " needs combat turned on to hunt endermen.");
            if (order == WorkOrder.BLAZE_RODS && count != 0) NetherRules.rods(count);
            job = beside == null ? jobs.make(order, tasks, agent, player, count) : new NetherJourney(tasks, agent, false, beside);
            // The portal goes where the player asked, not where the worker happened to be.
            if (sender != null && job instanceof NetherJourney trip) trip.near(sender.blockPosition());
            initiative.requested(agent, order, job);
            title = order.title;
        }
        UUID id = UUID.randomUUID();
        if (sender != null) jobs.started(sender.getUUID(), agent);
        tasks.start(agent, player, id, job, result -> {
            initiative.fulfilled(agent);
            if (sender == null) return;
            jobs.finished(sender.getUUID(), agent);
            if (server.getPlayerList().getPlayer(sender.getUUID()) == sender && Olympus.canRequest(sender))
                sender.sendSystemMessage(Component.literal(agent.alias() + " " + result.status() + " · " + result.detail()));
        });
        return agent.alias() + " accepted · " + title + " at " + player.blockPosition().toShortString();
    }

    String playerChat(Agent agent, ServerPlayer sender, String body) {
        if (!Olympus.canChat(sender)) throw new IllegalStateException("Player unavailable");
        if (paused.contains(agent)) throw new IllegalStateException("This agent is paused");
        checkChatRate(sender, PlayerChat.factual(body));
        var reply = conversations.playerChat(agent, ready(agent), sender, body);
        idle.attend(agent, sender, server.getTickCount());
        return reply;
    }

    private void checkChatRate(ServerPlayer sender, boolean factual) {
        int tick = server.getTickCount();
        Integer previous = lastChat.get(sender.getUUID());
        if (previous != null && tick - previous < (factual ? 2 : 20)) throw new IllegalStateException("Give me a second to reply");
        if (lastChat.size() >= 128) lastChat.remove(lastChat.keySet().iterator().next());
        lastChat.put(sender.getUUID(), tick);
    }

    String crewReport(ServerPlayer sender) {
        if (!Olympus.authorized(sender) && !Olympus.canChat(sender)) throw new IllegalStateException("Player unavailable");
        checkChatRate(sender, true);
        var lines = new java.util.StringJoiner("\n");
        for (var member : roster.members()) {
            String now = state(member);
            if (now.equals("idle")) {
                now = project != null && project.working(member) ? project.houseReport()
                        : initiative.mode(member).equals("manual") ? "waiting for an order"
                        : WorkReport.stopped(initiative.goal(member, now), tasks.report(member));
            } else {
                var activity = WorkReport.activity(now);
                if (activity != null) now = activity;
            }
            lines.add(member.alias() + " — " + now);
        }
        return lines.toString();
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
        var reply = conversations.ask(agent, ready(agent), sender, "talk", instruction);
        idle.attend(agent, sender, server.getTickCount());
        return reply;
    }

    String ask(Agent agent, ServerPlayer sender, String instruction) {
        if (ChatIntent.parse(instruction) == ChatIntent.DESIGN) return architect(agent, sender, instruction);
        if (sender != null && !Olympus.authorized(sender)) throw new IllegalStateException("Owner access required");
        if (BaseProject.requested(instruction)) {
            // Keep the requested agent on the crew. A teammate in the middle can lead a spread-out group.
            var candidates = active.keySet().stream().filter(a -> free(a) && !paused.contains(a)
                    && reflexes.state(a).isEmpty() && online(a).isAlive() && online(a).onGround()
                    && online(a).level() == server.overworld() && !Protection.blocked(online(a).level(), online(a).blockPosition()))
                    .sorted(java.util.Comparator.comparing(a -> !a.equals(agent))).toList();
            var team = nearbyCrew(candidates, agent);
            if (team.isEmpty()) throw new IllegalStateException("Need a nearby group of three idle teammates on solid ground");
            return base(team.get(0), team.get(1), team.get(2), sender);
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
        if (ledger.isEmpty()) return "No storage observed";
        return ledger.size() + " known containers | last observed " + ledger.stream().limit(3).map(c ->
                c.kind() + " " + c.dimension() + " " + c.x() + ", " + c.y() + ", " + c.z() + " "
                        + (c.opened() ? c.items() + (c.fresh() ? " · crew stock " + c.available() : " · recheck") : "unopened"))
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

    private EntityPlayerMPFake onlineOrNull(Agent agent) {
        var session = active.get(agent);
        var player = session == null ? null : session.player();
        return player != null && server.getPlayerList().getPlayer(agent.id()) == player ? player : null;
    }

    /** True while this agent is deliberately staying up tonight, for example on a phantom membrane order. */
    boolean staysUp(Agent agent) {
        var player = onlineOrNull(agent);
        return player != null && routine.staysUp(agent, player, conversations.pending(agent)
                || project != null && project.working(agent) || requestsFood(agent));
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
        if (project != null && project.working(agent)) callOff(() -> tasks.cancel(agent, player));
        else tasks.cancel(agent, player);
        initiative.delay(agent, server.getTickCount());
        return agent.alias() + " order cancelled";
    }

    String cancelAll() {
        expand(0);
        for (var owner : java.util.List.copyOf(rallies.keySet())) releaseRally(owner, rallies.get(owner));
        var busy = active.keySet().stream().filter(a -> tasks.busy(a) || conversations.pending(a)).toList();
        callOff(() -> busy.forEach(a -> { if (tasks.busy(a) || conversations.pending(a)) cancel(a); }));
        return "Cancelled " + busy.size() + " active orders";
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
        if (interruptedGallery != null && interruptedGallery.workers().contains(agent.alias())) interruptedGallery = null;
        if (pending.containsKey(agent)) return remove(agent);
        if (project != null && project.working(agent)) callOff(() -> interrupt(agent, online(agent)));
        else interrupt(agent, online(agent));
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
        district.stop(this::online);
        tasks.claims().kilns.cancelRequests();
        interruptedGallery = null;
        stopped = true;
        wanted = null;
        wish = null;
        siteOrder = null;
        duty.drop();
        supplies.clear();
        rallies.clear();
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

    private String answerQuestion(Agent speaker, String body) {
        var actor = online(speaker);
        var social = PlayerChat.social(body, actor.getHealth(), actor.getFoodData().getFoodLevel());
        if (social != null) return chat.line(speaker, social);
        if (PlayerChat.location(body)) return "I'm at " + actor.blockPosition().toShortString()
                + " in the " + actor.level().dimension().identifier().getPath().replace('_', ' ') + ". " + workReport(speaker);
        var stock = StockQuestion.parse(body);
        if (stock != null) return stock.answer(tasks.storage().snapshot(), actor.level().dimension().identifier().toString());
        if (PlayerChat.trees(body)) return tasks.claims().trees(actor);
        var wanted = PlayerChat.findBlock(body);
        if (wanted != null) {
            var at = tasks.claims().vision.locate(actor, wanted, tasks.claims());
            String resource = wanted.replace('_', ' ');
            return at == null ? "I haven't seen " + resource + " around here lately."
                    : "We spotted " + resource + " near " + at.toShortString() + ".";
        }
        if (PlayerChat.home(body)) return houseReport();
        if (PlayerChat.cave(body)) {
            var cave = initiative.nearestCave(actor);
            return cave == null ? "I don't know of a cave entrance near me yet."
                    : "We spotted a cave entrance near " + cave.toShortString() + ". I haven't checked that route again yet.";
        }
        if (PlayerChat.bed(body)) return tasks.skill(speaker).equals("bedorder")
                ? "I'm making a bed now. " + tasks.state(speaker) : BedOrder.report(actor);
        var question = CrewQuestion.parse(body);
        if (question == null) return workReport(speaker);
        var reports = new java.util.ArrayList<CrewQuestion.Report>();
        for (var entry : active.entrySet()) {
            Agent agent = entry.getKey();
            if ((!question.team() && !speaker.equals(agent)) || paused.contains(agent)) continue;
            var player = entry.getValue().player();
            if (player == null || server.getPlayerList().getPlayer(agent.id()) != player
                    || !player.isAlive() || !Survival.allowed(agent, player)) continue;
            reports.add(CrewQuestion.Report.self(agent.alias(), player));
        }
        return question.answer(reports);
    }

    /** The house on hold, as the owner knows it. */
    private String holdReport() {
        if (!duty.pending() || building()) return null;
        int tick = server.getTickCount();
        if (wanted != null) return duty.notice(wanted.plan().name(), 0, wanted.plan().plan().blocks().size(), tick);
        var entry = unfinishedHouse();
        if (entry != null) return duty.notice(entry.name(), entry.verified().size(), entry.cells().size(), tick);
        if (project != null && !project.built()) return duty.notice(project.title(), project.placed(), project.total(), tick);
        return schematic == null || schematic.built() ? null
                : duty.notice(schematic.title(), schematic.verified(), schematic.total(), tick);
    }

    private String houseReport() {
        var hold = holdReport();
        if (hold != null) return hold;
        if (custom != null && project == null) return custom.status();
        if (schematic != null && project == null && !schematic.built()) return schematic.houseReport();
        if (project != null && !project.built()) {
            var status = project.houseReport();
            if (project.active()) for (var worker : project.builders()) {
                var emergency = reflexes.state(worker);
                if (emergency.startsWith("survival RECOVER"))
                    return status + " " + worker.alias() + " needs food before returning to work.";
                if (!emergency.isEmpty())
                    return status + " " + worker.alias() + " is dealing with danger.";
            }
            return status;
        }
        var prior = journal.latest();
        if (prior != null && prior.state().equals("built")) {
            var door = prior.cells().stream().filter(c -> c.role() == Blueprint.Role.DOOR).findFirst();
            if (door.isPresent()) {
                var at = new BlockPos(prior.x() + door.get().x(), prior.y() + door.get().y(), prior.z() + door.get().z());
                return "We finished the " + prior.name().toLowerCase(Locale.ROOT) + ". The front door is at "
                        + at.toShortString() + ". All " + prior.verified().size() + " blocks verified.";
            }
        }
        if (prior == null) return founding == null ? "No house yet. We need a crew and a safe site."
                : "No house yet. Our meeting point is " + founding.point().toShortString() + ".";
        if (prior == interruptedGallery && galleryPause != null)
            return galleryPause + ". We saved " + prior.verified().size() + " of " + prior.cells().size()
                    + " blocks at " + prior.x() + ", " + prior.y() + ", " + prior.z()
                    + ". We're getting a crew together to finish the house.";
        return (prior.state().equals("built") ? "We finished the " : "Work stopped on the ") + prior.name()
                + " at " + prior.x() + ", " + prior.y() + ", " + prior.z()
                + ". " + prior.verified().size() + " of " + prior.cells().size() + " blocks verified."
                + (prior.state().equals("built") ? "" : " The saved crew is " + String.join(", ", prior.workers()) + ".");
    }

    private String workReport(Agent agent) {
        if (tasks.skill(agent).equals("gunpowder") || tasks.skill(agent).equals("drops")) return tasks.state(agent);
        if (tasks.skill(agent).equals("regroup")) return "I'm " + tasks.state(agent) + ".";
        String state = state(agent);
        if (tasks.skill(agent).equals("follow") && state.startsWith("following ")) return "I'm " + state + ".";
        if (state.startsWith("survival RECOVER · ")) return "I'm hurt. I'm " + state.substring("survival RECOVER · ".length()) + ".";
        if (state.startsWith("survival ")) return state.equals("survival RECOVER")
                ? "I’m hurt. I need food and a safe place to recover." : "I’m getting out of danger.";
        if (state.equals("idle") && (project == null || !project.working(agent))) {
            var last = journal.latest();
            if (last != null && !last.state().equals("built") && last.workers().contains(agent.alias()))
                return "I'm free. " + houseReport();
            if (initiative.mode(agent).equals("manual")) return "I'm waiting for an order.";
            return WorkReport.stopped(initiative.goal(agent, state), tasks.report(agent));
        }
        if (project != null && project.working(agent)) return houseReport();
        var activity = WorkReport.activity(state);
        if (activity != null) return activity;
        var goal = initiative.goal(agent, state);
        if (goal == null) return tasks.busy(agent) ? "I’m working on " + tasks.skill(agent) + "."
                : "My current status is " + state + ".";
        if (goal.current() == goal.steps().size()) return "I finished my goal to "
                + goal.objective().toLowerCase(Locale.ROOT) + ".";
        return "My goal is to " + goal.objective().toLowerCase(Locale.ROOT) + ". "
                + (goal.waiting().isEmpty() ? "My current step is to " : "I ran into trouble. I'll try again to ")
                + goal.steps().get(goal.current()).toLowerCase(Locale.ROOT) + ".";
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
