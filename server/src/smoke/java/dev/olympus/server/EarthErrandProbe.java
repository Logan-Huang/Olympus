package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One builder has all the bricks of the house and nothing to climb on, and the only earth lies at one corner beside the site. The three others have empty
 * packs. In the case {@code busy} each of them has a column of sandstone to dig away by hand, with bricks to go where it stands, so none of them is without
 * work for a moment and there is no fourth column for the one with the bricks. Who goes for the earth? At the lodge r7-n54a three builders with pieces for the
 * wall did, for 1,641, 1,636 and 1,259 ticks, while seven others had empty packs. In the case {@code idle} no column stands there, and the others have nothing
 * to do. In the case {@code clay} all four dig clay off two rows of bricks first and need the earth after that. The crew looked for it from beside the corner, noted
 * that there was none, and in one of five rounds the house stood still for over 2,400 ticks. {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class EarthErrandProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final String[] CASES = System.getProperty("olympus.test.labCase", "busy,busy,busy,busy,busy,idle,idle,idle,clay,clay,clay,clay,clay").split(",");
    private static final int WIDTH = 12, LENGTH = 4, HEIGHT = 8, ROCK = 6, LOW = 4, CLAY = 3, BUDGET = 4000;
    private static final int[] COLUMNS = {2, 5, 8};
    /** Blocks beside the plot without any earth, and the corner that has some behind them. */
    private static final int PAVED = 18, NEAR = 9, FAR = 12;

    private final Agent holder = new Agent("Atlas", "Atlas");
    private final List<Agent> crew = List.of(holder, new Agent("Hermes", "Hermes"), new Agent("Iris", "Iris"), new Agent("Ares", "Ares"));
    private final List<String> wrong = new ArrayList<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, turn, settle, age, out, others;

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
            build = new SchematicBuild(house(recipes), origin(), crew, tasks, new SchematicArchive(Path.of("earth-errand-" + turn + ".json")), recipes, null);
            build.awaited = true;
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
            age = out = others = 0;
            return false;
        }
        age++;
        for (var agent : crew) {
            var p = SiteStage.player(server, agent);
            p.getFoodData().setFoodLevel(20);
            if (build.away(p.blockPosition()) < NEAR - 3) continue;
            if (agent == holder) out++;
            else others++;
        }
        if (age % 200 == 0) LOG.info("LAB_PROGRESS turn={} age={} done={}/{} {}", turn, age, build.verified(), build.total(), crew.stream().map(tasks::state).toList());
        boolean over = build.verified() >= build.total();
        if (!over && age < BUDGET) return false;
        LOG.info("LAB_RESULT earth-errand turn={} case={} built={} age={} holder_out={} others_out={}", turn, CASES[turn], over, age, out, others);
        if (!over || out > 0) wrong.add(turn + " " + CASES[turn] + " " + age + " out " + out);
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        settle = 0;
        if (++turn < CASES.length) return false;
        SiteStage.check(REPORT || wrong.isEmpty(), "The one with the bricks went for earth: " + wrong);
        return true;
    }

    private BlockPos origin() { return new BlockPos(200 + 200 * turn, SiteStage.FLOOR, 200 + SiteStage.shift); }

    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        SiteStage.forget(tasks);
        var level = server.overworld();
        for (int x = -PAVED; x < WIDTH + PAVED; x++) for (int z = -PAVED; z < LENGTH + PAVED; z++) {
            boolean corner = x <= -NEAR && x >= -FAR && z <= -NEAR && z >= -FAR;
            for (int y = -3; y < 0 && !corner; y++) {
                var pos = origin().offset(x, y, z);
                level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
                level.setBlock(pos, Blocks.SMOOTH_STONE.defaultBlockState(), 2 | 16);
            }
        }
        if (clay()) for (int x = 0; x < WIDTH; x++) for (int y = 0; y < CLAY; y++) for (int z = 0; z < 2; z++)
            level.setBlock(origin().offset(x, y, z), Blocks.CLAY.defaultBlockState(), 2 | 16);
        if (CASES[turn].equals("busy")) for (int x : COLUMNS) for (int y = 0; y < ROCK; y++) level.setBlock(origin().offset(x, y, 0), Blocks.SANDSTONE.defaultBlockState(), 2 | 16);
        for (int i = 0; i < crew.size(); i++) {
            EntityPlayerMPFake p = SiteStage.player(server, crew.get(i));
            SiteStage.kit(p, i == 0 ? Map.of("stone_bricks", bricks()) : Map.of());
            SiteStage.put(p, origin().offset(3 + 2 * i, 0, LENGTH + 2));
        }
    }

    private boolean clay() { return CASES[turn].equals("clay"); }
    private int bricks() { return (clay() ? 2 * WIDTH : COLUMNS.length * LOW) + 2 * HEIGHT; }

    /** Three low posts where the sandstone stands, or two rows on the ground under the clay. Behind them one post at each end, higher than anybody reaches. */
    private SchematicPlan house(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[WIDTH * LENGTH * HEIGHT];
        if (clay()) for (int cell = 0; cell < 2 * WIDTH; cell++) cells[cell] = 1;
        else for (int y = 0; y < LOW; y++) for (int x : COLUMNS) cells[y * LENGTH * WIDTH + x] = 1;
        for (int y = 0; y < HEIGHT; y++) for (int x : new int[]{0, WIDTH - 1}) cells[(y * LENGTH + 3) * WIDTH + x] = 1;
        var model = new SchematicFile.Model("schem", WIDTH, HEIGHT, LENGTH, List.of("minecraft:air", "minecraft:stone_bricks"), cells, bricks(), 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("earth-errand", model, recipes, Map.of());
    }
}
