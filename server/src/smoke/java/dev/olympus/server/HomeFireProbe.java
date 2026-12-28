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
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Four come home from the rock with 226 stones between them and no wood, and the wall waits for bricks. At a lodge of the 25th three of them
 * turned round at once for six logs each, 861 to 1,332 ticks with the stones in the pack, and 264 stones lay at the site beside four
 * furnaces for 1,500 ticks. Four mates are at home without a pickaxe. In the case {@code boards} they have forty boards each, in {@code bare}
 * seven, and the next trees stand sixty blocks away. In {@code nobench} each of the four has a furnace and coal for it but no bench for a
 * second one, and the mates have three boards each. The house takes 128 bricks and 64 boards. {@code hearth} is {@code boards} with two
 * furnaces in the plan of the house itself. At a lodge like that one builder made the last two of their kind, and the others with stones waited for it.
 * In {@code second} two of the four come {@link #WAVE} ticks later, when some bricks are done and the rest still burns. {@code laid} are the ticks from
 * then on until less than eight of their stones are left in the pack.
 * Counts the ticks until 32, 64 and all 128 stones are out of the fire, what the crew spends on the way to trees and at them, how much of
 * that with eight or more stones in the pack, and how long finished stones lie in a furnace with nobody of the crew at the site. Then for
 * the one who is there alone: the ticks beside a load, and how many of them without a step or a stroke. And the longest time that a finished
 * load, or any finished piece, waited in a furnace while somebody was at the site.
 * {@code fires} are the ticks at which one, four and eight furnaces burnt at once, {@code far} is the farthest one from the plot in blocks.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class HomeFireProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "boards;bare;nobench").split(";"));
    private static final int WIDTH = 16, LENGTH = 12, BOARDS = 4, BUDGET = 12000, GROVE = 60, TREES = 16;
    private static final int[] STONES = {64, 55, 52, 55}, OUT = {32, 64, 128}, FIRES = {1, 4, 8};
    /** A walk round, a load of eight and the way to it, with a trip to the trees on top where there is no wood. */
    private static final int SOON = 2600, LATER = 3800;
    /** Blocks round the plot that count as at the site, and ticks for which finished stones may lie there alone. */
    private static final int YARD = 24, ALONE = 400, LIES = 200;
    private static final int LOOK = 5;
    /** When the second load comes home, and the longest that it may stay in the pack. Three visits to furnaces or a new one. */
    private static final int WAVE = 1200, LAID = 500;

    private final List<Agent> crew = java.util.stream.Stream.of("Atlas", "Hermes", "Ares", "Apollo", "Iris", "Hades", "Demeter", "Orion").map(name -> new Agent(name, name)).toList();
    private final List<String> late = new ArrayList<>();
    private final int[] out = new int[OUT.length], fires = new int[FIRES.length], again = new int[8], laid = new int[2];
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, age, turn, settle, wood, carried, alone, kept, stood, load, piece, far, failures;
    /** For each furnace since when a finished load and since when any finished piece lies in it with somebody at the site. */
    private final Map<BlockPos, int[]> lain = new java.util.HashMap<>();
    private final Vec3[] last = new Vec3[8];

    @Override public int limit() { return CASES.size() * (BUDGET + 200) + 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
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
            build = new SchematicBuild(floor(recipes, CASES.get(turn).equals("hearth")), origin(), crew, tasks, new SchematicArchive(Path.of("home-fire-" + turn + ".json")), recipes, null);
            // Somebody waits for the house, as for every ordered one. Without this nobody shares out the ground or takes wood along.
            build.awaited = true;
            tasks.claims().reserveYard(build, build.area());
            age = wood = carried = alone = kept = stood = load = piece = far = failures = 0;
            lain.clear();
            java.util.Arrays.fill(out, 0);
            java.util.Arrays.fill(fires, 0);
            java.util.Arrays.fill(again, 0);
            java.util.Arrays.fill(laid, 0);
            for (int i = 0; i < crew.size(); i++) if (!second(i)) start(server, i);
            return false;
        }
        age++;
        for (int i = 0; i < crew.size(); i++) {
            var agent = crew.get(i);
            player(server, agent).getFoodData().setFoodLevel(20);
            String state = tasks.state(agent);
            if (state.contains("_log") || state.contains("grove")) {
                wood++;
                if (player(server, agent).getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE) >= 8) carried++;
            }
            if (second(i) && age == WAVE) start(server, i);
            if (second(i) && age > WAVE && laid[i - 2] == 0 && player(server, agent).getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE) < 8) laid[i - 2] = age - WAVE;
            if (again[i] == age) {
                build.transfer(agent, agent);
                start(server, i);
            }
        }
        boolean over = build.built() || age >= BUDGET;
        watch(server);
        if (age % 20 == 0 || over) {
            int burnt = burnt(server.overworld());
            for (int i = 0; i < OUT.length; i++) if (out[i] == 0 && burnt >= OUT[i]) out[i] = age;
        }
        if (age % 400 == 0) LOG.info("LAB_PROGRESS case={} age={} done={}/{} out={} wood={} {}", CASES.get(turn), age, build.verified(), build.total(), burnt(server.overworld()), wood, crew.stream().map(tasks::state).toList());
        if (!over) return false;
        LOG.info("LAB_RESULT home-fire case={} laid={} fires={} far={} half={} row={} stone={} wood={} withStones={} alone={} kept={} stood={} load={} piece={} built={} age={} done={}/{} restarts={}", CASES.get(turn), java.util.Arrays.toString(laid), java.util.Arrays.toString(fires), far, out[0], out[1], out[2], wood, carried, alone, kept, stood, load, piece, build.built(), age,
                build.verified(), build.total(), failures);
        if (out[1] == 0 || out[1] > (List.of("boards", "hearth", "second").contains(CASES.get(turn)) ? SOON : LATER)) late.add(CASES.get(turn) + " " + out[1]);
        if (CASES.get(turn).equals("second")) for (int ticks : laid) if (ticks == 0 || ticks > LAID) late.add("the second load stayed in the pack for " + ticks);
        if (alone > ALONE) late.add(CASES.get(turn) + " with stones alone for " + alone);
        if (5 * stood > kept) late.add(CASES.get(turn) + " one stood idle " + stood + " of " + kept);
        if (load > LIES) late.add(CASES.get(turn) + " a finished load lay for " + load);
        for (var agent : crew) tasks.cancel(agent, player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        settle = 0;
        if (++turn < CASES.size()) return false;
        if (!REPORT && !late.isEmpty()) throw new AssertionError("Home fire: the sixty-fourth stone too late, or nobody there for the stones " + late);
        return true;
    }

    /** Comes home with the second load. */
    private boolean second(int i) { return CASES.get(turn).equals("second") && (i == 2 || i == 3); }

    /** Blocks between a builder and the plot. */
    private int away(EntityPlayerMPFake p) { return away(p.blockPosition()); }

    private int away(BlockPos at) {
        int x = at.getX() - origin().getX(), z = at.getZ() - origin().getZ();
        return Math.max(Math.max(-x, x - WIDTH + 1), Math.max(-z, z - LENGTH + 1));
    }

    /** Who is there for the furnaces, and what lies in them meanwhile. */
    private void watch(MinecraftServer server) {
        var there = new ArrayList<EntityPlayerMPFake>();
        boolean idle = false;
        for (int i = 0; i < crew.size(); i++) {
            var p = player(server, crew.get(i));
            boolean still = p.position().equals(last[i]) && !p.isSwinging() && p.containerMenu == p.inventoryMenu;
            last[i] = p.position();
            if (away(p) > YARD) continue;
            there.add(p);
            idle = still;
        }
        if (age % LOOK != 0) return;
        boolean lies = false, busy = false;
        var ovens = ovens(server.overworld());
        long lit = ovens.stream().filter(oven -> oven.getBlockState().getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT)).count();
        for (int i = 0; i < FIRES.length; i++) if (fires[i] == 0 && lit >= FIRES[i]) fires[i] = age;
        for (var oven : ovens) far = Math.max(far, away(oven.getBlockPos()));
        for (var oven : ovens) {
            boolean done = !oven.getItem(2).isEmpty(), raw = !oven.getItem(0).isEmpty();
            lies |= done;
            busy |= done || raw;
            var since = lain.computeIfAbsent(oven.getBlockPos(), at -> new int[2]);
            since[0] = done && !raw && !there.isEmpty() ? since[0] + LOOK : 0;
            since[1] = done && !there.isEmpty() ? since[1] + LOOK : 0;
            load = Math.max(load, since[0]);
            piece = Math.max(piece, since[1]);
        }
        if (there.isEmpty() && lies) alone += LOOK;
        if (there.size() == 1 && busy) {
            kept += LOOK;
            if (idle) stood += LOOK;
        }
    }

    private List<FurnaceBlockEntity> ovens(ServerLevel level) {
        var found = new ArrayList<FurnaceBlockEntity>();
        for (int x = origin().getX() - YARD >> 4; x <= origin().getX() + WIDTH + YARD >> 4; x++) for (int z = origin().getZ() - YARD >> 4; z <= origin().getZ() + LENGTH + YARD >> 4; z++)
            for (var entity : level.getChunk(x, z).getBlockEntities().values()) if (entity instanceof FurnaceBlockEntity oven) found.add(oven);
        return found;
    }

    private void start(MinecraftServer server, int i) {
        var agent = crew.get(i);
        var site = build;
        tasks.start(agent, player(server, agent), UUID.randomUUID(), site.member(agent), result -> {
            site.finished(result);
            if (site != build || result.status().equals("succeeded") || site.built() || !site.active()) return;
            failures++;
            again[i] = age + 60;
        });
    }

    private BlockPos origin() { return new BlockPos(40 + 120 * turn, -51, 40); }

    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        SiteStage.forget(tasks);
        for (int i = 0; i < crew.size(); i++) {
            var p = player(server, crew.get(i));
            p.getInventory().clearContent();
            boolean digger = i < STONES.length;
            // The four are just back, and the others stand about at the plot.
            put(p, digger ? origin().offset(-14 - 2 * i, 0, 3) : origin().offset(-3, 0, 2 * (i - STONES.length)));
            if (digger) {
                give(p, "cobblestone", STONES[i]);
                give(p, "stone_pickaxe", 1);
                // A bench each. How a crew comes by one is told elsewhere.
                boolean bench = !CASES.get(turn).equals("nobench");
                give(p, bench ? "crafting_table" : "furnace", 1);
                if (!bench) give(p, "coal", 8);
            } else give(p, "oak_planks", List.of("boards", "hearth", "second").contains(CASES.get(turn)) ? 40 : CASES.get(turn).equals("bare") ? 7 : 3);
        }
        for (int tree = 0; tree < TREES; tree++) tree(server.overworld(), origin().offset(5 * (tree % 4) - 4, 0, -GROVE - 5 * (tree / 4)));
    }

    /** Five logs with a crown, as they grow. */
    private static void tree(ServerLevel level, BlockPos foot) {
        level.getChunk(foot.getX() >> 4, foot.getZ() >> 4);
        level.setBlockAndUpdate(foot.below(), Blocks.DIRT.defaultBlockState());
        for (int y = 0; y < 5; y++) level.setBlockAndUpdate(foot.above(y), Blocks.OAK_LOG.defaultBlockState());
        for (int y = 3; y <= 5; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (level.getBlockState(foot.offset(x, y, z)).isAir())
            level.setBlockAndUpdate(foot.offset(x, y, z), Blocks.OAK_LEAVES.defaultBlockState());
    }

    /** Stones that are out of the fire: in a pack, as bricks, or in the floor. */
    private int burnt(ServerLevel level) {
        int n = 0;
        for (var agent : crew) for (var stack : player(level.getServer(), agent).getInventory())
            if (stack.is(net.minecraft.world.item.Items.STONE) || stack.is(net.minecraft.world.item.Items.STONE_BRICKS)) n += stack.getCount();
        for (var at : BlockPos.betweenClosed(origin(), origin().offset(WIDTH - 1, 0, LENGTH - 1))) if (level.getBlockState(at).is(Blocks.STONE_BRICKS)) n++;
        return n;
    }

    /** Eight rows of bricks and four of boards, with two furnaces in the last one if the house has a hearth. */
    private static SchematicPlan floor(List<SchematicMaterials.Recipe> recipes, boolean hearth) {
        var cells = new short[WIDTH * LENGTH];
        for (int i = 0; i < cells.length; i++) cells[i] = (short) (i / WIDTH < LENGTH - BOARDS ? 1 : 2);
        if (hearth) cells[cells.length - 3] = cells[cells.length - 5] = 3;
        var model = new SchematicFile.Model("schem", WIDTH, 1, LENGTH, List.of("minecraft:air", "minecraft:stone_bricks", "minecraft:oak_planks", "minecraft:furnace"),
                cells, cells.length, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("home-fire", model, recipes, Map.of());
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) { return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id()); }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        if (!p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count))) throw new AssertionError("Home fire: cannot carry " + id);
    }
}
