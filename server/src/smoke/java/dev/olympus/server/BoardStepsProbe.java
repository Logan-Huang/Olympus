package dev.olympus.server;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One builder has 64 boards, an axe and nothing else to climb on, and there is no earth anywhere. Six courses of a wall of boards stand, and nobody reaches the
 * next one from the ground. In the case {@code short} the other seven courses take 20 boards more than anybody has, as nearly all day at a lodge. In the case
 * {@code full} a mate has those. In the case {@code few} the builder has only 18 boards, and two of them are enough to climb on for the first of these courses. How
 * long until 40 of the boards are up there, 16 with {@code few}, and does every board come down again that somebody stood on? At the lodge r1-n64a somebody with 84
 * boards waited 242 ticks for one block of earth and then left for a furnace, with 48 free cells for boards at the site.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class BoardStepsProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final String[] CASES = System.getProperty("olympus.test.labCase", "short,short,short,full,full,full,few").split(",");
    private static final int WIDTH = 12, LENGTH = 5, HEIGHT = 13, STANDS = 6, HELD = 64, FEW = 18, GOAL = 40, LITTLE = 16, BUDGET = 2400, SOON = 900, PAVED = 18, WALL = 2;

    private final Agent holder = new Agent("Atlas", "Atlas"), mate = new Agent("Hermes", "Hermes");
    private final List<Agent> crew = List.of(holder, mate);
    private final List<String> wrong = new ArrayList<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, turn, settle, age, first, goal, most;

    @Override public int limit() { return CASES.length * (BUDGET + 200) + 3000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            // Before they join. Whoever is free for two seconds joins a house of the town.
            for (var agent : crew) command.accept("mode " + agent.alias() + " manual");
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (crew.stream().anyMatch(agent -> SiteStage.player(server, agent) == null)) return false;
        if (settle == 0 && turn == 0) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (build == null) {
            if (settle++ == 0) stage(server);
            if (settle < 60) return false;
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(house(recipes), origin(), crew, tasks, new SchematicArchive(Path.of("board-steps-" + turn + ".json")), recipes, null);
            build.awaited = true;
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
            age = first = goal = most = 0;
            return false;
        }
        age++;
        for (var agent : crew) SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
        int laid = 0, steps = 0;
        for (var pos : BlockPos.betweenClosed(origin().offset(-PAVED, 0, -PAVED), origin().offset(WIDTH + PAVED, HEIGHT + 4, LENGTH + PAVED))) {
            if (!server.overworld().getBlockState(pos).is(BlockTags.PLANKS)) continue;
            var at = pos.subtract(origin());
            if (at.getZ() == WALL && at.getX() >= 0 && at.getX() < WIDTH && at.getY() < HEIGHT) laid++;
            else steps++;
        }
        laid -= STANDS * WIDTH;
        most = Math.max(most, steps);
        if (first == 0 && laid > 0) first = age;
        if (goal == 0 && laid >= (CASES[turn].equals("few") ? LITTLE : GOAL)) goal = age;
        if (age % 200 == 0) LOG.info("LAB_PROGRESS turn={} age={} laid={} steps={} done={}/{} {}", turn, age, laid, steps, build.verified(), build.total(), crew.stream().map(tasks::state).toList());
        // The last pillar comes down after the last board.
        boolean over = goal > 0 && steps == 0;
        if (!over && age < BUDGET) return false;
        LOG.info("LAB_RESULT board-steps turn={} case={} laid={} first={} goal={} steps_most={} steps_left={} age={}", turn, CASES[turn], laid, first, goal, most, steps, age);
        if (steps > 0 || goal == 0 || goal > SOON) wrong.add(turn + " " + CASES[turn] + " laid " + laid + " goal " + goal + " left " + steps);
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        settle = 0;
        if (++turn < CASES.length) return false;
        SiteStage.check(REPORT || wrong.isEmpty(), "Boards stayed in the pack below the wall that takes them: " + wrong);
        return true;
    }

    private BlockPos origin() { return new BlockPos(200 + 200 * turn, SiteStage.FLOOR, 200 + SiteStage.shift); }

    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        SiteStage.forget(tasks);
        var level = server.overworld();
        for (int x = -PAVED; x < WIDTH + PAVED; x++) for (int z = -PAVED; z < LENGTH + PAVED; z++) for (int y = -3; y < 0; y++) {
            var pos = origin().offset(x, y, z);
            level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
            level.setBlock(pos, Blocks.SMOOTH_STONE.defaultBlockState(), 2 | 16);
        }
        for (int y = 0; y < STANDS; y++) for (int x = 0; x < WIDTH; x++) level.setBlock(origin().offset(x, y, WALL), Blocks.OAK_PLANKS.defaultBlockState(), 2 | 16);
        for (int i = 0; i < crew.size(); i++) {
            var p = SiteStage.player(server, crew.get(i));
            int boards = CASES[turn].equals("few") ? FEW : HELD;
            SiteStage.kit(p, i == 0 ? Map.of("oak_planks", boards, "stone_axe", 1) : CASES[turn].equals("full") ? Map.of("oak_planks", (HEIGHT - STANDS) * WIDTH - HELD, "stone_axe", 1) : Map.of("stone_axe", 1));
            SiteStage.put(p, origin().offset(3 + 4 * i, 0, LENGTH + 2));
        }
    }

    /** One wall. Its first courses stand. */
    private SchematicPlan house(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[WIDTH * LENGTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) cells[(y * LENGTH + WALL) * WIDTH + x] = 1;
        var model = new SchematicFile.Model("schem", WIDTH, HEIGHT, LENGTH, List.of("minecraft:air", "minecraft:oak_planks"), cells, WIDTH * HEIGHT, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("board-steps", model, recipes, Map.of());
    }
}
