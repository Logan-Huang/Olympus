package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.phys.AABB;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * How fast one builder is with everything in the pack, on real houses with walls, windows, a roof and an inside: the 142-block
 * cottage and a 12 x 14 lodge cut from the big one. Every house has its own plot, so several are measured at once.
 * {@code -PlabCase=cottage1,lodge4s} picks house, builders and snow ({@code s}), {@code -PlabCopies} repeats each,
 * {@code -PlabTicks} is the budget of a house. Every builder has the whole bill, sixty-four earth and tools.
 * <p>
 * What a practised player needs for the same job, by hand: a block every four ticks while the key is held in a row, five
 * ticks to swing the view to the next row, two for the hotbar, five a cell on foot and eleven for each cell of a pillar.
 * {@link #human} adds that up for a drawing, with a stop for every ten blocks and a pillar for every four cells of roof edge.
 */
public final class PaceProbe implements SiteLab {
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 16_000), COPIES = Integer.getInteger("olympus.test.labCopies", 3);
    private static final String ONLY = System.getProperty("olympus.test.labCase", "cottage1,cottage4,lodge1,lodge4,cottage1s,cottage4s,lodge1s,lodge4s");
    private enum Phase { FLOOR, WALLS, OPENINGS, INSIDE, ROOF, CLEANUP }

    private record Order(String name, String house, int crew, boolean snow, int copy) {}

    private static final class Run {
        final Order order;
        final BlockPos origin;
        final List<Agent> crew;
        final Map<Agent, Integer> again = new HashMap<>();
        final Map<String, Integer> doing = new HashMap<>();
        final int[] ticks = new int[Phase.values().length], blocks = new int[ticks.length];
        /** Ticks from one block to the next, for a builder alone: 1, 2-3, 4-5, 6-10, 11-20, 21-40, more. */
        final int[] pauses = new int[7];
        Map<BlockPos, net.minecraft.world.level.block.state.BlockState> before;
        BitSet seen = new BitSet();
        SchematicBuild build;
        int age = -80, failures, last, laid = -1;

        Run(Order order, BlockPos origin, List<Agent> crew) { this.order = order; this.origin = origin; this.crew = crew; }
    }

    /** One line a tick for every builder of the first copy. */
    private static final boolean TRACE = Boolean.getBoolean("olympus.test.labTrace");

    private final ArrayDeque<Order> waiting = new ArrayDeque<>();
    private final List<Run> running = new ArrayList<>();
    private final ArrayDeque<Agent> free = new ArrayDeque<>();
    private final Map<String, SchematicPlan> plans = new HashMap<>();
    private final Map<String, List<double[]>> results = new TreeMap<>();
    private final List<String> unfinished = new ArrayList<>(), lying = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private Tasks tasks;
    private int ticks, plots, busy;
    private long spent;

    @Override public int limit() { return 400_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("pace.json"));
            for (int copy = 1; copy <= COPIES; copy++) for (var name : ONLY.split(",")) {
                boolean snow = name.endsWith("s");
                var plain = snow ? name.substring(0, name.length() - 1) : name;
                var house = plain.replaceAll("[0-9]+$", "");
                waiting.add(new Order(name, house, Integer.parseInt(plain.substring(house.length())), snow, copy));
            }
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (free.isEmpty() && running.isEmpty() && plots == 0) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 400));
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                free.add(new Agent(slot, slot));
            }
        }
        if (!running.isEmpty()) {
            var times = server.getTickTimesNanos();
            spent += times[Math.floorMod(server.getTickCount() - 1, times.length)];
            busy++;
        }
        for (var it = waiting.iterator(); it.hasNext(); ) {
            var next = it.next();
            if (free.size() < next.crew) continue;
            it.remove();
            var crew = new ArrayList<Agent>();
            for (int i = 0; i < next.crew; i++) crew.add(free.removeFirst());
            running.add(new Run(next, new BlockPos(200 + 64 * plots++, SiteStage.FLOOR, 0), crew));
        }
        for (var it = running.iterator(); it.hasNext(); ) {
            var run = it.next();
            if (advance(server, server.overworld(), run)) continue;
            free.addAll(run.crew);
            it.remove();
        }
        if (!running.isEmpty() || !waiting.isEmpty()) return false;
        results.forEach((name, all) -> {
            int blocks = targets(plans.get(name.replaceAll("[0-9]+s?$", ""))), human = human(house(name.replaceAll("[0-9]+s?$", "")));
            double mean = all.stream().mapToDouble(r -> r[0]).average().orElse(0), crew = Integer.parseInt(name.replaceAll("[^0-9]", ""));
            Olympus.LOG.info("LAB_RESULT mean case={} runs={} blocksPer1000={} all={} secondsPerBlock={} humanPer1000={} finishTicks={}", name, all.size(),
                    text(mean), all.stream().map(r -> text(r[0])).toList(), text(50 / mean), text(crew * 1000.0 * blocks / human), all.stream().map(r -> (int) r[1]).toList());
        });
        Olympus.LOG.info("LAB_RESULT unfinished={} mspt={}", unfinished, String.format(Locale.ROOT, "%.2f", spent / 1e6 / Math.max(1, busy)));
        SiteStage.check(lying.isEmpty(), "Called built with blocks left lying about: " + lying);
        SiteStage.check(Boolean.getBoolean("olympus.test.labReport") || unfinished.isEmpty(), "Left unfinished with everything in hand: " + unfinished);
        return true;
    }

    private static String text(double value) { return String.format(Locale.ROOT, value < 10 ? "%.2f" : "%.0f", value); }
    private static int targets(SchematicPlan plan) { return plan.targets.size(); }

    private boolean advance(MinecraftServer server, ServerLevel level, Run run) {
        run.age++;
        var spec = house(run.order.house);
        if (run.age == -79) {
            // Chunks first, then the bodies.
            for (int x = -16; x <= 32; x += 8) for (int z = -16; z <= 32; z += 8) level.getChunkAt(run.origin.offset(x, 0, z));
            for (int i = 0; i < run.crew.size(); i++) SiteStage.put(player(server, run, i), run.origin.offset(2 + 2 * i, 0, -5));
            return true;
        }
        if (run.age == -20) {
            if (run.order.snow) snow(level, run.origin, spec, run.order.copy);
            for (int i = 0; i < run.crew.size(); i++) {
                var pack = new LinkedHashMap<String, Integer>(Map.of("iron_pickaxe", 1, "iron_shovel", 1, "iron_axe", 1, "dirt", 64));
                pack.putAll(TwinPlans.bill(spec));
                SiteStage.kit(player(server, run, i), pack);
            }
            run.before = new HashMap<>();
            for (var at : BlockPos.betweenClosed(run.origin.offset(-6, 0, -6), run.origin.offset(spec.w() + 5, spec.h() + 3, spec.l() + 5)))
                if (!level.getBlockState(at).isAir()) run.before.put(at.immutable(), level.getBlockState(at));
            return true;
        }
        if (run.age < 0) return true;
        if (run.age == 0) {
            var plan = plans.computeIfAbsent(run.order.house, k -> SiteStage.plan(server, spec));
            run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, archive, recipes, null);
            tasks.claims().reserveYard(run.build, run.build.area());
            for (var agent : run.crew) start(server, run, agent);
            return true;
        }
        for (int i = 0; i < run.crew.size(); i++) {
            var p = player(server, run, i);
            SiteStage.check(p != null && p.isAlive(), "Lost " + run.crew.get(i).alias());
            p.getFoodData().setFoodLevel(20);
            if (run.again.getOrDefault(run.crew.get(i), -1) == run.age) {
                run.build.transfer(run.crew.get(i), run.crew.get(i));
                start(server, run, run.crew.get(i));
            }
        }
        count(run, plans.get(run.order.house), spec);
        if (TRACE && run.order.copy == 1) for (int i = 0; i < run.crew.size(); i++) {
            var p = player(server, run, i);
            var at = p.position().subtract(net.minecraft.world.phys.Vec3.atLowerCornerOf(run.origin));
            Olympus.LOG.info("LAB_TRACE case={} age={} bot={} at={} speed={} ground={} laid={} {}", run.order.name, run.age, i,
                    String.format(Locale.ROOT, "%.2f,%.2f,%.2f", at.x, at.y, at.z), String.format(Locale.ROOT, "%.3f", p.getDeltaMovement().horizontalDistance()),
                    p.onGround(), run.build.verified(), run.build.actions().get(i).replaceAll("^[^\\[]*", ""));
        }
        for (var action : run.build.actions()) run.doing.merge(action.replaceAll("^[^\\[]*", "").replaceAll("-?\\d+, -?\\d+, -?\\d+", "*"), 1, Integer::sum);
        boolean built = run.build.built();
        if (!built && run.age < BUDGET) return true;
        report(level, run, spec, built);
        run.build.pause();
        for (int i = 0; i < run.crew.size(); i++) tasks.cancel(run.crew.get(i), player(server, run, i));
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(30))) drop.discard();
        return false;
    }

    /** The time since the last block belongs to the block that ends it. What comes after the last one is cleanup. */
    private static void count(Run run, SchematicPlan plan, SchematicProbe.Spec spec) {
        var done = done(run.build);
        for (int t = done.nextSetBit(0); t >= 0; t = done.nextSetBit(t + 1)) if (!run.seen.get(t)) {
            int phase = phase(plan.targets.get(t), spec).ordinal(), pause = run.age - run.last;
            run.blocks[phase]++;
            run.ticks[phase] += pause;
            run.pauses[pause <= 1 ? 0 : pause <= 3 ? 1 : pause <= 5 ? 2 : pause <= 10 ? 3 : pause <= 20 ? 4 : pause <= 40 ? 5 : 6]++;
            run.last = run.age;
        }
        run.seen = (BitSet) done.clone();
        if (run.laid < 0 && done.cardinality() == plan.targets.size()) run.laid = run.age;
    }

    private static Phase phase(SchematicPlan.Target t, SchematicProbe.Spec spec) {
        int eaves = spec.h() > 8 ? 7 : 4;
        if (t.y() == 0) return Phase.FLOOR;
        if (t.y() >= eaves) return Phase.ROOF;
        if (t.item().equals("glass") || t.item().endsWith("_door")) return Phase.OPENINGS;
        return t.item().equals("crafting_table") || t.item().equals("furnace") ? Phase.INSIDE : Phase.WALLS;
    }

    private void report(ServerLevel level, Run run, SchematicProbe.Spec spec, boolean built) {
        var s = run.build.stats();
        int placed = run.build.verified();
        run.ticks[Phase.CLEANUP.ordinal()] = run.age - run.last;
        run.blocks[Phase.CLEANUP.ordinal()] = Math.max(1, s.scaffoldDown());
        var phases = new ArrayList<String>();
        for (var phase : Phase.values()) phases.add(phase.name().toLowerCase(Locale.ROOT) + "=" + run.blocks[phase.ordinal()] + "b/" + run.ticks[phase.ordinal()] + "t/"
                + text(run.ticks[phase.ordinal()] / (double) Math.max(1, run.blocks[phase.ordinal()])));
        double pace = 1000.0 * placed / Math.max(1, run.age);
        Olympus.LOG.info("LAB_RESULT case={} copy={} built={} done={}/{} ticks={} laidAt={} per1000={} human={} phases={} pauses={} failures={}", run.order.name, run.order.copy, built, placed,
                run.build.total(), run.age, run.laid, text(pace), human(spec), phases, java.util.Arrays.toString(run.pauses), run.failures);
        Olympus.LOG.info("LAB_SPLIT case={} copy={} {}", run.order.name, run.order.copy, s.line(run.origin));
        Olympus.LOG.info("LAB_DOING case={} copy={} {}", run.order.name, run.order.copy, run.doing.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(16).map(e -> e.getKey() + "=" + e.getValue()).toList());
        var left = new ArrayList<String>();
        for (var at : BlockPos.betweenClosed(run.origin.offset(-6, 0, -6), run.origin.offset(spec.w() + 5, spec.h() + 3, spec.l() + 5))) {
            var state = level.getBlockState(at);
            var was = run.before.get(at);
            if (state.isAir() || state.is(Blocks.SNOW) || spec.blocks().containsKey(at.subtract(run.origin)) || was != null && was.is(state.getBlock())) continue;
            left.add(at.subtract(run.origin).toShortString().replace(" ", "") + "=" + TwinPlans.id(net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(state)));
        }
        // The other houses go on. The scene fails when all of them have been measured.
        if (built && !left.isEmpty()) lying.add(run.order.name + "#" + run.order.copy + left);
        if (!built) {
            unfinished.add(run.order.name + "#" + run.order.copy);
            Olympus.LOG.info("LAB_STUCK case={} copy={} open={} left={} actions={}", run.order.name, run.order.copy, run.build.open(12), left, run.build.actions());
        }
        results.computeIfAbsent(run.order.name, k -> new ArrayList<>()).add(new double[]{pace, run.age});
    }

    private static BitSet done(SchematicBuild build) {
        try {
            var field = SchematicBuild.class.getDeclaredField("done");
            field.setAccessible(true);
            return (BitSet) field.get(build);
        } catch (ReflectiveOperationException gone) {
            throw new AssertionError(gone);
        }
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), run.build.member(agent), result -> {
            run.build.finished(result);
            if (result.status().equals("succeeded") || run.build.built() || !run.build.active()) return;
            run.failures++;
            run.again.put(agent, run.age + 60);
        });
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Run run, int i) { return SiteStage.player(server, run.crew.get(i)); }

    /** One and two layers on six of ten open places. */
    private static void snow(ServerLevel level, BlockPos origin, SchematicProbe.Spec spec, int seed) {
        var random = new java.util.Random(seed * 17L + 3);
        for (int x = -10; x < spec.w() + 10; x++) for (int z = -10; z < spec.l() + 10; z++) {
            double chance = random.nextDouble();
            var at = origin.offset(x, 0, z);
            if (chance <= 0.6 && level.getBlockState(at).isAir())
                level.setBlock(at, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, chance < 0.2 ? 2 : 1), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    // ---- Houses ----

    private static final Map<String, SchematicProbe.Spec> HOUSES = new HashMap<>();

    private static SchematicProbe.Spec house(String name) {
        return HOUSES.computeIfAbsent(name, k -> switch (k) {
            case "cottage" -> TwinPlans.cottage();
            case "lodge" -> lodge();
            default -> throw new IllegalArgumentException("No such house " + k);
        });
    }

    /** The west end of the lodge and its mirror image: 12 x 14, two gables, a pitched roof that hangs over, a door in the west. */
    private static SchematicProbe.Spec lodge() {
        var b = new LinkedHashMap<BlockPos, String>();
        TwinPlans.lodge().blocks().forEach((at, id) -> {
            if (at.getX() > 5) return;
            b.put(at, id);
            b.put(new BlockPos(11 - at.getX(), at.getY(), at.getZ()), id);
        });
        // Not at the back, where the workshop stands before the wall and would shut the builders in.
        for (int y = 1; y <= 2; y++) b.put(new BlockPos(2, y, 6), "minecraft:spruce_door[facing=east,half=" + (y == 1 ? "lower" : "upper") + ",hinge=left,open=false,powered=false]");
        return new SchematicProbe.Spec("Pace-lodge", 12, 13, 14, b);
    }

    /** Ticks a practised player needs with the whole bill in the hotbar and a few looks at the drawing. See the class comment. */
    private static int human(SchematicProbe.Spec spec) {
        int blocks = 0, swaps = 0, high = 0;
        String last = "";
        for (int y = 0; y < spec.h(); y++) for (int z = 0; z < spec.l(); z++) for (int x = 0; x < spec.w(); x++) {
            var id = spec.blocks().get(new BlockPos(x, y, z));
            if (id == null || !TwinPlans.target(id)) continue;
            blocks++;
            if (!TwinPlans.id(id).equals(last)) swaps++;
            last = TwinPlans.id(id);
            if (y >= 4) high++;
        }
        // Four ticks for the click, five to turn for every other one, a stop of three cells for ten, and for a stop up high a
        // pillar of four up and down again: eleven ticks a cell up, eight a cell down with a shovel.
        return blocks * 4 + swaps * 7 + (blocks - swaps) / 2 * 5 + blocks / 10 * 20 + high / 16 * 4 * (11 + 8);
    }
}
