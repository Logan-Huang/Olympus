package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Four builders lay a lawn on a meadow, with a strip of earth and four tall posts in it, and nobody has any earth yet. Grass stands on 45 of 100 blocks
 * of the meadow, as it did round the first design of the Studio on seed 791. There the lawn lay open for 14,000 ticks, ten trips for earth brought six blocks, and
 * the logs for the posts stayed in the packs since nobody had earth to climb on. A cell counts once it holds earth: grass comes over it by itself.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class LawnProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int RATE = Integer.getInteger("olympus.test.labRate", 200);
    private static final int SIDE = 14, POST = 7, STRIP = 8, MEADOW = 24, TUFTS = 45, SETTLE = 20, BUDGET = 6_000;
    private static final int[][] POSTS = {{4, 4}, {9, 4}, {4, 9}, {9, 9}};

    private final List<Agent> crew = List.of("Atlas", "Hermes", "Athena", "Apollo").stream().map(name -> new Agent(name, name)).toList();
    private Tasks tasks;
    private SchematicPlan plan;
    private SchematicBuild build;
    private BlockPos origin;
    private int age, still, longest, before, barren, turfDone = -1, postsDone = -1;

    @Override public int limit() { return BUDGET + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
            plan = SiteStage.plan(server, new SchematicProbe.Spec("lawn", SIDE, POST, SIDE, garden()));
            server.tickRateManager().setTickRate(RATE);
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) {
            build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("lawn.json")), SchematicRecipes.capture(server), null);
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
        }
        for (var agent : crew) {
            SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
            if (tasks.state(agent).contains("no earth beside the site")) barren++;
        }
        int turf = count(server, 0, 0, true), posts = count(server, 0, POST - 1, false);
        still = turf + posts > before ? 0 : still + 1;
        before = Math.max(before, turf + posts);
        longest = Math.max(longest, still);
        int lawn = SIDE * SIDE - POSTS.length, wood = POSTS.length * POST;
        if (turf >= lawn && turfDone < 0) turfDone = now;
        if (posts >= wood && postsDone < 0) postsDone = now;
        if (now % 200 == 0) LOG.info("LAB_PROGRESS age={} earth={}/{} posts={}/{} {}", now, turf, lawn, posts, wood, crew.stream().map(tasks::state).toList());
        if ((turfDone < 0 || postsDone < 0) && now < BUDGET) return false;
        LOG.info("LAB_RESULT lawn earth={} of={} at={} posts={} of={} at={} ticks={} longest={} barren={}", turf, lawn, turfDone, posts, wood, postsDone, now, longest, barren);
        build.pause();
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        SiteStage.check(REPORT || turf >= lawn && posts >= wood && barren == 0,
                "Lawn: " + turf + " blocks of earth of " + lawn + ", " + posts + " logs of " + wood + " in " + now + " ticks, without earth for " + barren);
        return true;
    }

    /** Cells of these layers that hold earth or a log. */
    private int count(MinecraftServer server, int from, int to, boolean earth) {
        int found = 0;
        for (var at : BlockPos.betweenClosed(origin.above(from), origin.offset(SIDE - 1, to, SIDE - 1))) {
            var state = server.overworld().getBlockState(at);
            if (earth ? EarthLoad.soil(state) : state.is(Blocks.OAK_LOG)) found++;
        }
        return found;
    }

    private void stage(Consumer<String> command, MinecraftServer server) {
        origin = new BlockPos(60, SiteStage.FLOOR, SiteStage.shift);
        var random = new Random(791);
        for (var at : BlockPos.betweenClosed(origin.offset(-MEADOW, -1, -MEADOW), origin.offset(SIDE + MEADOW - 1, -1, SIDE + MEADOW - 1))) {
            server.overworld().setBlock(at, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            server.overworld().setBlock(at.above(), (random.nextInt(100) < TUFTS ? Blocks.SHORT_GRASS : Blocks.AIR).defaultBlockState(), 2);
        }
        for (int i = 0; i < crew.size(); i++) {
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            var p = SiteStage.player(server, crew.get(i));
            SiteStage.kit(p, Map.of("bread", 8, "stone_shovel", 1, "stone_axe", 1, "oak_log", POST));
            SiteStage.put(p, origin.offset(-2, 0, 2 + 3 * i));
        }
    }

    /** A lawn with a strip of plain earth along one side and posts of logs. */
    private static Map<BlockPos, String> garden() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) blocks.put(new BlockPos(x, 0, z), z == 0 && x < STRIP ? "minecraft:dirt" : "minecraft:grass_block[snowy=false]");
        for (var post : POSTS) for (int y = 0; y < POST; y++) blocks.put(new BlockPos(post[0], y, post[1]), "minecraft:oak_log[axis=y]");
        return blocks;
    }
}
