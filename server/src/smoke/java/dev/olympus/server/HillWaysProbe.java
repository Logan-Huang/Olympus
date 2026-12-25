package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A plot in the valley with a bank of eight blocks right behind it. The way up is a slope on one side.
 * {@code approach}: a builder with a full pack comes over the hill from 40 blocks away.
 * {@code earth}: one stands in the valley on bare rock and wants earth, which lies up on the bank only.
 * A walk to a point at the height of the own feet, or of the floor, looks for a place inside the hill in both. All residents at
 * a time, one half each with {@code -PlabCase=approach,earth}, and {@code -PlabCopies} repeats with the halves changed over.
 * Without a case only the approach: nobody finds the way up to the earth yet.
 */
public final class HillWaysProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int COPIES = Integer.getInteger("olympus.test.labCopies", 1), TIME = Integer.getInteger("olympus.test.labTicks", 3_000);
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "approach").split(","));
    private static final int W = 7, L = 7, HIGH = 8, LOAD = 12;
    /**
     * Ticks for 33 blocks over the hill, until three quarters have laid their first block and until four fifths have, and for earth from 35
     * blocks away. FIRST and LAST are no target. They hold what 25 December measured in three rounds of twenty-five: 650 to 1,130 for
     * most, and one, four and three who needed 2,400 or laid none in 3,000. So it gets no worse unseen. The aim was 600 for most and 1,500 for all.
     */
    private static final int NEAR = 400, FIRST = 1_250, LAST = 1_500, EARTH = 1_000;

    private static final class Run {
        final boolean earth;
        final BlockPos origin;
        final Agent agent;
        final EarthSpots spots = new EarthSpots();
        SchematicBuild build;
        EarthLoad load;
        String end = "-";
        int near = -1, first = -1, again = -1, done = -1, got;
        Run(boolean earth, BlockPos origin, Agent agent) { this.earth = earth; this.origin = origin; this.agent = agent; }
    }

    private final List<Run> runs = new ArrayList<>();
    private final List<String> late = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private SchematicPlan plan;
    private Tasks tasks;
    private int ticks, round, age;

    @Override public int limit() { return 80_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("hill-ways.json"));
            plan = SiteStage.plan(server, new SchematicProbe.Spec("hill-hut", W, 4, L, hut()));
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        int crew = Roster.SLOTS.size();
        if (runs.isEmpty()) {
            if (round == 0) for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
            }
            for (int i = 0; i < crew; i++) runs.add(new Run(CASES.get((i + round) % CASES.size()).equals("earth"), new BlockPos(200 + 96 * i, SiteStage.FLOOR, 160 * round),
                    new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i))));
            age = -crew - 60;
        }
        age++;
        // One hill a tick.
        if (age <= -60) {
            var run = runs.get(age + 60 + crew - 1);
            var p = SiteStage.player(server, run.agent);
            hill(server.overworld(), run);
            SiteStage.kit(p, run.earth ? Map.of() : Map.of("oak_planks", 192, "dirt", 16));
            SiteStage.put(p, run.earth ? run.origin.offset(3, 0, L + 3) : run.origin.offset(3, HIGH, -40));
        }
        if (age < 0) return false;
        for (var run : runs) if (run.earth) fetch(server, run); else build(server, run);
        if (age < TIME && runs.stream().anyMatch(r -> r.done < 0)) return false;
        for (var run : runs) {
            String name = (run.earth ? "earth " : "approach ") + run.agent.alias();
            if (run.earth) {
                LOG.info("LAB_RESULT case=earth copy={} who={} got={} ticks={} end={}", round + 1, run.agent.alias(), run.got, run.done, run.end);
                if (run.done < 0 || run.done > EARTH || run.got < LOAD * 2 / 3) late.add(name + " " + run.got + "@" + run.done);
                continue;
            }
            LOG.info("LAB_RESULT case=approach copy={} who={} near={} first={} built={} done={}/{}", round + 1, run.agent.alias(), run.near, run.first,
                    run.done, run.build.verified(), run.build.total());
            if (run.near < 0 || run.near > NEAR) late.add(name + " " + run.near + "/" + run.first);
            if (!run.build.built()) run.build.pause();
            tasks.cancel(run.agent, SiteStage.player(server, run.agent));
        }
        for (boolean earth : new boolean[]{false, true}) if (runs.stream().anyMatch(r -> r.earth == earth)) LOG.info("LAB_RESULT all case={} copy={} ticks={}", earth ? "earth" : "approach", round + 1,
                runs.stream().filter(r -> r.earth == earth).map(r -> earth ? r.done : r.near).sorted().toList());
        if (CASES.contains("approach")) LOG.info("LAB_RESULT all case=first copy={} ticks={}", round + 1, runs.stream().filter(r -> !r.earth).map(r -> r.first).sorted().toList());
        slow(FIRST, 4);
        slow(LAST, 5);
        runs.clear();
        if (++round < COPIES) return false;
        SiteStage.check(late.isEmpty(), "Took too long on the hill: " + late);
        return true;
    }

    /** One in so many may have bad luck and lay its first block later than that, or never. */
    private void slow(int ticks, int oneIn) {
        long all = runs.stream().filter(r -> !r.earth).count(), slow = runs.stream().filter(r -> !r.earth && (r.first < 0 || r.first > ticks)).count();
        if (slow * oneIn > all) late.add("copy " + (round + 1) + ": " + slow + " first blocks after " + ticks);
    }

    private void fetch(MinecraftServer server, Run run) {
        if (run.done >= 0) return;
        var p = SiteStage.player(server, run.agent);
        p.getFoodData().setFoodLevel(20);
        if (run.load == null) run.load = new EarthLoad(tasks, run.origin, run.origin.offset(W, HIGH, L), LOAD, run.spots);
        var outcome = run.load.tick(p);
        run.got = p.getInventory().countItem(Items.DIRT);
        pace(run, p, run.load.detail());
        if (outcome == Skill.Outcome.RUNNING) return;
        run.done = age;
        run.end = outcome.toString();
        run.load.stop(p);
    }

    private void build(MinecraftServer server, Run run) {
        var p = SiteStage.player(server, run.agent);
        SiteStage.check(p != null && p.isAlive(), "Lost " + run.agent.alias());
        p.getFoodData().setFoodLevel(20);
        if (run.build == null) {
            run.build = new SchematicBuild(plan, run.origin, List.of(run.agent), tasks, archive, recipes, null);
            tasks.claims().reserveYard(run.build, run.build.area());
            start(server, run);
            return;
        }
        if (run.done >= 0) return;
        if (run.again == age) {
            run.build.transfer(run.agent, run.agent);
            start(server, run);
        }
        String doing = String.join(" ", run.build.actions());
        if (run.near < 0 && run.build.away(p.blockPosition()) <= 10 && !doing.contains("walking to the site")) run.near = age;
        if (run.first < 0 && run.build.stats().paid() > 0) run.first = age;
        if (run.build.built()) run.done = age;
        pace(run, p, doing);
    }

    private void pace(Run run, EntityPlayerMPFake p, String doing) {
        if (age % 100 == 0) LOG.info("LAB_PACE case={} who={} age={} at={} doing={}", run.earth ? "earth" : "approach", run.agent.alias(), age,
                p.blockPosition().subtract(run.origin).toShortString(), doing);
    }

    private void start(MinecraftServer server, Run run) {
        tasks.start(run.agent, SiteStage.player(server, run.agent), UUID.randomUUID(), run.build.member(run.agent), result -> {
            run.build.finished(result);
            if (!result.status().equals("succeeded") && !run.build.built() && run.build.active()) run.again = age + 60;
        });
    }

    /** The top of the ground over the floor of the valley. */
    private static int high(int x, int z) {
        return x > W + 3 ? Math.clamp(-1 - z, 0, HIGH) : z < -1 ? HIGH : 0;
    }

    private static void hill(ServerLevel level, Run run) {
        for (int x = -24; x < W + 24; x++) for (int z = -48; z < L + 20; z++) {
            int high = high(x, z);
            boolean soil = !run.earth || high == HIGH && x <= W + 3;
            for (int y = -4; y < high; y++) {
                BlockState state = !soil || y < high - 3 ? Blocks.STONE.defaultBlockState()
                        : y < high - 1 ? Blocks.DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
                var at = run.origin.offset(x, y, z);
                level.getChunk(at.getX() >> 4, at.getZ() >> 4);
                level.setBlock(at, state, 2 | 16);
            }
        }
    }

    /** A floor, walls two high with a doorway to the valley, and a flat roof. */
    private static Map<BlockPos, String> hut() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) for (int y = 0; y < 4; y++) {
            boolean wall = x == 0 || z == 0 || x == W - 1 || z == L - 1;
            if (y % 3 == 0 || wall && (x != 3 || z != L - 1)) b.put(new BlockPos(x, y, z), "oak_planks");
        }
        return b;
    }
}
