package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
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
 * The first floor of a house across a hillside: 22 by 12 boards, five columns of them on level ground, 180 gaps of one to three blocks under the lower side and
 * 216 blocks of earth in the upper one. Eight residents stand beside it, each with 64 boards and an iron shovel and no earth. How many boards lie after 400, 800, 1,200
 * and 1,600 ticks? At a lodge of the 26th 15 to 40 boards could go in all the time, and nine people had laid 27 of them after 1,200 ticks: half of their time went
 * into earth from elsewhere for the gaps, and nobody dug the hill.
 * {@code -PlabCopies=3}. Fails when fewer than {@link #DUE} boards lie after 400 ticks, unless {@code -PlabReport=true}.
 */
public final class HillFloorProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int COPIES = Integer.getInteger("olympus.test.labCopies", 3), RATE = Integer.getInteger("olympus.test.labRate", 200);
    private static final int CREW = 8, W = 22, L = 12, H = 3, BUDGET = 4_000, SETTLE = 20, ROUND = 24, DUE = 100;

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> results = new ArrayList<>();
    private final Map<Integer, Integer> laid = new LinkedHashMap<>();
    private Tasks tasks;
    private SchematicPlan plan;
    private SchematicBuild build;
    private BlockPos origin;
    private int ticks, copy, age, late, floor, elsewhere;

    @Override public int limit() { return COPIES * (BUDGET + 200) + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            tasks = StockProbe.tasks();
            plan = SiteStage.plan(server, new SchematicProbe.Spec("hill-floor", W, H, L, house()));
            server.tickRateManager().setTickRate(RATE);
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (copy == COPIES) {
            results.forEach(line -> LOG.info("LAB_RESULT hill-floor {}", line));
            SiteStage.check(REPORT || late == 0, "Hill floor: too few boards after 400 ticks: " + late);
            return true;
        }
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        for (var agent : crew) {
            SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
            if (String.valueOf(tasks.state(agent)).contains("earth")) elsewhere++;
        }
        if (now == 400 || now == 800 || now == 1_200 || now == 1_600) laid.put(now, boards(server.overworld()));
        if (now % 20 == 0 && floor < 0 && boards(server.overworld()) == W * L) floor = now;
        if (now % 200 == 0) LOG.info("LAB_PROGRESS copy={} age={} boards={} done={}/{} ground={} {}", copy + 1, now, boards(server.overworld()), build.verified(), build.total(), build.groundwork(),
                crew.stream().map(tasks::state).toList());
        if (!build.built() && now < BUDGET) return false;
        if (laid.getOrDefault(400, 0) < DUE) late++;
        results.add("copy=" + (copy + 1) + " boards=" + laid + " floor=" + floor + " built=" + (build.built() ? now : "never") + " done=" + build.verified() + "/" + build.total() + " elsewhere=" + elsewhere
                + " " + build.stats().line(origin));
        LOG.info("LAB_PROGRESS {}", results.getLast());
        if (!build.built()) build.pause();
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        for (var drop : server.overworld().getEntitiesOfClass(ItemEntity.class, new AABB(origin).inflate(80))) drop.discard();
        tasks.claims().releaseYard(build);
        build = null;
        copy++;
        age = 0;
        return false;
    }

    private void stage(Consumer<String> command, MinecraftServer server) {
        SiteStage.forget(tasks);
        laid.clear();
        floor = -1;
        elsewhere = 0;
        origin = new BlockPos(100 + 160 * copy, SiteStage.FLOOR, SiteStage.shift);
        hill(server.overworld());
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            SiteStage.kit(p, Map.of("bread", 8, "iron_shovel", 1, "oak_planks", 64));
            SiteStage.put(p, origin.offset(8 + i % 4, 0, -5 - i / 4));
        }
    }

    private void order(MinecraftServer server) {
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("hill-floor-" + copy + ".json")), SchematicRecipes.capture(server), null);
        // As in a real order. Without it nobody leaves the ground for a load.
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }

    private int boards(ServerLevel level) {
        int laid = 0;
        for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) if (level.getBlockState(origin.offset(x, 0, z)).is(Blocks.OAK_PLANKS)) laid++;
        return laid;
    }

    /** How high the ground lies over the floor in this column. */
    private static int high(int x) { return x < 2 ? -3 : x < 5 ? -2 : x < 8 ? -1 : x < 13 ? 0 : x < 16 ? 1 : x < 19 ? 2 : 3; }

    /** Earth with grass on it, in one slope from side to side, with the yard round the house. */
    private void hill(ServerLevel level) {
        for (int x = -ROUND; x < W + ROUND; x++) for (int z = -ROUND; z < L + ROUND; z++) for (int y = -4; y < 4; y++) {
            var at = origin.offset(x, y, z);
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, (y >= high(x) ? Blocks.AIR : y == high(x) - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    /** A floor of boards and two courses of a wall round it, with a doorway on the level side. */
    private static Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) {
            boolean wall = x == 0 || z == 0 || x == W - 1 || z == L - 1;
            if (y == 0 || wall && !(z == 0 && x == 10)) blocks.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        }
        return blocks;
    }
}
