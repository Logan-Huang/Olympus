package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** One owner for every player's inputs. Task IDs survive the request/response boundary. */
final class Tasks {
    record Completion(UUID id, Agent agent, String status, String detail) {}
    private record Job(UUID id, ResourceKey<Level> dimension, Skill skill, Consumer<Completion> callback) {}
    private final LiveSnapshot live;
    LiveTerrain.Cell seen(int x, int z) { return live.seen(x,z); }
    private final ControllerLink controller;
    /** Portals and lava pools the crew has seen in this world. */
    final PortalBook portals;
    Tasks(LiveSnapshot live, ControllerLink controller, ProjectJournal journal, StorageLedger storage, Landmarks landmarks, PortalBook portals,
          VillageWork village) {
        this.village = village;
        this.landmarks = landmarks;
        this.portals = portals;
        this.claims = new Claims(journal, live.groves());
        this.claims.map = live::seen;
        this.claims.surface = live::districtChart;
        Roofs.of(claims);
        this.holes = new HoleWatch(claims);
        this.storage = storage;
        this.settlement = journal.settlement();
        this.homes = new HomeStores(storage, claims, settlement);
        Doorways.of(homes);
        this.live = live;
        this.controller = controller;
    }

    private final Claims claims;
    private final HoleWatch holes;
    private final StorageLedger storage;
    final Furnishings furnishings = new Furnishings();
    final MineStore mineStore = new MineStore();
    final HomeStores homes;
    final TidyStores tidy = new TidyStores();
    final Stockpile stockpile = new Stockpile();
    final StairMemory stairs = new StairMemory();
    final IronStock ironStock = new IronStock();
    final VillageWork village;
    final Landmarks landmarks;
    final Settlement settlement;
    private final Map<Agent, Job> jobs = new HashMap<>();
    // Safety preempts the current skill, which in turn preempts fresh autonomous decisions.
    // Keep its identity, progress and callback. A cancellation always removes the checkpoint.
    private static final class Checkpoint {
        final BlockPos work;
        final int since;
        Walk back;
        Skill detour;
        int ticks;
        Checkpoint(BlockPos work, int since) { this.work = work; this.since = since; }
        void endDetour(EntityPlayerMPFake player) {
            var visit = detour;
            detour = null;
            if (visit != null) visit.stop(player);
        }
    }
    private final Map<Agent, Checkpoint> interrupted = new HashMap<>();
    private final Map<Agent, String> last = new HashMap<>();

    Claims claims() { return claims; }

    /** The crew's ways to a material as they are open today. Judged away from the server thread; until then everything a skill exists for is open. */
    SchematicMaterials.Routes routes(java.util.List<SchematicMaterials.Recipe> recipes) {
        var today = live.access.current();
        return today != null ? today.routes : SchematicMaterials.routes(recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
    }

    /** The same for a house that somebody has ordered: what nobody has seen yet is open as well, and dear, so that only what takes nothing else is planned with it. */
    SchematicMaterials.Routes ordered(java.util.List<SchematicMaterials.Recipe> recipes) {
        var today = live.access.current();
        return today != null ? today.ordered : routes(recipes);
    }

    Skill gather(int count, BlockPos pos) {
        return new Gather(claims, count, pos);
    }

    Skill nearbyWood(int count) { return new Gather(claims, count, null, 16); }

    // Looking up a shared grove reserves a scout's place there. When that job would be
    // reassigned, keep the proposal local and leave the sighting for a departing worker.
    private Agent deferTimber;
    Skill personalChoice(Agent agent, boolean timberCovered, java.util.function.Supplier<Skill> choose) {
        if (!timberCovered) return choose.get();
        deferTimber = agent;
        try { return choose.get(); }
        finally { deferTimber = null; }
    }

    /** The timber crew is complete, and this resident is not in it. Only while it decides what to do next. */
    boolean timberCovered(Agent agent) { return agent.equals(deferTimber); }

    Skill forage(Agent agent, EntityPlayerMPFake player, int count, int failures) {
        var server = player.level().getServer();
        if (player.level() != server.overworld() || agent.equals(deferTimber)) return nearbyWood(count);
        int missed = claims.timberFailures(player);
        int range = missed >= 3 ? GroveChart.RANGE : GroveMemory.radius(agent.slot(), Math.max(missed, failures));
        int bearing = GroveMemory.bearing(agent.slot(), missed > 0 ? missed : failures);
        // The first tree pays for an axe. The rest of the trip goes twice as fast and nobody is left with bare fists.
        int leg = FirstAxe.leg(count, Armory.armed(player));
        if (range == 16 && leg == count) return new Gather(claims, count, null, range).search(bearing);
        // A trip that starts beside the trees neither follows reports nor walks back.
        boolean near = range == 16;
        var tip = near ? null : claims.timberTip(player);
        if (!near && tip == null && missed > 0 && player.getHealth() >= 12 && player.getFoodData().getFoodLevel() >= 12
                && !CaveAscent.rockAbove(player)) {
            tip = claims.forest(player);
            if (tip != null) Olympus.LOG.info("event=forest_revisit agent={} x={} z={} misses={}",
                    player.getScoreboardName(), tip.x(), tip.z(), missed);
        }
        if (tip == null && TimberRange.ready(player, missed, failures))
            return TimberRange.search(claims, agent, player, count, missed, failures);
        return woodTrip(player, count, leg, tip == null ? null : new BlockPos(tip.x(), tip.y(), tip.z()), range, bearing, near);
    }

    /** A few logs from a tree in this resident's own view, or from a grove the crew has reported. Never a search. */
    Skill firstWood(EntityPlayerMPFake player, int count, boolean reports) {
        if (player.level() != player.level().getServer().overworld()) return null;
        if (claims.vision.tree(player, FIRST_TREE, claims) != null) return new Gather(claims, count, null, FIRST_TREE);
        var tip = reports ? claims.timberTip(player) : null;
        return tip == null ? null
                : woodTrip(player, count, count, new BlockPos(tip.x(), tip.y(), tip.z()), 16, 0, false);
    }
    private static final int FIRST_TREE = 24;

    private Skill woodTrip(EntityPlayerMPFake player, int count, int leg, BlockPos goal, int range, int bearing, boolean near) {
        var home = player.blockPosition().immutable();
        var trip = new Gather(claims, leg, null, goal == null ? range : 16);
        if (goal == null) trip.search(bearing);
        return new JobSteps() {
            int stage;
            @Override String name() { return goal == null ? "scouting for wood" : "checking a shared timber site"; }
            @Override public String skillName() { return "forage"; }

            // No room for the table here. The next stop can still make the axe.
            @Override boolean recover(EntityPlayerMPFake actor, Skill failed) {
                return failed instanceof Armory && Farm.ready(actor) && actor.onGround();
            }

            @Override boolean reposition(EntityPlayerMPFake actor, Walk failed) {
                // A second-hand pickup may be on an inaccessible ridge. A blocked
                // outbound walk still allows an independent search from this side.
                if (goal == null || stage != 1 || !failed.obstructed() || !Farm.ready(actor)) return false;
                trip.search(bearing);
                return true;
            }
            @Override Skill next(EntityPlayerMPFake actor) {
                if (stage == 0) {
                    stage++;
                    if (goal != null) return new Walk(goal, 3.5).timberTrip(home, claims);
                }
                if (stage == 1) {
                    stage++;
                    return trip;
                }
                if (stage == 2) {
                    stage++;
                    var axe = leg == count ? null : Armory.axe(Tasks.this, actor);
                    if (axe != null) return axe;
                }
                if (stage == 3) {
                    stage++;
                    if (trip.collected() < count) return trip.goOn(actor, count);
                }
                if (stage++ == 4 && !near && actor.position().distanceToSqr(net.minecraft.world.phys.Vec3.atBottomCenterOf(home)) > 64) {
                    return ForestReturn.homeward(Tasks.this, actor, home, 2.5);
                }
                return null;
            }
        };
    }

    Skill works(WorksPlan plan, BlockPos pos, String bearing) {
        return new Groundworks(claims, plan, pos, bearing);
    }

    Skill farm(BlockPos pos) { return new Farm(claims, pos); }
    Skill feed(BlockPos pos) { return new Feed(claims, pos); }

    Quarry quarry(int count) { return new Quarry(claims, count); }

    Skill craft(String recipe, int times) {
        var craft = new Craft(recipe, times);
        return Craft.needsTable(recipe) ? new Workbench(claims, craft) : craft;
    }

    Skill craft(FrameKit.Batch batch) {
        var craft = new Craft(batch);
        return Craft.needsTable(batch.recipe()) ? new Workbench(claims, craft) : craft;
    }

    Skill smelt(String recipe, int times, BlockPos furnace) {
        return new AtBlock(claims, furnace, new Smelt(recipe, times, furnace));
    }

    Skill assistedCraft(EntityPlayerMPFake player, String recipe, int times) {
        var requested = craft(recipe, times);
        if (times > 16 || !java.util.Set.of("crafting_table", "sticks", "planks").contains(recipe)) return requested;
        int boards = 0;
        int logs = 0;
        for (var stack : MenuActions.inventory(player)) {
            if (stack.id().contains(":")) continue;
            if (stack.id().endsWith("_planks")) boards += stack.count();
            if (stack.id().endsWith("_log")) logs += stack.count();
        }
        int needed = times * (recipe.equals("crafting_table") ? 4 : 2);
        int batches = recipe.equals("planks") ? times : Math.ceilDiv(Math.max(needed - boards, 0), 4);
        int missing = batches - logs;
        if (batches == 0 || missing <= 0 && recipe.equals("planks")) return requested;
        return new JobSteps() {
            int step;
            @Override public String skillName() { return "craft"; }
            @Override String name() { return "preparing " + recipe; }
            @Override Skill next(EntityPlayerMPFake actor) {
                if (step == 0) {
                    step++;
                    // Craft the requested amount. Finish the current tree and keep any extra logs.
                    if (missing > 0) return new Gather(claims, missing, null, 16);
                }
                if (step == 1) {
                    step++;
                    if (!recipe.equals("planks")) return craft("planks", batches);
                }
                return step++ == 2 ? requested : null;
            }
        };
    }

    Skill sleep(BlockPos bed) {
        return new AtBlock(claims, bed, new Sleep(bed));
    }

    Skill transfer(String item, int count, boolean deposit, BlockPos chest) {
        return new AtBlock(claims, chest, new Transfer(item, count, deposit, chest, storage));
    }

    StorageLedger storage() { return storage; }

    Agent assignedBuilder(EntityPlayerMPFake player) {
        for (var agent : jobs.keySet()) if (agent.id().equals(player.getUUID())) return agent;
        return null;
    }

    Handoff share(String item, int count, BlockPos chest) {
        return new Handoff(claims, storage, item, count, chest);
    }

    Skill checkEntrance(BlockPos pos) {
        return new DoorCheck(claims, pos);
    }

    Place place(String name, BlockPos pos) {
        return new Place(claims, name, pos);
    }

    Skill follow(EntityPlayerMPFake player, String name) {
        return follow(player, player.level().getServer().getPlayerList().getPlayerByName(name));
    }

    Skill follow(EntityPlayerMPFake player, net.minecraft.server.level.ServerPlayer target) {
        var first = new Follow(player, target);
        return new Skill() {
            private Follow follow = first;
            private String detail = "following " + first.name();
            private boolean nearby;
            // Where they were last seen, and the walk through the portal they took.
            private BlockPos last = target.blockPosition();
            private Skill portal;
            private int crossings, waited;
            @Override public String skillName() { return "follow"; }
            @Override public boolean loitering() { return nearby; }

            @Override public Outcome tick(EntityPlayerMPFake walker) {
                if (walker.level().getServer().getPlayerList().getPlayer(target.getUUID()) != target)
                    return fail("player left");
                if (portal != null) {
                    var result = portal.tick(walker);
                    if (result == Outcome.RUNNING) return result;
                    String reason = portal.detail();
                    portal.stop(walker);
                    portal = null;
                    if (result == Outcome.FAILED) return fail("lost target at the portal, " + reason);
                    follow = null;
                    waited = 0;
                }
                if (follow == null) {
                    // Through. They may have stepped away from the other side while the portal charged.
                    if (Follow.visible(walker, target)) {
                        follow = new Follow(walker, target);
                        detail = "following " + first.name();
                    } else if (++waited > 100) return fail("lost target after the portal");
                    else return Outcome.RUNNING;
                }
                if (target.level() == walker.level()) last = target.blockPosition();
                var step = follow.tick(walker);
                nearby = step == Follow.Result.NEARBY;
                if (step == Follow.Result.LOST && crossings < 8 && Follow.changedWorld(walker, target)
                        && last.distSqr(walker.blockPosition()) <= 14 * 14 && Farm.ready(walker)) {
                    crossings++;
                    detail = "following " + first.name() + " through the portal";
                    portal = new PortalTrip(Tasks.this, target.level().dimension() == Level.NETHER);
                    return Outcome.RUNNING;
                }
                return switch (step) {
                    case NEARBY, WALKING -> Outcome.RUNNING;
                    case LOST -> fail("lost target");
                    case TIMEOUT -> fail("timeout");
                    case STUCK, UNREACHABLE -> fail("unreachable");
                    case UNSAFE -> fail("unsafe");
                };
            }

            private Outcome fail(String cause) {
                detail = "follow " + cause;
                return Outcome.FAILED;
            }

            @Override public boolean crossed(EntityPlayerMPFake walker) { return portal != null && portal.crossed(walker); }

            @Override public void stop(EntityPlayerMPFake walker) {
                if (portal != null) portal.stop(walker);
                portal = null;
                Survival.inputs(walker).stopAll();
            }
            @Override public String detail() { return detail; }
        };
    }

    void start(Agent agent, EntityPlayerMPFake player, UUID id, Skill skill, Consumer<Completion> callback) {
        // Somebody on the way out of a hole climbs out first. The new job would only stand in it.
        if (holes.leaving(agent.id())) end(agent, player, "cancelled", state(agent));
        else cancel(agent, player);
        last.remove(agent);
        jobs.put(agent, new Job(id, player.level().dimension(), skill, callback));
        live.event(agent, skill.detail(), "started");
        Olympus.LOG.info("event=task_start id={} agent={} task={}", id, agent.alias(), skill.detail());
    }

    int activeCount() { return jobs.size(); }

    /** The agent out building a Nether portal, or null. */
    Agent portalBuilder() {
        return jobs.entrySet().stream().filter(e -> e.getValue().skill() instanceof NetherJourney trip && !trip.crossing())
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }

    boolean surveyingTimber(Agent agent, UUID independent) {
        if (!current(agent, independent) || interrupted.containsKey(agent)) return false;
        var task = jobs.get(agent).skill();
        return task instanceof SurveyTrip || task instanceof Gather gather && gather.canRegroup()
                || task instanceof JobSteps steps && steps.surveyingTimber();
    }

    boolean assigned(Agent agent, Skill skill) {
        var job = jobs.get(agent);
        return job != null && job.skill() == skill && !interrupted.containsKey(agent);
    }

    boolean busy(Agent agent) {
        return jobs.containsKey(agent) || holes.leaving(agent.id());
    }

    /** A running job that is only waiting in place, such as following someone who stopped. */
    boolean loitering(Agent agent) {
        var job = jobs.get(agent);
        return job != null && !interrupted.containsKey(agent) && job.skill().loitering() && !holes.leaving(agent.id());
    }

    /** The running job, for checks such as whether it belongs to the night. Never tick it from outside. */
    Skill job(Agent agent) {
        var job = jobs.get(agent);
        return job == null ? null : job.skill();
    }

    /** Busy with one tree, from the walk to its trunk until its last drop. Between two trees they can be called away. */
    boolean felling(Agent agent) {
        var job = jobs.get(agent);
        return job != null && (job.skill() instanceof Gather gather ? !gather.canReceiveWood()
                : job.skill() instanceof JobSteps steps && steps.felling());
    }

    String skill(Agent agent) {
        var job = jobs.get(agent);
        return job == null ? "idle" : job.skill().skillName();
    }

    String state(Agent agent) {
        var climbing = holes.detail(agent.id());
        if (climbing != null) return climbing;
        var job = jobs.get(agent);
        if (job == null) return "idle";
        var checkpoint = interrupted.get(agent);
        if (checkpoint != null && checkpoint.detour != null) return checkpoint.detour.detail();
        return checkpoint == null ? job.skill().detail() : "returning to " + job.skill().detail();
    }

    String report(Agent agent) {
        return busy(agent) ? state(agent) : last.getOrDefault(agent, "idle");
    }

    boolean expectedArrival(Agent agent, EntityPlayerMPFake player) {
        var job = jobs.get(agent);
        return job != null && job.dimension() != player.level().dimension()
                // Portal trips, End portals and the longer jobs that contain them report their own contact.
                && job.skill().crossed(player);
    }

    // Survival reflexes run before the first ordinary tick on a landing.
    // Validate an expected crossing before either path can checkpoint it.
    private Job currentJob(Agent agent, EntityPlayerMPFake player) {
        var job = jobs.get(agent);
        if (expectedArrival(agent, player)) {
            job = new Job(job.id(), player.level().dimension(), job.skill(), job.callback());
            jobs.put(agent, job);
        }
        return job;
    }

    /**
     * A body that stands in a hole and gets nowhere climbs out before its job goes on ({@link HoleWatch}).
     * @return whether that took this tick
     */
    private boolean escape(Agent agent, EntityPlayerMPFake player, Job job) {
        var point = interrupted.get(agent);
        var work = point != null && point.detour != null ? point.detour : job == null ? null : job.skill();
        if (Protection.blocked(player.level(), player.blockPosition())) return false;
        if (work != null && work.leavesHoles() && !holes.leaving(agent.id())) {
            holes.own(player);
            return false;
        }
        var turn = holes.tick(player, job != null && (point != null || !job.skill().loitering()));
        switch (turn) {
            case NONE -> { return false; }
            case START -> {
                if (point != null) {
                    // A visit for supplies is only a bonus. Out of the hole the way goes on.
                    point.endDetour(player);
                    if (point.back != null) point.back.stop(player);
                    point.back = null;
                } else if (job != null) job.skill().yieldForRetreat(player);
                Survival.inputs(player).stopAll();
            }
            case BUSY -> {}
            case OUT -> {
                if (point != null && point.work != null && holes.lately(player, point.work))
                    interrupted.put(agent, new Checkpoint(null, point.since));
                else if (point == null && job != null && !job.skill().canResumeAway()) job.skill().displaced(player);
            }
            case AGAIN -> {
                if (job != null) {
                    // A checkpoint can retain the original walk while a different route is in control.
                    if (point == null && jobs.get(agent) == job && SchematicBuild.turnScoutAfterEscape(job.skill(), player))
                        return true;
                    if (point == null) SchematicBuild.stuckApproach(job.skill(), player.level().getServer().getTickCount(),
                            () -> SchematicSupply.held(player));
                    finish(agent, player, "failed", "stuck in the same place again and again");
                }
            }
        }
        return true;
    }

    boolean climbsOut(Agent agent) { return holes.climbs(agent.id()); }

    boolean shutIn(EntityPlayerMPFake player) { return holes.shutIn(player); }

    /** See {@link HoleWatch#pinned}. For the reflexes, which keep the job from its turn. */
    boolean pinned(EntityPlayerMPFake player, int patience) { return holes.pinned(player, patience); }

    boolean onSupplyStop(EntityPlayerMPFake player) {
        for (var entry : interrupted.entrySet())
            if (entry.getValue().detour != null && entry.getKey().id().equals(player.getUUID())) return true;
        return false;
    }

    /** Only independent scouts may pause their route. Keep at least one slot for logs. */
    void scoutStop(Agent agent, UUID independent, EntityPlayerMPFake player) {
        if (!current(agent, independent) || interrupted.containsKey(agent) || !player.onGround()
                || player.isUsingItem() || player.level() != player.level().getServer().overworld()) return;
        var job = jobs.get(agent);
        if (!surveyingTimber(agent, independent) && !(job.skill().skillName().equals("forage")
                && job.skill().canResumeAway())) return;
        if (!VillageSupplies.roomForLoot(player)) return;
        var visit = claims.vision.villages.nearby(player, this, 9);
        if (visit == null && job.skill() instanceof MaterialTrip trip && trip.canExplore()
                && MealPolicy.timberReady(player.getHealth(), player.getFoodData().getFoodLevel())) {
            visit = claims.vision.pyramids.plan(player, this, 24);
            if (visit == null) visit = claims.vision.villages.investigate(player, this, 24);
            if (visit == null) visit = claims.vision.treasure.plan(player, this);
        }
        if (visit == null) return;
        if (!job.skill().yieldForRetreat(player)) {
            visit.stop(player);
            return;
        }
        Survival.inputs(player).stopAll();
        if ((visit instanceof PyramidTrip || visit instanceof TreasureDig || visit instanceof SupplySurvey)
                && job.skill() instanceof MaterialTrip trip)
            trip.explored();
        var pause = new Checkpoint(player.blockPosition().immutable(), player.level().getServer().getTickCount());
        pause.detour = visit;
        interrupted.put(agent, pause);
        live.event(agent, visit.detail(), "started");
        Olympus.LOG.info("event=scout_stop agent={} id={} task={}", agent.alias(), job.id(), visit.detail());
    }

    /** Only the assigned skill that took this turn and is still running can accept follow-up work.
     * A free escape owns its landing tick too, even though holes.leaving is already false then. */
    Skill tick(Agent agent, EntityPlayerMPFake player) {
        var job = currentJob(agent,player);
        if ((job == null || job.dimension() == player.level().dimension()) && escape(agent, player, job) || job == null) return null;
        if (job.dimension() != player.level().dimension() || Protection.blocked(player.level(), player.blockPosition())) {
            finish(agent, player, "failed", "dimension changed or inside protected area");
            return null;
        }
        try {
            var point = interrupted.get(agent);
            if (point != null) {
                int away = player.level().getServer().getTickCount() - point.since;
                if (point.detour != null) {
                    int limit = point.detour instanceof PyramidTrip ? 2400 : point.detour instanceof SupplySurvey ? 720
                            : point.detour instanceof TreasureDig ? 480 : 240;
                    if (away >= limit || point.detour.tick(player) != Skill.Outcome.RUNNING)
                        point.endDetour(player);
                    return null;
                }
                if (++point.ticks > 800) {
                    if (point.back != null) point.back.stop(player);
                    if (job.skill().displaced(player)) {
                        interrupted.remove(agent);
                        return null;
                    }
                    finish(agent, player, "failed", "couldn't safely return to " + job.skill().detail());
                    return null;
                }
                if (!player.onGround() && point.back == null) return null;
                // Check an automatic unload before retracing the route.
                // A second interruption also clears the return walk.
                if (point.back == null) {
                    String reason = MineStore.recheckAfterRecovery(job.skill(), player, away);
                    if (reason != null) {
                        finish(agent, player, "failed", reason);
                        return null;
                    }
                }
                if (point.work != null && (point.back != null || player.position().distanceToSqr(
                        net.minecraft.world.phys.Vec3.atBottomCenterOf(point.work)) > 0.64)) {
                    if (point.back == null) point.back = new Walk(point.work, 0.24);
                    var outcome = point.back.tick(player);
                    if (outcome == Skill.Outcome.RUNNING) return null;
                    point.back.stop(player);
                    if (outcome == Skill.Outcome.FAILED) {
                        if (job.skill().displaced(player)) {
                            interrupted.remove(agent);
                            Olympus.LOG.info("event=task_displaced agent={} id={} at={} task={}", agent.alias(), job.id(),
                                    player.blockPosition().toShortString(), job.skill().detail());
                            return null;
                        }
                        finish(agent, player, "failed", "unsafe return route to " + job.skill().detail());
                        return null;
                    }
                }
                interrupted.remove(agent);
                live.event(agent, "Resuming " + job.skill().detail(), "started");
                Olympus.LOG.info("event=task_resume agent={} id={} task={} awayTicks={}",
                        agent.alias(), job.id(), job.skill().skillName(), away);
            }
            var result = job.skill().tick(player);
            if (result == Skill.Outcome.RUNNING) return job.skill();
            finish(agent, player, result == Skill.Outcome.SUCCESS ? "succeeded" : "failed", job.skill().detail());
        } catch (RuntimeException e) {
            Olympus.LOG.error("event=task_error agent={} id={}", agent.alias(), job.id(), e);
            finish(agent, player, "failed", "unexpected interaction error");
        }
        return null;
    }

    UUID yieldForRetreat(Agent agent, EntityPlayerMPFake player) {
        holes.interrupted(player);
        var job = currentJob(agent,player);
        if (job == null || job.dimension() != player.level().dimension()) return null;
        var paused = interrupted.get(agent);
        if (paused != null) {
            paused.endDetour(player);
            if (paused.back != null) paused.back.stop(player);
            paused.back = null;
            return job.id();
        }
        if (!job.skill().yieldForRetreat(player)) return null;
        boolean mobile = job.skill() instanceof Walk || job.skill() instanceof Gather
                || job.skill().skillName().equals("regroup") || job.skill().canResumeAway();
        interrupted.put(agent, new Checkpoint(mobile || !player.onGround() ? null : player.blockPosition().immutable(),
                player.level().getServer().getTickCount()));
        Survival.inputs(player).stopAll();
        live.event(agent, "Taking cover before resuming work", "paused");
        Olympus.LOG.info("event=task_yield agent={} id={} cause=retreat", agent.alias(), job.id());
        return job.id();
    }

    boolean current(Agent agent, UUID id) {
        var job = jobs.get(agent);
        return id != null && job != null && id.equals(job.id());
    }

    void interruptedByDanger(Agent agent, EntityPlayerMPFake player) {
        finish(agent, player, "cancelled", "safety interruption during " + state(agent));
        Survival.inputs(player).stopAll();
    }

    void cancel(Agent agent, EntityPlayerMPFake player) {
        finish(agent, player, "cancelled", state(agent));
        Survival.inputs(player).stopAll();
    }

    private void finish(Agent agent, EntityPlayerMPFake player, String status, String detail) {
        holes.stop(player);
        end(agent, player, status, detail);
    }

    private void end(Agent agent, EntityPlayerMPFake player, String status, String detail) {
        var job = jobs.remove(agent);
        var point = interrupted.remove(agent);
        if (point != null) point.endDetour(player);
        if (point != null && point.back != null) point.back.stop(player);
        if (job == null) return;
        try {
            job.skill().stop(player);
        } catch (RuntimeException e) {
            Olympus.LOG.error("event=cleanup_error agent={} id={}", agent.alias(), job.id(), e);
        } finally {
            claims.release(job.skill());
            Survival.inputs(player).stopAll();
        }
        last.put(agent, status + " " + detail);
        if (status.equals("failed")) {
            holes.failed(player);
            if ((job.skill() instanceof CaveAscent || job.skill() instanceof LoadedReturn) && MinerWay.capped(player)) holes.capped(player);
        }
        live.event(agent, detail, status);
        if (controller != null) controller.experience(agent, job.id(), job.skill().skillName(), status, detail,
                player.level().dimension().identifier().toString(), player.blockPosition(), java.util.List.of());
        Olympus.LOG.info("event=task_end agent={} id={} status={} detail={}", agent.alias(), job.id(), status, detail);
        job.callback().accept(new Completion(job.id(), agent, status, detail));
    }
}
