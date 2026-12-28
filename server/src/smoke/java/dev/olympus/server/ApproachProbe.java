package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Two loads come home from the far side of a house: 48 stones for the bricks and 25 logs for the boards. The plot lies in a dip,
 * open on one side only, and a mate stands there. The walls stand already, and what is missing lies on the side the two come from,
 * at the foot of a slope anybody can walk down. At a lodge of the 25th all came home to one point on the open side: 59 stones needed 963
 * ticks for 48 blocks and 47 stones 2,177 for 63, while two furnaces burned and 130 boards could have been laid.
 * Eight sites at a time, and {@code -PlabCopies} repeats them. Counts the ticks until each of the two has an own step at the site, until the
 * first board lies and until the first stones are in a furnace.
 */
public final class ApproachProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int COPIES = Integer.getInteger("olympus.test.labCopies", 1), TIME = Integer.getInteger("olympus.test.labTicks", 3_000);
    private static final int SITES = 8, CREW = 3, W = 26, L = 14, STRIP = 3, BOARDS = 20, HIGH = 5, FAR = 40;
    /** For 40 blocks on foot and down a slope, and then for the first board and the first furnace. */
    private static final int NEAR = 300, LAID = 400, FIRE = 400;

    private static final class Run {
        final BlockPos origin;
        final List<Agent> crew;
        final int[] near = {-1, -1}, again = {-1, -1, -1};
        SchematicBuild build;
        int laid = -1, fire = -1;
        Run(BlockPos origin, List<Agent> crew) { this.origin = origin; this.crew = crew; }
        boolean over() { return near[0] >= 0 && near[1] >= 0 && laid >= 0 && fire >= 0; }
    }

    private final List<Run> runs = new ArrayList<>();
    private final List<String> late = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicPlan plan;
    private Tasks tasks;
    private int ticks, round, age;

    @Override public int limit() { return COPIES * (TIME + 200) + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var slots = Roster.SLOTS.subList(0, SITES * CREW);
        if (tasks == null) {
            tasks = StockProbe.tasks();
            slots.forEach(slot -> command.accept("spawn " + slot));
        }
        if (slots.stream().anyMatch(slot -> SiteStage.player(server, new Agent(slot, slot)) == null)) return false;
        if (++ticks == 40) for (var slot : slots) {
            command.accept("mode " + slot + " manual");
            command.accept("combat " + slot + " false");
        }
        if (ticks < 60) return false;
        if (plan == null) {
            recipes = SchematicRecipes.capture(server);
            plan = SiteStage.plan(server, new SchematicProbe.Spec("approach", W, 4, L, house()));
        }
        if (runs.isEmpty()) {
            SiteStage.forget(tasks);
            for (int i = 0; i < SITES; i++) runs.add(new Run(new BlockPos(200 + 112 * i, SiteStage.FLOOR, SiteStage.shift + 160 * round),
                    slots.subList(i * CREW, (i + 1) * CREW).stream().map(slot -> new Agent(slot, slot)).toList()));
            age = -SITES - 40;
        }
        age++;
        // One site a tick.
        if (age <= -40) stage(server, runs.get(age + 40 + SITES - 1));
        if (age < 0) return false;
        for (var run : runs) follow(server, run);
        if (age < TIME && runs.stream().anyMatch(run -> !run.over())) return false;
        for (int i = 0; i < SITES; i++) {
            var run = runs.get(i);
            LOG.info("LAB_RESULT approach copy={} site={} stones={} logs={} laid={} fire={}", round + 1, i, run.near[0], run.near[1], run.laid, run.fire);
            for (int near : run.near) if (near < 0 || near > NEAR) late.add((round + 1) + "." + i + " " + near);
            if (run.laid < 0 || run.laid > LAID || run.fire < 0 || run.fire > FIRE) late.add((round + 1) + "." + i + " board " + run.laid + " fire " + run.fire);
            run.build.pause();
            for (var agent : run.crew) tasks.cancel(agent, SiteStage.player(server, agent));
            tasks.claims().releaseYard(run.build);
        }
        LOG.info("LAB_RESULT all approach copy={} near={} laid={} fire={}", round + 1, runs.stream().flatMapToInt(run -> java.util.Arrays.stream(run.near)).sorted().boxed().toList(),
                runs.stream().map(run -> run.laid).sorted().toList(), runs.stream().map(run -> run.fire).sorted().toList());
        runs.clear();
        if (++round < COPIES) return false;
        SiteStage.check(REPORT || late.isEmpty(), "Came home too late: " + late);
        return true;
    }

    private void stage(MinecraftServer server, Run run) {
        ground(server.overworld(), run.origin);
        var stones = SiteStage.player(server, run.crew.get(0));
        SiteStage.kit(stones, Map.of("cobblestone", 48, "furnace", 1, "coal", 8, "stone_pickaxe", 1));
        SiteStage.put(stones, run.origin.offset(8, HIGH, -FAR));
        var logs = SiteStage.player(server, run.crew.get(1));
        SiteStage.kit(logs, Map.of("oak_log", 25));
        SiteStage.put(logs, run.origin.offset(17, HIGH, -FAR));
        var mate = SiteStage.player(server, run.crew.get(2));
        SiteStage.kit(mate, Map.of());
        SiteStage.put(mate, run.origin.offset(W / 2, 0, L + 3));
    }

    private void follow(MinecraftServer server, Run run) {
        if (run.build == null) {
            run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, new SchematicArchive(Path.of("approach-" + run.origin.getX() + "-" + round + ".json")), recipes, null);
            run.build.awaited = true;
            tasks.claims().reserveYard(run.build, run.build.area());
            for (int i = 0; i < CREW; i++) start(server, run, i);
            return;
        }
        for (int i = 0; i < CREW; i++) {
            var agent = run.crew.get(i);
            var p = SiteStage.player(server, agent);
            SiteStage.check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
            if (run.again[i] == age) {
                run.build.transfer(agent, agent);
                start(server, run, i);
            }
            String doing = tasks.state(agent);
            if (i < 2 && run.near[i] < 0 && run.build.away(p.blockPosition()) <= 10 && !doing.contains("walking to")) run.near[i] = age;
            if (age % 100 == 0 && i < 2 && !run.over()) LOG.info("LAB_PACE who={} age={} at={} doing={}", agent.alias(), age, p.blockPosition().subtract(run.origin).toShortString(), doing);
        }
        if (run.laid < 0 && run.build.stats().paid() > 0) run.laid = age;
        if (run.fire < 0 && age % 5 == 0 && burns(server.overworld(), run.origin)) run.fire = age;
    }

    private void start(MinecraftServer server, Run run, int i) {
        var agent = run.crew.get(i);
        var site = run.build;
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), site.member(agent), result -> {
            site.finished(result);
            if (!result.status().equals("succeeded") && !site.built() && site.active()) run.again[i] = age + 60;
        });
    }

    private static boolean burns(ServerLevel level, BlockPos origin) {
        for (int x = origin.getX() - 24 >> 4; x <= origin.getX() + W + 24 >> 4; x++) for (int z = origin.getZ() - 24 >> 4; z <= origin.getZ() + L + 24 >> 4; z++)
            for (var entity : level.getChunk(x, z).getBlockEntities().values()) if (entity instanceof FurnaceBlockEntity oven && !oven.getItem(0).isEmpty()) return true;
        return false;
    }

    /** A dip with a slope on three sides, a block up for each step out, and level ground on the fourth. */
    private static int high(int x, int z) { return Math.clamp(Math.max(-1 - z, z >= L ? 0 : Math.max(-1 - x, x - W)), 0, HIGH); }

    private static void ground(ServerLevel level, BlockPos origin) {
        for (int x = -24; x < W + 24; x++) for (int z = -FAR - 8; z < L + 20; z++) {
            int high = high(x, z);
            level.getChunk(origin.getX() + x >> 4, origin.getZ() + z >> 4);
            for (int y = 0; y < high; y++) level.setBlock(origin.offset(x, y, z), y < high - 1 ? Blocks.DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState(), 2 | 16);
        }
        // The walls, with the door to the open side.
        for (int x = 0; x < W; x++) for (int z = STRIP; z < L; z++) for (int y = 0; y < 4; y++) if (wall(x, y, z))
            level.setBlock(origin.offset(x, y, z), Blocks.SPRUCE_PLANKS.defaultBlockState(), 2 | 16);
    }

    private static boolean wall(int x, int y, int z) {
        return z >= STRIP && (x == 0 || x == W - 1 || z == STRIP || z == L - 1) && (z != L - 1 || x != W / 2 || y > 1);
    }

    /** The walls and before them a porch of boards with bricks at the end. */
    private static Map<BlockPos, String> house() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < W; x++) for (int z = 0; z < STRIP; z++) b.put(new BlockPos(x, 0, z), x < BOARDS ? "oak_planks" : "stone_bricks");
        for (int x = 0; x < W; x++) for (int z = STRIP; z < L; z++) for (int y = 0; y < 4; y++) if (wall(x, y, z)) b.put(new BlockPos(x, y, z), "spruce_planks");
        return b;
    }
}
