package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Phase 276. Small holes of many shapes on a flat disposable world, fifteen at once, each with one worker in it who has an
 * ordinary job. The fixture arranges the ground, the pack and the position. Everything after that is production code run by
 * the production job table. An order that fails is given again two seconds later, as the crew's own planner does.
 *
 * <p>A last group must stay where it is: a smelter, a quarry worker and a sleeper in a night hole have reason to be there.
 */
public final class HoleProbe {
    private static final int F = -49, SETTLE = 120, PER_BATCH = 15;
    private static final List<String> CREW = List.of("Atlas", "Athena", "Apollo", "Hephaestus", "Hades", "Demeter", "Artemis",
            "Ares", "Hermes", "Poseidon", "Iris", "Daedalus", "Persephone", "Orion", "Hestia");
    /** The wet ones end differently each time. One go of each says little. */
    private static final int TIMES = Integer.getInteger("olympus.test.holeTimes", 1);
    private static final Pattern ONLY = Pattern.compile(System.getProperty("olympus.test.holeCases", ""));
    private static final boolean STRICT = Boolean.getBoolean("olympus.test.holeStrict");
    private static final boolean TRACE = Boolean.getBoolean("olympus.test.holeTrace");
    /** So many of a hundred have to be good where chance has the water. In every other shape all of them, or a shape is lost for two days and the run still passes. */
    private static final Map<String, Integer> FLOOR = Map.of("seep", 60, "aquifer", 90, "fall", 50);

    private interface Shape { void build(Pit pit); }

    /** The ground around one worker. Offsets are from the first cell, y 0 is the height of feet on the open ground. */
    private static final class Pit {
        final ServerLevel level;
        final BlockPos origin;
        final Set<Long> columns = new HashSet<>();
        BlockPos start;

        Pit(ServerLevel level, BlockPos origin) {
            this.level = level;
            this.origin = origin;
        }

        void set(int x, int y, int z, BlockState state) { level.setBlock(origin.offset(x, y, z), state, Block.UPDATE_CLIENTS); }

        void fill(int x1, int y1, int z1, int x2, int y2, int z2, BlockState state) {
            for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++) for (int z = z1; z <= z2; z++) set(x, y, z, state);
        }

        void dig(int depth, int[]... cells) {
            for (var cell : cells) {
                columns.add(column(origin.offset(cell[0], 0, cell[1])));
                fill(cell[0], -depth, cell[1], cell[0], -1, cell[1], Blocks.AIR.defaultBlockState());
            }
            if (start == null) start = origin.below(depth);
        }

        void around(BlockState state, int[]... cells) {
            for (var cell : cells) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                if (!columns.contains(column(origin.offset(cell[0] + dx, 0, cell[1] + dz)))) set(cell[0] + dx, 0, cell[1] + dz, state);
        }
    }

    private static long column(BlockPos pos) { return ((long) pos.getX() << 32) | (pos.getZ() & 0xffffffffL); }

    private static final int[][] ONE = {{0, 0}}, TWO = {{0, 0}, {0, 1}}, SQUARE = {{0, 0}, {0, 1}, {1, 0}, {1, 1}}, ELL = {{0, 0}, {0, 1}, {1, 1}};
    private static final Map<String, Shape> SHAPES = new LinkedHashMap<>();

    static {
        SHAPES.put("1x1d2", pit -> pit.dig(2, ONE));
        SHAPES.put("1x1d3", pit -> pit.dig(3, ONE));
        SHAPES.put("2x1d1", pit -> pit.dig(1, TWO));
        SHAPES.put("2x1d2", pit -> pit.dig(2, TWO));
        SHAPES.put("2x1d3", pit -> pit.dig(3, TWO));
        SHAPES.put("2x1d5", pit -> pit.dig(5, TWO));
        SHAPES.put("2x2d2", pit -> pit.dig(2, SQUARE));
        SHAPES.put("2x2d3", pit -> pit.dig(3, SQUARE));
        SHAPES.put("ell2", pit -> pit.dig(2, ELL));
        SHAPES.put("ell3", pit -> pit.dig(3, ELL));
        // A turf still hangs over half of it.
        SHAPES.put("lip", pit -> {
            pit.dig(3, TWO);
            pit.set(0, -1, 0, Blocks.DIRT.defaultBlockState());
        });
        // A cleft cut into a slope: two blocks up on the low side, four on the high one.
        SHAPES.put("slot", pit -> {
            for (int i = 1; i <= 4; i++) pit.fill(i, 0, -6, 8, i - 1, 6, Blocks.DIRT.defaultBlockState());
            for (int i = 5; i <= 8; i++) pit.fill(4 + i, 0, -6, 4 + i, 8 - i, 6, Blocks.DIRT.defaultBlockState());
            pit.dig(2, new int[]{1, 0}, new int[]{2, 0});
            pit.fill(1, 0, 0, 2, 4, 0, Blocks.AIR.defaultBlockState());
            pit.start = pit.origin.offset(2, -2, 0);
        });
        // Rock hangs two blocks over the ground and one beyond the hole on every side.
        SHAPES.put("overhang", pit -> {
            pit.dig(2, TWO);
            pit.fill(-1, 1, -1, 1, 2, 2, Blocks.STONE.defaultBlockState());
            for (int[] foot : new int[][]{{-1, -1}, {1, -1}, {-1, 2}, {1, 2}}) pit.set(foot[0], 0, foot[1], Blocks.STONE.defaultBlockState());
        });
        SHAPES.put("flower", pit -> {
            pit.dig(2, TWO);
            pit.around(Blocks.POPPY.defaultBlockState(), TWO);
        });
        SHAPES.put("grass", pit -> {
            pit.dig(2, TWO);
            pit.around(Blocks.TALL_GRASS.defaultBlockState(), TWO);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 2; dz++)
                if (pit.level.getBlockState(pit.origin.offset(dx, 0, dz)).is(Blocks.TALL_GRASS))
                    pit.set(dx, 1, dz, Blocks.TALL_GRASS.defaultBlockState().setValue(net.minecraft.world.level.block.DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
        });
        SHAPES.put("water", pit -> {
            pit.dig(3, TWO);
            pit.set(0, -3, 1, Blocks.WATER.defaultBlockState());
            pit.level.scheduleTick(pit.origin.offset(0, -3, 1), net.minecraft.world.level.material.Fluids.WATER, 5);
        });
        // Too deep to stand in, and the bank is two blocks over the water.
        SHAPES.put("well", pit -> {
            pit.dig(4, TWO);
            pit.fill(0, -4, 0, 0, -3, 1, Blocks.WATER.defaultBlockState());
        });
        for (var loose : List.of(Blocks.SAND, Blocks.GRAVEL)) SHAPES.put(loose == Blocks.SAND ? "sand" : "gravel", pit -> {
            pit.fill(-5, -5, -5, 6, -1, 6, loose.defaultBlockState());
            pit.dig(3, TWO);
        });
        for (int depth : new int[]{2, 3}) SHAPES.put("stone" + depth, pit -> {
            pit.fill(-7, -6, -7, 8, -1, 8, Blocks.STONE.defaultBlockState());
            pit.dig(depth, TWO);
        });
        // Behind one block of the wall on the side where the job is.
        for (var fluid : List.of(Blocks.LAVA, Blocks.WATER)) SHAPES.put(fluid == Blocks.LAVA ? "lava" : "pond", pit -> {
            pit.fill(2, -2, -2, 4, -1, 3, fluid.defaultBlockState());
            pit.dig(3, TWO);
        });
        // Closed in on level ground by what somebody built.
        SHAPES.put("fence", pit -> {
            pit.dig(0, TWO);
            pit.around(Blocks.OAK_FENCE.defaultBlockState(), TWO);
        });
        SHAPES.put("gate", pit -> {
            pit.dig(0, TWO);
            pit.around(Blocks.OAK_FENCE.defaultBlockState(), TWO);
            pit.set(-1, 0, 0, Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(net.minecraft.world.level.block.FenceGateBlock.FACING, Direction.WEST));
        });
        SHAPES.put("door", pit -> {
            pit.dig(0, TWO);
            pit.fill(-1, 0, -1, 1, 2, 2, Blocks.OAK_PLANKS.defaultBlockState());
            pit.fill(0, 0, 0, 0, 1, 1, Blocks.AIR.defaultBlockState());
            var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
            pit.set(-1, 0, 0, door);
            pit.set(-1, 1, 0, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        });
        // Wide enough to walk about in, and no way out of it on foot.
        SHAPES.put("hall", pit -> {
            var cells = new ArrayList<int[]>();
            for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) cells.add(new int[]{x, z});
            pit.dig(3, cells.toArray(int[][]::new));
        });
        // On one's own log in a notch halfway up a cliff, as somebody ends who has climbed out of a cleft there.
        SHAPES.put("notch", pit -> {
            pit.fill(1, 0, -6, 9, 9, 6, Blocks.DIRT.defaultBlockState());
            pit.fill(0, 0, -1, 0, 4, 1, Blocks.DIRT.defaultBlockState());
            pit.dig(0, new int[]{0, -1}, new int[]{0, 0}, new int[]{0, 1});
            pit.set(0, 5, 0, Blocks.OAK_LOG.defaultBlockState());
            pit.start = pit.origin.above(6);
        });
        // The last leaf of a crown, ten blocks up. Falling costs seven of twenty health and nothing else leads down.
        SHAPES.put("leaf", pit -> {
            pit.dig(0, ONE);
            pit.set(0, 9, 0, Blocks.ACACIA_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
            pit.start = pit.origin.above(10);
        });
        // The way out of either leads past the other.
        SHAPES.put("twin", pit -> pit.dig(2, new int[]{0, 0}, new int[]{0, 1}, new int[]{5, 0}, new int[]{5, 1}));
        // No hole at all, only a long dead end between walls somebody built: the way on is behind the back.
        SHAPES.put("deadend", pit -> {
            for (int x = -6; x < 10; x++) for (int z = -5; z <= 5; z++) pit.dig(0, new int[]{x, z});
            for (int z : new int[]{-6, 6}) pit.fill(-6, 0, z, 10, 2, z, Blocks.COBBLESTONE.defaultBlockState());
            pit.fill(10, 0, -6, 10, 2, 6, Blocks.COBBLESTONE.defaultBlockState());
            pit.start = pit.origin;
        });
        // A pit with a row of rock still standing in it, for a quarry worker.
        SHAPES.put("workface", pit -> {
            pit.fill(-7, -8, -7, 8, -1, 8, Blocks.STONE.defaultBlockState());
            for (int x = 0; x < 3; x++) for (int z = 0; z < 4; z++) pit.dig(4, new int[]{x, z});
            pit.fill(0, -4, 2, 2, -4, 3, Blocks.STONE.defaultBlockState());
        });
        // No sky at all: four blocks of earth over the head.
        SHAPES.put("cave", pit -> {
            pit.dig(6, TWO);
            pit.fill(0, -4, 0, 0, -1, 1, Blocks.DIRT.defaultBlockState());
        });
        // A lake lies on the one block over the head. In play that ceiling drips. The way out starts to the side.
        SHAPES.put("aquifer", pit -> {
            pit.dig(8, TWO);
            pit.fill(0, -6, 0, 0, -1, 1, Blocks.DIRT.defaultBlockState());
            pit.fill(-1, -5, -1, 1, -4, 2, Blocks.WATER.defaultBlockState());
        });
        // Water in the walls two blocks over the ceiling, where nobody can know of it before it runs in.
        SHAPES.put("seep", pit -> {
            pit.dig(7, TWO);
            pit.fill(0, -5, 0, 0, -1, 1, Blocks.DIRT.defaultBlockState());
            pit.fill(-1, -4, -1, 1, -4, 2, Blocks.WATER.defaultBlockState());
            pit.fill(0, -4, 0, 0, -4, 1, Blocks.DIRT.defaultBlockState());
        });
        // A sand bed that a crew has dug out, two deep and with far more floor than any hole.
        SHAPES.put("basin", pit -> {
            pit.fill(-14, -3, -4, 12, -1, 3, Blocks.SAND.defaultBlockState());
            pit.dig(2, ONE);
            for (int x = -12; x <= 10; x++) for (int z = -2; z <= 1; z++) pit.dig(2, new int[]{x, z});
        });
        // Knee-deep in running water, in natural rock, under the stone the crew has put against it before. Water falls down
        // all four corners, so that every wall there is to cut has some beside it.
        SHAPES.put("fall", pit -> {
            var level = net.minecraft.world.level.block.LiquidBlock.LEVEL;
            pit.fill(-5, -10, -5, 5, -1, 5, Blocks.STONE.defaultBlockState());
            pit.dig(8, ONE);
            pit.fill(0, -5, 0, 0, -1, 0, Blocks.STONE.defaultBlockState());
            pit.set(0, -6, 0, Blocks.COBBLESTONE.defaultBlockState());
            for (int x : new int[]{-1, 1}) for (int z : new int[]{-1, 1}) {
                pit.fill(x, -8, z, x, -3, z, Blocks.WATER.defaultBlockState().setValue(level, 8));
                pit.set(x, -2, z, Blocks.WATER.defaultBlockState());
            }
            pit.set(0, -8, 1, Blocks.WATER.defaultBlockState().setValue(level, 1));
            pit.set(0, -8, 0, Blocks.WATER.defaultBlockState().setValue(level, 2));
        });
    }

    static {
        // The end of a stair out of a mine below a beach: one block of stone cut, then sandstone, and four blocks of sand up to the open. The dune is
        // the same without the sandstone.
        for (boolean dune : new boolean[]{false, true}) SHAPES.put(dune ? "dune" : "beach", pit -> {
            pit.fill(-14, -20, -6, 10, -6, 6, Blocks.STONE.defaultBlockState());
            pit.fill(-14, -5, -6, 10, -5, 6, (dune ? Blocks.STONE : Blocks.SANDSTONE).defaultBlockState());
            pit.fill(-14, -4, -6, 10, -1, 6, Blocks.SAND.defaultBlockState());
            for (int step = 0; step <= 9; step++) pit.fill(-step, -8 - step, 0, -step, -6 - step, 0, Blocks.AIR.defaultBlockState());
            pit.columns.add(column(pit.origin));
            for (int step = 1; step <= 9; step++) pit.columns.add(column(pit.origin.offset(-step, 0, 0)));
            pit.start = pit.origin.below(8);
        });
    }

    private record Case(String shape, String pack, String job, int limit) {
        String name() { return shape + "/" + pack + "/" + job; }
        boolean stays() { return job.equals("smelt") || job.equals("quarry") || job.equals("nighthole"); }
        boolean night() { return job.startsWith("night"); }
        /** Getting out is all there is to it. */
        boolean only() { return job.equals("idle") || job.endsWith("fail"); }
        boolean pair() { return job.equals("follow") || shared(); }
        /** Two in the same hole, as when one falls in on top of the other. Each has a line of its own. */
        boolean shared() { return job.equals("share"); }
    }

    private static List<Case> cases() {
        var list = new ArrayList<Case>();
        for (var shape : SHAPES.keySet()) if (!List.of("workface", "deadend", "hall", "twin", "notch", "leaf", "aquifer", "seep", "fall", "basin", "beach", "dune").contains(shape)) for (var pack : List.of("empty", "logs", "dirt", "cobble", "pick", "full"))
            list.add(new Case(shape, pack, "walk", 1200));
        for (var shape : List.of("1x1d2", "2x1d2", "2x1d3", "2x2d3")) for (var pack : List.of("empty", "dirt"))
            list.add(new Case(shape, pack, "gather", 1800));
        for (var shape : List.of("1x1d2", "2x1d2", "2x2d2")) for (var pack : List.of("empty", "dirt"))
            list.add(new Case(shape, pack, "follow", 1200));
        for (var shape : List.of("1x1d3", "2x1d2", "2x1d3", "2x2d2", "ell3", "stone2")) for (var pack : List.of("empty", "cobble"))
            list.add(new Case(shape, pack, "idle", 1200));
        for (var shape : List.of("2x1d2", "2x1d3", "2x2d2")) list.add(new Case(shape, "sword", "fight", 1800));
        list.add(new Case("deadend", "empty", "walk", 2400));
        for (var pack : List.of("empty", "dirt", "pick")) list.add(new Case("hall", pack, "retry", 1200));
        for (var shape : List.of("2x1d3", "stone2")) for (var pack : List.of("empty", "dirt")) list.add(new Case(shape, pack, "nightfail", 1200));
        for (var pack : List.of("empty", "dirt")) list.add(new Case("twin", pack, "shuttle", 2400));
        for (var pack : List.of("empty", "logs")) list.add(new Case("notch", pack, "fail", 1800));
        for (var pack : List.of("empty", "dirt")) list.add(new Case("leaf", pack, "walk", 1800));
        for (var shape : List.of("aquifer", "seep")) for (var pack : List.of("empty", "dirt", "pick")) list.add(new Case(shape, pack, "walk", 2400));
        for (var shape : List.of("1x1d2", "1x1d3", "2x1d2", "stone2", "cave")) for (var pack : List.of("empty", "dirt")) list.add(new Case(shape, pack, "share", 1800));
        for (var pack : List.of("empty", "dirt", "logs")) list.add(new Case("basin", pack, "walk", 2400));
        for (var pack : List.of("pick", "full")) list.add(new Case("fall", pack, "walk", 2400));
        for (var shape : List.of("beach", "dune")) for (var job : List.of("fail", "walk", "home")) list.add(new Case(shape, "miner", job, 2400));
        list.add(new Case("stone2", "smelter", "smelt", 1500));
        list.add(new Case("workface", "pick", "quarry", 1500));
        list.add(new Case("2x1d1", "pick", "nighthole", 1500));
        var chosen = list.stream().filter(c -> ONLY.matcher(c.name()).find()).sorted(java.util.Comparator.comparing(Case::stays)).toList();
        return java.util.Collections.nCopies(TIMES, chosen).stream().flatMap(List::stream).toList();
    }

    private static final class Run {
        final Case test;
        final Agent agent, leader;
        final EntityPlayerMPFake p;
        final Pit pit;
        int outAt = -1, doneAt = -1, again = -1, failures, fluids;
        float lowest = 20;
        int broken, placed, wear;
        String detail = "";
        boolean running, left, over, good, climbed;
        double aside;

        Run(Case test, Agent agent, Agent leader, EntityPlayerMPFake p, Pit pit) {
            this.test = test;
            this.agent = agent;
            this.leader = leader;
            this.p = p;
            this.pit = pit;
        }
    }

    private final List<Case> cases = cases();
    private final List<Run> results = new ArrayList<>();
    private Tasks tasks;
    private Roster roster;
    private boolean invited;
    private int next, clock, batch;
    private List<Run> runs = List.of();

    public static int limit() { return 120_000; }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            tasks = table().tasks();
            roster = table().roster();
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.holeRate", 100));
            for (var alias : CREW.subList(1, CREW.size())) command.accept("spawn " + alias);
            check(!cases.isEmpty(), "No case matches " + ONLY);
        }
        var crew = CREW.stream().map(a -> server.getPlayerList().getPlayerByName("AI." + a)).toList();
        if (crew.stream().anyMatch(java.util.Objects::isNull)) return false;
        var level = server.overworld();
        if (runs.isEmpty()) {
            if (next >= cases.size()) return finish();
            begin(server, level, command);
            return false;
        }
        clock++;
        if (clock == SETTLE) {
            for (var run : runs) put(run.p, Vec3.atBottomCenterOf(run.pit.start).add(run.aside, 0, 0));
            // The wait before this was somewhere else.
            HoleWatch.clear();
        }
        if (clock < SETTLE + 10) return false;
        if (clock == SETTLE + 10) {
            for (var run : runs) start(level, run);
            return false;
        }
        for (var run : runs) if (!run.over) watch(level, run, clock - SETTLE - 10);
        if (runs.stream().anyMatch(run -> !run.over)) return false;
        for (var run : runs) report(run);
        results.addAll(runs);
        runs = List.of();
        return false;
    }

    record Table(Tasks tasks, Roster roster, LiveTerrain live) {
        /** The ground here is built anew all the time. What the crew's map says of it is from another case. */
        void forget() {
            try {
                var columns = LiveTerrain.class.getDeclaredField("columns");
                columns.setAccessible(true);
                ((Map<?, ?>) columns.get(live)).clear();
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
    }

    static Table table() {
        try {
            var field = Olympus.class.getDeclaredField("manager");
            field.setAccessible(true);
            var manager = field.get(null);
            var work = AgentManager.class.getDeclaredField("tasks");
            work.setAccessible(true);
            var names = AgentManager.class.getDeclaredField("roster");
            names.setAccessible(true);
            var map = LiveSnapshot.class.getDeclaredField("terrain");
            map.setAccessible(true);
            var live = AgentManager.class.getDeclaredField("live");
            live.setAccessible(true);
            return new Table((Tasks) work.get(manager), (Roster) names.get(manager), (LiveTerrain) map.get(live.get(manager)));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Benchmark cannot reach the job table", e);
        }
    }

    private void begin(MinecraftServer server, ServerLevel level, Consumer<String> command) {
        clock = 0;
        batch++;
        HoleWatch.clear();
        for (var entity : level.getEntities((Entity) null, new AABB(-400, -64, -400, 400, 100, 400), e -> e instanceof ItemEntity || e instanceof Enemy)) entity.discard();
        boolean night = cases.get(next).night();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set " + (night ? 13000 : 1000));
        var fresh = new ArrayList<Run>();
        int slot = 0;
        while (next < cases.size() && slot < PER_BATCH) {
            var test = cases.get(next);
            // A leader takes a place of its own. A night is for the sleeper alone.
            if (test.pair() && slot + 1 >= PER_BATCH || test.night() != night) break;
            var agent = agent(slot);
            var origin = new BlockPos(slot % 5 * 60 - 120, F, slot / 5 * 60 - 60);
            clean(level, origin);
            var pit = new Pit(level, origin);
            SHAPES.get(test.shape).build(pit);
            if (test.job.equals("gather")) tree(pit);
            if (test.shape.equals("fall")) tasks.claims().dams.laid(origin.below(6), true, 0);
            var run = new Run(test, agent, test.pair() ? agent(slot + 1) : null, online(server, agent), pit);
            fresh.add(run);
            if (test.shared()) {
                var other = new Run(test, run.leader, null, online(server, run.leader), pit);
                run.aside = -0.1;
                other.aside = 0.1;
                fresh.add(other);
            }
            slot += test.pair() ? 2 : 1;
            next++;
        }
        for (int i = 0; i < CREW.size(); i++) {
            var agent = agent(i);
            var p = online(server, agent);
            command.accept("mode " + agent.alias() + " manual");
            p.getInventory().clearContent();
            p.removeAllEffects();
            p.clearFire();
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            p.getFoodData().setSaturation(5);
            put(p, new Vec3(i * 6 - 45, F, 140));
        }
        table().forget();
        for (var run : fresh) {
            command.accept("combat " + run.agent.alias() + " " + run.test.job.equals("fight"));
            pack(run.p, run.test.pack);
            // First on the grass beside it, as somebody who walked here and has seen what lies around.
            put(run.p, Vec3.atBottomCenterOf(run.pit.origin.offset(-3, 0, 0)));
            if (run.test.job.equals("follow")) put(online(server, run.leader), Vec3.atBottomCenterOf(run.pit.origin.offset(0, 0, -3)));
            run.fluids = fluids(run.pit);
        }
        runs = fresh;
    }

    private Agent agent(int slot) { return roster.find(CREW.get(slot)).orElseThrow(); }
    private static EntityPlayerMPFake online(MinecraftServer server, Agent agent) { return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id()); }

    private static void put(EntityPlayerMPFake p, Vec3 at) {
        p.level().getChunk(BlockPos.containing(at));
        p.snapTo(at, 0, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void pack(EntityPlayerMPFake p, String pack) {
        var inventory = p.getInventory();
        switch (pack) {
            case "empty" -> {}
            case "logs" -> inventory.add(new ItemStack(Items.OAK_LOG, 8));
            case "dirt" -> inventory.add(new ItemStack(Items.DIRT, 16));
            case "cobble" -> inventory.add(new ItemStack(Items.COBBLESTONE, 16));
            case "pick" -> inventory.add(new ItemStack(Items.STONE_PICKAXE));
            case "miner" -> {
                inventory.add(new ItemStack(Items.STONE_PICKAXE));
                inventory.add(new ItemStack(Items.COBBLESTONE, 64));
                inventory.add(new ItemStack(Items.DIRT, 16));
            }
            case "sword" -> {
                inventory.add(new ItemStack(Items.IRON_SWORD));
                inventory.add(new ItemStack(Items.SHIELD));
                inventory.add(new ItemStack(Items.DIRT, 16));
            }
            case "smelter" -> {
                inventory.add(new ItemStack(Items.RAW_IRON, 6));
                inventory.add(new ItemStack(Items.COAL, 4));
            }
            // Nothing in it can be placed and there is no room for another block.
            case "full" -> {
                inventory.add(new ItemStack(Items.IRON_PICKAXE));
                inventory.add(new ItemStack(Items.IRON_SHOVEL));
                for (int i = 0; i < 36; i++) if (inventory.getItem(i).isEmpty()) inventory.setItem(i, new ItemStack(Items.WHEAT_SEEDS, 64));
            }
            default -> throw new AssertionError(pack);
        }
        inventory.setChanged();
    }

    private static void clean(ServerLevel level, BlockPos origin) {
        for (var pos : BlockPos.betweenClosed(origin.offset(-14, -10, -14), origin.offset(24, 14, 16))) {
            level.getChunk(pos);
            var want = (pos.getY() >= F ? Blocks.AIR : pos.getY() == F - 1 ? Blocks.GRASS_BLOCK : pos.getY() >= F - 8 ? Blocks.DIRT : Blocks.STONE).defaultBlockState();
            if (level.getBlockState(pos) != want) level.setBlock(pos, want, Block.UPDATE_CLIENTS);
        }
    }

    private static void tree(Pit pit) {
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = 3; y <= 5; y++)
            pit.set(-7 + x, y, z, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
        for (int y = 0; y < 5; y++) pit.set(-7, y, 0, Blocks.OAK_LOG.defaultBlockState());
    }

    private void start(ServerLevel level, Run run) {
        var origin = run.pit.origin;
        run.broken = -mined(run.p);
        run.placed = -used(run.p);
        run.wear = -worn(run.p);
        weigh(run);
        if (run.test.job.equals("smelt")) level.setBlock(run.pit.start.south(2), Blocks.FURNACE.defaultBlockState()
                .setValue(net.minecraft.world.level.block.FurnaceBlock.FACING, Direction.NORTH), Block.UPDATE_ALL);
        if (run.test.job.equals("fight")) {
            var husk = EntityTypes.HUSK.create(level, EntitySpawnReason.COMMAND);
            husk.snapTo(origin.getX() + 0.5, F, origin.getZ() + 6.5, 180, 0);
            husk.setPersistenceRequired();
            level.addFreshEntity(husk);
            husk.setTarget(run.p);
        }
        order(run);
    }

    private long looks, lookNanos, slowest, pocketRays, planRays, planStates;

    /** What one look and one plan cost, taken apart from the run itself. */
    private void weigh(Run run) {
        var log = LoggerFactory.getLogger("olympus-test");
        long took = Long.MAX_VALUE, before = planStates, raysBefore = planRays;
        // The first ones are slow before the compiler has seen them.
        for (int i = 0; i < 3; i++) {
            long began = System.nanoTime();
            var sight = new HoleSight(run.p, tasks.claims(), HoleExit.ordinary(tasks.claims()), new java.util.HashMap<>(), Set.of(), Map.of());
            var feet = HoleSight.at(HoleSight.feet(run.p));
            var pocket = HolePlan.pocket(sight, feet);
            int seen = sight.rays();
            var plan = new HolePlan(sight, HoleSight.supply(run.p, stack -> true), 0, 1, 0);
            var way = plan.find(feet, pocket);
            if (TRACE && i == 0) {
                log.info("HOLE_PLAN {} {}", run.test.name(), way);
                for (int dy = 2; dy >= -3; dy--) for (int dz = -4; dz <= 4; dz++) {
                    var row = new StringBuilder();
                    for (int dx = -4; dx <= 4; dx++) {
                        var at = new HolePlan.At(feet.x() + dx, feet.y() + dy, feet.z() + dz);
                        row.append(String.format("%s/%d ", sight.kind(at).name().charAt(0), sight.cut(at)));
                    }
                    log.info("HOLE_SEEN {} dy={} dz={} {}", run.test.name(), dy, dz, row);
                }
            }
            took = Math.min(took, System.nanoTime() - began);
            if (i > 0) continue;
            pocketRays += seen;
            planRays += sight.rays();
            planStates += plan.states();
        }
        looks++;
        lookNanos += took;
        slowest = Math.max(slowest, took);
        if (took > 15_000_000) log.info("HOLES_SLOW case={} micros={} states={} rays={}", run.test, took / 1000, planStates - before, planRays - raysBefore);
    }

    /** As a miner's way home that finds no footing: it fails on its first tick. */
    private static final class Dud implements Skill {
        @Override public Outcome tick(EntityPlayerMPFake p) { return Outcome.FAILED; }
        @Override public void stop(EntityPlayerMPFake p) {}
        @Override public String detail() { return "unstable footing"; }
    }

    /** As a builder does it whose supplies are out of reach: a walk that is refused at once, a pause, the same again. */
    private static final class Retry implements Skill {
        private final BlockPos goal;
        private Walk walk;
        private int pause;

        Retry(BlockPos goal) { this.goal = goal; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (pause > 0) {
                pause--;
                return Outcome.RUNNING;
            }
            if (walk == null) walk = new Walk(goal, 1);
            var outcome = walk.tick(p);
            if (outcome != Outcome.FAILED) return outcome;
            stop(p);
            pause = 50;
            return Outcome.RUNNING;
        }

        @Override public void stop(EntityPlayerMPFake p) {
            if (walk != null) walk.stop(p);
            walk = null;
        }

        @Override public String detail() { return pause > 0 ? "waiting to try again" : "trying again"; }
    }

    /** Somebody who looks at nothing and tumbles from one hole into the one beside it and back. Only the watch can end that. */
    private static final class Shuttle implements Skill {
        private final BlockPos origin;
        private int side = 1;

        Shuttle(BlockPos origin) { this.origin = origin; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            boolean down = p.getY() < origin.getY() - 0.5;
            if (down) side = p.getX() < origin.getX() + 3 ? 1 : -1;
            var goal = Vec3.atBottomCenterOf(origin.offset(side > 0 ? 5 : 0, 0, 0));
            HoleWatch.wants(p, down ? goal.add(side * 9, 0, 0) : goal);
            Survival.inputs(p).stopMovement();
            Navigator.steer(p, goal.subtract(p.position()), true);
            return Outcome.RUNNING;
        }

        @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
        @Override public String detail() { return "tumbling about"; }
    }

    private void order(Run run) {
        if (run.test.job.equals("idle")) return;
        try {
            var origin = run.pit.origin;
            Skill skill = switch (run.test.job) {
                // The way up first, and to the house the moment it has ended.
                case "home" -> {
                    var climb = run.climbed ? null : CaveAscent.rescue(run.p, tasks, 1, true);
                    run.climbed = true;
                    yield climb != null ? climb : new Walk(origin.offset(14, 0, 0), 1);
                }
                case "walk", "fight", "share" -> new Walk(origin.offset(14, 0, 0), 1);
                // Every job ends at once without a walk that leads anywhere, by day or at night.
                case "fail", "nightfail" -> new Dud();
                // So near that the walk does not explore, and over the rim.
                case "retry" -> new Retry(origin.offset(5, 0, 0));
                case "shuttle" -> new Shuttle(origin);
                case "gather" -> tasks.gather(3, null);
                case "follow" -> tasks.follow(run.p, online(run.p.level().getServer(), run.leader));
                case "smelt" -> tasks.smelt("iron_ingot", 6, run.pit.start.south(2));
                case "quarry" -> tasks.quarry(6);
                case "nighthole" -> new NightHole(tasks.claims());
                default -> throw new AssertionError(run.test.job);
            };
            run.running = true;
            tasks.start(run.agent, run.p, UUID.randomUUID(), skill, result -> {
                run.running = false;
                boolean ended = run.test.job.equals("shuttle") && result.detail().startsWith("stuck in the same place");
                if (!result.status().equals("succeeded") && !ended) {
                    run.failures++;
                    run.detail = result.detail();
                    run.again = run.test.job.equals("home") && run.failures == 1 ? 1 : 40;
                } else if (run.doneAt < 0) run.doneAt = Math.max(1, clock - SETTLE - 10);
            });
        } catch (IllegalStateException refused) {
            run.failures++;
            run.detail = refused.getMessage();
            run.again = 40;
        }
    }

    private void watch(ServerLevel level, Run run, int tick) {
        var p = run.p;
        run.lowest = Math.min(run.lowest, p.isAlive() ? p.getHealth() : 0);
        boolean inside = run.pit.columns.contains(column(p.blockPosition()));
        if (!inside) run.left = true;
        if (run.outAt < 0 && !inside && p.onGround() && tick % 3 == 0 && PatchWatch.reach(level, p.blockPosition(), PatchWatch.OPEN) >= PatchWatch.OPEN) run.outAt = tick;
        if (run.test.job.equals("follow") && run.outAt >= 0 && run.doneAt < 0
                && p.distanceTo(online(level.getServer(), run.leader)) <= 3.5 && run.running) run.doneAt = tick;
        if (run.again >= 0 && run.again-- == 0 && !run.running && run.doneAt < 0) order(run);
        if (TRACE && tick % 10 == 0) LoggerFactory.getLogger("olympus-test").info("HOLE_TRACE {} t={} at={} job={}", run.test.name(), tick,
                String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", p.getX() - run.pit.origin.getX(), p.getY() - F, p.getZ() - run.pit.origin.getZ()), tasks.report(run.agent));
        boolean done = run.test.stays() ? run.doneAt >= 0 : run.outAt >= 0 && (run.doneAt >= 0 || run.test.only());
        if (!done && tick < run.test.limit && p.isAlive()) return;
        run.over = true;
        run.broken += mined(p);
        run.placed += used(p);
        run.wear += worn(p);
        run.fluids = fluids(run.pit) - run.fluids;
        if (run.detail.isEmpty()) run.detail = tasks.report(run.agent);
        run.good = good(run);
        tasks.cancel(run.agent, p);
    }

    static int mined(ServerPlayer p) {
        int sum = 0;
        for (var block : BuiltInRegistries.BLOCK) if (!block.defaultBlockState().isAir()) sum += p.getStats().getValue(Stats.BLOCK_MINED, block);
        return sum;
    }

    static int used(ServerPlayer p) {
        int sum = 0;
        for (var item : BuiltInRegistries.ITEM) if (item instanceof BlockItem) sum += p.getStats().getValue(Stats.ITEM_USED, item);
        return sum;
    }

    private static int worn(ServerPlayer p) {
        int sum = 0;
        for (int i = 0; i < 36; i++) sum += p.getInventory().getItem(i).getDamageValue();
        return sum;
    }

    private static int fluids(Pit pit) {
        int count = 0;
        for (var pos : BlockPos.betweenClosed(pit.origin.offset(-6, -8, -6), pit.origin.offset(8, 2, 8)))
            if (!pit.level.getFluidState(pos).isEmpty()) count++;
        return count;
    }

    /** Good when it got out and its job was done, or when it stayed with a job that belongs there. */
    private static boolean good(Run run) {
        return run.p.isAlive() && (run.test.stays() ? !run.left && (run.doneAt >= 0 || run.test.job.equals("nighthole"))
                : run.outAt >= 0 && (run.doneAt >= 0 || run.test.only()));
    }

    private void report(Run run) {
        LoggerFactory.getLogger("olympus-test").info(String.format(java.util.Locale.ROOT,
                "HOLE case=%s agent=%s good=%s out=%d done=%d failures=%d broken=%d placed=%d damage=%.1f wear=%d spill=%d at=%s detail=\"%s\"",
                run.test.name(), run.agent.alias(), run.good, run.outAt, run.doneAt, run.failures, run.broken, run.placed, 20 - run.lowest, run.wear,
                run.fluids, run.p.blockPosition().subtract(run.pit.origin).toShortString(), run.detail));
    }

    private boolean finish() {
        var log = LoggerFactory.getLogger("olympus-test");
        for (var key : List.<java.util.function.Function<Run, String>>of(r -> "job=" + r.test.job, r -> "shape=" + r.test.shape, r -> "pack=" + r.test.pack, r -> "all")) {
            var groups = new LinkedHashMap<String, List<Run>>();
            for (var run : results) groups.computeIfAbsent(key.apply(run), k -> new ArrayList<>()).add(run);
            groups.forEach((name, group) -> {
                var times = group.stream().filter(r -> r.outAt >= 0 && !r.test.stays()).mapToInt(r -> r.outAt).sorted().toArray();
                log.info(String.format(java.util.Locale.ROOT, "HOLES %s cases=%d good=%d out=%d medianOut=%d worstOut=%d broken=%d placed=%d damage=%.1f wear=%d", name,
                        group.size(), group.stream().filter(r -> r.good).count(), group.stream().filter(r -> r.outAt >= 0).count(),
                        times.length == 0 ? -1 : times[times.length / 2], times.length == 0 ? -1 : times[times.length - 1],
                        group.stream().mapToInt(r -> r.broken).sum(), group.stream().mapToInt(r -> r.placed).sum(),
                        group.stream().mapToDouble(r -> 20 - r.lowest).sum(), group.stream().mapToInt(r -> r.wear).sum()));
            });
        }
        long n = Math.max(1, looks);
        log.info("HOLES_COST plans={} meanMicros={} maxMicros={} raysToLook={} raysToPlan={} states={}", looks, lookNanos / n / 1000, slowest / 1000,
                pocketRays / n, planRays / n, planStates / n);
        // Nobody of these dies on purpose. A run that passed once hid somebody who had drowned.
        var dead = results.stream().filter(r -> r.lowest <= 0).map(r -> r.test.name()).toList();
        check(dead.isEmpty(), "Died: " + dead);
        var bad = results.stream().filter(r -> !r.good).map(r -> r.test.name()).toList();
        if (STRICT) check(bad.isEmpty(), "Still stuck, hurt or driven off: " + bad);
        var good = results.stream().collect(java.util.stream.Collectors.groupingBy(r -> r.test.shape, java.util.stream.Collectors.averagingInt(r -> r.good ? 100 : 0)));
        good.keySet().removeIf(shape -> good.get(shape) >= FLOOR.getOrDefault(shape, 100));
        check(good.isEmpty(), "Below the floor of the shape, in percent: " + good);
        return true;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
