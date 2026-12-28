package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * From the order to the finished floor on ground that nobody has prepared. A cabin of 15 by 11 and a crew with tools and
 * every block of the drawing, but no earth. The scene measures the first laid block, the cleared plot, the floor and the
 * house, the trips for earth and what the crew dug out of the ground round it. Cases name the ground and the crew:
 * <ul>
 * <li>flat: nothing in the way.</li>
 * <li>snow: one to three layers on everything.</li>
 * <li>meadow: grass, ferns and tall grass on half of it.</li>
 * <li>rise: a hillside behind the house, five layers high at the back wall. 450 blocks to dig out. The door is in the valley.</li>
 * <li>slope: the same from one side to the other. 440 blocks. Both doorways end up in front of earth.</li>
 * <li>hands: the slope, and nobody has a shovel. The crew has boards and one bench.</li>
 * <li>guests: the slope, and the order names only two of the crew.</li>
 * <li>crowns: the slope with two big oaks on it, and a chimney on the house, so that the crowns are in the way.</li>
 * <li>sands: the slope in sand and sandstone, as at the ordinary lodge by the sea. Everybody has a wooden pickaxe and nobody a shovel.</li>
 * <li>grove: sands with the two oaks of crowns. Nobody digs up earth there to climb on, and there are no boards before the plot is clear.</li>
 * <li>rock: as sands, but only two of the crew have a pickaxe, and there are no boards before the plot is clear. Three big trees stand
 * thirty blocks away.</li>
 * <li>bench: as sands, but nobody has a pickaxe. Everybody carries boards, and there is one crafting table.</li>
 * <li>quarry: as bench, with stone at the bottom of the slope, and nobody gets the bricks of the house. They come out of the plot or a pit.</li>
 * <li>miners: the ground of sands, and everybody comes out of a mine with iron tools, a hundred stones and coal. Nobody gets the bricks of the house.</li>
 * <li>wild: the ground of quarry and empty packs. Twelve big trees stand round the plot. Everything has to be fetched, as at an ordinary order.</li>
 * <li>rough: two mounds, three hollows, four oaks, grass and a few drifts.</li>
 * </ul>
 * An order names five at most, as in the game. The others come to help. Up to 25 December the scene ordered everybody at once.
 * Nor was anybody waiting for the house until that evening, so numbers from before that compare only with each other.
 * {@code -PlabCase=rough4,rough8 -PlabCopies=2 -PlabTicks=6000 -PlabReport=true}. {@code -PlabStop=floor} ends a case with its floor.
 */
public final class PlotProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final String CASES = System.getProperty("olympus.test.labCase", "flat4,snow4,meadow4,rough4,rough8");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 6_000), COPIES = Integer.getInteger("olympus.test.labCopies", 1);
    private static final int RATE = Integer.getInteger("olympus.test.labRate", 1000);
    private static final boolean FLOOR_ONLY = "floor".equals(System.getProperty("olympus.test.labStop", "")), REPORT = Boolean.getBoolean("olympus.test.labReport");
    /** Residents that an order names. */
    private static final int ORDERED = 5;
    private static final int W = 15, L = 11, H = 6, TALL = 14, STAND = SiteStage.FLOOR, ROUND = 16;
    /** Clients need no update, and nothing falls or drips while the ground is laid. */
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private record Order(String name, String ground, int crew, int copy) {
        int ordered() { return Math.min(crew, ground.equals("guests") ? 2 : ORDERED); }
    }

    private static final class Run {
        final Order order;
        final BlockPos origin;
        final List<Agent> crew;
        final CrewClock clock = new CrewClock();
        final Map<Agent, Integer> again = new HashMap<>();
        final Map<BlockPos, BlockState> before = new HashMap<>();
        SchematicBuild build;
        int age = -80, first = -1, plot = -1, floor = -1, half = -1, failures;

        Run(Order order, BlockPos origin, List<Agent> crew) { this.order = order; this.origin = origin; this.crew = crew; }
    }

    private final ArrayDeque<Order> waiting = new ArrayDeque<>();
    private final List<Run> running = new ArrayList<>();
    private final ArrayDeque<Agent> free = new ArrayDeque<>();
    private final Map<String, List<int[]>> results = new LinkedHashMap<>();
    private final List<String> late = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private SchematicPlan plan, tall;
    private Tasks tasks;
    private int ticks, plots, measured;
    private long nanos;

    @Override public int limit() { return 400_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("plot.json"));
            plan = SiteStage.plan(server, new SchematicProbe.Spec("cabin", W, H, L, cabin()));
            var chimney = cabin();
            for (int y = H; y < TALL; y++) chimney.put(new BlockPos(W - 1, y, 0), "minecraft:stone_bricks");
            tall = SiteStage.plan(server, new SchematicProbe.Spec("tall-cabin", W, TALL, L, chimney));
            for (int copy = 1; copy <= COPIES; copy++) for (var name : CASES.split(",")) {
                String ground = name.replaceAll("[0-9]+$", "");
                waiting.add(new Order(name, ground, Integer.parseInt(name.substring(ground.length())), copy));
            }
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (free.isEmpty() && running.isEmpty() && plots == 0) {
            server.tickRateManager().setTickRate(RATE);
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                free.add(new Agent(slot, slot));
            }
        }
        if (running.stream().anyMatch(r -> r.age > 0)) {
            nanos += server.getTickTimesNanos()[Math.floorMod(server.getTickCount() - 1, server.getTickTimesNanos().length)];
            measured++;
        }
        for (var it = waiting.iterator(); it.hasNext(); ) {
            var next = it.next();
            if (free.size() < next.crew) continue;
            it.remove();
            var crew = new ArrayList<Agent>();
            for (int i = 0; i < next.crew; i++) crew.add(free.removeFirst());
            running.add(new Run(next, new BlockPos(200 + 96 * plots++, STAND, 0), crew));
        }
        for (var it = running.iterator(); it.hasNext(); ) {
            var run = it.next();
            if (advance(server, server.overworld(), run)) continue;
            free.addAll(run.crew);
            it.remove();
        }
        if (!running.isEmpty() || !waiting.isEmpty()) return false;
        results.forEach((name, all) -> LOG.info("LAB_RESULT mean case={} runs={} first={} plot={} floor={} built={} dirtTicks={}", name, all.size(),
                column(all, 0), column(all, 1), column(all, 2), column(all, 3), column(all, 4)));
        LOG.info("LAB_RESULT done mspt={}", String.format(java.util.Locale.ROOT, "%.2f", nanos / 1e6 / Math.max(1, measured)));
        SiteStage.check(late.isEmpty(), "TIMED OUT: " + late);
        return true;
    }

    private static String column(List<int[]> all, int i) { return Math.round(all.stream().mapToInt(r -> r[i]).average().orElse(0)) + all.stream().map(r -> r[i]).toList().toString().replace(" ", ""); }

    private boolean advance(MinecraftServer server, ServerLevel level, Run run) {
        run.age++;
        if (run.age == -79) {
            for (int i = 0; i < run.crew.size(); i++) SiteStage.put(SiteStage.player(server, run.crew.get(i)), run.origin.offset(-5, 0, 3 + i));
            return true;
        }
        if (run.age == -40) {
            ground(level, run);
            for (int i = 0; i < run.crew.size(); i++) {
                var p = SiteStage.player(server, run.crew.get(i));
                SiteStage.kit(p, run.order.ground.equals("wild") ? Map.of("bread", 16)
                        : run.order.ground.equals("miners") ? Map.of("iron_pickaxe", 1, "iron_shovel", 1, "iron_axe", 1, "bread", 16, "cobblestone", 100, "coal", 16)
                        : run.order.ground.matches("bench|quarry") && i == 0 ? Map.of("stone_axe", 1, "bread", 16, "crafting_table", 1)
                        : run.order.ground.matches("bench|quarry") || run.order.ground.equals("rock") && i > 1 ? Map.of("stone_axe", 1, "bread", 16)
                        : run.order.ground.matches("sands|rock|grove") ? Map.of("wooden_pickaxe", 2, "stone_axe", 1, "bread", 16)
                        : !run.order.ground.equals("hands") ? Map.of("iron_pickaxe", 1, "stone_shovel", 1, "stone_axe", 1, "bread", 16)
                        : i == 0 ? Map.of("iron_pickaxe", 1, "stone_axe", 1, "bread", 16, "crafting_table", 1) : Map.of("iron_pickaxe", 1, "stone_axe", 1, "bread", 16));
                var at = run.origin.offset(-5 - i / 6 * 2, 0, i % 6 * 2);
                while (!level.getBlockState(at).getCollisionShape(level, at).isEmpty()) at = at.above();
                SiteStage.put(p, at);
            }
        }
        if (run.age < 0) return true;
        if (run.age % 10 == 0 && !run.order.ground.equals("wild")) for (var agent : run.crew) stock(SiteStage.player(server, agent), !run.order.ground.matches("rock|grove") || run.plot >= 0, !run.order.ground.matches("quarry|miners"));
        if (run.age == 0) {
            var ordered = List.copyOf(run.crew.subList(0, run.order.ordered()));
            run.build = new SchematicBuild(run.order.ground.matches("crowns|grove") ? tall : plan, run.origin, ordered, tasks, archive, recipes, null);
            // Somebody waits for the house, as after any order in the game. Without this nobody shares out the ground or goes for a load.
            run.build.awaited = true;
            tasks.claims().reserveYard(run.build, run.build.area());
            for (var agent : ordered) start(server, run, agent);
            for (var agent : run.crew) if (!ordered.contains(agent)) run.again.put(agent, 1);
            return true;
        }
        for (var agent : run.crew) {
            var p = SiteStage.player(server, agent);
            SiteStage.check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
            if (run.again.getOrDefault(agent, -1) != run.age) continue;
            if (run.crew.indexOf(agent) >= run.order.ordered()) guest(server, run, agent);
            else {
                run.build.transfer(agent, agent);
                start(server, run, agent);
            }
        }
        run.clock.tick(run.build, level);
        int done = run.build.verified(), total = run.build.total();
        if (run.first < 0 && run.build.stats().paid() > 0) run.first = run.age;
        if (run.plot < 0 && run.build.groundwork() == 0) run.plot = run.age;
        if (run.half < 0 && done * 2 >= total) run.half = run.age;
        if (run.floor < 0 && run.age % 5 == 0 && floor(level, run)) run.floor = run.age;
        if (run.order.ground.matches("quarry|wild") && run.age % 200 == 0) LOG.info("LAB_STONE case={} copy={} age={} {}", run.order.name, run.order.copy, run.age, stones(server, level, run));
        if (run.age % 200 == 0 && run.floor < 0 || run.age % 1000 == 0) LOG.info("LAB_PACE case={} copy={} age={} done={}/{} ground={} doing={}", run.order.name, run.order.copy, run.age, done, total,
                run.build.groundwork(), run.build.actions());
        boolean built = run.build.built(), ends = built || FLOOR_ONLY && run.floor >= 0;
        if (!ends && run.age < BUDGET) return true;
        if (!ends) late.add(run.order.name + " " + done + "/" + total);
        result(server, level, run, built);
        // The doorways lead somewhere, too. A house in a hillside is no use to anybody otherwise.
        int ways = (leads(level, run, 0, -1) ? 1 : 0) + (leads(level, run, L - 1, 1) ? 1 : 0);
        LOG.info("LAB_DOORS case={} copy={} open={}/2", run.order.name, run.order.copy, ways);
        if (built && ways < 2 && (run.order.ground.matches("slope|hands|guests|crowns|sands|rock|grove|bench|quarry|miners|wild") || run.order.ground.equals("rise"))) late.add(run.order.name + " doorways " + ways + "/2");
        if (!built) run.build.pause();
        for (var agent : run.crew) tasks.cancel(agent, SiteStage.player(server, agent));
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(48))) drop.discard();
        return false;
    }

    private void result(MinecraftServer server, ServerLevel level, Run run, boolean built) {
        int[] trips = {0, 0, 0};
        for (var line : run.clock.lines(run.build)) {
            if (line.startsWith("errand dirt ")) {
                trips[0] = number(line, "trips=");
                trips[1] = number(line, "ticks=");
                trips[2] = number(line, "gained=");
            }
            if (REPORT || line.startsWith("ends")) LOG.info("LAB_TIME case={} copy={} {}", run.order.name, run.order.copy, line);
        }
        int filled = 0, dug = 0, deep = 0, close = 0;
        for (var was : run.before.entrySet()) {
            var at = was.getKey();
            if (at.getY() >= STAND) continue;
            boolean open = level.getBlockState(at).getCollisionShape(level, at).isEmpty(), then = was.getValue().getCollisionShape(level, at).isEmpty();
            if (then && !open) filled++;
            if (then || !open) continue;
            dug++;
            if (at.getY() < STAND - 1) deep++;
            var in = at.subtract(run.origin);
            if (in.getX() >= -3 && in.getZ() >= -3 && in.getX() < W + 3 && in.getZ() < L + 3) close++;
        }
        int left = 0;
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(32))) if (drop.getItem().is(net.minecraft.world.item.Items.DIRT)) left += drop.getItem().getCount();
        int held = run.crew.stream().mapToInt(a -> SchematicSupply.held(SiteStage.player(server, a)).getOrDefault("dirt", 0)).sum();
        var s = run.build.stats();
        LOG.info("LAB_RESULT case={} copy={} built={} done={}/{} first={} plot={} floor={} half={} ticks={} dirtTrips={} dirtTicks={} dirtGained={} filled={} dug={} deep={} close={} dirtHeld={} dirtLying={} scaffold={}/{} failures={} time=\"{}\"",
                run.order.name, run.order.copy, built, run.build.verified(), run.build.total(), run.first, run.plot, run.floor, run.half, run.age, trips[0], trips[1], trips[2],
                filled, dug, deep, close, held, left, s.scaffoldUp(), s.scaffoldDown(), run.failures, s.line(run.origin));
        if (!built) for (int y = 0, shown = 0; y < H; y++) for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) {
            var at = run.origin.offset(x, y, z);
            var due = cabin().get(new BlockPos(x, y, z));
            var here = level.getBlockState(at);
            if (due == null ? here.isAir() : due.equals(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(here.getBlock()).toString()) || ++shown > 24) continue;
            var round = new StringBuilder();
            for (var side : net.minecraft.core.Direction.values()) round.append(' ').append(side.getName()).append('=').append(SchematicPlan.path(level.getBlockState(at.relative(side)).getBlock()));
            LOG.info("LAB_OPEN case={} cell={},{},{} due={} is={} round:{}", run.order.name, x, y, z, due, SchematicPlan.path(here.getBlock()), round);
        }
        results.computeIfAbsent(run.order.name, k -> new ArrayList<>()).add(new int[]{run.first, run.plot, run.floor, run.age, trips[1]});
    }

    /** Whether a body walks six blocks straight out of this doorway and in again: one block up or down at a time, and over the
     * lower place room for the head of whoever jumps up from it or steps down into it. */
    private static boolean leads(ServerLevel level, Run run, int z, int out) {
        int feet = 1;
        for (int step = 1; step <= 6; step++) {
            int here = z + (step - 1) * out, there = z + step * out, next = feet + 1;
            while (next > feet - 3 && free(level, run, next - 1, there)) next--;
            int high = Math.max(feet, next);
            if (Math.abs(next - feet) > 1) return false;
            for (int y = next; y <= high + 1; y++) if (!free(level, run, y, there)) return false;
            for (int y = feet; y <= high + 1; y++) if (!free(level, run, y, here)) return false;
            feet = next;
        }
        return true;
    }

    private static boolean free(ServerLevel level, Run run, int y, int z) {
        var at = run.origin.offset(7, y, z);
        return level.getBlockState(at).getCollisionShape(level, at).isEmpty();
    }

    private static int number(String line, String key) { return Integer.parseInt(line.substring(line.indexOf(key) + key.length()).split(" ")[0]); }

    private static boolean floor(ServerLevel level, Run run) {
        for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) if (!level.getBlockState(run.origin.offset(x, 0, z)).is(Blocks.SPRUCE_PLANKS)) return false;
        return true;
    }

    /** Every block of the drawing, all the time, as if a chest stood beside the crew. No earth, and no boards where somebody needs them for a tool. */
    private void stock(EntityPlayerMPFake p, boolean boards, boolean bricks) {
        var bill = new TreeMap<String, Integer>();
        for (var t : tall.targets) bill.merge(t.item(), t.units(), Integer::sum);
        var held = SchematicSupply.held(p);
        bill.forEach((id, due) -> {
            if (!boards && id.endsWith("_planks") || !bricks && id.contains("stone")) return;
            int want = Math.min(64, due), have = held.getOrDefault(id, 0);
            if (have < Math.min(want, 24)) SiteStage.give(p, id, want - have);
        });
    }

    /** Stone that still lies on the plot, what of it is in the packs at the site, and bricks in the wall. */
    private String stones(MinecraftServer server, ServerLevel level, Run run) {
        int plot = 0, wall = 0, packs = 0, bricks = 0;
        for (var at : BlockPos.betweenClosed(run.origin, run.origin.offset(W - 1, H, L - 1))) {
            var state = level.getBlockState(at);
            if (state.is(Blocks.STONE)) plot++;
            if (state.is(Blocks.STONE_BRICKS)) wall++;
        }
        var site = new AABB(run.origin).expandTowards(W, H, L).inflate(12);
        for (var agent : run.crew) {
            var p = SiteStage.player(server, agent);
            if (!site.contains(p.position())) continue;
            var held = SchematicSupply.held(p);
            packs += held.getOrDefault("cobblestone", 0);
            bricks += held.getOrDefault("stone", 0) + held.getOrDefault("stone_bricks", 0);
        }
        return "plot=" + plot + " packs=" + packs + " burnt=" + bricks + " wall=" + wall;
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), run.build.member(agent), result -> {
            run.build.finished(result);
            if (result.status().equals("succeeded") || run.build.built() || !run.build.active()) return;
            run.failures++;
            LOG.info("LAB_PACE failure case={} agent={} age={} status={} detail={}", run.order.name, agent.alias(), run.age, result.status(), result.detail());
            run.again.put(agent, run.age + 60);
        });
    }

    /** Somebody comes to help as soon as the site takes one more, and again after a trip or a failure. */
    private void guest(MinecraftServer server, Run run, Agent agent) {
        var p = SiteStage.player(server, agent);
        var work = run.build.volunteer(agent, p);
        if (work == null) {
            run.again.put(agent, run.age + 10);
            return;
        }
        tasks.start(agent, p, UUID.randomUUID(), work, result -> {
            if (run.build.built() || !run.build.active()) return;
            if (result.status().equals("failed")) {
                run.failures++;
                LOG.info("LAB_PACE failure case={} agent={} age={} status={} detail={}", run.order.name, agent.alias(), run.age, result.status(), result.detail());
            }
            run.again.put(agent, run.age + 20);
        });
    }

    // ---- The ground ----

    /** 15 by 11: a floor of boards, walls of stone bricks with two doorways and four windows, and a flat roof. */
    private static Map<BlockPos, String> cabin() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) {
            boolean ends = x == 0 || x == W - 1, sides = z == 0 || z == L - 1;
            if (y == 0 || y == H - 1) b.put(new BlockPos(x, y, z), "minecraft:spruce_planks");
            else if ((ends || sides) && !(sides && x == 7 && y <= 2) && !(sides && y == 2 && (x == 3 || x == 11)))
                b.put(new BlockPos(x, y, z), "minecraft:stone_bricks");
        }
        return b;
    }

    private void ground(ServerLevel level, Run run) {
        var random = new Random(41 + run.order.copy);
        String kind = run.order.ground.matches("hands|guests|crowns|sands|rock|grove|bench|quarry|miners|wild") ? "slope" : run.order.ground;
        if (kind.equals("rough")) {
            // Mounds of one and two blocks, one under the corner of the house and one half outside it.
            mound(level, run.origin.offset(3, 0, 2), 4, 2);
            mound(level, run.origin.offset(13, 0, 9), 3, 1);
            hollow(level, run.origin.offset(9, 0, 3), 2, 1);
            hollow(level, run.origin.offset(5, 0, 8), 1, 3);
            hollow(level, run.origin.offset(16, 0, 2), 3, 2);
            for (int[] at : new int[][]{{1, 9}, {11, 5}, {-2, 4}, {7, 13}}) oak(level, run.origin.offset(at[0], 0, at[1]), 4 + random.nextInt(2));
        }
        if (kind.equals("slope") || kind.equals("rise")) for (int x = -ROUND; x < W + ROUND; x++) for (int z = -ROUND; z < L + ROUND; z++) {
            int high = Math.min(5, kind.equals("rise") ? (z + 1) / 2 : (x + 2) / 3);
            if (high <= 0) continue;
            for (int y = 0; y < high; y++)
                level.setBlock(run.origin.offset(x, y, z), (run.order.ground.matches("sands|rock|grove|bench|quarry|miners|wild") ? y > high - 3 ? Blocks.SAND : y == high - 3 || !run.order.ground.matches("quarry|wild") ? Blocks.SANDSTONE : Blocks.STONE : y == high - 1 ? Blocks.GRASS_BLOCK : y > high - 4 ? Blocks.DIRT : Blocks.STONE).defaultBlockState(), QUIET);
            level.setBlock(run.origin.offset(x, -1, z), Blocks.DIRT.defaultBlockState(), QUIET);
        }
        if (run.order.ground.equals("rock")) for (int[] at : new int[][]{{-26, 1}, {-31, 8}, {-25, 13}}) branchy(level, run.origin.offset(at[0], 0, at[1]), true);
        // On the low side, so that nobody has to climb the slope for wood.
        if (run.order.ground.equals("wild")) for (int i = 0; i < 12; i++) branchy(level, run.origin.offset(-20 - 9 * (i / 4), 0, -20 + 14 * (i % 4)), true);
        if (run.order.ground.matches("crowns|grove")) {
            branchy(level, run.origin.offset(4, 0, 3), run.order.ground.equals("grove"));
            branchy(level, run.origin.offset(10, 0, 7), run.order.ground.equals("grove"));
        }
        for (int x = -ROUND; x < W + ROUND; x++) for (int z = -ROUND; z < L + ROUND; z++) {
            double chance = random.nextDouble();
            var at = run.origin.offset(x, 20, z);
            while (at.getY() > STAND - 4 && level.getBlockState(at.below()).isAir()) at = at.below();
            boolean grass = level.getBlockState(at.below()).is(Blocks.GRASS_BLOCK);
            if (kind.equals("snow") || kind.equals("rough") && x > 8 && z > 5 && chance < 0.5) {
                var snow = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, chance < 0.5 ? 1 : chance < 0.8 ? 2 : 3);
                if (snow.canSurvive(level, at)) level.setBlock(at, snow, QUIET);
            } else if (grass && (kind.equals("meadow") || kind.equals("rough")) && chance < 0.5) {
                if (chance < 0.4) level.setBlock(at, (chance < 0.33 ? Blocks.SHORT_GRASS : Blocks.FERN).defaultBlockState(), QUIET);
                else for (var part : DoubleBlockHalf.values())
                    level.setBlock(part == DoubleBlockHalf.LOWER ? at : at.above(), Blocks.TALL_GRASS.defaultBlockState().setValue(DoublePlantBlock.HALF, part), QUIET);
            }
        }
        for (var at : BlockPos.betweenClosed(run.origin.offset(-ROUND, -5, -ROUND), run.origin.offset(W + ROUND, 0, L + ROUND)))
            run.before.put(at.immutable(), level.getBlockState(at));
    }

    /** A round heap of earth with grass on top. */
    private static void mound(ServerLevel level, BlockPos middle, int radius, int high) {
        for (int dy = 0; dy < high; dy++) for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
            int reach = radius - 2 * dy;
            if (dx * dx + dz * dz > reach * reach) continue;
            level.setBlock(middle.offset(dx, dy, dz), Blocks.GRASS_BLOCK.defaultBlockState(), QUIET);
            level.setBlock(middle.offset(dx, dy - 1, dz), Blocks.DIRT.defaultBlockState(), QUIET);
        }
    }

    private static void hollow(ServerLevel level, BlockPos middle, int radius, int deep) {
        for (int dy = 1; dy <= deep; dy++) for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
            if (dx * dx + dz * dz > radius * radius) continue;
            var at = middle.offset(dx, -dy, dz);
            level.setBlock(at, Blocks.AIR.defaultBlockState(), QUIET);
            if (level.getBlockState(at.below()).is(Blocks.DIRT)) level.setBlock(at.below(), Blocks.GRASS_BLOCK.defaultBlockState(), QUIET);
        }
    }

    /** A big oak with five branches, as two of them stand on the plot of the ordinary lodge. @param boards of the wood that the house is made of */
    static void branchy(ServerLevel level, BlockPos foot, boolean boards) {
        while (!level.getBlockState(foot).isAir()) foot = foot.above();
        var wood = new ArrayList<BlockPos>();
        for (int y = 0; y < 9; y++) wood.add(foot.above(y));
        int[][] branches = {{1, 0, 4}, {-1, 0, 5}, {0, 1, 5}, {0, -1, 6}, {1, 1, 6}};
        for (int[] b : branches) for (int k = 1; k <= 3; k++) wood.add(foot.offset(b[0] * k, b[2] + (k + 1) / 2, b[1] * k));
        for (int[] b : new int[][]{{0, 0, 8}, {3, 0, 6}, {-3, 0, 7}, {0, 3, 7}, {0, -3, 8}, {3, 3, 8}})
            for (int dx = -2; dx <= 2; dx++) for (int dy = 0; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++) {
                int far = Math.abs(dx) + dy + Math.abs(dz);
                var at = foot.offset(b[0] + dx, b[2] + dy, b[1] + dz);
                if (far <= 3 && level.getBlockState(at).isAir())
                    level.setBlock(at, (boards ? Blocks.SPRUCE_LEAVES : Blocks.OAK_LEAVES).defaultBlockState().setValue(BlockStateProperties.DISTANCE, Math.max(1, far)), QUIET);
            }
        for (var log : wood) level.setBlock(log, (boards ? Blocks.SPRUCE_LOG : Blocks.OAK_LOG).defaultBlockState(), QUIET);
        level.setBlock(foot.below(), Blocks.DIRT.defaultBlockState(), QUIET);
    }

    static void oak(ServerLevel level, BlockPos foot, int trunk) {
        while (!level.getBlockState(foot).isAir()) foot = foot.above();
        for (int y = trunk - 2; y <= trunk + 1; y++) {
            int reach = y < trunk ? 2 : 1;
            for (int dx = -reach; dx <= reach; dx++) for (int dz = -reach; dz <= reach; dz++) {
                if (Math.abs(dx) == reach && Math.abs(dz) == reach && y != trunk - 2) continue;
                int far = Math.min(7, Math.max(1, Math.abs(dx) + Math.abs(dz) + Math.max(0, y - trunk + 1)));
                level.setBlock(foot.offset(dx, y, dz), Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, far), QUIET);
            }
        }
        for (int y = 0; y < trunk; y++) level.setBlock(foot.above(y), Blocks.OAK_LOG.defaultBlockState(), QUIET);
        if (level.getBlockState(foot.below()).is(Blocks.GRASS_BLOCK)) level.setBlock(foot.below(), Blocks.DIRT.defaultBlockState(), QUIET);
    }
}
