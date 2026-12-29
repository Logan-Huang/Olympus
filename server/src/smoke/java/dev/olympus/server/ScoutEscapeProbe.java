package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable flat-world regression for Tasks.escape(AGAIN). Four temporary enclosures open
 * when HoleWatch takes control. This isolates a succession of unproductive local escapes
 * from the difficulty of cutting out of a particular hillside. All travel is the scout's. */
public final class ScoutEscapeProbe implements SiteLab {
    private static final BlockPos ORIGIN = new BlockPos(300, SiteStage.FLOOR, 80);
    private static final boolean PAID = "paidCargo".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean CLAY = "clayCargo".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean CARGO = PAID || CLAY;
    private static final String LOG = PAID ? "mangrove_log" : "spruce_log";
    private static final int LOGS = PAID ? 1 : CLAY ? 46 : 64;
    private final List<Agent> crew = Roster.SLOTS.stream().limit(3).map(n -> new Agent(n, n)).toList();
    private final Map<Agent, UUID> jobs = new HashMap<>();
    private Tasks tasks;
    private SchematicBuild build;
    private Agent scout;
    private Skill worker;
    private MaterialTrip trip;
    private BlockPos home, pen, waypoint;
    private List<BlockPos> trail;
    private Vec3 previous;
    private int age, exits, turn, returned;
    private boolean escaping, retraced;
    private Map<String, Integer> sideDue;
    private int mined, picked, clay;
    private boolean withdrawn, missed;
    private int clayStops;
    private BlockPos clayAt;
    private boolean claySeen;

    @Override public int limit() { return 6000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (age == 0) {
            if (!SiteStage.here(server, crew)) return false;
            server.tickRateManager().setTickRate(100);
            for (int i = 0; i < crew.size(); i++) {
                var agent = crew.get(i);
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
                var p = player(server, agent);
                // Two crew members walk in while the third can dispatch from the yard.
                var feet = ORIGIN.offset(1 + 2 * i, 0, -2);
                if (CARGO && i < 2) feet = ORIGIN.offset(i == 0 ? -80 : 80, 0, -80);
                SiteStage.put(p, feet);
                // Hand-dig so no damaged tool changes its inventory key during the scout's trip.
                SiteStage.kit(p, Map.of("iron_axe", 1, "bread", 4));
            }
        }
        if (++age < 30) return false;
        if (build == null) {
            var cells = new short[CLAY ? 50 : 64];
            Arrays.fill(cells, (short) 1);
            if (CLAY) Arrays.fill(cells, LOGS, cells.length, (short) 2);
            var model = PAID ? new SchematicFile.Model("schem", 3, 1, 3,
                    List.of("minecraft:air", "minecraft:mangrove_log", "minecraft:sand", "minecraft:bricks"),
                    new short[]{1, 2, 2, 2, 2, 2, 2, 3, 3}, 9, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1)
                    : CLAY ? new SchematicFile.Model("schem", 10, 1, 5,
                    List.of("minecraft:air", "minecraft:spruce_log", "minecraft:bricks"),
                    cells, 50, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1)
                    : new SchematicFile.Model("schem", 8, 2, 4, List.of("minecraft:air", "minecraft:spruce_log"),
                    cells, 64, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
            var recipes = SchematicRecipes.capture(server);
            var plan = SchematicPlan.analyze("Studio-Site-Scout-Escape.schem", model, recipes, Map.of());
            build = new SchematicBuild(plan, ORIGIN, crew, tasks, new SchematicArchive(Path.of("scout-escape.json")), recipes, null);
            SiteStage.looked(build, "spruce_log", "mangrove_log");
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) if (!CARGO || !agent.equals(crew.getLast())) start(server, agent);
        } else if (CARGO && !jobs.containsKey(crew.getLast())) {
            // Let both distant workers enter their shifts before the yard worker counts the crew.
            start(server, crew.getLast());
        }
        if (returned > 0) return age - returned >= 20 && receipts();
        if (scout == null) {
            for (var agent : crew) {
                var job = tasks.job(agent);
                if (job == null) continue;
                MaterialTrip active = field(job.getClass(), job, "expedition");
                if (active == null) continue;
                scout = agent;
                worker = job;
                trip = active;
                home = field(MaterialTrip.class, trip, "home");
                check(trip.item().equals(LOG) && home.equals(player(server, agent).blockPosition()),
                        "Expected real " + LOG + " departure at the yard");
                if (CARGO) stageCargo(player(server, agent));
                break;
            }
            check(age < 600, "No wide expedition " + build.actions());
            if (scout == null) return false;
        }
        var p = player(server, scout);
        check(p != null && p.isAlive() && p.getHealth() == p.getMaxHealth() && Survival.allowed(scout, p)
                && p.getInventory().countItem(PAID ? Items.MANGROVE_LOG : Items.SPRUCE_LOG) == 0, "Unsafe scout or unexpected timber");
        check(tasks.current(scout, jobs.get(scout)) && tasks.assigned(scout, worker),
                "Lost original scout job at tick " + age + " after " + exits + " exits, escaping=" + escaping
                        + " missed=" + missed + " sand=" + p.getInventory().countItem(Items.SAND)
                        + " clayStops=" + clayStops + " balls=" + p.getInventory().countItem(Items.CLAY_BALL));
        if (CARGO) observeCargo(p);
        check(previous == null || previous.distanceToSqr(p.position()) < 4, "Discontinuous scout travel");
        previous = p.position();
        var feet = p.blockPosition();
        MaterialTrip active = field(worker.getClass(), worker, "expedition");
        if (active == null) {
            check(turn > 0 && retraced && home.distSqr(feet) <= 9 && trip.detail().startsWith("returned without " + LOG)
                    && build.verified() == 0 && build.due().getOrDefault(LOG, 0) == LOGS,
                    "No confirmed zero-log return " + trip.detail() + " at " + feet);
            returned = age;
            return false;
        }
        check(active == trip && field(worker.getClass(), worker, "child") == trip, "Replaced the expedition");
        check(age < 5200, "Scout stalled after " + exits + " exits at " + feet + " " + trip.detail());
        if (turn > 0) {
            check(trip.homebound() && !tasks.climbsOut(scout), "Another rescue or outbound leg on return");
            if (feet.distSqr(waypoint) <= 16) retraced = true;
            return false;
        }
        List<BlockPos> path = field(MaterialTrip.class, trip, "path");
        if (tasks.climbsOut(scout)) {
            if (!escaping) {
                check(pen != null && !trip.homebound(), "Unplanned rescue");
                trail = List.copyOf(path);
                enclosure(p, false);
                escaping = true;
            }
            return false;
        }
        if (escaping) {
            check(!tasks.shutIn(p) && path.equals(trail), "Escape failed or replaced the trail");
            escaping = false;
            exits++;
            Olympus.LOG.info("LAB_SCOUT_EXIT tick={} agent={} exits={} at={} trail={} homebound={}",
                    age, scout.alias(), exits, feet.toShortString(), trail.size(), trip.homebound());
            if (exits == 4) {
                check(trip.homebound() && trail.size() >= 3 && trail.getFirst().equals(home), "Fourth exit lost the return");
                waypoint = trail.get(1);
                check(waypoint.distSqr(feet) >= 16 * 16 && waypoint.distSqr(home) >= 12 * 12, "No distinct breadcrumb");
                turn = age;
                return false;
            }
        }
        check(!trip.homebound(), "Ordinary turn before four rescues");
        if (pen == null && p.onGround() && path.size() >= 3 && feet.distSqr(home) >= 48 * 48
                && (!CARGO || (CLAY ? clayStops == 4 : missed) && field(MaterialTrip.class, trip, "along") == null)
                && field(MaterialTrip.class, trip, "child") instanceof Walk
                && "OUT".equals(String.valueOf((Object) field(MaterialTrip.class, trip, "step")))) enclosure(p, true);
        return false;
    }

    private void start(MinecraftServer server, Agent agent) {
        jobs.put(agent, UUID.randomUUID());
        tasks.start(agent, player(server, agent), jobs.get(agent), build.member(agent), build::finished);
    }

    private void stageCargo(EntityPlayerMPFake p) {
        Wayside stops = field(MaterialTrip.class, trip, "wayside");
        check(stops != null, "No incidental orders " + build.due() + " " + build.scouting());
        sideDue = field(Wayside.class, stops, "due");
        clay = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY);
        if (CLAY) {
            check(build.due().equals(Map.of(LOG, LOGS, "bricks", 4)) && sideDue.getOrDefault("clay_ball", 0) == 16
                    && p.getInventory().countItem(Items.CLAY_BALL) == 0, "Wrong clay departure " + build.due() + " " + sideDue);
            picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CLAY_BALL);
            nextClay(p);
            return;
        }
        check(build.due().equals(Map.of(LOG, 1, "sand", 6, "bricks", 2))
                && sideDue.getOrDefault("sand", 0) == 6 && sideDue.getOrDefault("clay_ball", 0) == 8,
                "Wrong drawing or incidental orders " + build.due() + " " + sideDue);
        check(p.getInventory().countItem(Items.SAND) == 0, "Scout started with sand");
        mined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SAND);
        picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SAND);
        var forward = trip.heading();
        // Exactly one batch. No spare bed for another builder to mine and deliver instead.
        for (int i = -1; i <= 1; i++) for (int j = 40; j < 42; j++) {
            var at = home.relative(forward, j).relative(forward.getClockWise(), i);
            check(p.level().getBlockState(at).isAir(), "Occupied sand bank " + at);
            p.level().setBlock(at, Blocks.SAND.defaultBlockState(), 2);
        }
        clayBed(p, true);
    }

    // Like WaysideClayProbe, simulate depletion after a real sighting, before the cut recheck.
    private void clayBed(EntityPlayerMPFake p, boolean present) {
        var forward = trip.heading();
        for (int i = -20; i <= 20; i++) for (int j = 76; j < 80; j++) {
            var at = home.relative(forward, j).relative(forward.getClockWise(), i).below();
            p.level().setBlock(at, (present ? Blocks.CLAY : Blocks.DIRT).defaultBlockState(), 2);
        }
    }

    private void observeCargo(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        var cargo = CLAY ? Items.CLAY_BALL : Items.SAND;
        int cuts = p.getStats().getValue(Stats.BLOCK_MINED, CLAY ? Blocks.CLAY : Blocks.SAND) - (CLAY ? clay : mined);
        int pickups = p.getStats().getValue(Stats.ITEM_PICKED_UP, cargo) - picked;
        int held = p.getInventory().countItem(cargo);
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (!stack.isEmpty() && !stack.is(cargo) && !stack.is(Items.IRON_AXE) && !stack.is(Items.BREAD))
                throw new AssertionError("Unrelated cargo " + stack);
        check(held == pickups && p.getInventory().countItem(Items.IRON_AXE) == 1
                && p.getInventory().countItem(Items.BREAD) <= 4,
                "Unexpected cargo at " + feet + " mined=" + cuts + " picked=" + pickups + " held=" + held);
        if (CLAY) {
            observeClay(p, cuts, held);
            return;
        }
        check(cuts <= 6 && pickups <= cuts && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY) == clay,
                "Unexpected sand or clay cut at " + feet);
        if (!withdrawn && trip.detail().equals("taking clay_ball along")) {
            check(!trip.homebound() && held == 6 && !sideDue.containsKey("sand"), "Clay before paid sand " + held);
            clayBed(p, false);
            withdrawn = true;
        }
        if (withdrawn) check(held == 6, "Lost sand at " + feet);
        if (withdrawn && !missed && field(MaterialTrip.class, trip, "child") == null) {
            check(!trip.homebound() && sideDue.getOrDefault("clay_ball", 0) == 8
                            && Integer.valueOf(0).equals(field(MaterialTrip.class, trip, "taken")),
                    "Expected a later empty stop");
            missed = true;
            Olympus.LOG.info("LAB_SCOUT_CARGO tick={} agent={} at={} mined={} picked={} held={} clay=0",
                    age, scout.alias(), feet.toShortString(), cuts, pickups, held);
        }
    }

    // One exposed block per stop, beyond the previous stop's 24-block follow-up search.
    private void nextClay(EntityPlayerMPFake p) {
        claySeen = false;
        clayAt = p.blockPosition().relative(trip.heading(), 34);
        check(p.level().getBlockState(clayAt).isAir(), "Occupied clay outcrop " + clayAt);
        p.level().setBlock(clayAt, Blocks.CLAY.defaultBlockState(), 2);
    }

    private void observeClay(EntityPlayerMPFake p, int cuts, int held) {
        int due = sideDue.getOrDefault("clay_ball", 0);
        int settled = 4 * clayStops;
        check(cuts <= Math.min(4, clayStops + 1) && held >= settled && held <= 4 * cuts,
                "Clay mismatch mined=" + cuts + " held=" + held + " paid=" + settled);
        if (clayStops == 4) return;
        if (!claySeen && field(MaterialTrip.class, trip, "child") instanceof MaterialTrip) {
            Wayside.Stop stop = field(MaterialTrip.class, trip, "along");
            check(stop != null && stop.item().equals("clay_ball") && stop.count() == 16 - settled
                    && stop.find().pos().equals(clayAt) && stop.find().state().is(Blocks.CLAY), "Wrong clay sighting " + stop);
            claySeen = true;
            Olympus.LOG.info("LAB_SCOUT_CLAY_SIGHT tick={} at={} source={} due={}",
                    age, p.blockPosition().toShortString(), clayAt.toShortString(), due);
        }
        if (due == 16 - settled) {
            check(p.blockPosition().distSqr(clayAt) <= 48 * 48,
                    "Passed clay source " + clayAt + " seen=" + claySeen + " mined=" + cuts + " held=" + held);
            return;
        }
        check(claySeen && !trip.homebound() && exits == 0 && due == 12 - settled && cuts == clayStops + 1
                        && held == 4 * cuts && p.level().getBlockState(clayAt).isAir()
                        && Integer.valueOf(4).equals(field(MaterialTrip.class, trip, "taken")),
                "Unpaid clay stop at " + clayAt + " mined=" + cuts + " held=" + held + " due=" + due);
        clayStops++;
        Olympus.LOG.info("LAB_SCOUT_CLAY tick={} agent={} stop={} at={} source={} mined={} picked={} held={} left={}",
                age, scout.alias(), clayStops, p.blockPosition().toShortString(), clayAt.toShortString(), cuts,
                p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CLAY_BALL) - picked, held, due);
        if (clayStops < 4) nextClay(p);
    }

    // Only stage air outside the body. Open the pen on START, before HoleExit takes its first look.
    private void enclosure(EntityPlayerMPFake p, boolean close) {
        if (close) pen = p.blockPosition().immutable();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (Math.max(Math.abs(x), Math.abs(z)) != 2) continue;
            for (int y = 0; y < 3; y++) {
                var at = pen.offset(x, y, z);
                var state = p.level().getBlockState(at);
                check(close ? state.isAir() : state.is(Blocks.BEDROCK), "Unexpected enclosure cell " + at);
                p.level().setBlock(at, (close ? Blocks.BEDROCK : Blocks.AIR).defaultBlockState(), 2);
            }
        }
        if (!close) pen = null;
    }

    private boolean receipts() {
        try (var lines = Files.lines(Path.of("logs/latest.log"))) {
            var events = lines.filter(s -> s.contains("agent=" + scout.alias() + " ")
                    || s.contains("agent=" + scout.profileName() + " ")).toList();
            int started = 0, escaped = 0, turned = 0, ended = 0, sand = 0, misses = 0, clayPaid = 0;
            for (var line : events) {
                if (line.contains("event=field_departure ") && line.contains("item=" + LOG + " ")) started++;
                if (started == 0) continue;
                if (CLAY && line.contains("event=wayside ")) {
                    check(escaped == 0 && line.contains("item=clay_ball got=4 due=" + (16 - clayPaid)
                            + " on the way for " + LOG), line);
                    clayPaid += 4;
                }
                if (PAID && line.contains("event=wayside ")) {
                    check(escaped == 0 && line.contains("on the way for " + LOG), line);
                    if (line.contains("item=sand got=6 due=6 ")) sand++;
                    if (line.contains("item=clay_ball got=0 due=8 ") && sand == 1) misses++;
                }
                if (line.contains("event=hole_exit ")) escaped++;
                if (line.contains("event=field_turn ")) {
                    check(escaped == 4 && line.contains("reason=BLOCKED_ROUTE ") && line.contains("loaded=0 "), line);
                    turned++;
                }
                if (line.contains("event=field_return ")) {
                    check(turned == 1 && line.contains("result=FAILED ") && line.contains("gained=0 "), line);
                    ended++;
                }
            }
            check(started == 1 && escaped == 4 && turned == 1 && ended == 1, "Missing or duplicate scout receipts " + events);
            if (PAID) check(sand == 1 && misses == 1 && missed, "Missing paid stop or later miss " + events);
            if (CLAY) check(clayPaid == 16 && clayStops == 4, "Missing clay receipts " + events);
            Olympus.LOG.info("LAB_SCOUT_ESCAPE agent={} job={} turn={} waypoint={} home={} returned={} gained=0",
                    scout.alias(), jobs.get(scout), turn, waypoint.toShortString(), home.toShortString(), returned);
            return true;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
