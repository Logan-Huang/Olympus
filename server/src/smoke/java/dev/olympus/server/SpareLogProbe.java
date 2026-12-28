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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The end of a house: one pack has 28 boards, and three others have 5, 7 and 12 logs and no board. The cells lie in the four corners of a yard, so one builder
 * walks from corner to corner. At the lodge r3-n58a fourteen cells for boards were free like that. Two with logs stood without work, and a third one waited 301
 * ticks for the owner of the boards, who did not come. How long does it take until all lies, and who lays?
 * In the case {@code forty} forty cells for boards and two for logs are free, in the case {@code few} fourteen and two. In the case {@code beam} the wall takes
 * every log there is, on top of the boards. One log under the saw, and that house is never finished.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class SpareLogProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final String[] CASES = System.getProperty("olympus.test.labCase", "forty,few,beam,forty,few,beam").split(",");
    private static final int TURNS = CASES.length, SIDE = 26, BOARDS = 28, BUDGET = 3000;
    private static final List<Integer> LOGS = List.of(5, 7, 12);

    private final List<Agent> crew = List.of(new Agent("Hestia", "Hestia"), new Agent("Athena", "Athena"), new Agent("Hades", "Hades"), new Agent("Poseidon", "Poseidon"));
    private final List<String> late = new ArrayList<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, turn, settle, age, half, idle;

    @Override public int limit() { return TURNS * (BUDGET + 200) + 3000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (crew.stream().anyMatch(agent -> SiteStage.player(server, agent) == null)) return false;
        if (settle == 0 && turn == 0) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
            crew.forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        }
        if (build == null) {
            if (settle++ == 0) stage(server);
            if (settle < 60) return false;
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(house(recipes), origin(), crew, tasks, new SchematicArchive(Path.of("spare-log-" + turn + ".json")), recipes, null);
            build.awaited = true;
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
            age = half = idle = 0;
            return false;
        }
        age++;
        for (var agent : crew) SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
        if (half == 0 && 2 * build.verified() >= build.total()) half = age;
        if (age % 20 == 0) idle += (int) crew.stream().filter(agent -> tasks.state(agent).contains("waiting for")).count();
        if (age % 200 == 0) LOG.info("LAB_PROGRESS turn={} age={} done={}/{} {}", turn, age, build.verified(), build.total(), crew.stream().map(tasks::state).toList());
        boolean over = build.verified() >= build.total();
        if (!over && age < BUDGET) return false;
        LOG.info("LAB_RESULT spare-logs turn={} case={} done={}/{} ticks={} half={} waiting={}", turn, CASES[turn], build.verified(), build.total(), age, half, 20 * idle);
        if (!over) late.add(turn + " " + CASES[turn] + " " + build.verified() + "/" + build.total());
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        settle = 0;
        if (++turn < TURNS) return false;
        SiteStage.check(REPORT || late.isEmpty(), "Spare logs: not finished " + late);
        return true;
    }

    private BlockPos origin() { return new BlockPos(200 + 200 * turn, SiteStage.FLOOR, 200 + SiteStage.shift); }

    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        for (int i = 0; i < crew.size(); i++) {
            var p = SiteStage.player(server, crew.get(i));
            SiteStage.kit(p, i == 0 ? Map.of("oak_planks", BOARDS) : Map.of("oak_log", LOGS.get(i - 1)));
            // One beside each corner, so the crew knows the whole yard as it does at the end of a house. Four who began in the middle laid the two corners they had
            // seen, and then all of them had boards and nobody looked for the other two.
            SiteStage.put(p, origin().offset(i % 2 == 0 ? 5 : SIDE - 6, 0, i < 2 ? 6 : SIDE - 7));
        }
    }

    /** Boards on the ground in the four corners, three wide, and the logs in the middle or on top of the boards. */
    private static SchematicPlan house(List<SchematicMaterials.Recipe> recipes, String kind) {
        int boards = kind.equals("forty") ? 40 : 14, logs = LOGS.stream().mapToInt(count -> count).sum(), height = 3;
        var cells = new short[SIDE * SIDE * height];
        var corners = new ArrayList<Integer>();
        for (int i = 0; i < boards; i++) {
            int corner = i % 4, k = i / 4, x = k % 3, z = k / 3;
            int cell = (corner < 2 ? z : SIDE - 1 - z) * SIDE + (corner % 2 == 0 ? x : SIDE - 1 - x);
            cells[cell] = 1;
            corners.add(cell);
        }
        if (kind.equals("beam")) for (int i = 0; i < logs; i++) cells[(1 + i / boards) * SIDE * SIDE + corners.get(i % boards)] = 2;
        else for (int i = 0; i < 2; i++) cells[SIDE / 2 * SIDE + SIDE / 2 + 2 * i] = 2;
        var model = new SchematicFile.Model("schem", SIDE, height, SIDE, List.of("minecraft:air", "minecraft:oak_planks", "minecraft:oak_log"), cells,
                boards + (kind.equals("beam") ? logs : 2), 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("spare-logs-" + kind, model, recipes, Map.of());
    }

    private SchematicPlan house(List<SchematicMaterials.Recipe> recipes) { return house(recipes, CASES[turn]); }
}
