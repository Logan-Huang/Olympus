package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The first floor cells of the stalled lodge: its walls stand, the corner of the floor inside them is open, four builders come
 * from the yard behind the house with planks, and nobody has seen anything yet. How long until the first plank lies?
 * <ul>
 * <li>lodge: as {@link TwinStage} sets it, with two shafts under the open corner and snow on the ground and on the floor.</li>
 * <li>clear: the same without snow.</li>
 * <li>firm: the same on sound ground, with snow.</li>
 * </ul>
 * A stage ends with its tenth block or after 1,500 ticks.
 * {@code -PlabCase=lodge -PlabCopies=3 -PlabEvery=20 -PlabReport=true}. Setup writes blocks and packs before the first tick of work.
 */
public final class FloorStartProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int EVERY = Integer.getInteger("olympus.test.labEvery", 0), CREW = 4, BUDGET = 1500, BLOCKS = 10, TARGET = 150;
    private static final String ONLY = System.getProperty("olympus.test.labCase", "");
    /** What a stage covers round the corner of its house, with the yard the crew comes from. */
    private static final BlockPos FROM = new BlockPos(-10, -4, -10), TO = new BlockPos(40, 15, 34);

    private static final class Run {
        final String name;
        final TwinStage.Order order;
        final List<Agent> crew;
        final Map<Agent, Integer> again = new LinkedHashMap<>();
        final Map<String, Integer> uses = new TreeMap<>();
        SchematicBuild build;
        int age = -80, arrived = -1, first = -1, floor = -1;
        boolean ended;
        Run(String name, TwinStage.Order order, List<Agent> crew) { this.name = name; this.order = order; this.crew = crew; }
        boolean open(BlockPos cell) { return !order.standing().containsKey(cell); }
    }

    private final List<Run> runs = new ArrayList<>();
    private final List<Agent> hands = new ArrayList<>();
    private final List<String> lines = new ArrayList<>(), wrong = new ArrayList<>();
    private Tasks tasks;
    private SchematicArchive archive;
    private boolean ready;
    private int ticks;

    @Override public int limit() { return 60_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            tasks = StockProbe.tasks();
            archive = new SchematicArchive(Path.of("floor-start.json"));
            var names = ONLY.isEmpty() ? List.of("lodge", "clear", "firm") : List.of(ONLY.split(","));
            int copies = Integer.getInteger("olympus.test.labCopies", 1);
            check(names.size() * copies * CREW <= 25, "At most six stages at a time");
            for (int i = 0; i < names.size() * copies; i++) {
                var crew = new ArrayList<Agent>();
                for (int k = 0; k < CREW; k++) {
                    String name = Roster.SLOTS.get(i * CREW + k);
                    command.accept("spawn " + name);
                    crew.add(new Agent(name, name));
                }
                hands.addAll(crew);
                runs.add(new Run(names.get(i % names.size()), TwinStage.order(server, TwinPlans.lodge(), TwinStage.LODGE.offset(300 + 160 * i, 0, 0),
                        TwinPlans.lodgeStanding()), crew));
            }
            return false;
        }
        if (!ready) {
            if (hands.stream().anyMatch(agent -> player(server, agent) == null || !player(server, agent).onGround())) return false;
            for (var agent : hands) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            for (var run : runs) for (int i = 0; i < CREW; i++) put(player(server, run.crew.get(i)), run.order.origin().offset(2 + 5 * i, 0, 21));
            ready = true;
        }
        for (var run : runs) if (!run.ended) advance(server, level, run);
        if (runs.stream().anyMatch(run -> !run.ended)) return false;
        lines.stream().sorted().forEach(LOG::info);
        LOG.info("LAB_RESULT floorstart cases={} wrong={}", lines.size(), wrong);
        check(REPORT || wrong.isEmpty(), "Start on an open floor: " + wrong);
        return true;
    }

    private void advance(MinecraftServer server, ServerLevel level, Run run) {
        run.age++;
        var at = run.order.origin();
        if (run.age == -40) {
            stage(level, run);
            for (int i = 0; i < CREW; i++) {
                var p = player(server, run.crew.get(i));
                TwinStage.tools(p);
                TwinStage.give(p, "spruce_planks", 48);
                var feet = at.offset(2 + 5 * i, 0, 21);
                while (!level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()) feet = feet.above();
                put(p, feet);
            }
        }
        if (run.age < 0) return;
        if (run.age == 0) {
            var plan = run.order.plan();
            var done = new BitSet();
            for (int t = 0; t < plan.targets.size(); t++) {
                var target = plan.targets.get(t);
                if (!run.open(new BlockPos(target.x(), target.y(), target.z()))) done.set(t);
            }
            var receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, at.getX(), at.getY(), at.getZ(), plan.width(), plan.height(),
                    plan.length(), plan.targets.size(), SchematicArchive.encode(done), List.of(), false, true);
            run.build = new SchematicBuild(plan, at, run.crew, tasks, archive, SchematicRecipes.capture(server), receipt);
            tasks.claims().reserveYard(run.build, run.build.area());
            for (var agent : run.crew) start(server, run, agent);
            return;
        }
        for (var agent : run.crew) {
            var p = player(server, agent);
            check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
            if (run.again.getOrDefault(agent, -1) == run.age) {
                run.build.transfer(agent, agent);
                start(server, run, agent);
            }
            // Beside the open corner or in the room with it, five steps away or less.
            var feet = p.blockPosition().subtract(at);
            if (run.arrived < 0 && Math.abs(feet.getX() - 21) <= 6 && feet.getZ() >= -3 && feet.getZ() <= 7) run.arrived = run.age;
        }
        // "Name@x,y,z[skill] what it does"
        run.build.actions().forEach(what -> run.uses.merge(what.replaceAll("^[^\\[]*", "").replaceAll("-?\\d+", "*").replaceAll("^(.{0,46}).*$", "$1"),
                1, Integer::sum));
        if (EVERY > 0 && run.age % EVERY == 0)
            LOG.info("LAB_AT case={} plot={} age={} {}", run.name, at.getX(), run.age, run.build.actions());
        if (run.first < 0 && run.build.stats().paid() > 0) run.first = run.age;
        if (run.floor < 0 && left(level, run) == 0) run.floor = run.age;
        if (run.build.stats().paid() < BLOCKS && run.age < BUDGET) return;
        int wait = run.first < 0 ? BUDGET : run.first - Math.max(run.arrived, 0);
        var line = "LAB_CASE " + run.name + " first=" + run.first + " arrived=" + run.arrived + " wait=" + wait + " floor=" + run.floor + " left=" + left(level, run)
                + " paid=" + run.build.stats().paid() + " uses=" + run.uses.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(8).toList() + " " + run.build.stats().line(at);
        LOG.info(line);
        lines.add(line);
        if (wait > TARGET) wrong.add(run.name + " waited " + wait + " ticks for the first block");
        run.build.pause();
        for (var agent : run.crew) tasks.cancel(agent, player(server, agent));
        run.ended = true;
    }

    /** Sets the stage at the place {@link TwinStage} knows and takes it over block by block, so both scenes start the same. */
    private static void stage(ServerLevel level, Run run) {
        var home = new TwinStage.Order(run.order.spec(), run.order.plan(), TwinStage.LODGE, run.order.standing());
        for (var cell : BlockPos.betweenClosed(FROM, TO)) level.setBlock(TwinStage.LODGE.offset(cell), ground(cell.getY()), 2 | Block.UPDATE_KNOWN_SHAPE);
        if (!run.name.equals("firm")) TwinStage.dig(level);
        TwinStage.raise(level, home);
        if (!run.name.equals("clear")) TwinStage.snow(level, 1);
        for (var cell : BlockPos.betweenClosed(FROM, TO))
            level.setBlock(run.order.origin().offset(cell), level.getBlockState(TwinStage.LODGE.offset(cell)), 2 | Block.UPDATE_KNOWN_SHAPE);
    }

    /** The flat world has one layer of grass on dirt. */
    private static net.minecraft.world.level.block.state.BlockState ground(int y) {
        return (y >= 0 ? Blocks.AIR : y == -1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState();
    }

    private static int left(ServerLevel level, Run run) {
        int left = 0;
        for (int x = 20; x <= 22; x++) for (int z = 1; z <= 2; z++)
            if (!level.getBlockState(run.order.origin().offset(x, 0, z)).is(Blocks.SPRUCE_PLANKS)) left++;
        return left;
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, player(server, agent), UUID.randomUUID(), run.build.member(agent), result -> {
            run.build.finished(result);
            // The manager sends a builder again after a failed shift.
            if (!result.status().equals("succeeded") && run.build.active() && !run.build.built()) run.again.put(agent, run.age + 60);
        });
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
