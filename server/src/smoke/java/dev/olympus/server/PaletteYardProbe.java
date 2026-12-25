package dev.olympus.server;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Pairs of residents with every block in the pack build the cases of the {@link PaletteYard}, a pair for each case and up to five
 * cases side by side. The scene then compares the world with the drawing, shape by shape: exact, tolerated (only properties the
 * game works out itself), wrong, or never placed. {@code :server:smokeSiteLab -PsiteLab=PaletteYardProbe}, with
 * {@code -PlabCase=stairs,doors} for some cases and {@code -PlabReport=true} to print without failing.
 */
public final class PaletteYardProbe implements SiteLab {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 6000);
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int PAIRS = Integer.getInteger("olympus.test.labPairs", 5);
    private static final List<Agent> ALL = List.of("Atlas", "Hermes", "Athena", "Ares", "Apollo", "Iris", "Hephaestus", "Artemis", "Poseidon", "Demeter")
            .stream().map(n -> new Agent(n, n)).toList();

    private static final class Count { int wanted, exact, tolerated, wrong, never; final List<String> cells = new ArrayList<>(); }

    /** One case with its own pair and its own piece of the meadow. */
    private final class Run {
        final String scene;
        final BlockPos corner;
        final List<Agent> crew;
        final Map<Agent, Integer> again = new HashMap<>();
        PaletteYard yard;
        SchematicPlan plan;
        SchematicBuild build;
        int age = -20;
        Run(String scene, BlockPos corner, List<Agent> crew) { this.scene = scene; this.corner = corner; this.crew = crew; }
    }

    private final ArrayDeque<String> waiting = new ArrayDeque<>();
    private final ArrayDeque<Agent> free = new ArrayDeque<>();
    private final List<Run> running = new ArrayList<>();
    private final List<String> failed = new ArrayList<>();
    private final int[] sums = new int[5];
    private List<Agent> crew;
    private Tasks tasks;
    private int ticks, plots;

    @Override public int limit() { return 120_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            var only = System.getProperty("olympus.test.labCase", "");
            waiting.addAll(only.isEmpty() ? PaletteYard.CASES : List.of(only.split(",")));
            crew = ALL.subList(0, 2 * Math.min(PAIRS, waiting.size()));
            for (var a : crew) command.accept("spawn " + a.alias());
            server.tickRateManager().setTickRate(200);
        }
        if (tasks == null) {
            if (!SiteStage.here(server, crew)) return false;
            tasks = StockProbe.tasks();
            for (var a : crew) {
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
            }
            free.addAll(crew);
        }
        while (!waiting.isEmpty() && free.size() >= 2)
            running.add(new Run(waiting.removeFirst(), new BlockPos(200 + 80 * plots++, SiteStage.FLOOR, 8), List.of(free.removeFirst(), free.removeFirst())));
        for (var it = running.iterator(); it.hasNext(); ) {
            var run = it.next();
            if (!advance(server, run)) continue;
            tasks.claims().releaseYard(run.build);
            for (var a : run.crew) tasks.cancel(a, SiteStage.player(server, a));
            free.addAll(run.crew);
            it.remove();
        }
        if (!running.isEmpty() || !waiting.isEmpty()) return false;
        LOG.info("LAB_RESULT scene=yard cases={} wanted={} exact={} tolerated={} wrong={} never={} failed={}", plots, sums[0], sums[1], sums[2], sums[3], sums[4], failed);
        if (!REPORT && !failed.isEmpty()) throw new AssertionError("Not as drawn: " + failed);
        return true;
    }

    private boolean advance(MinecraftServer server, Run run) {
        if (++run.age == -19) stage(server, run);
        if (run.age < 0) return false;
        if (run.age == 0) for (var a : run.crew) begin(server, run, a);
        for (var a : run.crew) {
            SiteStage.player(server, a).getFoodData().setFoodLevel(20);
            if (run.again.getOrDefault(a, -1) != run.age) continue;
            run.build.transfer(a, a);
            begin(server, run, a);
        }
        if (run.age % 800 == 799) LOG.info("LAB_YARD case={} age={} built={}/{} open={} doing={}", run.scene, run.age, run.build.verified(), run.build.total(), run.build.open(6), run.build.actions());
        if (!run.build.built() && run.age < BUDGET) return false;
        report(server, run);
        return true;
    }

    private void stage(MinecraftServer server, Run run) {
        run.yard = PaletteYard.of(run.scene);
        var plan = run.plan = SiteStage.plan(server, run.yard.spec(run.scene));
        for (var issue : plan.report.skipped()) LOG.info("LAB_SKIPPED case={} block={} count={} tier={} reason=\"{}\"", run.scene, issue.block(), issue.count(), issue.tier(), issue.reason());
        LOG.info("LAB_PLAN case={} size={}x{}x{} targets={} notes={}", run.scene, plan.width(), plan.height(), plan.length(), plan.targets.size(), plan.report.notes());
        for (int x = -16; x <= plan.width() + 16; x += 8) for (int z = -16; z <= plan.length() + 16; z += 8) server.overworld().getChunkAt(run.corner.offset(x, 0, z));
        run.build = new SchematicBuild(plan, run.corner.below(), run.crew, tasks, new SchematicArchive(Path.of("palette-" + run.scene + ".json")), SchematicRecipes.capture(server), null);
        for (int i = 0; i < 2; i++) {
            var p = SiteStage.player(server, run.crew.get(i));
            SiteStage.kit(p, Map.of());
            SiteStage.put(p, run.corner.offset(3 + 4 * i, 0, -3));
            for (String tool : new String[]{"iron_axe", "iron_pickaxe", "iron_shovel", "iron_hoe", "flint_and_steel"}) SiteStage.give(p, tool, 1);
            SiteStage.give(p, "dirt", 48);
            SiteStage.give(p, "bread", 8);
        }
        // Everybody carries the whole bill while there is room, and every other line of it otherwise.
        int line = 0;
        for (var need : plan.bill.entrySet()) {
            for (int i = 0; i < 2; i++) if (plan.bill.size() <= 24 || line % 2 == i) {
                var p = SiteStage.player(server, run.crew.get(i));
                if (p.getInventory().getFreeSlot() < 0) throw new AssertionError("Too many kinds of blocks in " + run.scene + ": " + plan.bill.size());
                SiteStage.give(p, need.getKey(), need.getValue());
            }
            line++;
        }
        tasks.claims().reserveYard(run.build, run.build.area());
    }

    private void begin(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), run.build.member(agent), result -> {
            run.build.finished(result);
            if (!result.status().equals("succeeded") && run.build.active()) run.again.put(agent, run.age + 60);
        });
    }

    private void report(MinecraftServer server, Run run) {
        var level = server.overworld();
        var counts = new LinkedHashMap<String, Count>();
        for (var e : run.yard.exhibits()) {
            var count = counts.computeIfAbsent(e.shape(), k -> new Count());
            count.wanted++;
            var at = run.corner.offset(e.at());
            var have = SchematicRules.State.parse(BlockStateParser.serialize(level.getBlockState(at)));
            var want = SchematicRules.State.parse(BlockStateParser.serialize(SiteStage.state(e.state())));
            boolean empty = level.getBlockState(at).isAir();
            var match = empty ? null : SchematicRules.compare(want, have);
            if (match == SchematicRules.Match.EXACT) count.exact++;
            else if (match == SchematicRules.Match.TOLERATED) {
                count.tolerated++;
                // Which properties differ, once for each kind.
                var text = "~" + want.properties().entrySet().stream().filter(p -> !p.getValue().equals(have.properties().get(p.getKey()))).map(Map.Entry::getKey).sorted().toList();
                if (!count.cells.contains(text)) count.cells.add(text);
            } else {
                if (empty) count.never++;
                else count.wrong++;
                count.cells.add(e.at().toShortString().replace(" ", "") + " want " + brief(e.state()) + (empty ? "" : " have " + brief(BlockStateParser.serialize(level.getBlockState(at)))));
            }
        }
        int[] sum = new int[5];
        counts.forEach((shape, c) -> {
            LOG.info("LAB_SHAPE case={} shape=\"{}\" wanted={} exact={} tolerated={} wrong={} never={} cells={}", run.scene, shape, c.wanted, c.exact, c.tolerated, c.wrong, c.never,
                    c.cells.subList(0, Math.min(6, c.cells.size())));
            int[] one = {c.wanted, c.exact, c.tolerated, c.wrong, c.never};
            for (int i = 0; i < 5; i++) { sum[i] += one[i]; sums[i] += one[i]; }
        });
        boolean good = sum[3] + sum[4] == 0 && run.build.built();
        if (!good) failed.add(run.scene);
        LOG.info("LAB_CASE case={} wanted={} exact={} tolerated={} wrong={} never={} built={} ticks={} cells={}/{} open={} {}", run.scene, sum[0], sum[1], sum[2], sum[3], sum[4],
                run.build.built(), run.age, run.build.verified(), run.build.total(), run.build.open(12), run.build.stats().line(run.corner));
    }

    private static String brief(String state) { return state.replace("minecraft:", "").replace(",waterlogged=false", "").replace(",powered=false", ""); }
}
