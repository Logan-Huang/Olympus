package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * How fast a crew gets its material. Nothing of the house stands, and wood, rock and sand lie around it untouched.
 * {@code -PlabCase=cottage} is the small house of 142 blocks, {@code hall} the western half of the lodge and {@code both}
 * the two side by side. {@code tail} is the same cottage up to its last twelve sandstones, and
 * {@code rest} the whole lodge from the state in which it was left once, 476 of 1,240 blocks. {@code -PlabCrew} residents carry tools and bread and nothing else. Everything after the start is
 * the shipped builder. {@code -PlabReport} prints the split of the crew's time, {@code -PlabTicks} is the budget.
 * {@code -PlabRuns} repeats it on the same ground: the scene puts the land back and the crew forgets what it has seen.
 */
public final class SupplyPaceProbe implements SiteLab {
    private static final int CREW = Integer.getInteger("olympus.test.labCrew", 10);
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 24_000);

    /** One building after the other in the same boot: {@code tail:4,rest:16:6000,hall}. */
    private record Case(String name, int crew, int budget) {
        static Case of(String text) {
            var part = text.split(":");
            return new Case(part[0], part.length > 1 ? Integer.parseInt(part[1]) : CREW, part.length > 2 ? Integer.parseInt(part[2]) : BUDGET);
        }
    }
    private static final List<Case> CASES = java.util.Arrays.stream(System.getProperty("olympus.test.labCase", "hall").split(",")).map(Case::of).toList();
    private static final float RATE = Float.parseFloat(System.getProperty("olympus.test.labRate", "400"));
    private static final int RUNS = Integer.getInteger("olympus.test.labRuns", 1);
    /** The land that is put back between two runs. */
    private static final BlockPos LOW = new BlockPos(-96, -57, -80), HIGH = new BlockPos(111, -26, 95);
    /** Between two progress lines, in ticks. */
    private static final int REPORT = 1_000, LOOK = 20;
    private static final int JOIN = 3_000;

    private static final class Site {
        final TwinStage.Order order;
        final List<Agent> crew;
        final CrewClock clock = new CrewClock();
        /** When the crew first had half, nine tenths and all of an item, laid blocks included. */
        final Map<String, int[]> reached = new LinkedHashMap<>();
        final Map<Object, Skill> steps = new IdentityHashMap<>();
        final Map<String, Integer> ends = new HashMap<>();
        /** Ticks in each step of a trip for material, all builders together. */
        final Map<String, Integer> trips = new HashMap<>();
        SchematicBuild build;
        int finished = -1, half = -1, most = -1;

        Site(TwinStage.Order order, List<Agent> crew) { this.order = order; this.crew = crew; }
    }

    private final List<Agent> crew = Roster.SLOTS.subList(0, CASES.stream().mapToInt(Case::crew).max().orElseThrow()).stream().map(slot -> new Agent(slot, slot)).toList();
    private Case now = CASES.getFirst();
    private final List<Site> sites = new ArrayList<>();
    private final Map<Agent, Integer> again = new HashMap<>();
    private Tasks tasks;
    private boolean called;
    private int waited, ticks, failures, furnaceTicks, litTicks, mostFurnaces;
    private long nanos;
    private int run = 1;
    private BlockState[] land;
    private final List<String> late = new ArrayList<>();

    @Override public int limit() { return RUNS * CASES.stream().mapToInt(c -> c.budget + 200).sum() + JOIN + 500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (!called) {
            called = true;
            server.tickRateManager().setTickRate(100);
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (sites.isEmpty()) {
            TwinStage.check(++waited < JOIN, "The crew did not join");
            if (!SiteStage.here(server, crew)) return false;
            for (var agent : crew) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
            stage(server, level);
            return false;
        }
        nanos += server.getTickTimesNanos()[Math.floorMod(server.getTickCount() - 1, server.getTickTimesNanos().length)];
        if (ticks == 0) for (var site : sites) {
            tasks.claims().reserveYard(site.build, site.build.area());
            for (var agent : site.crew) begin(server, site, agent);
        }
        ticks++;
        for (var site : sites) {
            for (var agent : site.crew) if (again.getOrDefault(agent, -1) == ticks && site.build.active()) {
                site.build.transfer(agent, agent);
                begin(server, site, agent);
            }
            if (site.finished >= 0) continue;
            endings(site);
            trips(site);
            site.clock.tick(site.build, level);
            if (ticks % LOOK == 0) reached(server, level, site);
            if (site.build.built()) finish(level, site);
        }
        if (ticks % LOOK == 0) furnaces(level);
        if (ticks % REPORT == 0) report(server, level);
        boolean done = sites.stream().allMatch(s -> s.finished >= 0);
        if (!done && ticks < now.budget) return false;
        for (var site : sites) result(server, level, site);
        for (var site : sites) if (site.finished < 0) late.add("run " + run + " " + now.name + " " + site.order.name() + " " + site.build.verified() + "/" + site.build.total());
        if (run < RUNS * CASES.size()) {
            now = CASES.get(run++ % CASES.size());
            again(server, level);
            return false;
        }
        TwinStage.check(late.isEmpty(), "TIMED OUT: " + late);
        return true;
    }

    /** The same land, the same places and an empty head for the next run. */
    private void again(MinecraftServer server, ServerLevel level) {
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        for (var site : sites) tasks.claims().releaseYard(site.build);
        int i = 0;
        for (var at : BlockPos.betweenClosed(LOW, HIGH)) {
            var was = land[i++];
            if (level.getBlockState(at) != was) level.setBlock(at.immutable(), was, net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
        }
        for (var entity : level.getEntities((net.minecraft.world.entity.Entity) null, net.minecraft.world.phys.AABB.encapsulatingFullBlocks(LOW, HIGH),
                e -> !(e instanceof net.minecraft.world.entity.player.Player))) entity.discard();
        forget(tasks.claims().vision.forage);
        forget(tasks.claims().loads);
        forget(Workshop.STATIONS);
        sites.clear();
        again.clear();
        ticks = failures = furnaceTicks = litTicks = mostFurnaces = 0;
        nanos = 0;
        stage(server, level);
    }

    private static void forget(Object memory) {
        for (var field : memory.getClass().getDeclaredFields()) if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
            Object value = TwinSitesProbe.field(memory.getClass(), memory, field.getName());
            if (value instanceof Map<?, ?> map) map.clear();
            else if (value instanceof java.util.Set<?> set) set.clear();
        }
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        tasks = StockProbe.tasks();
        var recipes = SchematicRecipes.capture(server);
        if (land == null) {
            TwinStage.supplies(level, true);
            for (int x = LOW.getX(); x <= HIGH.getX(); x += 16) for (int z = LOW.getZ(); z <= HIGH.getZ(); z += 16) level.getChunkAt(new BlockPos(x, LOW.getY(), z));
            var cells = new ArrayList<BlockState>();
            for (var at : BlockPos.betweenClosed(LOW, HIGH)) cells.add(level.getBlockState(at));
            land = cells.toArray(BlockState[]::new);
        }
        boolean standing = now.name.equals("tail") || now.name.equals("rest");
        var hall = now.name.equals("rest") ? TwinStage.lodge(server) : now.name.equals("cottage") || standing ? null : TwinStage.order(server, hall(), TwinStage.LODGE, Map.of());
        var cottage = now.name.equals("tail") ? TwinStage.cottage(server) : now.name.equals("hall") || standing ? null : TwinStage.order(server, TwinPlans.cottage(), now.name.equals("both") ? TwinStage.COTTAGE : TwinStage.LODGE, Map.of());
        int first = hall == null ? 0 : cottage == null ? now.crew : now.crew * 2 / 3;
        if (hall != null) sites.add(new Site(hall, crew.subList(0, first)));
        if (cottage != null) sites.add(new Site(cottage, crew.subList(first, now.crew)));
        if (standing) TwinStage.raise(level, sites.getFirst().order);
        TwinStage.check(!sites.isEmpty() && sites.stream().noneMatch(s -> s.crew.isEmpty()), "Unknown case " + now);
        var orders = sites.stream().map(s -> s.order).toList();
        TwinStage.solvable(orders, TwinStage.raw(level, orders), true);
        TwinStage.gather(level, crew.stream().map(a -> SiteStage.player(server, a)).toList(), 1);
        for (var agent : crew) TwinStage.tools(SiteStage.player(server, agent));
        for (var site : sites) {
            site.build = new SchematicBuild(site.order.plan(), site.order.origin(), site.crew, tasks, new SchematicArchive(Path.of("pace-" + run + "-" + site.order.name() + ".json")), recipes, null);
            Olympus.LOG.info("LAB_START run={} case={} site={} blocks={} crew={} bill={} raw={}", run, now.name, site.order.name(), site.build.total(), site.crew.size(),
                    site.order.plan().bill, SchematicMaterials.plan(site.order.plan().bill, Map.of(), SchematicPlan.executable(recipes), SchematicPlan.SOURCES, SchematicPlan.SKILLS).gather());
        }
        server.tickRateManager().setTickRate(RATE);
    }

    /** The twelve western columns of the lodge: floor, workshop, two floors of wall with their windows, and the roof over them. */
    private static SchematicProbe.Spec hall() {
        var whole = TwinPlans.lodge();
        var part = new LinkedHashMap<BlockPos, String>();
        whole.blocks().forEach((at, block) -> { if (at.getX() < 12) part.put(at, block); });
        return new SchematicProbe.Spec("Twin-hall", 12, 12, whole.l(), part);
    }

    private void begin(MinecraftServer server, Site site, Agent agent) {
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), site.build.member(agent), result -> {
            site.build.finished(result);
            if (result.status().equals("succeeded") || !site.build.active()) return;
            // The manager sends a builder again after a failed shift.
            failures++;
            again.put(agent, ticks + 60);
        });
    }

    /** A child ends inside one tick. What it said last tells why a trip came back empty. */
    private void endings(Site site) {
        List<Object> members = TwinSitesProbe.field(SchematicBuild.class, site.build, "members");
        for (var worker : members) {
            Skill now = TwinSitesProbe.field(worker.getClass(), worker, "child"), was = site.steps.get(worker);
            if (was == now) continue;
            if (now == null) site.steps.remove(worker);
            else site.steps.put(worker, now);
            if (was == null || was.getClass().getSimpleName().matches("Hop|Follow|SchematicPillar|SchematicBreak")) continue;
            String end = String.valueOf(was.detail()).replaceAll("-?\\d+(, ?-?\\d+)*", "*");
            site.ends.merge(was.getClass().getSimpleName() + ": " + (end.length() > 90 ? end.substring(0, 90) : end), 1, Integer::sum);
        }
    }

    /** Where the time of a trip goes: the errand, the trip and the tree or the rock, down to the step each of them is at. */
    private void trips(Site site) {
        List<Object> members = TwinSitesProbe.field(SchematicBuild.class, site.build, "members");
        for (var worker : members) if (TwinSitesProbe.<Skill>field(worker.getClass(), worker, "child") instanceof SiteErrand errand) {
            var state = new StringBuilder(errand.load().work() + " " + errand.load().item() + (errand.load().quick() ? " quick" : ""));
            Object skill = peek(errand, "child");
            for (int depth = 0; skill != null && depth < 4; depth++) {
                state.append(" > ").append(skill.getClass().getSimpleName());
                Object stage = peek(skill, "stage"), step = peek(skill, "step"), child = peek(skill, "child");
                if (stage instanceof Enum<?>) state.append('.').append(stage);
                if (step instanceof Enum<?>) state.append('.').append(step);
                skill = child instanceof Skill ? child : step instanceof Skill ? step : null;
            }
            site.trips.merge(state.toString(), 1, Integer::sum);
        }
    }

    private static Object peek(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException none) {
            return null;
        }
    }

    /** What the crew has of its bill, wherever it is. Read from the world by the scene alone. */
    private Map<String, Integer> stock(MinecraftServer server, ServerLevel level, Site site) {
        var have = new HashMap<String, Integer>();
        for (var agent : site.crew) SchematicSupply.held(SiteStage.player(server, agent)).forEach((id, n) -> have.merge(id, n, Integer::sum));
        for (var entity : entities(level)) if (entity instanceof ChestBlockEntity chest) for (int i = 0; i < chest.getContainerSize(); i++)
            if (!chest.getItem(i).isEmpty()) have.merge(MenuActions.read(chest.getItem(i)).id(), chest.getItem(i).getCount(), Integer::sum);
        return have;
    }

    private void reached(MinecraftServer server, ServerLevel level, Site site) {
        var have = stock(server, level, site);
        int laid = site.build.verified(), total = site.build.total();
        if (site.half < 0 && laid * 2 >= total) site.half = ticks;
        if (site.most < 0 && laid * 10 >= total * 9) site.most = ticks;
        var due = site.build.due();
        site.order.plan().bill.forEach((item, all) -> {
            var marks = site.reached.computeIfAbsent(item, i -> new int[]{-1, -1, -1});
            int got = all - due.getOrDefault(item, 0) + have.getOrDefault(item, 0);
            if (marks[0] < 0 && got * 2 >= all) marks[0] = ticks;
            if (marks[1] < 0 && got * 10 >= all * 9) marks[1] = ticks;
            if (marks[2] < 0 && got >= all) marks[2] = ticks;
        });
    }

    private static List<net.minecraft.world.level.block.entity.BlockEntity> entities(ServerLevel level) {
        var found = new ArrayList<net.minecraft.world.level.block.entity.BlockEntity>();
        for (int x = -4; x <= 5; x++) for (int z = -4; z <= 5; z++) if (level.hasChunk(x, z)) found.addAll(level.getChunk(x, z).getBlockEntities().values());
        return found;
    }

    private void furnaces(ServerLevel level) {
        int all = 0;
        for (var entity : entities(level)) if (entity instanceof FurnaceBlockEntity && entity.getBlockState().is(Blocks.FURNACE)) {
            all++;
            if (entity.getBlockState().getValue(BlockStateProperties.LIT)) litTicks += LOOK;
        }
        furnaceTicks += all * LOOK;
        mostFurnaces = Math.max(mostFurnaces, all);
    }

    private void finish(ServerLevel level, Site site) {
        var wrong = TwinStage.wrong(level, site.order);
        TwinStage.check(wrong.isEmpty(), site.order.name() + " reported built with wrong=" + wrong);
        site.finished = ticks;
        Olympus.LOG.info("LAB_FINISHED run={} site={} tick={}", run, site.order.name(), ticks);
    }

    private void report(MinecraftServer server, ServerLevel level) {
        for (var site : sites) if (site.finished < 0) {
            var have = new TreeMap<>(stock(server, level, site));
            have.keySet().removeIf(id -> List.of("bread", "iron_pickaxe", "iron_sword", "stone_axe", "stone_shovel").contains(id));
            Olympus.LOG.info("LAB_PACE site={} tick={} laid={}/{} due={} stock={} {} doing={}", site.order.name(), ticks, site.build.verified(), site.build.total(),
                    new TreeMap<>(site.build.due()), have, site.build.stats().line(site.build.origin), site.build.actions());
        }
    }

    private void result(MinecraftServer server, ServerLevel level, Site site) {
        var stats = site.build.stats();
        Olympus.LOG.info("LAB_RESULT run={} case={} site={} crew={} {} laid={}/{} ticks={} half={} ninety={} longestGap={} failures={} furnaces={} furnaceTicks={} lit={} fetchTicks={} mspt={} time=\"{}\"",
                run, now.name, site.order.name(), site.crew.size(), site.finished >= 0 ? "FINISHED" : "TIMED_OUT", site.build.verified(), site.build.total(),
                site.finished >= 0 ? site.finished : ticks, site.half, site.most, stats.longestGap(), failures, mostFurnaces, furnaceTicks, litTicks,
                stats.spent(SiteStats.Use.FETCH), String.format(java.util.Locale.ROOT, "%.2f", nanos / 1e6 / ticks), stats.line(site.build.origin));
        site.reached.forEach((item, marks) -> Olympus.LOG.info("LAB_ITEM site={} item={} bill={} half={} ninety={} complete={}", site.order.name(), item,
                site.order.plan().bill.get(item), marks[0], marks[1], marks[2]));
        site.clock.lines(site.build).stream().filter(line -> !line.startsWith("row") || Boolean.getBoolean("olympus.test.labReport"))
                .forEach(line -> Olympus.LOG.info("LAB_TIME site={} {}", site.order.name(), line));
        Olympus.LOG.info("LAB_ENDS site={} {}", site.order.name(), site.ends.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey())).limit(40).map(e -> e.getKey() + " x" + e.getValue()).collect(Collectors.joining("; ")));
        site.trips.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey())).limit(40)
                .forEach(e -> Olympus.LOG.info("LAB_TRIP site={} ticks={} {}", site.order.name(), e.getValue(), e.getKey()));
        if (site.finished < 0) Olympus.LOG.info("LAB_OPEN site={} due={} open={} doing={}", site.order.name(), site.build.due(), site.build.open(16), site.build.actions());
    }
}
