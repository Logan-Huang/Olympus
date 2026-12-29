package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import com.google.gson.reflect.TypeToken;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** World memories persist. Permission to work unattended must be granted for the current server session. */
final class Initiative implements AutoCloseable {
    static final List<String> MODES = List.of("manual", "assisted", "autonomous", "civilization");
    static final List<String> PRIORITIES = List.of("balanced", "wood", "stone", "tools");
    record Home(String dimension, int x, int y, int z) {
        Home {
            if (dimension == null || !dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || Math.abs((long) x) >= 30000000
                    || Math.abs((long) z) >= 30000000 || Math.abs((long) y) > 2048) {
                throw new IllegalArgumentException("Invalid home location");
            }
        }
        BlockPos position() { return new BlockPos(x, y, z); }
    }

    private final Map<Agent, MineTrail> trails = new HashMap<>();
    private final Landmarks landmarks;
    private final VillageWork village = new VillageWork();
    private final MineRest mineRest = new MineRest();
    private final ArmorSupply armory = new ArmorSupply();
    private final Porch porch = new Porch();
    private final CourtyardWork courtyard = new CourtyardWork();
    private final Hunt.Supplies game = new Hunt.Supplies();
    private final FieldMeal fieldMeal = new FieldMeal();
    private final Commons commons = new Commons();
    private final Endgame endgame = new Endgame();
    private final Map<UUID, Home> homes = new HashMap<>();
    private final Map<Agent, String> modes = new HashMap<>();
    private final Map<Agent, String> priorities = new HashMap<>();
    private final Map<Agent, Integer> next = new HashMap<>();
    private final Map<Agent, String> triggers = new HashMap<>();
    private final Map<Agent, Integer> lastReview = new HashMap<>();
    private final Map<Agent, Integer> reviews = new HashMap<>();
    private final Map<Agent, Civilization.Goal> goals = new HashMap<>();
    private final Map<Agent, BlockPos> assembly = new HashMap<>();
    private final Map<Agent, Integer> rallied = new HashMap<>();
    private final Map<Agent, LoadedReturn.SiteRetry> siteRetries = new HashMap<>();
    private final Map<Agent, Integer> shaftRetry = new HashMap<>();
    private final Map<Agent, Integer> turns = new HashMap<>();
    private final Map<Agent, String> obstacles = new HashMap<>();
    private record Attempt(BlockPos origin, int tick, int inventory) {}
    private final Map<Agent, Attempt> attempts = new HashMap<>();
    private final Map<Agent, Integer> failures = new HashMap<>();
    private final LiveSnapshotWriter<Map<UUID, Home>> writer;
    private final Map<UUID, FieldNotes> fieldNotes = new HashMap<>();
    private final LiveSnapshotWriter<Map<UUID, FieldNotes>> fieldWriter;

    private final MinecraftServer server;
    List<FinishReceipt> finishes(Tasks tasks, ProjectJournal.Entry home) {
        if (home == null || tasks == null) return List.of();
        return FinishReceipt.archive(server.overworld()).forHome(home);
    }

    Initiative(MinecraftServer server) {
        this.server = server;
        var file = server.getWorldPath(LevelResource.ROOT).resolve("olympus-homes.json");
        try {
            if (Files.exists(file)) {
                if (Files.size(file) > 16384) throw new IOException("Home file too large");
                var parser = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                var records = parser.fromJson(Files.readString(file), new TypeToken<Map<UUID, Home>>() {});
                if (records == null || records.size() > Roster.SLOTS.size()) throw new IOException("Invalid homes");
                homes.putAll(Map.copyOf(records));
            }
        } catch (RuntimeException | IOException failure) {
            throw new IllegalStateException("Cannot validate olympus-homes.json. Preserve the file for recovery.", failure);
        }
        var fieldFile = server.getWorldPath(LevelResource.ROOT).resolve("olympus-field-notes.json");
        fieldNotes.putAll(FieldNotes.read(fieldFile));
        landmarks = new Landmarks(server.getWorldPath(LevelResource.ROOT));
        fieldWriter = new LiveSnapshotWriter<>(fieldFile);
        writer = new LiveSnapshotWriter<>(file);
    }

    VillageWork village() { return village; }
    Landmarks landmarks() { return landmarks; }
    String mode(Agent agent) { return modes.getOrDefault(agent, "civilization"); }

    void joined(Agent agent, int tick) {
        // Let grouped logins settle before picking the crew. Explicit operator settings
        // persist across reconnects on this server. Reflexes are active immediately.
        if (!modes.containsKey(agent)) {
            mode(agent, "civilization", tick);
            // Recovery can run for a long time before a wounded grower gets
            // a personal shift. Let the crew find the recorded aisle immediately.
            var saved = fieldNotes.get(agent.id());
            if (saved != null) village.gardenFor(agent).restore(saved.plots(), saved.rainFed());
        }
    }
    String priority(Agent agent) { return priorities.getOrDefault(agent, "balanced"); }
    Home home(Agent agent) { return homes.get(agent.id()); }
    boolean independent(Agent agent) {
        return mode(agent).equals("autonomous") || mode(agent).equals("civilization");
    }

    void mode(Agent agent, String value, int tick) {
        if (!MODES.contains(value)) throw new IllegalArgumentException("Unknown autonomy level");
        modes.put(agent, value);
        mineRest.clear(agent);
        attempts.remove(agent);
        goals.remove(agent);
        obstacles.remove(agent);
        triggers.remove(agent);
        if (independent(agent)) triggers.put(agent, "opportunity");
        failures.remove(agent);
        next.put(agent, tick + 40);
    }

    void priority(Agent agent, String value) {
        if (!PRIORITIES.contains(value)) throw new IllegalArgumentException("Unknown priority");
        priorities.put(agent, value);
        mineRest.clear(agent);
        goals.remove(agent);
        obstacles.remove(agent);
        failures.remove(agent);
        next.remove(agent);
    }

    String remember(Agent agent, EntityPlayerMPFake player) {
        var pos = player.blockPosition();
        if (!player.onGround() || player.isInLiquid() || !Protection.permits(player, pos)
                || !new NavigationTerrain(player).at(new NavigationRoute.Cell(pos.getX(), pos.getZ())).usable()) {
            throw new IllegalStateException("Choose safe ground outside protected areas");
        }
        homes.put(agent.id(), new Home(player.level().dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ()));
        writer.publish(Map.copyOf(homes));
        return agent.alias() + " home set at " + pos.toShortString();
    }

    Skill returnHome(Agent agent, EntityPlayerMPFake player) {
        var home = home(agent);
        if (home == null || !home.dimension().equals(player.level().dimension().identifier().toString())) {
            throw new IllegalStateException("No home in this dimension");
        }
        return new Walk(home.position(), 1.35).homeward();
    }

    boolean due(Agent agent, int tick) {
        return independent(agent) && (mode(agent).equals("civilization") || failures.getOrDefault(agent, 0) < 3) && tick >= next.getOrDefault(agent, 0);
    }

    void delay(Agent agent, int tick) { next.put(agent, tick + 400); }

    /** A quiet decision round is not a cancellation. Recheck supplies and work within a second. */
    void nextDecision(Agent agent, int tick) { next.put(agent, tick + 20); }

    private record Request(String title, List<String> steps, Skill job) {}
    private final Map<Agent, Request> requests = new HashMap<>();

    void requested(Agent agent, WorkOrder order, Skill job) {
        requests.put(agent, new Request(order.title, order.steps, job));
    }

    void powderRequested(Agent agent, int count, GunpowderOrder job) {
        requests.put(agent, new Request("Collect " + count + " gunpowder", List.of("Look for safe sources of gunpowder"), job));
    }
    void collectRequested(Agent agent, String title, MobDropOrder job) {
        requests.put(agent, new Request(title, List.of("Wait near home for dark", "Hunt and collect my own drops", "Return home"), job));
    }
    void fulfilled(Agent agent) { requests.remove(agent); }
    boolean canShare(Agent agent) {
        return mode(agent).equals("civilization") && priority(agent).equals("balanced")
                && !requests.containsKey(agent) && !onExpedition(agent);
    }

    boolean awaitingMeal(Agent agent, int tick) {
        return mineRest.active(agent, tick) && canShare(agent);
    }

    Civilization.Goal goal(Agent agent, String state) {
        var request = requests.get(agent);
        if (request != null) {
            int step = request.job().step();
            return new Civilization.Goal(request.title(), request.steps(), Math.min(step, request.steps().size() - 1),
                    state.substring(0, Math.min(110, state.length())), "");
        }
        if (state.startsWith("survival RECOVER") && mode(agent).equals("civilization")) {
            return new Civilization.Goal("Recover health", List.of("Find visible food", "Eat and rest", "Resume work"),
                    0, state.startsWith("survival RECOVER · ") ? state.substring("survival RECOVER · ".length())
                    : "Looking for a safe meal", "Low health or hunger");
        }
        var goal = goals.get(agent);
        if (goal == null || !mode(agent).equals("civilization")) return null;
        if (state.startsWith("survival ")) return goal.waiting(state);
        return SchematicBuild.fieldGoal(goal.waiting(obstacles.getOrDefault(agent, "")), state);
    }

    private MineTrail restore(Agent a, BlockPos here) {
        var trail = new MineTrail();
        var saved = fieldNotes.get(a.id());
        if (saved != null) {
            trail.restore(saved, here);
            TrailWalk.restore(server, saved.laid());
            turns.put(a, saved.turns());
            if (village.gardenFor(a).site() == null)
                village.gardenFor(a).restore(saved.plots(), saved.rainFed());
        }
        return trail;
    }

    private void rememberTrip(Agent a, MineTrail trail) {
        var notes = trail.snapshot(turns.getOrDefault(a, 0), village.gardenFor(a).sown());
        if (village.gardenFor(a).rainFed()) notes = notes.withRainBed();
        notes = notes.withStones(trail.stones(server));
        if (!notes.equals(fieldNotes.put(a.id(), notes))) fieldWriter.publish(Map.copyOf(fieldNotes));
    }

    void respawn(Agent a) {
        assembly.remove(a);
        rallied.remove(a);
        siteRetries.remove(a);
        shaftRetry.remove(a);
        trails.remove(a);
        rememberTrip(a, new MineTrail());
        goals.remove(a);
        obstacles.remove(a);
        failures.remove(a);
        next.remove(a);
    }

    boolean onExpedition(Agent a) { return trails.containsKey(a) && trails.get(a).active(); }
    void observe(Agent agent, EntityPlayerMPFake player, Tasks tasks) {
        if (player.getBlockY() <= 64 && player.onGround() && !player.isInLiquid() && !player.isPassenger()
                && player.level() == server.overworld() && player.getY() == player.getBlockY()
                && player.getUUID().equals(agent.id()))
            tasks.stairs.observe(agent, player.blockPosition(), server.getTickCount());
        tasks.claims().vision.observe(player);
        tasks.claims().treetops.look(player, tasks.claims());
        landmarks.observe(agent, player, tasks.claims());
        Endgame.glance(agent, player, tasks);
    }
    BlockPos nearestCave(net.minecraft.server.level.ServerPlayer observer) { return landmarks.nearestCave(observer); }
    boolean provisioned() { return commons.provisioned(); }

    /** Steps up to the entrance of the mine and from there to the site, or -1 for everybody who is up here, has an order or comes out farther off than {@code reach}. */
    int wayUp(Agent agent, EntityPlayerMPFake p, BlockPos site, int reach) {
        if (requests.containsKey(agent)) return -1;
        var trail = trails.get(agent);
        if (trail != null && trail.active()) {
            var entrance = trail.entrance();
            if (MinerWay.leads(p, trail, site) || !MinerWay.below(p, site)) return MinerCall.way(trail.length(), far(entrance, site), reach);
            if (entrance.getY() >= site.getY() - MinerCall.DEEP) return MinerCall.cave(trail.length(), site.getY() - entrance.getY(), far(entrance, site), reach);
        }
        return MinerWay.below(p, site) ? MinerCall.lost(site.getY() - p.getBlockY(), far(p.blockPosition(), site), reach) : -1;
    }
    private static int far(BlockPos at, BlockPos site) { return (int) Math.hypot(at.getX() - site.getX(), at.getZ() - site.getZ()); }
    boolean comingUp(Agent agent) { return onExpedition(agent) && trails.get(agent).returning(); }

    /**
     * The way that this miner has come, as with a full pack. Once begun it goes on decision after decision until the entrance. If that lies in a cave, another
     * one, see {@link MinerWay}.
     * @param before calls without headway before this one
     */
    Skill comeUp(Agent agent, EntityPlayerMPFake player, Tasks tasks, BlockPos site, int before) {
        var trail = trails.computeIfAbsent(agent, a -> restore(a, player.blockPosition()));
        var climb = MinerWay.next(player, tasks, trail, site, before);
        if (climb != null) {
            goals.put(agent, new Civilization.Goal("Come up to the house", List.of("Find a way out of the mine", "Join the builders"), 0, "Y " + player.getBlockY(), ""));
            return climb;
        }
        var trip = trail.retrace(tasks, player, false, true);
        if (trip == null) return null;
        goals.put(agent, trip.goal());
        return trip.action();
    }

    /** What this one does first while a house at this site waits. @param hungry has asked the crew for a meal */
    MinerCall.First first(Agent agent, EntityPlayerMPFake p, BlockPos site, boolean hungry) {
        if (!comingUp(agent) || requests.containsKey(agent)) return MinerCall.First.OWN;
        boolean fit = !hungry && Excavate.pick(p, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()) >= 0;
        return MinerCall.first(true, fit, MinerWay.below(p, site), failures.getOrDefault(agent, 0));
    }

    /** The next leg of the way up, or null when it is over. */
    Skill climbs(Agent agent, EntityPlayerMPFake player, Tasks tasks) {
        var trip = trails.get(agent).retrace(tasks, player, false, true);
        if (trip == null) return null;
        goals.put(agent, trip.goal());
        return trip.action();
    }

    /** Up at the house, whatever the last treads of the stair are like. From here the walk to the site does the rest. */
    void upHere(Agent agent, EntityPlayerMPFake p) { trails.get(agent).leave(p); }

    /** End an autonomous dig at a decision boundary. Keep the real trail
     * until the miner has walked back to its entrance with the load. */
    Skill deliverStone(Agent agent, EntityPlayerMPFake player, Tasks tasks) {
        var trail = trails.get(agent);
        if (trail == null || !trail.active() || requests.containsKey(agent)
                || !mode(agent).equals("civilization") || !priority(agent).equals("balanced")
                || player.getInventory().countItem(Items.COBBLED_DEEPSLATE) < 64) return null;
        var trip = trail.retrace(tasks, player, false, true);
        if (trip == null) return null;
        goals.put(agent, trip.goal());
        return trip.action();
    }

    void contribute(Agent agent) {
        goals.put(agent, new Civilization.Goal("Help with the house",
                List.of("Join the builders", "Gather or craft missing supplies", "Place ready blocks"), 0, "On my way to the crew", ""));
        obstacles.remove(agent);
    }

    void supplyGoal(Agent agent, String title, String detail) {
        goals.put(agent, new Civilization.Goal(title, List.of(title), 0, detail, ""));
        obstacles.remove(agent);
    }

    // While a site is still being surveyed the starting point must stay fixed. Re-centering
    // each patrol on the previous destination would let a resident walk indefinitely.
    /** Below this level, and after this many treads, plain rock is not carried home any more. */
    private static final int DEEP = 0, LONG_STAIR = 24;
    private final Map<Agent, HaulRounds> hauls = new HashMap<>();
    private final Map<Agent, DeadStair> deadStairs = new HashMap<>();

    /** Back along the tunnel somebody has just dug. */
    private static net.minecraft.core.Direction behind(EntityPlayerMPFake p, MineTrail trail) {
        var heading = trail.heading(p.blockPosition());
        return (heading == null ? p.getDirection() : heading).getOpposite();
    }

    BlockPos surveyCenter(Agent agent, EntityPlayerMPFake player, Tasks tasks) {
        var yard = tasks.claims().meetingPoint();
        if (yard != null) return yard;
        var home = home(agent);
        if (home != null && home.dimension().equals(player.level().dimension().identifier().toString()))
            return home.position();
        if (!tasks.settlement.completed().isEmpty()) {
            var building = tasks.settlement.completed().getFirst();
            return new BlockPos(building.x() + building.width() / 2, building.y(), building.z() + building.depth() / 2);
        }
        return assembly.computeIfAbsent(agent, key -> player.blockPosition().immutable());
    }

    private static final int REGROUP_RANGE = 128;

    /** The first independent shift can begin at the far end of a failed expedition.
     * Ignore that fallback only after gaining a full regroup radius toward one unambiguous yard. */
    static boolean staleAssembly(Claims claims, BlockPos start, BlockPos here, int radius) {
        var sites = claims.sites();
        if (sites.size() != 1 || !(sites.iterator().next() instanceof SchematicBuild site) || !site.active()) return false;
        var yard = site.rally();
        double before = Math.hypot(start.getX() - yard.getX(), start.getZ() - yard.getZ());
        return before > REGROUP_RANGE && before - Math.hypot(here.getX() - yard.getX(), here.getZ() - yard.getZ()) > radius;
    }

    Skill foodShift(Agent agent, EntityPlayerMPFake player, Tasks tasks) {
        var work = MealRequests.bake(tasks, player);
        if (work == null) work = MealRequests.cooking(tasks, player, 3);
        if (work == null) work = village.helpFields(agent, player, tasks);
        if (work == null && Provisions.count(player) < 3)
            work = Provisions.berries(player, tasks.claims());
        if (work != null) return work;
        // An empty-handed grower can save seeds while another resident brings the first logs.
        if (!VillageWork.grower(agent) || player.getInventory().countItem(Items.WHEAT) >= 3
                || RiversideGarden.seeds(player) >= GardenLayout.SEEDS
                || village.gardenFor(agent).site() != null) return null;
        for (String type : List.of("short_grass", "tall_grass")) {
            var tuft = tasks.claims().vision.locate(player, type, tasks.claims());
            if (tuft != null && tuft.distSqr(player.blockPosition()) <= 9 && Sight.sees(player, tuft))
                return village.gardenFor(agent).plan(agent, player, tasks, turns.getOrDefault(agent, 0)).action();
        }
        return null;
    }

    void packRock(Agent miner, String detail) {
        goals.put(miner, new Civilization.Goal("Make room in the pack",
                List.of("Pack materials at home", "Check for a free slot"), 0, detail, ""));
        obstacles.remove(miner);
    }

    void shareRock(Agent miner, Agent recipient) {
        goals.put(miner, new Civilization.Goal("Unload mining supplies", List.of("Bring stone to " + recipient.alias()),
                0, "Freeing a slot for tools", ""));
        goals.put(recipient, new Civilization.Goal("Collect stone for tools", List.of("Meet " + miner.alias()),
                0, "Collecting a spare stack", ""));
        obstacles.remove(miner);
        obstacles.remove(recipient);
    }

    void salvage(Agent agent) {
        goals.put(agent, new Civilization.Goal("Recover loose supplies",
                List.of("Approach the drop", "Collect it safely"), 0, "Saving gear before it despawns", ""));
        obstacles.remove(agent);
    }

    void provision(Agent agent, String detail) {
        goals.put(agent, new Civilization.Goal("Find my next meal",
                List.of("Get food", "Eat and return to work"), 0, detail, ""));
        obstacles.remove(agent);
    }

    Skill reliefField(Agent donor, EntityPlayerMPFake p, Tasks tasks, EntityPlayerMPFake patient) {
        return village.helpFields(donor, p, tasks, patient, patient == p && awaitingMeal(donor, server.getTickCount()));
    }

    void relief(Agent agent, Agent recipient, boolean gather) {
        goals.put(agent, new Civilization.Goal("Bring food to " + recipient.alias(),
                gather ? List.of("Find food", "Bring it back to " + recipient.alias())
                        : List.of("Approach safely and toss one spare ration"),
                0, "Responding to a request for food", ""));
        obstacles.remove(agent);
    }

    void finishBuilding(Agent a, int tick) {
        var current = goals.get(a);
        if (current != null && current.steps().equals(Civilization.HOUSE)) goals.remove(a);
        next.put(a, tick + 1);
    }

    void building(Agent agent, int step, String progress) {
        if (mode(agent).equals("civilization")) {
            obstacles.remove(agent);
            goals.put(agent, new Civilization.Goal("Build a shared home", Civilization.HOUSE, step, progress, ""));
        }
    }

    String review(Agent agent, int tick) {
        if (reviews.getOrDefault(agent, 0) >= 3 || tick - lastReview.getOrDefault(agent, -1200) < 1200) return null;
        var trigger = triggers.remove(agent);
        if (trigger != null) {
            reviews.merge(agent, 1, Integer::sum);
            lastReview.put(agent, tick);
        }
        return trigger;
    }

    void outcome(Tasks.Completion result, int tick) {
        endgame.outcome(result, tick);
        if (independent(result.agent()) && !result.status().equals("cancelled")) {
            triggers.put(result.agent(), result.status().equals("failed") ? "task_failed" : "task_completed");
        }
        boolean failed = result.status().equals("failed");
        int attempts = failed ? failures.merge(result.agent(), 1, Integer::sum) : 0;
        if (!failed) failures.remove(result.agent());
        else if (DeadStair.says(result.detail())) deadStairs.computeIfAbsent(result.agent(), ignored -> new DeadStair()).failed(tick);
        if (mode(result.agent()).equals("civilization")) {
            if (failed) {
                obstacles.put(result.agent(), result.detail());
                if (result.detail().startsWith("prospecting") || result.detail().startsWith("installing")
                        || attempts >= 2 && !result.detail().startsWith("scouting a different route")) turns.merge(result.agent(), 1, Integer::sum);
            } else obstacles.remove(result.agent());
            var trail = trails.get(result.agent());
            if (trail != null) rememberTrip(result.agent(), trail);
            // Each failed resource or landing has its own cooldown. Keep the worker available
            // for a different assignment, with a bounded backoff for instant failures.
            next.put(result.agent(), tick + (failed ? Math.min(40, 5 * attempts) : 1));
        } else next.put(result.agent(), tick + (failed ? 400 * attempts : 100));
    }

    /** Whether a search for the stairs has just ended here without a way out. */
    private boolean deadStair(Agent agent, EntityPlayerMPFake player) {
        var stair = deadStairs.get(agent);
        return stair != null && stair.near(player.getBlockX(), player.getBlockY(), player.getBlockZ(), server.getTickCount());
    }

    /** Keep a stranded surface worker ahead of chores, timber gifts and scouting.
     * Miners still own their recorded waypoints, including right after login. */
    Skill clearStairs(Agent agent, EntityPlayerMPFake player, Tasks tasks, Settlement settlement) {
        if (!mode(agent).equals("civilization") || !player.onGround() || !Farm.ready(player)
                || player.level() != player.level().getServer().overworld()) return null;
        var release = Excavate.freeFeet(player, tasks.claims());
        if (release != null) {
            goals.put(agent, new Civilization.Goal("Free my feet",
                    List.of("Clear the fallen block", "Recheck the way out"), 0,
                    "Loose material is blocking my legs", ""));
            obstacles.remove(agent);
            return release;
        }
        if (failures.getOrDefault(agent, 0) % 3 == 2) {
            var exit = tasks.homes.leave(player);
            if (exit != null) {
                goals.put(agent, new Civilization.Goal("Leave the house", List.of("Use the front door"), 0, "Blocked indoors", ""));
                return exit;
            }
        }
        if (tasks.claims().building(player.blockPosition())) {
            int failuresHere = failures.getOrDefault(agent, 0);
            if (failuresHere < 2 || failuresHere % 3 != 2) return null;
            var exit = tasks.furnishings.leaveRoom(agent, player, tasks, settlement);
            if (exit != null) goals.put(agent, new Civilization.Goal("Leave the house",
                    List.of("Recover my footing", "Use the front door"), 0, "Blocked indoors", ""));
            return exit;
        }
        boolean queue = LoadedReturn.hasClimberBelow(player);
        int attempts = failures.getOrDefault(agent, 0);
        var trail = trails.get(agent);
        // A paid ascent can cross from stone into a soil bank. Make room
        // before alternating between a failed return and the same cut.
        if (attempts > 0 && player.getInventory().getFreeSlot() < 0
                && obstacles.getOrDefault(agent, "").endsWith("need inventory space")
                && (CaveAscent.underBank(player) || trail != null && trail.returning())) {
            var room = MineStore.makeRoom(player, tasks);
            if (room != null) {
                packRock(agent, "Freeing a slot for the climb");
                return room;
            }
        }
        // A working breadcrumb trail has priority. If a turn stays blocked
        // after two retraces, follow the currently visible ascent instead.
        // If both the saved stair and that local search failed, do not
        // immediately walk back down to the same broken waypoint.
        var broken = trail != null && trail.active() ? trail.last() : null;
        if (trail != null && trail.blockedReturn(attempts, obstacles.getOrDefault(agent, ""))) {
            if (player.getBlockY() < HomeStores.SURFACE && MinerWay.around(player, trail, broken)) {
                var other = trail.retrace(tasks, player, false, true);
                if (other != null) {
                    goals.put(agent, other.goal());
                    return other.action();
                }
            }
            var rescue = CaveAscent.rescue(player, tasks, turns.merge(agent, 1, Integer::sum), true);
            if (rescue != null) {
                goals.put(agent, new Civilization.Goal("Reconnect the mine exit",
                        List.of("Reach higher ground", "Recheck the return route"), 0,
                        "Both the recorded and visible stairs were blocked", ""));
                return trail.active() ? rescue.reconnect(trail) : rescue;
            }
        }
        // A lost branch before the first house has no home to haul to.
        // Give a deep miner with a full gem load the same local stair
        // search as a miner who reached the end of a recorded tunnel.
        boolean lostLoad = settlement.completed().isEmpty() && player.getBlockY() < 50
                && Civilization.miner(agent) && canShare(agent) && player.getInventory().countItem(Items.DIAMOND) > 0
                && Prospect.packHeavy(player);
        if (!CaveAscent.minePassage(player) && !(CaveAscent.underBank(player)
                && (attempts > 0 || queue || lostLoad))
                && !(lostLoad && player.getBlockY() < 0 && CaveAscent.passageWalls(player))) return null;
        if (trail == null) trail = trails.computeIfAbsent(agent, a -> restore(a, player.blockPosition()));
        boolean stalledTrail = trail.returning() && attempts >= 2
                && obstacles.getOrDefault(agent, "").startsWith("returning from the mine");
        if (trail.active() && !stalledTrail) return null;
        // A supply trip may end at a waypoint still under the mountain.
        // Continue up the visible stairs before mining or refitting.
        boolean clearTrip = stalledTrail || trail.restock() || lostLoad;
        if (!clearTrip && Civilization.miner(agent) && !queue) return null;
        // A natural alcove can be a dead end. Even a visible queue must not
        // preempt the route watchdog indefinitely when the leader cannot move.
        if (attempts >= 2 && attempts % 3 == 2) return null;
        if (deadStair(agent, player)) return null;
        BlockPos at = tasks.claims().meetingPoint();
        if (at == null) at = player.blockPosition();
        if (!settlement.completed().isEmpty()) {
            var home = settlement.completed().getFirst();
            at = new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2);
        }
        goals.put(agent, new Civilization.Goal("Return to the surface",
                List.of("Climb the existing stairs", "Rejoin the settlement"), 0,
                "Clearing the mine passage before outdoor work", ""));
        obstacles.remove(agent);
        if (!settlement.completed().isEmpty() && Civilization.miner(agent)
                && (player.getInventory().getFreeSlot() < 0 || Prospect.packHeavy(player)))
            return new LoadedReturn(tasks, at).fromTunnel(trail.tunnelSide());
        return LoadedReturn.passage(tasks, at, settlement.completed().isEmpty()).fromTunnel(trail.tunnelSide()).orUp();
    }

    /** One low-cost decision per idle opportunity. Goals are inventory thresholds, never endless gathering. */
    Skill choose(Agent agent, EntityPlayerMPFake player, Tasks tasks, Settlement settlement, boolean defense,
                 boolean spareBuilders) {
        // The chores below assume the Overworld. Anywhere else they only send a worker further from its portal.
        if (player.level().dimension() == net.minecraft.world.level.Level.END) {
            var back = endgame.end(agent, player);
            if (back == null) return null;
            goals.put(agent, back.goal());
            obstacles.remove(agent);
            return back.action();
        }
        if (player.level().dimension() == net.minecraft.world.level.Level.NETHER) {
            var back = endgame.nether(agent, player, tasks);
            if (back == null) return null;
            goals.put(agent, back.goal());
            obstacles.remove(agent);
            return back.action();
        }
        endgame.home(agent);
        if (mode(agent).equals("civilization") && Farm.ready(player) && player.onGround()
                && player.level() == server.overworld() && !requests.containsKey(agent)) {
            var previous = attempts.get(agent);
            int tick = server.getTickCount();
            int changes = player.getInventory().getTimesChanged();
            var here = player.blockPosition();
            if (previous == null || previous.inventory() != changes || here.distSqr(previous.origin()) > 9) {
                attempts.put(agent, new Attempt(here, tick, changes));
            } else if (tick - previous.tick() > 400 && failures.getOrDefault(agent, 0) >= 2) {
                attempts.remove(agent);
                int direction = turns.merge(agent, 1, Integer::sum);
                // A pair of failed turns beside lava does not mean we lost
                // the mine. Back up on the dry treads before considering an
                // expensive escape shaft that can exhaust the ore pick.
                var recorded = trails.get(agent);
                Skill rescue = recorded == null ? null : recorded.backtrack(tasks, player);
                // A full pack may need the paid haul cuts after two
                // obstructed approaches. Keep those checks on the watchdog
                // route too, without interrupting an active breadcrumb trail.
                if (rescue == null && (recorded == null || !recorded.active())
                        && settlement.completed().isEmpty() && canShare(agent))
                    rescue = siteRetries.computeIfAbsent(agent, ignored -> new LoadedReturn.SiteRetry())
                            .plan(tasks, player, tasks.claims().meetingPoint());
                if (rescue == null) rescue = CaveAscent.rescue(player, tasks, direction);
                if (rescue == null && !onExpedition(agent)) rescue = new Relocate(tasks.claims());
                if (rescue != null) {
                    goals.put(agent, new Civilization.Goal("Leave the blocked route",
                            List.of("Find another approach", "Resume work"), 0, "Repeated attempts at the same spot", ""));
                    obstacles.remove(agent);
                    return rescue;
                }
            }
        }
        if (independent(agent) && !onExpedition(agent)) {
            var pickup = tasks.claims().timberDrops.plan(player, tasks.claims());
            if (pickup != null) {
                goals.put(agent, new Civilization.Goal("Recover cut timber",
                        List.of("Return to the tree", "Pick up my logs"), 0, "Checking my last harvest", ""));
                obstacles.remove(agent);
                return pickup;
            }
            Skill finish = tasks.claims().treetops.resume(player, tasks.claims());
            boolean mine = finish != null;
            if (!mine && canShare(agent)) finish = tasks.claims().treetops.help(player, tasks.claims());
            if (finish != null) {
                goals.put(agent, new Civilization.Goal(mine ? "Finish my tree" : "Finish a tree",
                        List.of("Return to the trunk", "Clear the crown", "Recover the logs"), 0,
                        mine ? "Checking my unfinished harvest" : "Clearing a crown that was left hanging", ""));
                obstacles.remove(agent);
                return finish;
            }
        }
        var inv = player.getInventory();
        int logs = 0;
        int boards = 0;
        boolean pick = false;
        for (var stack : inv.getNonEquipmentItems()) {
            if (stack.is(net.minecraft.tags.ItemTags.LOGS)) logs += stack.getCount();
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS)) boards += stack.getCount();
            if (stack.is(net.minecraft.tags.ItemTags.PICKAXES) && FieldTools.usable(stack)) pick = true;
        }
        var preference = priority(agent);
        int retries = failures.getOrDefault(agent, 0);
        if (mode(agent).equals("civilization") && preference.equals("balanced")
                && player.level() == player.level().getServer().overworld()) {
            var exit = ShelterExit.plan(player, settlement, tasks.claims());
            if (exit != null && retries < 3) {
                goals.put(agent, exit.goal());
                obstacles.remove(agent);
                return exit.action();
            }
            if (Provisions.count(player) == 0 && Provisions.nearby(player, 12) != null && retries == 0) {
                goals.put(agent, new Civilization.Goal("Collect food", List.of("Approach a visible meal", "Pick it up"),
                        0, "Saving provisions", ""));
                return new Provisions(tasks.claims(), false);
            }
            var trail = trails.computeIfAbsent(agent, a -> restore(a, player.blockPosition()));
            if (!trail.active() && !requests.containsKey(agent)) {
                var reports = tasks.claims().vision;
                var visit = reports.villages.plan(player, tasks, defense);
                if (visit == null) visit = reports.pyramids.plan(player, tasks);
                if (visit == null) visit = reports.treasure.plan(player, tasks);
                if (visit != null) {
                    goals.put(agent, new Civilization.Goal("Collect nearby supplies", List.of(visit.detail()),
                            0, "Checking a reported source", ""));
                    obstacles.remove(agent);
                    return visit;
                }
            }
            // A woodcutting trip can end up on the same underground landing as an ore haul.
            // Take the visible stairs first. Never authorize a quarry cut for this trip.
            if (!trail.active() && !settlement.completed().isEmpty() && player.onGround() && Farm.ready(player)
                    && (!Civilization.miner(agent) || inv.getFreeSlot() >= 0)) {
                var home = settlement.completed().getFirst();
                var at = new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2);
                int returnRange = Civilization.miner(agent) ? 96 : 128;
                int rise = at.getY() - player.getBlockY();
                double horizontalSquared = player.blockPosition().atY(at.getY()).distSqr(at);
                boolean timber = !Civilization.miner(agent) && (logs >= 5 || boards >= 16);
                if (LoadedReturn.Evidence.inStairRange(rise, horizontalSquared, returnRange)
                        && CaveAscent.rockAbove(player) && !deadStair(agent, player) && (timber || retries < 2 || retries % 3 == 0)
                        && (!Civilization.miner(agent) || !pick || retries > 0 || LoadedReturn.hasClimberBelow(player))) {
                    goals.put(agent, new Civilization.Goal("Return to the surface",
                            List.of("Climb the existing stairs", "Rejoin the settlement"), 0,
                            "Looking for higher ground on the way home", ""));
                    obstacles.remove(agent);
                    return LoadedReturn.stairs(tasks, at).orUp();
                }
            }
            if (!trail.active() && retries >= 2 && (retries == 2 || retries % 5 == 0)) {
                var climb = LedgeExit.plan(player, tasks);
                if (climb != null) {
                    goals.put(agent, new Civilization.Goal("Get off the ledge",
                            List.of("Climb using carried blocks", "Step onto the bank"), 0, "No usable route", ""));
                    obstacles.remove(agent);
                    return climb;
                }
                if (!CaveAscent.underBank(player) && Farm.ready(player)
                        && player.getHealth() >= 12 && player.getFoodData().getFoodLevel() > 8) {
                    var watch = tasks.claims().vision.patrol(player, player.blockPosition(), tasks.claims());
                    if (watch != null) {
                        goals.put(agent, new Civilization.Goal("Find another approach",
                                List.of("Walk to open ground", "Check nearby supplies"), 0, watch.detail(), ""));
                        obstacles.remove(agent);
                        return watch;
                    }
                }
            }
            if (!trail.active() && retries > 0 && retries < 4) {
                var exitBank = CaveAscent.bankExit(player, tasks,
                        Civilization.heading(agent, agent.slot().hashCode() + retries), obstacles.get(agent));
                if (exitBank != null) {
                    goals.put(agent, exitBank.goal());
                    obstacles.remove(agent);
                    return exitBank.action();
                }
            }
            if (Civilization.miner(agent) && !trail.active() && retries > 0) {
                var escape = CaveAscent.strandedMiner(player, tasks,
                        Civilization.heading(agent, turns.getOrDefault(agent, 0)), obstacles.get(agent));
                if (escape != null) {
                    goals.put(agent, escape.goal());
                    obstacles.remove(agent);
                    return escape.action();
                }
            }
            if (!Civilization.miner(agent) && !trail.active() && retries < 3) {
                var ascent = CaveAscent.plan(player, tasks, settlement, home(agent));
                if (ascent != null) {
                    goals.put(agent, ascent.goal());
                    return ascent.action();
                }
            }
            int bearing = turns.getOrDefault(agent, 0);
            // Once the first house is finished, off-duty builders can earn
            // their own suit. Keep the growers in town, and let a miner
            // already on a descent finish even when another house starts.
            boolean gearShift = !Civilization.miner(agent) && (trail.miningOre()
                    || spareBuilders && !trail.active() && !VillageWork.grower(agent)
                    && !requests.containsKey(agent) && !tasks.claims().inYard(player.blockPosition())
                    && player.getHealth() >= 14 && player.getFoodData().getFoodLevel() >= 14
                    && !FieldKit.missing(player, true).isEmpty());
            boolean oreShift = Civilization.miner(agent) || gearShift;
            trail.owe(inv.countItem(Items.DIAMOND) > 0 && FieldKit.diamondPick(player) ? CrewGems.owed(player, tasks.storage()) : 0);
            if (trail.active() && !trail.returning() && oreShift
                    && FieldKit.gemOrder(player, defense, trail.owed()) != null
                    && (!FieldKit.diamondPick(player) || !trail.shouldBank(player))
                    && player.getHealth() > 12 && player.getFoodData().getFoodLevel() > 11
                    && inv.getFreeSlot() >= 0 && retries < 2) {
                var kit = FieldKit.plan(agent, player, tasks, Civilization.heading(agent, bearing), trail, defense, retries);
                if (kit != null) {
                    goals.put(agent, kit.goal());
                    obstacles.remove(agent);
                    return kit.action();
                }
            }
            // Three seconds a log with bare hands, and nothing to meet the first skeleton with.
            var ready = defense && retries == 0 && !trail.active() ? Armory.firstTools(player, tasks) : null;
            if (ready != null) {
                // At dusk the cheaper blade can leave a full log in reserve. Keep the
                // starter axe if the night recipe would spend that reserve.
                if (!requests.containsKey(agent) && ready.action() instanceof Armory tool && tool.recipe().equals("wooden_axe")) {
                    var blade = Armory.prepare(agent, player, tasks);
                    if (blade != null) ready = blade;
                }
                goals.put(agent, ready.goal());
                obstacles.remove(agent);
                return ready.action();
            }
            var meal = retries == 0 ? fieldMeal.plan(agent, player, tasks, trail, Civilization.heading(agent, bearing)) : null;
            if (meal != null) {
                goals.put(agent, meal.goal());
                obstacles.remove(agent);
                return meal.action();
            }
            if (trail.shouldBank(player)) {
                boolean begins = !trail.returning();
                var homeward = trail.retrace(tasks, player, true, false);
                if (homeward != null) {
                    if (begins) Olympus.LOG.info("event=gems_home agent={} at={} gems={} owed={}", player.getScoreboardName(),
                            player.blockPosition().toShortString(), inv.countItem(Items.DIAMOND), trail.owed());
                    goals.put(agent, homeward.goal());
                    return homeward.action();
                }
            }
            if (trail.active() && !trail.returning() && retries < 2 && oreShift) {
                var stash = tasks.mineStore.stash(agent, player, tasks, trail);
                if (stash != null) {
                    goals.put(agent, new Civilization.Goal("Store tunnel supplies",
                            List.of("Make room for ore", "Continue mining"), 0, stash.detail(), ""));
                    obstacles.remove(agent);
                    return stash;
                }
            }
            // Hundreds of treads up and down again for a pack of plain rock. This far down it goes over the shoulder.
            if (trail.active() && !trail.returning() && retries < 2 && oreShift && player.getBlockY() < DEEP
                    && trail.length() >= LONG_STAIR && player.onGround() && Farm.ready(player) && ShedRubble.needed(player)) {
                goals.put(agent, new Civilization.Goal("Make room for ore", List.of("Throw out surplus rock", "Continue mining"),
                        0, "A stack of stone stays", ""));
                obstacles.remove(agent);
                return new ShedRubble(behind(player, trail));
            }
            if (oreShift) {
                var bank = trail.bankLoad(tasks, player);
                if (bank != null) {
                    goals.put(agent, bank.goal());
                    return bank.action();
                }
                if (!trail.active() && retries < 2 && Prospect.packHeavy(player)) {
                    var cache = MineCache.exit(tasks, player, Civilization.heading(agent, bearing));
                    if (cache != null) {
                        goals.put(agent, new Civilization.Goal("Unload at a blocked mine exit",
                                List.of("Store loose rock", "Keep ore and gear"), 0, cache.detail(), ""));
                        return cache;
                    }
                }
            }
            var protection = armory.plan(agent, player, tasks, trail, bearing, retries, defense, gearShift);
            if (protection == null && defense && retries == 0 && !trail.active() && !requests.containsKey(agent))
                protection = Armory.prepare(agent, player, tasks);
            if (protection != null) {
                goals.put(agent, protection.goal());
                obstacles.remove(agent);
                return protection.action();
            }
            // Only a new autonomous shift can wait for a ration. Keep
            // active return paths, explicit orders and starter work clear.
            if (Civilization.miner(agent) && canShare(agent)) {
                var rest = mineRest.plan(agent, player, tasks, settlement);
                if (rest != null) {
                    goals.put(agent, rest.goal());
                    obstacles.remove(agent);
                    return rest.action();
                }
            }
            if (!trail.active() && retries < 3 && !onExpedition(agent) && !requests.containsKey(agent)) {
                var help = village.helpFields(agent,player,tasks);
                if (help != null) {
                    goals.put(agent, new Civilization.Goal("Grow food for the village",
                            List.of("Visit a planted field", "Feed wheat or harvest and bake"),0,help.detail(),""));
                    return help;
                }
            }
            if (!Civilization.miner(agent) && trail.active()) {
                var shift = village.outfit(agent, player, tasks, settlement, bearing, retries, trail, defense);
                if (shift != null) {
                    goals.put(agent, shift.goal());
                    return shift.action();
                }
            }
            if (!trail.active() && retries < 3) {
                var provisions = game.choose(agent, player, tasks, settlement, defense);
                if (provisions != null) {
                    goals.put(agent, provisions.goal());
                    obstacles.remove(agent);
                    return provisions.action();
                }
            }
            boolean loadedMiner = (oreShift || trail.restock() && inv.countItem(Items.DIAMOND) > 0)
                    && !settlement.completed().isEmpty() && !hauls.computeIfAbsent(agent, ignored -> new HaulRounds()).resting(server.getTickCount())
                    && (inv.getFreeSlot() < 0 || Prospect.packHeavy(player)
                    || trail.restock() && (Prospect.stone(player) >= 192 || inv.countItem(Items.DIAMOND) > 0)
                    || LoadedReturn.Evidence.endShift(settlement.completed().getFirst().y() - player.getBlockY(),
                            player.getFoodData().getFoodLevel(), inv.countItem(Items.DIAMOND), Prospect.stone(player)));
            // A full storeroom used to send the miner back and forth across
            // the regroup radius with the same load on every trip.
            if (loadedMiner && !trail.active() && retries < 3 && Prospect.packHeavy(player)
                    && !CaveAscent.underBank(player)) {
                var unload = tasks.mineStore.unload(agent,player,tasks,trail);
                if (unload != null) {
                    goals.put(agent, new Civilization.Goal("Store surplus rock",
                            List.of("Share the overflow chest", "Make room for ore"), 0,
                            "Unloading the last mining trip", ""));
                    return unload;
                }
            }
            if (!trail.active() && settlement.completed().isEmpty() && home(agent) == null
                    && player.level().getServer().isUnderSpawnProtection(player.level(), player.blockPosition(), player)
                    && player.onGround() && Farm.ready(player)) {
                var yard = tasks.claims().meetingPoint();
                int now = player.level().getServer().getTickCount();
                if (yard != null && now >= rallied.getOrDefault(agent, 0) && yard.distSqr(player.blockPosition()) > 8 * 8) {
                    rallied.put(agent, now + 100);
                    goals.put(agent, new Civilization.Goal("Leave protected spawn",
                            List.of("Walk toward the crew", "Set up tools outside spawn"), 0,
                            "Meeting near " + yard.toShortString(), ""));
                    return ForestReturn.homeward(tasks, player, yard, 6);
                }
            }
            if ((!oreShift || loadedMiner) && !trail.active()) {
                var point = assembly.computeIfAbsent(agent, key -> player.blockPosition().immutable());
                boolean fallback = false;
                if (home(agent) != null && home(agent).dimension().equals(player.level().dimension().identifier().toString()))
                    point = home(agent).position();
                else if (!settlement.completed().isEmpty()) {
                    var home = settlement.completed().getFirst();
                    point = new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2);
                }
                else if (player.level().getServer().isUnderSpawnProtection(player.level(), point, player)) {
                    // The first assembly location may be the player's original spawn.
                    // Don't haul wood back to a place where the table can't be installed.
                    var yard = tasks.claims().meetingPoint();
                    point = yard == null ? player.blockPosition() : yard;
                } else fallback = true;
                int tick = player.level().getServer().getTickCount();
                double distance = player.blockPosition().distSqr(point);
                // A worker beginning a shift at a quarry should finish the local job before hauling.
                // Only a trip away from its starting point (or a failed approach) calls for a short leash.
                boolean travelled = assembly.get(agent).distSqr(player.blockPosition()) >= 12 * 12;
                boolean loaded = logs >= 5 || boards >= 16 || Prospect.stone(player) >= 12;
                // A miner directly under the settlement can still have many stairs left.
                // Hand off to storage once the approach is on the settlement's level.
                boolean belowHome = loadedMiner && LoadedReturn.Evidence.below(player.getBlockY(), point.getY());
                int radius = loadedMiner || travelled && loaded || retries >= 2 ? 24 : 56;
                int rise = point.getY() - player.getBlockY();
                double span = player.blockPosition().atY(point.getY()).distSqr(point);
                boolean localExit = belowHome && LoadedReturn.Evidence.needsLocalExit(rise, span,
                        player.getBlockY() < 48 || CaveAscent.underBank(player));
                boolean inRange = distance <= REGROUP_RANGE * REGROUP_RANGE || localExit || loadedMiner
                        && (LoadedReturn.Evidence.inHaulRange(rise, span)
                        || (trail.restock() || inv.countItem(Items.DIAMOND) > 0)
                        && Math.abs(rise) <= 64 && span <= 512 * 512);
                boolean regroup = (belowHome || distance > radius * radius) && inRange && tick >= rallied.getOrDefault(agent, 0);
                // Leave a distant site approach to dispatch. Keep the assembly and cooldown intact.
                if (regroup && fallback && !loaded && canShare(agent)
                        && staleAssembly(tasks.claims(), point, player.blockPosition(), radius)) regroup = false;
                if (regroup) {
                    // The same way home from the same landing, again and again. The rock is not worth it: lighten the
                    // load and go back to mining from here. A later trip starts somewhere else.
                    if (belowHome && loadedMiner && player.getBlockY() < 48 && hauls.get(agent).begins(player.getBlockX(),
                            player.getBlockY(), player.getBlockZ(), tick)) {
                        Olympus.LOG.info("event=haul_dropped agent={} at={} stone={} gems={}", player.getScoreboardName(),
                                player.blockPosition().toShortString(), Prospect.stone(player), inv.countItem(Items.DIAMOND));
                        if (ShedRubble.loaded(player)) {
                            goals.put(agent, new Civilization.Goal("Lighten the load", List.of("Throw out surplus rock",
                                    "Look for another way"), 0, "No way home from here with all this", ""));
                            obstacles.remove(agent);
                            return new ShedRubble(behind(player, trail)).everything();
                        }
                    }
                    rallied.put(agent, tick + (loadedMiner ? 80 : 900));
                    goals.put(agent, new Civilization.Goal("Regroup at the settlement",
                            List.of("Walk back with supplies", "Check the next household job"), 0,
                            "Meeting point " + point.toShortString(), ""));
                    obstacles.remove(agent);
                    if (localExit) return LoadedReturn.passage(tasks, point, true).fromTunnel(trail.tunnelSide()).orUp();
                    return loadedMiner ? new LoadedReturn(tasks, point).fromTunnel(trail.tunnelSide())
                            : ForestReturn.homeward(tasks, player, point, 8);
                }
            }
            if (!trail.active() && !settlement.completed().isEmpty()) {
                if (FieldTools.spare(player) >= 0) {
                    var stow = tasks.furnishings.store(agent, player, tasks, settlement);
                    if (stow != null) {
                        goals.put(agent, stow.goal());
                        return stow.action();
                    }
                }
                // Bring usable materials inside before depositing them or landscaping
                // the entrance. Leave a heavily loaded miner's handoff uninterrupted.
                if (!loadedMiner) {
                    var fitting = tasks.furnishings.plan(agent, player, tasks, settlement, defense);
                    if (fitting != null) {
                        goals.put(agent, fitting.goal());
                        obstacles.remove(agent);
                        return fitting.action();
                    }
                }
                var deposit = tasks.furnishings.store(agent, player, tasks, settlement);
                if (deposit != null) {
                    goals.put(agent, deposit.goal());
                    obstacles.remove(agent);
                    return deposit.action();
                }
            }
            if (oreShift && !trail.active() && retries < 3 && Prospect.packHeavy(player)) {
                var unload = tasks.mineStore.unload(agent, player, tasks, trail);
                if (unload != null) {
                    goals.put(agent, new Civilization.Goal("Stock the mine entrance",
                            List.of("Deposit spare rock in shared storage"), 0, "Save space for ore", ""));
                    return unload;
                }
            }
            if (oreShift && !trail.active() && Prospect.packHeavy(player)) {
                // After a restart there can be neither a recorded ascent nor a
                // finished storeroom. Use the crew's reserved yard only when
                // local unloading and explicit assignments did not take over.
                if (settlement.completed().isEmpty() && canShare(agent)
                        && server.getTickCount() >= rallied.getOrDefault(agent, 0)) {
                    var yard = tasks.claims().meetingPoint();
                    var haul = siteRetries.computeIfAbsent(agent, ignored -> new LoadedReturn.SiteRetry())
                            .plan(tasks, player, yard);
                    if (haul != null) {
                        rallied.put(agent, server.getTickCount() + 80);
                        goals.put(agent, new Civilization.Goal("Bring mining supplies to the crew",
                                List.of("Leave the mine", "Reach the work site"), 0,
                                "Meeting near " + yard.toShortString(), ""));
                        return haul.fromTunnel(trail.tunnelSide());
                    }
                }
                // No trail, local deposit or route to the surface. A lost miner may
                // still have the rock to climb out before the first house exists.
                int now = server.getTickCount();
                if (canShare(agent) && now >= shaftRetry.getOrDefault(agent, 0)) {
                    var shaft = ChestAscent.start(player, tasks.claims());
                    if (shaft != null) {
                        shaftRetry.put(agent, now + 200);
                        goals.put(agent, new Civilization.Goal("Unload mining supplies",
                                List.of("Mine up to the surface", "Find shared storage"), 0,
                                "Climbing with spare rock", ""));
                        return shaft;
                    }
                }
                goals.put(agent, new Civilization.Goal("Unload mining supplies",
                        List.of("Return to shared storage", "Deposit spare stone"), 0,
                        "Saving the last slots for ore", "No accessible shared chest"));
                return null;
            }
            // Save a full planting batch before committing the gardener to field work.
            boolean grower = VillageWork.grower(agent);
            // The two foresters can still make the first lumber delivery
            // before joining the mine. Keep the posts and take a visible
            // ore first. Don't hold a miner for another failed tree search.
            if (!trail.active() && settlement.completed().isEmpty() && retries < 2
                    && logs >= 12 && boards >= 16 && boards < 32 && pick
                    && LumberReserve.forRole(agent.slot()).minimum() == 12
                    && FieldTools.redundant(player, "stone_axe")) {
                var shift = village.restock(agent, player, tasks, logs, boards, retries, trail);
                if (shift != null) {
                    goals.put(agent, shift.goal());
                    obstacles.remove(agent);
                    return shift.action();
                }
            }
            boolean seedTrip = !agent.slot().equals("Artemis") || logs >= 12 && boards >= 16
                    || RiversideGarden.seeds(player) >= GardenLayout.SEEDS || !village.gardenFor(agent).sown().isEmpty();
            if (grower && seedTrip && (Cultivate.tool(player, true, 1) >= 0 || KitchenGarden.canBegin(player, boards, logs))
                    && (retries == 0 || retries % 4 != 0)) {
                var field = village.gardenFor(agent).plan(agent, player, tasks, bearing);
                if (field.action() != null) {
                    goals.put(agent, field.goal());
                    obstacles.remove(agent);
                    return field.action();
                }
            }
            var kit = FieldKit.plan(agent, player, tasks, Civilization.heading(agent, bearing), trail, defense, retries, gearShift);
            if (kit != null) {
                goals.put(agent, kit.goal());
                obstacles.remove(agent);
                return kit.action();
            }
            if (gearShift) {
                var stock = trail.active() || retries > 0 ? null : tasks.stockpile.next(player, tasks);
                if (stock != null) {
                    goals.put(agent, Stockpile.goal());
                    obstacles.remove(agent);
                    return stock;
                }
                var expedition = Civilization.diamonds(agent, player, tasks, retries, bearing, trail, landmarks);
                if (expedition.action() != null) {
                    goals.put(agent, expedition.goal());
                    obstacles.remove(agent);
                    return expedition.action();
                }
            }
            if (!trail.active() && retries == 0) {
                var quest = endgame.plan(agent, player, tasks, settlement, defense);
                if (quest != null) {
                    goals.put(agent, quest.goal());
                    obstacles.remove(agent);
                    return quest.action();
                }
            }
            if (!Civilization.miner(agent)) {
                // Toolmaking should help the crew found a home even when the first site is rejected.
                if (!trail.active() && retries < 2 && !tasks.claims().inYard(player.blockPosition())
                        && (pick || Prospect.stone(player) >= 3) && (boards >= 6 || inv.countItem(Items.STICK) >= 2)
                        && (!FieldTools.redundant(player, "stone_pickaxe") || !FieldTools.redundant(player, "stone_axe"))) {
                    var nextTool = village.outfit(agent, player, tasks, settlement, bearing, retries, trail, defense);
                    if (nextTool != null) {
                        goals.put(agent, nextTool.goal());
                        return nextTool.action();
                    }
                }
                // The garden has had its turn above. A gardener with boards to spare needs an axe and a pick like anyone.
                if (defense) {
                    var tools = village.firstTools(agent, player, tasks, trail, bearing, retries, boards, pick);
                    if (tools != null) {
                        goals.put(agent, tools.goal());
                        obstacles.remove(agent);
                        return tools.action();
                    }
                }
                var lighting = porch.plan(player, tasks, settlement, logs, boards);
                if (lighting != null) {
                    goals.put(agent, lighting.goal());
                    obstacles.remove(agent);
                    return lighting.action();
                }
                var link = courtyard.plan(agent, player, tasks, settlement);
                if (link != null) {
                    goals.put(agent, link.goal());
                    obstacles.remove(agent);
                    return link.action();
                }
            }
            var tidy = trail.active() ? null : tasks.tidy.next(agent, player, tasks);
            if (tidy != null) {
                goals.put(agent, TidyStores.goal());
                obstacles.remove(agent);
                return tidy;
            }
            var decision = Civilization.plan(agent, player, tasks, retries, bearing, trail, false, landmarks);
            if (decision.action() == null && !Civilization.miner(agent)) {
                var contribution = commons.next(agent, player, tasks, settlement);
                if (contribution != null) decision = contribution;
                else {
                    boolean independentShift = settlement.pending() == 0 && (defense || !settlement.completed().isEmpty());
                    var shift = !independentShift || settlement.completed().isEmpty() ? null
                            : village.next(agent, player, tasks, bearing, retries, defense);
                    // Finish a partly stocked masonry or tool run before leaving the ledge for timber.
                    boolean finishingStone = independentShift && retries == 0 && Prospect.stone(player) >= 3;
                    if (shift == null && finishingStone)
                        shift = village.outfit(agent, player, tasks, settlement, bearing, retries, trail, defense);
                    if (shift == null) shift = village.restock(agent, player, tasks, logs, boards, retries, trail);
                    if (shift == null && independentShift && !finishingStone)
                        shift = village.outfit(agent, player, tasks, settlement, bearing, retries, trail, defense);
                    if (shift == null && pick && !trail.active() && defense && retries > 0
                            && player.getHealth() >= 12 && player.getFoodData().getFoodLevel() >= 10
                            && !tasks.claims().inYard(player.blockPosition()) && player.getInventory().getFreeSlot() >= 0) {
                        // A loaded worker can check a reported surface deposit while a timber patch recovers.
                        shift = landmarks.station(player, tasks, LandmarkBook.Kind.IRON);
                        if (shift == null && inv.countItem(Items.COAL) < 8)
                            shift = landmarks.station(player, tasks, LandmarkBook.Kind.COAL);
                    }
                    if (shift != null) decision = shift;
                }
            }
            if (decision.action() == null && !Civilization.miner(agent) && !trail.active() && retries == 0 && !requests.containsKey(agent)) {
                var stock = tasks.stockpile.next(player, tasks);
                if (stock != null) decision = new Civilization.Decision(Stockpile.goal(), stock);
            }
            // Progression: a free crew member with its timber stocked and nothing else to do keeps playing like
            // a person (stone tools, iron, then diamonds on its own staircase) instead of idling or scouting.
            if (decision.action() == null && !Civilization.miner(agent) && pick && retries < 6
                    && (!grower || village.gardenFor(agent).site() == null || MealRun.portions(player) >= 2)
                    && player.getHealth() >= 12 && player.getFoodData().getFoodLevel() > 8
                    && !tasks.claims().inYard(player.blockPosition())) {
                var progress = Civilization.diamonds(agent, player, tasks, retries, bearing, trail, landmarks);
                if (progress.action() != null) decision = progress;
            }
            if (decision.action() == null && !trail.active() && !settlement.completed().isEmpty()
                    && player.getHealth() >= 12 && player.getFoodData().getFoodLevel() > 8
                    && Farm.ready(player) && !CaveAscent.minePassage(player)) {
                var home = settlement.completed().getFirst();
                var center = new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2);
                var watch = tasks.claims().vision.patrol(player, center, tasks.claims());
                if (watch != null) decision = new Civilization.Decision(new Civilization.Goal("Scout around home",
                        List.of("Check a new viewpoint", "Share the visible resources"), 0, watch.detail(), ""), watch);
            }
            goals.put(agent, decision.goal());
            obstacles.remove(agent);
            return decision.action();
        }
        if (mode(agent).equals("civilization")) {
            if (preference.equals("wood")) {
                goals.put(agent, new Civilization.Goal("Gather timber", List.of("Collect eight logs"), logs >= 8 ? 1 : 0,
                        logs + "/8 logs", ""));
            } else if (preference.equals("tools") || preference.equals("stone")) {
                int stone = inv.countItem(Items.COBBLESTONE);
                boolean quarry = preference.equals("stone");
                var steps = quarry ? List.of("Prepare lumber", "Make a pickaxe", "Mine eight cobblestone")
                        : List.of("Prepare lumber", "Make a pickaxe");
                int step = pick ? quarry && stone >= 8 ? 3 : 2 : boards + logs * 4 >= 3 ? 1 : 0;
                goals.put(agent, new Civilization.Goal(quarry ? "Gather stone" : "Prepare tools", steps, step,
                        logs + " logs · " + boards + " boards · " + stone + " cobblestone", ""));
            }
        }
        if (preference.equals("wood")) return logs < 8 ? tasks.forage(agent, player, 8 - logs, retries) : null;
        if (pick && inv.countItem(Items.COBBLESTONE) < 8 && (preference.equals("stone")
                || preference.equals("balanced") && agent.slot().equals("Hades"))) {
            return tasks.quarry(8 - inv.countItem(Items.COBBLESTONE));
        }
        if (!pick && (preference.equals("tools") || preference.equals("stone"))) {
            boolean table = Workshop.visible(player, Blocks.CRAFTING_TABLE) != null;
            boolean carry = inv.countItem(Items.CRAFTING_TABLE) > 0;
            boolean sticks = inv.countItem(Items.STICK) >= 2;
            int required = 3 + (table || carry ? 0 : 4) + (sticks ? 0 : 2);
            if (boards + logs * 4 < required) return tasks.forage(agent, player, Math.ceilDiv(required - boards - logs * 4, 4), retries);
            if (boards < required) return tasks.craft("planks", Math.ceilDiv(required - boards, 4));
            if (!sticks) return tasks.craft("sticks", 1);
            return Workshop.craft(tasks, player, Civilization.heading(agent, retries), "wooden_pickaxe", 1);
        }
        if (preference.equals("balanced")) {
            if (boards + logs * 4 < 12) return tasks.forage(agent, player, Math.ceilDiv(12 - boards - logs * 4, 4), retries);
            if (boards < 8) return tasks.craft("planks", Math.ceilDiv(8 - boards, 4));
        }
        return null;
    }

    @Override public void close() {
        landmarks.close();
        trails.forEach(this::rememberTrip);
        fieldWriter.finish(Map.copyOf(fieldNotes));
        writer.finish(Map.copyOf(homes));
    }
}
