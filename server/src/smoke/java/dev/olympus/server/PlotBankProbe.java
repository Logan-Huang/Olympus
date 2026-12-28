package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The bank that the ordinary lodge of seed 1 goes into, column by column, and eight residents who clear it with some logs in the pack all the time and no pickaxe at first.
 * So were 30 of 42 who were seen at the ground of four lodges of the 25th while 2 to 25 stones lay open there, and 3 of the 42 had a pickaxe.
 * 782 cells lie over the floor, 116 of them are stone, 194 sandstone. Nobody goes for a load, so the scene shows what the hands at the ground do.
 * {@code -PlabCase=bank,slope,slope} gives each crew its own ground. The slope is a hillside like that of seed 791: eight blocks high at the back, a block
 * less in each row to the front, two of soil over stone, and a way up only at its left end. At that house six of a crew looked for a climb to the same wall at once.
 * It rises one block a row there, and anybody walks up. With {@code steep} it is as at the rear end of that plot: twelve blocks up within six rows, two at a time.
 * With {@code oaks} two of them stand right behind the bank, and 82 of their leaves hang over the rear rows. At a lodge of the 26th the crew cut
 * about 170 such leaves one by one, from tick 5,200 to 6,800, in 20,000 builder ticks. That house is as high as a lodge, or the leaves would hang over it.
 * With {@code limbs} there are two oaks on the plot itself, log for log as two of that lodge stood. The large one has its foot in the rear row and three branches out behind the plot, and
 * at two lodges two and three logs of them hung there at the end. The trunk of the small one is where the house has a post of oak, and those logs stay. With either kind of
 * oaks the crew has to leave no other log of them, within {@link #LATER} ticks after the ground.
 * {@code -PlabCopies=3 -PlabTicks=5000}. The three crews work at the same time. Fails when a plot is not empty at the end or 16 stones took one of them
 * more than {@link #FIRST} ticks, unless {@code -PlabReport=true}.
 */
public final class PlotBankProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 5_000), COPIES = Integer.getInteger("olympus.test.labCopies", 3);
    private static final int RATE = Integer.getInteger("olympus.test.labRate", 1000);
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int CREW = 8, ORDERED = 5, W = 26, L = 14, H = 4, STAND = SiteStage.FLOOR, ROUND = 8, FIRST = 1_100, WOOD = 9;
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final String[] CASES = System.getProperty("olympus.test.labCase", "bank").split(",");
    /** Rows of the slope up to its highest column, and columns from its left end to its full height. */
    private static final int HILL = 8, FLANK = 10;
    /** Rows of the steep one, blocks from one to the next, and columns beside it that are flat. */
    private static final int ROWS = 6, STEP = 2, FLAT = 8;
    /** The feet of the oaks, across and behind the plot, their logs, and leaves to each side. */
    private static final int[][] OAKS = {{4, -1}, {15, -2}};
    private static final int LOGS = 6, CROWN = 3, HIGH = 14;
    /** From the corner of the plot: across, up, to the front, and the way of the grain. */
    private static final int[][] LARGE = {{9, 3, 0, 1}, {9, 4, 0, 1}, {9, 5, 0, 1}, {9, 6, 0, 1}, {9, 7, 0, 1}, {9, 8, 0, 1}, {9, 9, 0, 1}, {9, 10, 0, 1}, {9, 11, 0, 1}, {9, 12, 0, 1},
            {10, 7, -1, 0}, {11, 7, -2, 0}, {11, 8, -3, 2}, {12, 8, -4, 2}, {8, 8, 0, 0}, {7, 8, 1, 0}, {6, 9, 1, 0}, {8, 10, -1, 0}, {7, 11, -2, 0}, {10, 10, 1, 0}, {10, 10, 2, 2}};
    private static final int[][] SMALL = {{2, 2, 1, 1}, {2, 3, 1, 1}, {2, 4, 1, 1}, {2, 5, 1, 1}, {2, 6, 1, 1}, {2, 7, 1, 1}, {2, 8, 1, 1}, {3, 5, 1, 0}, {4, 5, 1, 0}, {1, 6, 2, 0}};
    /** Where the leaves of each begin, around the ends of the branches. */
    private static final int[][] TUFTS = {{12, 8, -4}, {6, 9, 1}, {7, 11, -2}, {10, 10, 2}, {9, 12, 0}}, TUFT = {{2, 7, 1}, {4, 5, 1}, {1, 6, 2}};
    /** The post of the house in the trunk of the small oak, from height one on. */
    private static final int[] POST = {2, 1};
    private static final int POSTED = 7, LATER = 1_200;
    private static final int[] STONES = {16, 40, 80};
    /** From the floor up: d earth, g grass, s sand, n sandstone, r stone. The back of the house comes first, its low end on the left. */
    private static final String[] BANK = {
            "dg dg rdg rdg rdg rdg rdd rdg rdg rdg rrdg rrdg rrrdg rrrdg rrrdg rrrdg nrrds rnnnss rnnnss rnnnss rnnnss rrnnnss rrnnnss rrnnnsg rrrrrdg rrrrrrdg",
            "dg dg dg dg dg dg rdg rdg rdg rdg rdg rrdg rrdg rrdd rrdg rrrdg rrrdg rrrss nnnss rnnnss rnnnss rnnnss rrnnnss rrnnnss rrrnndg rrrrrdg",
            "dg dg dg dg dg dg dg dg dg rss rss rss nrdg nrdg rrdg rrds rrds nnss nnnss nnnss nnnss rnnnss rnnnss rrnnnss rrnnnds rrnrrdg",
            "g g s ss ss ss dg dg ss ss ss nss nss nsg nss nss rrss nnss nnss nnnss nnnss nnnss rnnnss rnnnss rnnnss rrnnnss",
            ". g s s s s s s s ss ss ss ss ss ss nss nss nss nnss nnss nnss nnnss nnnss rnnnss rnnnss rnnnss",
            ". s s s s s s s s s s s s s s ss ss nss nss nnss nnss nnss nnnss nnnss nnnss rnnnss",
            "s s s s s s s s s s s s s s s s s ss ss nss nnss nnss nnss nnss nnnss nnnss",
            "s s s s s s s s s s s s s s s s s s ss ss nss nss nnss nnss nnss nnnss",
            "s s s s s s s s s s s s s s s s s s s ss ss nss nss nnss nnss nnnss",
            "s s s s s s s s s s s . . . . . . s s s ss ss nss nss nnss nnss",
            ". . s s s s s s s s . . . . . . . . s s s ss ss nss nss nnss",
            ". . . s s s s s s . . . . . . . . . s s s s ss nss nss nnss",
            ". . . . . . . . . . . . . . . . . . s s s s ss ss nss nss",
            ". . . . . . . . . . . . . . . . . . . s s s s ss ss nss"
    };

    private static final class Run {
        final int copy;
        final String ground;
        final BlockPos origin;
        final List<Agent> crew;
        final Map<Agent, Integer> again = new HashMap<>(), stones = new HashMap<>(), cut = new HashMap<>();
        final int[] first = {-1, -1, -1};
        SchematicBuild build;
        /** Logs of the oaks that the house has no use for. */
        final List<BlockPos> logs = new ArrayList<>();
        int age = -80, gone = -1, failures, whole = -1;

        Run(int copy, BlockPos origin, List<Agent> crew) {
            this.copy = copy;
            this.ground = CASES[(copy - 1) % CASES.length];
            this.origin = origin;
            this.crew = crew;
        }
    }

    private final List<Run> runs = new ArrayList<>();
    private final List<String> late = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private SchematicPlan plan, high, posted;
    private Tasks tasks;
    private int ticks, measured, ended;
    private long nanos;

    @Override public int limit() { return 60_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW * COPIES)) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("plot-bank.json"));
            plan = SiteStage.plan(server, new SchematicProbe.Spec("bank", W, H, L, house()));
            high = SiteStage.plan(server, new SchematicProbe.Spec("bank", W, HIGH, L, house()));
            var posts = house();
            for (int y = 1; y <= POSTED; y++) posts.put(new BlockPos(POST[0], y, POST[1]), "minecraft:oak_log");
            posted = SiteStage.plan(server, new SchematicProbe.Spec("bank", W, HIGH, L, posts));
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < CREW * COPIES) return false;
        if (runs.isEmpty()) {
            server.tickRateManager().setTickRate(RATE);
            for (int copy = 0; copy < COPIES; copy++) {
                var crew = new ArrayList<Agent>();
                for (var slot : Roster.SLOTS.subList(copy * CREW, (copy + 1) * CREW)) {
                    command.accept("mode " + slot + " manual");
                    command.accept("combat " + slot + " false");
                    crew.add(new Agent(slot, slot));
                }
                runs.add(new Run(copy + 1, new BlockPos(200 + 120 * copy, STAND, 0), crew));
            }
        }
        nanos += server.getTickTimesNanos()[Math.floorMod(server.getTickCount() - 1, server.getTickTimesNanos().length)];
        measured++;
        for (var run : runs) if (run.age <= BUDGET) advance(server, run);
        if (ended < COPIES) return false;
        LOG.info("LAB_RESULT done mspt={}", String.format(java.util.Locale.ROOT, "%.2f", nanos / 1e6 / Math.max(1, measured)));
        SiteStage.check(REPORT || late.isEmpty(), "Too late: " + late);
        return true;
    }

    private void advance(MinecraftServer server, Run run) {
        run.age++;
        if (run.age == -79) for (int i = 0; i < CREW; i++) SiteStage.put(SiteStage.player(server, run.crew.get(i)), run.origin.offset(3 * i, 0, L + 4));
        if (run.age == -40) {
            ground(server.overworld(), run.origin, run.ground, run.logs);
            for (int i = 0; i < CREW; i++) {
                var p = SiteStage.player(server, run.crew.get(i));
                SiteStage.kit(p, Map.of("oak_log", 4, "bread", 16));
                SiteStage.put(p, run.origin.offset(3 * i, 0, L + 4));
                run.stones.put(run.crew.get(i), p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.COBBLESTONE));
                run.cut.put(run.crew.get(i), p.getStats().getValue(Stats.BLOCK_MINED, Blocks.STONE));
            }
        }
        if (run.age < 0) return;
        if (run.age == 0) {
            var ordered = List.copyOf(run.crew.subList(0, ORDERED));
            run.build = new SchematicBuild(run.ground.equals("limbs") ? posted : run.ground.equals("oaks") || run.ground.equals("steep") ? high : plan, run.origin, ordered, tasks, archive, recipes, null);
            tasks.claims().reserveYard(run.build, run.build.area());
            for (var agent : ordered) start(server, run, agent);
            for (var agent : run.crew) if (!ordered.contains(agent)) run.again.put(agent, 1);
            return;
        }
        for (var agent : run.crew) {
            var p = SiteStage.player(server, agent);
            SiteStage.check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
            // At the lodge mates bring logs all the time, and whoever is at the ground has some.
            if (run.age % 200 == 0 && wood(p) < WOOD) SiteStage.give(p, "oak_log", 2);
            if (run.again.getOrDefault(agent, -1) == run.age) help(server, run, agent);
        }
        int stones = 0, cut = 0;
        for (var agent : run.crew) {
            var stats = SiteStage.player(server, agent).getStats();
            stones += stats.getValue(Stats.ITEM_PICKED_UP, Items.COBBLESTONE) - run.stones.get(agent);
            cut += stats.getValue(Stats.BLOCK_MINED, Blocks.STONE) - run.cut.get(agent);
        }
        for (int i = 0; i < STONES.length; i++) if (run.first[i] < 0 && stones >= STONES[i]) run.first[i] = run.age;
        if (run.gone < 0 && run.build.groundwork() == 0) run.gone = run.age;
        int logs = logs(server.overworld(), run);
        if (run.whole < 0 && logs == 0) run.whole = run.age;
        if (run.age % 200 == 0) LOG.info("LAB_PACE copy={} age={} ground={} stones={} cut={} pickaxes={} done={}", run.copy, run.age, run.build.groundwork(), stones, cut,
                picks(server, run), run.build.verified());
        if (run.age % 1000 == 0) LOG.info("LAB_PACE copy={} age={} doing={}", run.copy, run.age, run.build.actions());
        if (run.age < BUDGET && (run.gone < 0 || logs > 0 && run.age < run.gone + LATER)) return;
        if (!run.logs.isEmpty()) LOG.info("LAB_TREES copy={} case={} logs={} left={} whole={} at={}", run.copy, run.ground, run.logs.size(), logs, run.whole,
                run.logs.stream().filter(pos -> server.overworld().getBlockState(pos).is(Blocks.OAK_LOG)).map(pos -> pos.subtract(run.origin).toShortString().replace(" ", "")).toList());
        if (logs > 0) late.add("copy " + run.copy + " has " + logs + " logs of a tree left");
        LOG.info("LAB_RESULT copy={} case={} gone={} left={} first16={} first40={} first80={} stones={} cut={} pickaxes={} done={} failures={}", run.copy, run.ground, run.gone, run.build.groundwork(),
                run.first[0], run.first[1], run.first[2], stones, cut, picks(server, run), run.build.verified(), run.failures);
        if (run.gone < 0 || run.first[0] < 0 || run.first[0] > FIRST) late.add("copy " + run.copy + " gone " + run.gone + ", 16 stones " + run.first[0]);
        run.build.pause();
        for (var agent : run.crew) tasks.cancel(agent, SiteStage.player(server, agent));
        for (var drop : server.overworld().getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(48))) drop.discard();
        run.age = BUDGET + 1;
        ended++;
    }

    /** Logs left of the oaks. */
    private static int logs(ServerLevel level, Run run) {
        return (int) run.logs.stream().filter(pos -> level.getBlockState(pos).is(Blocks.OAK_LOG)).count();
    }

    /** Boards in a pack, a log as four. */
    private static int wood(net.minecraft.server.level.ServerPlayer p) {
        var pack = p.getInventory();
        return 4 * pack.countItem(Items.OAK_LOG) + pack.countItem(Items.OAK_PLANKS);
    }

    /** Pickaxes in the packs, worn or not. */
    private static int picks(MinecraftServer server, Run run) {
        return (int) run.crew.stream().filter(agent -> FieldTools.level(SiteStage.player(server, agent), "pickaxe") >= 1).count();
    }

    private void help(MinecraftServer server, Run run, Agent agent) {
        if (run.crew.indexOf(agent) < ORDERED) {
            run.build.transfer(agent, agent);
            start(server, run, agent);
            return;
        }
        var p = SiteStage.player(server, agent);
        var work = run.build.volunteer(agent, p);
        if (work == null) run.again.put(agent, run.age + 10);
        else tasks.start(agent, p, UUID.randomUUID(), work, result -> later(run, agent, result));
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), run.build.member(agent), result -> {
            run.build.finished(result);
            later(run, agent, result);
        });
    }

    private void later(Run run, Agent agent, Tasks.Completion result) {
        if (run.age > BUDGET || !run.build.active()) return;
        if (result.status().equals("failed")) {
            run.failures++;
            LOG.info("LAB_PACE failure copy={} agent={} age={} detail={}", run.copy, agent.alias(), run.age, result.detail());
        }
        run.again.put(agent, run.age + (result.status().equals("failed") ? 60 : 20));
    }

    /** A floor of boards and walls of stone bricks with two doorways. No roof: at the lodge nobody lays one before the ground is gone. */
    private static Map<BlockPos, String> house() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) {
            boolean wall = x == 0 || x == W - 1 || z == 0 || z == L - 1;
            if (y == 0) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            else if (wall && !(z == L - 1 && (x == 8 || x == 17))) b.put(new BlockPos(x, y, z), "minecraft:stone_bricks");
        }
        return b;
    }

    /** The bank goes on beside the plot and behind it as high as at the edge. In front of the house it is flat. */
    private static void ground(ServerLevel level, BlockPos origin, String ground, List<BlockPos> logs) {
        var rows = Arrays.stream(BANK).map(row -> row.split(" ")).toList();
        for (int x = -ROUND; x < W + ROUND; x++) for (int z = -ROUND; z < L + ROUND; z++) {
            level.setBlock(origin.offset(x, -1, z), Blocks.DIRT.defaultBlockState(), QUIET);
            if (z >= L) continue;
            var column = ground.equals("steep") ? steep(x, z) : ground.equals("slope") ? slope(x, z) : rows.get(Math.max(0, z))[Math.clamp(x, 0, W - 1)];
            for (int y = 0; y < column.length() && column.charAt(y) != '.'; y++) level.setBlock(origin.offset(x, y, z), block(column.charAt(y)), QUIET);
        }
        if (ground.equals("oaks")) for (var oak : OAKS) {
            var foot = origin.offset(oak[0], rows.getFirst()[oak[0]].length(), oak[1]);
            oak(level, foot);
            for (int up = 0; up < LOGS; up++) logs.add(foot.above(up));
        }
        if (!ground.equals("limbs")) return;
        grown(level, origin, LARGE, TUFTS);
        grown(level, origin, SMALL, TUFT);
        for (var tree : List.of(LARGE, SMALL)) for (var log : tree) if (log[0] != POST[0] || log[2] != POST[1] || log[1] > POSTED) logs.add(origin.offset(log[0], log[1], log[2]));
    }

    /** An oak out of its logs, and around the ends of its branches what hangs on them: five layers, the middle three wider, each leaf with its steps to the wood. */
    private static void grown(ServerLevel level, BlockPos origin, int[][] logs, int[][] tufts) {
        var steps = new HashMap<BlockPos, Integer>();
        var open = new ArrayDeque<BlockPos>();
        for (var log : logs) {
            var pos = origin.offset(log[0], log[1], log[2]);
            level.setBlock(pos, Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.VALUES[log[3]]), QUIET);
            steps.put(pos, 0);
            open.add(pos);
        }
        var crown = new HashSet<BlockPos>();
        for (var tuft : tufts) for (int up = 0; up < 5; up++) for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            double wide = up == 0 || up == 4 ? 2.5 : 3.2;
            if (x * x + z * z <= wide * wide) crown.add(origin.offset(tuft[0] + x, tuft[1] + up, tuft[2] + z));
        }
        while (!open.isEmpty()) {
            var at = open.remove();
            for (var side : Direction.values()) {
                var next = at.relative(side);
                if (steps.get(at) >= 6 || !crown.contains(next) || steps.putIfAbsent(next, steps.get(at) + 1) != null) continue;
                open.add(next);
                level.setBlock(next, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, steps.get(next)), QUIET);
            }
        }
    }

    /** Grown leaves, each with its steps to the wood, so that they fall when the wood has gone and not before. */
    private static void oak(ServerLevel level, BlockPos foot) {
        for (int up = LOGS - 3; up <= LOGS; up++) for (int x = -CROWN; x <= CROWN; x++) for (int z = -CROWN; z <= CROWN; z++) {
            int steps = Math.abs(x) + Math.abs(z) + (up == LOGS ? 1 : 0);
            if (steps > 0 && steps <= CROWN + 1) level.setBlock(foot.offset(x, up, z), Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, steps), QUIET);
        }
        for (int up = 0; up < LOGS; up++) level.setBlock(foot.above(up), Blocks.OAK_LOG.defaultBlockState(), QUIET);
    }

    private static String slope(int x, int z) {
        int high = Math.round((HILL - Math.max(0, z)) * Math.clamp(x / (float) FLANK, 0, 1));
        return high <= 0 ? "." : high == 1 ? "g" : "r".repeat(high - 2) + "dg";
    }

    private static String steep(int x, int z) {
        int high = x < FLAT ? 0 : STEP * (ROWS - Math.max(0, z));
        return high <= 0 ? "." : high <= 3 ? "dg" : "r".repeat(high - 3) + "ddg";
    }

    private static BlockState block(char kind) {
        return (switch (kind) {
            case 'd' -> Blocks.DIRT;
            case 'g' -> Blocks.GRASS_BLOCK;
            case 's' -> Blocks.SAND;
            case 'n' -> Blocks.SANDSTONE;
            case 'r' -> Blocks.STONE;
            default -> throw new IllegalArgumentException("No such ground: " + kind);
        }).defaultBlockState();
    }
}
