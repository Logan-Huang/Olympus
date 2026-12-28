package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Somebody is called home from the crown of a large oak, thirty blocks from the site ({@code -PsiteLab=CalledFellerProbe}). Everybody works alone at
 * two large oaks of its own. Each pair of trees is felled twice: once the call waits until the tree is down, once the rest of it is left for later. Then
 * the same resident has nothing else to do and asks the book of trees for work, as after a house. It fails when somebody who may leave the tree does not
 * come home, gets hurt, writes down logs that are not there, or when a log of a begun tree still stands in the end.
 *
 * <p>{@code -PlabCase=limb}: the call comes when three logs or fewer are left, out of reach from the trunk, and the first step of a second pole under them
 * stands. At the lodge r6-n51a that pole went up eleven blocks after the call. It fails when somebody who may leave the tree climbs on.
 *
 * <p>{@code -PlabCase=large}: nobody calls. Three small oaks and one large one stand there for a load of thirty. Whoever has two trees in the pack leaves a
 * large one to others. It fails when somebody has seen that it is one and fells it all the same.
 */
public final class CalledFellerProbe implements SiteLab {
    private static final int FEET = SiteStage.FLOOR, AWAY = 30, APART = 144, LIMIT = 9_000, CALL = 12, REST = 600;
    private static final boolean LIMB = "limb".equals(System.getProperty("olympus.test.labCase")), LARGE = "large".equals(System.getProperty("olympus.test.labCase"));
    private static final int LOAD = LARGE ? 30 : 24;
    private static final int CREW = Integer.getInteger("olympus.test.labCrew", 4), RUNS = Integer.getInteger("olympus.test.labRuns", 3);

    private record Load(int run, boolean later) {}

    /** What a builder is asked for on the way, with nobody else on the site. */
    private enum Alone implements SiteErrand.Needs {
        ALONE;
        @Override public boolean needs(String item) { return false; }
        @Override public int smelting(String product) { return 0; }
        @Override public SiteKiln.Row kilns() { return null; }
        @Override public Skill approve(EntityPlayerMPFake p, Skill step, int count) { return step; }
        @Override public void begun(EntityPlayerMPFake p, Skill step) {}
        @Override public void report(EntityPlayerMPFake p, Skill step, Skill.Outcome outcome) {}
        @Override public boolean axe(EntityPlayerMPFake p, int logs) { return false; }
    }

    private static final class Lane {
        final Agent agent;
        final BlockPos mark;
        final List<List<BlockPos>> trees = new ArrayList<>();
        Load load;
        SiteErrand trip;
        Skill finish;
        String end, state;
        int settle, ticks, called, height, had, idle, finishing, visits, home, brought, climbed;
        /** The foot of the large oak, whether a look has shown its limbs, and the logs in the pack when it was begun. */
        BlockPos large;
        boolean shown;
        int begun;
        float health;
        Lane(Agent agent, BlockPos mark) { this.agent = agent; this.mark = mark; }
    }

    private final List<Load> loads = new ArrayList<>();
    private final List<Lane> lanes = new ArrayList<>();
    private final List<String> faults = new ArrayList<>();
    private final int[] ticks = new int[2], count = new int[2];
    private boolean called;
    private int waited, next, over;

    @Override public int limit() { return 4_000 + 2 * RUNS * CREW * LIMIT; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!called) {
            called = true;
            for (int run = 0; run < RUNS * CREW; run++) for (boolean later : LARGE ? new boolean[] {true} : new boolean[] {false, true}) loads.add(new Load(run, later));
            for (int i = 0; i < CREW; i++) {
                var agent = new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i));
                lanes.add(new Lane(agent, new BlockPos(0, FEET, (i - CREW / 2) * APART)));
                command.accept("spawn " + agent.alias());
            }
            return false;
        }
        if (waited >= 0) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
            waited = -1;
            for (var lane : lanes) {
                command.accept("mode " + lane.agent.alias() + " manual");
                command.accept("combat " + lane.agent.alias() + " false");
            }
            server.tickRateManager().setTickRate(400);
            return false;
        }
        for (var lane : lanes) step(server, lane);
        if (over < loads.size()) return false;
        for (int later = 0; later < 2; later++) Olympus.LOG.info("LAB_RESULT scene=called later={} trips={} ticksFromTheCall={}", later == 1, count[later], ticks[later] / Math.max(1, count[later]));
        TwinStage.check(count[1] > 0, "Nobody was called in a tree");
        TwinStage.check(faults.isEmpty(), "Called home: " + faults);
        return true;
    }

    private void step(MinecraftServer server, Lane lane) {
        var p = SiteStage.player(server, lane.agent);
        TwinStage.check(p != null, lane.agent.alias() + " has left");
        var tasks = StockProbe.tasks();
        if (lane.load == null) {
            if (next == loads.size()) return;
            lane.load = loads.get(next++);
            stage(p, lane);
            lane.settle = 40;
            return;
        }
        if (lane.settle > 0 && --lane.settle > 0) return;
        lane.health = Math.min(lane.health, p.getHealth());
        if (lane.finish != null || lane.home > 0) {
            finish(p, tasks, lane);
            return;
        }
        if (lane.trip == null) {
            lane.trip = new SiteErrand(tasks, lane.agent, new SupplyPlan.Load(SupplyPlan.Work.GATHER, "oak_log", LOAD), List.of(), lane.mark.offset(3, 0, -5), lane.mark.offset(12, 8, 5), Alone.ALONE);
            var trip = lane.trip;
            tasks.start(lane.agent, p, UUID.randomUUID(), trip, done -> { if (lane.trip == trip) lane.end = done.status(); });
            return;
        }
        lane.ticks++;
        if (LARGE) {
            large(p, tasks, lane);
            return;
        }
        if (lane.called > 0) lane.climbed = Math.max(lane.climbed, p.getBlockY() - FEET - lane.height);
        if (lane.called == 0 && lane.trip.brought(p) >= CALL && tree(lane.trip) instanceof Treetops.Tree tree && (LIMB
                ? tree.moved() && !tree.steps.isEmpty() && !SmallOrder.leaves(tree.seen.size()) : SmallOrder.leaves(tree.seen.size()))) {
            lane.called = lane.ticks;
            lane.had = lane.trip.brought(p);
            lane.height = p.getBlockY() - FEET;
            if (lane.load.later) lane.trip.hurry();
            else lane.trip.recall();
        }
        if (lane.end == null && lane.ticks < LIMIT) return;
        if (lane.end == null) tasks.cancel(lane.agent, p);
        lane.home = Math.max(1, lane.ticks - lane.called);
        lane.brought = p.getInventory().countItem(Items.OAK_LOG);
        lane.state = "standing=" + standing(p, lane) + " page=" + page(p, lane, tasks);
        if (lane.called == 0) return;
        // The step that was under way when the call came may still be placed.
        if (LIMB && lane.load.later && lane.climbed > 1) faults.add(name(lane) + " climbed " + lane.climbed + " blocks after the call");
        ticks[lane.load.later ? 1 : 0] += lane.home;
        count[lane.load.later ? 1 : 0]++;
        if (lane.load.later && (!"succeeded".equals(lane.end) || Math.sqrt(p.blockPosition().distSqr(lane.mark)) > 16)) faults.add(name(lane) + " ended " + lane.end + " at " + p.blockPosition().subtract(lane.mark).toShortString());
    }

    /** The trip alone, until it is home or out of time. */
    private void large(EntityPlayerMPFake p, Tasks tasks, Lane lane) {
        if (peek(lane.trip, "child") instanceof MaterialTrip trip && peek(trip, "child") instanceof Gather gather) {
            if (lane.begun == 0 && peek(gather, "tree") instanceof Treetops.Tree tree && tree.root.distSqr(lane.large) <= 9) lane.begun = Math.max(1, lane.trip.brought(p));
            if (lane.begun == 0 && ((Survey) peek(gather, "survey")).large(lane.large)) lane.shown = true;
        }
        if (lane.end == null && lane.ticks < LIMIT) return;
        if (lane.end == null) tasks.cancel(lane.agent, p);
        lane.brought = p.getInventory().countItem(Items.OAK_LOG);
        Olympus.LOG.info("LAB_LARGE {} ended={} ticks={} brought={} shown={} begunWith={} health={}", name(lane), lane.end, lane.ticks, lane.brought, lane.shown, lane.begun, lane.health);
        ticks[1] += lane.ticks;
        count[1]++;
        if (lane.shown && lane.begun >= CALL) faults.add(name(lane) + " felled the large tree with " + lane.begun + " logs in the pack");
        if (!"succeeded".equals(lane.end)) faults.add(name(lane) + " ended " + lane.end);
        lane.load = null;
        over++;
    }

    /** Free after the house: it asks the book until that has had nothing for it for a while. */
    private void finish(EntityPlayerMPFake p, Tasks tasks, Lane lane) {
        lane.finishing++;
        if (lane.finish != null && tasks.busy(lane.agent) && lane.finishing < LIMIT) return;
        lane.finish = null;
        int left = standing(p, lane);
        if (left > 0 && lane.idle++ < REST && lane.finishing < LIMIT) {
            var job = tasks.claims().treetops.resume(p, tasks.claims());
            if (job == null) return;
            lane.idle = 0;
            lane.visits++;
            lane.finish = job;
            tasks.start(lane.agent, p, UUID.randomUUID(), job, done -> {});
            return;
        }
        if (tasks.busy(lane.agent)) tasks.cancel(lane.agent, p);
        Olympus.LOG.info("LAB_CALLED {} called={} had={} height={} climbed={} home={} brought={} {} finishing={} visits={} left={} health={}", name(lane), lane.called, lane.had, lane.height, lane.climbed, lane.home, lane.brought,
                lane.state, lane.finishing, lane.visits, left, lane.health);
        if (left > 0) faults.add(name(lane) + " leaves " + left + " logs standing");
        if (lane.load.later && lane.health < p.getMaxHealth()) faults.add(name(lane) + " got hurt");
        lane.load = null;
        over++;
    }

    private static String name(Lane lane) { return "run=" + lane.load.run + " agent=" + lane.agent.alias() + " later=" + lane.load.later; }

    /** Logs that still stand of the trees somebody has cut into. */
    private static int standing(EntityPlayerMPFake p, Lane lane) {
        int left = 0;
        for (var tree : lane.trees) {
            int stands = (int) tree.stream().filter(at -> p.level().getBlockState(at).is(BlockTags.LOGS)).count();
            if (stands < tree.size()) left += stands;
        }
        return left;
    }

    /** What the book says about these trees: logs in it with the stump, and how many of them do not stand there. */
    private String page(EntityPlayerMPFake p, Lane lane, Tasks tasks) {
        int logs = 0, wrong = 0;
        for (var tree : (List<?>) peek(tasks.claims().treetops, "pending")) {
            var found = (Treetops.Tree) tree;
            if (lane.trees.stream().noneMatch(t -> t.contains(found.root))) continue;
            var cells = new ArrayList<>(found.seen.keySet());
            if (found.base != null) cells.add(found.base);
            logs += cells.size();
            wrong += (int) cells.stream().filter(at -> !p.level().getBlockState(at).is(BlockTags.LOGS)).count();
        }
        if (lane.load.later && lane.called > 0 && (logs == 0 && standing(p, lane) > 0 || wrong > 0)) faults.add(name(lane) + " wrote down " + logs + " logs, " + wrong + " of them gone");
        return logs + "/" + wrong;
    }

    private static Treetops.Tree tree(SiteErrand errand) {
        return peek(errand, "child") instanceof MaterialTrip trip && peek(trip, "child") instanceof Gather gather ? (Treetops.Tree) peek(gather, "tree") : null;
    }

    private static Object peek(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException none) {
            throw new AssertionError(none);
        }
    }

    /** Test staging only: two fresh oaks, and the resident on its mark with an axe and bread. Both loads of a run get the same trees. */
    private static void stage(EntityPlayerMPFake p, Lane lane) {
        var level = p.level();
        var middle = lane.mark.offset(-AWAY - 8, 0, 0);
        for (var at : BlockPos.betweenClosed(middle.offset(-22, 0, -22), middle.offset(22, 30, 22)))
            if (!level.getBlockState(at).isAir()) level.setBlock(at.immutable(), Blocks.AIR.defaultBlockState(), 2 | 16);
        for (var at : BlockPos.betweenClosed(middle.offset(-22, -1, -22), middle.offset(22, -1, 22)))
            level.setBlock(at.immutable(), Blocks.GRASS_BLOCK.defaultBlockState(), 2 | 16);
        level.getEntitiesOfClass(ItemEntity.class, new AABB(middle).inflate(70)).forEach(ItemEntity::discard);
        ((List<?>) peek(StockProbe.tasks().claims().treetops, "pending")).removeIf(tree -> ((Treetops.Tree) tree).root.distSqr(middle) < 64 * 64);
        lane.trees.clear();
        var random = RandomSource.create(lane.load.run * 7919L + 26);
        if (LARGE) {
            grove(p, lane, middle, random);
            return;
        }
        for (int side = -1; side <= 1; side += 2) {
            var foot = middle.offset(random.nextInt(4), 0, side * (7 + random.nextInt(3)));
            var logs = plant(p, lane, true, random, foot);
            // One in some twenty has a limb like that. The same seed gives the same tree to both loads.
            for (int tries = 0; LIMB && !limb(logs, foot) && tries < 400; tries++) {
                for (var at : BlockPos.betweenClosed(foot.offset(-8, 0, -6), foot.offset(8, 30, 6)))
                    if (!level.getBlockState(at).isAir()) level.setBlock(at.immutable(), Blocks.AIR.defaultBlockState(), 2 | 16);
                logs = plant(p, lane, true, random, foot);
            }
            lane.trees.add(logs);
        }
        ready(p, lane);
    }

    /** Up to three logs, seven blocks up and higher, that no arm reaches from a pole in the trunk. */
    private static boolean limb(List<BlockPos> logs, BlockPos foot) {
        var out = logs.stream().filter(at -> Math.hypot(Math.max(0, Math.abs(at.getX() - foot.getX()) - .46), Math.max(0, Math.abs(at.getZ() - foot.getZ()) - .46)) > 3.9).toList();
        return !out.isEmpty() && out.size() <= SmallOrder.LAST && out.stream().allMatch(at -> at.getY() >= foot.getY() + 7);
    }

    private static List<BlockPos> plant(EntityPlayerMPFake p, Lane lane, boolean large, RandomSource random, BlockPos foot) {
        var level = p.level();
        StockProbe.tasks().claims().vision.givenUp.cut(foot);
        var feature = level.registryAccess().lookupOrThrow(Registries.FEATURE).getOrThrow(large ? TreeFeatures.FANCY_OAK : TreeFeatures.OAK).value();
        feature.place(level, level.getChunkSource().getGenerator(), random, foot);
        var logs = new ArrayList<BlockPos>();
        for (var at : BlockPos.betweenClosed(foot.offset(-7, 0, -7), foot.offset(7, 26, 7)))
            if (level.getBlockState(at).is(BlockTags.LOGS) && lane.trees.stream().noneMatch(t -> t.contains(at))) logs.add(at.immutable());
        return logs;
    }

    /** Three small oaks in front, and a large one behind them. */
    private static void grove(EntityPlayerMPFake p, Lane lane, BlockPos middle, RandomSource random) {
        for (int i = -1; i <= 1; i++)
            lane.trees.add(plant(p, lane, false, random, middle.offset(8 + random.nextInt(4), 0, 8 * i + random.nextInt(3))));
        lane.large = middle.offset(-6 - random.nextInt(8), 0, random.nextInt(13) - 6);
        lane.trees.add(plant(p, lane, true, random, lane.large));
        ready(p, lane);
    }

    private static void ready(EntityPlayerMPFake p, Lane lane) {
        lane.trip = null;
        lane.finish = null;
        lane.end = null;
        lane.ticks = lane.called = lane.idle = lane.finishing = lane.visits = lane.home = lane.had = lane.height = lane.climbed = lane.begun = 0;
        lane.shown = false;
        SiteStage.kit(p, Map.of("stone_axe", 1, "bread", 16));
        SiteStage.put(p, lane.mark);
        lane.health = p.getMaxHealth();
    }
}
