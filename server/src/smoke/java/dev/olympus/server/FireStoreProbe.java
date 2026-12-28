package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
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
 * Six come with 132 stones and 15 logs each to a house whose floor is of stone bricks, and two with nothing. Three hundred logs lie in a house of the crew forty
 * blocks away. In the owner's case of the 26th December nobody of seven like them made a furnace before the last of the logs was spoken for, 2,270 ticks after the
 * order. When does the first furnace burn, and when does the house stand? {@code -PlabReport=true} only prints the lines.
 */
public final class FireStoreProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int CREW = 8, CARRIERS = 6, SIDE = 13, BUDGET = Integer.getInteger("olympus.test.labTicks", 6000), LATE = 300;
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    /** Nobody uses a store under the ground, and the flat world lies deep. So all of it stands on a meadow in the air. */
    private static final BlockPos CORNER = new BlockPos(200, 71, 0), ORIGIN = CORNER.offset(52, 0, 0);

    private final List<Agent> crew = new ArrayList<>();
    private final StringBuilder fires = new StringBuilder();
    private Tasks tasks;
    private SchematicBuild build;
    private int ticks, age = -60, first = -1;

    @Override public int limit() { return BUDGET + 3_000; }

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
        if (++age == -50) stage(server, command);
        if (age < 0) return false;
        if (age == 0) order(server);
        if (age % 20 == 0) {
            int lit = lit(server);
            if (lit > 0 && first < 0) first = age;
            if (age % 200 == 0) fires.append(age).append(':').append(lit).append(' ');
        }
        if (age % 200 == 0) LOG.info("LAB_PROGRESS age={} done={}/{} {}", age, build.verified(), build.total(), crew.stream().map(tasks::state).toList());
        if (!build.built() && age < BUDGET) return false;
        LOG.info("LAB_RESULT fire-store first={} built={} done={}/{} burning={}", first, build.built() ? age : "never", build.verified(), build.total(), fires);
        if (!build.built()) build.pause();
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        SiteStage.check(REPORT || build.built() && first >= 0 && first <= LATE, "The first furnace burnt after " + first);
        return true;
    }

    private void stage(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        for (var at : BlockPos.betweenClosed(CORNER.offset(-12, -3, -24), CORNER.offset(92, 0, 40))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, (at.getY() < CORNER.getY() ? Blocks.STONE : Blocks.GRASS_BLOCK).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        MegabaseProbe.depot(server, level, Map.of("oak_log", 300), depth -> CORNER);
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            var pack = new LinkedHashMap<>(Map.of("bread", 8, "stone_axe", 1, "stone_pickaxe", 1, "stone_shovel", 1, "dirt", 16));
            if (i < CARRIERS) pack.putAll(Map.of("cobblestone", 132, "oak_log", 15));
            SiteStage.kit(p, pack);
            SiteStage.put(p, ORIGIN.offset(-6, 1, i));
        }
    }

    private void order(MinecraftServer server) {
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("fire-store", SIDE, 6, SIDE, house()));
        build = new SchematicBuild(plan, ORIGIN, crew, tasks, new SchematicArchive(Path.of("fire-store.json")), SchematicRecipes.capture(server), null);
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }

    private static int lit(MinecraftServer server) {
        int lit = 0;
        for (var at : BlockPos.betweenClosed(ORIGIN.offset(-24, -1, -24), ORIGIN.offset(SIDE + 24, 4, SIDE + 24))) {
            var state = server.overworld().getBlockState(at);
            if (state.getBlock() instanceof AbstractFurnaceBlock && state.getValue(AbstractFurnaceBlock.LIT)) lit++;
        }
        return lit;
    }

    /** A floor of bricks, walls of logs with a doorway, and a roof of boards. */
    private static Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 6; y++) for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) {
            boolean wall = x == 0 || x == SIDE - 1 || z == 0 || z == SIDE - 1;
            if (y > 0 && y < 5 && !wall || z == 0 && x == 6 && (y == 1 || y == 2)) continue;
            blocks.put(new BlockPos(x, y, z), y == 0 ? "minecraft:stone_bricks" : y < 5 ? "minecraft:oak_log[axis=y]" : "minecraft:oak_planks");
        }
        return blocks;
    }
}
