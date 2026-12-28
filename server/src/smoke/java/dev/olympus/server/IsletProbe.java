package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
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
 * A row of logs, and the only ones lie in the pack of somebody on an islet with three blocks of water round it, who has no way from there on
 * foot. The other builder has empty hands and a grove within sight. How long until the row stands? At a lodge of the 25th somebody stood
 * like that beside the house with twenty-five logs from tick 10,800 to the end. Eleven mates were sent for them in vain, and as the logs
 * counted as being on the site nobody fetched any others.
 *
 * <p>{@code -PlabCase} takes a list. {@code trench} has a dry drop of six blocks in place of the water, which the holder cannot see the bottom of.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class IsletProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "islet").split(","));
    private static final int SIDE = 6, LOGS = 25, BUDGET = 4000, SOON = 1800, MOAT = 3, DROP = 6, KNOWN = 200;

    private final Agent holder = new Agent("Apollo", "Apollo"), mate = new Agent("Hermes", "Hermes");
    private final List<Agent> crew = List.of(holder, mate);
    private final List<String> late = new ArrayList<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, age, turn, settle, shut, shutFrom;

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
            build = new SchematicBuild(row(recipes), origin(), crew, tasks, new SchematicArchive(Path.of("islet-" + turn + ".json")), recipes, null);
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) tasks.start(agent, player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
            age = shut = shutFrom = 0;
            return false;
        }
        age++;
        if (build.cutOff(holder) && shut++ == 0) shutFrom = age;
        for (var agent : crew) player(server, agent).getFoodData().setFoodLevel(20);
        if (age % 200 == 0) LOG.info("LAB_PROGRESS case={} age={} done={}/{} {}", CASES.get(turn), age, build.verified(), build.total(), crew.stream().map(tasks::state).toList());
        boolean stands = build.verified() == build.total();
        if (!stands && age < BUDGET) return false;
        var p = player(server, holder);
        LOG.info("LAB_RESULT {} stands={} ticks={} done={}/{} holder={} logs={} cutOff={} from={}", CASES.get(turn), stands, age, build.verified(), build.total(),
                p.blockPosition().toShortString(), SchematicSupply.held(p).getOrDefault("oak_log", 0), shut, shutFrom);
        if (!stands || age > SOON) late.add(CASES.get(turn) + (stands ? " " + age + " ticks" : " never"));
        if (shut == 0 || shutFrom > KNOWN) late.add(CASES.get(turn) + " cut off for " + shut + " ticks from " + shutFrom);
        for (var agent : crew) tasks.cancel(agent, player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        settle = 0;
        if (++turn < CASES.size()) return false;
        if (!REPORT && !late.isEmpty()) throw new AssertionError("Islet: too late " + late);
        return true;
    }

    private BlockPos origin() { return new BlockPos(40 + 80 * turn, -51, 40); }

    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        var level = server.overworld();
        crew.forEach(agent -> player(server, agent).getInventory().clearContent());
        var islet = origin().offset(-5, 0, 0);
        boolean dry = CASES.get(turn).equals("trench");
        for (int x = -MOAT; x <= MOAT; x++) for (int z = -MOAT; z <= MOAT; z++) if (x != 0 || z != 0) for (int y = 1; y <= (dry ? DROP : 2); y++)
            level.setBlockAndUpdate(islet.offset(x, -y, z), (dry ? Blocks.AIR : Blocks.WATER).defaultBlockState());
        for (int tree = 0; tree < 4; tree++) tree(level, origin().offset(SIDE + 8 + 5 * (tree % 2), 0, 5 * (tree / 2)));
        put(player(server, holder), islet);
        put(player(server, mate), origin().offset(SIDE + 2, 0, 1));
        give(player(server, holder), "oak_log", LOGS);
        give(player(server, mate), "stone_axe", 1);
    }

    /** Four logs with a crown, as they grow. */
    private static void tree(ServerLevel level, BlockPos foot) {
        level.setBlockAndUpdate(foot.below(), Blocks.DIRT.defaultBlockState());
        for (int y = 0; y < 5; y++) level.setBlockAndUpdate(foot.above(y), Blocks.OAK_LOG.defaultBlockState());
        for (int y = 3; y <= 5; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (level.getBlockState(foot.offset(x, y, z)).isAir())
            level.setBlockAndUpdate(foot.offset(x, y, z), Blocks.OAK_LEAVES.defaultBlockState());
    }

    private static SchematicPlan row(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[SIDE];
        Arrays.fill(cells, (short) 1);
        var model = new SchematicFile.Model("schem", SIDE, 1, 1, List.of("minecraft:air", "minecraft:oak_log"),
                cells, cells.length, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("islet", model, recipes, Map.of());
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) { return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id()); }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        if (!p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count))) throw new AssertionError("Islet: cannot carry " + id);
    }
}
