package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * What a second, an eighth and a sixteenth builder add to one house. Every builder has a full pack of everything all the
 * time, as if a chest stood beside it: the scene tops the packs up, so only choosing, walking, climbing and placing are
 * left to measure. {@code -PlabCase=lodge1,lodge8,lodge16} names the houses and the crews. {@code lodge} is the whole big
 * order of the twin scene from the bare ground, {@code keep} a larger house of three floors, {@code wing} its west end.
 * {@code parts} is the lodge with the exact bill at the site, as after the trips: every builder holds two or three kinds of it
 * and gets nothing more but earth, so it also counts who can lay what, and what is handed over.
 * {@code -PlabTicks} is the budget of one case. A house that uses it up is counted by what stands.
 */
public final class CrewPaceProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final String CASES = System.getProperty("olympus.test.labCase", "lodge1,lodge4,lodge8,lodge16");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 12_000);
    private static final int COPIES = Integer.getInteger("olympus.test.labCopies", 1), RATE = Integer.getInteger("olympus.test.labRate", 1000);
    private static final int STAND = -51;
    /** Every change of what each builder does, one line each, at the end of a case. */
    private static final boolean TRACE = Boolean.getBoolean("olympus.test.labTrace");
    private static final int[] MARKS = {25, 50, 75, 90, 95, 98, 100};

    private record Order(String name, String house, int crew, int copy) {}

    private static final class Run {
        final Order order;
        final BlockPos origin;
        final List<Agent> crew;
        final Map<Agent, Integer> again = new HashMap<>();
        final Map<String, Integer> doing = new HashMap<>();
        final int[] marks = new int[MARKS.length];
        final ClimbLedger climbs = new ClimbLedger(TRACE);
        final LateBlocks late;
        SchematicBuild build;
        /** Every open cell and temporary block with what it waits for, as last written down. */
        final Map<String, String> traced = new HashMap<>();
        /** Temporary blocks that stood at the last look, and how often each was laid. */
        Set<String> stood = Set.of();
        final Map<String, Integer> laid = new TreeMap<>();
        int age = -80, failures, reported, last, lastAt, still;

        Run(Order order, BlockPos origin, List<Agent> crew) {
            this.order = order;
            this.origin = origin;
            this.crew = crew;
            late = new LateBlocks(LOG, order.name + "-" + order.copy);
        }
    }

    private final ArrayDeque<Order> waiting = new ArrayDeque<>();
    private final List<Run> running = new ArrayList<>();
    private final ArrayDeque<Agent> free = new ArrayDeque<>();
    private final Map<String, SchematicPlan> plans = new HashMap<>();
    private final Map<String, List<double[]>> results = new LinkedHashMap<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private Tasks tasks;
    private int ticks, plots, measured;
    private long began, nanos, worst;
    private String worstAt = "";

    @Override public int limit() { return 600_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("crew-pace.json"));
            for (int copy = 1; copy <= COPIES; copy++) for (var name : CASES.split(",")) {
                String house = name.replaceAll("[0-9]+$", "");
                waiting.add(new Order(name, house, Integer.parseInt(name.substring(house.length())), copy));
            }
            began = System.nanoTime();
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (free.isEmpty() && running.isEmpty() && plots == 0) {
            server.tickRateManager().setTickRate(RATE);
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                free.add(new Agent(slot, slot));
            }
        }
        long spent = server.getTickTimesNanos()[Math.floorMod(server.getTickCount() - 1, server.getTickTimesNanos().length)];
        if (running.stream().anyMatch(r -> r.age > 100)) { nanos += spent; if (spent > worst) { worst = spent; worstAt = "case " + running.stream().map(r -> r.order.name + "@" + r.age).toList(); } measured++; }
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
        results.forEach((name, all) -> LOG.info("LAB_RESULT mean case={} runs={} blocks/1000t={} (each {}) ticks={} perBuilder/1000t={}", name, all.size(),
                f(mean(all, 0)), all.stream().map(r -> f(r[0])).toList(), Math.round(mean(all, 1)), f(mean(all, 2))));
        results.forEach((name, all) -> LOG.info("LAB_RESULT player case={} {}", name,
                PlayerPace.line(house(name.replaceAll("[0-9]+$", "")), Integer.parseInt(name.replaceAll("[^0-9]", "")), mean(all, 0))));
        LOG.info("LAB_RESULT done seconds={} mspt={} worst={} {}", (System.nanoTime() - began) / 1_000_000_000L, f(nanos / 1e6 / Math.max(1, measured)), worst / 1_000_000, worstAt);
        return true;
    }

    private static double mean(List<double[]> all, int i) { return all.stream().mapToDouble(r -> r[i]).average().orElse(0); }
    private static String f(double value) { return String.format(Locale.ROOT, "%.1f", value); }

    private boolean advance(MinecraftServer server, ServerLevel level, Run run) {
        run.age++;
        if (run.age == -79) {
            // Chunks first, then the bodies.
            for (int i = 0; i < run.crew.size(); i++) SiteStage.put(SiteStage.player(server, run.crew.get(i)), run.origin.offset(1 + 2 * (i % 12), 0, -5 - 2 * (i / 12)));
            return true;
        }
        if (run.age == -20) for (var agent : run.crew) {
            var p = SiteStage.player(server, agent);
            p.getInventory().clearContent();
            for (var tool : List.of("iron_pickaxe", "iron_shovel", "iron_axe")) SiteStage.give(p, tool, 1);
            p.setHealth(p.getMaxHealth());
        }
        if (run.age < 0) return true;
        var plan = plans.computeIfAbsent(run.order.house, this::analyze);
        if (run.order.house.equals("parts")) {
            if (run.age == 0) deal(server, run, plan);
            if (run.age % 10 == 0) for (var agent : run.crew) earth(SiteStage.player(server, agent));
        }
        else if (run.age % 10 == 0) for (var agent : run.crew) stock(SiteStage.player(server, agent), plan);
        if (run.age == 0) {
            run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, archive, recipes, null);
            tasks.claims().reserveYard(run.build, run.build.area());
            for (var agent : run.crew) start(server, run, agent);
            return true;
        }
        for (var agent : run.crew) {
            var p = SiteStage.player(server, agent);
            SiteStage.check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
            if (run.again.getOrDefault(agent, -1) == run.age) {
                run.build.transfer(agent, agent);
                start(server, run, agent);
            }
        }
        run.climbs.tick(run.build);
        run.late.look(run.build, run.age);
        for (var action : run.build.actions()) run.doing.merge(action.replaceAll("^[^\\[]*", "").replaceAll("-?\\d+, -?\\d+, -?\\d+", "*"), 1, Integer::sum);
        int done = run.build.verified(), total = run.build.total();
        for (int i = 0; i < MARKS.length; i++) if (run.marks[i] == 0 && done * 100L >= (long) MARKS[i] * total) run.marks[i] = run.age;
        if (run.age % 1000 == 0) {
            LOG.info("LAB_PACE case={} copy={} age={} done={}/{} gained={} {}", run.order.name, run.order.copy, run.age, done, total, done - run.reported, run.build.stats().line(run.origin));
            run.reported = done;
        }
        // The last blocks take as long as the first thousand. Say every time what is left and what everybody does about it.
        if (done * 100L >= 97L * total && run.age % 100 == 0) LOG.info("LAB_TAIL case={} copy={} age={} left={} open={} scaffold={} crew={}", run.order.name, run.order.copy, run.age,
                total - done, run.build.open(12), run.build.stats().scaffoldUp() - run.build.stats().scaffoldDown(), run.build.actions());
        if (run.age % 5 == 0) {
            var now = new HashSet<String>();
            for (var line : run.build.standing(600)) {
                int cut = line.indexOf('=');
                now.add((line.contains("=face") || line.contains("=prop") ? "" : "pillar ") + (cut < 0 ? line : line.substring(0, cut)));
            }
            for (var at : now) if (!run.stood.contains(at)) run.laid.merge(at, 1, Integer::sum);
            run.stood = now;
        }
        if (TRACE && done * 100L >= 90L * total && run.age % 10 == 0) {
            trace(run, "cell", run.build.held(64));
            trace(run, "temp", run.build.standing(64));
        }
        if (done > run.last) { run.last = done; run.lastAt = run.age; }
        run.still = Math.max(run.still, run.age - run.lastAt);
        boolean built = run.build.built();
        if (!built && run.age < BUDGET) return true;
        var s = run.build.stats();
        double pace = 1000.0 * done / run.age;
        int all = Arrays.stream(SiteStats.Use.values()).mapToInt(s::spent).sum();
        LOG.info("LAB_RESULT case={} copy={} built={} done={}/{} ticks={} blocks/1000t={} perBuilder/1000t={} marks={} time%={} scaffold={}/{} deferred={} failures={} open={}", run.order.name,
                run.order.copy, built, done, total, run.age, f(pace), f(pace / run.order.crew), marks(run), Arrays.stream(SiteStats.Use.values())
                        .map(u -> u.name().toLowerCase(Locale.ROOT) + ":" + Math.round(100.0 * s.spent(u) / Math.max(1, all))).collect(Collectors.joining(",")),
                s.scaffoldUp(), s.scaffoldDown(), s.deferrals(), run.failures, run.build.open(6));
        LOG.info("LAB_RESULT tail case={} copy={} from90={} from98={} standstill={}", run.order.name, run.order.copy, run.age - run.marks[3], run.age - run.marks[5], run.still);
        // The same temporary block over and over is work that leads nowhere. Pillars come back to a good place more often.
        LOG.info("LAB_RESULT again case={} copy={} blocks={} pillars={}", run.order.name, run.order.copy, again(run, false), again(run, true));
        LOG.info("LAB_RESULT why case={} copy={} reasons=\"{}\" waits=\"{}\" cells=\"{}\"", run.order.name, run.order.copy, s.reasons(8), s.waits(8), s.cells(run.origin, 8));
        LOG.info("LAB_RESULT doing case={} copy={} {}", run.order.name, run.order.copy, run.doing.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(16).map(e -> e.getKey() + "=" + e.getValue()).toList());
        LOG.info("LAB_RESULT climbs case={} copy={} {}", run.order.name, run.order.copy, run.climbs.line(s));
        LOG.info("LAB_RESULT plans case={} copy={} {}", run.order.name, run.order.copy, run.climbs.plans());
        for (var line : run.climbs.lines) LOG.info("TRACE {} {}", run.order.name, line);
        if (!built) LOG.info("LAB_RESULT last case={} copy={} status=\"{}\" actions={}", run.order.name, run.order.copy, run.build.status(), run.build.actions());
        results.computeIfAbsent(run.order.name, k -> new ArrayList<>()).add(new double[]{pace, run.age, pace / run.order.crew});
        if (!built) run.build.pause();
        for (var agent : run.crew) tasks.cancel(agent, SiteStage.player(server, agent));
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(48))) drop.discard();
        return false;
    }

    /** Places where a temporary block was laid more than twice. */
    private static List<String> again(Run run, boolean pillars) {
        return run.laid.entrySet().stream().filter(e -> e.getValue() > 2 && e.getKey().startsWith("pillar ") == pillars)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(12)
                .map(e -> e.getKey().replace("pillar ", "") + "x" + e.getValue()).toList();
    }

    /** With {@code -PlabTrace=true}: what each of the last cells waits for, whenever that changes. */
    private static void trace(Run run, String kind, List<String> now) {
        var gone = new LinkedHashSet<>(run.traced.keySet());
        gone.removeIf(key -> !key.startsWith(kind));
        for (var line : now) {
            int cut = line.indexOf('=');
            String key = kind + " " + (cut < 0 ? line : line.substring(0, cut)), state = cut < 0 ? "" : line.substring(cut).replaceAll("=waits\\d+", "=waits");
            gone.remove(key);
            if (!state.equals(run.traced.put(key, state))) LOG.info("LAB_TRACE case={} age={} {}{}", run.order.name, run.age, key, state);
        }
        for (var key : gone) {
            run.traced.remove(key);
            LOG.info("LAB_TRACE case={} age={} {} gone", run.order.name, run.age, key);
        }
    }

    private static String marks(Run run) {
        var out = new StringBuilder();
        for (int i = 0; i < MARKS.length; i++) if (run.marks[i] > 0) out.append(out.isEmpty() ? "" : ",").append(MARKS[i]).append("%:").append(run.marks[i]);
        return out.toString();
    }

    /** The bill once, in loads of 32 of one kind, dealt round the crew. */
    private static void deal(MinecraftServer server, Run run, SchematicPlan plan) {
        var bill = new TreeMap<String, Integer>();
        for (var t : plan.targets) bill.merge(t.item(), t.units(), Integer::sum);
        int next = 0;
        for (var due : bill.entrySet()) for (int left = due.getValue(); left > 0; left -= 32)
            SiteStage.give(SiteStage.player(server, run.crew.get(next++ % run.crew.size())), due.getKey(), Math.min(32, left));
    }

    private static void earth(EntityPlayerMPFake p) {
        int have = SchematicSupply.held(p).getOrDefault("dirt", 0);
        if (have < 24) SiteStage.give(p, "dirt", 64 - have);
    }

    /** A full pack of every material of the plan, and earth to climb on. Stands in for a chest at the elbow. */
    private static void stock(EntityPlayerMPFake p, SchematicPlan plan) {
        var bill = new TreeMap<String, Integer>();
        for (var t : plan.targets) bill.merge(t.item(), t.units(), Integer::sum);
        bill.put("dirt", 64);
        var held = SchematicSupply.held(p);
        bill.forEach((id, due) -> {
            int want = Math.min(64, due), have = held.getOrDefault(id, 0);
            if (have < Math.min(want, 24)) SiteStage.give(p, id, want - have);
        });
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

    // ---- Houses ----

    static Map<BlockPos, String> house(String name) {
        var b = new LinkedHashMap<BlockPos, String>();
        switch (name) {
            case "lodge", "parts" -> TwinPlans.lodge().blocks().forEach((at, id) -> b.put(at, id));
            // Without the workshop. The lower cells of a door follow their upper ones.
            case "wing" -> TwinPlans.lodge().blocks().forEach((at, id) -> { if (at.getX() <= 11 && !id.contains("chest")) b.put(at, id); });
            case "hut" -> { for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) for (int y = 0; y <= 4; y++) {
                boolean wall = x == 0 || z == 0 || x == 8 || z == 8;
                if (y == 0 || y == 4 || wall && !(x == 4 && z == 0 && y <= 2)) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            } }
            case "keep" -> keep(b);
            default -> throw new IllegalArgumentException("No such house " + name);
        }
        return b;
    }

    /** 36 by 24, three floors of rooms and a parapet: a hall that a person builds floor by floor and wall by wall. */
    private static void keep(Map<BlockPos, String> b) {
        int w = 36, l = 24, storey = 5, floors = 3;
        for (int y = 0; y <= floors * storey + 1; y++) for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) {
            boolean ends = x == 0 || x == w - 1, sides = z == 0 || z == l - 1, outer = ends || sides;
            int level = y % storey, floor = y / storey;
            String id = null;
            if (y == floors * storey + 1) id = outer && (x + z) % 2 == 0 ? "stone_bricks" : null;
            // A stairwell of three by four stays open in the upper floors, so that a crew can get up inside.
            else if (level == 0) id = y > 0 && y < floors * storey && x >= 16 && x <= 18 && z >= 10 && z <= 13 ? null : outer ? "stone_bricks" : "spruce_planks";
            else if (outer) {
                boolean post = (ends ? z : x) % 6 == 0 || ends && sides || ends && z == l - 1 || sides && x == w - 1;
                boolean door = floor == 0 && level <= 2 && (z == 0 && (x == 17 || x == 19) || z == l - 1 && x == 17);
                boolean window = (level == 2 || level == 3) && (ends ? z : x) % 3 == 0 && !post;
                id = door ? null : post ? "spruce_log[axis=y]" : window ? "glass" : "stone_bricks";
            } else if ((x == 12 || x == 24) && z != 5 && z != 6 && z != 17 && z != 18) id = "spruce_planks";
            if (id != null) b.put(new BlockPos(x, y, z), "minecraft:" + id);
        }
    }

    private SchematicPlan analyze(String name) {
        var blocks = house(name);
        int w = 1 + blocks.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow();
        int h = 1 + blocks.keySet().stream().mapToInt(BlockPos::getY).max().orElseThrow();
        int l = 1 + blocks.keySet().stream().mapToInt(BlockPos::getZ).max().orElseThrow();
        var palette = new ArrayList<>(List.of("minecraft:air"));
        palette.addAll(new LinkedHashSet<>(blocks.values()));
        var cells = new short[w * h * l];
        blocks.forEach((at, id) -> cells[(at.getY() * l + at.getZ()) * w + at.getX()] = (short) palette.indexOf(id));
        var model = new SchematicFile.Model("schem", w, h, l, palette, cells, blocks.size(), 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        var plan = SchematicPlan.analyze("pace-" + name, model, recipes, Map.of());
        LOG.info("LAB_PACE plan={} size={}x{}x{} targets={} bill={} temps={}", name, w, h, l, plan.targets.size(), plan.report.materials(), plan.temps.size());
        return plan;
    }
}
