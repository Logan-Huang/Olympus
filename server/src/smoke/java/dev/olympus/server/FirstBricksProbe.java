package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A house whose lowest course is all bricks, and six bricks when it begins. The others are stones that still have to burn. On the side where everybody
 * comes from two boards stand on each brick, on the far side a wall eight blocks high with four posts. Where do the first bricks go, when can the high wall
 * go up, and when does the house stand? At a lodge of the 26th 83 of the first 111 bricks lay beside the furnaces, where little stood on them, and the
 * corner with thirty-one blocks on top waited 1,600 ticks for its brick.
 * {@code -PlabCopies=3}. Fails when a house does not stand in time, unless {@code -PlabReport=true}.
 */
public final class FirstBricksProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int COPIES = Integer.getInteger("olympus.test.labCopies", 3), RATE = Integer.getInteger("olympus.test.labRate", 200);
    private static final int CREW = 10, MASONS = 2, BURNERS = 3, SIDE = 14, HIGH = 9, LOW = 3, BUDGET = 6_000, SETTLE = 20;
    private static final int BRICKS = count("minecraft:stone_bricks"), BOARDS = count("minecraft:oak_planks"), LOGS = count("minecraft:oak_log"), FIRST = 3, STONES = 4 * Math.ceilDiv(BRICKS - MASONS * FIRST, 4 * BURNERS);

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> results = new ArrayList<>();
    /** Bricks and boards of the far wall, and all bricks, by the tick at which so many of them stood. */
    private final Map<String, Integer> since = new TreeMap<>();
    private Tasks tasks;
    private SchematicPlan plan;
    private SchematicBuild build;
    private BlockPos origin;
    private int ticks, copy, age, late;

    @Override public int limit() { return COPIES * (BUDGET + 200) + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            tasks = StockProbe.tasks();
            plan = SiteStage.plan(server, new SchematicProbe.Spec("first-bricks", SIDE, HIGH, SIDE, house()));
            server.tickRateManager().setTickRate(RATE);
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (copy == COPIES) {
            results.forEach(line -> LOG.info("LAB_RESULT first-bricks {}", line));
            SiteStage.check(REPORT || late == 0, "First bricks: houses that did not stand in time: " + late);
            return true;
        }
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        for (var agent : crew) SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
        if (now % 10 == 0) look(server, now);
        if (now % 200 == 0) LOG.info("LAB_PROGRESS copy={} age={} done={}/{} {}", copy + 1, now, build.verified(), build.total(), crew.stream().map(tasks::state).toList());
        if (!build.built() && now < BUDGET) return false;
        if (!build.built()) late++;
        results.add("copy=" + (copy + 1) + " built=" + (build.built() ? now : "never") + " done=" + build.verified() + "/" + build.total() + " " + since);
        LOG.info("LAB_PROGRESS {}", results.getLast());
        if (!build.built()) build.pause();
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        copy++;
        age = 0;
        return false;
    }

    private void stage(Consumer<String> command, MinecraftServer server) {
        SiteStage.forget(tasks);
        since.clear();
        origin = new BlockPos(60 + 160 * copy, SiteStage.FLOOR, SiteStage.shift);
        int others = CREW - MASONS - BURNERS;
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            SiteStage.kit(p, i < MASONS ? Map.of("bread", 8, "stone_bricks", FIRST, "dirt", 8)
                    : i < MASONS + BURNERS ? Map.of("bread", 8, "furnace", 2, "cobblestone", STONES, "oak_planks", 12)
                    : Map.of("bread", 8, "oak_planks", Math.ceilDiv(BOARDS, others), "oak_log", Math.ceilDiv(LOGS, others), "dirt", 12));
            SiteStage.put(p, origin.offset(2 + i, 0, SIDE + 4));
        }
    }

    private void order(MinecraftServer server) {
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("first-bricks-" + copy + ".json")), SchematicRecipes.capture(server), null);
        // As in a real order. Without it nobody leaves the ground for a load.
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }

    private void look(MinecraftServer server, int now) {
        var level = server.overworld();
        int bricks = 0, far = 0, posts = 0, wall = 0;
        for (var at : house().keySet()) {
            var state = level.getBlockState(origin.offset(at));
            boolean brick = state.is(Blocks.STONE_BRICKS);
            if (brick) bricks++;
            if (at.getZ() == 0 && brick) far++;
            if (brick && post(at)) posts++;
            if (at.getZ() == 0 && !brick && !state.isAir()) wall++;
        }
        if (posts == 4) since.putIfAbsent("posts4", now);
        for (int mark : new int[] {6, SIDE}) if (far >= mark) since.putIfAbsent("far" + mark, now);
        for (int mark : new int[] {6, 24, BRICKS}) if (bricks >= mark) since.putIfAbsent("bricks" + mark, now);
        for (int mark : new int[] {24, SIDE * (HIGH - 1)}) if (wall >= mark) since.putIfAbsent("wall" + mark, now);
    }

    private static boolean post(BlockPos at) { return at.getZ() == 0 && (at.getX() == 0 || at.getX() == 4 || at.getX() == 9 || at.getX() == SIDE - 1); }

    private static int count(String item) { return (int) house().values().stream().filter(item::equals).count(); }

    /** One course of bricks all round, open at one place. Eight more at the far side, posts with boards between, two boards at the near one, one at the two others. */
    private static Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < HIGH; y++) for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) {
            boolean ends = x == 0 || x == SIDE - 1, sides = z == 0 || z == SIDE - 1;
            if (!ends && !sides || z == SIDE - 1 && x == 6 || y >= (z == 0 ? HIGH : z == SIDE - 1 ? LOW : 2)) continue;
            blocks.put(new BlockPos(x, y, z), y == 0 ? "minecraft:stone_bricks" : post(new BlockPos(x, y, z)) ? "minecraft:oak_log" : "minecraft:oak_planks");
        }
        return blocks;
    }
}
