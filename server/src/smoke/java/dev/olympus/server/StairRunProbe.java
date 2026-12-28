package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Up a mine by the stairs that the miner has cut itself. Each resident has a mine of its own and has been down there. A third of them has one straight stair of
 * 48 treads, a third one that turns every six treads, and a third one with a landing of four after every four treads. When a player ordered a house, 21 miners were
 * called up at once and needed 13 ticks for a tread, half a minute to two minutes in all.
 * {@code -PlabCase=trail} goes up as the crew does, in legs with a decision every 20 ticks between them. {@code -PlabCase=paths} follows the ground that it
 * remembers. {@code -PlabCase=gap} takes one tread out of the middle, for which everybody carries stones. {@code -PlabCase=aside} leads them eight blocks off the stair
 * in the middle of the way, as somebody was who had been helped out of a hole: they forgot the stair and cut a new way up for a minute or two.
 * {@code -PlabCase=filled} has a block on a tread in the middle: in turn a cobblestone that somebody laid to get up, one over the head where a mate has crossed
 * the stair, dirt, and gravel that has come down. Every second miner has a full pack, and every third one no pickaxe. {@code -PlabCase=dam} has a cobblestone there
 * that holds back water, which nobody knows for a step. It has to stay, and the stair dry. {@code -PlabCase=cave} is a miner who has lost the trail after
 * a fight and has begun a new one at the bottom: its entrance lies in the cave.
 * {@code -PlabCase=long} has 120 treads, as many as the miners at the diamonds have over them.
 * {@code -PlabCase=sunk} begins in the middle, where somebody has cut the block away from under a tread, and the miner stands in its place.
 * {@code -PlabCase=off} begins two cells beside the middle tread, in a niche, where the watch had set people down.
 * {@code -PlabCase=walled} and {@code flooded} have the climb run as a real job, under the eyes of {@link HoleWatch}, with a way of their own after two failures as
 * the crew has it. Three stones wall the stair off right above the middle, as miners lay them against water that comes down. Six of them stood before such a dam
 * on the way home, were taken for trapped, and came home a minute late or never. In the first case it is dry behind the dam, in the second a spring still runs
 * there. In {@code -PlabCase=mate} it does too, and somebody of the crew stands six treads below, so nobody may touch the dam. {@code -PlabCase=halt} has the same climb stop for 60 ticks in the middle of an open stair.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class StairRunProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int RISE = 48, LONG = 120, TIME = 2_400, STAND = 3;
    /** Ticks for each tread that nobody should need. */
    private static final double MOST = 10;
    private static final List<String> CASES = List.of((System.getProperty("olympus.test.labCase", "").isBlank() ? "trail,gap,aside,filled,dam,cave,sunk,off,long,halt,walled,flooded" : System.getProperty("olympus.test.labCase")).split(","));

    /** These run as jobs of the crew and not only as steps of this scene. */
    private static final java.util.Set<String> JOBS = java.util.Set.of("halt", "walled", "flooded", "mate");
    private static final List<String> WALLS = List.of("walled", "flooded", "mate");
    private static final int REST = 60;

    private static final class Run {
        final Agent agent;
        final List<BlockPos> treads;
        MineTrail trail = new MineTrail();
        int calls;
        Skill going;
        int there = -1, legs, failed;
        float health = 20;
        /** Walks off the stair once. */
        Walk led;
        boolean back;
        String why = "", filled = "";
        boolean works;
        Tasks.Completion done;
        int failures, turns, cuts;
        Run(Agent agent, List<BlockPos> treads) { this.agent = agent; this.treads = treads; }
    }

    private final List<Run> runs = new ArrayList<>();
    private Tasks tasks;
    private int ticks, age, turn;

    @Override public int limit() { return CASES.size() * (TIME + 1_000); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (runs.isEmpty()) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                int i = runs.size();
                var run = new Run(new Agent(slot, slot), treads(new BlockPos(200 + 96 * i, SiteStage.FLOOR, 40 + 400 * turn), i % 3, CASES.get(turn).equals("long") ? LONG : RISE));
                var room = new ArrayList<>(run.treads);
                if (CASES.get(turn).equals("aside")) room.addAll(aside(run.treads));
                if (JOBS.contains(CASES.get(turn))) hill(server, run.treads);
                cut(server, room);
                SiteStage.kit(SiteStage.player(server, run.agent), Map.of("cobblestone", 32, "stone_pickaxe", 1));
                runs.add(run);
            }
            age = 0;
            return false;
        }
        int down = runs.stream().mapToInt(r -> r.treads.size()).max().orElseThrow();
        // Down it goes a tread at a time, as if the resident had just cut it.
        if (age++ < down * STAND) {
            if ((age - 1) % STAND == 0) for (var run : runs) {
                int at = run.treads.size() - 1 - (age - 1) / STAND;
                if (at < 0) continue;
                var p = SiteStage.player(server, run.agent);
                SiteStage.put(p, run.treads.get(at));
                run.trail.record(p, run.treads.get(at));
            }
            return false;
        }
        int now = age - down * STAND - 20;
        if (now < 0) return false;
        if (now == 0 && CASES.get(turn).equals("gap"))
            for (var run : runs) server.overworld().setBlock(run.treads.get(run.treads.size() / 2).below(), Blocks.AIR.defaultBlockState(), 2);
        if (now == 0 && CASES.get(turn).equals("filled")) for (int i = 0; i < runs.size(); i++) fill(server, runs.get(i), i);
        if (now == 0 && CASES.get(turn).equals("dam")) for (var run : runs) {
            var tread = run.treads.get(run.treads.size() / 2);
            server.overworld().setBlock(tread, Blocks.COBBLESTONE.defaultBlockState(), 2);
            server.overworld().setBlock(tread.above(), Blocks.COBBLESTONE.defaultBlockState(), 2);
            server.overworld().setBlock(tread.above(2), Blocks.WATER.defaultBlockState(), 2);
        }
        if (now == 0 && CASES.get(turn).equals("sunk")) for (var run : runs) {
            var p = SiteStage.player(server, run.agent);
            int at = run.treads.size() / 2;
            run.trail = new MineTrail();
            for (int i = run.treads.size() - 1; i >= at; i--) run.trail.record(p, run.treads.get(i));
            server.overworld().setBlock(run.treads.get(at).below(2), Blocks.STONE.defaultBlockState(), 2);
            server.overworld().setBlock(run.treads.get(at).below(), Blocks.AIR.defaultBlockState(), 2);
            SiteStage.put(p, run.treads.get(at).below());
        }
        if (now == 0 && CASES.get(turn).equals("off")) for (var run : runs) {
            var p = SiteStage.player(server, run.agent);
            int at = run.treads.size() / 2;
            var tread = run.treads.get(at);
            var on = run.treads.get(at + 1).subtract(tread);
            var side = Direction.getApproximateNearest(on.getX(), 0, on.getZ()).getClockWise();
            for (int far = 1; far <= 2; far++) {
                var cell = tread.relative(side, far);
                server.overworld().setBlock(cell.below(), Blocks.STONE.defaultBlockState(), 2);
                for (int up = 0; up <= 2; up++) server.overworld().setBlock(cell.above(up), Blocks.AIR.defaultBlockState(), 2);
            }
            run.trail = new MineTrail();
            for (int i = run.treads.size() - 1; i > at; i--) run.trail.record(p, run.treads.get(i));
            SiteStage.put(p, tread.relative(side, 2));
        }
        if (now == 0 && WALLS.contains(CASES.get(turn))) for (var run : runs) wall(server, run.treads, !CASES.get(turn).equals("walled"));
        if (now == 0 && CASES.get(turn).equals("mate")) for (int i = 1; i < runs.size(); i += 2) {
            // Every second one stands on the stair of the one before, six treads below the dam.
            var up = runs.get(i - 1).treads;
            SiteStage.put(SiteStage.player(server, runs.get(i).agent), up.get(up.size() / 2 - 5));
            runs.get(i).there = 0;
        }
        if (now == 0 && CASES.get(turn).equals("cave")) for (var run : runs) {
            run.trail = new MineTrail();
            for (int i = 2; i >= 0; i--) run.trail.record(SiteStage.player(server, run.agent), run.treads.get(i));
        }
        boolean dam = CASES.get(turn).equals("dam");
        if (WALLS.contains(CASES.get(turn))) forget(server);
        for (var run : runs) advance(server, run, now);
        if (now < (dam ? 600 : TIME) && runs.stream().anyMatch(r -> r.there < 0)) return false;
        if (dam) {
            int broken = 0;
            for (var run : runs) {
                var tread = run.treads.get(run.treads.size() / 2);
                if (!server.overworld().getBlockState(tread).is(Blocks.COBBLESTONE) || !server.overworld().getBlockState(tread.above()).is(Blocks.COBBLESTONE)) broken++;
            }
            LOG.info("LAB_RESULT all case=dam broken={}/{} hurt={}", broken, runs.size(), runs.stream().filter(r -> r.health < 20).count());
            SiteStage.check(REPORT || broken == 0, broken + " dams taken out");
            for (var run : runs) if (run.going != null) run.going.stop(SiteStage.player(server, run.agent));
            runs.clear();
            return ++turn == CASES.size();
        }
        int slow = 0;
        for (int i = 0; i < runs.size(); i++) {
            var run = runs.get(i);
            double each = run.there < 0 ? 99 : (double) run.there / run.treads.size();
            if (each > MOST) slow++;
            LOG.info("LAB_RESULT who={} shape={} treads={} ticks={} each={} legs={} failed={} cuts={} hp={} at={} filled={} why={}", run.agent.alias(), List.of("straight", "turns", "landings").get(i % 3),
                    run.treads.size(), run.there, String.format(java.util.Locale.ROOT, "%.1f", each), run.legs, run.failed, run.cuts, run.health,
                    SiteStage.player(server, run.agent).blockPosition().subtract(run.treads.getFirst()).toShortString(), run.filled, run.why);
        }
        LOG.info("LAB_RESULT all case={} up={}/{} ticks={} treads={} hurt={} failed={} cuts={}", CASES.get(turn), runs.stream().filter(r -> r.there >= 0).count(), runs.size(),
                runs.stream().mapToInt(r -> r.there < 0 ? TIME : r.there).sum(), runs.stream().mapToInt(r -> r.treads.size()).sum(), runs.stream().filter(r -> r.health < 20).count(), runs.stream().mapToInt(r -> r.failed).sum(), runs.stream().mapToInt(r -> r.cuts).sum());
        if (WALLS.contains(CASES.get(turn))) {
            int wet = 0, stones = 0;
            float least = 20;
            for (var run : runs) {
                int at = run.treads.size() / 2 + 1;
                for (var tread : run.treads.subList(0, at)) if (!server.overworld().getFluidState(tread).isEmpty()) wet++;
                for (var stone : List.of(run.treads.get(at), run.treads.get(at).above())) if (!server.overworld().getBlockState(stone).isAir()) stones++;
                least = Math.min(least, SiteStage.player(server, run.agent).getHealth());
            }
            LOG.info("LAB_RESULT dams case={} wet={} stones={} least={}", CASES.get(turn), wet, stones, least);
        }
        for (var run : runs) tasks.cancel(run.agent, SiteStage.player(server, run.agent));
        SiteStage.check(REPORT || slow == 0, slow + " of " + runs.size() + " too slow, " + CASES.get(turn));
        runs.clear();
        return ++turn == CASES.size();
    }

    /** What stands in the way of the miners of this lane, laid as the crew lays it. */
    private void fill(MinecraftServer server, Run run, int i) {
        var p = SiteStage.player(server, run.agent);
        var level = server.overworld();
        int at = run.treads.size() / 2;
        var tread = run.treads.get(at);
        if (i % 4 == 1) {
            // Over the head of whoever jumps up to that tread.
            tread = run.treads.get(at - 1).above(2);
        }
        level.setBlock(tread, (i % 4 == 2 ? Blocks.DIRT : i % 4 == 3 ? Blocks.GRAVEL : Blocks.COBBLESTONE).defaultBlockState(), 2);
        if (i % 4 == 3) level.setBlock(tread.above(), Blocks.GRAVEL.defaultBlockState(), 2);
        else TrailWalk.stone(p, tread);
        var kit = new java.util.HashMap<String, Integer>(Map.of("cobblestone", 32));
        if (i % 3 != 2) kit.put("stone_pickaxe", 1);
        SiteStage.kit(p, kit);
        if (i % 2 == 1) for (int slot = 0; slot < 36; slot++) if (p.getInventory().getItem(slot).isEmpty())
            p.getInventory().setItem(slot, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RAW_IRON, 64));
        run.why = List.of("step", "over", "dirt", "gravel").get(i % 4) + (i % 2 == 1 ? " full" : "") + (i % 3 == 2 ? " bare" : "");
        run.filled = run.why;
    }

    private void advance(MinecraftServer server, Run run, int now) {
        if (run.there >= 0) return;
        var p = SiteStage.player(server, run.agent);
        SiteStage.check(p != null && p.isAlive(), "Lost " + run.agent.alias());
        p.getFoodData().setFoodLevel(20);
        run.health = Math.min(run.health, p.getHealth());
        if (JOBS.contains(CASES.get(turn))) {
            job(run, p, now);
            return;
        }
        if (CASES.get(turn).equals("aside") && !run.back) {
            var way = aside(run.treads);
            if (run.led == null && p.onGround() && p.blockPosition().equals(way.getFirst())) {
                if (run.going != null) run.going.stop(p);
                run.going = null;
                run.led = new Walk(way.getLast(), 0.4);
            }
            if (run.led != null) {
                if (run.led.tick(p) == Skill.Outcome.RUNNING) return;
                run.led.stop(p);
                run.back = true;
            }
        }
        var top = run.treads.getLast();
        if (run.going == null) {
            if (p.onGround() && p.blockPosition().distSqr(top) <= 2) {
                run.there = now;
                return;
            }
            if (CASES.get(turn).equals("paths")) run.going = TrailWalk.toward(p, Vec3.atBottomCenterOf(top), 1);
            // The crew decides every 20 ticks what to do next.
            else if (now % 20 == 0 && CASES.get(turn).equals("cave") && !run.trail.returning())
                run.going = MinerWay.next(p, tasks, run.trail, top, run.calls++);
            if (run.going == null && now % 20 == 0 && run.trail.active()) {
                var decision = run.trail.retrace(tasks, p, false, true);
                run.going = decision == null ? null : decision.action();
            }
            if (run.going == null) return;
            run.legs++;
        }
        var result = run.going.tick(p);
        if (result == Skill.Outcome.RUNNING) return;
        if (result == Skill.Outcome.FAILED) {
            run.failed++;
            run.why = run.going.detail();
            if (run.failed <= 4) LOG.info("LAB_FAIL who={} filled={} tick={} at={} why={}", run.agent.alias(), run.filled, now, p.blockPosition().subtract(run.treads.getFirst()).toShortString(), run.why);
        }
        run.going.stop(p);
        run.going = null;
    }

    /** The crew remembers no way from here. Whoever is on a remembered one is let alone by the watch, and in the mine with the dams six people were not. */
    private static void forget(MinecraftServer server) {
        try {
            var known = TrailWalk.class.getDeclaredField("KNOWN");
            known.setAccessible(true);
            ((Map<?, ?>) known.get(null)).remove(server);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    /** One leg after the other as {@code Initiative} chooses them, done by {@link Tasks}. */
    private void job(Run run, EntityPlayerMPFake p, int now) {
        var top = run.treads.getLast();
        if (p.onGround() && p.getBlockY() >= top.getY()) {
            run.there = now;
            tasks.cancel(run.agent, p);
            return;
        }
        if (run.done != null) {
            if (run.done.status().equals("failed")) {
                run.failed++;
                run.failures++;
                run.why = run.done.detail();
                LOG.info("LAB_FAIL who={} tick={} at={} why={}", run.agent.alias(), now, p.blockPosition().subtract(run.treads.getFirst()).toShortString(), run.why);
            } else {
                run.failures = 0;
                run.why = "";
            }
            run.done = null;
            run.works = false;
        }
        if (run.works || Math.floorMod(now - run.agent.slot().hashCode(), 20) != 0) return;
        Skill next = null;
        var broken = run.trail.active() ? run.trail.last() : null;
        if (run.trail.blockedReturn(run.failures, run.why) && !MinerWay.around(p, run.trail, broken)) {
            var rescue = CaveAscent.rescue(p, tasks, run.turns++, true);
            if (rescue != null) {
                run.cuts++;
                next = run.trail.active() ? rescue.reconnect(run.trail) : rescue;
            }
        }
        if (next == null && run.trail.active()) {
            var decision = run.trail.retrace(tasks, p, false, true);
            next = decision == null ? null : decision.action();
        }
        if (next == null) next = CaveAscent.rescue(p, tasks, run.turns++, true);
        if (next == null) return;
        run.legs++;
        run.works = true;
        tasks.start(run.agent, p, java.util.UUID.randomUUID(), CASES.get(turn).equals("halt") ? new Halt(next, run.treads.get(run.treads.size() / 2).getY(), run) : next, done -> run.done = done);
    }

    /** The same climb, which stands still for a while when it has come up so far. */
    private static final class Halt implements Skill {
        private final Skill climb;
        private final int height;
        private final Run run;
        Halt(Skill climb, int height, Run run) { this.climb = climb; this.height = height; this.run = run; }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (p.getBlockY() >= height && p.onGround() && run.turns < REST) {
                run.turns++;
                Survival.inputs(p).stopMovement();
                return Outcome.RUNNING;
            }
            return climb.tick(p);
        }
        @Override public boolean leavesHoles() { return climb.leavesHoles(); }
        @Override public String detail() { return climb.detail(); }
        @Override public void stop(EntityPlayerMPFake p) { climb.stop(p); }
    }

    /** Rock round the upper half, so that whoever cuts a way of their own stays in it. */
    private static void hill(MinecraftServer server, List<BlockPos> treads) {
        var upper = treads.subList(treads.size() / 2, treads.size());
        int west = upper.stream().mapToInt(BlockPos::getX).min().orElseThrow() - 12, east = upper.stream().mapToInt(BlockPos::getX).max().orElseThrow() + 12;
        int north = upper.stream().mapToInt(BlockPos::getZ).min().orElseThrow() - 12, south = upper.stream().mapToInt(BlockPos::getZ).max().orElseThrow() + 12;
        for (var at : BlockPos.betweenClosed(west, upper.getFirst().getY() - 6, north, east, upper.getLast().getY() - 1, south)) {
            server.overworld().getChunk(at.getX() >> 4, at.getZ() >> 4);
            server.overworld().setBlock(at, Blocks.STONE.defaultBlockState(), 2 | 16);
        }
    }

    /** Three stones as {@link Dam} lays them: on the next tread, over it, and over the one behind it. The spring is in the side of the stair four treads farther up. */
    private void wall(MinecraftServer server, List<BlockPos> treads, boolean spring) {
        var level = server.overworld();
        int at = treads.size() / 2 + 1;
        for (var stone : List.of(treads.get(at + 1).above(treads.get(at + 1).getY() == treads.get(at).getY() ? 1 : 0), treads.get(at).above(), treads.get(at))) {
            level.setBlock(stone, Blocks.COBBLESTONE.defaultBlockState(), 2);
            tasks.claims().dams.laid(stone, true, server.getTickCount() - Dams.DRAINED);
            TrailWalk.changed(level, stone);
        }
        if (!spring) return;
        var up = treads.get(at + 4);
        var on = up.subtract(treads.get(at + 3));
        level.setBlock(up.relative(Direction.getApproximateNearest(on.getX(), 0, on.getZ()).getCounterClockWise()), Blocks.WATER.defaultBlockState(), 3);
    }

    /** From the bottom to the top. */
    private static List<BlockPos> treads(BlockPos foot, int shape, int high) {
        var treads = new ArrayList<BlockPos>(List.of(foot));
        var side = Direction.SOUTH;
        int rise = shape == 2 ? high / 2 : high;
        for (int i = 0; treads.getLast().getY() < foot.getY() + rise; i++) {
            if (shape == 1 && i > 0 && i % 6 == 0) side = side.getClockWise();
            var next = treads.getLast().relative(side);
            treads.add(shape == 2 && i % 8 >= 4 ? next : next.above());
        }
        return treads;
    }

    /** Level off the middle of the stair, to the side that the mine does not turn to. */
    private static List<BlockPos> aside(List<BlockPos> treads) {
        int middle = treads.size() / 2;
        var on = treads.get(middle + 1).subtract(treads.get(middle));
        var side = Direction.getApproximateNearest(on.getX(), 0, on.getZ()).getCounterClockWise();
        var way = new ArrayList<BlockPos>();
        for (int i = 0; i <= 8; i++) way.add(treads.get(middle).relative(side, i));
        return way;
    }

    /** Rock round it, and three blocks of air on every tread, as a miner cuts them. */
    private static void cut(MinecraftServer server, List<BlockPos> treads) {
        var level = server.overworld();
        var room = new HashSet<BlockPos>();
        for (var at : treads) for (int y = 0; y < 3; y++) room.add(at.above(y));
        var rock = new HashSet<BlockPos>();
        for (var at : treads) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = -1; y <= 3; y++) rock.add(at.offset(x, y, z));
        rock.removeAll(room);
        for (var at : rock) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, Blocks.STONE.defaultBlockState(), 2 | 16);
        }
        for (var at : room) level.setBlock(at, Blocks.AIR.defaultBlockState(), 2 | 16);
    }
}
