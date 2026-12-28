package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Water between a crew and where it wants to go, {@code :server:smokeSiteLab -PsiteLab=RiverSiteProbe}. {@code river} is a floor of 96 planks right behind a river
 * of 17 blocks, so the place in front of it lies in the water. Three builders stand on the other bank with the planks in their packs, and no way leads round.
 * {@code dry} is the same without the river. In {@code offshore} the goal of a walk lies in a lake, six blocks before the far bank, and in {@code beside} the only
 * land near such a goal is an island to one side of it. {@code slope} is a leg of a trip that began six blocks higher up: it starts at the water's edge between
 * two walls, and its goal lies on the other bank. From there it is back again. In {@code bar} somebody stands on a sandbank level with the water, and the land all
 * round lies one block higher. That is how the beach looked from which a builder with three pieces of sand looked for a way home 142 times.
 * In {@code ledge} the walk begins between walls two blocks above a pool, and its goal lies on the bank behind it.
 * At a lake on seed 2 sixteen builders went up and down the bank for about 2,200 ticks each.
 * {@code -PlabCase=floors} is {@code dry} eight times with other people. One floor alone says nothing about a commit: on the same one the eight took between 229
 * ticks and more than 3,000, for the last planks lie in the pack of one of the three. The worst floor counts.
 * In {@code logless}, eight times as well, one row of the floor is of logs, and there is no tree anywhere. The planks are all there, 28 in each pack, and what counts
 * is the tick at which they lie. Whoever leaves to look for a tree before that takes a third of the floor along.
 * Counts the ticks until each of them stands on the other side and until the floor lies.
 */
public final class RiverSiteProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int TIME = Integer.getInteger("olympus.test.labTicks", 3_000), FEET = SiteStage.FLOOR, APART = 160;
    private static final int W = 12, L = 8, WIDE = 17, BACK = 16, SIDE = 32, SOON = 600;
    private static final String CASE = System.getProperty("olympus.test.labCase", "river,dry,offshore,beside,slope,bar,ledge");
    private static final List<String> CASES = CASE.equals("floors") ? java.util.Collections.nCopies(8, "dry")
            : CASE.equals("logless") ? java.util.Collections.nCopies(8, CASE) : List.of(CASE.split(","));

    private static final class Lane {
        final String name;
        final List<Agent> crew;
        /** The north-west corner of the floor, or for a walk the place that it begins at. */
        final BlockPos at;
        final int[] over, under;
        final float[] health;
        SchematicBuild build;
        Skill walk, returning;
        int ticks, first = -1, home = -1, most, last;
        /** For a floor: the piece, and the tick at which it lay. */
        final List<String> course = new ArrayList<>();
        float hurt;
        boolean done;
        Lane(String name, List<Agent> crew, BlockPos at) {
            this.name = name;
            this.crew = crew;
            this.at = at;
            over = new int[crew.size()];
            under = new int[crew.size()];
            health = new float[crew.size()];
            java.util.Arrays.fill(over, -1);
        }
        boolean site() { return name.equals("river") || name.equals("dry") || name.equals("logless"); }
        /** Blocks of the floor that the crew has the pieces for. */
        int due() { return name.equals("logless") ? W * (L - 1) : W * L; }
        BlockPos goal() { return name.equals("ledge") ? at.offset(0, -2, 20) : at.offset(0, 0, name.equals("beside") ? 30 : name.equals("slope") ? 36 : 24); }
        boolean across(BlockPos p) {
            if (site()) return p.getZ() >= at.getZ() - 1 || build.away(p) <= 3;
            if (name.equals("bar")) return p.getZ() >= at.getZ() + 7;
            if (name.equals("ledge")) return p.getZ() >= at.getZ() + 14;
            return name.equals("beside") ? p.getX() >= at.getX() + 20 && p.getZ() >= at.getZ() + 26 : p.getZ() >= at.getZ() + 30;
        }
    }

    private final List<Lane> lanes = new ArrayList<>();
    private int waited;

    @Override public int limit() { return 4_000 + TIME; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (lanes.isEmpty()) {
            int slot = 0;
            for (int i = 0; i < CASES.size(); i++) {
                int people = CASES.get(i).equals("river") || CASES.get(i).equals("dry") || CASES.get(i).equals("logless") ? 3 : 1;
                var crew = Roster.SLOTS.subList(slot, slot += people).stream().map(s -> new Agent(s, s)).toList();
                lanes.add(new Lane(CASES.get(i), crew, new BlockPos(200 + APART * i, FEET, SiteStage.shift)));
                for (var agent : crew) command.accept("spawn " + agent.alias());
            }
            return false;
        }
        if (waited >= 0) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, lanes.stream().flatMap(l -> l.crew.stream()).toList())) return false;
            waited = -1;
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.overworld().getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            for (var lane : lanes) {
                stage(server.overworld(), lane);
                for (int i = 0; i < lane.crew.size(); i++) {
                    var agent = lane.crew.get(i);
                    command.accept("mode " + agent.alias() + " manual");
                    command.accept("combat " + agent.alias() + " false");
                    var p = SiteStage.player(server, agent);
                    SiteStage.kit(p, lane.site() ? Map.of("bread", 16, "oak_planks", lane.due() / 3) : lane.name.equals("bar") ? Map.of("bread", 16, "sand", 3) : Map.of("bread", 16));
                    SiteStage.put(p, lane.site() ? lane.at.offset(3 * i + 2, 0, -WIDE - 9) : lane.at);
                }
            }
            server.tickRateManager().setTickRate(400);
            return false;
        }
        // The crew looks round first. Its map takes in the ground in view within some seconds.
        if (--waited > -200) return false;
        for (var lane : lanes) if (!lane.done) step(server, lane);
        if (!lanes.stream().allMatch(l -> l.done)) return false;
        for (var lane : lanes) {
            TwinStage.check(lane.hurt == 0, lane.name + ": hurt " + lane.hurt);
            TwinStage.check(lane.most <= 60, lane.name + ": eyes under water for " + lane.most + " ticks");
            if (REPORT) continue;
            for (int t : lane.over) TwinStage.check(t >= 0 && t <= SOON, lane.name + ": on the other side at " + java.util.Arrays.toString(lane.over));
            TwinStage.check(!lane.name.equals("slope") || lane.home >= 0, lane.name + ": never came back");
            TwinStage.check(!lane.site() || lane.build.verified() >= lane.due(), lane.name + ": the floor does not lie");
        }
        return true;
    }

    private void step(MinecraftServer server, Lane lane) {
        var tasks = StockProbe.tasks();
        if (lane.ticks++ == 0) {
            if (lane.site()) {
                var planks = new HashMap<BlockPos, String>();
                for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) planks.put(new BlockPos(x, 0, z), z * W < lane.due() ? "minecraft:oak_planks" : "minecraft:oak_log");
                lane.build = new SchematicBuild(SiteStage.plan(server, new SchematicProbe.Spec("river", W, 1, L, planks)), lane.at, lane.crew, tasks,
                        new SchematicArchive(Path.of("river-" + lane.name + lane.at.getX() + ".json")), SchematicRecipes.capture(server), null);
                tasks.claims().reserveYard(lane.build, lane.build.area());
                for (var agent : lane.crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), lane.build.member(agent), lane.build::finished);
            } else tasks.start(lane.crew.getFirst(), SiteStage.player(server, lane.crew.getFirst()), UUID.randomUUID(), lane.walk = walk(lane, tasks),
                    done -> LOG.info("LAB_WALK case={} tick={} status={} \"{}\"", lane.name, lane.ticks, done.status(), done.detail()));
        }
        boolean all = true;
        for (int i = 0; i < lane.crew.size(); i++) {
            var p = SiteStage.player(server, lane.crew.get(i));
            TwinStage.check(p != null && p.isAlive(), lane.crew.get(i).alias() + " is gone");
            p.getFoodData().setFoodLevel(20);
            if (lane.health[i] > 0) lane.hurt += Math.max(0, lane.health[i] - p.getHealth());
            lane.health[i] = p.getHealth();
            lane.under[i] = p.isUnderWater() ? lane.under[i] + 1 : 0;
            lane.most = Math.max(lane.most, lane.under[i]);
            if (lane.over[i] < 0 && p.onGround() && !p.isInWater() && lane.across(p.blockPosition())) lane.over[i] = lane.ticks;
            all &= lane.over[i] >= 0;
        }
        if (lane.name.equals("slope")) all = back(server, lane, all);
        int laid = lane.site() ? lane.build.verified() : 0;
        if (laid > 0 && lane.first < 0) lane.first = lane.ticks;
        if (laid > lane.last) {
            lane.last = laid;
            if (laid % 12 == 0 || laid > lane.due() - 12) lane.course.add(laid + "@" + lane.ticks);
        }
        if (lane.ticks % 200 == 0) LOG.info("LAB_NOW case={} tick={} over={} laid={} at={}", lane.name, lane.ticks, java.util.Arrays.toString(lane.over), laid,
                lane.crew.stream().map(a -> SiteStage.player(server, a).blockPosition().subtract(lane.at).toShortString()).toList());
        if (lane.ticks < TIME && !(all && (!lane.site() || laid >= lane.due()))) return;
        lane.done = true;
        if (lane.site()) LOG.info("LAB_COURSE x={} crew={} {}", lane.at.getX(), lane.crew.stream().map(Agent::alias).toList(), lane.course);
        LOG.info("LAB_RESULT scene=river case={} over={} home={} first={} laid={} of {} ticks={} sunk={} hurt={}", lane.name, java.util.Arrays.toString(lane.over), lane.home, lane.first, laid,
                lane.site() ? lane.due() : 0, lane.ticks, lane.most, lane.hurt);
        for (var agent : lane.crew) tasks.cancel(agent, SiteStage.player(server, agent));
        if (lane.site()) tasks.claims().releaseYard(lane.build);
    }

    /** Whoever swims to the other side has to come home from there with what it went for. */
    private static boolean back(MinecraftServer server, Lane lane, boolean over) {
        var agent = lane.crew.getFirst();
        var p = SiteStage.player(server, agent);
        var tasks = StockProbe.tasks();
        if (over && lane.returning == null && !tasks.busy(agent)) {
            lane.returning = new Walk(lane.at, 2.5).timberReturn(p.blockPosition(), tasks.claims());
            tasks.start(agent, p, UUID.randomUUID(), lane.returning, done -> LOG.info("LAB_WALK case={} tick={} home status={} \"{}\"", lane.name, lane.ticks, done.status(), done.detail()));
        }
        if (lane.home < 0 && lane.returning != null && p.onGround() && !p.isInWater() && p.getZ() <= lane.at.getZ() + 5) lane.home = lane.ticks;
        return lane.home >= 0;
    }

    private static Walk walk(Lane lane, Tasks tasks) {
        // The way home of a trip.
        if (lane.name.equals("bar")) return new Walk(lane.goal(), 2.5).timberReturn(lane.at, tasks.claims());
        if (!lane.name.equals("slope")) return new Walk(lane.goal(), 2);
        var trip = new Downhill();
        trip.leg(FEET + 6, () -> true);
        return new Walk(lane.goal(), 3).timberTrip(lane.at, tasks.claims()).overland(trip);
    }

    /** Test staging only. Three deep, flush with the banks, and stone walls close the near bank off. */
    private static void stage(ServerLevel level, Lane lane) {
        if (lane.name.equals("dry") || lane.name.equals("logless")) return;
        if (lane.name.equals("bar")) {
            fill(level, lane.at.offset(-10, 0, -10), lane.at.offset(10, 0, 10), Blocks.GRASS_BLOCK);
            fill(level, lane.at.offset(-6, 0, -6), lane.at.offset(6, 0, 6), Blocks.AIR);
            fill(level, lane.at.offset(-6, -3, -6), lane.at.offset(6, -1, 6), Blocks.WATER);
            fill(level, lane.at.offset(-1, -3, -1), lane.at.offset(1, -1, 1), Blocks.SAND);
            return;
        }
        if (lane.name.equals("ledge")) {
            fill(level, lane.at.offset(-3, 0, -4), lane.at.offset(3, 3, 1), Blocks.STONE);
            fill(level, lane.at.offset(-1, 0, -2), lane.at.offset(1, 3, 1), Blocks.AIR);
            fill(level, lane.at.offset(-10, -2, 2), lane.at.offset(10, -1, 24), Blocks.AIR);
            fill(level, lane.at.offset(-10, -3, 14), lane.at.offset(10, -3, 24), Blocks.GRASS_BLOCK);
            fill(level, lane.at.offset(-10, -5, 2), lane.at.offset(10, -3, 13), Blocks.WATER);
            return;
        }
        int from = lane.site() ? -WIDE : 6, to = lane.site() ? -1 : lane.name.equals("beside") ? 79 : 29, back = from - BACK;
        fill(level, lane.at.offset(-SIDE, -3, from), lane.at.offset(SIDE + W, -1, to), Blocks.WATER);
        for (int x : new int[]{-SIDE - 1, SIDE + W + 1}) fill(level, lane.at.offset(x, -3, back), lane.at.offset(x, 3, to), Blocks.STONE);
        fill(level, lane.at.offset(-SIDE - 1, 0, back), lane.at.offset(SIDE + W + 1, 3, back), Blocks.STONE);
        if (lane.name.equals("slope")) for (int x : new int[]{-4, 4}) fill(level, lane.at.offset(x, 0, -4), lane.at.offset(x, 3, 5), Blocks.STONE);
        if (lane.name.equals("beside")) fill(level, lane.at.offset(20, -3, 26), lane.at.offset(29, -1, 37), Blocks.GRASS_BLOCK);
    }

    private static void fill(ServerLevel level, BlockPos a, BlockPos b, Block block) {
        for (var pos : BlockPos.betweenClosed(a, b)) {
            level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
            level.setBlock(pos, block.defaultBlockState(), 2 | 16);
        }
    }
}
