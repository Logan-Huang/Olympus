package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * A resident fetches logs for a site from trees that somebody has reported, over a slope of one block in three. {@code up} starts
 * at the foot of the hill and the trees stand on top, {@code down} is the other way round. {@code pit} starts on the floor of a
 * site of 26 by 14 blocks that is cut into the hill, seven blocks deep at its upper end and open at the lower one, the way the
 * ordered lodge lies on the default seed. Three more lie on flat ground high up, with a trap on the straight line to the trees, and
 * the way round it is open: {@code ravine} crosses the line, with a stair down its side and water in it, {@code gully} runs along
 * the line and goes gently down to water, {@code cave} is the same and has a roof from its middle on. Nobody may go deep into one
 * of these, get wet or be hurt on a walk. {@code deep} is {@code down} from a mountain, 40 blocks lower and one block in two, which is
 * more than one leg of a trip may go down. {@code mesa} has the trees on a rock of twelve blocks with no way up: here a trip is to give
 * up soon, and the next one is to leave the place alone. Everybody walks into place on their own feet and has a hill to themselves, with a kind of wood that grows nowhere else, or
 * they would fetch it from the trees of a neighbour. The first load
 * of each meets ground nobody has walked, the later ones do not.
 * {@code -PlabCase}, {@code -PlabRuns} loads for each resident, {@code -PlabCrew} residents, who take the cases in turn.
 */
public final class HillTripProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int FEET = SiteStage.FLOOR, APART = 144, LOGS = Integer.getInteger("olympus.test.labLogs", 12);
    /** The test world protects a layer at y -20 up to 64 blocks from its middle. A hill of 40 blocks reaches through it. */
    private static final int EAST = 100;
    private static final int RUNS = Integer.getInteger("olympus.test.labRuns", 3),
            LIMIT = Integer.getInteger("olympus.test.labTicks", 8_000);
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "up,down,ravine,gully,cave,pit,deep,mesa").split(","));
    private static final int CREW = Integer.getInteger("olympus.test.labCrew", CASES.size());
    /** One for each resident. */
    private static final List<String> WOODS = List.of("spruce", "oak", "birch", "jungle", "acacia", "cherry", "dark_oak", "mangrove");
    /** The hill rises from here up to its top. */
    private static final int FOOT = 4;
    /** Blocks below the flat ground that a trip may look into a trap, in all its legs together. */
    private static final int LOOK = 3;

    private static final class Lane {
        final Agent agent;
        final BlockPos corner;
        final String name, wood;
        /** Height of the hill, blocks across for each block of height, and where the top begins. */
        final int top, across, summit;
        final List<BlockPos> trees = new ArrayList<>();
        int run, settle, ticks, there, deepest, wet;
        float health, hurt;
        boolean walking;
        Walk entry;
        MaterialTrip trip;
        Tasks.Completion end;
        /** The walk of the trip that runs now, and since when and from where. */
        Walk leg;
        int legTicks;
        BlockPos legFrom;
        Lane(Agent agent, BlockPos corner, String name, String wood) {
            this.wood = wood;
            this.agent = agent;
            this.corner = corner;
            this.name = name;
            top = name.equals("deep") ? 40 : 12;
            across = name.equals("deep") ? 2 : 3;
            summit = FOOT + across * top;
        }
        boolean pit() { return name.equals("pit"); }
        boolean down() { return name.equals("down") || name.equals("deep"); }
        boolean trap() { return name.equals("ravine") || name.equals("gully") || name.equals("cave"); }
        int start() { return down() || trap() ? top : 0; }
        /** Where the resident comes from, and where the order comes in. */
        BlockPos entrance() { return down() ? corner.offset(summit + 20, top, 7) : corner.offset(-10, start(), 7); }
        BlockPos mark() { return down() ? corner.offset(summit + 8, top, 7) : corner.offset(pit() ? 23 : 0, start(), 7); }
        BlockPos from() { return pit() ? corner : mark().offset(-6, 0, -6); }
        BlockPos to() { return pit() ? corner.offset(25, 8, 13) : mark().offset(6, 8, 6); }
        BlockPos grove() { return down() ? corner.offset(-22, 0, -2) : corner.offset(summit + 12, top, -2); }
    }

    private final List<Lane> lanes = new ArrayList<>();
    private final Map<String, List<String>> results = new TreeMap<>();
    private final Map<String, int[]> sums = new TreeMap<>();
    private boolean called;
    private final List<String> unsafe = new ArrayList<>();
    private int waited, over;

    @Override public int limit() { return 3_000 + RUNS * (LIMIT + 1_500); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!called) {
            called = true;
            TwinStage.check(CREW <= WOODS.size(), "There are only " + WOODS.size() + " kinds of wood");
            for (int i = 0; i < CREW; i++) {
                var agent = new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i));
                lanes.add(new Lane(agent, new BlockPos(EAST, FEET, (i - CREW / 2) * APART), CASES.get(i % CASES.size()), WOODS.get(i)));
                command.accept("spawn " + agent.alias());
            }
            return false;
        }
        if (waited >= 0) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
            waited = -1;
            for (var lane : lanes) {
                command.accept("mode " + lane.agent.alias() + " manual");
                command.accept("combat " + lane.agent.alias() + " false");
                hill(server.overworld(), lane);
            }
            server.tickRateManager().setTickRate(400);
            return false;
        }
        for (var lane : lanes) if (lane.run < RUNS) step(server, lane);
        if (over < CREW * RUNS) return false;
        results.forEach((name, each) -> {
            var sum = sums.get(name);
            LOG.info("LAB_RESULT scene=hill case={} loads={} logs={} ticks={} arrived={} ticksOut={} each={}", name, each.size(), sum[0], sum[1], sum[2], sum[3], each);
        });
        TwinStage.check(unsafe.isEmpty(), "Hurt, wet or deep in a trap on a walk: " + unsafe);
        return true;
    }

    private static Object child(MaterialTrip trip) {
        try {
            var field = MaterialTrip.class.getDeclaredField("child");
            field.setAccessible(true);
            return field.get(trip);
        } catch (ReflectiveOperationException none) {
            throw new AssertionError(none);
        }
    }

    private void step(MinecraftServer server, Lane lane) {
        var p = SiteStage.player(server, lane.agent);
        TwinStage.check(p != null, lane.agent.alias() + " has left");
        if (lane.entry == null) {
            stage(p, lane);
            lane.settle = 40;
            lane.entry = new Walk(lane.mark(), 1);
            return;
        }
        if (lane.settle > 0 && --lane.settle > 0) return;
        var tasks = StockProbe.tasks();
        if (lane.trip == null) {
            var walked = lane.entry.tick(p);
            if (walked == Skill.Outcome.RUNNING) return;
            lane.entry.stop(p);
            TwinStage.check(walked == Skill.Outcome.SUCCESS, "No way into the site: " + lane.entry.detail());
            // What another resident would have reported.
            var tree = lane.trees.getFirst();
            tasks.claims().vision.forage.remember(lane.wood + "_log", tree.getX(), tree.getY() + 2, tree.getZ(), server.getTickCount());
            var trip = lane.trip = new MaterialTrip(tasks.claims(), p, lane.wood + "_log", LOGS, lane.from(), lane.to());
            lane.ticks = lane.there = lane.wet = 0;
            lane.deepest = lane.start();
            lane.hurt = 0;
            lane.walking = false;
            lane.end = null;
            tasks.start(lane.agent, p, java.util.UUID.randomUUID(), trip, done -> { if (lane.trip == trip) lane.end = done; });
            return;
        }
        lane.ticks++;
        // Only what happens on a walk. Felling has its own scene.
        boolean walking = child(lane.trip) instanceof Walk;
        if (walking && lane.walking) lane.hurt += Math.max(0, lane.health - p.getHealth());
        if (walking && p.isInWater()) lane.wet++;
        if (walking) lane.deepest = Math.min(lane.deepest, p.getBlockY() - lane.corner.getY());
        lane.walking = walking;
        lane.health = p.getHealth();
        leg(lane, p, child(lane.trip) instanceof Walk walk ? walk : null);
        if (lane.there == 0 && lane.trees.stream().anyMatch(tree -> Math.hypot(p.getX() - tree.getX(), p.getZ() - tree.getZ()) <= 12)) lane.there = lane.ticks;
        if (lane.end == null && lane.ticks < LIMIT) return;
        if (lane.end == null) tasks.cancel(lane.agent, p);
        int got = p.getInventory().countItem(block(lane.wood + "_log").asItem());
        LOG.info("LAB_LOAD case={} run={} agent={} end={} logs={} ticks={} arrived={} at={} hp={} hurt={} wet={} deepest={} detail={}", lane.name, lane.run, lane.agent.alias(),
                lane.end == null ? "limit" : lane.end.status(), got, lane.ticks, lane.there, p.blockPosition().subtract(lane.corner).toShortString(), p.getHealth(), lane.hurt, lane.wet, lane.start() - lane.deepest, lane.trip.detail());
        if (lane.hurt > 0 || lane.trap() && (lane.wet > 0 || lane.start() - lane.deepest > LOOK)) unsafe.add(lane.name + " " + lane.run + " " + lane.agent.alias());
        String name = lane.name + (lane.run == 0 ? " first" : " later");
        results.computeIfAbsent(name, n -> new ArrayList<>()).add(got + "@" + lane.ticks + (lane.there == 0 ? " never there" : " there " + lane.there));
        var sum = sums.computeIfAbsent(name, n -> new int[4]);
        sum[0] += got;
        sum[1] += lane.ticks;
        if (lane.there > 0) sum[2]++;
        sum[3] += lane.there == 0 ? lane.ticks : lane.there;
        lane.trip = null;
        lane.entry = null;
        lane.run++;
        over++;
    }

    /** One line for each walk of a trip when the next step begins: where it began and ended, how low it was and what it said. */
    private static void leg(Lane lane, EntityPlayerMPFake p, Walk now) {
        var at = p.blockPosition().subtract(lane.corner);
        if (now == lane.leg) {
            lane.legTicks++;
            if (now != null && lane.trap() && lane.start() - at.getY() > LOOK && lane.legTicks % 10 == 0) LOG.info("LAB_DEEP case={} run={} at={} {}", lane.name, lane.run, at.toShortString(), now.detail());
            return;
        }
        if (lane.leg != null) LOG.info("LAB_LEG case={} run={} t={} from={} at={} ticks={} {}", lane.name, lane.run, lane.ticks, lane.legFrom.toShortString(), at.toShortString(), lane.legTicks, lane.leg.detail());
        lane.leg = now;
        lane.legTicks = 0;
        lane.legFrom = at;
    }

    private static Block block(String id) { return BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(id)); }

    /** Height of the ground above the foot of the hill. */
    private static int ground(Lane lane, int x, int z) {
        if (lane.pit() && x >= -1 && x <= 26 && z >= -1 && z <= 14) return 0;
        if (lane.name.equals("mesa")) return x < lane.summit ? 0 : lane.top;
        if (!lane.trap()) return Math.clamp((x - FOOT) / lane.across, 0, lane.top);
        boolean stair = z >= 5 && z <= 9;
        if (!lane.name.equals("ravine")) return stair && x >= 10 && x <= 45 ? Math.max(0, lane.top - (x - 7) / 3) : lane.top;
        if (x < 16 || x > 23 || z > 22) return lane.top;
        if (stair) return lane.top - 1 - (x - 16);
        return x == 23 && z > 9 ? Math.max(0, 13 - z) : 0;
    }

    /** Test staging only: the hill, and the cut for the site with a yard of one block all round it. */
    private static void hill(ServerLevel level, Lane lane) {
        for (int x = -34; x <= lane.summit + 46; x++) for (int z = -30; z <= 44; z++) {
            var foot = lane.corner.offset(x, 0, z);
            level.getChunk(foot.getX() >> 4, foot.getZ() >> 4);
            int ground = ground(lane, x, z), roof = lane.name.equals("cave") && ground < lane.top && x >= 24 ? ground + 3 : lane.top;
            for (int y = -1; y < (lane.trap() ? lane.top : ground); y++) {
                if (y >= ground && y < roof) continue;
                boolean grass = y == ground - 1 || y == lane.top - 1;
                level.setBlock(foot.above(y), (grass ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState(), 2 | 16);
            }
            if (lane.trap() && ground == 0) level.setBlock(foot.below(), Blocks.WATER.defaultBlockState(), 2 | 16);
        }
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) lane.trees.add(lane.grove().offset(i * 5, 0, j * 6 + i % 2 * 2));
        if (lane.down()) java.util.Collections.reverse(lane.trees);
    }

    /** Test staging only: fresh trees, and the resident at the entrance with an axe and bread. */
    private static void stage(EntityPlayerMPFake p, Lane lane) {
        ServerLevel level = p.level();
        for (var at : BlockPos.betweenClosed(lane.grove().offset(-6, 0, -6), lane.grove().offset(22, 20, 28))) {
            var state = level.getBlockState(at);
            if (state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES) || state.is(BlockTags.SAPLINGS)) level.setBlock(at.immutable(), Blocks.AIR.defaultBlockState(), 2 | 16);
        }
        level.getEntitiesOfClass(ItemEntity.class, new AABB(lane.corner).inflate(110, 40, 60)).forEach(ItemEntity::discard);
        for (var foot : lane.trees) TwinStage.tree(level, foot, block(lane.wood + "_log"), block(lane.wood + "_leaves"));
        SiteStage.kit(p, Map.of("stone_axe", 1, "bread", 16));
        SiteStage.put(p, lane.entrance());
    }
}
