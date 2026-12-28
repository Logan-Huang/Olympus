package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
 * A crew with a floor of boards to lay and walls of bricks after it. Five of ten come with a load of stones from the rock, all have boards.
 * How soon do the furnaces for the walls burn, and when does the house stand? At a lodge of the 25th ten of nineteen furnaces stood
 * from tick 3,400 to 4,000 with up to 165 stones in the packs beside them, since the blocks that could be laid just then were boards.
 * {@code -PlabCopies=3}. Fails when a house does not stand in time, unless {@code -PlabReport=true}.
 * <p>{@code -PlabCase=pond}: where the crew comes home a strip of three blocks between the path round the house and the water is all the ground
 * there is, as at the lodge of the 25th. How many furnaces have no side left where somebody could stand? In {@code inlet} an arm of the water cuts that
 * strip in two and leaves one block beside the house. {@code split} are the furnaces on the side of it where fewer of them stand.
 * <p>{@code -PlabCase=two}: only two come from the rock, 24 blocks off, with 190 stones and coal each, and the ground beside the house falls by one block in four.
 * They can make and fill 24 furnaces. In a world with ten minutes of life four people came home like that by order tick 1,200, 8 of 25 furnaces burned then and 12
 * at 1,800. {@code lit12} and {@code lit16} are when so many burn at once, {@code left} the stones still in the packs when the eighth does.
 * <p>{@code -PlabCase=tufts}: the same with short grass on two of three blocks, as in most meadows and woods. On the north side of the lodge of seed 1 five of
 * the first ten places for furnaces had grass on them, and nobody set one down there.
 * <p>{@code -PlabCase=pen}: that slope again, and beside the path a hollow of four blocks ends it in the south, as at the lodge of the 26th. Room for one line along the path and one
 * opposite. {@code pen} are the places beside a furnace from which the way to the path is longer than {@value #PENNED} blocks or none, {@code aisle} the furnaces right behind the first line.
 */
public final class KilnRowProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int COPIES = Integer.getInteger("olympus.test.labCopies", 3), RATE = Integer.getInteger("olympus.test.labRate", 200);
    private static final boolean INLET = System.getProperty("olympus.test.labCase", "").equals("inlet"), POND = INLET || System.getProperty("olympus.test.labCase", "").equals("pond");
    private static final boolean TUFTS = System.getProperty("olympus.test.labCase", "").equals("tufts");
    private static final boolean PEN = System.getProperty("olympus.test.labCase", "").equals("pen");
    private static final boolean TWO = System.getProperty("olympus.test.labCase", "").equals("two") || TUFTS || PEN;
    /** Blocks from a place at the furnaces to the path round the house, and the width of that path. */
    private static final int PENNED = 12, PATH = 4, DITCH = 4;
    private static final List<BlockPos> TABLES = List.of(new BlockPos(-PATH - 6, 0, 0), new BlockPos(-PATH - 7, 0, 3), new BlockPos(-PATH - 6, 0, 6));
    /** The first row of the arm, which is two wide. */
    private static final int ARM = 6;
    private static final int CREW = 10, DIGGERS = 5, SIDE = 14, H = 4, BUDGET = 5_000, NEAR = 24, SETTLE = 20, DROP = 4;

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> results = new ArrayList<>();
    private final Map<Integer, Integer> since = new HashMap<>();
    private Tasks tasks;
    private SchematicPlan plan;
    private SchematicBuild build;
    private BlockPos origin;
    private int ticks, copy, age, late, shut, split, left, pen, aisle;

    @Override public int limit() { return COPIES * (BUDGET + 200) + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            tasks = StockProbe.tasks();
            plan = SiteStage.plan(server, new SchematicProbe.Spec("kiln-row", SIDE, H, SIDE, house()));
            server.tickRateManager().setTickRate(RATE);
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (copy == COPIES) {
            results.forEach(line -> LOG.info("LAB_RESULT kiln-row {}", line));
            SiteStage.check(REPORT || late == 0, "Kiln row: houses that did not stand in time: " + late);
            return true;
        }
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        for (var agent : crew) SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
        if (now % 10 == 0) for (int lit = lit(server.overworld()); lit > 0; lit--) since.putIfAbsent(lit, now);
        if (left < 0 && since.containsKey(8)) left = crew.stream().mapToInt(agent -> SchematicSupply.held(SiteStage.player(server, agent)).getOrDefault("cobblestone", 0)).sum();
        if (now % 20 == 0) shut = Math.max(shut, shut(server.overworld()));
        if (now % 20 == 0) split = Math.max(split, split(server.overworld()));
        if (PEN && now % 20 == 0) {
            pen = Math.max(pen, pen(server.overworld()));
            aisle = Math.max(aisle, aisle(server.overworld()));
        }
        if (now % 200 == 0) LOG.info("LAB_PROGRESS copy={} age={} done={}/{} lit={} {}", copy + 1, now, build.verified(), build.total(), lit(server.overworld()), crew.stream().map(tasks::state).toList());
        if (!build.built() && now < BUDGET) return false;
        if (!build.built()) late++;
        results.add("copy=" + (copy + 1) + " built=" + (build.built() ? now : "never") + " done=" + build.verified() + "/" + build.total()
                + " lit4=" + since.getOrDefault(4, -1) + " lit8=" + since.getOrDefault(8, -1) + " most=" + since.keySet().stream().mapToInt(Integer::intValue).max().orElse(0) + " shut=" + shut + " split=" + split
                + (TWO ? " lit12=" + since.getOrDefault(12, -1) + " lit16=" + since.getOrDefault(16, -1) + " left=" + left : "")
                + (PEN ? " pen=" + pen + " aisle=" + aisle : ""));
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
        shut = split = pen = aisle = 0;
        left = -1;
        origin = new BlockPos(60 + 160 * copy, SiteStage.FLOOR, SiteStage.shift);
        // The path is four blocks wide. Behind the strip the water lies two deep, and it runs round the next corner.
        if (POND) for (var at : BlockPos.betweenClosed(origin.offset(-24, -2, -24), origin.offset(SIDE + 24, -1, SIDE + 24))) {
            int x = at.getX() - origin.getX(), z = at.getZ() - origin.getZ();
            if (x < -7 || z > SIDE + 7 || INLET && x < -1 && (z == ARM || z == ARM + 1)) server.overworld().setBlock(at, Blocks.WATER.defaultBlockState(), 2);
        }
        if (TWO) for (int x = -NEAR; x < 0; x++) for (int z = -NEAR; z < SIDE + NEAR; z++) for (int y = 0; y < Math.clamp(z / DROP, 0, 3); y++)
            server.overworld().setBlock(origin.offset(x, -1 - y, z), Blocks.AIR.defaultBlockState(), 2);
        if (PEN) for (int x = -NEAR; x < -PATH; x++) for (int z = 2 * DROP; z < SIDE + NEAR; z++) for (int y = 0; y < 8; y++)
            server.overworld().setBlock(origin.offset(x, -1 - y, z), Blocks.AIR.defaultBlockState(), 2);
        // A ditch beside the path, so that nothing stands level with it, and the furnaces go nine blocks and more from the plot. Three tables of the crew stand there already.
        if (PEN) {
            for (int x = -PATH - DITCH; x < -PATH; x++) for (int z = -NEAR; z < 2 * DROP; z++) server.overworld().setBlock(origin.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 2);
            for (var at : TABLES) server.overworld().setBlock(origin.offset(at), Blocks.CRAFTING_TABLE.defaultBlockState(), 2);
        }
        if (TUFTS) for (int x = -NEAR; x < SIDE + NEAR; x++) for (int z = -NEAR; z < SIDE + NEAR; z++) {
            var at = origin.offset(x, x < 0 ? -Math.clamp(z / DROP, 0, 3) : 0, z);
            if (Math.floorMod(5 * x + 3 * z + x * z, 3) != 0 && !(x >= 0 && x < SIDE && z >= 0 && z < SIDE)) server.overworld().setBlock(at, Blocks.SHORT_GRASS.defaultBlockState(), 2);
        }
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            if (TWO) {
                SiteStage.kit(p, i < 2 ? Map.of("bread", 8, "stone_pickaxe", 1, "cobblestone", 190, "coal", 24, "oak_log", 4) : Map.of("bread", 8, "oak_planks", 64));
                SiteStage.put(p, i < 2 ? origin.offset(-NEAR, 0, -2 * i) : origin.offset(4 + i, 0, -4));
                continue;
            }
            SiteStage.kit(p, i < DIGGERS ? Map.of("bread", 8, "stone_pickaxe", 1, "cobblestone", 47, "oak_planks", 12) : Map.of("bread", 8, "oak_planks", 64));
            SiteStage.put(p, origin.offset(-4, 0, i));
        }
    }

    private void order(MinecraftServer server) {
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("kiln-row-" + copy + ".json")), SchematicRecipes.capture(server), null);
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

    private int split(ServerLevel level) {
        int before = 0, behind = 0;
        for (var at : BlockPos.betweenClosed(origin.offset(-NEAR, 0, 0), origin.offset(-1, 1, SIDE - 1))) if (level.getBlockState(at).is(Blocks.FURNACE)) {
            if (at.getZ() - origin.getZ() < ARM) before++;
            else behind++;
        }
        return Math.min(before, behind);
    }

    /** Places beside a furnace on the west side from which one walks, a block up or down at a step, more than {@link #PENNED} blocks to the path or gets nowhere. */
    private int pen(ServerLevel level) {
        var way = new HashMap<BlockPos, Integer>();
        var queue = new java.util.ArrayDeque<BlockPos>();
        for (var at : BlockPos.betweenClosed(origin.offset(-PATH, -4, -PATH), origin.offset(-PATH, 1, SIDE + PATH - 1))) if (stands(level, at)) {
            way.put(at.immutable(), 0);
            queue.add(at.immutable());
        }
        while (!queue.isEmpty()) {
            var at = queue.poll();
            for (var side : Direction.Plane.HORIZONTAL) for (int dy = -1; dy <= 1; dy++) {
                var next = at.relative(side).above(dy);
                if (Math.abs(next.getX() - origin.getX()) > NEAR || Math.abs(next.getZ() - origin.getZ()) > NEAR || way.containsKey(next) || !stands(level, next) || station(level, next.below())
                        || dy > 0 && !empty(level, at.above(2)) || dy < 0 && !empty(level, next.above(2))) continue;
                way.put(next, way.get(at) + 1);
                queue.add(next);
            }
        }
        var bad = new java.util.HashSet<BlockPos>();
        for (var at : BlockPos.betweenClosed(origin.offset(-NEAR, -4, -NEAR), origin.offset(-PATH - 1, 1, SIDE + NEAR))) if (level.getBlockState(at).is(Blocks.FURNACE))
            for (var side : Direction.Plane.HORIZONTAL) for (int dy = -1; dy <= 1; dy++) {
                var feet = at.relative(side).above(dy);
                if (stands(level, feet) && !station(level, feet.below()) && way.getOrDefault(feet, NEAR) > PENNED) bad.add(feet.immutable());
            }
        return bad.size();
    }

    /** Nobody counts on the way over one: the next one may go on top. */
    private static boolean station(ServerLevel level, BlockPos at) { return level.getBlockState(at).is(Blocks.FURNACE) || level.getBlockState(at).is(Blocks.CRAFTING_TABLE); }
    private static boolean empty(ServerLevel level, BlockPos at) { return level.getBlockState(at).getCollisionShape(level, at).isEmpty(); }
    private static boolean stands(ServerLevel level, BlockPos feet) { return empty(level, feet) && empty(level, feet.above()) && !empty(level, feet.below()); }

    /** Furnaces in the two columns behind the first line of the west side. */
    private int aisle(ServerLevel level) {
        int in = 0;
        for (var at : BlockPos.betweenClosed(origin.offset(-PATH - 3, -4, -PATH), origin.offset(-PATH - 2, 1, SIDE + PATH - 1))) if (level.getBlockState(at).is(Blocks.FURNACE)) in++;
        return in;
    }

    /** Furnaces with something solid on all four sides, or with nothing to stand on there. On top of another one it is the same column. */
    private int shut(ServerLevel level) {
        int shut = 0;
        for (var at : BlockPos.betweenClosed(origin.offset(-NEAR, 0, -NEAR), origin.offset(SIDE + NEAR, 0, SIDE + NEAR))) {
            if (!level.getBlockState(at).is(Blocks.FURNACE)) continue;
            boolean open = false;
            for (var side : Direction.Plane.HORIZONTAL) {
                var feet = at.relative(side);
                open |= level.getBlockState(feet).getCollisionShape(level, feet).isEmpty() && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()
                        && level.getFluidState(feet.below()).isEmpty();
            }
            if (!open) shut++;
        }
        return shut;
    }

    /** A floor of boards, and walls of stone bricks with a doorway. */
    private static Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < H; y++) for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) {
            boolean wall = x == 0 || z == 0 || x == SIDE - 1 || z == SIDE - 1;
            if (y == 0) blocks.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            else if (wall && !(z == 0 && x == 6 && y <= 2)) blocks.put(new BlockPos(x, y, z), "minecraft:stone_bricks");
        }
        return blocks;
    }
}
