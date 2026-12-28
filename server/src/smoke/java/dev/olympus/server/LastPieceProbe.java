package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * One builder has the last board of the house in the pack, and its cell opens a moment after that builder has set out for a furnace with eight stones
 * that nobody needs any more, {@link #OVEN} blocks away. The other one brings the block under it. How long does the house wait for the board? At the
 * lodge r6-fin7 Atlas had the last door, was on the way to such a furnace for 542 ticks, and the only cell that was open waited for that long.
 * In the case {@code two} a second one with such a board is on the way to a furnace as well. Only one of them is to turn round, see {@code schematic_errand_last} in the
 * log. In the case {@code sapling} the last piece is a door, which nobody hangs before the logs beside it stand, and its owner has a spare sapling and bone
 * meal. At the lodge r3-n19 Demeter went to plant one with the last doors in the pack and did not find back over the water. 1,239 of 1,240 blocks stood for
 * 2,800 ticks. {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class LastPieceProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final String[] CASES = System.getProperty("olympus.test.labCase", "one,one,one,two,two,sapling").split(",");
    private static final int TURNS = CASES.length, OVEN = 60, LOGS = 24, LATER = 90, BUDGET = 1600, SOON = 260;

    private final Agent holder = new Agent("Atlas", "Atlas"), other = new Agent("Hermes", "Hermes"), second = new Agent("Iris", "Iris");
    private final List<String> late = new ArrayList<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, turn, settle, age, open;
    private int[] far;

    @Override public int limit() { return TURNS * (BUDGET + 200) + 3000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var agent : List.of(holder, other, second)) command.accept("spawn " + agent.alias());
            return false;
        }
        if (Stream.of(holder, other, second).anyMatch(agent -> SiteStage.player(server, agent) == null)) return false;
        if (settle == 0 && turn == 0) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
            List.of(holder, other, second).forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        }
        if (build == null) {
            if (settle++ == 0) stage(server);
            if (settle < 60) return false;
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(sapling() ? gate(recipes) : post(recipes), origin(), crew(), tasks, new SchematicArchive(Path.of("last-piece-" + turn + ".json")), recipes, null);
            build.awaited = true;
            tasks.claims().reserveYard(build, build.area());
            var loads = tasks.claims().loads;
            var home = SiteKiln.cell(origin());
            if (sapling()) start(server, holder);
            else for (int i = 0; i < holders().size(); i++) {
                var kiln = loads.learn(SiteKiln.cell(oven(i)), home, SiteKiln.cell(oven(i).south()), false, server.getTickCount());
                loads.closed(kiln, "stone", 8, 0, SiteKiln.cell(oven(i).south()), server.getTickCount());
                start(server, holders().get(i));
            }
            age = 0;
            far = new int[holders().size()];
            open = -1;
            return false;
        }
        if (++age == LATER) start(server, other);
        for (var agent : crew()) SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
        for (int i = 0; i < far.length; i++) far[i] = Math.max(far[i], (int) Math.sqrt(SiteStage.player(server, holders().get(i)).blockPosition().distSqr(origin())));
        if (open < 0 && (sapling() ? build.verified() >= LOGS : server.overworld().getBlockState(origin()).is(Blocks.COBBLESTONE))) open = age;
        if (age % (sapling() ? 40 : 200) == 0) LOG.info("LAB_PROGRESS turn={} age={} done={}/{} {}", turn, age, build.verified(), build.total(), crew().stream().map(tasks::state).toList());
        boolean over = build.verified() >= build.total();
        if (!over && age < BUDGET) return false;
        int wait = over && open >= 0 ? age - open : -1;
        LOG.info("LAB_RESULT last-piece turn={} case={} open={} waited={} far={}", turn, CASES[turn], open, wait, far);
        if (wait < 0 || wait > SOON) late.add(turn + " " + wait);
        for (var agent : crew()) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        settle = 0;
        if (++turn < TURNS) return false;
        SiteStage.check(REPORT || late.isEmpty(), "Last piece: too late " + late);
        return true;
    }

    private boolean sapling() { return CASES[turn].equals("sapling"); }
    private List<Agent> holders() { return CASES[turn].equals("two") ? List.of(holder, second) : List.of(holder); }
    private List<Agent> crew() { return CASES[turn].equals("two") ? List.of(holder, other, second) : List.of(holder, other); }
    private void start(MinecraftServer server, Agent agent) { tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished); }

    private BlockPos origin() { return new BlockPos(200 + 200 * turn, SiteStage.FLOOR, 200 + SiteStage.shift); }
    private BlockPos oven(int i) { return origin().offset(6 * i, 0, -OVEN); }

    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        SiteStage.kit(SiteStage.player(server, other), Map.of("cobblestone", 1));
        SiteStage.put(SiteStage.player(server, other), origin().offset(0, 0, 8));
        if (sapling()) {
            SiteStage.kit(SiteStage.player(server, other), Map.of("oak_log", LOGS, "stone_axe", 1));
            SiteStage.kit(SiteStage.player(server, holder), Map.of("oak_door", 1, "oak_sapling", 1, "bone_meal", 6, "stone_axe", 1));
            SiteStage.put(SiteStage.player(server, holder), origin().offset(2, 0, 3));
            return;
        }
        var level = server.overworld();
        for (int i = 0; i < holders().size(); i++) {
            var p = SiteStage.player(server, holders().get(i));
            SiteStage.kit(p, Map.of("oak_planks", 1, "stone_pickaxe", 1));
            SiteStage.put(p, origin().offset(2 + 4 * i, 0, 0));
            level.getChunk(oven(i).getX() >> 4, oven(i).getZ() >> 4);
            level.setBlockAndUpdate(oven(i), Blocks.FURNACE.defaultBlockState());
            if (level.getBlockEntity(oven(i)) instanceof FurnaceBlockEntity furnace) furnace.setItem(2, new ItemStack(Items.STONE, 8));
            tasks.claims().kilns.placed(p, oven(i));
        }
    }

    /** A row of logs, and a door at the end of it. */
    private static SchematicPlan gate(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[2 * (LOGS + 1)];
        for (int x = 0; x < LOGS; x++) cells[x] = 1;
        cells[LOGS] = 2;
        cells[2 * LOGS + 1] = 3;
        var model = new SchematicFile.Model("schem", LOGS + 1, 2, 1, List.of("minecraft:air", "minecraft:oak_log",
                "minecraft:oak_door[half=lower]", "minecraft:oak_door[half=upper]"), cells, LOGS + 2, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("last-door", model, recipes, Map.of());
    }

    /** One block of cobblestone, and a board on top of it. */
    private static SchematicPlan post(List<SchematicMaterials.Recipe> recipes) {
        var model = new SchematicFile.Model("schem", 1, 2, 1, List.of("minecraft:air", "minecraft:cobblestone", "minecraft:oak_planks"), new short[]{1, 2}, 2, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("last-piece", model, recipes, Map.of());
    }
}
