package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A wall of glass, and both of its builders stand on a ledge of two cells beside a deep hole, four blocks below the yard and five from the wall. Apollo has
 * nothing and goes for sand, with a bank of earth behind. Artemis has sand and coal and two furnaces of the crew on the other side of the
 * yard, and leaves that hang down before the way out. When are they up? At a cottage of the 26th two stood like that for 3,300 and 3,600 ticks.
 * {@code :server:smokeSiteLab -PsiteLab=LedgeTripProbe}. {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class LedgeTripProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int WIDTH = 8, HEIGHT = 2, LOAD = 8, DEEP = 4, DROP = 6, BUDGET = 4000, SOON = 500;
    private static final BlockPos ORIGIN = new BlockPos(40, SiteStage.FLOOR, 40);

    private final Agent sand = new Agent("Apollo", "Apollo"), fire = new Agent("Artemis", "Artemis");
    private final List<Agent> crew = List.of(sand, fire);
    private final int[] up = {-1, -1}, again = {-1, -1};
    private final float[] health = {20, 20};
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, age, settle;

    @Override public int limit() { return BUDGET + 3000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
        }
        if (crew.stream().anyMatch(agent -> SiteStage.player(server, agent) == null)) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
        if (ticks == 40) crew.forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        if (ticks < 60) return false;
        if (build == null) {
            if (settle++ == 0) stage(server);
            if (settle < 20) return false;
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(wall(recipes), ORIGIN, crew, tasks, new SchematicArchive(Path.of("ledge-trip.json")), recipes, null);
            tasks.claims().reserveYard(build, build.area());
            for (int i = 0; i < crew.size(); i++) start(server, i);
            return false;
        }
        age++;
        for (int i = 0; i < crew.size(); i++) {
            var p = SiteStage.player(server, crew.get(i));
            p.getFoodData().setFoodLevel(20);
            health[i] = Math.min(health[i], p.getHealth());
            if (up[i] < 0 && p.onGround() && p.getBlockY() >= ORIGIN.getY() - 1) up[i] = age;
            if (again[i] == age) {
                build.transfer(crew.get(i), crew.get(i));
                start(server, i);
            }
        }
        if (age % 100 == 0) LOG.info("LAB_PROGRESS age={} up={} done={}/{} {}", age, Arrays.toString(up), build.verified(), build.total(), crew.stream().map(agent ->
                agent.alias() + " " + SiteStage.player(server, agent).blockPosition().subtract(ORIGIN).toShortString() + " " + tasks.state(agent)).toList());
        boolean out = up[0] >= 0 && up[1] >= 0;
        if (age < BUDGET && !(out && build.verified() == build.total())) return false;
        LOG.info("LAB_RESULT sand={} fire={} done={}/{} ticks={} health={}", up[0], up[1], build.verified(), build.total(), age, Arrays.toString(health));
        var wrong = new ArrayList<String>();
        for (int i = 0; i < crew.size(); i++) {
            if (up[i] < 0 || up[i] > SOON) wrong.add(crew.get(i).alias() + (up[i] < 0 ? " never came up" : " came up after " + up[i]));
            if (health[i] < 20) wrong.add(crew.get(i).alias() + " was hurt");
        }
        SiteStage.check(wrong.isEmpty() || Boolean.getBoolean("olympus.test.labReport"), wrong.toString());
        return true;
    }

    private void start(MinecraftServer server, int i) {
        var agent = crew.get(i);
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), result -> {
            build.finished(result);
            // The town asks whoever is free again after a while.
            if (!build.built() && build.active()) again[i] = age + 60;
        });
    }

    private void stage(MinecraftServer server) {
        var level = server.overworld();
        SiteStage.forget(tasks);
        for (int x = -32; x <= 48; x += 16) for (int z = -32; z <= 32; z += 16) level.getChunk(ORIGIN.offset(x, 0, z));
        for (int x = 0; x < 6; x++) for (int z = 0; z < 6; z++) for (int y = 1; y <= 2; y++) level.setBlockAndUpdate(ORIGIN.offset(x, -y, z - 26), Blocks.SAND.defaultBlockState());
        ledge(level, ORIGIN.offset(-5, -DEEP, 0), 1, false);
        ledge(level, ORIGIN.offset(WIDTH + 4, -DEEP, 0), -1, true);
        var p = SiteStage.player(server, fire);
        for (int x : new int[] {2, 5}) {
            var oven = ORIGIN.offset(x, 0, 10);
            level.setBlockAndUpdate(oven, Blocks.FURNACE.defaultBlockState());
            tasks.claims().kilns.placed(p, oven);
            tasks.claims().loads.learn(SiteKiln.cell(oven), SiteKiln.cell(ORIGIN), SiteKiln.cell(oven.north()), false, server.getTickCount());
        }
        SiteStage.kit(p, Map.of("sand", LOAD, "coal", 2, "wooden_pickaxe", 1));
        SiteStage.kit(SiteStage.player(server, sand), Map.of("wooden_shovel", 1));
        SiteStage.put(p, ORIGIN.offset(WIDTH + 4, -DEEP, 0));
        SiteStage.put(SiteStage.player(server, sand), ORIGIN.offset(-5, -DEEP, 0));
    }

    /**
     * Two cells in a row to the side {@code way}, and a fall of six blocks to that side and in front. Behind them stands earth up to the yard, or a curtain of
     * leaves with steps up to the yard beyond.
     */
    private static void ledge(ServerLevel level, BlockPos feet, int way, boolean leaves) {
        for (int x = 0; x <= 3; x++) for (int z = 0; z <= 3; z++)
            for (int y = x < 2 && z == 0 ? 0 : -DROP; y < DEEP; y++) level.setBlockAndUpdate(feet.offset(way * x, y, z), Blocks.AIR.defaultBlockState());
        if (!leaves) return;
        for (int step = 0; step < DEEP; step++) for (int y = step; y < DEEP; y++) level.setBlockAndUpdate(feet.offset(-way * (step + 2), y, 0), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(feet.offset(-way, -1, 0), Blocks.OAK_LOG.defaultBlockState());
        for (int y = 0; y < DEEP; y++) level.setBlockAndUpdate(feet.offset(-way, y, 0), leaf(y + 1));
    }

    private static BlockState leaf(int distance) { return Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, distance); }

    private static SchematicPlan wall(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[WIDTH * HEIGHT];
        Arrays.fill(cells, (short) 1);
        var model = new SchematicFile.Model("schem", WIDTH, HEIGHT, 1, List.of("minecraft:air", "minecraft:glass"), cells, cells.length, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("ledge", model, recipes, Map.of());
    }
}
