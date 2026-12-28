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
 * {@code top} is the end of that lodge: everything up to the lowest course of the roof stands, and the packs hold what lay in them at
 * r6-p2-lodge1b and r3-p1-lodge1a of the 25th. Whoever has the bricks has no earth, every second one of the others has
 * twelve, and round the plot there is rock and no soil. In five lodges the last cell was open for 1,060 to 2,640 ticks with its piece in somebody's pack.
 * {@code end} is the same for a crew that has built what stands and knows the rooms inside. In {@code top} nobody has ever seen them, so
 * nobody finds a way in, and at the lodges everybody does.
 * {@code eave} is the last eighth of r7-n38b-lodge1b: exactly the 151 blocks that were open at tick 7,800, with the logs in few packs as there. The
 * first log of the row along the south eave stayed open for 1,640 ticks, and 26 of the last 43 blocks hung on it.
 * {@code beam} is one beam of twenty logs nine blocks over the ground, between two posts that stand, with logs and earth for everybody.
 * {@code -PlabTicks} is the budget of one case. A house that uses it up is counted by what stands.
 * {@code late} is the west end of the lodge and {@code later} the whole of it for a crew that has everything but the stone bricks and the
 * furnaces. Those come from tick 1,500 on, ten in 100 ticks, as they come out of a row of furnaces. At three lodges of the 25th the house
 * stood at 150 to 200 blocks for 1,200 ticks with 260 boards and logs beside it, because the lowest course of the walls was not burnt yet.
 * {@code latelatch} is {@code late}, but all bricks come at the moment when earth stands in the cell of a brick under a post, and for 300 ticks
 * nobody has a log. At a lodge of the 26th the builder went to a furnace between the earth and the post. The post then waited for the
 * brick below it, the brick for the post it had lent its cell to, and 14 of 1,240 blocks were missing for good.
 * {@code latehill} is {@code later} with 1,080 cells of earth where the north side of the house goes. The crew has no shovels, digs the earth
 * it climbs on, one in three has the logs and the others have the boards, and the bricks come from tick 3,000 on. At two lodges of the 26th
 * the posts of the open side stood three blocks high from tick 2,400 to 4,600, with 80 to 130 logs in the packs beside them, until the
 * last ground on the other side was gone. {@code LAB_LATE} says every 500 ticks what stands, how much earth is left and how far the logs have got.
 * {@code lateditch} is the west end of the lodge as it stands but for the lowest four courses at two places: a post, and a plain wall with the
 * floor behind it. The bricks come late. A bank of earth four blocks high runs round the house, and the ditch between them, one block wide, is closed
 * at both ends. In {@code lateearth} the ditch is open to the west, the whole wall stands, and in two cells under it the earth of the hill is left.
 * {@code latehill} ended there twice, with 1,235 and 1,236 of 1,240 blocks for good.
 * {@code post} is the finished lodge without one of its corner posts, a different one for each of eight copies: the upper four logs, then the whole
 * post. One builder in the yard has the logs and some earth. In s01-last1 the logs of such a post were with somebody up on the eave, and the
 * house stayed at 1,233 of 1,240 with "no reachable click" for it. {@code postup} is that: the one with the logs is put on the eave across the
 * house, and from tick 600 on somebody in the yard has logs and earth as well.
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
        /** How the crew gets to its work, and what brakes it. */
        final WayCount ways = new WayCount(LOG);
        /** Every open cell and temporary block with what it waits for, as last written down. */
        final Map<String, String> traced = new HashMap<>();
        /** Temporary blocks that stood at the last look, and how often each was laid. */
        Set<String> stood = Set.of();
        final Map<String, Integer> laid = new TreeMap<>();
        /** The crew knows what it has built. */
        boolean toured;
        /** When the first earth stood in the cell of a brick. */
        int latched = -1;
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
            for (var tool : hill(run) ? List.of("iron_axe") : List.of("iron_pickaxe", "iron_shovel", "iron_axe")) SiteStage.give(p, tool, 1);
            p.setHealth(p.getMaxHealth());
        }
        if (run.age == -60) stands(level, run);
        if (run.age < 0) return true;
        var plan = plans.computeIfAbsent(run.order.house, this::analyze);
        if (run.order.house.equals("parts")) {
            if (run.age == 0) deal(server, run, plan);
            if (run.age % 10 == 0) for (var agent : run.crew) earth(SiteStage.player(server, agent));
        }
        else if (roofless(run) || run.order.house.equals("beam")) {
            if (run.age == (knows(run) ? looks(run) : 0)) packs(server, run, plan);
        }
        else if (run.age % 10 == 0) for (var agent : run.crew) stock(SiteStage.player(server, agent), plan, run, run.crew.indexOf(agent));
        if (run.order.house.equals("postup")) {
            if (run.age == looks(run)) SiteStage.put(SiteStage.player(server, run.crew.getFirst()), run.origin.offset(post(run)[0] > 12 ? 2 : 23, 8, 0));
            if (run.age == 600) {
                var p = SiteStage.player(server, run.crew.get(1));
                SiteStage.give(p, "spruce_log", 8);
                SiteStage.give(p, "dirt", 12);
            }
        }
        if (run.order.house.equals("latelatch")) latch(server, run, plan);
        else if (late(run)) bricks(server, run, plan);
        if (run.age == 0) {
            run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, archive, recipes, null);
            // Somebody waits for the house, as at the lodges.
            run.build.awaited = late(run);
            run.ways.plot(run.build, plan);
            tasks.claims().reserveYard(run.build, run.build.area());
            for (var agent : run.crew) if (agent == run.crew.getFirst() || !knows(run)) start(server, run, agent);
            return true;
        }
        if (run.age == looks(run) && knows(run)) for (var agent : run.crew) if (agent != run.crew.getFirst()) start(server, run, agent);
        for (var agent : run.crew) {
            var p = SiteStage.player(server, agent);
            SiteStage.check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
            run.ways.look(agent.alias(), p, "building " + run.order.name, run.age);
            if (run.again.getOrDefault(agent, -1) == run.age) {
                run.build.transfer(agent, agent);
                start(server, run, agent);
            }
        }
        if (!run.toured && knows(run)) run.toured = tour(run);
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
        if (done < total && done * 100L >= 97L * total && run.age % 2000 == 0) map(server.overworld(), run);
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
        run.ways.report(run.order.name + "-" + run.order.copy);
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

    /** Blocks round the plot without soil. */
    private static final int ROCK = 20;

    /** Ticks in which one builder counts what stands at the end of a lodge. Before that the crew takes the whole house for open and saws wood for all of it. */
    private static final int LOOKS = 12;

    /** With as many boards in the packs as at that lodge the logs would still all be sawn after so short a look. */
    private static int looks(Run run) { return run.order.house.equals("eave") || post(run) != null ? 60 : LOOKS; }

    private static boolean roofless(Run run) { return run.order.house.equals("top") || knows(run); }

    /** The crew has built what stands. */
    private static boolean knows(Run run) { return run.order.house.equals("end") || run.order.house.equals("eave") || post(run) != null; }

    /** The corner posts of {@code post}: x, z and the lowest open log. The end of the wall plate on top is open as well. */
    private static final int[][] POSTS = {{23, 1, 4}, {2, 1, 4}, {23, 12, 4}, {2, 12, 4}, {23, 1, 1}, {2, 1, 1}, {23, 12, 1}, {2, 12, 1}};
    private static int[] post(Run run) { return run.order.house.startsWith("post") ? POSTS[(run.order.copy - 1) % POSTS.length] : null; }

    /** Rows along x that were open at the lodge: height, z, first and last x. The doors are open too. */
    private static final int[][] OPEN = {{4, 1, 23, 23}, {5, 1, 23, 23}, {6, 1, 23, 23}, {4, 5, 2, 2}, {5, 5, 2, 2}, {6, 5, 2, 2},
            {5, 2, 5, 5}, {6, 2, 3, 5}, {6, 2, 19, 22}, {6, 3, 2, 2}, {6, 4, 2, 2}, {6, 12, 4, 5}, {6, 12, 8, 10},
            {7, 0, 0, 0}, {7, 1, 2, 2}, {7, 1, 23, 23}, {7, 3, 2, 2}, {7, 4, 2, 2}, {7, 5, 2, 2}, {7, 12, 2, 10}, {7, 13, 0, 11},
            {8, 3, 2, 2}, {8, 4, 2, 2}, {8, 5, 2, 2}, {8, 11, 6, 15}, {8, 12, 0, 10}, {9, 2, 0, 2}, {9, 3, 2, 2}, {9, 4, 2, 2}, {9, 5, 2, 2}, {9, 10, 6, 15}, {9, 11, 4, 15},
            {10, 3, 0, 2}, {10, 4, 2, 2}, {10, 5, 2, 2}, {10, 9, 5, 16}, {10, 10, 6, 15}, {11, 4, 1, 2}, {11, 5, 1, 2}, {11, 6, 1, 1}, {11, 7, 1, 1}, {11, 8, 1, 2}, {11, 9, 1, 1}, {11, 9, 5, 16}};

    /** How the pieces lay in the packs there. What is over goes into one more. */
    private static final Map<String, List<Integer>> HELD = Map.of("_log", List.of(21, 15, 6, 3, 1, 1, 1), "_planks", List.of(60, 3, 1, 1, 1), "stone_bricks", List.of(4, 4, 3), "glass", List.of(5, 3, 3, 2));

    /** What stands under the roof when the crew comes. At the end of a lodge the doors are still open cells, and nobody of a crew goes through a closed one. */
    private static boolean stands(Run run, int x, int y, int z, String id) {
        var post = post(run);
        if (post != null) return x != post[0] || z != post[1] || y < post[2] || y > 7;
        if (knows(run) && id.contains("_door")) return false;
        return run.order.house.equals("eave") ? Arrays.stream(OPEN).noneMatch(row -> row[0] == y && row[1] == z && x >= row[2] && x <= row[3]) : y <= 8;
    }

    /** Whoever has laid the walls has seen the rooms between them, and the ground around. Everything under the roof counts as looked at. */
    private static boolean tour(Run run) {
        SchematicSight sight = ClickAudit.get(run.build, "sight");
        if (sight == null) return false;
        for (var at : BlockPos.betweenClosed(run.origin.offset(-3, -1, -3), run.origin.offset(28, run.order.house.equals("eave") || post(run) != null ? 13 : 9, 16))) sight.learn(at);
        return true;
    }

    /** What stands before the crew comes: the lodge under its roof on bare rock, or the posts of the beam. */
    private static void stands(ServerLevel level, Run run) {
        if (hill(run)) SiteStage.stand(level, run.origin, earthworks());
        if (run.order.house.equals("lateditch") || run.order.house.equals("lateearth")) SiteStage.stand(level, run.origin, ditch(run.order.house.equals("lateearth")));
        boolean top = roofless(run);
        if (!top && !run.order.house.equals("beam")) return;
        var plan = house(run.order.house);
        var up = new LinkedHashMap<BlockPos, String>();
        if (top) for (int x = -ROCK; x < 26 + ROCK; x++) for (int z = -ROCK; z < 14 + ROCK; z++) for (int y = -3; y < 0; y++) up.put(new BlockPos(x, y, z), "minecraft:stone");
        plan.forEach((at, id) -> { if (top ? stands(run, at.getX(), at.getY(), at.getZ(), id) : id.endsWith("stone_bricks")) up.put(at, id); });
        SiteStage.stand(level, run.origin, up);
    }

    /** The bill of what is still to be laid. Boards and logs in a few big packs, bricks by fours, and earth for a climb with every second builder. */
    private static void packs(MinecraftServer server, Run run, SchematicPlan plan) {
        boolean top = roofless(run);
        var bill = new TreeMap<String, Integer>();
        for (var t : plan.targets) if (top ? !stands(run, t.x(), t.y(), t.z(), t.item()) : !t.item().equals("stone_bricks")) bill.merge(t.item(), t.units(), Integer::sum);
        int next = 0;
        if (run.order.house.equals("eave")) for (var due : bill.entrySet()) {
            int left = due.getValue();
            for (int load : HELD.entrySet().stream().filter(e -> due.getKey().endsWith(e.getKey())).findFirst().map(Map.Entry::getValue).orElse(List.of())) {
                if (left <= 0) break;
                SiteStage.give(SiteStage.player(server, run.crew.get(next++ % run.crew.size())), due.getKey(), Math.min(load, left));
                left -= load;
            }
            if (left > 0) SiteStage.give(SiteStage.player(server, run.crew.get(next++ % run.crew.size())), due.getKey(), left);
        }
        else for (var due : bill.entrySet()) {
            int load = !top ? Math.ceilDiv(due.getValue(), run.crew.size()) : due.getKey().equals("stone_bricks") ? 4 : due.getKey().endsWith("_log") ? 16 : 32;
            for (int left = due.getValue(); left > 0; left -= load)
                SiteStage.give(SiteStage.player(server, run.crew.get(next++ % run.crew.size())), due.getKey(), Math.min(load, left));
        }
        // One log more than the bill. A board lost under somebody's feet cost a log, and then the round measured luck and not time.
        if (knows(run)) run.crew.stream().map(a -> SiteStage.player(server, a)).filter(p -> SchematicSupply.held(p).containsKey("spruce_log"))
                .findFirst().ifPresent(p -> SiteStage.give(p, "spruce_log", 1));
        for (int i = 0; i < run.crew.size(); i++) {
            var p = SiteStage.player(server, run.crew.get(i));
            if (!top || i % 2 == 0 && !SchematicSupply.held(p).containsKey("stone_bricks")) SiteStage.give(p, "dirt", top ? 12 : 16);
        }
        LOG.info("LAB_PACE packs case={} bill={} {}", run.order.name, bill, run.crew.stream().map(a -> a.alias() + SchematicSupply.held(SiteStage.player(server, a))).toList());
    }

    private static void earth(EntityPlayerMPFake p) {
        int have = SchematicSupply.held(p).getOrDefault("dirt", 0);
        if (have < 24) SiteStage.give(p, "dirt", 64 - have);
    }

    /** A full pack of every material of the plan, and earth to climb on. Stands in for a chest at the elbow. */
    private static void stock(EntityPlayerMPFake p, SchematicPlan plan, Run run, int who) {
        var bill = new TreeMap<String, Integer>();
        boolean late = late(run), noLogs = run.latched >= 0 && run.age < run.latched + NO_LOGS || hill(run) && who % 3 != 0;
        for (var t : plan.targets) if ((!late || !burnt(t.item())) && !(noLogs && t.item().endsWith("_log")) && !(hill(run) && who % 3 == 0 && t.item().endsWith("_planks")))
            bill.merge(t.item(), t.units(), Integer::sum);
        if (!hill(run)) bill.put("dirt", 64);
        var held = SchematicSupply.held(p);
        bill.forEach((id, due) -> {
            int want = Math.min(64, due), have = held.getOrDefault(id, 0);
            if (have < Math.min(want, 24)) SiteStage.give(p, id, want - have);
        });
    }

    private static boolean hill(Run run) { return run.order.house.equals("latehill"); }

    /** Earth four blocks high over the north side of the plan and the yard before it. */
    private static Map<BlockPos, String> earthworks() {
        var out = new LinkedHashMap<BlockPos, String>();
        for (int x = -2; x < 28; x++) for (int z = -2; z <= 6; z++) for (int y = 0; y < 4; y++) out.put(new BlockPos(x, y, z), "minecraft:dirt");
        return out;
    }

    /** The ground floor and the yard from above, for a house that does not get finished: a digit is how many cells of the first four stand from below,
     * a letter a block in the lowest one that is neither earth nor of the plan. */
    private static void map(ServerLevel level, Run run) {
        var plan = house(run.order.house);
        for (int z = -4; z < 18; z++) {
            var row = new StringBuilder();
            for (int x = -4; x < 30; x++) {
                int up = 0;
                while (up < 4 && !level.getBlockState(run.origin.offset(x, up, z)).isAir()) up++;
                var low = level.getBlockState(run.origin.offset(x, 0, z));
                row.append(up == 0 ? "." : low.is(net.minecraft.world.level.block.Blocks.DIRT) || plan.containsKey(new BlockPos(x, 0, z)) ? String.valueOf(up)
                        : net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(low.getBlock()).getPath().substring(0, 1));
            }
            LOG.info("LAB_MAP case={} copy={} age={} z={} {}", run.order.name, run.order.copy, run.age, z, row);
        }
    }

    /** What stands beside the bank, and the bank. */
    private static Map<BlockPos, String> ditch(boolean earth) {
        var out = house("lateditch");
        if (earth) for (int x : new int[]{4, 9}) out.put(new BlockPos(x, 0, 1), "minecraft:dirt");
        else for (int x : new int[]{7, 9}) for (int y = 0; y < 4; y++) out.remove(new BlockPos(x, y, 1));
        // Nobody digs beyond the plan, so the bank runs round it on three sides. Only the open east end leads in, over the floor.
        for (int x = earth ? 0 : -2; x < 15; x++) for (int z = -2; z < 16; z++) for (int y = 0; y < 4; y++)
            if (x < 0 || z < 0 || z > 13 || x > 11 && (z < 1 || z > 12)) out.put(new BlockPos(x, y, z), "minecraft:dirt");
        return out;
    }

    /** When the first bricks come, how many at a time, and how long that takes. */
    private static final int BRICKS = 1_500, HILL_BRICKS = 3_000, BATCH = 10, EACH = 100;

    /** Ticks without a log in any pack. */
    private static final int NO_LOGS = 300;

    /** The logs go and the bricks come as soon as the first earth stands in a cell of the lowest course that a brick belongs in. */
    private static void latch(MinecraftServer server, Run run, SchematicPlan plan) {
        if (run.build == null || run.latched >= 0) return;
        var bricks = plan.targets.stream().filter(t -> t.y() == 0 && t.item().equals("stone_bricks")).map(t -> t.x() + ",0," + t.z() + "=").toList();
        var lent = run.build.standing(600).stream().filter(line -> line.contains("=face") && bricks.stream().anyMatch(line::startsWith)).toList();
        if (lent.isEmpty()) return;
        run.latched = run.age;
        int due = plan.targets.stream().filter(t -> t.item().equals("stone_bricks")).mapToInt(SchematicPlan.Target::units).sum();
        for (var agent : run.crew) {
            var p = SiteStage.player(server, agent);
            for (int slot = 0; slot < p.getInventory().getContainerSize(); slot++)
                if (p.getInventory().getItem(slot).is(net.minecraft.tags.ItemTags.LOGS)) p.getInventory().setItem(slot, net.minecraft.world.item.ItemStack.EMPTY);
            SiteStage.give(p, "stone_bricks", Math.ceilDiv(due + BATCH, run.crew.size()));
            if (agent == run.crew.getFirst() && plan.targets.stream().anyMatch(t -> t.item().equals("furnace"))) SiteStage.give(p, "furnace", 2);
        }
        LOG.info("LAB_LATCH case={} copy={} age={} lent={}", run.order.name, run.order.copy, run.age, lent);
    }

    private static boolean late(Run run) { return run.order.house.startsWith("late"); }
    private static boolean burnt(String item) { return item.equals("stone_bricks") || item.equals("furnace"); }

    /** Ten bricks in the pack of one builder after the other, until the bill is there with one batch to spare, and the furnaces with the
     * first ones. Every 500 ticks a line says how much of the house stands with and without them. */
    private static void bricks(MinecraftServer server, Run run, SchematicPlan plan) {
        int due = plan.targets.stream().filter(t -> t.item().equals("stone_bricks")).mapToInt(SchematicPlan.Target::units).sum();
        int first = hill(run) ? HILL_BRICKS : BRICKS, turn = (run.age - first) / EACH;
        if (run.age >= first && run.age % EACH == 0 && turn * BATCH < due + BATCH) {
            var p = SiteStage.player(server, run.crew.get(turn % run.crew.size()));
            SiteStage.give(p, "stone_bricks", BATCH);
            if (turn == 0 && plan.targets.stream().anyMatch(t -> t.item().equals("furnace"))) SiteStage.give(p, "furnace", 2);
        }
        if (run.age > 0 && run.age % 500 == 0) {
            var level = server.overworld();
            long laid = plan.targets.stream().filter(t -> t.item().equals("stone_bricks") && level.getBlockState(run.origin.offset(t.x(), t.y(), t.z())).is(net.minecraft.world.level.block.Blocks.STONE_BRICKS)).count();
            long logs = plan.targets.stream().filter(t -> t.item().endsWith("_log") && level.getBlockState(run.origin.offset(t.x(), t.y(), t.z())).is(net.minecraft.tags.BlockTags.LOGS)).count();
            long earth = !hill(run) ? 0 : earthworks().keySet().stream().filter(at -> level.getBlockState(run.origin.offset(at)).is(net.minecraft.world.level.block.Blocks.DIRT)).count();
            LOG.info("LAB_LATE case={} copy={} age={} done={}/{} bricks={}/{} others={}/{} logs={} earth={} temporary={}", run.order.name, run.order.copy, run.age, run.build.verified(), run.build.total(),
                    laid, due, run.build.verified() - laid, run.build.total() - due, logs, earth, run.build.standing(600).size());
        }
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
            case "lodge", "parts", "top", "end", "eave", "post", "postup", "later", "latehill" -> TwinPlans.lodge().blocks().forEach((at, id) -> b.put(at, id));
            // Without the workshop. The lower cells of a door follow their upper ones.
            case "wing", "late", "latelatch", "lateditch", "lateearth" -> TwinPlans.lodge().blocks().forEach((at, id) -> { if (at.getX() <= 11 && !id.contains("chest")) b.put(at, id); });
            case "hut" -> { for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) for (int y = 0; y <= 4; y++) {
                boolean wall = x == 0 || z == 0 || x == 8 || z == 8;
                if (y == 0 || y == 4 || wall && !(x == 4 && z == 0 && y <= 2)) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            } }
            case "keep" -> keep(b);
            case "beam" -> { for (int y = 0; y <= 9; y++) for (int x : new int[]{0, 21}) b.put(new BlockPos(x, y, 0), "minecraft:stone_bricks");
                for (int x = 1; x <= 20; x++) b.put(new BlockPos(x, 9, 0), "minecraft:spruce_log[axis=x]"); }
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
