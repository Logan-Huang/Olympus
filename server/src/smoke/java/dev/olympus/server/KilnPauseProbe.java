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
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One builder on an island has a furnace and the boards for a floor. The walls after it take stones out of the fire, and water begins right behind the
 * path round the house, so there is no ground for the furnace. In a world with a Studio house on it somebody was refused like that and tried again 106 times
 * in 28 seconds, and laid nothing in between. How soon is the floor done? {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class KilnPauseProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int RATE = Integer.getInteger("olympus.test.labRate", 200);
    private static final int SIDE = 8, H = 3, FLOOR = SIDE * SIDE, PATH = 4, WATER = 24, SETTLE = 20, BUDGET = 1_200;

    private final List<Agent> crew = List.of(new Agent("Atlas", "Atlas"));
    private Tasks tasks;
    private SchematicPlan plan;
    private SchematicBuild build;
    private BlockPos origin;
    private int age, still, longest, laid;

    @Override public int limit() { return BUDGET + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
            plan = SiteStage.plan(server, new SchematicProbe.Spec("kiln-pause", SIDE, H, SIDE, house()));
            server.tickRateManager().setTickRate(RATE);
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        var p = SiteStage.player(server, crew.getFirst());
        if (now == 0) {
            build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("kiln-pause.json")), SchematicRecipes.capture(server), null);
            tasks.claims().reserveYard(build, build.area());
            tasks.start(crew.getFirst(), p, UUID.randomUUID(), build.member(crew.getFirst()), build::finished);
        }
        p.getFoodData().setFoodLevel(20);
        still = build.verified() > laid ? 0 : still + 1;
        laid = build.verified();
        longest = Math.max(longest, still);
        if (now % 100 == 0) LOG.info("LAB_PROGRESS age={} done={}/{} {}", now, laid, build.total(), tasks.state(crew.getFirst()));
        if (laid < FLOOR && now < BUDGET) return false;
        LOG.info("LAB_RESULT kiln-pause floor={} of={} ticks={} longest={}", laid, FLOOR, now, longest);
        build.pause();
        tasks.cancel(crew.getFirst(), p);
        SiteStage.check(REPORT || laid >= FLOOR, "Kiln pause: " + laid + " boards of " + FLOOR + " in " + now + " ticks");
        return true;
    }

    private void stage(Consumer<String> command, MinecraftServer server) {
        origin = new BlockPos(60, SiteStage.FLOOR, SiteStage.shift);
        for (var at : BlockPos.betweenClosed(origin.offset(-WATER, -2, -WATER), origin.offset(SIDE + WATER, -1, SIDE + WATER))) {
            int x = at.getX() - origin.getX(), z = at.getZ() - origin.getZ();
            if (Math.min(x, z) < -PATH || Math.max(x, z) >= SIDE + PATH) server.overworld().setBlock(at, Blocks.WATER.defaultBlockState(), 2);
        }
        command.accept("mode " + crew.getFirst().alias() + " manual");
        var p = SiteStage.player(server, crew.getFirst());
        SiteStage.kit(p, Map.of("bread", 8, "furnace", 1, "stone_pickaxe", 1, "coal", 8, "oak_planks", FLOOR));
        SiteStage.put(p, origin.offset(-2, 0, 2));
    }

    /** A floor of boards, and walls of stone bricks with a doorway. */
    private static Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < H; y++) for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) {
            boolean wall = x == 0 || z == 0 || x == SIDE - 1 || z == SIDE - 1;
            if (y == 0) blocks.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            else if (wall && !(z == 0 && x == 3)) blocks.put(new BlockPos(x, y, z), "minecraft:stone_bricks");
        }
        return blocks;
    }
}
