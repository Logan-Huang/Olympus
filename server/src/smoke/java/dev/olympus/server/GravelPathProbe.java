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
 * Four builders lay a path of coarse dirt between two rows of boards, on a meadow with grass on it. That takes two of earth and two of gravel for four, one of
 * them has all the gravel, and nobody has any earth. At the first design of the Studio on seed 791 the path lay open for 17,000 ticks: 79 errands for the earth in it
 * brought 34 pieces, 69 of them none, and the gravel stayed in one pack.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class GravelPathProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int RATE = Integer.getInteger("olympus.test.labRate", 200);
    private static final int LONG = 8, WIDE = 4, PATH = LONG * WIDE, MEADOW = 24, TUFTS = 45, SETTLE = 20, BUDGET = 3_000;

    private final List<Agent> crew = List.of("Atlas", "Hermes", "Athena", "Apollo").stream().map(name -> new Agent(name, name)).toList();
    private Tasks tasks;
    private SchematicPlan plan;
    private SchematicBuild build;
    private BlockPos origin;
    private int age, laid, first = -1;

    @Override public int limit() { return BUDGET + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
            plan = SiteStage.plan(server, new SchematicProbe.Spec("gravel-path", LONG, 1, WIDE + 2, path()));
            server.tickRateManager().setTickRate(RATE);
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) {
            build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("gravel-path.json")), SchematicRecipes.capture(server), null);
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
        }
        for (var agent : crew) SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
        laid = 0;
        for (var at : BlockPos.betweenClosed(origin, origin.offset(LONG - 1, 0, WIDE + 1))) if (server.overworld().getBlockState(at).is(Blocks.COARSE_DIRT)) laid++;
        if (laid > 0 && first < 0) first = now;
        if (now % 200 == 0) LOG.info("LAB_PROGRESS age={} path={}/{} dirt={} gravel={} {}", now, laid, PATH, held(server, "dirt"), held(server, "gravel"), crew.stream().map(tasks::state).toList());
        if (laid < PATH && now < BUDGET) return false;
        LOG.info("LAB_RESULT gravel-path laid={} of={} first={} ticks={} dirt={} gravel={}", laid, PATH, first, now, held(server, "dirt"), held(server, "gravel"));
        build.pause();
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        SiteStage.check(REPORT || laid >= PATH, "Path: " + laid + " blocks of coarse dirt of " + PATH + " in " + now + " ticks");
        return true;
    }

    private List<Integer> held(MinecraftServer server, String item) {
        return crew.stream().map(agent -> SchematicSupply.held(SiteStage.player(server, agent)).getOrDefault(item, 0)).toList();
    }

    private void stage(Consumer<String> command, MinecraftServer server) {
        origin = new BlockPos(60, SiteStage.FLOOR, SiteStage.shift);
        var random = new Random(791);
        for (var at : BlockPos.betweenClosed(origin.offset(-MEADOW, -1, -MEADOW), origin.offset(LONG + MEADOW - 1, -1, WIDE + MEADOW + 1))) {
            server.overworld().setBlock(at, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            server.overworld().setBlock(at.above(), (random.nextInt(100) < TUFTS ? Blocks.SHORT_GRASS : Blocks.AIR).defaultBlockState(), 2);
        }
        for (int i = 0; i < crew.size(); i++) {
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            var p = SiteStage.player(server, crew.get(i));
            var pack = new java.util.HashMap<>(Map.of("bread", 8, "stone_shovel", 1, "oak_planks", LONG / 2));
            if (i == 0) pack.put("gravel", PATH / 2);
            SiteStage.kit(p, pack);
            SiteStage.put(p, origin.offset(-2, 0, 2 * i));
        }
    }

    private static Map<BlockPos, String> path() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < LONG; x++) for (int z = 0; z < WIDE + 2; z++) blocks.put(new BlockPos(x, 0, z), z == 0 || z == WIDE + 1 ? "minecraft:oak_planks" : "minecraft:coarse_dirt");
        return blocks;
    }
}
