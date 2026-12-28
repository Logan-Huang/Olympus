package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The first 5,000 ticks of a lodge that goes into a hillside: 24 by 20 blocks, 25 residents with empty packs who stand in a wood fifty blocks
 * away and have looked round there, and 1,000 cells of sand, earth, sandstone and stone where the floor goes. The scene measures how soon the
 * plot is empty and how much of the house stands by then. At the ordinary lodge of seed 1 the ground was empty at 4,800 of 13,900 ticks, and
 * from 2,400 on 160 boards were in the packs with nowhere to go.
 * {@code -PlabCopies=2 -PlabTicks=5000}. Fails when ground is left at the end, unless {@code -PlabReport=true}.
 */
public final class HillsideProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 5_000), COPIES = Integer.getInteger("olympus.test.labCopies", 1);
    private static final int RATE = Integer.getInteger("olympus.test.labRate", 1000);
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int CREW = 25, ORDERED = 5, W = 24, L = 20, H = 6, STAND = SiteStage.FLOOR, ROUND = 14;
    private static final int PART = 800, ROWS = 26;
    /** Ticks in the wood before the order. */
    private static final int LOOK = 200;
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private final List<Agent> crew = new ArrayList<>();
    private final Map<Agent, Integer> again = new HashMap<>();
    private final Map<Agent, Float> health = new HashMap<>();
    /** Ticks that somebody had a block over the eyes, and health that the crew lost. */
    private int buried;
    private float lost;
    private final List<String> results = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private SchematicPlan plan;
    private Tasks tasks;
    private SchematicBuild build;
    private CrewClock clock;
    private BlockPos origin;
    private int ticks, copy, age, plot, failures, left, measured;
    private long nanos;

    @Override public int limit() { return 200_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("hillside.json"));
            plan = SiteStage.plan(server, new SchematicProbe.Spec("hillside", W, H, L, house()));
            return false;
        }
        if (!SiteStage.here(server, crew) && build == null) return false;
        if (age == 0 && copy == COPIES) {
            results.forEach(line -> LOG.info("LAB_RESULT {}", line));
            LOG.info("LAB_RESULT done mspt={}", String.format(java.util.Locale.ROOT, "%.2f", nanos / 1e6 / Math.max(1, measured)));
            SiteStage.check(REPORT || left == 0, "Ground left: " + left);
            return true;
        }
        if (age++ == 0) stage(server, command);
        if (age < LOOK) return false;
        int now = age - LOOK;
        if (now == 0) order(server);
        nanos += server.getTickTimesNanos()[Math.floorMod(server.getTickCount() - 1, server.getTickTimesNanos().length)];
        measured++;
        for (var agent : crew) {
            var p = SiteStage.player(server, agent);
            SiteStage.check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
            // Whoever digs at the foot of a wall can get the sand from above on the head.
            if (p.isInWall()) {
                buried++;
                if (buried % 20 == 1) LOG.info("LAB_BURIED copy={} age={} agent={} at={} health={} state={}", copy + 1, now, agent.alias(), p.blockPosition().toShortString(), p.getHealth(), tasks.state(agent));
            }
            float before = health.getOrDefault(agent, p.getHealth());
            if (p.getHealth() < before) lost += before - p.getHealth();
            health.put(agent, p.getHealth());
            if (again.getOrDefault(agent, -1) == now) help(server, agent, now);
        }
        clock.tick(build, server.overworld());
        if (plot < 0 && build.groundwork() == 0) plot = now;
        if (now % 400 == 0) LOG.info("LAB_PACE copy={} age={} done={}/{} ground={} {}", copy + 1, now, build.verified(), build.total(), build.groundwork(), stock(server));
        // What everybody does, for each part of the time on its own.
        if (now % PART == 0 && now > 0) {
            clock.lines(build).stream().limit(ROWS).forEach(line -> LOG.info("LAB_TIME copy={} until={} {}", copy + 1, now, line));
            clock = new CrewClock();
        }
        if (now < BUDGET && !build.built()) return false;
        finish(server, now);
        return false;
    }

    private void stage(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        server.tickRateManager().setTickRate(RATE);
        origin = new BlockPos(400 + 220 * copy, STAND, SiteStage.shift);
        SiteStage.forget(tasks);
        ground(level);
        for (int i = 0; i < CREW; i++) {
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            var p = SiteStage.player(server, crew.get(i));
            SiteStage.kit(p, Map.of("bread", 16));
            SiteStage.put(p, origin.offset(-44 - 8 * (i % 5), 0, -16 + 8 * (i / 5)));
        }
        build = null;
        clock = new CrewClock();
        again.clear();
        plot = -1;
        failures = buried = 0;
        lost = 0;
        health.clear();
    }

    private void order(MinecraftServer server) {
        var ordered = List.copyOf(crew.subList(0, ORDERED));
        build = new SchematicBuild(plan, origin, ordered, tasks, archive, recipes, null);
        // Somebody waits for the house. Without this the crew neither shares out the ground nor brings wood on the way.
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : ordered) start(server, agent, 0);
        for (var agent : crew) if (!ordered.contains(agent)) again.put(agent, 1 + crew.indexOf(agent));
    }

    private void help(MinecraftServer server, Agent agent, int now) {
        if (crew.indexOf(agent) < ORDERED) {
            build.transfer(agent, agent);
            start(server, agent, now);
            return;
        }
        var p = SiteStage.player(server, agent);
        var work = build.volunteer(agent, p);
        if (work == null) {
            again.put(agent, now + 10);
            return;
        }
        tasks.start(agent, p, UUID.randomUUID(), work, result -> later(agent, result));
    }

    private void start(MinecraftServer server, Agent agent, int now) {
        // The last tasks end when this copy is over already.
        var site = build;
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), site.member(agent), result -> {
            site.finished(result);
            later(agent, result);
        });
    }

    private void later(Agent agent, Tasks.Completion result) {
        if (build == null || build.built() || !build.active()) return;
        if (result.status().equals("failed")) {
            failures++;
            LOG.info("LAB_PACE failure agent={} age={} detail={}", agent.alias(), age - LOOK, result.detail());
        }
        again.put(agent, age - LOOK + (result.status().equals("failed") ? 60 : 20));
    }

    private void finish(MinecraftServer server, int now) {
        var s = build.stats();
        left += build.groundwork();
        results.add("copy=" + (copy + 1) + " plot=" + plot + " left=" + build.groundwork() + " done=" + build.verified() + "/" + build.total() + " ticks=" + now + " failures=" + failures + " buried=" + buried + " lost=" + lost + " " + stock(server) + " " + s.line(origin));
        var old = build;
        build = null;
        if (!old.built()) old.pause();
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        for (var drop : server.overworld().getEntitiesOfClass(ItemEntity.class, new AABB(origin).inflate(100))) drop.discard();
        copy++;
        age = 0;
    }

    /** Boards in the packs and in the house, logs as four, stones, and pickaxes and shovels. */
    private String stock(MinecraftServer server) {
        int laid = 0, boards = 0, stones = 0, picks = 0, shovels = 0;
        for (var agent : crew) for (var e : SchematicSupply.held(SiteStage.player(server, agent)).entrySet()) {
            if (e.getKey().endsWith("_planks")) boards += e.getValue();
            if (e.getKey().endsWith("_log")) boards += 4 * e.getValue();
            if (e.getKey().equals("cobblestone")) stones += e.getValue();
            if (e.getKey().endsWith("_pickaxe")) picks += e.getValue();
            if (e.getKey().endsWith("_shovel")) shovels += e.getValue();
        }
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) if (server.overworld().getBlockState(origin.offset(x, y, z)).is(Blocks.OAK_PLANKS)) laid++;
        // Places of the floor with no ground on them, laid or not.
        int free = 0;
        for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) {
            boolean bare = true;
            for (int y = 0; y < H + 6 && bare; y++) bare = !hill(server.overworld().getBlockState(origin.offset(x, y, z)));
            if (bare) free++;
        }
        return "free=" + free + "/" + W * L + " laid=" + laid + " boards=" + boards + " stones=" + stones + " pickaxes=" + picks + " shovels=" + shovels;
    }

    /** A floor and a flat roof of boards, and walls of stone bricks with two doorways and eight windows. */
    private static Map<BlockPos, String> house() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) {
            boolean ends = x == 0 || x == W - 1, sides = z == 0 || z == L - 1;
            if (y == 0 || y == H - 1) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            else if ((ends || sides) && !(sides && x == 5 && y <= 2) && !(sides && y == 2 && x % 5 == 1) && !(ends && y == 2 && z == 9))
                b.put(new BlockPos(x, y, z), "minecraft:stone_bricks");
        }
        return b;
    }

    private static boolean hill(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(Blocks.SAND) || state.is(Blocks.SANDSTONE) || state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.STONE);
    }

    /** The hill rises from the ninth column on, up to five blocks. In every second copy it is a bank, one block up for each
     * column and six high. Sand on one half and earth on the other, below that sandstone and stone, and one tree. */
    private void ground(ServerLevel level) {
        for (int x = -80; x < W + ROUND; x += 8) for (int z = -30; z < L + 40; z += 8) level.getChunk(origin.offset(x, 0, z));
        for (int x = 8; x < W + ROUND; x++) for (int z = -ROUND; z < L + ROUND; z++) {
            boolean steep = copy % 2 == 1;
            int high = steep ? Math.clamp(x - 11, 0, 6) : Math.min(5, (x - 8) / 3 + 1), loose = steep ? 4 : 2;
            boolean sand = z < 12;
            for (int y = 0; y < high; y++)
                level.setBlock(origin.offset(x, y, z), (y >= high - loose ? sand ? Blocks.SAND : y == high - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT
                        : sand && y == high - loose - 1 ? Blocks.SANDSTONE : Blocks.STONE).defaultBlockState(), QUIET);
            level.setBlock(origin.offset(x, -1, z), Blocks.DIRT.defaultBlockState(), QUIET);
        }
        // Trees of five and six logs, as most of them are at the lodge.
        for (int i = 0; i < 48; i++) PlotProbe.oak(level, origin.offset(-40 - 8 * (i % 6), 0, -20 + 8 * (i / 6)), 5 + i % 2);
        PlotProbe.branchy(level, origin.offset(17, 0, 15), false);
    }
}
