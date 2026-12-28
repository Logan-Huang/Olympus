package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The way from a home to a plot 70 blocks away and back, {@code :server:smokeOrdinaryStudio -PsiteLab=PondWayProbe -PwildernessSeed=1}. Between the two lie a pit of
 * five blocks with water in it and walls of seven, and a hollow and a pond behind that. A dry way hardly longer than the straight one leads past them. Twenty people
 * with a load go one after the other, as builders go to their site: first to a place that nobody has seen, then to others at the height of the floor.
 * In a lodge of 26 December the builder with the biggest load of the house hung in that pit and in the hollow for 1,400 ticks, and others did in eight runs before.
 * {@code -PlabCase} names the goals as {@code x,y,z;x,y,z}. Counts who arrives, the ticks, and who goes down to the water.
 * With {@code x,y,z@} before them all set out from that cell. {@code 107,68,145@143,65,196;144,66,200} is the way of somebody who came up from a mine on the other
 * side of the home and hung in a pocket three blocks deep right beside the start.
 */
public final class PondWayProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int PEOPLE = Integer.getInteger("olympus.test.labCrew", 20), APART = 40, LEG = 2_400, SLOW = 600;
    /** The first one is out of sight for everybody. */
    private static final String CASE = System.getProperty("olympus.test.labCase", "153,64,209;150,64,206;145,64,200;150,64,206");
    private static final boolean ONE_START = CASE.contains("@");
    private static final BlockPos HOME = ONE_START ? at(CASE.substring(0, CASE.indexOf('@'))) : new BlockPos(140, 72, 136);
    private static final Map<String, Integer> LOAD = Map.of("bread", 16, "oak_log", 53, "oak_planks", 155, "stone_bricks", 66);

    private static final class Trip {
        final Agent agent;
        final BlockPos from, to;
        final StringBuilder track = new StringBuilder();
        Vec3 last;
        Tasks.Completion end;
        BlockPos stood;
        int ticks, low, wet;
        double way;
        boolean started;
        Trip(Agent agent, BlockPos from, BlockPos to) {
            this.agent = agent;
            this.from = from;
            this.to = to;
        }
    }

    private final List<Agent> crew = Roster.SLOTS.subList(0, PEOPLE).stream().map(s -> new Agent(s, s)).toList();
    private final List<BlockPos> goals = java.util.Arrays.stream(CASE.substring(CASE.indexOf('@') + 1).split(";")).map(PondWayProbe::at).toList();
    private final List<String> bad = new ArrayList<>();
    private List<Trip> trips = List.of();
    /** Where each of them got to. Whoever arrives goes back to where it joined at once, or the first ones stand in the way of the others. */
    private final BlockPos[] stood = new BlockPos[PEOPLE], aside = new BlockPos[PEOPLE];
    private int waited = -1, turn = -1, clock;

    private static BlockPos start(int i) { return ONE_START ? HOME : HOME.offset(i % 5, 0, i / 5 % 2); }

    private static BlockPos at(String text) {
        var n = java.util.Arrays.stream(text.split(",")).mapToInt(Integer::parseInt).toArray();
        return new BlockPos(n[0], n[1], n[2]);
    }

    @Override public int limit() { return 6_000 + 2 * goals.size() * (LEG + PEOPLE * APART); }

    /** Below the ground on all sides: the pit, the hollow and the pond. */
    private static boolean low(BlockPos p) {
        return p.getX() >= 134 && p.getX() <= 139 && p.getZ() >= 182 && p.getZ() <= 200 && p.getY() <= 65 || p.getX() >= 140 && p.getX() <= 147 && p.getZ() >= 188 && p.getZ() <= 191 && p.getY() <= 63;
    }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (waited < 0) {
            for (var agent : crew) command.accept("spawn " + agent.alias());
            waited = 0;
            return false;
        }
        if (turn < 0) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, crew)) return false;
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.overworld().getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            for (int i = 0; i < crew.size(); i++) {
                var p = SiteStage.player(server, crew.get(i));
                command.accept("mode " + crew.get(i).alias() + " manual");
                command.accept("combat " + crew.get(i).alias() + " false");
                SiteStage.kit(p, LOAD);
                aside[i] = p.blockPosition();
                stood[i] = start(i);
            }
            server.tickRateManager().setTickRate(400);
            turn = 0;
            return false;
        }
        if (++clock < 0) return false;
        if (trips.isEmpty()) {
            var next = new ArrayList<Trip>();
            for (int i = 0; i < crew.size(); i++) {
                next.add(new Trip(crew.get(i), stood[i], turn % 2 == 0 ? goals.get(turn / 2) : start(i)));
            }
            trips = next;
            clock = 0;
        }
        for (int i = 0; i < trips.size(); i++) if (clock >= i * APART && trips.get(i).stood == null) {
            step(server, trips.get(i));
            if (trips.get(i).stood != null) SiteStage.put(SiteStage.player(server, crew.get(i)), aside[i]);
        }
        if (!trips.stream().allMatch(t -> t.stood != null)) return false;
        report();
        // Whoever did not get there begins the next way where somebody else has arrived.
        BlockPos there = trips.stream().filter(PondWayProbe::arrived).map(t -> t.stood).findFirst().orElse(null);
        for (int i = 0; i < trips.size(); i++) {
            var trip = trips.get(i);
            stood[i] = arrived(trip) ? trip.stood : turn % 2 == 0 && there != null ? there : start(i);
        }
        trips = List.of();
        clock = -40;
        if (++turn < 2 * goals.size()) return false;
        if (!REPORT) TwinStage.check(bad.isEmpty(), "Not everybody took the dry way: " + bad);
        return true;
    }

    private void step(MinecraftServer server, Trip trip) {
        var tasks = StockProbe.tasks();
        var p = SiteStage.player(server, trip.agent);
        TwinStage.check(p != null && p.isAlive(), trip.agent.alias() + " is gone");
        if (!trip.started) {
            if (p.distanceToSqr(Vec3.atBottomCenterOf(trip.from)) > 4) {
                SiteStage.put(p, trip.from);
                return;
            }
            trip.started = true;
            var walk = new Walk(trip.to, 4).timberReturn(p.blockPosition(), tasks.claims());
            // The first place lies out of sight, and a builder knows no more than the column.
            tasks.start(trip.agent, p, UUID.randomUUID(), turn == 0 ? walk.overland(new Downhill()) : walk, done -> trip.end = done);
        }
        p.getFoodData().setFoodLevel(20);
        if (trip.last != null) trip.way += p.position().subtract(trip.last).horizontalDistance();
        trip.last = p.position();
        if (trip.ticks++ % 20 == 0) trip.track.append(' ').append(p.blockPosition().toShortString().replace(" ", ""));
        if (low(p.blockPosition())) trip.low++;
        if (p.isInWater()) trip.wet++;
        if (trip.ticks > LEG && trip.end == null) {
            tasks.cancel(trip.agent, p);
            trip.end = new Tasks.Completion(null, trip.agent, "late", "over " + LEG + " ticks");
        }
        if (trip.end != null) trip.stood = p.blockPosition();
    }

    private static boolean arrived(Trip trip) { return trip.end.status().equals("succeeded"); }

    private void report() {
        int arrived = 0, sum = 0, worst = 0, down = 0;
        for (var trip : trips) {
            boolean there = arrived(trip);
            LOG.info("LAB_WAY turn={} agent={} from={} to={} status={} \"{}\" ticks={} stood={} way={} straight={} low={} wet={} track={}", turn, trip.agent.alias(), trip.from.toShortString(),
                    trip.to.toShortString(), trip.end.status(), trip.end.detail(), trip.ticks, trip.stood.toShortString(), Math.round(trip.way), Math.round(Math.sqrt(trip.from.distSqr(trip.to))), trip.low, trip.wet, trip.track);
            if (there) arrived++;
            if (trip.low > 0) down++;
            sum += trip.ticks;
            worst = Math.max(worst, trip.ticks);
            if (!there || trip.low > 0 || trip.wet > 0 || trip.ticks > SLOW) bad.add(trip.agent.alias() + "@" + turn + "=" + trip.ticks + "/" + trip.low);
        }
        LOG.info("LAB_RESULT scene=pondway turn={} to={} arrived={} of {} mean={} worst={} down={}", turn, trips.getFirst().to.toShortString(), arrived, trips.size(), sum / trips.size(), worst, down);
    }
}
