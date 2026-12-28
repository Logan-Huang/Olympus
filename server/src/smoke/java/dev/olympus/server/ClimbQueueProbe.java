package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Four miners behind each other on one stair of 32 treads, on six stairs, and one alone. When a player ordered a house, 16 of 19 known ways home broke in the
 * upper half of the mines, where many come up at once: a tread on which somebody stands was taken for one that is gone, and after two of these each miner cut
 * a way of their own beside the stair.
 * {@code -PlabCase=halt} stops the first one for 60 ticks in the middle of the way. {@code -PlabCase=stuck} has the first one never go on from there, and
 * the three behind have to get out all the same.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class ClimbQueueProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int RISE = 32, TIME = 2_400, ROCK = Integer.getInteger("olympus.test.labRock", 12), HALT = 16, REST = 60;
    private static final List<String> CASES = List.of((System.getProperty("olympus.test.labCase", "").isBlank() ? "halt,stuck" : System.getProperty("olympus.test.labCase")).split(","));

    private static final class Run {
        final Agent agent;
        final int stair, place;
        final List<BlockPos> treads;
        final MineTrail trail = new MineTrail();
        Skill going;
        int there = -1, legs, failed, cuts, failures, turns, halted = -1;
        String why = "", last = "";
        /** Where the feet were last on the ground, and the greatest height since then. */
        double stood = Double.NaN;
        float health = 20;
        /** Where and at what in the last ticks, for the case that somebody is lost. */
        final java.util.ArrayDeque<String> been = new java.util.ArrayDeque<>();
        Run(Agent agent, int stair, int place, List<BlockPos> treads) { this.agent = agent; this.stair = stair; this.place = place; this.treads = treads; }
        BlockPos foot() { return treads.get(6 - 2 * place); }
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
        if (runs.size() < Roster.SLOTS.size()) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            int i = runs.size(), stair = i / 4;
            var slot = Roster.SLOTS.get(i);
            command.accept("mode " + slot + " manual");
            command.accept("combat " + slot + " false");
            var treads = i % 4 > 0 ? runs.getLast().treads : treads(new BlockPos(200 + 160 * stair, SiteStage.FLOOR + 6, 40 + 400 * turn), stair % 3);
            if (i % 4 == 0) cut(server, treads);
            var run = new Run(new Agent(slot, slot), stair, i % 4, treads);
            for (int n = treads.size() - 1; n >= 6 - 2 * run.place; n--) run.trail.record(treads.get(n));
            SiteStage.kit(SiteStage.player(server, run.agent), Map.of("cobblestone", 32, "stone_pickaxe", 1));
            runs.add(run);
            age = 0;
            return false;
        }
        if (age++ < 60) {
            for (var run : runs) SiteStage.put(SiteStage.player(server, run.agent), run.foot());
            return false;
        }
        int now = age - 60;
        for (var run : runs) advance(server, run, now);
        boolean stuck = CASES.get(turn).equals("stuck");
        if (now < TIME && runs.stream().anyMatch(r -> r.there < 0 && !(stuck && r.halted >= 0))) return false;
        int failed = 0, cuts = 0, up = 0, sum = 0, all = 0, hurt = 0;
        for (var run : runs) {
            var p = SiteStage.player(server, run.agent);
            if (run.health < 20) hurt++;
            LOG.info("LAB_RESULT who={} shape={} stair={} place={} ticks={} legs={} failed={} cuts={} hp={} at={} why={} last={}", run.agent.alias(), List.of("straight", "turns", "landings").get(run.stair % 3),
                    run.stair, run.place, run.there, run.legs, run.failed, run.cuts, p.getHealth(), p.blockPosition().subtract(run.treads.getFirst()).toShortString(), run.why, run.last);
            if (stuck && run.halted >= 0) continue;
            all++;
            failed += run.failed;
            cuts += run.cuts;
            sum += run.there < 0 ? TIME : run.there;
            if (run.there >= 0) up++;
        }
        LOG.info("LAB_RESULT all case={} up={}/{} ticks={} failed={} cuts={} hurt={}", CASES.get(turn), up, all, sum, failed, cuts, hurt);
        SiteStage.check(REPORT || up == all && cuts == 0, up + " of " + all + " up, " + cuts + " cut ways of their own, " + CASES.get(turn));
        runs.clear();
        return ++turn == CASES.size();
    }

    private void advance(MinecraftServer server, Run run, int now) {
        if (run.there >= 0) return;
        var p = SiteStage.player(server, run.agent);
        SiteStage.check(p != null && p.isAlive(), "Lost " + run.agent.alias() + " cuts=" + run.cuts + " foot=" + run.treads.getFirst().toShortString() + " been " + run.been);
        landing(run, p);
        if (now % 4 == 0) run.been.addLast(String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f %s", p.getX(), p.getY(), p.getZ(), run.going == null ? "-" : run.going.detail()));
        if (run.been.size() > 40) run.been.removeFirst();
        p.getFoodData().setFoodLevel(20);
        var top = run.treads.getLast();
        if (p.onGround() && p.getBlockY() >= top.getY()) {
            run.there = now;
            if (run.going != null) run.going.stop(p);
            // Out of the way of those who come after.
            SiteStage.put(p, top.offset(3 * run.place - 4, 0, 60));
            return;
        }
        // The first one of four, somewhere on the way.
        if (run.place == 0 && run.stair < 6 && run.halted < 0 && p.onGround() && p.getBlockY() >= run.treads.getFirst().getY() + HALT) run.halted = now;
        if (run.halted >= 0 && (CASES.get(turn).equals("stuck") || now < run.halted + REST)) {
            if (run.going != null) run.going.stop(p);
            run.going = null;
            return;
        }
        if (run.going == null) {
            // The crew decides every 20 ticks what to do next, not all in the same one.
            if (Math.floorMod(now - run.agent.slot().hashCode(), 20) != 0) return;
            // As Initiative does it.
            if (run.trail.blockedReturn(run.failures, run.last)) {
                var rescue = CaveAscent.rescue(p, tasks, run.turns++, true);
                if (rescue != null) {
                    run.cuts++;
                    LOG.info("LAB_CUT who={} at={} why={}", run.agent.alias(), p.blockPosition().toShortString(), run.last);
                    run.going = run.trail.active() ? rescue.reconnect(run.trail) : rescue;
                }
            }
            if (run.going == null) {
                var decision = run.trail.active() ? run.trail.retrace(tasks, p, false, true) : null;
                run.going = decision == null ? null : decision.action();
            }
            if (run.going == null && !run.trail.active()) {
                run.going = CaveAscent.rescue(p, tasks, run.turns++, true);
                if (run.going != null) {
                    run.cuts++;
                    LOG.info("LAB_CUT who={} at={} without a way, why={}", run.agent.alias(), p.blockPosition().toShortString(), run.last);
                }
            }
            if (run.going == null) return;
            run.legs++;
        }
        var result = run.going.tick(p);
        if (result == Skill.Outcome.RUNNING) return;
        if (result == Skill.Outcome.FAILED) {
            run.failed++;
            run.failures++;
            run.last = run.going.detail();
            if (run.why.isEmpty()) run.why = run.last;
        } else {
            run.failures = 0;
            run.last = "";
        }
        run.going.stop(p);
        run.going = null;
    }

    /** Somebody was once killed by a fall here. Every drop of more than three blocks says where from, at what, and how far the open side of the hill is. */
    private static void landing(Run run, carpet.patches.EntityPlayerMPFake p) {
        if (!p.onGround()) {
            run.stood = Double.isNaN(run.stood) ? p.getY() : Math.max(run.stood, p.getY());
            return;
        }
        if (!Double.isNaN(run.stood) && run.stood - p.getY() > 3) {
            int side = run.treads.stream().mapToInt(t -> Math.max(Math.abs(t.getX() - p.getBlockX()), Math.abs(t.getZ() - p.getBlockZ()))).min().orElseThrow();
            LOG.info("LAB_FALL who={} fell={} hp={} at={} fromStair={} rock={} at_foot={} doing={} been={}", run.agent.alias(), String.format(java.util.Locale.ROOT, "%.1f", run.stood - p.getY()),
                    p.getHealth(), p.blockPosition().toShortString(), side, ROCK, p.blockPosition().subtract(run.treads.getFirst()).toShortString(), run.going == null ? "-" : run.going.detail(), run.been);
        }
        run.stood = p.getY();
        run.health = Math.min(run.health, p.getHealth());
    }

    /** From the bottom to the top. */
    private static List<BlockPos> treads(BlockPos foot, int shape) {
        var treads = new ArrayList<BlockPos>(List.of(foot));
        var side = Direction.SOUTH;
        for (int i = 0; treads.getLast().getY() < foot.getY() + RISE; i++) {
            if (shape == 1 && i > 0 && i % 6 == 0) side = side.getClockWise();
            var next = treads.getLast().relative(side);
            treads.add(shape == 2 && i % 8 >= 4 ? next : next.above());
        }
        return treads;
    }

    /** A hill with the stair in it, three blocks of air on every tread, as a miner cuts them. Whoever cuts a way beside it stays in rock. */
    private static void cut(MinecraftServer server, List<BlockPos> treads) {
        var level = server.overworld();
        int y = treads.getFirst().getY(), top = treads.getLast().getY();
        int west = treads.stream().mapToInt(BlockPos::getX).min().orElseThrow() - ROCK, east = treads.stream().mapToInt(BlockPos::getX).max().orElseThrow() + ROCK;
        int north = treads.stream().mapToInt(BlockPos::getZ).min().orElseThrow() - ROCK, south = treads.stream().mapToInt(BlockPos::getZ).max().orElseThrow() + ROCK;
        for (var at : BlockPos.betweenClosed(west, y - 3, north, east, top - 1, south)) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, Blocks.STONE.defaultBlockState(), 2 | 16);
        }
        for (var at : treads) for (int up = 0; up < 3; up++) level.setBlock(at.above(up), Blocks.AIR.defaultBlockState(), 2 | 16);
        // Those who are up wait here.
        for (var at : BlockPos.betweenClosed(treads.getLast().offset(-6, -1, 58), treads.getLast().offset(8, -1, 62))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, Blocks.STONE.defaultBlockState(), 2 | 16);
        }
    }
}
