package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Work under the floor of a building site, one plot for each case. {@code -PlabCase=receipt,lip} runs only those.
 * <ul>
 * <li>receipt: a lodge after a restart. Its receipt names three old temporary blocks two below the floor, two of them
 * under the finished floor and one in the ditch beside the wall, with snow on it.</li>
 * <li>lip: three floor tiles are missing under a standing wall. The gap below them shows only across a pit.</li>
 * <li>bank: the house stands against a hillside. Under its rear wall tiles and ground are missing, and the only view of
 * them is through the next row of the floor, which is open, too.</li>
 * <li>hollow: a third of the floor lies over a hollow two deep that one can walk into. The rest is on sound ground.</li>
 * <li>shelf: the same with a ledge that nobody can get under or see under.</li>
 * <li>poor: a gap in reach of everybody, and at first nobody has any earth.</li>
 * <li>snowed: the same with a layer of snow over the whole yard.</li>
 * <li>drifted: the gaps have three layers of snow in them, which no block goes into.</li>
 * <li>eave: after a restart an old support lies in a hollow beside the wall but inside the footprint, under snow.</li>
 * <li>cavity: under a lump of rock in the floor there is a hole that shows only once the rock is gone.</li>
 * <li>sound: flat ground. Nothing is to be filled and no earth is to be used.</li>
 * </ul>
 * Setup writes blocks and packs before the first tick of work. After that only the shipped builder acts.
 * The kind of job a worker has is read by reflection, so the same scene measures old and new code.
 */
public final class FoundationProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int FLOOR = -51;
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int EVERY = Integer.getInteger("olympus.test.labEvery", 400);
    private static final String ONLY = System.getProperty("olympus.test.labCase", "");
    private static final List<BlockPos> OLD = List.of(new BlockPos(26, -2, 5), new BlockPos(21, -2, 2), new BlockPos(20, -2, 1));

    private interface Setup { void lay(ServerLevel level, BlockPos at); }
    private record Case(String name, int w, int h, int l, int crew, int budget, Map<String, Integer> pack, Setup ground,
                        java.util.function.Predicate<BlockPos> standing, List<BlockPos> receipt) {}

    private static final class Run {
        final Case work;
        final BlockPos origin;
        final List<Agent> crew;
        final Map<Agent, Integer> again = new LinkedHashMap<>(), dirt = new LinkedHashMap<>();
        final Map<Integer, Integer> paid = new LinkedHashMap<>();
        final BitSet before = new BitSet();
        SchematicBuild build;
        int age = -80, builtAt = -1, fill, stale, failures;
        Run(Case work, BlockPos origin, List<Agent> crew) { this.work = work; this.origin = origin; this.crew = crew; }
    }

    private final ArrayDeque<Case> waiting = new ArrayDeque<>();
    private final List<Run> running = new ArrayList<>();
    private final ArrayDeque<Agent> free = new ArrayDeque<>();
    private final List<String> lines = new ArrayList<>(), wrong = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private Tasks tasks;
    private boolean ready;
    private int ticks, plots;

    /** A floor, walls round it up to the top and a doorway in the middle of the north wall. */
    private static boolean plank(Case c, BlockPos at) {
        // The last two columns of this one lie under the eaves only.
        if (c.name.equals("eave")) return at.getX() < 7 ? at.getY() == 0 || at.getX() == 0 || at.getZ() == 0 && (at.getX() != 3 || at.getY() == 2)
                || at.getX() == 6 || at.getZ() == 6 : at.getY() == 2;
        if (at.getY() == 0) return true;
        if (at.getX() == c.w / 2 && at.getZ() == (c.name.equals("bank") ? c.l - 1 : 0) && at.getY() < 3) return false;
        return at.getX() == 0 || at.getZ() == 0 || at.getX() == c.w - 1 || at.getZ() == c.l - 1;
    }

    private static List<Case> cases() {
        var kit = Map.of("oak_planks", 192, "dirt", 32);
        var all = new ArrayList<Case>();
        all.add(new Case("receipt", 26, 4, 13, 5, 3000, kit, (level, at) -> {
            fill(level, at.offset(26, -2, 4), at.offset(26, -1, 6), Blocks.AIR.defaultBlockState());
            for (var old : OLD) level.setBlock(at.offset(old), Blocks.DIRT.defaultBlockState(), 2);
            level.setBlock(at.offset(26, -1, 5), Blocks.SNOW.defaultBlockState(), 2);
        }, at -> at.getY() < 3, OLD));
        all.add(new Case("lip", 9, 4, 7, 3, 2400, kit, (level, at) -> {
            fill(level, at.offset(2, -4, -4), at.offset(6, -1, -1), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(2, -1, 0), at.offset(3, -1, 0), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(5, -1, 0), at.offset(6, -1, 0), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(2, 0, 0), at.offset(3, 0, 0), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(5, 0, 0), at.offset(6, 0, 0), Blocks.AIR.defaultBlockState());
        }, at -> at.getY() < 3 && !(at.getY() == 0 && at.getZ() == 0 && at.getX() >= 2 && at.getX() <= 6 && at.getX() != 4), List.of()));
        all.add(new Case("bank", 9, 4, 7, 3, 2400, kit, (level, at) -> {
            fill(level, at.offset(-2, 0, -4), at.offset(10, 4, -1), Blocks.DIRT.defaultBlockState());
            fill(level, at.offset(2, -1, 0), at.offset(6, -1, 0), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(2, 0, 0), at.offset(6, 0, 1), Blocks.AIR.defaultBlockState());
        }, at -> at.getY() < 3 && !(at.getY() == 0 && at.getZ() <= 1 && at.getX() >= 2 && at.getX() <= 6), List.of()));
        Setup hollow = (level, at) -> {
            fill(level, at.offset(-5, -2, -3), at.offset(5, -1, 11), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(-6, -1, -3), at.offset(-6, -1, 11), Blocks.AIR.defaultBlockState());
        };
        all.add(new Case("hollow", 15, 3, 9, 4, 6000, Map.of("oak_planks", 192, "dirt", 64), hollow, at -> false, List.of()));
        all.add(new Case("shelf", 15, 3, 9, 4, 6000, Map.of("oak_planks", 192, "dirt", 64), (level, at) -> {
            hollow.lay(level, at);
            // A hole three deep in the bottom of the hollow, and a ledge over half of it.
            fill(level, at.offset(1, -4, 2), at.offset(4, -3, 6), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(3, -2, 2), at.offset(4, -2, 6), Blocks.DIRT.defaultBlockState());
        }, at -> false, List.of()));
        all.add(new Case("poor", 7, 3, 7, 2, 4000, Map.of("oak_planks", 128), (level, at) ->
                fill(level, at.offset(2, -1, 2), at.offset(4, -1, 3), Blocks.AIR.defaultBlockState()), at -> false, List.of()));
        all.add(new Case("snowed", 7, 3, 7, 2, 4000, Map.of("oak_planks", 128), (level, at) -> {
            fill(level, at.offset(2, -1, 2), at.offset(4, -1, 3), Blocks.AIR.defaultBlockState());
            for (var snow : BlockPos.betweenClosed(-36, 0, -40, 42, 0, 46))
                if (snow.getX() < 0 || snow.getZ() < 0 || snow.getX() > 6 || snow.getZ() > 6)
                    level.setBlock(at.offset(snow), Blocks.SNOW.defaultBlockState(), 2);
        }, at -> false, List.of()));
        all.add(new Case("drifted", 7, 3, 7, 2, 4000, Map.of("oak_planks", 128, "dirt", 32), (level, at) -> {
            fill(level, at.offset(2, -1, 2), at.offset(4, -1, 3), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(2, -1, 2), at.offset(4, -1, 3), Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3));
        }, at -> false, List.of()));
        all.add(new Case("eave", 10, 3, 7, 3, 3000, Map.of("oak_planks", 128, "dirt", 32), (level, at) -> {
            fill(level, at.offset(8, -2, 1), at.offset(9, -1, 2), Blocks.AIR.defaultBlockState());
            level.setBlock(at.offset(8, -2, 1), Blocks.COBBLESTONE.defaultBlockState(), 2);
            level.setBlock(at.offset(8, -1, 1), Blocks.SNOW.defaultBlockState(), 2);
        }, at -> at.getY() < 2, List.of(new BlockPos(8, -2, 1))));
        all.add(new Case("cavity", 7, 3, 7, 2, 3000, Map.of("oak_planks", 128, "dirt", 32, "wooden_pickaxe", 1), (level, at) -> {
            fill(level, at.offset(2, -2, 2), at.offset(4, -2, 4), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(3, -1, 3), at.offset(3, -1, 3), Blocks.AIR.defaultBlockState());
            level.setBlock(at.offset(3, 0, 3), Blocks.COBBLESTONE.defaultBlockState(), 2);
        }, at -> false, List.of()));
        all.add(new Case("sound", 7, 3, 7, 2, 2400, Map.of("oak_planks", 128, "dirt", 32), (level, at) -> {}, at -> false, List.of()));
        var names = List.of(ONLY.split(","));
        var some = ONLY.isEmpty() ? all : all.stream().filter(c -> names.contains(c.name)).toList();
        // A crew never works the same way twice.
        var many = new ArrayList<Case>();
        for (int copy = 0; copy < Integer.getInteger("olympus.test.labCopies", 1); copy++) many.addAll(some);
        return many;
    }

    @Override public int limit() { return 120_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("foundation.json"));
            waiting.addAll(cases());
            check(!waiting.isEmpty(), "No such case " + ONLY);
            int hands = Math.max(waiting.stream().mapToInt(Case::crew).max().orElse(1), Math.min(25, waiting.stream().mapToInt(Case::crew).sum()));
            for (int i = 0; i < hands; i++) {
                String name = Roster.SLOTS.get(i);
                command.accept("spawn " + name);
                free.add(new Agent(name, name));
            }
            return false;
        }
        // Joining takes real time, whatever the tick rate is.
        if (!ready) {
            if (free.stream().anyMatch(agent -> player(server, agent) == null || !player(server, agent).onGround())) return false;
            for (var agent : free) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
            ready = true;
        }
        for (var it = waiting.iterator(); it.hasNext(); ) {
            var next = it.next();
            if (free.size() < next.crew) continue;
            it.remove();
            var crew = new ArrayList<Agent>();
            for (int i = 0; i < next.crew; i++) crew.add(free.removeFirst());
            var run = new Run(next, new BlockPos(200 + 80 * plots++, FLOOR, 0), crew);
            running.add(run);
            for (int i = 0; i < crew.size(); i++) put(player(server, crew.get(i)), run.origin.offset(1 + 2 * i, 0, next.name.equals("bank") ? next.l + 7 : -8));
        }
        for (var it = running.iterator(); it.hasNext(); ) {
            var run = it.next();
            if (advance(server, level, run)) continue;
            free.addAll(run.crew);
            it.remove();
        }
        if (!running.isEmpty() || !waiting.isEmpty()) return false;
        lines.stream().sorted().forEach(LOG::info);
        LOG.info("LAB_RESULT foundation cases={} wrong={}", lines.size(), wrong);
        check(REPORT || wrong.isEmpty(), "Foundation work: " + wrong);
        return true;
    }

    private boolean advance(MinecraftServer server, ServerLevel level, Run run) {
        var c = run.work;
        run.age++;
        if (run.age == -40) {
            // The plan's standing part first, then the ground the case asks for.
            for (var at : BlockPos.betweenClosed(0, 0, 0, c.w - 1, c.h - 1, c.l - 1))
                if (plank(c, at) && c.standing.test(at)) level.setBlock(run.origin.offset(at), planks(), 2);
            c.ground.lay(level, run.origin);
            for (var agent : run.crew) {
                var p = player(server, agent);
                p.getInventory().clearContent();
                c.pack.forEach((id, count) -> give(p, id, count));
                p.setHealth(p.getMaxHealth());
            }
            return true;
        }
        if (run.age < 0) return true;
        if (run.age == 0) {
            var plan = analyze(c);
            SchematicArchive.Site receipt = null;
            if (!c.receipt.isEmpty()) {
                var verified = new BitSet();
                for (int t = 0; t < plan.targets.size(); t++) {
                    var target = plan.targets.get(t);
                    if (c.standing.test(new BlockPos(target.x(), target.y(), target.z()))) verified.set(t);
                }
                // What the shift before the restart wrote down: the finished cells and its temporary blocks.
                receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, run.origin.getX(), run.origin.getY(), run.origin.getZ(),
                        plan.width(), plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(verified),
                        c.receipt.stream().map(run.origin::offset).map(b -> List.of(b.getX(), b.getY(), b.getZ())).toList(), false, true);
            }
            run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, archive, recipes, receipt);
            tasks.claims().reserveYard(run.build, run.build.area());
            for (var agent : run.crew) {
                run.dirt.put(agent, soil(player(server, agent)));
                start(server, run, agent);
            }
            return true;
        }
        for (var agent : run.crew) {
            var p = player(server, agent);
            check(p != null && p.isAlive(), "Lost " + c.name + "/" + agent.alias());
            p.getFoodData().setFoodLevel(20);
            if (run.again.getOrDefault(agent, -1) == run.age) {
                run.build.transfer(agent, agent);
                start(server, run, agent);
            }
        }
        for (var job : jobs(run.build)) {
            if (job.startsWith("FILL")) run.fill++;
            else if (Integer.parseInt(job.split(" ")[1]) < FLOOR && (job.startsWith("CLEAR") || job.startsWith("REMOVE"))) run.stale++;
        }
        if (run.age % 300 == 0 && run.age <= 1200) run.paid.put(run.age, run.build.stats().paid());
        if (run.age % EVERY == 0) LOG.info("LAB_PROGRESS case={} age={} status=\"{}\" jobs={} crew={}", c.name, run.age, run.build.status(),
                jobs(run.build), run.build.actions());
        if (run.build.built() && run.builtAt < 0) run.builtAt = run.age;
        if (run.builtAt < 0 && run.age < c.budget) return true;
        finish(server, level, run);
        return false;
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, player(server, agent), UUID.randomUUID(), run.build.member(agent), result -> {
            run.build.finished(result);
            if (result.status().equals("succeeded") || run.build.built() || !run.build.active()) return;
            // The manager sends a builder again after a failed shift.
            run.failures++;
            run.again.put(agent, run.age + 60);
        });
    }

    private void finish(MinecraftServer server, ServerLevel level, Run run) {
        var c = run.work;
        var stats = run.build.stats();
        int dirt = 0, under = 0, open = 0, cut = 0;
        for (var agent : run.crew) dirt += soil(player(server, agent)) - run.dirt.get(agent);
        for (var cell : stats.cells(run.origin, 4096).split(" ")) {
            if (cell.isEmpty()) continue;
            var parts = cell.split("[,x]");
            if (Integer.parseInt(parts[1]) < 0) under += Integer.parseInt(parts[3]);
        }
        for (var at : BlockPos.betweenClosed(0, 0, 0, c.w - 1, 0, c.l - 1)) {
            if (plank(c, at) && level.getBlockState(run.origin.offset(at).below()).canBeReplaced()) open++;
            if (plank(c, at) && c.standing.test(at.immutable()) && !level.getBlockState(run.origin.offset(at)).equals(planks())) cut++;
        }
        var old = OLD.stream().map(at -> BuiltInRegistries.BLOCK.getKey(level.getBlockState(run.origin.offset(at)).getBlock()).getPath()).toList();
        int left = c.name.equals("receipt") ? 0 : (int) c.receipt.stream().filter(at -> !level.getBlockState(run.origin.offset(at)).isAir()).count();
        String line = String.format(Locale.ROOT, "LAB_CASE %-8s built=%-5s ticks=%d done=%d/%d paid=%s below=%d fillTicks=%d staleTicks=%d workerTicks=%d "
                        + "dirt=%d openUnder=%d left=%d failures=%d %s%s", c.name, run.build.built(), run.age, run.build.verified(), run.build.total(), run.paid,
                under, run.fill, run.stale, run.age * run.crew.size(), dirt, open, left, run.failures, c.receipt.isEmpty() ? "" : "old=" + old + " ",
                stats.line(run.origin));
        LOG.info(line);
        lines.add(line);
        if (!run.build.built()) wrong.add(c.name + " unfinished: " + run.build.open(12));
        if (cut > 0) wrong.add(c.name + " took " + cut + " finished tiles out");
        // A pillar or a temporary face costs earth, too. Those come down again.
        if (c.name.equals("sound") && run.fill != 0) wrong.add("sound ground cost " + run.fill + " worker ticks");
        // The first one lies in the yard. When the house is done the crew may try four times to take it away. The others carry the floor.
        if (c.name.equals("receipt") && (under > 4 || !old.subList(1, old.size()).stream().allMatch("dirt"::equals)))
            wrong.add("old blocks under the floor were put off " + under + " times, now " + old);
        if (List.of("lip", "bank", "hollow", "poor", "snowed", "drifted", "cavity").contains(c.name) && open > 0) wrong.add(c.name + " left " + open + " tiles without ground");
        if (left > 0) wrong.add(c.name + " left " + left + " old supports");
        run.build.pause();
        for (var agent : run.crew) tasks.cancel(agent, player(server, agent));
    }

    /** What every worker has claimed: "KIND y". */
    private static List<String> jobs(SchematicBuild build) {
        try {
            var out = new ArrayList<String>();
            for (var worker : (List<?>) field(SchematicBuild.class, "members").get(build)) {
                var job = field(worker.getClass(), "job").get(worker);
                if (job == null) continue;
                out.add(method(job.getClass(), "kind").invoke(job) + " " + ((BlockPos) method(job.getClass(), "pos").invoke(job)).getY());
            }
            return out;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> type, String name) throws ReflectiveOperationException {
        var method = type.getDeclaredMethod(name);
        method.setAccessible(true);
        return method;
    }

    private static int soil(EntityPlayerMPFake p) { return p.getStats().getValue(Stats.ITEM_USED, Items.DIRT); }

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

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, BlockState state) {
        for (var pos : BlockPos.betweenClosed(from, to)) level.setBlock(pos.immutable(), state, 2);
    }

    private static BlockState planks() { return Blocks.OAK_PLANKS.defaultBlockState(); }

    private SchematicPlan analyze(Case c) {
        var cells = new short[c.w * c.h * c.l];
        int blocks = 0;
        for (var at : BlockPos.betweenClosed(0, 0, 0, c.w - 1, c.h - 1, c.l - 1)) if (plank(c, at)) {
            cells[(at.getY() * c.l + at.getZ()) * c.w + at.getX()] = 1;
            blocks++;
        }
        var model = new SchematicFile.Model("schem", c.w, c.h, c.l, List.of("minecraft:air", "minecraft:oak_planks"), cells, blocks, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("ground-" + c.name, model, recipes, Map.of());
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
