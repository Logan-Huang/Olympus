package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * An order for a house whose lowest course is of a wood that nobody has seen, and packs with all the boards for the rest. The only trees of that wood
 * stand {@code -PlabFar=230} blocks away, in another direction and of another kind in each copy, and oaks stand close by. In an order for the first design on
 * a hill (26th December, seed 791) 25 people built for 16,000 ticks before anybody was sent for the wood of its corner posts: the plan did not
 * know a wood that nobody had seen. How soon does somebody leave for it, in how many directions, and when does the first log of it stand?
 * {@code -PlabReport=true} only prints the lines.
 */
public final class FarWoodProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int CREW = Integer.getInteger("olympus.test.labCrew", 10), FAR = Integer.getInteger("olympus.test.labFar", 230),
            BUDGET = Integer.getInteger("olympus.test.labTicks", 6000), SIDE = 9, SETTLE = 40, AWAY = 64;
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    /** A world remembers every wood that somebody has seen, so each copy asks for another one. */
    private static final List<String> WOODS = List.of("spruce", "birch", "jungle");
    private static final List<Direction> WHERE = List.of(Direction.EAST, Direction.NORTH, Direction.WEST);
    private static final int COPIES = Math.min(WOODS.size(), Integer.getInteger("olympus.test.labCopies", WOODS.size()));

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> results = new ArrayList<>();
    private final Map<Direction, Integer> left = new EnumMap<>(Direction.class);
    private Tasks tasks;
    private SchematicBuild build;
    private BlockPos origin;
    private int ticks, copy, age, seen, first, late;

    @Override public int limit() { return COPIES * (BUDGET + 200) + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            tasks = StockProbe.tasks();
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (copy == COPIES) {
            results.forEach(line -> LOG.info("LAB_RESULT far-wood {}", line));
            SiteStage.check(REPORT || late == 0, "Far wood: houses that did not stand in time: " + late);
            return true;
        }
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        look(server, now);
        if (now % 400 == 0) LOG.info("LAB_PROGRESS copy={} age={} done={}/{} {}", copy + 1, now, build.verified(), build.total(), crew.stream().map(tasks::state).toList());
        if (!build.built() && now < BUDGET) return false;
        if (!build.built()) late++;
        results.add(String.format(Locale.ROOT, "copy=%d wood=%s far=%d built=%s done=%d/%d left=%s seen=%d first=%d", copy + 1, WOODS.get(copy), FAR,
                build.built() ? now : "never", build.verified(), build.total(), left, seen, first));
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
        left.clear();
        seen = first = -1;
        origin = new BlockPos(1500 * copy, SiteStage.FLOOR, SiteStage.shift);
        var level = server.overworld();
        var to = WHERE.get(copy);
        for (int i = 0; i < 12; i++) tree(level, origin.relative(to, FAR + i / 4 * 7).relative(to.getClockWise(), i % 4 * 7 - 10), WOODS.get(copy));
        for (int i = 0; i < 6; i++) tree(level, origin.relative(Direction.SOUTH, 48 + i / 3 * 7).east(i % 3 * 7), "oak");
        int boards = Math.ceilDiv((int) house().values().stream().filter("minecraft:oak_planks"::equals).count(), CREW) + 6;
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            SiteStage.kit(p, Map.of("bread", 8, "stone_axe", 1, "stone_pickaxe", 1, "stone_shovel", 1, "dirt", 16, "oak_planks", boards));
            SiteStage.put(p, origin.offset(-4, 0, i));
        }
    }

    /** Six logs and a crown, as it grows. */
    private static void tree(ServerLevel level, BlockPos foot, String wood) {
        BlockState log = SiteStage.state("minecraft:" + wood + "_log"), leaf = SiteStage.state("minecraft:" + wood + "_leaves[distance=1]");
        level.getChunk(foot.getX() >> 4, foot.getZ() >> 4);
        for (int y = 3; y <= 6; y++) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            if (Math.abs(x) + Math.abs(z) <= (y == 6 ? 1 : 3)) level.setBlock(foot.offset(x, y, z), leaf, 2 | 16);
        for (int y = 0; y < 6; y++) level.setBlock(foot.above(y), log, 2 | 16);
    }

    private void order(MinecraftServer server) {
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("far-wood-" + WOODS.get(copy), SIDE, 6, SIDE, house()));
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("far-wood-" + copy + ".json")), SchematicRecipes.capture(server), null);
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }

    private void look(MinecraftServer server, int now) {
        String log = WOODS.get(copy) + "_log";
        for (var agent : crew) {
            var p = SiteStage.player(server, agent);
            int dx = p.getBlockX() - origin.getX(), dz = p.getBlockZ() - origin.getZ();
            if (Math.max(Math.abs(dx), Math.abs(dz)) > AWAY && tasks.state(agent).contains(log)) left.putIfAbsent(Direction.getApproximateNearest(dx, 0, dz), now);
        }
        if (seen < 0 && tasks.claims().vision.forage.sighted(log, origin.getX(), origin.getZ(), 1000, server.getTickCount())) seen = now;
        if (first < 0 && now % 10 == 0 && house().entrySet().stream().anyMatch(e -> e.getValue().contains(log) && server.overworld().getBlockState(origin.offset(e.getKey())).is(SiteStage.state(e.getValue()).getBlock()))) first = now;
    }

    /** A floor and walls of oak boards with a doorway, and the lowest course of the walls of that wood. Everything above waits for it. */
    private Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 6; y++) for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) {
            boolean wall = x == 0 || x == SIDE - 1 || z == 0 || z == SIDE - 1;
            if (y > 0 && y < 5 && !wall || z == 0 && x == 4 && (y == 1 || y == 2)) continue;
            blocks.put(new BlockPos(x, y, z), y == 1 ? "minecraft:" + WOODS.get(copy) + "_log[axis=y]" : "minecraft:oak_planks");
        }
        return blocks;
    }
}
