package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * How far a builder walks for each block it lays. Small houses on separate plots of one flat test world, every
 * material in the packs of the crew before play begins, so walking, climbing and choosing are all that is left to measure.
 * {@code wing10} is the west end of the big lodge with its lower walls standing and its doorways open: 86 open cells of upper wall under 242 of
 * roof, ten builders with two or three of the materials each. It shows whether the crew builds course by course.
 * {@code beam10} is the same wing with the beams on top of both long walls open from end to end. A beam over a post touches
 * nothing but the post, whose top gives an upright log: there is no click before its neighbor lies.
 * {@code aloft3} is the end of such a run: one builder with all the material stands in the gable, eight blocks up, with no
 * soil and no pillar. The soil is with the two below, and the top of the roof is open.
 * {@code -PlabCase=hut2,hall5} picks the houses, {@code -PlabCopies=3} builds each that many times,
 * {@code -PlabKit=split} gives every material to one builder only and {@code mixed} to three of them, {@code -PlabTicks=6000} is the budget of a house.
 */
public final class NearbyWorkProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int STAND = -51, BUDGET = Integer.getInteger("olympus.test.labTicks", 8000),
            COPIES = Integer.getInteger("olympus.test.labCopies", 3);
    private static final String ONLY = System.getProperty("olympus.test.labCase", "hut2,hall5"), KIT = System.getProperty("olympus.test.labKit", "share");

    private record House(Map<BlockPos, String> blocks) {}
    private record Order(String name, String house, int crew, int copy) {}

    private static final class Run {
        final Order order;
        final BlockPos origin;
        final List<Agent> crew;
        final Map<Agent, Integer> again = new HashMap<>();
        SchematicBuild build;
        int age = -80, failures;
        int[] tries;
        /** Misses by height: all, those at a cell without any block beside it, and those above an open lower course. */
        final Map<Integer, int[]> misses = new TreeMap<>();
        /** Worker-ticks by what the builder says it is doing. */
        final Map<String, Integer> doing = new HashMap<>();
        /** Pillars of the builders, and worker-ticks spent up on the house with no way down. */
        final Map<String, BlockPos> tops = new HashMap<>();
        final Set<String> aloft = new HashSet<>();
        int stranded;

        Run(Order order, BlockPos origin, List<Agent> crew) { this.order = order; this.origin = origin; this.crew = crew; }
    }

    private final ArrayDeque<Order> waiting = new ArrayDeque<>();
    private final List<Run> running = new ArrayList<>();
    private final ArrayDeque<Agent> free = new ArrayDeque<>();
    private final Map<String, House> houses = new HashMap<>();
    private final Map<String, SchematicPlan> plans = new HashMap<>();
    private final Map<String, List<int[]>> results = new TreeMap<>();
    private final List<String> unfinished = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private Tasks tasks;
    private int ticks, plots;
    private long began;

    @Override public int limit() { return 400_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("nearby-work.json"));
            for (int copy = 1; copy <= COPIES; copy++) for (var name : ONLY.split(",")) {
                String house = name.replaceAll("[0-9]+$", "");
                waiting.add(new Order(name, house, Integer.parseInt(name.substring(house.length())), copy));
            }
            began = System.nanoTime();
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (free.isEmpty() && running.isEmpty() && plots == 0) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 400));
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                free.add(new Agent(slot, slot));
            }
        }
        for (var it = waiting.iterator(); it.hasNext(); ) {
            var next = it.next();
            if (free.size() < next.crew) continue;
            it.remove();
            var crew = new ArrayList<Agent>();
            for (int i = 0; i < next.crew; i++) crew.add(free.removeFirst());
            running.add(new Run(next, new BlockPos(200 + 64 * plots++, STAND, 0), crew));
        }
        for (var it = running.iterator(); it.hasNext(); ) {
            var run = it.next();
            if (advance(server, server.overworld(), run)) continue;
            free.addAll(run.crew);
            it.remove();
        }
        if (!running.isEmpty() || !waiting.isEmpty()) return false;
        results.forEach((name, all) -> LOG.info("LAB_RESULT mean case={} kit={} runs={} ticks={} walk/block={} climb/block={} wait/block={} deferred={} scaffold={} noClick={}",
                name, KIT, all.size(), mean(all, 0), mean(all, 1), mean(all, 2), mean(all, 3), mean(all, 4), mean(all, 5), mean(all, 6)));
        LOG.info("LAB_RESULT unfinished={} seconds={}", unfinished, (System.nanoTime() - began) / 1_000_000_000L);
        check(Boolean.getBoolean("olympus.test.labReport") || unfinished.isEmpty(), "Houses left unfinished with every material in hand: " + unfinished);
        return true;
    }

    private static String mean(List<int[]> all, int i) {
        return String.format(Locale.ROOT, i == 0 || i > 3 ? "%.0f" : "%.2f", all.stream().mapToInt(r -> r[i]).average().orElse(0) / (i == 0 || i > 3 ? 1 : 100));
    }

    private boolean advance(MinecraftServer server, ServerLevel level, Run run) {
        run.age++;
        var house = houses.computeIfAbsent(run.order.house, NearbyWorkProbe::house);
        if (run.age == -79) {
            // Chunks first, then the bodies.
            for (int i = 0; i < run.crew.size(); i++) put(player(server, run.crew.get(i)), run.origin.offset(1 + 2 * i, 0, -5));
            return true;
        }
        if (run.age == -20) {
            var there = staged(run.order.house, house);
            // Twice, so that panes, stairs and chests take their shape from their neighbours.
            for (int pass = 0; pass < 2; pass++) for (var at : there.keySet()) {
                var pos = run.origin.offset(at);
                level.setBlock(pos, pass == 0 ? SchematicPlan.parse("minecraft:" + there.get(at), SharedConstants.getCurrentVersion().dataVersion().version(), Map.of())
                        : Block.updateFromNeighbourShapes(level.getBlockState(pos), level, pos), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
            var bill = new TreeMap<String, Integer>();
            house.blocks.forEach((at, id) -> { if (!there.containsKey(at) && !id.contains("half=upper")) bill.merge(item(id), 1, Integer::sum); });
            for (int i = 0; i < run.crew.size(); i++) {
                var p = player(server, run.crew.get(i));
                p.getInventory().clearContent();
                give(p, "iron_pickaxe", 1);
                give(p, "iron_shovel", 1);
                if (run.order.house.equals("aloft")) {
                    if (i > 0) give(p, "dirt", 24);
                    else {
                        put(p, run.origin.offset(2, 8, 6));
                        for (var line : bill.entrySet()) give(p, line.getKey(), line.getValue());
                    }
                } else if (!KIT.equals("mixed")) give(p, "dirt", 24);
                else if (i % 2 == 0) give(p, "dirt", 12);
                p.setHealth(p.getMaxHealth());
                p.getFoodData().setFoodLevel(20);
            }
            int next = 0;
            if (!run.order.house.equals("aloft")) for (var line : bill.entrySet()) {
                if (KIT.equals("split")) give(player(server, run.crew.get(next++ % run.crew.size())), line.getKey(), line.getValue() + 2);
                else if (KIT.equals("full")) for (var a : run.crew) give(player(server, a), line.getKey(), line.getValue());
                else if (KIT.equals("mixed")) for (int k = 0; k < 3; k++)
                    give(player(server, run.crew.get(next++ % run.crew.size())), line.getKey(), Math.ceilDiv(line.getValue(), 3) + 2);
                else for (var a : run.crew) give(player(server, a), line.getKey(), Math.ceilDiv(line.getValue(), run.crew.size()) + 2);
            }
            return true;
        }
        if (run.age < 0) return true;
        if (run.age == 0) {
            var plan = plans.computeIfAbsent(run.order.house, k -> analyze(k, house));
            run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, archive, recipes, receipt(plan, run, staged(run.order.house, house)));
            tasks.claims().reserveYard(run.build, run.build.area());
            for (var agent : run.crew) start(server, run, agent);
            return true;
        }
        for (var agent : run.crew) {
            var p = player(server, agent);
            check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
            if (run.again.getOrDefault(agent, -1) == run.age) {
                run.build.transfer(agent, agent);
                start(server, run, agent);
            }
        }
        misses(level, run);
        aloft(level, run);
        for (var action : run.build.actions()) run.doing.merge(action.replaceAll("^[^\\[]*", "").replaceAll("-?\\d+, -?\\d+, -?\\d+", "*"), 1, Integer::sum);
        boolean built = run.build.built();
        if (!built && run.age < BUDGET) return true;
        var s = run.build.stats();
        int paid = Math.max(1, s.paid());
        LOG.info("LAB_RESULT case={} kit={} copy={} built={} done={}/{} ticks={} paid={} walk/block={} {} failures={} open={}", run.order.name, KIT, run.order.copy,
                built, run.build.verified(), run.build.total(), s.ticks(), s.paid(), String.format(Locale.ROOT, "%.2f", s.spent(SiteStats.Use.WALK) / (double) paid),
                s.line(run.origin), run.failures, run.build.open(6));
        LOG.info("LAB_RESULT doing case={} copy={} {}", run.order.name, run.order.copy, run.doing.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(24).map(e -> e.getKey() + "=" + e.getValue()).toList());
        LOG.info("LAB_RESULT stranded case={} copy={} workerTicks={}", run.order.name, run.order.copy, run.stranded);
        LOG.info("LAB_RESULT case={} kit={} copy={} noClick={} cannotReach={} scaffold/block={} missesByHeight(all/noFace/early)={}", run.order.name, KIT, run.order.copy,
                s.deferrals("no reachable click"), s.deferrals("cannot reach"), String.format(Locale.ROOT, "%.2f", s.scaffoldUp() / (double) paid),
                run.misses.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()[0] + "/" + e.getValue()[1] + "/" + e.getValue()[2]).toList());
        if (!built) {
            unfinished.add(run.order.name + "#" + run.order.copy);
            LOG.info("LAB_RESULT stuck case={} copy={} actions={}", run.order.name, run.order.copy, run.build.actions());
        }
        results.computeIfAbsent(run.order.name, k -> new ArrayList<>()).add(new int[]{s.ticks(), 100 * s.spent(SiteStats.Use.WALK) / paid,
                100 * s.spent(SiteStats.Use.CLIMB) / paid, 100 * s.spent(SiteStats.Use.WAIT) / paid, s.deferrals(), s.scaffoldUp(), s.deferrals("no reachable click")});
        run.build.pause();
        for (var agent : run.crew) tasks.cancel(agent, player(server, agent));
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(24))) drop.discard();
        return false;
    }

    /** The builder's own count of misses for each cell, read each tick. Measuring only. */
    private static void misses(ServerLevel level, Run run) {
        int[] now;
        java.util.BitSet done;
        SchematicPlan plan;
        try {
            now = (int[]) look("tries", run.build);
            done = (java.util.BitSet) look("done", run.build);
            plan = (SchematicPlan) look("plan", run.build);
        } catch (ReflectiveOperationException gone) {
            throw new AssertionError(gone);
        }
        if (run.tries == null) run.tries = new int[now.length];
        for (int t = 0; t < now.length; t++) {
            boolean missed = now[t] > run.tries[t];
            run.tries[t] = now[t];
            if (!missed) continue;
            var target = plan.targets.get(t);
            var tally = run.misses.computeIfAbsent(target.y(), y -> new int[3]);
            tally[0]++;
            boolean faced = false;
            for (var side : Direction.values()) {
                var beside = run.origin.offset(target.x(), target.y(), target.z()).relative(side);
                faced |= !level.getBlockState(beside).getShape(level, beside).isEmpty();
            }
            if (!faced) tally[1]++;
            for (int o = done.nextClearBit(0); o < now.length; o = done.nextClearBit(o + 1))
                if (plan.targets.get(o).y() < target.y() && plan.stage[o] < SchematicOrder.CLOSING) { tally[2]++; break; }
        }
    }

    private static Object look(String name, SchematicBuild build) throws ReflectiveOperationException { return look(SchematicBuild.class, name, build); }

    private static Object look(Class<?> type, String name, Object owner) throws ReflectiveOperationException {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    /** Who gives up the own pillar while up on the house, and who stands there with no way down. Measuring only. */
    @SuppressWarnings("unchecked") private static void aloft(ServerLevel level, Run run) {
        try {
            var scaffold = (Set<BlockPos>) look("scaffold", run.build);
            var ground = SchematicBuild.class.getDeclaredMethod("ground");
            ground.setAccessible(true);
            var known = (SchematicRoute.Ground) ground.invoke(run.build);
            for (var member : (List<Object>) look("members", run.build)) {
                var p = (EntityPlayerMPFake) look(member.getClass(), "body", member);
                if (p == null) continue;
                String who = p.getScoreboardName();
                var top = (BlockPos) look(member.getClass(), "pillarTop", member);
                var before = top == null ? run.tops.remove(who) : run.tops.put(who, top);
                var feet = p.blockPosition();
                boolean up = p.onGround() && feet.getY() >= run.origin.getY() + 3 && !scaffold.contains(feet.below());
                if (up && before != null && top == null) LOG.info("LAB_TRACE gave up pillar who={} at={} top={} stands={} tick={} says={}", who,
                        feet.subtract(run.origin).toShortString(), before.subtract(run.origin).toShortString(), scaffold.contains(before.below()), run.age, look(member.getClass(), "reason", member));
                if (run.age % 20 != 0) continue;
                boolean stuck = up && top == null && SiteSteps.area(known, new SchematicRoute.Cell(feet.getX(), feet.getY(), feet.getZ()), p.getY(), false, 400)
                        .stream().noneMatch(c -> c.y() <= run.origin.getY() + 1);
                if (stuck) run.stranded += 20;
                if (stuck ? run.aloft.add(who) : run.aloft.remove(who)) LOG.info("LAB_TRACE {} who={} at={} tick={} soil={} hp={} says={}", stuck ? "stranded" : "down again", who,
                        feet.subtract(run.origin).toShortString(), run.age, p.getInventory().countItem(net.minecraft.world.item.Items.DIRT), p.getHealth(), look(member.getClass(), "reason", member));
            }
        } catch (ReflectiveOperationException gone) {
            throw new AssertionError(gone);
        }
    }

    /** With part of the house standing the crew has the receipts of a restarted order, as on the live server. */
    private static SchematicArchive.Site receipt(SchematicPlan plan, Run run, Map<BlockPos, String> there) {
        if (there.isEmpty()) return null;
        var done = new java.util.BitSet();
        for (int t = 0; t < plan.targets.size(); t++) {
            var target = plan.targets.get(t);
            if (there.containsKey(new BlockPos(target.x(), target.y(), target.z()))) done.set(t);
        }
        return new SchematicArchive.Site(plan.fingerprint, plan.name, run.origin.getX(), run.origin.getY(), run.origin.getZ(), plan.width(),
                plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(done), List.of(), false, true);
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, player(server, agent), UUID.randomUUID(), run.build.member(agent), result -> {
            run.build.finished(result);
            if (result.status().equals("succeeded") || run.build.built() || !run.build.active()) return;
            run.failures++;
            run.again.put(agent, run.age + 60);
        });
    }

    // ---- Houses ----

    private static House house(String name) {
        return switch (name) {
            case "hut" -> hut(7, 7, 2);
            case "hall" -> hall();
            case "cottage", "last" -> cottage();
            case "row" -> row();
            case "wing", "beam", "aloft" -> lodge();
            default -> throw new IllegalArgumentException("No such house " + name);
        };
    }

    /** What stands before the crew comes. */
    private static Map<BlockPos, String> staged(String name, House house) {
        var there = new LinkedHashMap<BlockPos, String>();
        if (name.equals("wing")) house.blocks.forEach((at, id) -> { if ((at.getX() > 10 || at.getY() < 4) && !id.contains("_door")) there.put(at, id); });
        if (name.equals("beam")) house.blocks.forEach((at, id) -> {
            boolean beam = at.getY() == 7 && (at.getZ() == 1 || at.getZ() == 12);
            if ((at.getX() > 10 && !beam || at.getY() < 4) && !id.contains("_door")) there.put(at, id);
        });
        if (name.equals("aloft")) house.blocks.forEach((at, id) -> {
            if ((at.getX() > 10 || at.getY() < 10 || at.getY() == 10 && at.getZ() != 3) && !id.contains("_door")) there.put(at, id);
        });
        if (name.equals("last")) house.blocks.forEach((at, id) -> {
            // The live order stopped at 130 of 142: both end strips of the ridge were open.
            if (at.getY() < 5 || at.getZ() > 1 && at.getZ() < 5) there.put(at, id);
        });
        return there;
    }

    /** Floor, walls with a doorway to the north, flat roof: 144 boards. */
    private static House hut(int w, int l, int high) {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) for (int y = 0; y <= high + 1; y++) {
            boolean wall = x == 0 || z == 0 || x == w - 1 || z == l - 1;
            if (y == 0 || y == high + 1 || wall && !(x == w / 2 && z == 0 && y <= 2)) b.put(new BlockPos(x, y, z), "oak_planks");
        }
        return new House(b);
    }

    /** 13 by 9: a floor, log posts, plank walls with windows, a slab roof. 298 blocks of four materials. */
    private static House hall() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 13; x++) for (int z = 0; z < 9; z++) {
            b.put(new BlockPos(x, 0, z), "stone_bricks");
            boolean ends = x == 0 || x == 12, sides = z == 0 || z == 8;
            if (ends || sides) for (int y = 1; y <= 3; y++) {
                if (x == 6 && z == 0 && y <= 2) continue;
                boolean post = ends && sides || sides && x % 4 == 0 || ends && z == 4;
                boolean window = y == 2 && !post && (sides ? x % 2 == 0 : z % 2 == 0);
                b.put(new BlockPos(x, y, z), post ? "spruce_log[axis=y]" : window ? "glass" : "spruce_planks");
            }
            b.put(new BlockPos(x, 4, z), "spruce_planks");
        }
        return new House(b);
    }

    /** The small order of the live server, layer by layer. */
    private static House cottage() {
        String[][] layers = {
                {"LSSSSSL", ".SSSSS.", ".SPPPS.", ".SPPPS.", ".SPPPS.", ".SSSSS.", "......."},
                {"L.....L", ".LS.SL.", ".SP..S.", ".S..PS.", ".SC.PS.", ".LSSSL.", "......."},
                {"L.....L", ".LS.SL.", ".S...S.", ".......", ".S...S.", ".LS.SL.", "......."},
                {"PPPPPPP", "PLSPSLP", "PS...SP", "PS...SP", "PS...SP", "PLSSSLP", "P.....P"},
                {".S...S.", ".SS.SS.", ".S...S.", ".S...S.", ".S...S.", ".SSSSS.", ".S...S."},
                {"..SSS..", "..SSS..", "..SSS..", "..SSS..", "..SSS..", "..SSS..", "..SSS.."}};
        var b = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < layers.length; y++) for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) switch (layers[y][z].charAt(x)) {
            case 'L' -> b.put(new BlockPos(x, y, z), "spruce_log[axis=y]");
            case 'S' -> b.put(new BlockPos(x, y, z), "sandstone");
            case 'P' -> b.put(new BlockPos(x, y, z), "spruce_planks");
            case 'C' -> b.put(new BlockPos(x, y, z), "crafting_table");
            default -> { }
        }
        return new House(b);
    }

    /** The big order of the live server as a01 drew it: 1,240 cells, a pitched roof that hangs over on every side. */
    private static House lodge() {
        var b = new LinkedHashMap<BlockPos, String>();
        TwinPlans.lodge().blocks().forEach((at, id) -> b.put(at, id.replaceFirst("^minecraft:", "")));
        return new House(b);
    }

    /** A long garden wall, two high, that starts at both ends. */
    private static House row() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 30; x++) for (int y = 0; y < 2; y++) b.put(new BlockPos(x, y, 0), "cobblestone");
        return new House(b);
    }

    private SchematicPlan analyze(String name, House house) {
        int w = 1 + house.blocks.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow();
        int h = 1 + house.blocks.keySet().stream().mapToInt(BlockPos::getY).max().orElseThrow();
        int l = 1 + house.blocks.keySet().stream().mapToInt(BlockPos::getZ).max().orElseThrow();
        var palette = new ArrayList<>(List.of("minecraft:air"));
        new LinkedHashSet<>(house.blocks.values()).forEach(id -> palette.add("minecraft:" + id));
        var cells = new short[w * h * l];
        Arrays.fill(cells, (short) 0);
        house.blocks.forEach((at, id) -> cells[(at.getY() * l + at.getZ()) * w + at.getX()] = (short) palette.indexOf("minecraft:" + id));
        var model = new SchematicFile.Model("schem", w, h, l, palette, cells, house.blocks.size(), 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("nearby-" + name, model, recipes, Map.of());
    }

    private static String item(String state) { return state.replaceAll("\\[.*", ""); }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
        for (int left = count; left > 0; ) {
            var stack = new ItemStack(item, Math.min(left, new ItemStack(item).getMaxStackSize()));
            left -= stack.getCount();
            check(p.getInventory().add(stack), "Cannot carry " + id);
        }
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
