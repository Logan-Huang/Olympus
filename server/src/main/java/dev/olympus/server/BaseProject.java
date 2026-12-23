package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Three workers share one surveyed site. Each carries a disjoint portion of the materials. */
final class BaseProject extends ConstructionJob {
    private enum Phase { SURVEY, GRADE, SUPPLY, BUILD, COMPLETE, HALTED }

    private final MinecraftServer server;
    private final Tasks tasks;
    private final ControllerLink controller;
    private final List<Agent> crew;
    private final UUID owner;
    private final long nightfall;
    private int exhaustedSurveys;
    private boolean lostScout;
    private int lastSiteCheck;
    private BlockPos meeting, sought;
    private TerraceGuide terrace;

    void lookForTerrace() {
        if (!neighborhood.established() || !layout.house() || !layout.plan().automatic() || layout.exact()) return;
        var home = journal.settlement().completed().getFirst();
        var center = new FieldNotes.Point(home.x()+home.width()/2,home.y(),home.z()+home.depth()/2);
        terrace = new TerraceGuide(live::seen, center, layout.local().width(), layout.local().depth());
    }

    void meetAt(BlockPos where) {
        meeting = where.immutable();
        if (sought == null) sought = meeting;
    }

    // Residents who found no way to the meeting point, and the places already given up.
    private final java.util.Set<Agent> strays = new java.util.HashSet<>();
    private boolean noRoom;
    final List<StudioSite.Origin> given = new ArrayList<>();

    /** Nothing stands yet, and this place does not work: too many builders found no way, or every scout found no room. */
    boolean misplaced() {
        return phase == Phase.SURVEY && origin == null && commissioned
                && (noRoom || strays.size() >= (reached() ? 5 : 3));
    }
    boolean cutOff() { return !noRoom; }

    /** The town whose street this house has to join. */
    Townscape town() { return neighborhood; }

    /** Look somewhere else. Whoever is still on the way to the old place is called back by the manager. */
    void moveTo(BlockPos where) {
        var old = meeting != null ? meeting : sought;
        if (old != null) given.add(new StudioSite.Origin(old.getX(), old.getY(), old.getZ()));
        meeting = where.immutable();
        // An order is scored by its distance from the asked place, so that moves too.
        if (neighborhood.focused()) neighborhood.focus(new FoundingSite(where.getX(), where.getY(), where.getZ()));
        strays.clear();
        noRoom = lostScout = false;
        exhaustedSurveys = 0;
        for (var worker : members) if (worker != null) worker.startOver = true;
    }

    // The plan as it was before the first survey fitted it to a site, and how many sites have been given up.
    private Blueprint asked;
    private BuildLayout askedLayout;
    private int lostSites;

    /**
     * The ground is not what the survey saw: a cave under the soil, stone behind it, a shaft somebody dug since. Every
     * other builder would stop at the same block. Nothing stands yet, so the crew looks again at the ground as it is
     * now, and after a second disappointment somewhere else.
     */
    private void surveyAgain(String reason) {
        Olympus.LOG.info("event=site_given_up origin={} graded={} tries={} reason={}", origin.toShortString(), grade.graded(),
                ++lostSites, reason);
        given.add(new StudioSite.Origin(origin.getX(), origin.getY(), origin.getZ()));
        tasks.claims().releaseYard(this);
        blueprint = asked;
        layout = askedLayout;
        origin = null;
        terrain = null;
        grade = null;
        floor = null;
        masonry = java.util.Map.of();
        phase = Phase.SURVEY;
        noRoom = lostSites > 1;
        exhaustedSurveys = 0;
        lastSiteCheck = server.getTickCount();
        for (var worker : members) if (worker != null) worker.startOver = true;
    }

    /** This member is doing its part, and not still walking in from far away. */
    boolean onSite(Agent agent, Skill job) {
        int index = crew.indexOf(agent);
        return index >= 0 && members[index] == job;
    }

    void foundNear(FoundingSite site) {
        neighborhood.focus(site);
        sought = site.point();
        meetAt(site.point());
    }

    private boolean together() {
        return crew.stream().allMatch(this::present);
    }
    private boolean present(Agent member) {
        var p = server.getPlayerList().getPlayer(member.id());
        return p != null && p.level() == server.overworld() && p.onGround() && !p.isInLiquid()
                && p.position().distanceToSqr(net.minecraft.world.phys.Vec3.atBottomCenterOf(meeting)) <= 8.25 * 8.25;
    }
    private String name;
    private SiteReview.Scope designScope = SiteReview.Scope.COMMISSION;
    private int reviewAttempts;
    private int reviewDeadline;
    private SiteReview review;

    void allowSettlementStyle() { designScope = SiteReview.Scope.SETTLEMENT; }
    void keepTownStyle() { designScope = SiteReview.Scope.TOWN; }

    // The crew may add a Nether portal beside this house once it is finished. The builders vote on it with the
    // plot. Without a vote they take the offer: it is only made when someone can already mine obsidian.
    private boolean portalOffer;

    void offerPortal() { portalOffer = true; }

    private void choosePortal(Boolean vote) {
        if (!portalOffer) return;
        portalOffer = false;
        boolean chosen = !Boolean.FALSE.equals(vote);
        portal = chosen;
        if (chosen) tasks.portals.wish(true);
        Olympus.LOG.info("event=portal_option house={} chosen={} source={}", name, chosen, vote == null ? "crew" : "vote");
    }

    private void cancelReview(int worker) {
        if (review != null && review.worker == worker) {
            review.cancel();
            review = null;
        }
    }
    private final String requestedRoof;
    private final ProjectJournal journal;
    private boolean parallel;
    void parallel() { parallel = true; }
    private final Protocol.StudioDecor decor;
    private final Townscape neighborhood;
    private final CrewReports reports;
    private final LiveSnapshot live;
    private final SiteNotes siteNotes = new SiteNotes();
    private BuildLayout layout;
    private java.util.Map<Blueprint.Block,String> masonry = java.util.Map.of();
    private final boolean studio;
    private final boolean sandHouse;
    private final SandCrew sandCrew;
    private StudioFloor floor;
    private final List<Blueprint.Block> placed = new ArrayList<>();
    private Blueprint blueprint;
    private Phase phase = Phase.SURVEY;
    private BlockPos origin;
    private final Worker[] members = new Worker[3];
    private boolean reassigned;
    private int grader;
    private Grade grade;
    // Restarts of one failed step before the project halts. See Worker.setback.
    static final int RETRIES = 4;
    private GroundPlan.Decision terrain;
    private int supplied;
    private int finished;
    private String report;
    private String doorWood;
    private boolean lit;
    private final java.util.Set<Integer> lampColumns = new java.util.HashSet<>();
    private final java.util.Set<Integer> foremanLamps = new java.util.HashSet<>();
    private int spareTorches;
    private boolean waitingForVerandas;
    private GalleryReturn returning;
    private EntranceReturn paidEntrance;
    private GalleryFrame frame;
    private int finishedGalleryWing;
    private int firstRoofer;
    private boolean lostDuringRoof;
    private boolean regroupAfterRoof;

    /** Mark only an automatic crew death, never a manual stop or an ordinary cancellation. */
    void teammateLost(Agent agent) {
        int index = crew.indexOf(agent);
        // Only a death reported by the autonomous crew manager can set this.
        // An owner stop or a preview replacement must stay cancelled.
        if (index >= 0 && phase == Phase.SURVEY && origin == null && placed.isEmpty()) lostScout = true;
        if (index < 0 || firstRoofer == 0 || index == firstRoofer || !active()
                || finishedGalleryWing != 0 || members[firstRoofer].done || members[firstRoofer].early == null) return;
        members[index].deferLoss = true;
    }

    boolean regroupAfterRoof() { return regroupAfterRoof; }

    private void priceLayout() {
        layout = layout.revised(blueprint);
        masonry = studio ? StudioMasonry.assigned(blueprint, layout) : java.util.Map.of();
    }

    void continueEntrance(EntranceReturn entry, int carriedTorches) {
        paidEntrance = entry;
        origin = entry.origin();
        placed.addAll(entry.receipts());
        supplied = entry.westComplete() ? 2 : 1;
        if (layout.local().galleries()) {
            priceLayout();
            frame = new GalleryFrame(layout, entry.receipts());
            finishedGalleryWing = entry.paidSide();
            if (finishedGalleryWing != 0) {
                firstRoofer = finishedGalleryWing;
                supplied++;
                Olympus.LOG.info("event=gallery_wing_retained side={} receipts={}", finishedGalleryWing, placed.size());
            }
            // Keep any paid light. Price the optional verandas from the actual new crew
            // once both wings have checked their inventory, just like a first shift.
            for (var b : layout.local().blocks()) if (b.role() == Blueprint.Role.LIGHT && placed.contains(layout.world(b))) {
                lampColumns.add(b.x());
            }
            spareTorches = carriedTorches;
            lit = !lampColumns.isEmpty();
        }
        phase = Phase.SUPPLY;
        // Keep each historical role in the journal without taking control of
        // the carpenter who already paid for a complete wing in a prior shift.
        int paidSide = entry.paidSide();
        if (paidSide != 0) {
            members[paidSide] = new Worker(paidSide);
            members[paidSide].done = true;
            finished++;
        }
        tasks.claims().reserveYard(BaseProject.this, origin, blueprint);
        Olympus.LOG.info("event=entrance_return origin={} receipts={}", origin.toShortString(), placed.size());
    }

    // Any other halted house (live 2026-12-19: a Hearth house with 7 of 188 receipts). The site was
    // surveyed and graded, so the new crew supplies, then lays only the cells without a receipt.
    private boolean resumedSite;

    void continueSite(ProjectJournal.Entry entry) {
        origin = new BlockPos(entry.x(), entry.y(), entry.z());
        for (int i : entry.verified()) placed.add(entry.cells().get(i));
        if (layout.house()) {
            priceLayout();
            if (studio && !layout.exact()) floor = new StudioFloor(tasks.claims(), layout, origin, name);
        }
        resumedSite = true;
        phase = Phase.SUPPLY;
        tasks.claims().reserveYard(BaseProject.this, origin, blueprint);
        // A second safety interruption can precede the replacement crew's first block.
        if (layout.house() && !entry.workers().equals(crew.stream().map(Agent::alias).toList())) checkpoint();
        Olympus.LOG.info("event=site_return origin={} receipts={} total={}", origin.toShortString(), placed.size(),
                blueprint.blocks().size());
    }

    void continueGallery(GalleryReturn trip) {
        returning = trip;
        origin = trip.origin();
        placed.addAll(trip.receipts());
        foremanLamps.addAll(trip.lamps());
        lit = blueprint.light() != null;
        phase = Phase.BUILD;
        tasks.claims().reserveYard(BaseProject.this, origin, blueprint);
        Olympus.LOG.info("event=gallery_return origin={} receipts={}", origin.toShortString(), placed.size());
    }

    BaseProject(MinecraftServer server, Tasks tasks, List<Agent> crew, ServerPlayer owner, ControllerLink controller,
                BlueprintLibrary.Selection selected, ProjectJournal journal, LiveSnapshot live) {
        this.journal = journal;
        this.decor = selected == null ? null : selected.decor();
        this.neighborhood = new Townscape(selected != null && selected.expansion() ? journal.settlement().completed() : List.of());
        neighborhood.avoid((x, z, w, d) -> tasks.claims().contested(this, x, z, w, d));
        this.name = selected == null ? "Starter base" : selected.name();
        this.studio = selected != null && StudioMasonry.edition(name) && !selected.plan().imported();
        this.requestedRoof = selected == null || studio ? null : selected.roof();
        this.blueprint = selected == null ? Blueprint.starter("oak") : studio ? selected.preview() : selected.plan();
        this.sandHouse = SandHouse.shell(blueprint) != null;
        this.sandCrew = sandHouse ? new SandCrew(SandHouse.shell(blueprint), () -> phase == Phase.SUPPLY) : null;
        this.layout = new BuildLayout(blueprint, selected != null && !blueprint.house(),
                StudioMasonry.edition(name) || selected != null && selected.lockedWood());
        if (!layout.supported()) throw new IllegalArgumentException("Unsupported work layout. See the preview rules.");
        this.controller = controller;
        this.server = server;
        this.tasks = tasks;
        this.crew = new ArrayList<>(crew);
        this.owner = owner == null ? null : owner.getUUID();
        this.reports = new CrewReports(server, live, crew, this.owner);
        this.live = live;
        long time = server.overworld().getOverworldClockTime();
        nightfall = time - Math.floorMod(time, 24000) + 12000;
    }

    static boolean requested(String input) { return ChatIntent.starter(input); }

    /** The item that stands at a planned cell, or null when nobody has placed it. */
    private String built(Blueprint.Block local) {
        var at = layout.world(local);
        for (var b : placed) if (b.x() == at.x() && b.y() == at.y() && b.z() == at.z()) return b.item();
        return null;
    }

    private record Progress(List<Blueprint.Block> cells, List<Integer> verified) {}

    private Progress progress() {
        var built = new java.util.HashMap<Long, Blueprint.Block>();
        for (var b : placed) built.put(BlockPos.asLong(b.x(), b.y(), b.z()), b);
        var design = requestedRoof != null && (phase == Phase.SURVEY || phase == Phase.GRADE || phase == Phase.SUPPLY)
                ? layout.stonework(GalleryRoof.intent(layout, requestedRoof, true)) : blueprint;
        var cells = new ArrayList<>(design.blocks());
        var verified = new ArrayList<Integer>();
        for (int i = 0; i < cells.size(); ++i) {
            var block = cells.get(i);
            var actual = built.get(BlockPos.asLong(block.x(), block.y(), block.z()));
            if (actual != null) {
                cells.set(i, actual);
                verified.add(i);
            }
        }
        return new Progress(cells, verified);
    }

    LiveSnapshot.Project snapshot() {
        var progress = progress();
        var cells = progress.cells().stream().map(b ->
                new LiveSnapshot.Block(b.x(), b.y(), b.z(), b.item(), b.role().name())).toList();
        var materials = new java.util.TreeMap<String, Integer>();
        cells.forEach(block -> materials.merge(block.item(), 1, Integer::sum));
        var working = new ArrayList<>(active() ? builders() : crew);
        if (active() && framer != null) working.add(framer);
        return new LiveSnapshot.Project(name, report == null ? phase.name().toLowerCase(Locale.ROOT) : report,
                working.stream().map(Agent::alias).toList(), progress.verified().size(), cells.size(),
                origin == null ? null : origin.getX(), origin == null ? null : origin.getY(),
                origin == null ? null : origin.getZ(), materials, cells, progress.verified(), blueprint.automatic(), terrain, null).styled(decor);
    }

    private void checkpoint() {
        if (origin == null || placed.isEmpty() && phase == Phase.HALTED) return;
        // Keep the original receipts recoverable until all five retired panels have been cleared.
        if (paidEntrance != null && !paidEntrance.temporary().isEmpty() && members[0].arrival != null) return;
        var progress = progress();
        String state = phase == Phase.COMPLETE ? "built" : phase == Phase.HALTED ? "halted" : "building";
        var receipt = new ProjectJournal.Entry(1, name, state, origin.getX(), origin.getY(), origin.getZ(),
                blueprint.width(), blueprint.depth(), crew.stream().map(Agent::alias).toList(), progress.cells(), progress.verified(),
                decor, layout.lockedWood());
        if (parallel) journal.parallel(receipt);
        else journal.record(receipt);
    }

    private void verified(int index, Blueprint.Block block) {
        if (layout.house()) {
            var planned = blueprint.blocks().stream().filter(b -> b.x() == block.x() && b.y() == block.y()
                    && b.z() == block.z()).findFirst().orElseThrow();
            if (!planned.item().equals(block.item())) reports.material(index, planned.item(), block.item());
        }
        placed.add(block);
        if (placed.size() == 1 && phase == Phase.SUPPLY)
            Olympus.LOG.info("event=early_construction supplied={} crew={} first={}", supplied, crew.size(), block.item());
        if (placed.size() == 1 || placed.size() % 4 == 0 || block.role() == Blueprint.Role.DOOR
                || frame != null && phase == Phase.SUPPLY) checkpoint();
    }

    private boolean rejectedSurvey;
    private boolean supplyFailure;
    boolean supplyFailure() { return supplyFailure; }
    // Only a graded, recorded footprint can change crews. A rejected
    // survey must never pick up the previous entry from the journal.
    boolean canRegroup(ProjectJournal.Entry saved) {
        if (saved == null || origin == null || !layout.house() || saved.state().equals("built")
                || !name.equals(saved.name()) || saved.x() != origin.getX() || saved.y() != origin.getY()
                || saved.z() != origin.getZ() || saved.width() != blueprint.width() || saved.depth() != blueprint.depth()
                || !saved.workers().equals(crew.stream().map(Agent::alias).toList())) return false;
        return GalleryEntrance.paid(saved) != null || saved.cells().equals(progress().cells());
    }
    boolean rejectedSurvey() { return rejectedSurvey; }
    boolean lostScout() { return lostScout; }
    boolean noPlotFound() { return rejectedSurvey && exhaustedSurveys > 0 && origin == null && placed.isEmpty(); }
    void reportGoals(Initiative initiative) {
        int step = switch (phase) {
            case SURVEY -> 0;
            case GRADE -> 1;
            case SUPPLY -> 2;
            case BUILD -> 4;
            case COMPLETE -> Civilization.HOUSE.size();
            case HALTED -> -1;
        };
        if (step < 0) return;
        for (var worker : members) {
            if (worker == null || retained(worker.index) || worker.done && phase != Phase.COMPLETE) continue;
            int current = step;
            if (phase == Phase.SUPPLY && worker.supplies != null && !worker.supplies.harvesting()) current = 3;
            if (phase == Phase.SUPPLY && worker.early != null) current = 4;
            if (phase == Phase.BUILD && worker.index == 0 && placed.size() == blueprint.blocks().size()) current = 5;
            initiative.building(crew.get(worker.index), current, status());
        }
    }

    @Override boolean built() { return phase == Phase.COMPLETE; }
    @Override PortalCourt court() {
        var door = progress().cells().stream().filter(b -> b.role() == Blueprint.Role.DOOR && b.y() == 0).findFirst().orElse(null);
        return new PortalCourt(origin.getX(), origin.getY(), origin.getZ(), blueprint.width(), blueprint.depth(),
                door == null ? null : origin.getX() + door.x(), door == null ? null : origin.getZ() + door.z());
    }
    String title() { return name; }
    /** The place this crew was asked to look around, or null for the crew's own choice. */
    BlockPos sought() { return sought; }
    /** Somebody of this crew got to where it was to meet, so there is a way to that place. */
    boolean reached() { return meeting == null || crew.stream().anyMatch(this::present); }
    int placed() { return placed.size(); }
    int total() { return blueprint.blocks().size(); }
    boolean house() { return layout.house(); }
    /** This project's site is the one in the journal. */
    boolean recorded(ProjectJournal.Entry entry) {
        return origin != null && entry.x() == origin.getX() && entry.y() == origin.getY() && entry.z() == origin.getZ();
    }

    Skill offerWood(EntityPlayerMPFake helper) {
        if (phase != Phase.SUPPLY || builders().stream().anyMatch(a -> a.id().equals(helper.getUUID()))) return null;
        return reports.wood.offer(helper, () -> phase == Phase.SUPPLY);
    }

    @Override int width() { return blueprint.width(); }
    @Override int depth() { return blueprint.depth(); }
    @Override BlockPos rally() { return origin == null ? meeting : origin.offset(width()/2,0,depth()/2); }
    @Override Skill volunteer(Agent agent, EntityPlayerMPFake player) {
        var work = offerFrame(agent, player);
        return work == null ? offerHarvest(agent, player) : work;
    }
    @Override void transfer(Agent from, Agent to) {
        vacancies.remove(from);
        int index = crew.indexOf(from);
        // A direct crew swap can precede cancellation of the old task.
        if (members[index] != null) members[index].releaseKit();
        crew.set(index, to);
        reports.replace(index, to);
        if (vacancies.isEmpty()) report = null;
    }

    @Override boolean accepts(Agent prior, Agent candidate) {
        return prior.equals(candidate) || !crew.contains(candidate);
    }

    boolean working(Agent agent) {
        int index = crew.indexOf(agent);
        return active() && index >= 0 && !vacancies.containsKey(agent) && (members[index] == null || !members[index].done);
    }

    @Override boolean digs(java.util.UUID player) {
        for (var agent : crew) if (agent.id().equals(player)) return working(agent);
        return false;
    }

    private boolean retained(int side) {
        return paidEntrance != null && side > 0 && (side == finishedGalleryWing || side == 1 && paidEntrance.westComplete());
    }

    List<Agent> builders() {
        if (retained(1)) return List.of(crew.get(0), crew.get(2));
        if (retained(2)) return List.of(crew.get(0), crew.get(1));
        return List.copyOf(crew);
    }

    boolean seekingTimber() { return phase == Phase.SUPPLY; }

    boolean coordinatingTimber() { return sandHouse && active(); }
    int timberWorkers() {
        if (phase != Phase.SUPPLY) return 0;
        int count = scouts.size() + timberHands.size();
        for (var worker : members)
            if (worker != null && worker.supplies != null && worker.supplies.ranging()) count++;
        return count;
    }
    private final java.util.Set<net.minecraft.core.Direction> scouts = new java.util.HashSet<>();
    private int nextBearing;

    /** Keep the masons on sand and send only a pair of residents beyond the settlement. */
    private Skill scoutTimber(Agent helper, EntityPlayerMPFake p) {
        if (WoodPool.rank(p) > 0) return offerWood(p);
        if (scouts.size() >= 2 || !TimberRange.forHouse(p, null)
                || java.util.Arrays.stream(members).noneMatch(m -> m != null && !m.ready && !m.done
                && m.supplies != null && m.supplies.logsMissing() > 0)) return null;
        int[] bearings = {0, 2, 1, 3};
        net.minecraft.core.Direction direction;
        do {
            direction = net.minecraft.core.Direction.from2DDataValue(bearings[nextBearing++ % 4]);
        } while (!scouts.add(direction));
        var trip = MaterialTrip.timber(tasks.claims(), p, 4, direction);
        Olympus.LOG.info("event=house_scout agent={} bearing={} scouts={}", helper.alias(), direction, scouts.size());
        return new JobSteps() {
            int step;
            @Override String name() { return "scouting for house timber"; }
            @Override public String skillName() { return "build"; }
            @Override public boolean canResumeAway() { return step == 1 && trip.canResumeAway(); }
            @Override Skill next(EntityPlayerMPFake actor) {
                if (step++ == 0) return trip;
                if (step == 2 && WoodPool.rank(actor) > 0) reports.supplied();
                return step == 2 ? offerWood(actor) : null;
            }
            @Override public void stop(EntityPlayerMPFake actor) {
                super.stop(actor);
                scouts.remove(trip.heading());
            }
        };
    }

    private Agent framer;
    private final java.util.Set<Integer> timberHands = new java.util.HashSet<>();
    private final java.util.Set<Integer> distantHands = new java.util.HashSet<>();

    /** One matching harvest per short-handed builder. A trip reserves
     * no cells, and only a real handoff or placement can pay the bill. */
    Skill offerHarvest(Agent helper, EntityPlayerMPFake p) {
        if (phase != Phase.SUPPLY || origin == null || !layout.house() || layout.exact() || crew.contains(helper)
                || p.blockPosition().distSqr(origin) > 64 * 64 || p.getHealth() < 12
                || MenuActions.inventory(p).stream().filter(s -> s.count() == 0).limit(3).count() < 3) return null;
        if (sandHouse) {
            var job = scoutTimber(helper, p);
            return job != null ? job : sandCrew.offer(tasks, p, origin);
        }
        for (var worker : members) {
            if (worker == null || worker.ready || worker.done || worker.relievedBy >= 0 || worker.supplies == null
                    || worker.supplies.logsMissing() <= 0 || worker.supplies.ranging() || timberHands.contains(worker.index)) continue;
            String wood = worker.supplies.missingSpecies();
            if (WoodPool.rank(p, wood) > 0) continue;
            int missed = tasks.claims().timberFailures(p);
            // A stalled crew may still need just one post. Keep one recipient available
            // while the volunteer follows a continuous bearing beyond the local grove.
            boolean distant = (missed >= 2 || worker.supplyTicks >= 300 || worker.supplyRestarts > 0)
                    && TimberRange.forHouse(p, wood);
            if (!distant && worker.supplies.logsMissing() < 8) continue;
            timberHands.add(worker.index);
            var yard = SiteSurvey.at(origin, layout, layout.center(), 0, -4);
            Skill gather;
            if (distant) {
                distantHands.add(worker.index);
                // WoodGift reserves the courier's last log, even when just one post is missing.
                gather = TimberRange.supply(tasks.claims(), helper, p, worker.supplies.logsMissing() + 1, wood);
            } else {
                gather = new Gather(tasks.claims(), 4, null, 40).ofWood(wood).search(GroveMemory.bearing(helper.slot(), 1));
            }
            Olympus.LOG.info("event=timber_volunteer agent={} worker={} species={} missing={}", helper.alias(),
                    crew.get(worker.index).alias(), wood == null ? "any" : wood, worker.supplies.logsMissing());
            return new JobSteps() {
                private int stage;
                @Override String name() { return "bringing timber to the builders"; }
                @Override public String skillName() { return "build"; }
                @Override public boolean canResumeAway() { return stage == 1 && gather.canResumeAway(); }
                @Override Skill next(EntityPlayerMPFake player) {
                    if (phase != Phase.SUPPLY) return null;
                    if (stage++ == 0) return gather;
                    if (stage == 2 && distant && WoodPool.rank(player, wood) > 0) reports.supplied();
                    if (stage == 2 && player.blockPosition().distSqr(yard) > 8 * 8)
                        return ForestReturn.homeward(tasks, player, yard, 6);
                    if (stage <= 3) {
                        stage = 3;
                        return offerWood(player);
                    }
                    return null;
                }
                @Override public Outcome tick(EntityPlayerMPFake player) {
                    if (stage == 1 && (phase != Phase.SUPPLY || worker.ready || worker.done)
                            && gather instanceof Gather shortTrip && shortTrip.canRegroup()) return Outcome.FAILED;
                    return super.tick(player);
                }
                @Override public void stop(EntityPlayerMPFake player) {
                    super.stop(player);
                    timberHands.remove(worker.index);
                    distantHands.remove(worker.index);
                }
            };
        }
        return null;
    }

    /** Lend a funded column to a passerby while the assigned carpenter keeps gathering.
     * Use the same yard lock and verified frame as the original workers. */
    Skill offerFrame(Agent helper, EntityPlayerMPFake player) {
        if (phase != Phase.SUPPLY || frame == null || framer != null || origin == null
                || working(helper) || firstRoofer != finishedGalleryWing || reassigned || requestedRoof != null
                || members[0].arrival != null || !reports.yardFree() || player.blockPosition().distSqr(origin)>24*24)
            return null;
        var stock = MenuActions.inventory(player);
        for (int wing : List.of(1,2)) {
            var worker = members[wing];
            if (worker == null || worker.done || worker.ready || worker.framing != null || worker.early != null
                    || worker.supplies == null || !worker.supplies.seekingWood()) continue;
            var section = frame.next(wing, stock, true, masonry);
            if (section == null || !reports.bookYard(members.length)) continue;
            framer = helper;
            var work = new FrameWork(tasks,layout,origin,frame,section,block -> {
                verified(wing,block);
                Olympus.LOG.info("event=frame_contribution agent={} column={} receipts={}",
                        helper.alias(),section.column(),placed.size());
            });
            return new Skill() {
                @Override public String detail() { return "helping with " + work.detail(); }
                @Override public Outcome tick(EntityPlayerMPFake p) {
                    return phase == Phase.SUPPLY && framer == helper ? work.tick(p) : Outcome.FAILED;
                }
                @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return work.yieldForRetreat(p); }
                @Override public void stop(EntityPlayerMPFake p) {
                    work.stop(p);
                    reports.leaveYard(members.length);
                    framer = null;
                }
            };
        }
        return null;
    }

    /** Transfer only a completely untouched wing. A full kit beats an uncertain series of courier trips. */
    Agent volunteer(Agent helper, EntityPlayerMPFake player, java.util.function.Predicate<Agent> free) {
        if (phase != Phase.SUPPLY || origin == null || !layout.local().raised() || layout.local().width() != 7
                || reassigned || layout.exact() || requestedRoof != null || crew.contains(helper)
                || player.level() != server.overworld() || !player.onGround() || player.getHealth() < 12
                || player.getFoodData().getFoodLevel() < 10 || player.isInLiquid() || player.isOnFire()
                || player.blockPosition().distSqr(origin) > 64 * 64 || !MenuActions.canUseMenu(player)
                || player.containerMenu != player.inventoryMenu || !Protection.permits(player, player.blockPosition())) return null;
        int candidate = -1;
        int shortage = 0;
        for (int i = 1; i < 3; i++) {
            Worker worker = members[i];
            if (worker == null || worker.done || worker.ready || worker.early != null || worker.coverage >= 0
                    || worker.supplies == null || worker.supplies.logsMissing() <= shortage
                    || !worker.supplies.canHandOff() || !free.test(crew.get(i)) || !tasks.assigned(crew.get(i), worker)
                    || layout.reserve(layout.cost(i), MenuActions.inventory(player), false).logs() != 0) continue;
            shortage = worker.supplies.logsMissing();
            candidate = i;
        }
        if (candidate < 0) return null;
        Agent prior = crew.set(candidate, helper);
        reports.replace(candidate, helper);
        Olympus.LOG.info("event=wing_volunteer from={} to={} wing={} shortfall={}", prior.alias(), helper.alias(), candidate, shortage);
        return prior;
    }
    boolean active() { return phase != Phase.HALTED && phase != Phase.COMPLETE; }

    private String shortages() {
        var needs = new java.util.StringJoiner(", ");
        for (var worker : members) {
            if (worker == null || worker.ready || worker.supplies == null || worker.relievedBy >= 0) continue;
            int logs = worker.supplies.logsMissing();
            if (logs > 0) needs.add(crew.get(worker.index).alias() + " needs " + worker.supplies.shortage());
        }
        return needs.length() == 0 ? "" : " " + needs + ".";
    }

    String houseReport() {
        var site = origin == null ? "" : " at " + origin.toShortString();
        var tally = placed.size() + " of " + blueprint.blocks().size() + " blocks placed.";
        return switch (phase) {
            case SURVEY -> meeting == null ? "No site picked yet. " + String.join(", ", crew.stream().map(Agent::alias).toList())
                    + " are checking the ground for our " + name + "."
                    : "No walls yet. We're meeting near " + meeting.toShortString() + " to choose a site.";
            case GRADE -> "We're preparing the ground for " + name + site + ". " + grade.detail();
            case SUPPLY -> (placed.isEmpty() ? "We're gathering materials for " : "We've started ")
                    + name + site + ". " + supplied + " of 3 builders supplied. " + tally + shortages();
            case BUILD -> "We're building " + name + site + ". " + tally;
            case COMPLETE -> "We finished " + name + site + ". " + tally;
            case HALTED -> "Work stopped" + site + ". " + tally + " " + report;
        };
    }

    String status() {
        String site = origin == null ? "" : " at " + origin.toShortString();
        return name + " " + (report == null ? phase.name().toLowerCase(Locale.ROOT) : report)
                + " | " + placed.size() + "/" + blueprint.blocks().size() + " placements" + site;
    }

    Skill member(Agent agent) {
        int index = crew.indexOf(agent);
        return members[index] = new Worker(index);
    }

    void finished(Tasks.Completion result) {
        if (!working(result.agent())) return;
        var worker = members[crew.indexOf(result.agent())];
        if (commissioned && !result.status().equals("succeeded")) {
            if (phase == Phase.SURVEY && origin == null && result.status().equals("failed")) {
                if (exhaustedSurveys >= crew.size()) noRoom = true;
                else if (meeting != null) strays.add(result.agent());
            }
            if (phase == Phase.GRADE && worker != null && worker.index == grader && result.status().equals("failed"))
                surveyAgain(result.detail());
            if (worker != null) worker.releaseKit();
            vacancies.put(result.agent(), server.getTickCount() + 80);
            report = "reassigning " + result.agent().alias() + " after " + result.detail();
            checkpoint();
            return;
        }
        if (worker != null && worker.deferLoss && result.status().equals("cancelled")) {
            // This member's controls are already stopped. The one active roofer has a complete
            // kit. Let them pay for the remaining cells and descend before regrouping.
            worker.done = true;
            lostDuringRoof = true;
            Olympus.LOG.info("event=gallery_roofer_continues lost={} roofer={} receipts={}",
                    result.agent().alias(), crew.get(firstRoofer).alias(), placed.size());
            return;
        }
        if (result.status().equals("succeeded")) worker.done = true;
        if (lostDuringRoof && worker.index == firstRoofer && worker.done) {
            phase = Phase.HALTED;
            regroupAfterRoof = true;
            report = "saved the finished roof after a teammate died";
        } else if (!result.status().equals("succeeded")) {
            supplyFailure = phase == Phase.SUPPLY && placed.isEmpty() && result.status().equals("failed");
            rejectedSurvey = placed.isEmpty() && (lostScout || result.detail().startsWith("safety interruption during ")
                    || result.status().equals("failed") && (phase == Phase.SURVEY || phase == Phase.GRADE));
            phase = Phase.HALTED;
            report = "halted by " + result.agent().alias() + " " + result.status() + " " + result.detail();
        } else if (++finished == 3) {
            if (placed.size() != blueprint.blocks().size()) {
                phase = Phase.HALTED;
                report = "incomplete inventory or placement evidence";
            } else {
                phase = Phase.COMPLETE;
                report = "built " + (lit ? "with a torch" : "without lighting")
                        + (server.overworld().getOverworldClockTime() < nightfall ? " before nightfall" : " after dusk");
            }
        } else return;
        tasks.claims().releaseYard(this);
        checkpoint();
        Olympus.LOG.info("event=project_end result={}", status());
        if (controller != null && origin != null) {
            for (var agent : builders()) {
                controller.experience(agent, UUID.randomUUID(), "construction",
                        phase == Phase.COMPLETE ? "succeeded" : result.status().equals("cancelled") ? "cancelled" : "failed",
                        status(), "minecraft:overworld", origin,
                        builders().stream().filter(other -> !other.equals(agent)).map(Agent::id).toList());
            }
        }
        // A house that stopped short is explained by the manager, which also knows who takes over and when.
        var player = owner == null || phase != Phase.COMPLETE ? null : server.getPlayerList().getPlayer(owner);
        if (player != null) player.sendSystemMessage(Component.literal(status()));
    }

    /** Ticks in which nobody on a house found wood, finished a kit, levelled a cell or laid a block. */
    private static final int QUIET = 7200;

    private boolean awaitingTimber() {
        if (!scouts.isEmpty() || !distantHands.isEmpty()) return true;
        for (var worker : members)
            if (worker != null && worker.supplies != null && worker.supplies.ranging()) return true;
        return false;
    }

    private final class Worker implements Skill {
        private final int index;
        private final List<Integer> columns;
        private int currentColumn;
        private int extraPlanks;
        private int coverage = -1;
        private int supportWait;
        private int supplyTicks;
        private Walk approach;
        private boolean startOver;
        private TreeDescent descent;
        private boolean grounded;
        private boolean checkedTerrace;
        private int terraceTicks, nextGradeStep;
        private FieldNotes.Point overlook;
        private Skill returnTrip;
        private boolean returned;
        private int nextReturn, returnFailures;
        private int retreats;
        private int relievedBy = -1;
        private SiteSurvey survey = new SiteSurvey(layout, neighborhood, siteNotes);
        private boolean exhausted;
        private BaseSupplies supplies;
        private FrameWork framing;
        private int nextFrame;
        private BuildRow build;
        private HouseWork preparation;
        private BuildLayout early;
        private int supplyRestarts;
        private JobSteps arrival;
        private HousePalette palette;
        private List<CraftPlan.Stack> reported = List.of();
        private HouseWork roof;
        private LadderAccess access;
        private GalleryAccess galleryAccess;
        private Skill recoverRungs;
        private Skill preparationTrip;
        private Skill timberRun;
        private Gather shortTrip;
        private int nextTrip = 100;
        private int nextRun;
        private boolean preparedTrip;
        private VerandaLights lighting;
        private int ticks;
        private int progressAt;
        private int lastProgress = -1;
        private boolean ready;
        private int suppliedAt;
        private boolean done;
        private boolean deferLoss;
        private boolean parallel;
        private String cause;
        // One failed step pauses this worker and restarts that step on the same site instead of
        // halting the whole project (live 2026-12-19: a short UNREACHABLE walk and a hillside
        // cut each stopped a house). Only repeated failures without a new receipt halt.
        private int setbacks;
        private int setbackProgress = -1;
        private int resumeAt;
        private boolean rebuilt;
        private SiteExit indoors;
        private boolean lookedOut;
        private LightLoad unloading;
        private boolean unloaded;
        private GalleryAccess rungs;
        private boolean strandedAbove;

        private boolean resumedOrDisplaced() { return resumedSite || rebuilt; }

        /** Ladders needed to get back onto walls that already carry the first corner post of this side. */
        private int ladders(int side) {
            return frame == null && !layout.local().tower() && !layout.upper(side).isEmpty() && cornerStarted(side)
                    && layout.upper(side).stream().anyMatch(b -> built(b) == null) ? 3 : 0;
        }

        private boolean cornerStarted(int side) {
            return layout.lower(layout.columns(side).getLast(), java.util.Set.of()).stream()
                    .anyMatch(b -> b.z() == 0 && b.y() == 0 && built(b) != null);
        }

        private boolean aloft(EntityPlayerMPFake player) {
            return player.getY() > origin.getY() + 2.4 && player.getX() > origin.getX() - 1 && player.getZ() > origin.getZ() - 1
                    && player.getX() < origin.getX() + layout.plan().width() + 1
                    && player.getZ() < origin.getZ() + layout.plan().depth() + 1;
        }

        /**
         * The roof is reached by raising the last corner post underfoot. Once that post stands and its builder is on
         * the ground again, after a fight, a fall or a new shift, the only way up is a ladder against it.
         */
        private boolean stepsGone(EntityPlayerMPFake player, int side) {
            if (galleryAccess != null) return !galleryAccess.done();
            // While the last column is still going up, its builder rises with it and needs no ladder.
            if (currentColumn == columns.size() - 1 && build != null && !build.done()) return false;
            return rebuilt && player.onGround() && currentColumn >= columns.size() - 1 && !aloft(player) && ladders(side) > 0;
        }

        // A kit belongs to the departing player. Don't count it toward the
        // shared start while the replacement is still on the way.
        private void releaseKit() {
            if (!ready || relievedBy >= 0 || retained(index) || paidEntrance != null && index == 0 && coverage < 0) return;
            if (phase == Phase.SUPPLY) supplied--;
            ready = false;
            if (index == firstRoofer) firstRoofer = 0;
        }

        private boolean provisioning() {
            // Refill just the vacant slot. Other builders can keep laying blocks.
            return phase == Phase.SUPPLY || phase == Phase.BUILD && !ready && returning == null && relievedBy < 0;
        }

        /** Begin the current building step again from the ground, once the way back to it is lost. */
        @Override public boolean displaced(EntityPlayerMPFake player) {
            if (!active() || frame != null || returning != null || !layout.house() || !player.onGround()) return false;
            if (provisioning() && !ready && supplies != null && early == null)
                return setback(player, "lost the way back to work", () -> {
                    supplies.stop(player);
                    supplies = null;
                    supplyTicks = 0;
                }) == Outcome.RUNNING;
            if (phase != Phase.BUILD) return false;
            return setback(player, "lost the way back to work", () -> {
                for (var step : new JobSteps[]{preparation, build, roof, galleryAccess})
                    if (step != null && !step.done()) step.stop(player);
                if (preparation != null && !preparation.done()) preparation = null;
                build = null;
                roof = null;
                dropRungs();
                rebuilt = true;
            }) == Outcome.RUNNING;
        }

        private void dropRungs() {
            if (galleryAccess == null || frame != null) return;
            rungs = galleryAccess;
            galleryAccess = null;
            recoverRungs = null;
        }

        Worker(int index) {
            this.index = index;
            var previous = members[index];
            this.columns = new ArrayList<>(previous == null ? layout.columns(index) : previous.columns);
            rebuilt = resumedSite || previous != null && !placed.isEmpty();
            if (previous != null) {
                coverage = previous.coverage;
                extraPlanks = previous.extraPlanks;
                relievedBy = previous.relievedBy;
                if (relievedBy >= 0) ready = true;
                if (coverage >= 0 && previous.early != null) early = layout;
            }
            if (returning != null) arrival = returning.arrive(tasks, index);
            if (retained(index)) {
                ready = true;
                currentColumn = columns.size();
            }
            if (paidEntrance != null && index == 0 && coverage < 0) {
                ready = true;
                early = layout;
                currentColumn = columns.size();
                arrival = paidEntrance.check(tasks);
            }
        }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (!active()) return fail("project halted");
            if (lostDuringRoof && index != firstRoofer && yieldForRetreat(player)) return Outcome.SUCCESS;
            int deadline = layout.local().galleries() ? 56000
                    : layout.house() ? Math.max(10000, blueprint.blocks().size() * 180) : 10000;
            ++ticks;
            // Time spent gathering does not expire paid work as the last wall goes up.
            // Only a real pickup, completed kit or verified placement extends the shift.
            int progress = reports.supplyRevision() + supplied + placed.size() + (grade == null ? 0 : grade.graded());
            if (progress != lastProgress) {
                lastProgress = progress;
                progressAt = ticks;
            }
            // Another crew takes over a house, so this one need not wait out most of an hour for its last log.
            int quiet = layout.house() ? Math.min(QUIET, deadline) : deadline;
            if (phase == Phase.SUPPLY && ticks - progressAt > quiet && awaitingTimber())
                quiet = Math.max(quiet, 12000);
            if (ticks - progressAt > quiet || ticks > 3 * deadline)
                return fail((phase == Phase.SUPPLY ? "timed out gathering materials." + shortages()
                        : "timed out during " + phase.name().toLowerCase(Locale.ROOT) + "."));
            if (ticks < resumeAt) return Outcome.RUNNING;
            // A builder called while up on a tree climbs down first. No route leads out of a crown.
            if (!grounded && player.onGround()) {
                grounded = true;
                if (TreeDescent.stranded(player)) descent = new TreeDescent(tasks.claims());
            }
            if (descent != null) {
                if (descent.tick(player) == Outcome.RUNNING) return Outcome.RUNNING;
                descent.stop(player);
                descent = null;
                return Outcome.RUNNING;
            }
            // Whoever is shut in behind the finished door leaves by it before walking anywhere.
            if (indoors == null && !lookedOut && player.onGround() && layout.house() && resumedOrDisplaced()) {
                lookedOut = true;
                indoors = SiteExit.plan(player, journal.latest(), tasks.claims());
            }
            if (indoors != null) {
                if (indoors.tick(player) == Outcome.RUNNING) return Outcome.RUNNING;
                indoors.stop(player);
                indoors = null;
                return Outcome.RUNNING;
            }
            if (paidEntrance != null && arrival != null) {
                if (!arrival.done()) return progress(arrival.tick(player));
                arrival.stop(player);
                arrival = null;
                if (layout.local().galleries()) reports.openYard();
                if (!paidEntrance.temporary().isEmpty()) {
                    checkpoint();
                    Olympus.LOG.info("event=ceiling_raised panels={} retained={}", paidEntrance.temporary().size(), placed.size());
                }
            }
            if (returnTrip instanceof ForestReturn || returnTrip instanceof LoadedReturn) return waitForCrew(player);
            if (shortTrip != null) {
                // Let a feller collect the last drop even if a wing finished its kit in the meantime.
                if (phase == Phase.SUPPLY || !shortTrip.canReceiveWood()) {
                    var outcome = shortTrip.tick(player);
                    if (outcome == Outcome.RUNNING) return outcome;
                    if (shortTrip.collected() > 0) {
                        reports.pickup(index, player.blockPosition());
                        Olympus.LOG.info("event=gallery_timber_collected agent={} logs={}", crew.get(index).alias(), shortTrip.collected());
                    }
                }
                shortTrip.stop(player);
                shortTrip = null;
                if (relievedBy >= 0) returned = false;
                nextTrip = ticks + 240;
                return Outcome.RUNNING;
            }
            // Two surveyors may walk toward a known clearing. Keep the third
            // searching locally. A stale hint or unreachable lead is harmless.
            if (meeting == null && terrace != null && !checkedTerrace && index < 2 && phase == Phase.SURVEY && review == null) {
                if (terraceTicks == 0 && approach != null) {
                    approach.stop(player);
                    approach = null;
                }
                if (!terrace.ready(server.getTickCount())) return Outcome.RUNNING;
                if (terraceTicks == 0) overlook = terrace.lookout(index);
                var lead = overlook;
                var target = lead == null ? null : new BlockPos(lead.x(),lead.y(),lead.z());
                if (target != null && player.blockPosition().distSqr(target) <= 56*56 && ++terraceTicks <= 840) {
                    if (approach == null) {
                        Olympus.LOG.info("event=terrace_lead agent={} center={}",crew.get(index).alias(),target.toShortString());
                        // An adjacent block can be below the lip and lose
                        // sight of the rest of the chosen terrace.
                        approach = new Walk(target, 0.85).surveyTrip(player.blockPosition());
                    }
                    if (approach.tick(player) == Outcome.RUNNING) return Outcome.RUNNING;
                }
                checkedTerrace = true;
                if (target != null) {
                    boolean nearby = player.blockPosition().distSqr(target) <= 8 * 8;
                    Olympus.LOG.info("event=terrace_arrival agent={} at={} nearby={} ticks={}",
                            crew.get(index).alias(), player.blockPosition().toShortString(), nearby, terraceTicks);
                    if (nearby) survey.prioritize(terrace);
                }
            }
            if (startOver) {
                startOver = exhausted = false;
                if (approach != null) approach.stop(player);
                approach = null;
                if (preparationTrip != null) preparationTrip.stop(player);
                preparationTrip = null;
                preparedTrip = false;
                survey.stop(player);
                cancelReview(index);
                survey = new SiteSurvey(layout, neighborhood, siteNotes);
                ticks = 0;
                return Outcome.RUNNING;
            }
            if (meeting != null) {
                if (ticks > 2400) return fail("crew could not reach the meeting point");
                if (together()) {
                    Olympus.LOG.info("event=crew_assembled at={} ticks={}", meeting.toShortString(), ticks);
                    // Preserve the foreman's survey head start after time spent walking in.
                    for (var worker : members) worker.ticks = 0;
                    meeting = null;
                    return Outcome.RUNNING;
                }
                if (approach == null) approach = new Walk(meeting, neighborhood.focused() ? 5 : 8)
                        .surveyTrip(player.blockPosition());
                var arrival = approach.tick(player);
                if (arrival == Outcome.RUNNING) return Outcome.RUNNING;
                approach.stop(player);
                approach = null;
                return arrival == Outcome.FAILED ? fail("no safe route to the crew") : Outcome.RUNNING;
            }
            if (approach != null) {
                approach.stop(player);
                approach = null;
            }
            if (phase == Phase.SURVEY) {
                if (review != null && review.worker != index) {
                    survey.stop(player);
                    return Outcome.RUNNING;
                }
                if (ticks < 25 * index) return Outcome.RUNNING;
                if (exhausted) {
                    // A teammate in recovery does not tick their survey. Release the waiting
                    // crew only after nobody has examined a site for a full minute. A pending
                    // review above and every phase with real work already paid for are exempt.
                    if (server.getTickCount() - lastSiteCheck >= 1200)
                        return fail("survey paused for a minute with no active scout");
                    return Outcome.RUNNING;
                }
                if (review != null && !survey.stillHere(player)) {
                    cancelReview(index);
                    survey = new SiteSurvey(layout, neighborhood, siteNotes);
                }
                if (review != null && !review.ready()) return Outcome.RUNNING;
                lastSiteCheck = server.getTickCount();
                var result = review == null ? survey.tick(player) : Outcome.SUCCESS;
                if (result == Outcome.FAILED) {
                    exhausted = true;
                    survey.stop(player);
                    if (layout.local().galleries()) Olympus.LOG.info("event=survey_exhausted agent={} detail={}",
                            crew.get(index).alias(), survey.detail());
                    if (++exhaustedSurveys == crew.size()) return fail(survey.detail());
                    return Outcome.RUNNING;
                }
                if (result == Outcome.SUCCESS && neighborhood.taken(survey.origin().getX(), survey.origin().getZ(),
                        survey.plan().width(), survey.plan().depth())) {
                    // Another crew marked out this ground while we were still comparing it.
                    survey.stop(player);
                    cancelReview(index);
                    survey = new SiteSurvey(layout, neighborhood, siteNotes);
                    Olympus.LOG.info("event=site_taken agent={}", crew.get(index).alias());
                    return Outcome.RUNNING;
                }
                if (result == Outcome.SUCCESS) {
                    if (review == null && layout.house() && !layout.exact()
                            && reviewAttempts < (designScope == SiteReview.Scope.COMMISSION ? 1 : 2)) {
                        survey.stop(player);
                        // A survey can finish while the controller is still connecting. Give automatic
                        // homes a short grace period, and one new survey if the first scout was displaced.
                        if (designScope != SiteReview.Scope.COMMISSION && controller != null && !controller.ready()) {
                            if (reviewDeadline == 0) reviewDeadline = server.getTickCount() + 60;
                            if (server.getTickCount() < reviewDeadline) return Outcome.RUNNING;
                        }
                        reviewAttempts++;
                        review = SiteReview.begin(controller, crew.get(index), player, index, survey, name, designScope, live, portalOffer);
                        if (review != null) return Outcome.RUNNING;
                    }
                    if (review != null) {
                        name = review.resolve(survey, name);
                        choosePortal(review.portal());
                        review = null;
                    } else choosePortal(null);
                    asked = blueprint;
                    askedLayout = layout;
                    origin = survey.origin();
                    terrain = survey.decision();
                    if (layout.house()) {
                        blueprint = survey.plan();
                        // Keep the surveyed cells intact, including the selected window and roof treatments.
                        priceLayout();
                        if (studio && !layout.exact()) floor = new StudioFloor(tasks.claims(), layout, origin, name);
                    }
                    survey.stop(player);
                    tasks.claims().reserveYard(BaseProject.this, origin, blueprint);
                    if (survey.changes().isEmpty()) {
                        phase = Phase.SUPPLY;
                        if (layout.house()) checkpoint();
                    }
                    else {
                        grade = new Grade(tasks, survey.changes());
                        grader = index;
                        phase = Phase.GRADE;
                    }
                    reports.site(index, origin, terrain);
                    if (layout.house()) Olympus.LOG.info("event=survey_reports reused={}", siteNotes.borrowed());
                    var option = terrain.choice();
                    Olympus.LOG.info("event=site origin={} workers={} method={} facing={} surveyed={} feasible={} cuts={} fills={} supports={} shift={}",
                            origin.toShortString(), crew.size(), option.method(), terrain.facing(), terrain.compared(),
                            terrain.feasible(), option.cuts(), option.fills(), option.supports(), terrain.shift());
                }
                return Outcome.RUNNING;
            }
            if (phase == Phase.GRADE) {
                survey.stop(player);
                if (index != grader) {
                    // No construction, station placement or terrain edits on the plot
                    // before handover. Helpers can collect their own share of timber.
                    if (!preparedTrip && player.onGround() && layout.house() && !layout.exact()
                            && terrain.choice().cuts() >= 8) {
                        preparedTrip = true;
                        preparationTrip = grade.helper(player, layout, origin, index);
                    }
                    if (preparationTrip == null && player.onGround() && ticks >= nextGradeStep) {
                        nextGradeStep = ticks + 40;
                        preparationTrip = grade.stepClear(player, layout, origin, index);
                    }
                    if (preparationTrip != null) advanceTrip(player);
                    return Outcome.RUNNING;
                }
                var result = grade.tick(player);
                if (result == Outcome.FAILED) {
                    return setback(player, grade.detail(), () -> {
                        grade.stop(player);
                        grade = grade.again();
                    });
                }
                if (result == Outcome.SUCCESS) {
                    grade.stop(player);
                    grade = null;
                    reports.graded(index, origin);
                    phase = Phase.SUPPLY;
                    if (layout.house()) checkpoint();
                }
                return Outcome.RUNNING;
            }
            if (provisioning()) {
                if (preparationTrip != null) {
                    // Don't leave a paid drop behind to start the normal inventory count.
                    if (preparationTrip instanceof Gather gather && !gather.availableForCrew()) {
                        advanceTrip(player);
                        return Outcome.RUNNING;
                    }
                    preparationTrip.stop(player);
                    preparationTrip = null;
                }
                if (index > 0 && firstRoofer == index) return buildShift(player, early);
                // A funded carpenter can pay for the first bays while the other is out felling.
                // Recount the remainder afterwards, preserving the verified entrance and the active order.
                if (ready && index > 0 && frame != null && !reassigned && members[0].arrival == null
                        && ticks >= nextFrame && reports.yardFree() && player.onGround() && !player.isInLiquid()
                        && otherWingShort()) {
                    if (frame.next(index, MenuActions.inventory(player), true) == null) nextFrame = ticks + 40;
                    else {
                        supplies.stop(player);
                        supplies = null;
                        supplied--;
                        ready = false;
                    }
                }
                if (ready) {
                    if (canFrameCottage()) {
                        if (early == null) {
                            early = layout.revised(layout.stonework(supplies.stone()));
                            Olympus.LOG.info("event=cottage_framing agent={} side={} receipts={}",
                                    crew.get(index).alias(), index, placed.size());
                        }
                        // Keep the outer climb and both slopes for the coordinated build phase.
                        return progress(buildShift(player, early));
                    }
                    if (index > 0 && firstRoofer == 0 && frame != null && !reassigned && members[0].arrival == null
                            && ticks - suppliedAt >= 180 && ticks % 20 == 0 && reports.yardFree()
                            && supplies.stone().isEmpty() && requestedRoof == null && !frame.climb(3 - index) && player.onGround()
                            && !player.isInLiquid() && !player.isOnFire() && player.getHealth() >= 9
                            && player.getFoodData().getFoodLevel() > 6 && !members[3 - index].ready
                            && GalleryWing.framed(layout, frame, index) && reports.bookYard(index)) {
                        // Commit this slope to the timber already paid for. Defer unpaid veranda
                        // torches to the foreman and leave the other carpenter free to gather.
                        firstRoofer = index;
                        early = layout.revised(layout.plan().litColumns(lampColumns));
                        Olympus.LOG.info("event=gallery_early_roof agent={} side={} receipts={}",
                                crew.get(index).alias(), index, placed.size());
                        return buildShift(player, early);
                    }
                    // The returner has already paid for the entrance. Put the first furnished
                    // wing to work while the other carpenter is still out gathering timber.
                    if (firstWingReady()) {
                        if (early == null) {
                            early = layout.revised(layout.stonework(supplies.stone()));
                            Olympus.LOG.info("event=early_wing agent={} supplied={}", crew.get(index).alias(), supplied);
                        }
                        // A finished roofer has no reason to return to the last ladder after an attack.
                        return buildShift(player, early);
                    }
                    if (index == 0 && currentColumn == columns.size() && frame == null && early != null
                            && !reassigned && !layout.exact() && requestedRoof == null && layout.local().raised()
                            && BayHouse.dimensions(layout.local().width(), layout.local().depth())
                            && placed.size() == 5 && placed.stream().anyMatch(b -> b.role() == Blueprint.Role.LIGHT)) {
                        var strip = layout.lower(layout.center(), java.util.Set.of()).stream().map(layout::world)
                                .collect(java.util.stream.Collectors.toUnmodifiableSet());
                        if (strip.size() == 5) frame = new GalleryFrame(layout, strip);
                    }
                    // A relieved wall builder has no section to reserve materials for.
                    // After returning to the yard they can supply the replacement carpenter.
                    // Do not spend a wing's kit or leave in the middle of an assigned column.
                    boolean canSupply = relievedBy >= 0 && returned
                            || index == 0 && coverage < 0 && currentColumn == columns.size();
                    if (canSupply
                            && layout.house() && !layout.exact() && !layout.local().tower()
                            && requestedRoof == null && ticks >= nextRun) {
                        if (timberRun == null) timberRun = reports.wood.offerFromYard(player, () -> phase == Phase.SUPPLY,
                                origin, recipient -> shouldShare(player, recipient));
                        if (timberRun == null) {
                            nextRun = ticks + 10;
                            if ((frame != null || relievedBy >= 0) && ticks >= nextTrip && player.getHealth() >= 12
                                    && player.getFoodData().getFoodLevel() >= 10 && player.onGround()
                                    && !player.isInLiquid() && !player.isOnFire()
                                    && MenuActions.inventory(player).stream().filter(s -> s.count() == 0).count() >= 3) {
                                for (var w : members) {
                                    if (w.ready || w.index == 0 && relievedBy < 0) continue;
                                    // A paid section temporarily replaces that worker's timber request.
                                    if (w.framing != null ? w.framing.logsMissing() < 16
                                            : w.supplies == null || w.supplies.logsMissing() < 16) continue;
                                    String wood = w.framing != null ? w.framing.missingSpecies() : w.supplies.missingSpecies();
                                    if (WoodPool.rank(player, wood) != 0 || relievedBy >= 0 && wood == null) continue;
                                    shortTrip = new Gather(tasks.claims(), 6, null, 40).forCrew().ofWood(wood);
                                    Olympus.LOG.info("event=gallery_timber agent={} requested=6 species={}",
                                            crew.get(index).alias(), wood == null ? "any" : wood);
                                    return Outcome.RUNNING;
                                }
                            }
                        } else {
                            if (timberRun.tick(player) != Outcome.RUNNING) endTimberRun(player);
                            return Outcome.RUNNING;
                        }
                    }
                    // Only the central strip and its supporting feet belong to the foreman. Its palette
                    // is already paid for and does not depend on the wings' optional roof materials.
                    if (index != 0 || !layout.house() || layout.exact() || coverage >= 0 || requestedRoof != null
                            || currentColumn == columns.size()) return waitForCrew(player);
                    if (early == null) {
                        var strip = layout.stonework(supplies.stone());
                        if (layout.local().galleries()) strip = strip.litColumns(lampColumns);
                        early = layout.revised(strip);
                    }
                    return progress(buildShift(player, early));
                }
                endReturnTrip(player);
                if (framing != null) {
                    var result = framing.tick(player);
                    if (result == Outcome.FAILED) return fail(framing.detail());
                    if (result == Outcome.SUCCESS) {
                        framing.stop(player);
                        framing = null;
                        reports.leaveYard(index);
                        supplyTicks = 0;
                        supplyRestarts = 0;
                        nextFrame = ticks + 1;
                        Olympus.LOG.info("event=gallery_framed agent={} receipts={}", crew.get(index).alias(), placed.size());
                    }
                    return Outcome.RUNNING;
                }
                if (phase == Phase.SUPPLY && frame != null && index != 0 && !reassigned && members[0].arrival == null
                        && reports.yardFree() && player.onGround() && player.getHealth() > 6 && !player.isInLiquid()
                        && ticks >= nextFrame && (supplies == null || supplies.canFrame())) {
                    nextFrame = ticks + 40;
                    var section = frame.next(index, MenuActions.inventory(player), otherWingShort(), masonry);
                    if (section != null) {
                        if (supplies != null) supplies.stop(player);
                        supplies = null;
                        reports.bookYard(index);
                        framing = new FrameWork(tasks, layout, origin, frame, section, this::placedBlock);
                        Olympus.LOG.info("event=gallery_framing agent={} column={} cells={}",
                                crew.get(index).alias(), section.column(), section.cells().size());
                        return Outcome.RUNNING;
                    }
                }
                if (supplies == null) {
                    survey.stop(player);
                    if (!player.onGround()) return Outcome.RUNNING;
                    if (!unloaded && layout.house()) {
                        if (unloading == null) {
                            var needed = new java.util.HashSet<>(blueprint.materials().keySet());
                            if (requestedRoof != null) needed.add(requestedRoof);
                            unloading = new LightLoad(needed);
                        }
                        if (unloading.tick(player) == Outcome.RUNNING) return Outcome.RUNNING;
                        unloading = null;
                        unloaded = true;
                    }
                    supplies = coverage >= 0 && early != null
                            ? new BaseSupplies(tasks, origin, layout, coverage, reports, 0, -1, requestedRoof)
                            : new BaseSupplies(tasks, origin, layout, index, reports, extraPlanks, coverage, requestedRoof);
                    supplies.frame(frame);
                    if (sandHouse) supplies.assist(sandCrew, () -> !scouts.isEmpty());
                    else if (layout.house()) supplies.assist(null, () -> distantHands.contains(index));
                    if (rebuilt && frame == null) supplies.remaining(b -> built(b) == null, ladders(coverage < 0 ? index : coverage));
                    if (studio) supplies.masonry(masonry);
                    if (index == 0 && floor != null && !floor.done()) supplies.floor(floor.size());
                }
                ++supplyTicks;
                var result = supplies.tick(player);
                if (result != Outcome.SUCCESS) {
                    if (result == Outcome.FAILED && supplies.seekingWood() && layout.house()
                            && supplyRestarts++ < 4) {
                        supplies.stop(player);
                        supplies = null;
                        supplyTicks = 0;
                        return Outcome.RUNNING;
                    }
                    if (phase == Phase.SUPPLY && supplies.seekingWood() && !supplies.ranging() && !distantHands.contains(index)
                            && (result == Outcome.FAILED || supplyTicks > 1350 && emptyWood(player))
                            && reassign(player)) return Outcome.RUNNING;
                    if (result == Outcome.FAILED && supplies.seekingWood() && layout.house()
                            && !layout.local().tower() && index > 0 && !reassigned
                            && (!members[0].ready || members[0].startedStrip())
                            && ++supportWait <= supportBudget()) return Outcome.RUNNING;
                    // One failed supply step, a workbench with no clear spot for example, is retried
                    // after a pause from a fresh supply plan instead of halting the house.
                    if (result == Outcome.FAILED) return setback(player, supplies.detail(), () -> {
                        supplies.stop(player);
                        supplies = null;
                        unloaded = false;
                        supplyTicks = 0;
                    });
                    return result;
                }
                // Finish checking out any borrowed column before pricing the final kit.
                if (framer != null) return Outcome.RUNNING;
                if (layout.exact()) {
                    var stock = new java.util.HashMap<String, Integer>();
                    MenuActions.inventory(player).forEach(stack -> stock.merge(stack.id(), stack.count(), Integer::sum));
                    for (var need : layout.cost(index, b -> !rebuilt || built(b) == null).entrySet()) {
                        int missing = need.getValue() - stock.getOrDefault(need.getKey(), 0);
                        if (missing > 0) return fail("exact plan needs " + missing + " more " + need.getKey());
                    }
                }
                if (phase == Phase.BUILD) {
                    ready = true;
                    suppliedAt = ticks;
                    Olympus.LOG.info("event=replacement_kit agent={} side={} receipts={}", crew.get(index).alias(), index, placed.size());
                    return Outcome.RUNNING;
                }
                if (index == 0 && coverage < 0) {
                    doorWood = supplies.wood();
                    lit = supplies.lit();
                }
                if (layout.local().galleries()) {
                    int torches = player.getInventory().countItem(net.minecraft.world.item.Items.TORCH);
                    for (var b : layout.local().blocks()) {
                        // A second kit for a reassigned wing may still list the center
                        // column. The torch already on its floor is no longer in the bag.
                        if (b.role() == Blueprint.Role.LIGHT && columns.contains(b.x()) && torches > 0
                                && !placed.contains(layout.world(b))) {
                            lampColumns.add(b.x());
                            torches--;
                        }
                    }
                    if (index == 0) spareTorches = torches;
                }
                if (layout.local().galleries() && index != 0)
                    reported = List.copyOf(MenuActions.inventory(player));
                ready = true;
                suppliedAt = ticks;
                if (resumedSite) {
                    var owed = layout.cost(coverage >= 0 && early != null ? coverage : index, b -> built(b) == null);
                    var held = GalleryRoof.counts(MenuActions.inventory(player));
                    Olympus.LOG.info("event=return_kit agent={} side={} owed={} held={}", crew.get(index).alias(), coverage < 0 ? index : coverage,
                            new java.util.TreeMap<>(owed), new java.util.TreeMap<>(held));
                }
                if (++supplied == 3) {
                    if (layout.house() && !layout.exact()) {
                        for (var b : layout.local().blocks()) {
                            if (b.role() == Blueprint.Role.LIGHT && b.z() == 0 && spareTorches > 0 && lampColumns.add(b.x())) {
                                foremanLamps.add(b.x());
                                spareTorches--;
                            }
                        }
                        var stone = new java.util.HashMap<Blueprint.Block, String>();
                        for (var member : members) {
                            if (member.index == 0 && paidEntrance != null && member.coverage < 0) continue;
                            if (member.index > 0 && (member.index == finishedGalleryWing
                                    || paidEntrance != null && paidEntrance.westComplete() && member.index == 1)) continue;
                            if (member.relievedBy < 0) stone.putAll(member.supplies.stone());
                        }
                        if (!studio && layout.local().galleries() && (requestedRoof != null || masonry.isEmpty())
                                && !reassigned && firstRoofer == 0 && (frame == null || !frame.climb(1) && !frame.climb(2))) {
                            var tiles = requestedRoof == null
                                    ? GalleryRoof.choose(layout, stone, members[1].reported, members[2].reported)
                                    : GalleryRoof.intent(layout, requestedRoof, true);
                            if (requestedRoof != null) {
                                for (int i = 1; i <= 2; i++) {
                                    int owed = GalleryRoof.shortage(tiles, layout.columns(i), members[i].reported, requestedRoof);
                                    if (owed > 0) return fail("roof requires " + owed + " more " + requestedRoof);
                                }
                            }
                            if (!tiles.isEmpty()) {
                                stone.putAll(tiles);
                                Olympus.LOG.info("event=gallery_roof tiles={} materials={}", tiles.size(),
                                        new java.util.TreeSet<>(tiles.values()));
                            }
                        }
                        blueprint = layout.stonework(stone);
                        if (layout.local().galleries()) {
                            blueprint = blueprint.litColumns(lampColumns);
                            lit = !lampColumns.isEmpty();
                        }
                        layout = layout.revised(blueprint);
                    }
                    if (!layout.exact() && !layout.house()) {
                        blueprint = Blueprint.starter(doorWood, lit);
                        layout = new BuildLayout(blueprint, false);
                    }
                    reports.ready(index, lit);
                    phase = Phase.BUILD;
                    checkpoint();
                }
                return Outcome.RUNNING;
            }
            endTimberRun(player);
            return buildShift(player, index > 0 && firstRoofer == index ? early : layout);
        }

        private boolean shouldShare(EntityPlayerMPFake foreman, EntityPlayerMPFake recipient) {
            if (paidEntrance != null || reassigned || !emptyWood(recipient)) return true;
            // With an empty-handed partner and a complete spare kit, keep it together
            // for reassign() instead of paying to carry it in instalments.
            for (int side = 1; side <= 2; ++side) {
                if (crew.get(side).id().equals(recipient.getUUID())) {
                    return layout.reserve(layout.cost(side), MenuActions.inventory(foreman), false).logs() > 0;
                }
            }
            return false;
        }

        private void endTimberRun(EntityPlayerMPFake player) {
            if (timberRun == null) return;
            timberRun.stop(player);
            timberRun = null;
            nextRun = ticks + 40;
        }

        private boolean otherWingShort() {
            Worker other = members[3 - index];
            return !other.ready && other.supplies != null && other.supplies.logsMissing() >= 12;
        }

        private boolean canFrameCottage() {
            if (index == 0 || !ready || phase != Phase.SUPPLY || currentColumn >= columns.size() - 1
                    || paidEntrance != null || returning != null || layout.exact() || reassigned
                    || !layout.local().raised() || layout.local().width() != 7 || layout.local().depth() != 7
                    || layout.local().tower()) return false;
            Worker center = members[0];
            // Cottages have no shared gallery outfitting yard. The finished center strip
            // establishes that the workbench, supports and door approach are clear.
            return center.ready && center.currentColumn == center.columns.size() && center.coverage < 0
                    && !members[3 - index].ready;
        }

        private boolean firstWingReady() {
            return paidEntrance != null && !layout.local().galleries()
                    && index == 1 && ready && !reassigned && phase == Phase.SUPPLY
                    && members[0].arrival == null && members[0].coverage < 0;
        }

        private boolean startedStrip() {
            return early != null && currentColumn < columns.size();
        }

        /** The east wall has its own aisle once the west carpenter leaves the bench
         * and installs the jamb over the entrance. Raised galleries have separate
         * exterior climbs and disjoint roof strips. Small roofs take turns. */
        private boolean concurrentWall(BuildLayout plan) {
            if (index != 2 || phase != Phase.BUILD || reassigned || returning != null || plan.exact()
                    || !plan.local().raised() || plan.local().tower() || firstRoofer == 2
                    || currentColumn >= columns.size() - 1 && !plan.local().galleries()) return false;
            var west = members[1];
            if (west.done || west.currentColumn == 0 || west.preparation == null || !west.preparation.done())
                return false;
            if (!parallel) {
                parallel = true;
                Olympus.LOG.info("event=parallel_walls west={} east={} receipts={}",
                        crew.get(1).alias(), crew.get(2).alias(), placed.size());
            }
            return true;
        }

        private Outcome buildShift(EntityPlayerMPFake player, BuildLayout layout) {
            if ((index > 0 || coverage >= 0) && firstRoofer != 0) {
                // The foreman covering a departed carpenter also needs an exclusive roof approach.
                if (index != firstRoofer && !members[firstRoofer].done && !concurrentWall(layout))
                    return waitForCrew(player);
            } else if (!firstWingReady() && !canFrameCottage()
                    && finished + (waitingForVerandas ? 1 : 0) < index && !concurrentWall(layout))
                return waitForCrew(player);
            endReturnTrip(player);
            if (index == 0 && waitingForVerandas) {
                if (finished < 2) return Outcome.RUNNING;
                if (lighting == null) lighting = new VerandaLights(tasks, layout, origin, foremanLamps, this::placedBlock);
                return lighting.tick(player);
            }
            if (relievedBy >= 0) return Outcome.SUCCESS;
            if (arrival != null) {
                if (!arrival.done()) return progress(arrival.tick(player));
                if (index == 0) return finishStructure();
                if (returning.finishedSides().contains(index)) return Outcome.SUCCESS;
            }
            if (paidEntrance != null && index == 0 && coverage < 0) return finishStructure();
            if (layout.house()) {
                var kit = returning == null ? supplies.timber() : returning.kits().get(index);
                if (preparation == null) {
                    preparation = new HouseWork(tasks, layout, origin, this::placedBlock,
                            coverage >= 0 && early != null ? coverage : index, kit, false);
                    if (rebuilt) preparation.skipPlaced(placed);
                }
                if (!preparation.done()) {
                    var state = preparation.tick(player);
                    if (state != Outcome.FAILED) return Outcome.RUNNING;
                    // A wall or fitting step that failed is planned again from the receipts.
                    return setback(player, preparation.detail(), () -> {
                        preparation.stop(player);
                        preparation = null;
                        rebuilt = true;
                    });
                }
                if (index == 0 && floor != null && !floor.done()) {
                    if (floor.tick(player) != Outcome.FAILED) return Outcome.RUNNING;
                    return setback(player, floor.detail(), () -> {
                        floor.stop(player);
                        floor = new StudioFloor(tasks.claims(), layout, origin, name);
                    });
                }
                if (palette == null) {
                    palette = layout.exact() || layout.lockedWood() ? HousePalette.PLAIN
                            : HousePalette.plan(layout.local(), columns, MenuActions.inventory(player));
                }
                // Enter through the unfinished side, climb the new ladder, roof the lookout, then close that wall.
                if (layout.local().tower() && index == 2 && currentColumn == columns.size() - 1) {
                    if (access == null) access = new LadderAccess(tasks, layout, origin, this::placedBlock);
                    if (!access.done()) return progress(access.tick(player));
                    if (roof == null) roof = new HouseWork(tasks, layout, origin, this::placedBlock,
                            index, supplies.timber(), true);
                    if (!roof.done()) return progress(roof.tick(player));
                }
                int side = coverage < 0 ? index : coverage;
                if (currentColumn == columns.size() - 1 && frame != null && frame.climb(side)) {
                    if (galleryAccess == null) galleryAccess = new GalleryAccess(tasks, layout, frame, origin, side, this::placedBlock);
                    if (!galleryAccess.done()) return progress(galleryAccess.tick(player));
                    currentColumn++;
                }
                if (returning == null && stepsGone(player, side)) {
                    if (galleryAccess == null) galleryAccess = new GalleryAccess(tasks, layout, BaseProject.this::built,
                            origin, side, this::placedBlock, rungs);
                    var climb = galleryAccess.tick(player);
                    if (climb == Outcome.FAILED) return setback(player, galleryAccess.detail(), () -> {
                        galleryAccess.stop(player);
                        dropRungs();
                    });
                    if (climb == Outcome.SUCCESS) currentColumn = columns.size();
                    return Outcome.RUNNING;
                }
                if (currentColumn == columns.size()) {
                    if (index == 0 && coverage < 0) return finishStructure();
                    if (roof == null) {
                        roof = new HouseWork(tasks, layout, origin, this::placedBlock, side, kit, true);
                        if (rebuilt) roof.skipPlaced(placed);
                        if (galleryAccess != null && frame != null) roof.resumeGallery(frame, galleryAccess.exit());
                        else if (galleryAccess != null) roof.leaveBy(galleryAccess.exit());
                    }
                    var result = strandedAbove ? Outcome.SUCCESS : roof.tick(player);
                    if (result == Outcome.FAILED && roof.laid()) {
                        // Every tile is on. Whoever finds no way down now gets off later. The house does not wait for that.
                        Olympus.LOG.info("event=roof_way_down agent={} at={} detail=\"{}\"", crew.get(index).alias(),
                                player.blockPosition().toShortString(), roof.detail());
                        roof.stop(player);
                        strandedAbove = true;
                        result = Outcome.SUCCESS;
                    }
                    if (result == Outcome.FAILED && (galleryAccess == null || frame == null)) return setback(player, roof.detail(), () -> {
                        roof.stop(player);
                        roof = null;
                        dropRungs();
                        rebuilt = true;
                    });
                    if (result != Outcome.SUCCESS) return result;
                    if (galleryAccess != null) {
                        if (recoverRungs == null) recoverRungs = galleryAccess.collect();
                        var cleared = recoverRungs.tick(player);
                        if (cleared == Outcome.RUNNING) return cleared;
                        if (cleared == Outcome.FAILED)
                            Olympus.LOG.info("event=gallery_access_left detail={}", recoverRungs.detail());
                        recoverRungs.stop(player);
                    }
                    return finishStructure();
                }
            }
            if (build == null) {
                build = new BuildRow(tasks, origin, columns.get(currentColumn), layout, palette, this::placedBlock, foremanLamps);
                if (returning != null) build.skipReceipts(returning.receipts());
                if (frame != null) build.skipReceipts(frame.receipts());
                else if (paidEntrance != null) build.skipReceipts(paidEntrance.receipts());
                if (rebuilt) build.skipPlaced(placed);
            }
            var result = build.tick(player);
            if (result == Outcome.FAILED && layout.house()) {
                return setback(player, build.detail(), () -> {
                    build.stop(player);
                    build = null;
                    rebuilt = true;
                });
            }
            if (result != Outcome.SUCCESS || !layout.house() && currentColumn + 1 == columns.size()) return result;
            build.stop(player);
            build = null;
            currentColumn++;
            return Outcome.RUNNING;
        }

        // Long timber trips can leave helpers in the forest through nightfall. Follow the
        // surveyed rotation back to separate ends of the yard while the foreman works.
        private Outcome waitForCrew(EntityPlayerMPFake player) {
            if (index == 0 || returned || ticks < nextReturn) return Outcome.RUNNING;
            if (returnTrip == null) {
                int inset = layout.local().lodge() ? 1 : 0;
                // Keep the jump column and its approach open for the replacement carpenter.
                int aisle = relievedBy >= 0 ? -4 : layout.local().lodge() ? -3 : -2;
                var corner = SiteSurvey.at(origin, layout, index == 1 ? inset : layout.local().width() - 1 - inset, 0, aisle);
                // A grader can finish a fill standing inside the other carpenter's wall.
                // Being near the site is not enough if our hitbox still occupies a work cell.
                boolean inFrame = layout.house() && player.getBoundingBox().intersects(
                        origin.getX(), origin.getY() - 1, origin.getZ(),
                        origin.getX() + layout.plan().width(), origin.getY() + layout.local().surveyTop() + 1,
                        origin.getZ() + layout.plan().depth());
                if (!inFrame && player.blockPosition().distSqr(corner) <= (layout.local().lodge() ? 100 : 144)
                        && !CaveAscent.minePassage(player)) {
                    returned = true;
                    return Outcome.RUNNING;
                }
                returnTrip = ForestReturn.homeward(tasks, player, corner, layout.local().lodge() ? 1.25 : 0.32);
            }
            // If blocked, the normal approach to the workbench can still try another aisle.
            var result = returnTrip.tick(player);
            if (result != Outcome.RUNNING) {
                endReturnTrip(player);
                returned = result == Outcome.SUCCESS;
                if (!returned) {
                    nextReturn = ticks + Math.min(200, 20 * ++returnFailures);
                    Olympus.LOG.info("event=return_replan agent={} from={} attempt={}",
                            player.getScoreboardName(), player.blockPosition().toShortString(), returnFailures);
                }
            }
            return Outcome.RUNNING;
        }

        private void advanceTrip(EntityPlayerMPFake player) {
            if (preparationTrip.tick(player) == Outcome.RUNNING) return;
            preparationTrip.stop(player);
            preparationTrip = null;
        }

        private void endReturnTrip(EntityPlayerMPFake player) {
            if (returnTrip != null) returnTrip.stop(player);
            returnTrip = null;
        }

        @Override public boolean canResumeAway() {
            return phase == Phase.SURVEY || arrival != null && arrival.approachingYard()
                    || phase == Phase.SUPPLY && arrival == null && framing == null
                    && (supplies == null || supplies.seekingWood() || ready && build == null && roof == null
                    && (preparation == null || preparation.done()));
        }

        @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
            if (!active() || retreats >= 24 || player.containerMenu != player.inventoryMenu) return false;
            if (phase == Phase.SURVEY) {
                // No supplies have been spent. Discard the old viewpoint and let the others
                // keep looking while this worker evades a visible threat.
                if (approach != null) {
                    approach.stop(player);
                    approach = null;
                }
                survey.stop(player);
                cancelReview(index);
                if (!exhausted) survey = new SiteSurvey(layout, neighborhood, siteNotes);
                retreats++;
                return true;
            }
            endTimberRun(player);
            if (shortTrip != null && !shortTrip.yieldForRetreat(player)) return false;
            if (preparationTrip != null && !preparationTrip.yieldForRetreat(player)) return false;
            if (phase == Phase.GRADE && grader == index && grade != null && !grade.yieldForRetreat(player)) return false;
            if (provisioning() && !ready && supplies != null) {
                if (supplies.harvesting() && !supplies.ranging()) {
                    supplies.stop(player);
                    supplies = null;
                } else if (!supplies.yieldForRetreat(player)) return false;
            }
            if (recoverRungs != null && !recoverRungs.yieldForRetreat(player)) return false;
            for (var step : new JobSteps[]{framing, preparation, index == 0 ? floor : null, build, arrival,
                    roof, access, galleryAccess, lighting})
                if (step != null && !step.done() && !step.yieldForRetreat(player)) return false;
            if ((returnTrip instanceof ForestReturn || returnTrip instanceof LoadedReturn)
                    && !returnTrip.yieldForRetreat(player)) return false;
            endReturnTrip(player);
            returned = false;
            retreats++;
            return true;
        }

        private Outcome finishStructure() {
            if (index != 0 || foremanLamps.isEmpty()) return Outcome.SUCCESS;
            waitingForVerandas = true;
            return Outcome.RUNNING;
        }

        private void placedBlock(Blueprint.Block block) { verified(index, block); }

        private boolean emptyWood(EntityPlayerMPFake player) {
            return MenuActions.inventory(player).stream().noneMatch(stack -> stack.id().endsWith("_planks")
                    || stack.id().endsWith("_log"));
        }

        private Outcome progress(Outcome result) { return result == Outcome.FAILED ? result : Outcome.RUNNING; }

        private int supportBudget() { return layout.local().galleries() ? 1600 : 600; }

        /** The foreman can take on one pitched side after finishing the table. No items change hands. */
        private boolean reassign(EntityPlayerMPFake player) {
            if (framer != null) return false;
            if (requestedRoof != null || reassigned || index == 0 || layout.exact() || layout.local().tower()) return false;
            var other = members[layout.house() ? 0 : 3 - index];
            if (other.done || !other.ready || other.startedStrip() || other.timberRun != null || other.shortTrip != null || paidEntrance != null
                    && (other.arrival != null || index == 2 && members[1].early != null)) return false;
            if (other.early != null) {
                // The center has receipts. Prepare only the new wing and never lay the feet twice.
                other.preparation = null;
                other.palette = null;
            }
            supplies.stop(player);
            // The substitute owns the wall, not the trip home with this worker's timber.
            returned = false;
            relievedBy = other.index;
            reassigned = true;
            ready = true;
            // This worker stands down as the opposite supplier returns to work. The ready count is unchanged.
            other.ready = false;
            other.supplies = null;
            other.columns.addAll(columns);
            if (layout.house()) other.coverage = index;
            other.extraPlanks = layout.plankCount(index);
            reports.cover(other.index, index);
            Olympus.LOG.info("event=project_reassigned from={} to={} extraBoards={}", crew.get(index).alias(),
                    crew.get(other.index).alias(), other.extraPlanks);
            return true;
        }

        private Outcome setback(EntityPlayerMPFake player, String detail, Runnable restart) {
            if (!layout.house()) return fail(detail);
            // WorkYard already tried the front strip and parallel aisles.
            // Outside the hiring radius, save the receipts for a local crew
            // instead of sending the same distant carpenter out four more times.
            if (phase == Phase.BUILD && origin != null && owner == null && !placed.isEmpty()
                    && player.blockPosition().distSqr(origin) > 96 * 96 && GalleryRetry.blockedApproach(detail))
                return fail(detail);
            int progress = placed.size() + (grade == null ? 0 : grade.graded());
            if (progress != setbackProgress) {
                setbackProgress = progress;
                setbacks = 0;
            }
            if (++setbacks > RETRIES) return fail(detail);
            Olympus.LOG.info("event=project_retry agent={} attempt={} phase={} detail={}", crew.get(index).alias(),
                    setbacks, phase.name().toLowerCase(Locale.ROOT), detail);
            restart.run();
            resumeAt = ticks + 20 + 40 * setbacks;
            lookedOut = false;
            return Outcome.RUNNING;
        }

        private Outcome fail(String message) {
            cause = message;
            return Outcome.FAILED;
        }

        @Override public String skillName() { return relievedBy >= 0 ? "coordination" : "building"; }

        @Override public String detail() {
            if (cause != null) return cause;
            if (descent != null) return descent.detail();
            if (timberRun != null) return timberRun.detail();
            if (framing != null) return framing.detail();
            if (shortTrip != null) return "bringing timber for the wings · " + shortTrip.detail();
            if (meeting != null) return "meeting the construction crew at " + meeting.toShortString();
            if (preparationTrip != null) return "preparing the site · " + preparationTrip.detail();
            if (paidEntrance != null && arrival != null) return arrival.detail();
            if (grade != null) return index == grader ? grade.detail() : "keeping clear · " + grade.detail();
            if (returnTrip != null) return "returning to the work yard, " + returnTrip.detail();
            if (lighting != null) return lighting.detail();
            if (arrival != null && !arrival.done()) return arrival.detail();
            if (index == 0 && waitingForVerandas) return "waiting to light the verandas";
            if (relievedBy >= 0) return "wall reassigned to " + crew.get(relievedBy).alias();
            if (supportWait > 0 && supportWait <= supportBudget()) return "requesting help with "
                    + (supplies != null && supplies.logsMissing() > 0 ? supplies.shortage() : "timber");
            if (access != null && !access.done()) return access.detail();
            if (galleryAccess != null && !galleryAccess.done()) return galleryAccess.detail();
            if (recoverRungs != null) return recoverRungs.detail();
            if (roof != null && !roof.done()) return roof.detail();
            if (preparation != null && !preparation.done()) return preparation.detail();
            if (index == 0 && floor != null && !floor.done() && ready) return floor.detail();
            if (build != null) return build.detail();
            if (ready && phase == Phase.SUPPLY && index == 0 && currentColumn == columns.size())
                return "entrance finished · waiting on supplies." + shortages();
            if (ready) return currentColumn == columns.size() ? "my section is finished" : "waiting for team";
            if (supplies != null) return supplies.detail();
            if (provisioning()) return "checking supplies";
            if (layout.local().galleries() && phase == Phase.SURVEY)
                return review == null ? "surveying " + name + " · " + survey.activity() + (exhausted ? " · waiting for crew" : "")
                        : "reviewing surveyed ground for " + name;
            return layout.house() ? "surveying " + name : "surveying starter base";
        }

        @Override public void stop(EntityPlayerMPFake player) {
            cancelReview(index);
            endTimberRun(player);
            if (shortTrip != null) shortTrip.stop(player);
            if (approach != null) approach.stop(player);
            if (descent != null) descent.stop(player);
            survey.stop(player);
            if (preparationTrip != null) preparationTrip.stop(player);
            if (index == grader && grade != null) grade.stop(player);
            if (supplies != null) supplies.stop(player);
            if (framing != null) {
                framing.stop(player);
                reports.leaveYard(index);
            }
            if (build != null) build.stop(player);
            if (preparation != null) preparation.stop(player);
            if (index == 0 && floor != null) floor.stop(player);
            if (roof != null) roof.stop(player);
            if (access != null) access.stop(player);
            if (galleryAccess != null) galleryAccess.stop(player);
            if (recoverRungs != null) recoverRungs.stop(player);
            endReturnTrip(player);
            if (indoors != null) indoors.stop(player);
            if (lighting != null) lighting.stop(player);
            if (arrival != null) arrival.stop(player);
        }
    }
}
