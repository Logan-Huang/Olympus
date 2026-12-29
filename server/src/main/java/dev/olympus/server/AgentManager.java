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

import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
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
    private final GroundBook groundBook;
    private final DistrictJobs district;
    private final Initiative initiative;
    private final ProjectJournal journal;
    private final FoundingSite founding;
    private final String foundingStyle;
    private final Map<Agent, Integer> approachFailures = new LinkedHashMap<>();
    private final LiveSnapshot live;
    private final WorkBoard jobs = new WorkBoard();
    private final CrewSupplies supplies;
    private final Map<UUID, Rally> rallies = new LinkedHashMap<>();
    private final Reflexes reflexes = new Reflexes();
    private final Maintenance maintenance = new Maintenance();
    private final SiteRepairs repairs;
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
    private SchematicBuild schematic;
    private SchematicArchive schematics;
    private AstraHouse drawing;
    private BlueprintLibrary drawn;
    private int nextDrawing;
    private int drawingFailures;
    private String drawingProblem;
    // The settlement project keeps its own recovery state. Owner commissions run alongside it.
    private final List<ConstructionJob> commissions = new ArrayList<>();
    private ConstructionJob latestCommission;
    private boolean building() {
        return project != null && project.active() || commissions.stream().anyMatch(ConstructionJob::active);
    }

    private List<ConstructionJob> construction() {
        var sites = new ArrayList<ConstructionJob>();
        if (project != null && project.active()) sites.add(project);
        for (var site : commissions) if (site.active()) sites.add(site);
        return sites;
    }

    private List<Agent> core(ConstructionJob job) {
        return active.keySet().stream().filter(job::working).toList();
    }

    // Reopening a saved commission must never consume a different preview being reviewed.
    private final BlueprintLibrary reopening = new BlueprintLibrary(
            net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
    private SchematicArchive.Site loadingSite;
    private final HomeReceipts receipts = new HomeReceipts(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
    private final Map<BlockPos, Integer> retryAt = new java.util.HashMap<>();
    // Sites the owner started by hand in this session. At most one for each receipt.
    private final Set<BlockPos> ordered = new HashSet<>();

    /** An ordered house that the crew takes up again as soon as everybody is there. One that was refused once holds nobody up. */
    private boolean comingBack(SchematicArchive.Site site) {
        return site.running() && running(site) == null && !retryAt.containsKey(new BlockPos(site.x(), site.y(), site.z()));
    }

    private SchematicBuild running(SchematicArchive.Site site) {
        for (var job : commissions)
            if (job instanceof SchematicBuild b && b.active() && b.matches(site)) return b;
        return null;
    }

    /** Large bases open their sections as ordinary sites. Read with the first look at the construction list. */
    private MegabaseDesk bases;

    private MegabaseDesk bases() {
        if (bases == null) bases = new MegabaseDesk(server, tasks, schematicArchive(),
                net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir(), new MegabaseDesk.Crews() {
            @Override public List<Agent> able(BlockPos center) { return rankedBuilders(center); }
            @Override public boolean taken(Agent a) {
                var p = online(a);
                // Whoever does something for a player stays with it, however many sections the base still has.
                return projectMember(a) || !free(a) && !routine.onShift(a) || conversations.pending(a) || initiative.onExpedition(a) || !reflexes.state(a).isEmpty()
                        || p.level() != server.overworld() || p.getHealth() <= 6 || p.getFoodData().getFoodLevel() < 5 || CaveAscent.enclosed(p);
            }
            @Override public EntityPlayerMPFake body(Agent a) { return onlineOrNull(a); }
            @Override public SchematicBuild open(SchematicPlan plan, BlockPos origin, CrewOrder<Agent> crew, SchematicArchive.Site resume) {
                var job = new SchematicBuild(plan, origin, crew.crew(), tasks, schematicArchive(), SchematicRecipes.capture(server), resume);
                tasks.claims().reserveYard(job, job.area());
                job.checkpoint();
                reassign(crew);
                job.commissioned = true;
                commissions.add(job);
                for (var worker : crew.crew()) dispatch(job, worker, result -> siteFinished(job, result));
                return job;
            }
            @Override public void pause(SchematicBuild job) { pauseSite(job); }
            @Override public void tell(String message, String status) { live.event(null, message, status); }
            @Override public List<StudioSite.Area> built() { return builtUp(); }
            @Override public DistrictLayout.Chart ground() { return live.districtChart(); }
            @Override public void look(Agent agent, BlockPos at) {
                freeBuilder(agent);
                tasks.start(agent, online(agent), UUID.randomUUID(), new Walk(at, 6), result -> {});
            }
        });
        return bases;
    }

    /** Between two sections of the owner's base nobody starts a house of their own. */
    private boolean onBase() { return bases != null && bases.running(); }

    private boolean section(ConstructionJob job) { return job instanceof SchematicBuild b && MegabaseLoader.owns(b.file()); }

    List<LiveSnapshot.Site> siteViews() {
        var sites = new ArrayList<LiveSnapshot.Site>();
        if (bases != null) sites.addAll(bases.views());
        for (var job : construction()) {
            if (section(job)) continue;
            var view = job.snapshot();
            // The board counts guaranteed slots. The detailed view also shows temporary helpers.
            sites.add(new LiveSnapshot.Site(job, view, core(job).stream().map(Agent::alias).toList()));
        }
        if (schematics != null) for (var site : schematics.sites())
            if (!site.complete() && !MegabaseLoader.owns(site.name()) && running(site) == null) sites.add(new LiveSnapshot.Site(site));
        sites.addAll(repairs.views());
        return List.copyOf(sites);
    }

    String construction(String action, BlockPos at, String fingerprint) { return construction(action, at, fingerprint, -1); }

    String construction(String action, BlockPos at, String fingerprint, int section) {
        if (!fingerprint.matches("[0-9a-f]{16}")) throw new IllegalArgumentException("Invalid design ID");
        if (!action.equals("stop") && stopped) throw new IllegalStateException("Resume Olympus first");
        String mended = section < 0 ? repairs.order(action, at, fingerprint) : null;
        if (mended != null) return mended;
        String base = bases().order(action, at, fingerprint, section);
        if (base != null) return base;
        if (section >= 0) throw new IllegalArgumentException("Only a large base has sections");
        var saved = schematicArchive().resume(fingerprint, at.getX(), at.getY(), at.getZ());
        if (saved == null) throw new IllegalArgumentException("The site or design changed. Refresh Projects.");
        var job = running(saved);
        String name = StudioDesigns.title(saved.name());
        if (action.equals("stop")) {
            if (job != null) pauseSite(job);
            else schematics.record(saved.running(false));
            retryAt.remove(at);
            ordered.remove(at);
            return "Stopped " + name + ". Start construction to continue at this site.";
        }
        if (!action.equals("start")) throw new IllegalArgumentException("Choose start or stop");
        if (stopped) throw new IllegalStateException("Resume Olympus first");
        if (job != null) return name + " is already under construction.";
        schematics.record(saved.running(true));
        retryAt.remove(at);
        ordered.add(at.immutable());
        return "Resuming " + name + " at its saved location.";
    }

    private void pauseSite(SchematicBuild job) {
        for (var worker : job.pause()) {
            var p = onlineOrNull(worker);
            if (p != null) tasks.cancel(worker, p);
        }
    }

    // Rank without calling yieldForRetreat on residents who may never join the site.
    // Use nearby hands for a large build and leave distant workers to their own projects.
    private CrewOrder<Agent> resumeCrew(BlockPos center, int targets, boolean byOwner) {
        var here = rankedBuilders(center);
        var available = byOwner ? here : CrewOrder.volunteers(here, initiative::independent);
        var local = available.stream().filter(a -> !projectMember(a) && (free(a) || routine.onShift(a)) && !conversations.pending(a)
                && !initiative.onExpedition(a) && reflexes.state(a).isEmpty()).filter(a -> {
            var p = online(a);
            return p.level() == server.overworld() && p.getHealth() > 6 && p.getFoodData().getFoodLevel() >= 5
                    && Math.abs(p.getBlockY() - center.getY()) <= 24 && p.blockPosition().distSqr(center) <= 128 * 128
                    && (p.blockPosition().distSqr(center) <= 32 * 32 || !CaveAscent.underBank(p));
        }).sorted(java.util.Comparator.comparing((Agent a) -> !initiative.independent(a))
                .thenComparingDouble(a -> online(a).blockPosition().distSqr(center)))
                .limit(targets >= 512 ? SITE_CREW : CrewOrder.MIN).toList();
        if (!local.isEmpty()) return crewOrder(local, available);
        if (available.isEmpty()) throw new IllegalStateException("Bring three builders online first");
        return crewOrder(List.of(available.stream().filter(a -> !projectMember(a))
                .findFirst().orElse(available.getFirst())), available);
    }

    private static final int TREE_TIME = 900;

    // A swim stroke can briefly release SURFACE in midair. Only a distant vacancy starts a new approach.
    static boolean backfillNeedsLanding(BlockPos feet, BlockPos rally, boolean grounded, boolean inLiquid) {
        return (!grounded || inLiquid) && rally != null && feet.distSqr(rally) > 32 * 32;
    }

    private void maintainConstruction() {
        int now = server.getTickCount();
        // Expire even without a vacancy, including planning turns between maintenance passes.
        var cook = returnedCook.advance(now, performance.active());
        if (now % 20 != 0) return;
        if (schematics != null) receipts.tick(server, schematics.sites(), tasks.homes);
        for (var b : construction()) if (b instanceof BaseProject house && house.misplaced()
                // A first home at the founding site the owner configured keeps that place.
                && !(house == project && autoProject && founding != null)) relocate(house);
        for (var b : construction()) {
            var prior = b.vacancy(now);
            if (prior == null) continue;
            var center = b.rally();
            for (var next : rankedBuilders(center == null ? BlockPos.ZERO : center)) {
                if (projectMember(next) || !b.accepts(prior, next) || !b.approaches.ready(next, now)
                        || !next.equals(prior) && !initiative.independent(next)
                        || !reflexes.state(next).isEmpty() || conversations.pending(next) || initiative.onExpedition(next)
                        || !free(next) && !routine.onShift(next)
                        // Someone halfway through a tree finishes it first. The site can wait that long, not longer.
                        || now < b.vacancies.get(prior) + TREE_TIME && tasks.felling(next)) continue;
                var p = online(next);
                // A long surface walk cannot begin in a shaft. Let the miner finish escaping first.
                if (p.level() != server.overworld() || p.getHealth() <= 6 || p.getFoodData().getFoodLevel() < 5
                        || backfillNeedsLanding(p.blockPosition(), center, p.onGround(), p.isInLiquid())
                        || center != null && p.blockPosition().distSqr(center) > 32 * 32
                        && (CaveAscent.underBank(p) || p.getBlockY() < center.getY() - 24 && CaveAscent.enclosed(p))
                        && (!(b instanceof SchematicBuild) || LoadedReturn.forSite(tasks, p, center, 8) == null)) continue;
                // Keep looking for a replacement while this cook awaits the first ordinary meal decision.
                if (next.equals(cook) && !next.equals(prior)) continue;
                freeBuilder(next);
                b.transfer(prior, next);
                if (b == project) assignBuilder(project, next);
                else dispatch(b, next, result -> siteFinished(b, result));
                Olympus.LOG.info("event=construction_backfill worker={} replaces={}", next.alias(), prior.alias());
                break;
            }
        }
        if (loadingSite != null) {
            if (reopening.poll() == null) return;
            var saved = loadingSite;
            loadingSite = null;
            var origin = new BlockPos(saved.x(), saved.y(), saved.z());
            try {
                if (!saved.equals(schematicArchive().resume(saved.fingerprint(), saved.x(), saved.y(), saved.z()))
                        || running(saved) != null) return;
                var plan = reopening.schematic();
                if (plan == null || !plan.fingerprint.equals(saved.fingerprint()) || plan.targets.size() != saved.targets()
                        || plan.width() != saved.width() || plan.height() != saved.height() || plan.length() != saved.length())
                    throw new IllegalArgumentException("Restore the original blueprint file to resume");
                var center = origin.offset((saved.width()-1)/2, 0, (saved.length()-1)/2);
                var anchor = technical.anchor(plan.name, plan.width(), plan.height(), plan.length());
                if (anchor != null && !anchor.equals(center)) throw new IllegalArgumentException("Site anchor changed");
                var order = resumeCrew(center, saved.targets(), ordered.contains(origin));
                launchSchematic(order, center, true, reopening);
                // The crew draws its own next homes. Everything else goes back to a player.
                schematic.awaited = ordered.contains(origin) || !AstraHouse.authored(saved.name()) || saved.equals(schematics.unfinishedHouse());
                retryAt.remove(origin);
                ordered.remove(origin);
                live.event(null, "Resumed " + StudioDesigns.title(saved.name()), "started");
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                retryAt.put(origin, now + 600);
                live.event(null, "Waiting for " + saved.name() + ". " + unavailable.getMessage(), "deferred");
            } finally { reopening.clear(); }
            return;
        }
        // Wait for the rest of a join batch before assigning the first three arrivals by default.
        if (active.size() < CrewOrder.MIN || !pending.isEmpty() || siteOrder != null || now < 100) return;
        if (bases != null) bases.tick();
        if (schematics == null) return;
        for (var saved : schematics.sites()) {
            if (!saved.running() || MegabaseLoader.owns(saved.name()) || running(saved) != null) continue;
            var origin = new BlockPos(saved.x(), saved.y(), saved.z());
            if (retryAt.getOrDefault(origin, 0) > now) continue;
            try {
                reopening.recipes(SchematicRecipes.capture(server));
                reopening.preview(saved.name());
                loadingSite = saved;
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                retryAt.put(origin, now + 1200);
                live.event(null, "Waiting for " + saved.name() + ". " + unavailable.getMessage(), "deferred");
            }
            break;
        }
    }

    private ProjectJournal.Entry interruptedGallery;
    private ProjectJournal.Entry inspectedGallery;
    private int inspectedSide;
    private boolean verifiedEntrance;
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
    private final SupplyRoster supplyRoster = new SupplyRoster();
    int independentTimber() { return supplyRoster.count(SupplyRoster.Duty.TIMBER); }
    int supportWorkers() { return supplyRoster.supporting(); }
    // Requests: jobs the agent chose for itself in the decision loop. A player's supply order may preempt these.
    private final Map<Agent, UUID> autonomous = new LinkedHashMap<>();
    private Agent returningBuilder;
    private final DecisionTurns turns = new DecisionTurns();
    private int nextSurvey;
    private int surveyRotation;
    private int starterSupplyRetries;
    private boolean autoProject;
    private boolean ownerExpansion;
    private int districtAttempts;
    private int missedPlots;
    private int nextDistrict;
    private BaseProject waitingForPlot;
    private boolean houseSurvey;
    private boolean planningEnabled = true;
    // An unexpected error pauses decisions instead of ending them for the session.
    private int planningResumes, planningErrors;
    private final Map<Agent, Integer> nextDescent = new java.util.HashMap<>();

    AgentManager(MinecraftServer server, Roster roster) {
        this.server = server;
        this.roster = roster;
        this.journal = new ProjectJournal(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("olympus-project.json"));
        if (java.nio.file.Files.exists(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("olympus-schematics.json"), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            ownerHouse = schematicArchive().hasOwnerHouse();
        BlastDamage.track(server.overworld(), journal, () -> schematics, blueprints());
        // A house that was going up when the server stopped is taken up again. One the owner stopped is not.
        if (GalleryEntrance.paid(journal.latest()) != null || journal.latest() != null && journal.latest().interrupted())
            interruptedGallery = journal.latest();
        this.founding = FoundingSite.read(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir()
                .resolve("olympus-site.txt"), server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));
        this.foundingStyle = journal.latest() == null && journal.settlement().completed().isEmpty()
                ? TownDesign.preference(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)) : null;
        this.controller = ControllerLink.open(server);
        this.initiative = new Initiative(server);
        this.live = new LiveSnapshot(server, roster, initiative, performance, journal.settlement());
        this.conversations = new Conversations(server, controller, library, this::team, this::answerQuestion, live);
        conversations.technical(technical);
        this.tasks = new Tasks(live, controller, journal, StockArchive.of(server.overworld()), initiative.landmarks(),
                new PortalBook(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)), initiative.village());
        tasks.claims().vision.forage.open(server.overworld());
        live.access.notes(tasks.portals, tasks.claims().vision.forage);
        live.woods(tasks.claims().vision.forage.woods);
        if (schematics != null) this.tasks.claims().drawn(schematics);
        // Before anybody looks for a cave or digs a mine.
        tasks.claims().pits.restore(PitArchive.of(server.overworld()).holes());
        groundBook = new GroundBook(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT), tasks.claims().vision.land);
        tasks.homes.sites(() -> schematics == null ? List.of() : schematics.sites());
        tasks.claims().treetops.open(new TreeBook(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)));
        Workshop.open(new TableBook(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)));
        // Read at start when there is a file. A world without one has no blueprint sites yet.
        Craters.track(server.overworld(), journal, tasks.claims(), founding, () -> schematics == null ? List.of() : schematics.sites());
        if (MegabaseDesk.remembered(server)) bases();
        // Requests: a registered job (for example "diamonds") can obtain an item before the hand-over.
        this.supplies = new CrewSupplies(tasks, (id, agent, p, count) -> {
            if (!WorkOrder.ids().contains(id)) return null;
            var work = WorkOrder.named(id);
            if (work == WorkOrder.DIAMONDS) diamondCount(count);
            return jobs.make(work, tasks, agent, p);
        });
        this.district = new DistrictJobs(server,tasks,live);
        this.repairs = new SiteRepairs(server, tasks, repairCrew());
        maintenance.taken = repairs::covers;
        this.tasks.claims().vision.share(live.discoveries());
        this.tasks.claims().precinct().archive(this::schematicArchive);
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
        // Vanilla's PLAYER_SPAWN ticket expires in 20 ticks. Keep polling and
        // renewing the rest of the queue even after the first successful join.
        // Otherwise a distant 22nd resident can block waitForEntities forever.
        boolean admitted = false;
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
                login.task().keepAlive();
                if (admitted) continue;
                admitted = true;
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
        if (siteOrder != null && !library.loading()) startSiteOrder();
        if (technical.revision() != technicalShown || server.getTickCount() % 100 == 0) {
            technicalShown = technical.revision();
            live.technical(technical.view(server));
        }
        groundBook.tick(server.getTickCount());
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
                var recovery = tasks.claims().salvage.witness(player, initiative.mode(agent).equals("civilization"), tasks.claims());
                boolean onShift = !stopped && (houseSurvey || autoProject) && !ownerExpansion && project != null
                        && project.working(agent) && initiative.mode(agent).equals("civilization");
                initiative.respawn(agent);
                if (onShift) project.teammateLost(agent);
                for (var job : commissions) if (job.working(agent)) {
                    if (job instanceof CustomBuild c) c.teammateLost(agent);
                    if (job instanceof SchematicBuild b) b.teammateLost(agent);
                }
                interrupt(agent, player);
                // Death has already stopped all interactions and checkpointed the paid frame.
                // A manual stop, a launch preview or an ordinary task cancellation never reaches this path.
                if (onShift && project != null && !project.active() && project.canRegroup(journal.latest())) {
                    interruptedGallery = journal.latest();
                    galleryPause = agent.alias() + " died";
                    galleryRetry = server.getTickCount() + 120;
                    Olympus.LOG.info("event=gallery_interrupted worker={} receipts={}",
                            agent.alias(), interruptedGallery.verified().size());
                    journal.showRecovery("crew recovering after " + galleryPause);
                    live.event(agent, "The house is saved. We'll regroup after " + agent.alias() + " respawns.", "deferred");
                    project = null;
                    houseSurvey = false;
                    autoProject = false;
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
                SpawnerSight.observe(player);
                if (!reflexes.tick(agent, player, tasks, initiative, journal.settlement())) {
                    initiative.observe(agent, player, tasks);
                    if (initiative.mode(agent).equals("civilization"))
                        reliefScout.observe(player, tasks.claims(), journal.settlement());
                    if (planningEnabled && (server.getTickCount() + agent.id().hashCode()) % 10 == 0
                            && initiative.mode(agent).equals("civilization"))
                        tasks.scoutStop(agent, independentForage.get(agent), player);
                    var step = tasks.tick(agent, player);
                    // A confirmed click can leave a single tick between construction jobs.
                    // Take a pending repair here even when the next planning turn is later.
                    // The ground of a damaged building has a helper of its own.
                    if (planningEnabled && SchematicBuild.betweenJobs(step, player) && !repairs.working(agent)
                            && Craters.urgent(player.level()) && tasks.assigned(agent, step) && canPatch(agent)
                            && !SchematicBuild.payGradeFirst(step, player)) {
                        var repair = Craters.offerUrgent(agent, player, tasks);
                        if (repair != null) SchematicBuild.patchGround(step, repair);
                    }
                    boolean free = !tasks.busy(agent) && !conversations.pending(agent);
                    idle.tick(agent, player, free || tasks.loitering(agent), free && initiative.independent(agent),
                            server.getTickCount(), day);
                }
            }
        }
        commissions.removeIf(site -> !site.active());
        if (!stopped) maintainConstruction();
        if (!stopped) repairs.tick(server.getTickCount());
        if (!stopped && drawing != null) pollDrawing();
        if (!stopped) supplies.tick(server.getTickCount(), this::carrier);
        conversations.tick();
        if (server.getTickCount() % 20 == 0) {
            var runtime = Runtime.getRuntime();
            performance.sample(server.getAverageTickTimeNanos() / 1e6,
                    (runtime.totalMemory() - runtime.freeMemory()) / (double) runtime.maxMemory());
            returnedCook.cadence(performance.active());
        }
        if (!planningEnabled && server.getTickCount() >= planningResumes) planningEnabled = true;
        if (!stopped && planningEnabled) callCrew(server.getTickCount());
        if (server.getTickCount() % 20 == 0) for (var site : commissions) if (site instanceof SchematicBuild build) {
            String news = build.news();
            if (news != null) tellOwner(news);
        }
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
                suspendPlanning(failure);
            }
        }
        live.tick(stopped, tasks.activeCount(), tasks.storage(), controller, agent -> active.containsKey(agent) ? active.get(agent).player() : null,
                this::state, reflexes::combat, a -> !stopped && !paused.contains(a) && reflexes.state(a).isEmpty()
                        && tasks.surveyingTimber(a, independentForage.get(a)),
                this::projectView, this::siteViews);
    }

    /** Pause new decisions on unexpected errors, longer each time. Ongoing skills still tick normally. */
    private void suspendPlanning(RuntimeException failure) {
        planningEnabled = false;
        int pause = Math.min(6000, 200 << Math.min(5, planningErrors++));
        planningResumes = server.getTickCount() + pause;
        Olympus.LOG.error("event=planning_suspended ticks={}", pause, failure);
        live.event(null, "Automatic decisions paused for " + pause / 20 + " seconds after an error", "failed");
    }

    private LiveSnapshot.Project projectView() {
        if (library.custom() != null) return library.custom().preview();
        if (library.schematic() != null) return library.schematic().preview();
        if (library.selection() != null) return library.selection().snapshot();
        var sites = construction();
        if (!sites.isEmpty() && sites.getLast() != project) return sites.getLast().snapshot();
        if (sites.isEmpty() && latestCommission != null) return latestCommission.snapshot();
        var view = project == null ? journal.restored() : project.snapshot();
        var home = journal.latest();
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
        returnedCook.interrupt(agent);
        peers.forget(agent);
        idle.forget(agent);
        routine.forget(agent);
        conversations.cancel(agent);
        reflexes.stop(agent, player);
        tasks.cancel(agent, player);
    }

    void close() {
        LastSteps.run(this::stop, conversations::close, () -> { if (controller != null) controller.close(); }, library::close, reopening::close,
                () -> { if (bases != null) bases.close(); }, receipts::close, () -> { if (schematics != null) schematics.close(); },
                () -> Craters.close(server.overworld()), repairs::close, () -> SiteDamage.close(server.overworld()), journal::close,
                live::close, initiative::close, tasks.portals::close, tasks.claims().treetops::close, Workshop::close,
                groundBook::close);
    }

    private java.util.List<Agent> availableBuilders(java.util.List<Agent> idle) {
        var candidates = new java.util.ArrayList<>(idle.stream().filter(a -> initiative.mode(a).equals("civilization")
                && online(a).level() == server.overworld() && !CaveAscent.underBank(online(a))).toList());
        // Do not pull someone out of a mine to carry lumber if the rest of town can staff a shift. Nor off the last
        // steps to the chest with gems the others wait for.
        if (active.keySet().stream().filter(a -> !paused.contains(a) && initiative.mode(a).equals("civilization")
                && !Civilization.miner(a) && online(a).level() == server.overworld()).count() >= 3)
            candidates.removeIf(a -> Civilization.miner(a) && (initiative.onExpedition(a) || CrewGems.carries(online(a), tasks.storage())));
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

    /** A starting miner's first logs fund their bench, pick, fuel and the shared
     * chest. Giving those away between each harvest and craft can starve the
     * miners while a large build is waiting. Explicit assignments still take priority. */
    private boolean preparingMineKit(Agent worker, EntityPlayerMPFake player) {
        return Civilization.miner(worker) && initiative.priority(worker).equals("balanced")
                && !FieldTools.redundant(player, "stone_pickaxe");
    }

    // A worker already collecting wood for another descent isn't idle.
    // Leave the first house and explicit orders free to borrow scouts.
    private boolean gatheringMineTimber(Agent worker) {
        return !ownerExpansion && active.size() >= 12 && !journal.settlement().completed().isEmpty()
                && Civilization.miner(worker) && initiative.priority(worker).equals("balanced")
                && tasks.surveyingTimber(worker, independentForage.get(worker))
                && FieldKit.advancedPick(online(worker));
    }

    private boolean collectDrops(int tick) {
        int checks = 0;
        // Check between jobs, including the travel-only part of an automatic
        // timber search. Never interrupt a payment, a cut, or a player's order.
        for (var worker : collectors.order(roster.members(), java.util.List.copyOf(active.keySet()))) {
            if (!initiative.mode(worker).equals("civilization") || paused.contains(worker)
                    || !reflexes.state(worker).isEmpty() || requestsFood(worker)
                    || tasks.busy(worker) && !tasks.surveyingTimber(worker, independentForage.get(worker))
                    || conversations.pending(worker) || projectMember(worker) || wanted.contains(worker)) continue;
            var player = online(worker);
            if (++checks > 2) break;
            collectors.dispatched(worker);
            var pickup = tasks.claims().salvage.plan(player, tasks.claims(),
                    preparingMineKit(worker, player) || initiative.onExpedition(worker));
            if (pickup == null) continue;
            releaseScouts(java.util.List.of(worker));
            initiative.nextDecision(worker, tick);
            initiative.salvage(worker);
            tasks.start(worker, player, UUID.randomUUID(), pickup, result -> initiative.outcome(result, server.getTickCount()));
            return true;
        }
        return false;
    }

    private void startForage(Agent patient, EntityPlayerMPFake recipient, Skill own) {
        meals.start(patient);
        releaseScouts(java.util.List.of(patient));
        initiative.provision(patient, own.detail());
        tasks.start(patient, recipient, UUID.randomUUID(), own, result -> {
            int now = server.getTickCount();
            meals.finish(patient, patient, now, result.status().equals("succeeded"));
            initiative.outcome(result, now);
            if (result.status().equals("succeeded")) initiative.nextDecision(patient, now);
        });
    }

    private boolean deliverMeal(java.util.List<Agent> idle, int tick) {
        var hungry = active.keySet().stream().filter(a -> meals.ready(a, tick, requestsFood(a)))
                .sorted(java.util.Comparator.comparing((Agent a) -> !reflexes.requestsFood(a))
                        .thenComparingDouble(a -> online(a).getHealth() + online(a).getFoodData().getFoodLevel())).toList();
        for (var patient : hungry) {
            var recipient = online(patient);
            boolean urgent = reflexes.requestsFood(patient);
            boolean resting = !urgent && initiative.awaitingMeal(patient, tick);
            boolean available = !urgent && (!tasks.busy(patient)
                    || tasks.surveyingTimber(patient, independentForage.get(patient))) && recipient.onGround()
                    && !conversations.pending(patient) && !projectMember(patient);
            if (available) {
                var own = meals.forage(patient, recipient, tasks, journal.settlement(), !resting && reflexes.combat(patient), tick);
                if (own == null && (resting || meals.overdue(patient, tick)))
                    own = initiative.reliefField(patient, recipient, tasks, recipient);
                if (own != null) {
                    startForage(patient, recipient, own);
                    return true;
                }
            }
            // Patients with uncooked safe food try cooking first and keep their own reserve.
            if (!urgent && MealRun.portions(recipient) > 0) continue;
            // Helping a neighbour need not wait for the next work-preference timer.
            var helpers = active.keySet().stream().filter(a -> !a.equals(patient) && !paused.contains(a)
                    && meals.canBring(a, patient, tick) && reflexes.state(a).isEmpty() && online(a).onGround()
                    && (idle.contains(a) || !tasks.busy(a) || urgent && tasks.surveyingTimber(a, independentForage.get(a))))
                    .sorted(java.util.Comparator.comparingDouble(a -> recipient.distanceToSqr(online(a)))).toList();
            boolean emergency = urgent && meals.overdue(patient, tick)
                    && MealPolicy.critical(recipient.getFoodData().getFoodLevel(), recipient.getHealth());
            for (var source : MealRun.Source.values()) for (var donor : helpers) {
                var player = online(donor);
                if (!initiative.mode(donor).equals("civilization") || !Farm.ready(player)
                        || projectMember(donor)
                        || player.level() != recipient.level() || player.distanceToSqr(recipient) > 64 * 64
                        || Math.abs(player.getY() - recipient.getY()) > 10 || recipient.isInvisibleTo(player)
                        || conversations.pending(donor) || initiative.onExpedition(donor)
                        || !Protection.permits(player, player.blockPosition())) continue;
                java.util.function.BooleanSupplier requested = () -> requestsFood(patient) && online(patient) == recipient
                        && initiative.mode(donor).equals("civilization");
                Skill delivery;
                if (source == MealRun.Source.SCOUT) {
                    // A healthy neighbor with a single portion can help
                    // during a short stop. Don't start a second expedition.
                    if (Civilization.miner(donor) || !initiative.priority(donor).equals("balanced")) continue;
                    if (!urgent && (!resting || !initiative.canShare(donor) || player.distanceToSqr(recipient) > 24 * 24
                            || Provisions.count(player) == 0 || MealRun.crowded(recipient, player))) continue;
                    delivery = reliefScout.plan(player, tasks, journal.settlement(), recipient, requested,
                            reflexes.combat(donor), urgent ? plan -> reflexes.meeting(patient, player, plan) : null,
                            () -> initiative.reliefField(donor, player, tasks, recipient));
                    if (delivery == null) continue;
                } else if (source == MealRun.Source.EMERGENCY) {
                    if (!emergency || recipient.distanceToSqr(player) > 32 * 32
                            || !MealRun.lastResort(player, recipient)) continue;
                    delivery = MealRun.emergency(recipient, requested);
                } else {
                    if (!MealRun.spare(player)) continue;
                    delivery = new MealRun(recipient, requested);
                }
                releaseScouts(java.util.List.of(donor));
                meals.start(patient);
                if (urgent && delivery instanceof MealRun rescue) reflexes.meeting(patient, player, rescue.coordinate());
                meals.ask(patient, recipient, donor, live, tick);
                if (available && delivery instanceof MealRun handoff && player.distanceToSqr(recipient) < 24*24) {
                    releaseScouts(java.util.List.of(patient));
                    tasks.start(patient, recipient, UUID.randomUUID(), handoff.receive(player),
                            result -> initiative.nextDecision(patient, server.getTickCount()));
                }
                initiative.relief(donor, patient, source == MealRun.Source.SCOUT);
                tasks.start(donor, player, UUID.randomUUID(), delivery, result -> {
                    int now = server.getTickCount();
                    reflexes.meeting(patient, null);
                    meals.finish(patient, donor, now, result.status().equals("succeeded"));
                    initiative.outcome(result, now);
                });
                return true;
            }
            // Nobody nearby could help. Look farther afield for game, cook it and come home.
            var trip = available && !resting ? meals.expedition(patient, recipient, tasks, journal.settlement(),
                    reflexes.combat(patient), initiative.home(patient), tick,
                    tasks.busy(patient) || initiative.onExpedition(patient) ? 0 : nextContribution.getOrDefault(patient, 0)) : null;
            if (trip != null) {
                meals.start(patient);
                meals.tripStarted(patient);
                releaseScouts(java.util.List.of(patient));
                initiative.provision(patient, trip.detail());
                tasks.start(patient, recipient, UUID.randomUUID(), trip, result -> {
                    int now = server.getTickCount();
                    boolean fed = result.status().equals("succeeded");
                    meals.huntEnded(patient, now, result.status(), trip.returnedEmpty(recipient));
                    initiative.outcome(result, now);
                    if (fed) initiative.nextDecision(patient, now);
                });
                return true;
            }
            if (urgent || available) meals.ask(patient, recipient, null, live, tick);
        }
        return false;
    }

    private final Map<Agent, Integer> nextArmorShare = new LinkedHashMap<>();

    private boolean freeForGear(Agent agent) {
        // A timber scout can stop looking and take a delivery. Never take
        // control from a cut, paid action, player order or an active build.
        return initiative.canShare(agent) && !conversations.pending(agent) && !reflexes.requestsFood(agent)
                && !routine.holding(agent) && !projectMember(agent)
                && (!tasks.busy(agent) || tasks.surveyingTimber(agent, independentForage.get(agent)));
    }

    private boolean shareArmor(Agent agent, EntityPlayerMPFake player, int tick) {
        if (!freeForGear(agent)
                || player.level() != server.overworld() || !QuarryShare.available(player)) return false;
        // Whichever resident finishes work first can ask the other for a
        // spare. Do not spend an eight-second handoff cooldown on a miss.
        boolean offering = tick >= nextArmorShare.getOrDefault(agent, 0) && ArmorShare.hasOffer(player);
        for (var other : active.keySet()) {
            if (other.equals(agent) || paused.contains(other) || !reflexes.state(other).isEmpty()
                    || !freeForGear(other)) continue;
            var peer = online(other);
            if (peer == null || peer.level() != player.level() || player.distanceToSqr(peer) > 16 * 16) continue;
            var gift = offering ? ArmorShare.offer(player, peer, Civilization.miner(other)) : null;
            boolean incoming = gift == null;
            if (incoming && tick >= nextArmorShare.getOrDefault(other, 0) && ArmorShare.hasOffer(peer))
                gift = ArmorShare.offer(peer, player, Civilization.miner(agent));
            if (gift == null) continue;
            var donor = incoming ? other : agent;
            var recipient = incoming ? agent : other;
            releaseScouts(java.util.List.of(donor, recipient));
            nextArmorShare.put(donor, tick + 160);
            tasks.start(recipient, incoming ? player : peer, UUID.randomUUID(), gift.receive(), result ->
                    initiative.nextDecision(recipient, server.getTickCount()));
            tasks.start(donor, incoming ? peer : player, UUID.randomUUID(), gift, result ->
                    initiative.nextDecision(donor, server.getTickCount()));
            return true;
        }
        return false;
    }

    /** Both residents must be between jobs. Always let an active construction delivery go first. */
    private boolean shareStarterTimber(Agent receiver, EntityPlayerMPFake p) {
        if (tasks.busy(receiver) || !freeForGear(receiver) || !Farm.ready(p)
                || p.getInventory().getFreeSlot() < 0 || SupplyWork.boards(p) >= 4) return false;
        for (var donor : active.keySet()) {
            if (donor.equals(receiver) || paused.contains(donor) || tasks.busy(donor)
                    || !reflexes.state(donor).isEmpty() || !freeForGear(donor) || requestsFood(donor)) continue;
            var helper = online(donor);
            var pair = SupplyWork.starter(helper, p);
            if (pair == null) continue;
            initiative.supplyGoal(receiver, "Collect timber from " + donor.alias(), pair.take().detail());
            initiative.supplyGoal(donor, "Share timber with " + receiver.alias(), pair.give().detail());
            startTransfer(receiver, p, pair.take());
            startTransfer(donor, helper, pair.give());
            return true;
        }
        return false;
    }

    private void startTransfer(Agent agent, EntityPlayerMPFake p, Skill action) {
        UUID id = UUID.randomUUID();
        autonomous.put(agent, id);
        tasks.start(agent, p, id, action, result -> {
            supplyRoster.finish(agent, id);
            autonomous.remove(agent, id);
            initiative.nextDecision(agent, server.getTickCount());
        });
        supplyRoster.start(agent, id, SupplyRoster.Duty.STOCK);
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
                && !projectMember(a) && (!tasks.busy(a)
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
    private int nextVolunteer;
    private final DecisionTurns builders = new DecisionTurns();
    /** Residents a site still has room for after this round. They do not set out on a trip of their own before the next one. */
    private final Set<Agent> wanted = new HashSet<>();

    /** Blocks from the site within which a resident is called off its own plans. */
    private static final int CALL = MinerCall.NEAR;

    /**
     * Busy with a plan of its own, near a house a player waits for. An order, a trip down a mine and a tree half cut go on.
     * Whether the work can stop at this very moment is asked again right before it does.
     */
    private boolean ownPlans(Agent a, List<ConstructionJob> sites) {
        var job = tasks.job(a);
        if (job == null || !tasks.current(a, autonomous.get(a)) || SiteCall.kept(job) || tasks.felling(a) || !tasks.assigned(a, job)) return false;
        // Food comes first. Hunting and harvesting go on until there is something to eat.
        if (online(a).getFoodData().getFoodLevel() < 12) return false;
        var at = online(a).blockPosition();
        return sites.stream().anyMatch(site -> site.awaited && site.rally() != null && site.rally().distSqr(at) <= Math.pow(reach(a, site), 2));
    }

    /** Whoever was called up from a mine may come out farther off, and still comes. */
    private int reach(Agent a, ConstructionJob site) {
        var called = site == callsFor ? calls.get(a) : null;
        return called == null ? CALL : called.reach();
    }

    private final SiteCall call = new SiteCall();

    /** A house that a player has just asked for calls everybody it has room for, one a tick, see {@link SiteCall}. */
    private void callCrew(int tick) {
        SchematicBuild awaited = null;
        for (var site : commissions) if (site.active() && site.awaited && site instanceof SchematicBuild build) awaited = build;
        try {
            boolean came = false;
            if (call.due(awaited, tick)) {
                came = helpOnSite();
                call.called(came, tick);
            }
            // Everybody up here goes first.
            if (awaited != null && !came && tick % MinerCall.EVERY == 0) callMiners(awaited, tick);
            if (awaited != null && awaited == callsFor) comeUp(awaited);
        } catch (RuntimeException failure) {
            suspendPlanning(failure);
        }
    }

    /**
     * Those down a mine come up for a house that a player waits for, by the way they know. An order of a player, a meal, a fight and a diamond that
     * somebody has begun with go first. One pass over the residents.
     */
    private void callMiners(SchematicBuild site, int tick) {
        if (callsFor != site) {
            callsFor = site;
            calls.clear();
            up.clear();
        }
        next.clear();
        var down = new ArrayList<MinerCall.Miner<Agent>>();
        var goods = new HashMap<String, Integer>();
        int coming = 0;
        for (var agent : roster.members()) {
            if (!active.containsKey(agent)) continue;
            var p = online(agent);
            int way = p == null ? -1 : initiative.wayUp(agent, p, site.rally(), reach(agent, site));
            if (way < 0) continue;
            if (initiative.comingUp(agent) || tasks.current(agent, up.get(agent))) {
                coming++;
                SchematicSupply.held(p).forEach((item, count) -> goods.merge(item, count, Integer::sum));
            } else if (callable(agent, p)
                    // Whoever the site has just sent away for want of work, or could not get there, may dig on for a while.
                    && site.approaches.ready(agent, tick) && site.idled.ready(agent, tick)
                    && calls.computeIfAbsent(agent, a -> new MinerCall.Calls()).ready(p.getBlockY(), tick)) down.add(new MinerCall.Miner<>(agent, way));
        }
        site.expects(goods, tick);
        if (down.isEmpty()) return;
        var need = site.need();
        int open = site.due().values().stream().mapToInt(Integer::intValue).sum();
        var whom = MinerCall.whom(need.room(), coming, need.hands(), open, down);
        if (!whom.isEmpty() && minersFor != site) {
            minersFor = site;
            tellOwner(MinerCall.news(whom.size()));
        }
        next.addAll(whom);
        round = "hands=" + need.hands() + " coming=" + coming + " open=" + open;
    }

    private boolean callable(Agent agent, EntityPlayerMPFake p) {
        return active.containsKey(agent) && initiative.independent(agent) && !paused.contains(agent) && !projectMember(agent) && !conversations.pending(agent)
                && reflexes.state(agent).isEmpty() && p.isAlive() && p.onGround() && p.level() == server.overworld() && Farm.ready(p) && leaves(agent, p);
    }

    /** The next ones of those who are called. Whoever has begun something else meanwhile is asked again in the next round. */
    private void comeUp(SchematicBuild site) {
        for (int i = 0; i < MinerCall.AT_ONCE && !next.isEmpty(); i++) {
            var agent = next.removeFirst();
            var p = online(agent);
            if (p == null || !callable(agent, p)) continue;
            if (tasks.busy(agent)) tasks.cancel(agent, p);
            int before = calls.get(agent).called(p.getBlockY());
            var home = initiative.comeUp(agent, p, tasks, site.rally(), before);
            if (home == null) continue;
            Olympus.LOG.info("event=miner_called agent={} at={} way={} {} before={}", agent.alias(), p.blockPosition().toShortString(),
                    initiative.wayUp(agent, p, site.rally(), MinerCall.FAR), round, before);
            UUID id = UUID.randomUUID();
            autonomous.put(agent, id);
            up.put(agent, id);
            tasks.start(agent, p, id, home, result -> {
                autonomous.remove(agent, id);
                initiative.outcome(result, server.getTickCount());
            });
        }
    }

    /** The house for which whoever ordered it has heard that miners are coming. */
    private SchematicBuild minersFor;
    /** The calls of each of them, and the task on which they come. For one house at a time. */
    private final Map<Agent, MinerCall.Calls> calls = new HashMap<>();
    private final Map<Agent, UUID> up = new HashMap<>();
    /** Those of the last round who have not been called yet, and what it reckoned with. For the log. */
    private final ArrayDeque<Agent> next = new ArrayDeque<>();
    private String round = "";
    private SchematicBuild callsFor;

    /** The house has asked the mines for hands, and a player still waits for it. */
    private boolean waitsForMiners() { return callsFor != null && callsFor.awaited && callsFor.active() && callsFor.rally() != null; }

    /** A miner of its own accord, and between two blocks. */
    private boolean leaves(Agent agent, EntityPlayerMPFake p) {
        var job = tasks.job(agent);
        return job == null || tasks.current(agent, autonomous.get(agent)) && tasks.assigned(agent, job) && !SiteCall.kept(job)
                && !(job instanceof Prospect dig && dig.gem()) && job.yieldForRetreat(p);
    }

    private final KitchenTurns cooks = new KitchenTurns();

    static boolean kitchenOpen(int residents, SupplyRoster supply) {
        return residents >= 12 && supply.count(SupplyRoster.Duty.FOOD) == 0;
    }

    static boolean unanswered(MealRequests meals, Agent patient, int tick) {
        return meals.overdue(patient, tick) && meals.ready(patient, tick, true);
    }

    /** Save ready deliveries and the timber for later courses, including small orders for trim. */
    static Set<String> kitchenReserve(List<CrewBalance.Site> sites) {
        var reserve = new HashSet<String>();
        for (var site : sites) {
            for (var line : site.due().entrySet()) {
                String item = line.getKey();
                if (line.getValue() <= site.held().getOrDefault(item, 0)) continue;
                if (site.open().containsKey(item)) reserve.add(item);
                String bark = SchematicRules.unstripped(item);
                String input = bark == null ? item : bark;
                String log = SchematicMaterials.raw(input, SchematicPlan.SOURCES);
                if (!HouseEnvelope.log(log)) continue;
                reserve.add(log);
                if (CraftPlan.logFamily(input) != null) {
                    reserve.add(input);
                    reserve.add(item);
                } else reserve.add(CraftPlan.logFamily(log) + "_planks");
            }
        }
        return reserve;
    }

    enum KitchenPrep { SURVEY, FIELD, MEAL }

    /** Rank only plain, unreserved stock. The chosen hand still needs a real stove, bench or field visit. */
    static KitchenPrep kitchenPrep(Map<String, Integer> held, int slots, java.util.function.BooleanSupplier field) {
        int wheat = held.getOrDefault("wheat", 0);
        int tables = held.getOrDefault("crafting_table", 0);
        if (wheat >= 3 || held.keySet().stream().anyMatch(id -> SmeltPlan.RECIPES.contains("cooked_" + id))
                && SmeltPlan.fuel(1, held, ignored -> false).isPresent()) return KitchenPrep.MEAL;
        if ((tables > 0 || CraftPlan.tableWood(held))
                && slots >= VillageWork.harvestSlots(false, tables, held.getOrDefault("wheat_seeds", 0), wheat)
                && field.getAsBoolean()) return KitchenPrep.FIELD;
        return KitchenPrep.SURVEY;
    }

    record Cook(Agent agent, float health, int food, boolean nearby, KitchenPrep prep) {
        Cook(Agent agent, float health, int food, boolean nearby) {
            this(agent, health, food, nearby, KitchenPrep.SURVEY);
        }
        boolean fit() { return health >= 14 && food >= 16; }
    }

    static final class KitchenTurns {
        private final DecisionTurns turns = new DecisionTurns();
        private final Map<Agent, Integer> retry = new java.util.HashMap<>();
        private int nextSurvey;
        private int rotateUntil;
        private boolean triedPrep;
        private int checked = -1;
        private Agent waiting;

        // Multiple optional construction launches share the same decision tick.
        boolean check(int tick) {
            if (checked == tick) return false;
            checked = tick;
            waiting = null;
            return true;
        }

        Agent waiting(int tick) { return checked == tick ? waiting : null; }

        void deferRecruitment(int tick, Set<Agent> free, Set<Agent> able, Set<Agent> wanted) {
            var hand = waiting(tick);
            if (hand == null) return;
            able.remove(hand);
            free.remove(hand);
            wanted.add(hand);
        }

        boolean begin(int tick) {
            if (tick < nextSurvey) return false;
            nextSurvey = tick + 40;
            return true;
        }

        List<Cook> order(List<Agent> roster, Map<Agent, Cook> free, int tick) {
            var candidates = turns.order(roster, List.copyOf(free.keySet())).stream().map(free::get).toList();
            return tick < rotateUntil ? candidates.stream().filter(Cook::fit).toList() : kitchenOrder(candidates);
        }

        Cook select(List<Cook> ordered, int tick, boolean daylight, java.util.function.Predicate<Agent> safe) {
            // One equipped hand may jump the queue. If that survey misses too,
            // keep the original whole-roster rotation until work or a quiet spell.
            if (tick >= rotateUntil) triedPrep = false;
            Cook next = null;
            for (var cook : ordered) {
                if (tick < retry.getOrDefault(cook.agent(), 0)) continue;
                if (next == null || daylight && !triedPrep && cook.nearby() && cook.prep().compareTo(next.prep()) > 0)
                    next = cook;
            }
            if (next == null) return null;
            boolean equipped = daylight && next.nearby() && next.prep() != KitchenPrep.SURVEY;
            if (tick < nextSurvey && !equipped) return null;
            if (!safe.test(next.agent())) {
                failed(next.agent(), tick);
                return null;
            }
            if (begin(tick)) {
                if (equipped) triedPrep = true;
                return next;
            }
            // Only defer optional work until the next survey. Revalidate every decision round.
            waiting = next.agent();
            return null;
        }

        void failed(Agent helper, int tick) { retry.put(helper, tick + 200); }

        void surveyed(Agent helper, int tick, boolean foundWork) {
            turns.dispatched(helper);
            if (!foundWork) failed(helper, tick);
            // While surveys keep missing, let the whole roster rotate past the yard.
            rotateUntil = foundWork ? 0 : tick + 200;
        }
    }

    /** Keep the rotating turn order within each group. Only free hands enter this list. */
    static List<Cook> kitchenOrder(List<Cook> turns) {
        var yard = new ArrayList<Cook>();
        var away = new ArrayList<Cook>();
        for (var cook : turns) {
            if (!cook.fit()) continue;
            (cook.nearby() ? yard : away).add(cook);
        }
        yard.addAll(away);
        return yard;
    }

    // A nearby meeting point would enable the longer yard-to-field route.
    static boolean localHarvest(long clock, BlockPos feet, BlockPos yard) {
        return Math.floorMod(clock, 24000L) < 11000L && (yard == null || feet.distSqr(yard) > 64 * 64);
    }

    /** Work where the volunteer is. No trip to the yard, seed search or new planting. */
    private Skill localKitchen(Agent helper, EntityPlayerMPFake p) {
        var work = MealRequests.bake(tasks, p, 2);
        if (work == null) work = MealRequests.cooking(tasks, p, 3);
        if (work != null) return work;
        if (!localHarvest(p.level().getOverworldClockTime(), p.blockPosition(), tasks.claims().meetingPoint())) return null;
        work = Provisions.berries(p, tasks.claims());
        if (work != null) return work;
        // Visit an existing local field (48 blocks, five vertical), with a second loaf if ripe.
        work = tasks.village.helpFields(helper, p, tasks, null);
        if (work instanceof FieldHelp field) field.stockUp();
        return work;
    }

    private record KitchenShift(Skill work, Agent patient, BooleanSupplier emergency) {}
    private final CookTurn returnedCook = new CookTurn();

    // One site FOOD shift at a time. No task or meal is reserved while waiting for the planner.
    static final class CookTurn {
        private record Offer(Agent helper, Agent patient, int finished, int interval, BooleanSupplier eligible) {}
        private Offer pending;

        void after(Tasks.Completion result, Agent patient, int now, Performance.Budget budget, BooleanSupplier eligible) {
            pending = result.status().equals("succeeded") && patient != null && eligible.getAsBoolean()
                    ? new Offer(result.agent(), patient, now, budget.decisionInterval(), eligible) : null;
        }

        void interrupt(Agent agent) {
            if (pending != null && (agent.equals(pending.helper()) || agent.equals(pending.patient()))) pending = null;
        }

        void cadence(Performance.Budget budget) {
            if (pending != null && pending.interval() != budget.decisionInterval()) pending = null;
        }

        Agent advance(int now, Performance.Budget budget) {
            cadence(budget);
            var offer = pending;
            if (offer == null) return null;
            int age = now - offer.finished();
            int wait = Math.floorMod(-offer.finished(), offer.interval());
            if (age < 0 || age > wait || !offer.eligible().getAsBoolean()) {
                pending = null;
                return null;
            }
            // Maintenance precedes planning on a shared tick. Include that pass, then forget the offer.
            if (age == wait) pending = null;
            return offer.helper();
        }
    }

    // A field visit can end outside ordinary delivery range. Keep the cook on the same shift
    // for a return to the active yard unless a local patient can already be served.
    private KitchenShift kitchenReturn(Skill work, Agent helper, EntityPlayerMPFake p, List<SchematicBuild> sites, int tick) {
        var local = new KitchenShift(work, null, () -> false);
        if (!(work instanceof FieldHelp || work instanceof Workshop.BenchJob)) return local;
        var kitchen = work instanceof FieldHelp field ? field.aisleFeet() : p.position();
        var offer = local;
        var selected = KitchenReturn.Recipient.NONE;
        for (var patient : active.keySet()) {
            if (!KitchenReturn.open(meals, helper, patient, tick)) continue;
            var recipient = onlineOrNull(patient);
            if (recipient == null || recipient.level() != p.level() || recipient.isInvisibleTo(p)
                    || !requestsFood(patient) || !MenuActions.hasRoom(recipient, net.minecraft.world.item.Items.BREAD.getDefaultInstance())) continue;
            BooleanSupplier urgent = () -> reflexes.requestsFood(patient)
                    && MealPolicy.critical(recipient.getFoodData().getFoodLevel(), recipient.getHealth());
            // Miners cannot make the longer local relief trip with a single portion.
            if (KitchenReturn.nearby(kitchen, recipient.position(), Civilization.miner(helper) && urgent.getAsBoolean())) return local;
            if (selected == KitchenReturn.Recipient.MEMBER) continue;
            for (var site : sites) {
                java.util.function.Supplier<KitchenReturn.Recipient> role = () -> KitchenReturn.recipient(tasks.claims(),
                        site, patient, recipient.blockPosition(), urgent.getAsBoolean(),
                        !tasks.busy(patient) && !projectMember(patient) && !conversations.pending(patient));
                var target = role.get();
                if (target.compareTo(selected) <= 0) continue;
                BooleanSupplier requested = () -> onlineOrNull(helper) == p && onlineOrNull(patient) == recipient
                        && !paused.contains(helper) && !projectMember(helper) && !conversations.pending(helper)
                        && initiative.canShare(helper) && reflexes.state(helper).isEmpty()
                        && role.get() == target && requestsFood(patient)
                        && KitchenReturn.open(meals, helper, patient, server.getTickCount());
                BooleanSupplier emergency = () -> target == KitchenReturn.Recipient.MEMBER && urgent.getAsBoolean();
                var candidate = KitchenReturn.attach(work, kitchen, p, recipient, tasks.claims(), site, requested, emergency);
                if (candidate == work) continue;
                selected = target;
                var before = KitchenReturn.Bread.read(p);
                offer = new KitchenShift(candidate, patient, () -> planningEnabled && !stopped
                        && !tasks.busy(helper) && !routine.holding(helper)
                        && requested.getAsBoolean() && emergency.getAsBoolean()
                        && p.onGround() && !p.isUsingItem() && Farm.ready(p) && recipient.isAlive() && !recipient.isRemoved()
                        && p.level() == server.overworld() && p.level() == recipient.level() && !recipient.isInvisibleTo(p)
                        && KitchenReturn.inBounds(p.blockPosition(), site.rally(), recipient.blockPosition())
                        && KitchenReturn.nearby(p.position(), recipient.position(), true)
                        && KitchenReturn.Bread.read(p).paidSingleSince(before)
                        && KitchenReturn.canCarryLast(true, MealRun.portions(p), p.getHealth(), p.getFoodData().getFoodLevel(), false)
                        && MealRun.lastResort(p, recipient) && MenuActions.hasRoom(recipient, net.minecraft.world.item.Items.BREAD.getDefaultInstance())
                        && Protection.permits(p, p.blockPosition()) && Protection.permits(p, site.rally())
                        && Protection.permits(p, recipient.blockPosition()) && Protection.permits(recipient, recipient.blockPosition()));
                break;
            }
        }
        return offer;
    }

    /** A drawing can offer work to every free resident before personal food shifts run.
     * Spend at most one dispatch on actual food work. Never pull a worker off a job. */
    private boolean siteKitchen(List<SchematicBuild> sites, Map<Agent, EntityPlayerMPFake> able, int tick) {
        if (!cooks.check(tick) || sites.isEmpty() || able.isEmpty() || !kitchenOpen(active.size(), supplyRoster)) return false;
        if (active.keySet().stream().noneMatch(a -> unanswered(meals, a, tick) && requestsFood(a))) return false;
        boolean day = Math.floorMod(server.overworld().getOverworldClockTime(), 24000L) < 11000L;
        boolean cooling = tick < cooks.nextSurvey;
        if (cooling && (!day || cooks.triedPrep && tick < cooks.rotateUntil)) return false;
        var free = new LinkedHashMap<Agent, Cook>();
        Set<String> reserve = null;
        for (var helper : able.keySet()) {
            var p = able.get(helper);
            if (tasks.busy(helper) || routine.holding(helper) || !initiative.canShare(helper)) continue;
            boolean nearby = sites.stream().anyMatch(site -> p.blockPosition().distSqr(site.rally()) <= 64 * 64);
            if (cooling && !nearby) continue;
            var cook = new Cook(helper, p.getHealth(), p.getFoodData().getFoodLevel(), nearby);
            if (!cook.fit() || p.getInventory().getFreeSlot() < 0 || MealRun.spare(p)) continue;
            var held = SchematicSupply.held(p);
            if (day && nearby && !held.isEmpty()) {
                int slots = (int) p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).count();
                var prep = kitchenPrep(held, slots, () -> tasks.village.kitchenField(helper, p.blockPosition(),
                        tasks.claims().meetingPoint(), tick, center -> tasks.claims().availableStation(p, center)));
                cook = new Cook(helper, cook.health(), cook.food(), true, prep);
            }
            if (cooling && cook.prep() == KitchenPrep.SURVEY) continue;
            if (!held.isEmpty()) {
                if (reserve == null) reserve = kitchenReserve(sites.stream().map(SchematicBuild::need).toList());
                if (held.keySet().stream().anyMatch(reserve::contains)) continue;
            }
            free.put(helper, cook);
        }
        var cook = cooks.select(cooks.order(roster.members(), free, tick), tick, day,
                a -> !CaveAscent.underBank(able.get(a)) && !CaveAscent.minePassage(able.get(a)));
        if (cook == null) return false;
        var helper = cook.agent();
        var p = able.get(helper);
        // Only one garden or kitchen survey per interval. A miss still leaves this hand free.
        // foodShift advances the survey cooldown. Remember which aisle was due before that check.
        var plot = day && cook.nearby() && KitchenTimber.canCarry(p)
                ? tasks.village.kitchenPlot(helper, p.blockPosition(), tasks.claims().meetingPoint(), tick,
                        center -> tasks.claims().availableStation(p, center)) : null;
        var work = cook.nearby() ? initiative.foodShift(helper, p, tasks) : localKitchen(helper, p);
        if (work == null && plot != null) {
            var pack = MenuActions.inventory(p);
            work = KitchenTimber.prepare(helper, p, tasks, plot, FieldHelp.BENCH_RANGE_SQR,
                    (log, boards) -> new FieldHelp.BenchWood(helper, log, boards).available(tasks.claims(), p, pack));
        }
        cooks.surveyed(helper, tick, work != null);
        if (work == null) return false;
        var shift = kitchenReturn(work, helper, p, sites, tick);
        work = shift.work();
        var id = UUID.randomUUID();
        initiative.supplyGoal(helper, "Prepare food for the crew", work.detail());
        tasks.start(helper, p, id, work, result -> {
            supplyRoster.finish(helper, id);
            returnedCook.after(result, shift.patient(), server.getTickCount(), performance.active(), shift.emergency());
            int now = server.getTickCount();
            if (!result.status().equals("succeeded")) cooks.failed(helper, now);
            initiative.outcome(result, now);
        });
        supplyRoster.start(helper, id, SupplyRoster.Duty.FOOD);
        Olympus.LOG.info("event=site_kitchen agent={} task={} nearby={}", helper.alias(), work.skillName(), cook.nearby());
        return true;
    }

    /** Public work is interruptible only at the same safe checkpoints as a crew shift. */
    private boolean helpOnSite() {
        wanted.clear();
        if (!building()) return false;
        int tick = server.getTickCount();
        var sites = construction();
        var free = new LinkedHashMap<Agent, EntityPlayerMPFake>();
        for (var helper : builders.order(roster.members(), java.util.List.copyOf(active.keySet()))) {
            // Give a released core worker a chance to reclaim their berth on the
            // next backfill round before borrowing them for a different site.
            if (sites.stream().anyMatch(site -> site.vacancies.containsKey(helper)
                    && site.approaches.ready(helper, tick) && tick <= site.vacancies.get(helper) + 20)) continue;
            if (projectMember(helper) || tick < nextContribution.getOrDefault(helper, 0) || paused.contains(helper)
                    || conversations.pending(helper) || !reflexes.state(helper).isEmpty()
                    // Somebody in manual mode waits for the player's own order.
                    || !initiative.independent(helper)
                    || tasks.busy(helper) && !tasks.surveyingTimber(helper, independentForage.get(helper)) && !ownPlans(helper, sites)) continue;
            var p = online(helper);
            boolean permitted = Protection.permits(p, p.blockPosition());
            if (p.level() == server.overworld() && Farm.ready(p) && p.onGround()
                    && sites.stream().anyMatch(site -> SiteCall.reaches(permitted, site))) {
                free.put(helper, p);
                if (waitsForMiners() && initiative.first(helper, p, callsFor.rally(), requestsFood(helper)) == MinerCall.First.JOIN) initiative.upHere(helper, p);
            }
        }
        // The drawings say whom they can use. Everybody else keeps to personal work.
        var drawings = sites.stream().filter(SchematicBuild.class::isInstance).map(SchematicBuild.class::cast).toList();
        var able = new LinkedHashMap<>(free);
        // Whoever is down a mine comes up first, see {@link #callMiners}, and joins at its entrance.
        able.entrySet().removeIf(e -> initiative.onExpedition(e.getKey()) || drawings.stream().anyMatch(site -> site.awaited && MinerWay.below(e.getValue(), site.rally())));
        if (siteKitchen(drawings, able, tick)) return true;
        cooks.deferRecruitment(tick, free.keySet(), able.keySet(), wanted);
        var offers = CrewBalance.round(drawings, able, tick, helper -> !tasks.busy(helper));
        var order = new java.util.LinkedHashSet<>(offers.keySet());
        order.addAll(free.keySet());
        wanted.addAll(offers.keySet());
        for (var helper : order) {
            wanted.remove(helper);
            var p = free.get(helper);
            var offered = offers.getOrDefault(helper, List.of());
            boolean needsMeal = requestsFood(helper);
            boolean expedition = initiative.onExpedition(helper);
            if (p.getFoodData().getFoodLevel() < 5) continue;
            // A player-approved Studio commission can use an empty-handed
            // helper for site work. Reserve starter timber on automatic jobs.
            Skill work = null;
            for (int i = 0; i < sites.size() && work == null; i++) {
                var site = drawings.size() == sites.size() && !expedition ? i < offered.size() ? offered.get(i) : null
                        : sites.get((nextVolunteer + i) % sites.size());
                if (site == null || !expedition && site instanceof SchematicBuild && !offered.contains(site)
                        || !SiteCall.reaches(Protection.permits(p, p.blockPosition()), site)) continue;
                if (expedition && site instanceof SchematicBuild build && !tasks.busy(helper) && build.needsSlate()) {
                    Skill delivery = initiative.deliverStone(helper, p, tasks);
                    if (delivery != null) {
                        builders.dispatched(helper);
                        tasks.start(helper, p, UUID.randomUUID(), delivery,
                                result -> initiative.outcome(result, server.getTickCount()));
                        return true;
                    }
                    expedition = initiative.onExpedition(helper);
                }
                if (site instanceof SchematicBuild build) {
                    // A low pantry forecast is not itself an emergency. Meal deliveries and
                    // urgent reflexes still run first, and an active mine trail keeps its exit.
                    if (expedition || needsMeal && p.getHealth() <= 8 && p.getFoodData().getFoodLevel() <= 12) continue;
                    if (needsMeal && !tasks.busy(helper) && !reflexes.requestsFood(helper)) {
                        var meal = meals.beforeDeparture(helper, tick, build.away(p.blockPosition()),
                                () -> Provisions.atHand(p, tasks.claims()));
                        if (meal != null) {
                            startForage(helper, p, meal);
                            return true;
                        }
                    }
                } else if (expedition || needsMeal || p.getHealth() < 10 || p.getFoodData().getFoodLevel() < 10
                        || CaveAscent.underBank(p) || site instanceof BaseProject
                        && (preparingMineKit(helper, p) || gatheringMineTimber(helper))) continue;
                // Whoever has plans of its own leaves them for a house that somebody waits for, and between two steps only.
                // Asking for that stops the hands, so the site has to want them first.
                if (tasks.busy(helper) && !tasks.surveyingTimber(helper, independentForage.get(helper))
                        && !(ownPlans(helper, List.of(site)) && site instanceof SchematicBuild build && build.takes(helper, p)
                        && tasks.job(helper).yieldForRetreat(p))) continue;
                work = site.volunteer(helper, p);
                if (work != null) nextVolunteer = (nextVolunteer + i + 1) % sites.size();
            }
            if (work == null) continue;
            if (tasks.busy(helper)) {
                Olympus.LOG.info("event=own_plans_left agent={} work=\"{}\"", helper.alias(), tasks.job(helper).detail());
                tasks.cancel(helper, p);
            }
            builders.dispatched(helper);
            initiative.contribute(helper);
            tasks.start(helper, p, UUID.randomUUID(), work, result -> {
                int now = server.getTickCount();
                nextContribution.put(helper, now + (result.status().equals("succeeded") ? 0 : 120));
                initiative.outcome(result,now);
            });
            return true;
        }
        return false;
    }

    /** A free resident can fill a shortage even between personal decision rounds. */
    private boolean helpBuilders() {
        if (project == null || !project.seekingTimber()) return false;
        var waiting = cooks.waiting(server.getTickCount());
        var candidates = new java.util.ArrayList<Agent>();
        var spare = new java.util.HashMap<Agent, Integer>();
        for (var helper : active.keySet()) {
            if (paused.contains(helper) || projectMember(helper) || !initiative.mode(helper).equals("civilization")
                    || initiative.onExpedition(helper) || conversations.pending(helper) || helper.equals(waiting)
                    || !reflexes.state(helper).isEmpty() || requestsFood(helper)
                    || tasks.busy(helper) && !tasks.surveyingTimber(helper, independentForage.get(helper))) continue;
            if (preparingMineKit(helper, online(helper)) || gatheringMineTimber(helper)) continue;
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
        if (interruptedGallery == null && project == null && !building()
                && (journal.latest() == null || journal.latest().state().equals("built"))) {
            var beside = journal.interruptedBeside();
            if (beside != null) {
                journal.adopt(beside);
                interruptedGallery = beside;
                assemblingSince = -1;
            }
        }
        var entry = interruptedGallery;
        if (entry == null || tick < galleryRetry || building() || project != null || entry != journal.latest()
                || roofing || ownerExpansion || journal.settlement().pending() > 0
                || library.loading() || library.hasPlan()) return false;
        // Check at decision boundaries while recruiting. Otherwise a free worker
        // can start another long errand between two crew availability checks.
        galleryRetry = tick + performance.active().decisionInterval();
        if (assemblingSince < 0) assemblingSince = tick;
        // An approved empty site or partial frame may have no verified
        // doorway. Use the exact recorded plan after an automatic crew
        // loss too. A review alone never queues a construction job.
        if (!hasVerifiedEntrance(entry)) {
            var at = new BlockPos(entry.x(), entry.y(), entry.z());
            var workers = recruit(at, 3, true);
            if (workers.size() < 3) {
                // Miners do not come back near the house by themselves. After a minute the nearest are called.
                if (tick - assemblingSince < 1200 || !pending.isEmpty()) return false;
                try {
                    var order = resumeCrew(at, entry.cells().size(), false);
                    reassign(order);
                    workers = order.crew();
                } catch (IllegalArgumentException | IllegalStateException unavailable) {
                    galleryRetry = tick + 200;
                    return false;
                }
            }
            try {
                resumeSite(entry, entry.siteLayout(), workers);
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                interruptedGallery = null;
                live.event(null, "Could not resume the saved site. " + invalid.getMessage(), "deferred");
                return false;
            }
            houseSurvey = true;
            Olympus.LOG.info("event=supply_rejoined origin={} workers={}", at.toShortString(),
                    workers.stream().map(Agent::alias).toList());
            return true;
        }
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
        if (!reassembling) districtAttempts++;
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
                    && !p.isOnFire() && !Protection.blocked(p.level(), p.blockPosition())
                    && !initiative.onExpedition(agent) && !conversations.pending(agent) && reflexes.state(agent).isEmpty()
                    && (!tasks.busy(agent) || tasks.surveyingTimber(agent, independentForage.get(agent)))
                    && p.containerMenu == p.inventoryMenu && MenuActions.canUseMenu(p) && !CaveAscent.underBank(p);
            candidates.add(new GalleryEntrance.Candidate(agent, p.getHealth(), p.getFoodData().getFoodLevel(),
                    p.blockPosition().distSqr(at), p.getBlockY() - at.getY(), available, MenuActions.inventory(p)));
        }
        return GalleryEntrance.recruit(entry.workers(), candidates, waited, paidSide(entry), roster);
    }

    private boolean hasVerifiedEntrance(ProjectJournal.Entry entry) {
        paidSide(entry);
        return verifiedEntrance;
    }

    // A receipt is immutable. Only price a saved wing once while waiting for a crew.
    private int paidSide(ProjectJournal.Entry entry) {
        if (inspectedGallery != entry) {
            var entrance = GalleryEntrance.paid(entry);
            verifiedEntrance = entrance != null;
            inspectedSide = entrance == null ? 0 : entrance.paidSide();
            inspectedGallery = entry;
        }
        return inspectedSide;
    }

    private boolean canPatch(Agent a) {
        return !paused.contains(a) && initiative.mode(a).equals("civilization") && maintenance.acceptsBlastWork(a)
                && !initiative.onExpedition(a) && !conversations.pending(a) && !routine.holding(a)
                && reflexes.state(a).isEmpty() && online(a).level() == server.overworld();
    }

    // Offer a repair to a free resident before the next round of construction recruits.
    private boolean patchGround(int tick) {
        var candidates = active.keySet().stream().filter(a -> !tasks.busy(a) && !projectMember(a) && canPatch(a))
                .sorted(java.util.Comparator.comparingInt((Agent a) -> Craters.hasSoil(online(a)) ? 0 : 1)).toList();
        for (var worker : candidates) {
            var player = online(worker);
            var fill = Craters.offer(worker, player, tasks);
            if (fill == null) continue;
            initiative.nextDecision(worker, tick);
            var id = UUID.randomUUID();
            autonomous.put(worker, id);
            tasks.start(worker, player, id, fill, result -> {
                autonomous.remove(worker, id);
                initiative.outcome(result, server.getTickCount());
            });
            return true;
        }
        return false;
    }

    private SupplyRoster.Needs shortages(int residents) {
        int boards = 0, meals = 0, hungry = 0, stone = 0;
        for (var agent : active.keySet()) {
            var p = online(agent);
            if (paused.contains(agent) || !p.isAlive() || p.level() != server.overworld()
                    || !initiative.mode(agent).equals("civilization")) continue;
            if (requestsFood(agent)) hungry++;
            // A miner's travel kit and the crew's earmarked supplies cannot fund another job.
            if (projectMember(agent) || !initiative.canShare(agent)) continue;
            boards += Math.min(48, SupplyWork.boards(p));
            meals += MealRun.portions(p);
            stone += Math.min(64, Prospect.stone(p));
        }
        return new SupplyRoster.Needs(residents, boards, meals, hungry, stone,
                project == null ? 0 : project.timberWorkers(), project != null && project.coordinatingTimber());
    }

    private void plan() {
        if (!planningEnabled) return;
        int tick = server.getTickCount();
        routine.tick(tick, active.keySet().stream().filter(a -> !paused.contains(a)).toList(), this::onlineOrNull,
                a -> conversations.pending(a) || projectMember(a) || requestsFood(a));
        boolean damage = Craters.pending(server.overworld());
        if (returnToGallery(tick)) return;
        if (project != null && project.active()) project.reportGoals(initiative);
        if (houseSurvey && !ownerExpansion && project != null && (project.rejectedSurvey() || project.supplyFailure())) {
            houseSurvey = false;
            int delay = Settlement.surveyDelay(districtAttempts, project.noPlotFound() || project.lostScout());
            if (delay > 0) {
                if (project.noPlotFound()) missedPlots++;
                surveyRotation++;
                nextSurvey = tick + delay;
                // Leave the courtyard free for finishing work until the scouts
                // actually depart. An explicit project supersedes this retry.
                waitingForPlot = project;
                if (project.lostScout()) {
                    Olympus.LOG.info("event=survey_regroup cause=death delay={} missedPlots={}", delay, missedPlots);
                }
                live.event(null, project.lostScout() ? "We lost a surveyor. A fresh crew will return after recovery."
                        : delay > 600 ? "No open plot. We’ll scout again in " + delay / 20 + " seconds."
                        : "House preparation stalled. A different crew will try after resupplying.", "deferred");
            }
        }
        if (autoProject && project != null && (project.rejectedSurvey() || project.supplyFailure() && starterSupplyRetries < 2)) {
            if (project.supplyFailure()) starterSupplyRetries++;
            project = null;
            autoProject = false;
            surveyRotation++;
            nextSurvey = tick + 400;
            live.event(null, "Shelter preparation stalled. Gathering supplies before trying another crew.", "deferred");
        }
        var idle = active.keySet().stream().filter(a -> !paused.contains(a) && !projectMember(a) && (!tasks.busy(a) || routine.onShift(a)) && !routine.holding(a)
                && reflexes.state(a).isEmpty() && initiative.due(a, tick)
                && active.get(a).player().isAlive() && active.get(a).player().onGround()
                && !Protection.blocked(active.get(a).player().level(), active.get(a).player().blockPosition())).toList();
        var settlement = journal.settlement();
        // Dispatch the lead climber first. A delivery must never take priority
        // over freeing the only way out for the workers immediately behind.
        boolean priorityStarted = false;
        for (var worker : idle.stream().sorted(java.util.Comparator.comparingInt(
                (Agent a) -> online(a).getBlockY()).reversed()).toList()) {
            if (conversations.pending(worker) || projectMember(worker)) continue;
            var player = online(worker);
            var climb = initiative.clearStairs(worker, player, tasks, settlement);
            if (climb == null) continue;
            initiative.nextDecision(worker, tick);
            tasks.start(worker, player, UUID.randomUUID(), climb, result -> initiative.outcome(result, server.getTickCount()));
            priorityStarted = true;
            break;
        }
        // Someone who joined on top of a tree, or was left up in the window of a house that is being built, comes down
        // before anything else. Up there no walk leads anywhere, and the crew cannot close the wall.
        for (var worker : idle) {
            var player = online(worker);
            if (tasks.busy(worker) || conversations.pending(worker) || projectMember(worker)
                    || tick < nextDescent.getOrDefault(worker, 0)) continue;
            Skill way = TreeDescent.stranded(player) ? new TreeDescent(tasks.claims())
                    : SiteExit.plan(player, journal.latest(), tasks.claims());
            if (way == null) for (var site : construction()) if (site instanceof SchematicBuild build && (way = build.wayDown(player)) != null) break;
            if (way == null) continue;
            initiative.nextDecision(worker, tick);
            tasks.start(worker, player, UUID.randomUUID(), way, result ->
                    nextDescent.put(worker, server.getTickCount() + (result.status().equals("succeeded") ? 0 : 600)));
        }
        idle = idle.stream().filter(a -> !tasks.busy(a) || routine.onShift(a)).toList();
        if (waitingForPlot != null) {
            if (waitingForPlot != project || ownerExpansion || stopped || library.loading() || library.hasPlan()
                    || settlement.pending() > 0 || building()) waitingForPlot = null;
            else if (tick >= nextSurvey && !roofing && library.status() == null && active.keySet().stream()
                    .filter(a -> initiative.mode(a).equals("civilization") && !paused.contains(a)
                            && online(a).level() == server.overworld()).limit(6).count() == 6) {
                settlement.expand(1);
                waitingForPlot = null;
            }
        }
        boolean needsCrew = tick >= nextSurvey && !roofing && !library.loading() && !library.hasPlan()
                && !building() && (settlement.pending() > 0
                || (founding != null || surveyRotation > 0) && project == null && journal.latest() == null);
        // A repeatedly blocked miner used to consume every decision round.
        // Reserve an independent turn for the rest of the roster, even on Eco.
        if (priorityStarted) idle = idle.stream().filter(a -> !tasks.busy(a)
                && !CaveAscent.minePassage(online(a)) && !CaveAscent.underBank(online(a))).toList();
        boolean helping = deliverMeal(idle, tick);
        // One successful meal delivery must not monopolize every collection turn.
        if (damage && building()) helping |= patchGround(tick);
        // Give the approved commission first use of this round's dispatch
        // capacity, before free residents set out on unrelated long trips.
        // An eco round is five times as long, so it starts as many.
        int slots = construction().stream().anyMatch(SchematicBuild.class::isInstance)
                ? DecisionTurns.launches(active.size(), Performance.BALANCED) : 1;
        boolean joined = false;
        for (int i = 0; i < slots && helpOnSite(); i++) joined = true;
        helping |= collectDrops(tick);
        helping |= joined || helpBuilders();
        if (helping) idle = idle.stream().filter(a -> !tasks.busy(a) && !wanted.contains(a)).toList();
        else if (cooks.waiting(tick) != null) idle = idle.stream().filter(a -> !a.equals(cooks.waiting(tick))).toList();
        if (idle.isEmpty() && !needsCrew) return;
        // Availability for a cooperative shift is independent of the next personal decision timer.
        var available = availableBuilders(active.keySet().stream().filter(a -> !paused.contains(a)
                && (!tasks.busy(a) || routine.onShift(a) || needsCrew && tasks.surveyingTimber(a, independentForage.get(a))
                    && !gatheringMineTimber(a))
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
        int drawnHomes = schematics == null ? 0 : schematics.homes();
        boolean checkGrowth = (established || AstraHouse.ENABLED && drawnHomes > 0)
                && !building() && !onBase() && drawing == null && residents >= 3 && tick >= nextDistrict
                && !ownerExpansion && districtAttempts < 3 && settlement.pending() == 0
                && (drawnHomes > 0 || !settlement.completed().isEmpty()) && library.status() == null && !library.loading();
        boolean full = checkGrowth && !available.isEmpty() && tasks.furnishings.needsSpace(online(available.getFirst()), tasks);
        if (checkGrowth && (full || residents >= 6 && (initiative.provisioned() || tick >= nextDistrict + 1800))
                && settlement.completed().size() + drawnHomes < Settlement.homesFor(residents, full)) {
            autoProject = false;
            settlement.expand(1);
            live.event(null, full ? "Storage is full. Surveying a new house for beds and supplies."
                    : "The next households need space. The crew will survey a new house.", "started");
        }
        boolean pendingHouse = !roofing && drawing == null && tick >= nextDrawing
                && (ownerExpansion || tick >= nextSurvey) && settlement.pending() > 0
                && !building() && library.status() == null && !library.loading();
        if (pendingHouse && !settlement.completed().isEmpty()) {
            var home = settlement.completed().getFirst();
            var center = new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2);
            var byDistance = java.util.Comparator.comparingDouble((Agent a) -> online(a).blockPosition().distSqr(center));
            // After a missed site, give residents on the outskirts first look instead of
            // making each crew repeat the very same survey from the front doorstep.
            crew = nearbyCrew(available.stream().filter(a -> online(a).blockPosition().distSqr(center) <= 24 * 24)
                    .sorted(!ownerExpansion && missedPlots > 0 ? byDistance.reversed() : byDistance).toList(), null);
        }
        if (pendingHouse && crew.isEmpty() && regroup(available, settlement)) return;
        if (pendingHouse && crew.size() == 3) {
            try {
                if (AstraHouse.ENABLED) {
                    requestDrawing(crew, online(crew.getFirst()).blockPosition(), true, false, false);
                    return;
                }
                var order = TownDesign.next(settlement, ownerExpansion, missedPlots);
                var plan = localHouse(crew, null, order.selection());
                releaseScouts(crew);
                startProject(crew.get(0), crew.get(1), crew.get(2), null, plan);
                if (order.allowStyleVote()) project.allowSettlementStyle();
                else project.keepTownStyle();
                if (portalWorthwhile(online(crew.getFirst()))) project.offerPortal();
                settlement.assigned();
                if (!ownerExpansion) {
                    if (missedPlots > 0) project.lookForTerrace();
                    houseSurvey = true;
                    districtAttempts++;
                    Olympus.LOG.info("event=district_survey attempt={} missedPlots={} design={} width={} depth={}",
                            districtAttempts, missedPlots, plan.name(), plan.plan().width(), plan.plan().depth());
                }
                live.event(null, "Settlement crew selected " + plan.name(), "started");
            } catch (IllegalStateException blocked) {
                crew.forEach(worker -> initiative.delay(worker, tick));
                live.event(null, blocked.getMessage(), "deferred");
            }
            return;
        }
        // A saved Studio house continues to take priority after a restart. Whoever has just called everything off does not get
        // a house of the crew's own instead.
        if (tick >= nextSurvey && tick >= nextDrawing && drawing == null && drawnHomes == 0 && !ownerExpansion
                && !ownerHouse && !building() && !onBase() && project == null && journal.latest() == null
                && settlement.pending() == 0 && library.status() == null && crew.size() == 3
                && (schematics == null || schematics.sites().stream().noneMatch(s -> AstraHouse.authored(s.name()) || comingBack(s)))) {
            try {
                if (AstraHouse.ENABLED) {
                    requestDrawing(crew, founding == null ? online(crew.getFirst()).blockPosition() : founding.point(),
                            false, false, false);
                    return;
                }
                var firstHome = localHouse(crew, founding == null ? null : founding.point(),
                        TownDesign.founding(foundingStyle, residents, surveyRotation));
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
        SupplyRoster.Needs needs = null;
        for (var agent : turns.order(roster.members(), idle)) {
            if (tasks.busy(agent) && !routine.onShift(agent) || projectMember(agent)) continue;
            // Allow group login to settle. A missing third player must not suspend work indefinitely.
            // Somebody under rock has a way out to find first, with what is in the pack.
            if (tick < 200 && online(agent).level().canSeeSky(online(agent).blockPosition()) && initiative.priority(agent).equals("balanced")
                    && initiative.mode(agent).equals("civilization") && !Civilization.miner(agent) && !agent.slot().equals("Demeter")
                    && project == null && journal.latest() == null && active.keySet().stream()
                    .filter(a -> initiative.mode(a).equals("civilization")).count() < 3) {
                initiative.building(agent, 0, "Forming a three-player crew");
                continue;
            }
            var player = online(agent);
            if (initiative.mode(agent).equals("civilization")) initiative.nextDecision(agent, tick);
            else initiative.delay(agent, tick);
            Skill skill = null;
            boolean house = waitsForMiners() && initiative.mode(agent).equals("civilization") && Farm.ready(player) && player.onGround() && player.level() == server.overworld();
            if (house && initiative.first(agent, player, callsFor.rally(), requestsFood(agent)) == MinerCall.First.CLIMB) {
                skill = initiative.climbs(agent, player, tasks);
                // Up. The house takes them in the next tick.
                if (skill == null) continue;
            }
            if (skill == null && initiative.mode(agent).equals("civilization")) skill = maintenance.inspect(agent, player, settlement.completed(), tasks, tick);
            // Old furnaces are for somebody who is up here and whom no house has called.
            if (skill == null && initiative.mode(agent).equals("civilization") && !requestsFood(agent) && !initiative.comingUp(agent) && !(house && calls.containsKey(agent) && calls.get(agent).came()))
                skill = tasks.claims().kilns.collect(tasks, player);
            // Somebody on the way up out of a mine goes on with that.
            if (skill == null && initiative.mode(agent).equals("civilization") && !initiative.onExpedition(agent)) skill = PitLoad.idle(tasks, player);
            if (skill == null && initiative.mode(agent).equals("civilization")) skill = tasks.claims().leftSteps.idle(player, tasks.claims());
            if (skill == null && initiative.mode(agent).equals("civilization")) skill = Workshop.tidy(tasks, player);
            if (skill == null && shareArmor(agent, player, tick)) return;
            boolean shared = initiative.canShare(agent) && player.level() == server.overworld();
            if (shared && needs == null) needs = shortages(residents);
            boolean timberCovered = shared && !supplyRoster.open(needs, SupplyRoster.Duty.TIMBER);
            if (skill == null) skill = tasks.personalChoice(agent, timberCovered, () ->
                    initiative.choose(agent, player, tasks, settlement, reflexes.combat(agent),
                            residents >= 12 && !needsCrew && !building() && settlement.pending() == 0
                                    && !settlement.completed().isEmpty()));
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
                SupplyRoster.Duty duty = null;
                if (shared && SupplyWork.request(skill)) {
                    if (!timberCovered) {
                        duty = SupplyRoster.Duty.TIMBER;
                    } else {
                        boolean check = supplyRoster.check(agent, tick);
                        if (check && needs.boards() >= 24 && supplyRoster.count(SupplyRoster.Duty.STOCK) == 0
                                && shareStarterTimber(agent, player)) return;
                        var kit = check ? SupplyWork.firstKit(player, tasks) : null;
                        // Wood for somebody's own tools is no shift of the crew's.
                        var other = kit != null ? kit
                                : check ? SupplyWork.alternative(agent, player, tasks, initiative, supplyRoster, needs) : null;
                        // Half a crew of twenty-five stood about here with nothing else to do.
                        var stock = other == null ? tasks.stockpile.next(player, tasks) : null;
                        if (other == null && stock == null) {
                            initiative.supplyGoal(agent, "Check settlement supplies", "Timber crew dispatched");
                            continue;
                        }
                        duty = other == null ? null : other.duty();
                        skill = other == null ? stock : other.work();
                        initiative.supplyGoal(agent, other == null ? Stockpile.goal().objective() : other.goal(), skill.detail());
                    }
                }
                String kind = skill.skillName();
                UUID id = UUID.randomUUID();
                if (skill instanceof Gather || skill instanceof Relocate || skill instanceof SurveyTrip || kind.equals("forage"))
                    independentForage.put(agent, id);
                autonomous.put(agent, id);
                tasks.start(agent, player, id, skill, result -> {
                    supplyRoster.finish(agent, id);
                    independentForage.remove(agent, id);
                    autonomous.remove(agent, id);
                    initiative.outcome(result, server.getTickCount());
                    peers.observed(kind, result);
                });
                if (duty != null) {
                    supplyRoster.start(agent, id, duty);
                    Olympus.LOG.info("event=supply_shift agent={} duty={} scouts={} support={} boards={} meals={} stone={}",
                            agent.alias(), duty, independentTimber(), supportWorkers(), needs.boards(), needs.meals(), needs.stone());
                }
            }
            turns.dispatched(agent);
            if (skill == null || --launches == 0) return;
        }
    }

    /** The ground around the asked place, for the survey. The house gets its plot when its size is known. */
    private void requestDrawing(List<Agent> crew, HousePlace place, boolean portal) {
        var near = place.stand().relative(place.facing(), 8);
        String trouble = place.here() ? trouble(place, 11, 11) : null;
        if (trouble != null) throw new IllegalStateException(HousePlace.refusal(trouble));
        requestDrawing(crew, near, false, true, portal);
        drawing.place = place;
    }

    private void requestDrawing(List<Agent> crew, BlockPos near, boolean expansion, boolean ordered, boolean portal) {
        if (stopped) throw new IllegalStateException("Olympus is stopped");
        // The crew draws its own next home again later. A player does not wait for that.
        if (drawing != null && (!ordered || drawing.ordered)) throw new IllegalStateException("Astra is already drawing a house");
        if (AstraHouse.waitingForGrant()) {
            nextDrawing = server.getTickCount() + 1200;
            throw new IllegalStateException("New house designs need a GPT-6.3 Astra grant");
        }
        nextDrawing = server.getTickCount() + 200;
        var stand = levelGround(near, 11, ordered ? 12 : 24, List.of(), null);
        if (stand == null) throw new IllegalStateException("Waiting for mapped, buildable ground for Astra");
        int homes = journal.settlement().completed().size();
        if (schematics != null) homes += schematics.homes();
        cancelDrawing();
        drawing = new AstraHouse(controller, crew, crew.stream().map(this::ready).toList(), live, stand.below(),
                homes, expansion, ordered, portal, drawingProblem);
        live.event(null, "GPT-6.3 Astra is drawing a house from the local survey", "started");
    }

    /** The saved design that is being read belongs to an order that was taken back. */
    private boolean siteWithdrawn;

    /**
     * Whoever cancels everything does not get a house a minute later. That goes for one that is still being drawn, whose late
     * answer finds nobody waiting, and for one whose file is still being read.
     */
    private void callOffHouse() {
        boolean promised = siteOrder != null && !siteWithdrawn || drawing != null && drawing.ordered;
        boolean begun = siteOrder != null && siteOrder.resume();
        if (siteOrder != null) siteWithdrawn = true;
        cancelDrawing();
        if (!promised) return;
        Olympus.LOG.info("event=house_called_off");
        tellOwner(begun ? "The crew does not go back to that house. What stands of it stays."
                : "The new house is called off. Nothing of it had been built yet.");
    }

    private void cancelDrawing() {
        if (drawing != null) drawing.finish("cancelled", "House request cancelled");
        drawing = null;
        if (drawn != null) drawn.close();
        drawn = null;
    }

    private void pollDrawing() {
        var request = drawing;
        try {
            if (drawn == null) {
                var reply = request.poll();
                if (reply == null) return;
                drawn = new BlueprintLibrary(blueprints());
                drawn.recipes(SchematicRecipes.capture(server));
                drawn.drawing(reply, request.survey);
                return;
            }
            if (drawn.loading() && drawn.poll() == null) return;
            var plan = drawn.schematic();
            if (plan == null) throw new IllegalStateException(drawn.status());
            if (!request.ordered && (building() || library.hasPlan() || siteOrder != null || library.loading())) {
                cancelDrawing();
                return;
            }
            // The ground was chosen for a small square, before anybody knew how large the house gets.
            if (request.place != null && request.site == null) {
                String trouble = trouble(request.place, plan.width(), plan.length());
                if (trouble != null) {
                    request.finish("failed", "No room at the asked place");
                    tellOwner(HousePlace.refusal(trouble));
                    cancelDrawing();
                    return;
                }
                if (request.search == null) request.search = search(request.place, plan);
                if (request.search != null && !request.search.within(SEARCH_NANOS)) return;
                request.site = site(request.place, plan.width(), plan.length(), request.center, request.search);
                if (request.site == null) {
                    request.finish("failed", "No ground for it near the asked place");
                    tellOwner(HousePlace.NOWHERE);
                    cancelDrawing();
                    return;
                }
            }
            var center = request.site == null ? request.center : request.site;
            var workers = request.crew.stream().filter(a -> active.containsKey(a) && !paused.contains(a)
                    && !projectMember(a) && !conversations.pending(a) && reflexes.state(a).isEmpty()
                    && online(a).isAlive() && online(a).level() == server.overworld()
                    && (request.ordered || initiative.mode(a).equals("civilization")
                    && (!tasks.busy(a) || tasks.current(a, autonomous.get(a)) || routine.onShift(a)))).toList();
            if (workers.size() < CrewOrder.MIN) {
                if (server.getTickCount() % 40 != 0) return;
                workers = recruit(center, 3, true);
                if (workers.size() < CrewOrder.MIN) return;
            }
            if (request.ordered) makeWay();
            launchSchematic(priorityCrew(workers, center), center, true, drawn);
            schematic.awaited = request.ordered;
            if (request.expansion) journal.settlement().assigned();
            if (request.ordered) {
                ownerHouse = true;
                schematicArchive().selectHouse(plan.fingerprint);
            }
            askPortal(request.survey.portal());
            request.finish("succeeded", "Validated and started exact survival drawing");
            Olympus.LOG.info("event=astra_house source=chatgpt file={} blocks={} materials={} homes={}",
                    plan.name, plan.targets.size(), plan.bill.keySet(), request.survey.homes());
            live.event(null, "Building the validated GPT-6.3 Astra drawing", "started");
            String where = request.place == null ? "" : request.place.told(center, plan.width(), plan.length()) + shutDoors(plan, center);
            if (!where.isEmpty()) tellOwner("The drawing is ready." + where);
            drawingFailures = 0;
            drawingProblem = null;
            nextDistrict = server.getTickCount() + 1400;
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            request.finish("failed", "House unavailable or rejected");
            nextDrawing = server.getTickCount() + request.pause(drawingFailures++);
            String why = unavailable.getMessage();
            // A drawing that arrived and was turned down here teaches the next request.
            if (drawn != null) drawingProblem = why != null && !why.isBlank() && why.length() <= 240 && Protocol.plain(why) ? why : null;
            live.event(null, unavailable.getMessage(), "deferred");
            Olympus.LOG.info("event=astra_house status=deferred reason={}", unavailable.getMessage());
        }
        cancelDrawing();
    }

    private BlueprintLibrary.Selection localHouse(List<Agent> crew, BlockPos site, BlueprintLibrary.Selection preference) {
        var players = crew.stream().map(this::online).toList();
        var materials = live.materials(site == null ? players.getFirst().blockPosition() : site, players);
        var home = materials.commission(preference, live.palette().choices().woods());
        Olympus.LOG.info("event=local_house observations={} design={}", materials, home == null ? "starter" : home.name());
        return home;
    }

    String profile(String name) {
        performance.configure(name);
        returnedCook.cadence(performance.active());
        live.event(null, "Performance profile " + name, "changed");
        return "Performance profile " + name;
    }

    String mode(Agent agent, String level) {
        initiative.mode(agent, level, server.getTickCount());
        planningEnabled = true;
        // Let a player-assigned crew finish its paid placements before starting independent work.
        boolean finishingOrder = level.equals("civilization") && projectMember(agent);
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
                || projectMember(agent))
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

    String equip(Agent agent) { return start(agent, Equipment.manual()); }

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
        if (bases != null && !bases.reports().isEmpty()) return String.join(" ", bases.reports());
        var sites = construction();
        if (!sites.isEmpty()) return sites.getLast().status();
        if (latestCommission != null) return latestCommission.status();
        if (project != null) return project.status();
        var prior = journal.restored();
        return prior == null ? "No project" : prior.name() + " " + prior.status() + " | " + prior.completed()
                + "/" + prior.total() + " placements at " + prior.x() + ", " + prior.y() + ", " + prior.z();
    }

    String design(int width, int depth, String wood, int turns) {
        requireLegacyPreview();
        return library.design(width, depth, wood, turns);
    }

    private static void requireLegacyPreview() {
        if (AstraHouse.ENABLED)
            throw new IllegalStateException("Use Generate house in Design studio for a new Astra drawing, or import a saved blueprint");
    }

    String house(String style, int width, int depth, String wood, int turns) {
        requireLegacyPreview();
        return library.house(style, width, depth, wood, turns);
    }

    String house(String style, int width, int depth, String wood, int turns, int panel, int tile) {
        return house(style, width, depth, wood, turns, panel, tile, null);
    }
    String house(String style, int width, int depth, String wood, int turns, int panel, int tile, Protocol.StudioDecor decor) {
        requireLegacyPreview();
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
        library.recipes(SchematicRecipes.capture(server));
        return library.preview(file);
    }

    String build(Agent leader, Agent left, Agent right, ServerPlayer sender) {
        if (library.custom() != null) return customBuild(java.util.List.of(leader,left,right),ready(leader).blockPosition());
        if (library.schematic() != null) return schematicBuild(java.util.List.of(leader,left,right),ready(leader).blockPosition());
        if (library.selection() == null) throw new IllegalStateException("Preview a valid blueprint first");
        return startProject(leader, left, right, sender, library.selection());
    }

    String buildNear(Agent leader, Agent left, Agent right, ServerPlayer sender, BlockPos point) {
        if (library.custom() != null) return customBuild(java.util.List.of(leader,left,right),point);
        if (library.schematic() != null) return schematicBuild(java.util.List.of(leader,left,right),point,true);
        var selected = library.selection();
        if (selected == null || !selected.plan().house() || selected.plan().imported()
                || !StudioHouses.STYLES.contains(selected.name().split(" ")[0].toLowerCase(Locale.ROOT)))
            throw new IllegalStateException("Select a Studio house preview first");
        if (Math.abs((long)point.getX()) > 29_999_900 || Math.abs((long)point.getZ()) > 29_999_900
                || point.getY() < -63 || point.getY() > 319) throw new IllegalArgumentException("Invalid meeting point");
        return startProject(leader, left, right, sender, selected, new FoundingSite(point.getX(), point.getY(), point.getZ()));
    }

    String base(Agent leader, Agent left, Agent right, ServerPlayer sender) {
        if (AstraHouse.ENABLED) {
            var p = ready(leader);
            requestDrawing(List.of(leader, left, right), new HousePlace(p.blockPosition(), p.getDirection(), false), false);
            return "Astra is drawing the crew's shelter";
        }
        return startProject(leader, left, right, sender, null);
    }

    String hallCrew(String names, BlockPos center) {
        if (names.length()>14*Roster.SLOTS.size()) throw new IllegalArgumentException("Crew list too long");
        var workers=java.util.Arrays.stream(names.split("[+]",-1)).map(name -> roster.find(name)
                .orElseThrow(() -> new IllegalArgumentException("Choose an existing worker"))).toList();
        if (workers.stream().allMatch(paused::contains)) throw new IllegalStateException("Resume the selected builders first");
        // An explicit stop wins if someone was paused while the dialog was open.
        workers = workers.stream().filter(worker -> !paused.contains(worker)).toList();
        if (center == null && ready(workers.getFirst()).level() != server.overworld())
            throw new IllegalStateException("Choose an Overworld site or an Overworld leader");
        var site = center == null ? ready(workers.getFirst()).blockPosition() : center;
        if (library.schematic() != null && library.schematic().master != null) {
            if (stopped) throw new IllegalStateException("Olympus is stopped. Resume it first.");
            String started = bases().approve(library.schematic(), library.swaps(), site);
            library.clear();
            return started;
        }
        return library.schematic() != null ? schematicBuild(workers, site, center != null) : customBuild(workers, site);
    }

    /** Owner-approved replacement for a block the crew cannot place. Never applied automatically. */
    String substitute(String from, String to) {
        library.recipes(SchematicRecipes.capture(server));
        return library.substitute(from, to);
    }

    SchematicBuild schematicBuild() { return schematic; }

    private CrewOrder<Agent> priorityCrew(List<Agent> selected, BlockPos center) { return crewOrder(selected, rankedBuilders(center)); }

    private CrewOrder<Agent> crewOrder(List<Agent> selected, List<Agent> ranked) {
        if (stopped) throw new IllegalStateException("Olympus is stopped. Resume it first.");
        return CrewOrder.plan(selected, ranked, construction().stream().map(this::core).toList());
    }

    private List<Agent> rankedBuilders(BlockPos center) {
        return active.keySet().stream().filter(a -> {
            var p = onlineOrNull(a);
            return !paused.contains(a) && p != null && p.isAlive() && Survival.allowed(a, p);
        }).sorted(java.util.Comparator.comparingInt((Agent a) -> online(a).level() == server.overworld() ? 0 : 1)
                .thenComparingInt(a -> tasks.busy(a) ? 1 : 0)
                .thenComparingDouble(a -> online(a).blockPosition().distSqr(center))).toList();
    }

    /** Owner orders preempt work, never emergency reflexes. All validation precedes the first cancellation. */
    private void freeBuilder(Agent worker) {
        var p = online(worker);
        peers.forget(worker);
        conversations.cancel(worker);
        routine.forget(worker);
        tasks.cancel(worker, p);
        paused.remove(worker);
    }

    /** Residents for a damaged building: anybody near who is not on an order, in danger or down a mine. */
    private SiteRepairs.Crew repairCrew() {
        return new SiteRepairs.Crew() {
            @Override public List<Agent> hands(BlockPos center) {
                return rankedBuilders(center).stream().filter(a -> canPatch(a) && !projectMember(a) && !tasks.felling(a)
                        && !initiative.onExpedition(a) && (free(a) || construction().stream().anyMatch(site ->
                                site instanceof SchematicBuild build && build.volunteers(a)))).filter(a -> {
                    var p = online(a);
                    double away = p.blockPosition().distSqr(center);
                    return p.level() == server.overworld() && !p.isSleeping() && p.getHealth() >= 10 && p.getFoodData().getFoodLevel() >= 6
                            && away <= 128 * 128 && (away <= 32 * 32 || !CaveAscent.underBank(p) && Math.abs(p.getBlockY() - center.getY()) <= 24);
                }).sorted(java.util.Comparator.comparingDouble(a -> Math.sqrt(online(a).blockPosition().distSqr(center)) + (tasks.busy(a) ? 24 : 0))).toList();
            }
            @Override public List<Agent> everybody() { return List.copyOf(active.keySet()); }
            @Override public EntityPlayerMPFake body(Agent agent) { return onlineOrNull(agent); }
            @Override public void send(Agent agent, SchematicBuild job, java.util.function.Consumer<Tasks.Completion> done) {
                freeBuilder(agent);
                dispatch(job, agent, done);
            }
            @Override public void send(Agent agent, Skill errand, java.util.function.Consumer<Tasks.Completion> done) {
                freeBuilder(agent);
                tasks.start(agent, online(agent), UUID.randomUUID(), errand, done);
            }
            @Override public void recall(Agent agent) {
                var p = onlineOrNull(agent);
                if (p != null) tasks.cancel(agent, p);
            }
            @Override public void lost(BlockPos corner, java.util.Set<BlockPos> cells) {
                for (var job : construction()) if (job instanceof SchematicBuild build && build.origin.equals(corner)) build.lost(cells);
            }
            @Override public void tell(String text, String kind) { live.event(null, text, kind); }
        };
    }

    private void reassign(CrewOrder<Agent> order) {
        for (var job : construction()) {
            for (var worker : order.release()) if (job.working(worker)) {
                job.releaseExtra(worker);
                freeBuilder(worker);
            }
        }
        for (var job : construction()) {
            for (var entry : order.replacements().entrySet()) {
                var prior = entry.getKey();
                if (!job.working(prior)) continue;
                var next = entry.getValue();
                freeBuilder(next);
                job.transfer(prior, next);
                freeBuilder(prior);
                if (job == project) assignBuilder(project, next);
                else dispatch(job, next, result -> siteFinished(job, result));
            }
        }
        for (var worker : order.crew()) freeBuilder(worker);
    }

    private void dispatch(ConstructionJob site, Agent agent, java.util.function.Consumer<Tasks.Completion> done) {
        // Native crews consult each other's worker slots while assembling, even
        // when one member still has to leave another dimension or walk to the site.
        dispatch(site, agent, site.member(agent), done);
    }

    private void dispatch(ConstructionJob site, Agent agent, Skill work,
                          java.util.function.Consumer<Tasks.Completion> done) {
        var p = online(agent);
        var goal = site.rally();
        Skill travel = null;
        if (p.level().dimension() == net.minecraft.world.level.Level.NETHER) travel = new NetherReturn(tasks).escape();
        else if (p.level().dimension() == net.minecraft.world.level.Level.END) travel = new EndExit();
        else if (goal != null && p.blockPosition().distSqr(goal) > 32 * 32 && !(site instanceof SchematicBuild build && build.startsAtHome(p))) {
            if (site instanceof SchematicBuild) travel = LoadedReturn.forSite(tasks, p, goal, 8);
            if (travel == null) travel = new Walk(goal, 8).timberReturn(p.blockPosition(), tasks.claims());
        }
        if (travel == null) {
            tasks.start(agent, p, UUID.randomUUID(), work, result -> {
                if (site.working(agent) && result.status().equals("cancelled")
                        && result.detail().startsWith("safety interruption during ") && !(site instanceof BaseProject)) {
                    // Never replay a menu or a block click. Start with the paid cells and re-read inventory.
                    site.transfer(agent, agent);
                    dispatch(site, agent, done);
                } else done.accept(result);
            });
        } else {
            tasks.start(agent, p, UUID.randomUUID(), travel, result -> {
                if (site.working(agent) && (result.status().equals("succeeded")
                        || result.status().equals("cancelled") && result.detail().startsWith("safety interruption during ")))
                    dispatch(site, agent, work, done);
                else {
                    if (result.status().equals("failed")) site.approaches.failed(agent, server.getTickCount());
                    done.accept(result);
                }
            });
        }
    }

    private String startCommission(ConstructionJob job, CrewOrder<Agent> order) {
        return startCommission(job, order, library);
    }

    private String startCommission(ConstructionJob job, CrewOrder<Agent> order, BlueprintLibrary source) {
        reassign(order);
        job.commissioned = true;
        commissions.add(job);
        latestCommission = job;
        source.clear();
        plainUnlessAsked();
        for (var worker : order.crew()) dispatch(job, worker, result -> siteFinished(job, result));
        return job.status();
    }

    private String schematicBuild(List<Agent> crew, BlockPos center) {
        return schematicBuild(crew, center, false);
    }

    private String schematicBuild(List<Agent> crew, BlockPos center, boolean exact) {
        String status = launchSchematic(priorityCrew(crew, center), center, exact);
        schematic.awaited = true;
        return status;
    }

    String launchSchematic(CrewOrder<Agent> order, BlockPos center, boolean exact) {
        return launchSchematic(order, center, exact, library);
    }

    private String launchSchematic(CrewOrder<Agent> order, BlockPos center, boolean exact, BlueprintLibrary source) {
        var crew = order.crew();
        var plan = source.schematic();
        if (plan == null) throw new IllegalStateException("Preview a schematic first");
        if (crew.isEmpty() || crew.size() > SchematicBuild.MAX_WORKERS || new HashSet<>(crew).size() != crew.size())
            throw new IllegalArgumentException("Choose one to twenty-five distinct workers");
        schematicArchive();
        // An approved spawner farm only works around the spawner it was designed for, whatever site was chosen.
        var anchor = technical.anchor(plan.name, plan.width(), plan.height(), plan.length());
        if (anchor != null) {
            if (!anchor.equals(center)) Olympus.LOG.info("event=technical_anchor file={} site={}", plan.name, anchor.toShortString());
            center = anchor;
        }
        var requestedOrigin = HousePlace.corner(center, plan.width(), plan.length());
        var resume = exact ? schematics.resume(plan.fingerprint, requestedOrigin.getX(), requestedOrigin.getY(), requestedOrigin.getZ())
                : schematics.resume(plan.fingerprint);
        var origin = resume != null ? new BlockPos(resume.x(), resume.y(), resume.z()) : requestedOrigin;
        if (Math.abs((long) origin.getX()) > 29_999_000 || Math.abs((long) origin.getZ()) > 29_999_000
                || origin.getY() < -63 || origin.getY() + plan.height() > 319) throw new IllegalArgumentException("Invalid schematic site");
        if (schematics.occupied(plan.fingerprint, origin.getX(), origin.getY(), origin.getZ(), plan.width(), plan.height(), plan.length()))
            throw new IllegalStateException("Another schematic build occupies this site");
        if (bases != null && bases.occupied(origin, plan.width(), plan.height(), plan.length()))
            throw new IllegalStateException("This ground belongs to the large base");
        if (stopped) throw new IllegalStateException("Olympus is stopped. Resume it first.");
        var far = origin.offset(plan.width() - 1, plan.height() - 1, plan.length() - 1);
        // Existing orders may gain a restriction after approval. Let them resume
        // their permitted work and recheck each remaining job as permissions change.
        if (resume == null) Protection.requireSite(server.overworld(), online(crew.getFirst()), origin, far);
        var assignment = new SchematicBuild(plan, origin, order.crew(), tasks, schematics, source.recipesBook(), resume);
        assignment.portal = resume != null && tasks.portals.wished();
        tasks.claims().reserveYard(assignment, assignment.area());
        assignment.checkpoint();
        String status = startCommission(assignment, order, source);
        schematic = assignment;
        Olympus.LOG.info("event=schematic_start name={} origin={} workers={} targets={} resume={} rally={}", plan.name,
                origin.toShortString(), order.crew().size(), plan.targets.size(), resume != null, assignment.rally().toShortString());
        return status;
    }

    private String customBuild(List<Agent> crew, BlockPos center) {
        return launchCustom(priorityCrew(crew,center), center);
    }

    String launchCustom(CrewOrder<Agent> order, BlockPos center) {
        var crew = order.crew();
        var plan=library.custom();
        if (plan==null) throw new IllegalStateException("Review a custom Studio plan first");
        if (crew.isEmpty() || crew.size()>roster.members().size() || new HashSet<>(crew).size()!=crew.size())
            throw new IllegalArgumentException("Choose distinct workers");
        if (Math.abs((long)center.getX())>29_999_900 || Math.abs((long)center.getZ())>29_999_900
                || center.getY() < -63 || center.getY()>308) throw new IllegalArgumentException("Invalid custom site");
        var origin = plan.origin(center);
        int top = plan.cells().stream().mapToInt(LiveSnapshot.Block::y).max().orElse(0);
        Protection.requireSite(server.overworld(), online(crew.getFirst()), origin,
                origin.offset(plan.width() - 1, top, plan.depth() - 1));
        var assignment = new CustomBuild(plan,center,order.crew(),tasks);
        tasks.claims().reserveYard(assignment,plan.origin(center),plan);
        return startCommission(assignment, order);
    }

    private String startProject(Agent leader, Agent left, Agent right, ServerPlayer sender,
                                BlueprintLibrary.Selection selection) {
        return startProject(leader, left, right, sender, selection, null);
    }

    private String startProject(Agent leader, Agent left, Agent right, ServerPlayer sender,
                                BlueprintLibrary.Selection selection, FoundingSite site) {
        if (library.loading()) throw new IllegalStateException("Wait for the preview to finish");
        var crew = List.of(leader, left, right);
        var foreman = ready(leader);
        if (site == null && foreman.level() != server.overworld())
            throw new IllegalStateException("Choose an Overworld site or an Overworld leader");
        var center = site == null ? foreman.blockPosition() : site.point();
        var order = priorityCrew(crew, center);
        var assignment = new BaseProject(server, tasks, crew, sender, controller, selection, journal, live);
        assignment.commissioned = true;
        if (site != null) assignment.foundNear(site);
        else if (crew.stream().anyMatch(a -> online(a).level() != server.overworld()
                || online(a).blockPosition().distSqr(center) > 24 * 24)) assignment.meetAt(center);
        if (project != null && project.active() || roofing) {
            assignment.parallel();
            return startCommission(assignment, order);
        }
        reassign(order);
        clearMeeting();
        autoProject = houseSurvey = false;
        project = assignment;
        latestCommission = null;
        plainUnlessAsked();
        library.clear();
        return assignProject();
    }

    // ---- Owner house orders (house fix, 2026-12-19) ----------------------------------------
    // "build a house near me", "finish the house" and the desktop Replace button end here.
    // Server thread only. Reading a design file stays on the library's worker thread.
    static final int SITE_CREW = 5;
    private static final java.util.List<String> NEAR_HOMES =
            java.util.List.of("tide", "briar", "hearth", "tidewest", "briarwest", "hearthwest");
    /** A house to begin at a place, or the receipt of one to go on with. */
    private record SiteOrder(UUID owner, String file, HousePlace place, SchematicArchive.Site receipt, boolean portal) {
        boolean resume() { return receipt != null; }
    }
    private SiteOrder siteOrder;
    private static final String PORTAL_AFTER = " The Nether portal goes up beside it once the house is finished.";

    /** The site last started, whether it is the settlement's own or runs beside it. */
    private ConstructionJob newestSite() { return latestCommission != null ? latestCommission : project; }

    private void askPortal(boolean portal) {
        if (!portal) return;
        newestSite().portal = true;
        tasks.portals.wish(true);
    }

    /** A new house starts plain. A portal already asked for with another house that is still going up stays wanted. */
    private void plainUnlessAsked() {
        if (construction().stream().noneMatch(site -> site.portal)) tasks.portals.wish(false);
    }

    private void siteFinished(ConstructionJob site, Tasks.Completion result) {
        site.finished(result);
        if (site.built()) portalNext(site);
    }

    /** The house is finished. If it was ordered or voted for with a portal, that is the crew's next job here. */
    private void portalNext(ConstructionJob site) {
        if (!site.portal) return;
        site.portal = false;
        if (construction().stream().noneMatch(other -> other.portal)) tasks.portals.wish(false);
        var court = site.court();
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
        if (project != null && project.working(agent) || repairs.working(agent)) return true;
        for (var job : commissions) if (job.working(agent)) return true;
        return false;
    }

    private String activeProjectName() { return construction().getLast().snapshot().name(); }

    /** Stop the active project for the owner's own build. Placed blocks and receipts stay for "finish the house". */
    String replaceProject() {
        if (!building()) throw new IllegalStateException("No active project");
        if (construction().size() != 1)
            throw new IllegalStateException("Multiple projects are active. Stop the intended crew individually.");
        String name = activeProjectName();
        autoProject = houseSurvey = false;
        ownerHouse = true;
        var crew = active.keySet().stream().filter(this::projectMember).toList();
        if (construction().getFirst() instanceof SchematicBuild b) {
            pauseSite(b);
            return "Stopped " + name + ". Placed blocks stay and construction can resume.";
        }
        // Cancelling one builder ends a house and frees the rest, so count the crew first.
        int stopped = crew.size();
        standDown(construction().getFirst());
        Olympus.LOG.info("event=project_replaced name={} stopped={} active={}", name, stopped, building());
        return "Stopped " + name + " and freed " + (stopped == 1 ? "its builder" : "its " + stopped + " builders") + ". Its placed blocks stay. Say \"finish the house\" to return to it later.";
    }

    /** The crew's own home, while it has no block yet, makes way for an order. Two crews would only compete for the same timber. */
    private void makeWay() {
        if (autoProject && project != null && project.active() && project.placed() == 0) standDown(project);
    }

    /** End a site and free its crew. Nobody is called to take their places. */
    private void standDown(ConstructionJob job) {
        var crew = core(job);
        job.commissioned = false;
        // A crew waiting for replacement may have no remaining task to cancel.
        for (var worker : List.copyOf(job.vacancies.keySet())) {
            job.transfer(worker, worker);
            job.finished(new Tasks.Completion(UUID.randomUUID(), worker, "cancelled", "owner stopped construction"));
        }
        for (var agent : crew) if (tasks.busy(agent)) tasks.cancel(agent, online(agent));
        if (job == project) autoProject = houseSurvey = false;
    }

    /** An owner can start a build even if the nearest residents are occupied. */
    private List<Agent> orderCrew(BlockPos center, int max) {
        var nearby = recruit(center, max);
        if (nearby.size() >= CrewOrder.MIN) return nearby;
        var available = rankedBuilders(center);
        if (available.isEmpty()) throw new IllegalStateException("Bring three builders online first");
        return priorityCrew(nearby.isEmpty() ? List.of(available.getFirst()) : nearby, center).crew();
    }

    /** Free residents near a site, idle ones first. Autonomous work is taken only at a safe checkpoint. */
    private java.util.List<Agent> recruit(BlockPos center, int max) {
        return recruit(center, max, false);
    }

    private java.util.List<Agent> recruit(BlockPos center, int max, boolean supplyShift) {
        var ranked = new java.util.ArrayList<Agent>();
        for (var agent : active.keySet()) {
            if (paused.contains(agent) || conversations.pending(agent) || !reflexes.state(agent).isEmpty()
                    || initiative.onExpedition(agent) || projectMember(agent)) continue;
            var p = online(agent);
            if (p.level() != server.overworld() || !p.onGround() || p.isInLiquid() || p.getHealth() <= 6
                    || p.blockPosition().distSqr(center) > 90 * 90 || Protection.blocked(p.level(), p.blockPosition())) continue;
            if (supplyShift && (!initiative.mode(agent).equals("civilization") || !p.isAlive() || p.isOnFire()
                    || p.getFoodData().getFoodLevel() < 7 || Math.abs(p.getBlockY() - center.getY()) > 16
                    || p.containerMenu != p.inventoryMenu || !MenuActions.canUseMenu(p) || CaveAscent.underBank(p))) continue;
            if (tasks.busy(agent) && !tasks.surveyingTimber(agent, independentForage.get(agent))) {
                if (supplyShift && !tasks.current(agent, autonomous.get(agent))) continue;
                var job = tasks.job(agent);
                if (job == null || !job.yieldForRetreat(p)) continue;
            }
            ranked.add(agent);
        }
        ranked.sort(java.util.Comparator.comparingInt((Agent a) -> tasks.busy(a) ? 1 : 0)
                .thenComparingDouble(a -> online(a).blockPosition().distSqr(center)));
        var crew = java.util.List.copyOf(ranked.subList(0, Math.min(max, ranked.size())));
        if (supplyShift && crew.size() < max) return java.util.List.of();
        if (supplyShift) for (var agent : crew) if (tasks.busy(agent)) tasks.cancel(agent, online(agent));
        return crew;
    }

    private static java.nio.file.Path blueprints() { return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir(); }

    /**
     * "build a house near me". The owner's newest Studio export is built in front of them by up to
     * five free residents. Without one, three residents build a generated Studio cottage nearby,
     * rotating Tide, Briar, Hearth and their west-door variants. Other active sites keep their own crews.
     */
    String houseNear(ServerPlayer owner, boolean simple, boolean portal, boolean here) {
        if (!Olympus.canRequest(owner) || owner.isSpectator() || !owner.isAlive() || owner.level() != server.overworld())
            throw new IllegalStateException("A living Overworld player with a work permit can order a house.");
        if (stopped) throw new IllegalStateException("Agents are stopped. Resume them first.");
        checkChatRate(owner, false);
        // A flying owner means the ground under them.
        var stand = owner.onGround() ? owner.blockPosition() : ground(owner.blockPosition(), 0, 64);
        if (stand == null) throw new IllegalStateException("Stand or fly over the dry ground where the house should go.");
        return orderHouse(owner.getUUID(), new HousePlace(stand, owner.getDirection(), here), simple, portal);
    }

    /** The order itself, after the owner's permission checks. The smoke suite starts here. */
    private String orderHouse(UUID requester, BlockPos stand, net.minecraft.core.Direction facing) {
        return orderHouse(requester, new HousePlace(stand, facing, false), false, false);
    }

    /** The scenes call this one directly, so that a change of it does not go unnoticed there. */
    String orderHouse(UUID requester, HousePlace place, boolean simple, boolean portal) {
        var stand = place.stand();
        var facing = place.facing();
        if (library.hasPlan()) throw new IllegalStateException("Review the selected blueprint first");
        if (library.loading() || siteOrder != null) throw new IllegalStateException("Wait for the current plan to finish loading");
        admitRequest(requester);
        var owner = server.getPlayerList().getPlayer(requester);
        if (AstraHouse.ENABLED) {
            var near = stand.relative(facing, 8);
            requestDrawing(orderCrew(near, 3), place, portal);
            return "Astra is drawing a new survival house for the ground " + (place.here() ? "in front of you." : "near you.")
                    + (portal ? PORTAL_AFTER : "");
        }
        ownerHouse = true;
        var design = simple ? null : StudioDesigns.newest(blueprints());
        if (design != null) {
            library.recipes(SchematicRecipes.capture(server));
            library.preview(design);
            siteOrder = new SiteOrder(requester, design, place, null, portal);
            Olympus.LOG.info("event=house_near design={} at={} facing={}", design, stand.toShortString(), facing.getName());
            return "Checking your Studio design " + StudioDesigns.title(design)
                    + ". The crew builds it in front of you as soon as the plan is ready." + (portal ? PORTAL_AFTER : "");
        }
        String trouble = trouble(place, 7, 7);
        if (trouble != null) throw new IllegalStateException(HousePlace.refusal(trouble));
        String style = NEAR_HOMES.get(Math.floorMod(journal.settlement().completed().size() + nearHomes++, NEAR_HOMES.size()));
        String title = Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
        var preferred = new BlueprintLibrary.Selection(title, Blueprint.cottage(style, 7, 7, "oak", -1));
        // The crew meets on the ground there, not at the owner's height above or inside a slope.
        var ahead = ground(stand.relative(facing, 8), 8, 8);
        var at = ahead == null ? stand : ahead;
        // On a slope or beside the protected spawn, the levelest ground mapped nearby saves the crew a wasted search.
        var flat = place.here() ? null : levelGround(at, 13, 24, List.of(), null);
        if (flat != null) at = flat;
        makeWay();
        var crew = orderCrew(at, 3);
        var choice = localHouse(crew, at, preferred);
        title = choice.name();
        if (library.hasPlan()) library.clear();
        Olympus.LOG.info("event=house_near design={} at={}", title, at.toShortString());
        String status = startProject(crew.get(0), crew.get(1), crew.get(2), owner, choice, new FoundingSite(at.getX(), at.getY(), at.getZ()));
        askPortal(portal);
        return (simple ? "" : "No Studio design is saved, so ") + String.join(", ", crew.stream().map(Agent::alias).toList())
                + " will build a " + title + " near you. " + (place.here() ? HousePlace.OWN_PLOT : "") + status + (portal ? PORTAL_AFTER : "");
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

    /** Columns where the crew may build: outside protected areas and the protected spawn. */
    private StudioSite.Allowed allowed(int y) {
        var level = server.overworld();
        var someone = active.keySet().stream().map(this::online).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        return (x, z) -> {
            var pos = new BlockPos(x, y, z);
            return !Protection.blocked(level, pos) && (someone == null || !server.isUnderSpawnProtection(level, pos, someone));
        };
    }

    /**
     * A house without a block whose place does not work goes somewhere the crew does get to. Without this, every
     * replacement builder sets out on the walk that just failed. The survey of a further house turns down every plot
     * away from the town, so the crew stays within reach of a home.
     */
    private void relocate(BaseProject house) {
        var asked = house.sought() != null ? house.sought() : online(house.builders().getFirst()).blockPosition();
        int size = Math.max(house.width(), house.depth()) + 6, tries = house.given.size() + 1;
        boolean cutOff = house.cutOff();
        var town = house.town();
        var at = cutOff ? null : levelGround(asked, size, 24 + 8 * Math.min(5, tries), house.given, town);
        if (at == null) at = nearBuilders(asked, size, house.given, town);
        var side = at == null ? town.beside(tries) : null;
        if (side != null) at = charted(new BlockPos(side.x(), asked.getY(), side.z()));
        if (at == null) return;
        house.moveTo(at);
        for (var worker : core(house)) {
            var p = onlineOrNull(worker);
            if (p != null && tasks.busy(worker) && !house.onSite(worker, tasks.job(worker))) tasks.cancel(worker, p);
        }
        int away = (int) Math.sqrt(at.distSqr(asked));
        Olympus.LOG.info("event=house_moved house=\"{}\" cause={} tries={} at={} away={}", house.title(), cutOff ? "no_way" : "no_room",
                tries, at.toShortString(), away);
        tellOwner((cutOff ? "Nobody found a way to where the " : "There was no room where the ") + house.title() + " was to stand. "
                + "The crew will try at " + at.toShortString() + " instead, " + away + " blocks from there.");
    }

    /** Tell the owner in chat and everybody in the live feed. */
    private void tellOwner(String text) {
        live.event(null, text.length() <= 200 ? text : text.substring(0, 197) + "...", "deferred");
        for (var player : server.getPlayerList().getPlayers())
            if (Olympus.authorized(player)) player.sendSystemMessage(Component.literal(text));
    }

    /** Level ground near where three builders are close together, or a builder's own place. Null when all are away. */
    private BlockPos nearBuilders(BlockPos asked, int size, List<StudioSite.Origin> given, Townscape town) {
        var builders = active.keySet().stream().filter(a -> !paused.contains(a) && initiative.mode(a).equals("civilization"))
                .map(this::onlineOrNull).filter(p -> p != null && p.isAlive() && p.onGround() && p.level() == server.overworld()
                        && !TreeDescent.stranded(p) && !Protection.blocked(p.level(), p.blockPosition())
                        // A miner's height says nothing about the ground above.
                        && !CaveAscent.minePassage(p) && Math.abs(charted(p.blockPosition()).getY() - p.getBlockY()) <= 3)
                .map(ServerPlayer::blockPosition).toList();
        builders = StudioSite.company(builders, asked, (a, b) -> Math.sqrt(a.distSqr(b)));
        for (var builder : builders.subList(0, Math.min(4, builders.size()))) {
            var at = levelGround(builder, size, 48, given, town);
            if (at != null) return at;
        }
        // Nothing level is mapped yet. The survey looks round a different builder each time.
        builders = builders.stream().filter(b -> town.reaches(b.getX(), b.getZ(), 0)).toList();
        return builders.isEmpty() ? null : builders.get(given.size() % builders.size());
    }

    /** The recorded surface height of this column, or the given height where the crew has not looked yet. */
    private BlockPos charted(BlockPos at) {
        int feet = live.districtChart().feet(at.getX(), at.getZ());
        return feet == DistrictLayout.UNKNOWN || feet == DistrictLayout.WATER || feet == DistrictLayout.HAZARD ? at : at.atY(feet);
    }

    /** The levelest ground for a house nearby, from the shared map of what the crew has seen. Null when none is mapped. */
    private BlockPos levelGround(BlockPos near, int size, int reach, List<StudioSite.Origin> given, Townscape town) {
        var free = allowed(near.getY());
        var spot = StudioSite.level(live.districtChart(), near.getX(), near.getY(), near.getZ(), size, reach, given,
                builtUp(), (x, z) -> (town == null || town.reaches(x, z, size)) && free.at(x, z));
        return spot == null ? null : new BlockPos(spot.x(), spot.y(), spot.z());
    }

    /** Footprints that are taken: finished houses and every site under construction. */
    private List<StudioSite.Area> builtUp() {
        var areas = new ArrayList<StudioSite.Area>();
        for (var b : journal.settlement().buildings()) areas.add(new StudioSite.Area(b.x(), b.z(), b.width(), b.depth()));
        if (schematics != null) for (var b : schematics.sites())
            areas.add(new StudioSite.Area(b.x(), b.z(), b.width(), b.length()));
        if (bases != null) areas.addAll(bases.areas());
        for (var site : construction()) {
            var view = site.snapshot();
            if (view.x() != null && view.z() != null) areas.add(new StudioSite.Area(view.x(), view.z(), site.width(), site.depth()));
        }
        return areas;
    }

    private void startSiteOrder() {
        var order = siteOrder;
        siteOrder = null;
        var search = siteSearch;
        siteSearch = null;
        if (siteWithdrawn) {
            siteWithdrawn = false;
            library.clear();
            return;
        }
        var owner = server.getPlayerList().getPlayer(order.owner());
        String title = StudioDesigns.title(order.file());
        String reply;
        try {
            var plan = library.schematic();
            if (plan == null) throw new IllegalStateException(String.valueOf(library.status()));
            // The order comes back only while the search goes on. Whatever goes wrong in it is told to the owner below.
            if (!order.resume()) {
                if (search == null) search = search(order.place(), plan);
                if (search != null && !search.within(SEARCH_NANOS)) {
                    siteOrder = order;
                    siteSearch = search;
                    return;
                }
            }
            if (order.resume() && (!order.receipt().fingerprint().equals(plan.fingerprint)
                    || !order.receipt().equals(schematicArchive().resume(plan.fingerprint,
                            order.receipt().x(), order.receipt().y(), order.receipt().z()))))
                throw new IllegalStateException("The saved site or design changed. Restore the original schematic to continue.");
            // In front of the owner where the crew has least to dig, to fill and to fell, the bottom layer replacing
            // the surface. With too little of the ground mapped, flush with the owner's ground. A house that is begun stays.
            var center = order.resume() ? middle(order.receipt()) : site(order.place(), plan.width(), plan.length(), null, search);
            if (center == null) throw new IllegalStateException(HousePlace.NOWHERE);
            makeWay();
            var crew = orderCrew(center, SITE_CREW);
            String status = schematicBuild(crew, center, true);
            askPortal(order.portal());
            if (!order.resume()) schematicArchive().selectHouse(plan.fingerprint);
            reply = (order.resume() ? "Back to " : "Building ") + title + " with "
                    + String.join(", ", schematic.snapshot().workers()) + ". " + status
                    + (order.resume() ? "" : order.place().told(center, plan.width(), plan.length()) + shutDoors(plan, center));
        } catch (IllegalArgumentException | IllegalStateException blocked) {
            // The preview stays in Projects, where the owner can choose a crew by hand.
            reply = "I couldn't start " + title + ". " + blocked.getMessage();
        }
        Olympus.LOG.info("event=site_order file={} resume={} result=\"{}\"", order.file(), order.resume(), reply);
        live.event(null, reply, building() ? "started" : "deferred");
        if (owner != null) owner.sendSystemMessage(Component.literal(reply));
    }

    /**
     * The middle of the best mapped plot for a house of this size, or of the very spot that was asked for.
     *
     * @param mapped level ground nearby in case too little of the surroundings is mapped, or null
     * @param search has looked at every plot, or null for the very spot
     * @return null when nothing can stand in front of the owner, as the map shows it, and there is no better ground
     */
    private BlockPos site(HousePlace place, int w, int l, BlockPos mapped, StudioSite.Look search) {
        var stand = place.stand();
        var ahead = place.ahead(w, l);
        StudioSite.Origin origin;
        String ground = "here";
        if (place.here()) {
            var spot = spot(place, w, l);
            if (spot.trouble() != null) throw new IllegalStateException(HousePlace.refusal(spot.trouble()));
            origin = spot.origin();
        } else {
            var best = search.place();
            origin = best == null ? null : best.origin();
            ground = best == null ? null : (search.wide() ? "wide" : "near") + (search.wooded() ? " wooded" : "") + " dig=" + best.dig() + " fill=" + best.fill() + " rock=" + best.rock() + " crowns=" + best.crowns()
                    + " ticks=" + best.ticks();
        }
        Olympus.LOG.info("event=studio_site stand={} size={}x{} origin={} ground={} {}", stand.toShortString(), w, l, origin,
                origin == null ? "unmapped" : ground, search == null ? "" : search.cost());
        if (origin != null) return HousePlace.middle(origin, w, l);
        if (place.here()) return ahead.below();
        return mapped != null ? mapped : spot(place, w, l).trouble() == null ? ahead.below() : null;
    }

    /** The plot search for the site order that waits, and what it may take of one tick. */
    private StudioSite.Look siteSearch;
    private static final long SEARCH_NANOS = 2_000_000;

    /**
     * Looks for the best plot for this house, or null when the owner has named the very spot. The map shows a wood from above, so before the crew
     * says that it knows no ground, it looks once more with what somebody has seen under the crowns.
     */
    private StudioSite.Look search(HousePlace place, SchematicPlan plan) {
        if (place.here()) return null;
        int w = plan.width(), l = plan.length();
        var stand = place.stand();
        var ahead = place.ahead(w, l);
        java.util.function.Function<DistrictLayout.Chart, StudioSite.Search> look = chart -> new StudioSite.Search(chart, stand.getX(), stand.getY(), stand.getZ(),
                ahead.getX(), ahead.getZ(), w, l, StudioSite.stones(plan.bill, SITE_CREW), builtUp(), allowed(stand.getY()));
        return new StudioSite.Look(look.apply(live.districtChart()), () -> look.apply(live.districtChart(tasks.claims().vision.land::under)));
    }

    /** Doorways that will lie behind a bank nobody digs through, as the map shows it, or an empty text. */
    private String shutDoors(SchematicPlan plan, BlockPos center) {
        if (!plan.grounded) return "";
        var corner = HousePlace.corner(center, plan.width(), plan.length());
        String told = DoorSteps.told(DoorSteps.shut(DoorSteps.exits(DoorSteps.of(plan)), live.districtChart(), corner.getX(), corner.getY(), corner.getZ()));
        return told.isEmpty() ? "" : " " + told;
    }

    private StudioSite.Spot spot(HousePlace place, int w, int l) {
        var ahead = place.ahead(w, l);
        return StudioSite.here(live.districtChart(), place.stand().getY(), ahead.getX(), ahead.getZ(), w, l, builtUp(),
                allowed(place.stand().getY()));
    }

    /** Why a house of this size cannot stand on the spot that was asked for. Null when it can, or when the crew may choose. */
    private String trouble(HousePlace place, int w, int l) { return place.here() ? spot(place, w, l).trouble() : null; }

    private static BlockPos middle(SchematicArchive.Site site) {
        return HousePlace.middle(new StudioSite.Origin(site.x(), site.y(), site.z()), site.width(), site.length());
    }

    private SchematicArchive schematicArchive() {
        if (schematics == null) schematics = new SchematicArchive(server.getWorldPath(
                net.minecraft.world.level.storage.LevelResource.ROOT).resolve("olympus-schematics.json"));
        if (tasks != null) tasks.claims().drawn(schematics);
        return schematics;
    }

    /** The schematic to resume: one stopped this session, else the newest unfinished receipt with no later house. */
    private SchematicArchive.Site unfinishedSchematic(ProjectJournal.Entry house) {
        var archive = schematicArchive();
        var site = archive.latestUnfinished();
        if (site == null) return null;
        boolean stoppedHere = schematic != null && !schematic.active() && !schematic.built();
        var ordered = archive.unfinishedHouse();
        if (!stoppedHere && ordered != null) return ordered;
        return stoppedHere || house == null || house.state().equals("built") ? site : null;
    }

    private String resumeSchematic(ServerPlayer sender, SchematicArchive.Site site) {
        var center = middle(site);
        String title = StudioDesigns.title(site.name());
        if (sender.blockPosition().distSqr(center) > 96 * 96)
            return title + " stopped at " + center.toShortString() + ". Come within 96 blocks to restart the crew.";
        if (library.loading() || siteOrder != null) throw new IllegalStateException("Wait for the current plan to finish loading");
        try {
            BlueprintLibrary.locate(blueprints(), site.name());
        } catch (java.io.IOException missing) {
            return title + " stopped, but its design file is no longer in the blueprint library.";
        }
        admitRequest(sender.getUUID());
        library.recipes(SchematicRecipes.capture(server));
        library.preview(site.name());
        siteOrder = new SiteOrder(sender.getUUID(), site.name(), null, site, false);
        return "Returning to " + title + " at " + center.toShortString() + ". The crew keeps every placed block.";
    }

    /** Any halted house: return to its recorded site with free residents and lay only the unreceipted blocks. */
    private String resumeSite(ProjectJournal.Entry entry) {
        if (stopped || roofing || building() || library.loading())
            throw new IllegalStateException("Wait for the current work to finish.");
        var layout = entry.siteLayout();
        var at = new BlockPos(entry.x(), entry.y(), entry.z());
        var crew = recruit(at, 3);
        if (crew.size() < 3) throw new IllegalStateException("Need three free builders on solid ground within 90 blocks of the house.");
        return resumeSite(entry, layout, crew);
    }

    private String resumeSite(ProjectJournal.Entry entry, BuildLayout layout, java.util.List<Agent> crew) {
        var at = new BlockPos(entry.x(), entry.y(), entry.z());
        releaseScouts(crew);
        clearMeeting();
        autoProject = houseSurvey = false;
        if (library.hasPlan()) library.clear();
        var plan = new BlueprintLibrary.Selection(entry.name(), layout.plan(), false, null, entry.decor(), entry.lockedWood());
        project = new BaseProject(server, tasks, crew, null, controller, plan, journal, live);
        project.portal = tasks.portals.wished();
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
                return resumeSite(entry);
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
        if (expected == 0) {
            if (project != null || !entry.state().equals("building") || ownerExpansion || journal.settlement().pending() > 0
                    || active.keySet().stream().filter(a -> !paused.contains(a) && initiative.mode(a).equals("civilization")).count() < 3)
                throw new IllegalStateException("An interrupted supply shift needs three available Civilization workers.");
            entry.siteLayout();
            interruptedGallery = entry;
            galleryPause = "Regrouping to gather materials";
            galleryRetry = server.getTickCount();
            galleryRetries.reset();
            journal.showRecovery(galleryPause);
            return houseReport();
        }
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
        project.portal = tasks.portals.wished();
        if (entrance != null) project.continueEntrance(entrance, GalleryEntrance.lamps(MenuActions.inventory(players.getFirst())));
        else project.continueGallery(trip);
        return assignProject();
    }

    private String assignProject() {
        if (galleryPause == null) galleryRetries.reset();
        assemblingSince = -1;
        interruptedGallery = null;
        galleryPause = null;
        for (var worker : project.builders()) assignBuilder(project, worker);
        return project.status();
    }

    private void assignBuilder(BaseProject assignment, Agent worker) {
        paused.remove(worker);
        dispatch(assignment, worker, result -> {
            if (!assignment.working(worker)) return;
            boolean wasActive = assignment.active();
            assignment.finished(result);
            if (result.status().equals("succeeded")) initiative.finishBuilding(worker, server.getTickCount());
            if (wasActive && !assignment.active()) {
                if (autoProject && founding != null && !assignment.built())
                    approachFailures.merge(result.agent(), 1, Integer::sum);
                for (var member : assignment.builders()) initiative.finishBuilding(member, server.getTickCount());
                if (assignment.built()) {
                    portalNext(assignment);
                    districtAttempts = missedPlots = 0;
                    nextDistrict = server.getTickCount() + 1400;
                    meetingTrips.clear();
                    assignment.reportGoals(initiative);
                } else if (project == assignment && (houseSurvey || autoProject) && !ownerExpansion && !stopped
                        && initiative.mode(worker).equals("civilization") && assignment.canRegroup(journal.latest())) {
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
            }
        });
    }

    String expand(int count) {
        if (count == 0 && drawing != null && drawing.expansion) cancelDrawing();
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

    /** The owner shares every container of the finished house they stand in. */
    String shareHouse(ServerPlayer owner) {
        if (owner == null || owner instanceof EntityPlayerMPFake || !owner.isAlive() || owner.isSpectator() || owner.level() != server.overworld())
            throw new IllegalStateException("Stand inside a finished house of the crew in the Overworld.");
        return tasks.homes.share(owner.blockPosition());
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
        if (paused.contains(agent) || !reflexes.state(agent).isEmpty() || projectMember(agent))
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
        return start(agent, tasks.quarry(count).part());
    }

    private java.util.List<Consultation.Teammate> team() {
        return active.keySet().stream().map(a -> new Consultation.Teammate(a.alias(),
                paused.contains(a) ? "paused" : !reflexes.state(a).isEmpty() ? "survival" : tasks.skill(a))).toList();
    }

    ChatTriage triage() { return conversations.triage(); }

    String inbox(Agent agent, String encoded) {
        var session = active.get(agent);
        return conversations.desktop(agent, session == null ? null : session.player(), encoded,
                library.loading(), stopped || paused.contains(agent));
    }

    String architect(Agent agent, ServerPlayer sender, String brief) {
        if (paused.contains(agent)) throw new IllegalStateException("Resume this agent first");
        return conversations.ask(agent, ready(agent), sender, "design", brief);
    }

    private int nextSpeaker;
    private record Speaker(int index, int tick) {}
    private final Map<java.util.UUID, Speaker> recentSpeaker = new LinkedHashMap<>();
    private final Map<java.util.UUID, Integer> lastChat = new LinkedHashMap<>();

    String greet(ServerPlayer sender, String body) {
        return speaker(sender, body, false);
    }

    String localChat(ServerPlayer sender, String body) {
        return speaker(sender, body, true);
    }

    private String speaker(ServerPlayer sender, String body, boolean local) {
        var members = roster.members();
        var previous = recentSpeaker.get(sender.getUUID());
        boolean direct = conversations.directReply(body);
        int now = server.getTickCount();
        int start = !direct && previous != null && now - previous.tick() < 20 * 120
                ? previous.index() : nextSpeaker;
        for (int i = 0; i < members.size(); i++) {
            int index = (start + i) % members.size();
            Agent agent = members.get(index);
            if (!active.containsKey(agent) || paused.contains(agent) || (conversations.pending(agent) && !direct)) continue;
            var player = active.get(agent).player();
            if (player == null || server.getPlayerList().getPlayer(agent.id()) != player
                    || !player.isAlive() || !Survival.allowed(agent, player)) continue;
            nextSpeaker = (index + 1) % members.size();
            return !local && Olympus.authorized(sender) && (direct || !triage().enabled())
                    ? talk(agent, sender, body) : playerChat(agent, sender, body);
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
                    || !reflexes.state(agent).isEmpty() || projectMember(agent)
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
            if (paused.contains(agent) || !reflexes.state(agent).isEmpty() || projectMember(agent)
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
                || projectMember(a)) return null;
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
        if (order == WorkOrder.END_CRYSTALS && !Olympus.authorized(sender))
            throw new IllegalStateException("Only the owner may order shots at explosive End crystals.");
        if (stopped || !sender.isAlive() || sender.isSpectator()) throw new IllegalStateException("Work is stopped or player unavailable.");
        admitRequest(sender.getUUID());
        boolean crew = alias == null || alias.equalsIgnoreCase("crew") || alias.equalsIgnoreCase("everyone");
        if (!crew && roster.find(alias).isEmpty()) throw new IllegalArgumentException("Unknown crew member");
        Agent selected = null;
        double best = Double.NEGATIVE_INFINITY;
        for (var agent : active.keySet()) {
            if (!crew && !agent.alias().equalsIgnoreCase(alias)) continue;
            if (paused.contains(agent) || tasks.busy(agent) && !tasks.current(agent, independentForage.get(agent))
                    || !reflexes.state(agent).isEmpty() || projectMember(agent)) continue;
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
                || projectMember(agent) || Protection.blocked(player.level(), player.blockPosition()))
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
        boolean direct = conversations.directReply(body);
        checkChatRate(sender, direct);
        var reply = conversations.playerChat(agent, ready(agent), sender, body);
        if (!direct) {
            if (recentSpeaker.size() >= 128) recentSpeaker.remove(recentSpeaker.keySet().iterator().next());
            recentSpeaker.put(sender.getUUID(), new Speaker(roster.members().indexOf(agent), server.getTickCount()));
        }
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
        String left = tasks.homes.unshared();
        if (ledger.isEmpty()) return left.isEmpty() ? "No storage observed" : left;
        return (left.isEmpty() ? "" : left + " | ") + ledger.size() + " known containers | last observed " + ledger.stream().limit(3).map(c ->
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
                || projectMember(agent) || requestsFood(agent));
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
        expand(0);
        callOffHouse();
        for (var owner : java.util.List.copyOf(rallies.keySet())) releaseRally(owner, rallies.get(owner));
        int count = 0;
        for (var agent : active.keySet()) {
            if (!tasks.busy(agent) && !conversations.pending(agent)) continue;
            cancel(agent);
            count++;
        }
        count += conversations.cancelAll();
        return "Cancelled " + count + " active orders. The crew starts no house of its own now. Order one when you want it.";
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
        district.stop(this::online);
        tasks.claims().kilns.cancelRequests();
        interruptedGallery = null;
        stopped = true;
        callOffHouse();
        supplies.clear();
        rallies.clear();
        journal.settlement().expand(0);
        pending.values().forEach(login -> login.task().close());
        pending.clear();
        active.forEach((agent, session) -> interrupt(agent, session.player()));
        conversations.cancelAll();
        return "Olympus stopped. Pending joins cancelled. Players remain in survival.";
    }

    String resume() {
        stopped = false;
        return "Olympus ready. Active construction orders can resume.";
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
        if (stock != null) return (stock.answer(tasks.storage().snapshot(), actor.level().dimension().identifier().toString())
                + " " + tasks.homes.unshared()).strip();
        if (PlayerChat.trees(body)) return tasks.claims().trees(actor);
        var wanted = PlayerChat.findBlock(body);
        if (wanted != null) {
            var at = tasks.claims().vision.locate(actor, wanted, tasks.claims());
            String resource = wanted.replace('_', ' ');
            return at == null ? "I haven't seen " + resource + " around here lately."
                    : "We spotted " + resource + " near " + at.toShortString() + ".";
        }
        if (PlayerChat.home(body)) {
            if (bases != null && !bases.reports().isEmpty()) return String.join(" ", bases.reports());
            // With a site open the list below names the repairs as well.
            if (!building() && !repairs.reports().isEmpty()) return String.join(" ", repairs.reports());
            if (building() && (library.hasPlan() || construction().size() > 1 || PlayerChat.houseCrew(body)))
                return siteViews().stream().filter(site -> !site.status().equals("stopped")).map(site -> site.name() + " " + site.completed() + "/" + site.total()
                        + " · " + String.join(", ", site.workers())).collect(Collectors.joining(" | "));
            if (library.hasPlan() || PlayerChat.houseCrew(body) || building()) {
                var view = projectView();
                if (view != null && view.status().startsWith("preview"))
                    return "Nobody is building " + view.name() + " yet. " + (view.status().equals("preview ready")
                            ? "The plan is ready. Start construction from Projects." : view.status());
                if (view != null && (view.schematic() != null || PlayerChat.houseCrew(body))) {
                    var team = building() && !view.workers().isEmpty()
                            ? "Builders include " + String.join(", ", view.workers()) + "." : "No active builders.";
                    return view.name() + " is " + view.status() + ". " + view.completed() + " of " + view.total()
                            + " placements. " + team;
                }
            }
            return houseReport();
        }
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

    private String houseReport() {
        if (building() && construction().getLast() != project) return construction().getLast() instanceof SchematicBuild build
                ? build.houseReport() : construction().getLast().status();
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
        if (state.equals("idle") && !projectMember(agent)) {
            var last = journal.latest();
            if (last != null && !last.state().equals("built") && last.workers().contains(agent.alias()))
                return "I'm free. " + houseReport();
            if (initiative.mode(agent).equals("manual")) return "I'm waiting for an order.";
            return WorkReport.stopped(initiative.goal(agent, state), tasks.report(agent));
        }
        for (var job : commissions) if (job.working(agent)) return job.status();
        if (repairs.report(agent) instanceof String mending) return mending + ".";
        if (project != null && project.working(agent)) return project.houseReport();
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
