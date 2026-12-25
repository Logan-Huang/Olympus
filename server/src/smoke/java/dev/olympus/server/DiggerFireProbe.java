package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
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
 * A digger comes home with twenty-six stones and a furnace, and the wall has no brick yet. How long until something burns?
 * {@code wood} has the boards for the fire in the same pack, {@code mate} in that of the other builder, who has no pickaxe. At two lodges of
 * the 25th the digger went back to the rock with all of it, and the first fire came 1,500 and 2,000 ticks after the first stones.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class DiggerFireProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "wood,mate").split(","));
    private static final int SIDE = 8, STONES = 26, BUDGET = 2400, SOON = 400, NEAR = 24;

    private final Agent digger = new Agent("Atlas", "Atlas"), mate = new Agent("Hermes", "Hermes");
    private final List<Agent> crew = List.of(digger, mate);
    private final List<String> late = new ArrayList<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, age, turn, settle, before;

    @Override public int limit() { return CASES.size() * (BUDGET + 200) + 3000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (ticks == 0 && tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
        }
        if (crew.stream().anyMatch(agent -> player(server, agent) == null)) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (ticks == 40) crew.forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        if (ticks < 60) return false;
        if (build == null) {
            if (settle++ == 0) stage(server);
            if (settle < 20) return false;
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(floor(recipes), origin(), crew, tasks, new SchematicArchive(Path.of("digger-fire-" + turn + ".json")), recipes, null);
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) tasks.start(agent, player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
            age = 0;
            before = lit(server);
            return false;
        }
        age++;
        for (var agent : crew) player(server, agent).getFoodData().setFoodLevel(20);
        if (age % 200 == 0) LOG.info("LAB_PROGRESS case={} age={} done={}/{} {}", CASES.get(turn), age, build.verified(), build.total(), crew.stream().map(tasks::state).toList());
        boolean burns = lit(server) > before;
        if (!burns && age < BUDGET) return false;
        var p = player(server, digger);
        LOG.info("LAB_RESULT digger-fire case={} burns={} ticks={} away={}", CASES.get(turn), burns, age, Math.round(Math.sqrt(p.blockPosition().distSqr(origin()))));
        if (!burns || age > SOON) late.add(CASES.get(turn) + " " + (burns ? age : "never"));
        for (var agent : crew) tasks.cancel(agent, player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        settle = 0;
        if (++turn < CASES.size()) return false;
        if (!REPORT && !late.isEmpty()) throw new AssertionError("Digger fire: too late " + late);
        return true;
    }

    private BlockPos origin() { return new BlockPos(40 + 80 * turn, -51, 40); }

    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        crew.forEach(agent -> player(server, agent).getInventory().clearContent());
        var p = player(server, digger);
        put(p, origin().offset(-3, 0, 2));
        put(player(server, mate), origin().offset(-3, 0, 5));
        give(p, "stone_pickaxe", 1);
        give(p, "furnace", 1);
        give(p, "cobblestone", STONES);
        give(CASES.get(turn).equals("wood") ? p : player(server, mate), "oak_planks", 32);
    }

    /** Burning furnaces on the plot and around it. */
    private int lit(MinecraftServer server) {
        int lit = 0;
        for (var at : BlockPos.betweenClosed(origin().offset(-NEAR, -1, -NEAR), origin().offset(NEAR, 3, NEAR))) {
            var state = server.overworld().getBlockState(at);
            if (state.is(Blocks.FURNACE) && state.getValue(BlockStateProperties.LIT)) lit++;
        }
        return lit;
    }

    private static SchematicPlan floor(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[SIDE * SIDE];
        Arrays.fill(cells, (short) 1);
        var model = new SchematicFile.Model("schem", SIDE, 1, SIDE, List.of("minecraft:air", "minecraft:stone_bricks"),
                cells, cells.length, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("digger-fire", model, recipes, Map.of());
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) { return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id()); }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        if (!p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count))) throw new AssertionError("Digger fire: cannot carry " + id);
    }
}
