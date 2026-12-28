package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Walls of bricks with a few windows below and many above. Five of ten come with a load of stones from the rock, two with all the sand.
 * When are the first bricks in the wall, when the last ones, and when does the house stand? At a lodge of the 25th a third of what burned
 * in the first furnaces were panes, for four windows that could be set, while 56 bricks could be laid and there was none.
 * {@code -PlabCase=panes} is the end of a house: a furnace in each pack, most of the bricks burnt and the others about to go in, and all the sand
 * in two packs. When is the last pane in? At a lodge of the 25th sixteen sand lay in one furnace while ten others stood empty.
 * With {@code -PlabCase=rests} the stones for the last bricks lie in five packs, one to three in each.
 * {@code -PlabCase=high} has a block of boards on top, so that there is work for all until the last pane is out of the fire. How many walks
 * do 64 panes take? In the middle of eight lodges of the 26th 228 walks brought 374, less than two each. {@code -PlabFloors=12} makes a house of more than
 * 2,000 cells out of it, for which nobody counts the rows that wait for a cell.
 * {@code -PlabCase=plate -PlabSide=50 -PlabFloors=8 -PlabTicks=1500 -PlabReport=true} is nothing but 20,000 boards, and a whole layer of them is open. What does a count of its rows cost a tick, {@code us=}
 * in {@code schematic_scarce}?
 * {@code -PlabCase=fired} has walls of smooth sandstone and a roof. Five packs hold every piece of sandstone that it takes, and a bank with more of it
 * stands in sight. Does anybody dig there for what burns already?
 * {@code -PlabCopies=3}. Fails when a house does not stand in time, unless {@code -PlabReport=true}.
 */
public final class KilnShareProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int COPIES = Integer.getInteger("olympus.test.labCopies", 3), RATE = Integer.getInteger("olympus.test.labRate", 200);
    private static final int CREW = 10, DIGGERS = 5, GLAZIERS = 2, SIDE = Integer.getInteger("olympus.test.labSide", 14), H = "plate".equals(System.getProperty("olympus.test.labCase")) ? 0 : 4, NEAR = 24, SETTLE = 20;
    /** Stones that are no whole loads, and not one more than the house takes: nobody has the last eight in one pack. */
    private static final boolean RESTS = "rests".equals(System.getProperty("olympus.test.labCase"));
    private static final int[] STONES = RESTS ? new int[] {10, 9, 9, 7, 5} : new int[] {8, 8, 8, 8, 8};
    private static final boolean PLATE = "plate".equals(System.getProperty("olympus.test.labCase")), HIGH = PLATE || "high".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean FIRED = "fired".equals(System.getProperty("olympus.test.labCase"));
    private static final String WALL = FIRED ? "minecraft:smooth_sandstone" : "minecraft:stone_bricks";
    private static final int BOARDS = 256, FLOORS = Integer.getInteger("olympus.test.labFloors", 9);
    /** Layers of boards on the walls. */
    private static final int TOP = HIGH ? FLOORS : FIRED ? 1 : 0;
    private static final boolean END = RESTS || HIGH || "panes".equals(System.getProperty("olympus.test.labCase"));
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", END ? 8_000 : 5_000);
    /** Stones in each of the five packs. */
    private static final int LOAD = Integer.getInteger("olympus.test.labStones", 64);

    /** Panes and bricks of the whole house, and what the log tells the time of. */
    private static final int PANES = (int) house().values().stream().filter("minecraft:glass"::equals).count(), BRICKS = (int) house().values().stream().filter(WALL::equals).count();
    private static final List<String> MARKS = List.of("lit4", "lit8", "bricks16", "bricks48", "bricks96", "bricks" + BRICKS, "panes4", "panes" + PANES);

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> results = new ArrayList<>();
    private final Map<String, Integer> since = new HashMap<>();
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
            plan = SiteStage.plan(server, new SchematicProbe.Spec("kiln-share", SIDE, H + TOP, SIDE, house()));
            server.tickRateManager().setTickRate(RATE);
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (copy == COPIES) {
            results.forEach(line -> LOG.info("LAB_RESULT kiln-share {}", line));
            SiteStage.check(REPORT || late == 0, "Kiln share: houses that did not stand in time: " + late);
            return true;
        }
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        for (var agent : crew) SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
        if (now % 10 == 0) look(server.overworld(), now);
        if (now % 200 == 0) LOG.info("LAB_PROGRESS copy={} age={} done={}/{} lit={} {}", copy + 1, now, build.verified(), build.total(), lit(server.overworld()), crew.stream().map(tasks::state).toList());
        if (!build.built() && now < BUDGET) return false;
        if (!build.built()) late++;
        results.add("copy=" + (copy + 1) + " built=" + (build.built() ? now : "never") + " done=" + build.verified() + "/" + build.total()
                + " " + String.join(" ", MARKS.stream().map(mark -> mark + "=" + since.getOrDefault(mark, -1)).toList()));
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
        if (FIRED) for (var at : BlockPos.betweenClosed(origin.offset(-16, 0, 0), origin.offset(-10, 2, 8))) server.overworld().setBlock(at, Blocks.SANDSTONE.defaultBlockState(), 2);
        // Every furnace that burns stones holds a coal's worth, and what the walls need besides lies in the other packs.
        int burnt = Math.ceilDiv(BRICKS - DIGGERS * 8, CREW - DIGGERS - GLAZIERS);
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            if (FIRED) SiteStage.kit(p, i < DIGGERS ? Map.of("bread", 8, "furnace", 1, "stone_pickaxe", 1, "sandstone", (BRICKS + i) / DIGGERS, "oak_planks", 48)
                    : i < DIGGERS + GLAZIERS ? Map.of("bread", 8, "furnace", 1, "sand", PANES / GLAZIERS, "oak_planks", 48) : Map.of("bread", 8, "furnace", 1, "oak_planks", 64));
            else if (END) SiteStage.kit(p, i < DIGGERS ? Map.of("bread", 8, "furnace", 1, "cobblestone", STONES[i], "oak_planks", 12)
                    : i < DIGGERS + GLAZIERS ? Map.of("bread", 8, "furnace", 1, "sand", PANES / GLAZIERS, "oak_planks", 32)
                    : Map.of("bread", 8, "furnace", 1, "stone_bricks", burnt, "oak_planks", 64));
            else SiteStage.kit(p, i < DIGGERS ? Map.of("bread", 8, "stone_pickaxe", 1, "cobblestone", LOAD, "oak_planks", 12)
                    : i < DIGGERS + GLAZIERS ? Map.of("bread", 8, "sand", PANES / GLAZIERS, "oak_planks", 32) : Map.of("bread", 8, "oak_planks", 64));
            if (HIGH) {
                SiteStage.give(p, "oak_planks", BOARDS);
                SiteStage.give(p, "dirt", 32);
            }
            SiteStage.put(p, origin.offset(-4, 0, i));
        }
    }

    private void order(MinecraftServer server) {
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("kiln-share-" + copy + ".json")), SchematicRecipes.capture(server), null);
        // As in a real order. Without it nobody leaves the ground for a load.
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }

    private int lit(ServerLevel level) {
        int lit = 0;
        for (var at : BlockPos.betweenClosed(origin.offset(-NEAR, -1, -NEAR), origin.offset(SIDE + NEAR, 2, SIDE + NEAR))) {
            var state = level.getBlockState(at);
            if (state.is(Blocks.FURNACE) && state.getValue(BlockStateProperties.LIT)) lit++;
        }
        return lit;
    }

    private void look(ServerLevel level, int now) {
        int bricks = 0, panes = 0;
        for (var at : house().keySet()) {
            var state = level.getBlockState(origin.offset(at));
            if (state.is(FIRED ? Blocks.SMOOTH_SANDSTONE : Blocks.STONE_BRICKS)) bricks++;
            if (state.is(Blocks.GLASS)) panes++;
        }
        int lit = lit(level);
        for (var mark : MARKS) {
            var kind = mark.replaceAll("[0-9]", "");
            if ((kind.equals("lit") ? lit : kind.equals("bricks") ? bricks : panes) >= Integer.parseInt(mark.substring(kind.length()))) since.putIfAbsent(mark, now);
        }
    }

    /** Walls of stone bricks with a doorway. Each side has one window in the two lower courses and seven in the two upper ones. */
    private static Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < H; y++) for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) {
            boolean ends = x == 0 || x == SIDE - 1, sides = z == 0 || z == SIDE - 1;
            if (!ends && !sides || z == 0 && x == 6 && y <= 1) continue;
            int along = ends ? z : x;
            boolean window = !(ends && sides) && (y < 2 ? along == 3 : along >= 3 && along <= 9);
            blocks.put(new BlockPos(x, y, z), window ? "minecraft:glass" : WALL);
        }
        for (int y = 0; y < TOP; y++) for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) blocks.put(new BlockPos(x, H + y, z), "minecraft:oak_planks");
        return blocks;
    }
}
