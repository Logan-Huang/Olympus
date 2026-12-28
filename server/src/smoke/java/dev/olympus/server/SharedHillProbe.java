package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Five miners each dig down into the same hill by their own decisions, a few blocks apart, so that their stairs meet and cut into each other as at the owner's
 * mine. After {@code CALL} ticks all are called home at once. Everything runs as jobs of the crew, under the eyes of {@link HoleWatch}. The hills, with their
 * veins, gravel and hollows, are the same ones in every run. {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class SharedHillProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int TOP = 90, DEEP = 60, WIDE = 34, SHARE = 5, CALL = 4_000, TIME = 9_000, VEINS_EACH = 500;
    private static final List<Block> VEINS = List.of(Blocks.COAL_ORE, Blocks.GRAVEL, Blocks.IRON_ORE, Blocks.AIR, Blocks.DIRT, Blocks.GRAVEL, Blocks.ANDESITE, Blocks.AIR);

    private static final class Run {
        final Agent agent;
        final BlockPos start;
        final MineTrail trail = new MineTrail();
        boolean works;
        Tasks.Completion done;
        int failures, turns, there = -1, legs, failed, cuts, treads, deep;
        String why = "", first = "";
        Run(Agent agent, BlockPos start) { this.agent = agent; this.start = start; }
    }

    private final List<Run> runs = new ArrayList<>();
    private Tasks tasks;
    private int ticks, now, hills;

    @Override public int limit() { return CALL + TIME + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (hills * SHARE < Roster.SLOTS.size()) {
            hill(server.overworld(), middle(hills), new Random(7_700 + hills));
            hills++;
            return false;
        }
        if (runs.isEmpty()) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            for (int i = 0; i < Roster.SLOTS.size(); i++) {
                var slot = Roster.SLOTS.get(i);
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                int n = i % SHARE;
                var run = new Run(new Agent(slot, slot), middle(i / SHARE).offset(n % 3 * 3 - 3, 0, n / 3 * 3));
                SiteStage.kit(SiteStage.player(server, run.agent), Map.of("iron_pickaxe", 1, "stone_pickaxe", 1, "oak_planks", 24, "stick", 8, "cobblestone", 16, "cooked_beef", 16));
                runs.add(run);
            }
        }
        if (now++ < 40) {
            for (var run : runs) SiteStage.put(SiteStage.player(server, run.agent), run.start);
            return false;
        }
        for (var run : runs) advance(server, run);
        if (now < CALL + TIME && runs.stream().anyMatch(r -> r.there < 0)) return false;
        for (var run : runs) {
            var p = SiteStage.player(server, run.agent);
            LOG.info("LAB_RESULT who={} treads={} deep={} home={} legs={} failed={} cuts={} hp={} at={} first={} last={}", run.agent.alias(), run.treads, run.deep,
                    run.there < 0 ? -1 : run.there - CALL, run.legs, run.failed, run.cuts, p.getHealth(), p.blockPosition().subtract(run.start).toShortString(), run.first, run.why);
            tasks.cancel(run.agent, p);
        }
        long late = runs.stream().filter(r -> r.failed > 0).count();
        LOG.info("LAB_RESULT all home={}/{} ticks={} treads={} failing={} failed={} cuts={}", runs.stream().filter(r -> r.there >= 0).count(), runs.size(),
                runs.stream().mapToInt(r -> r.there < 0 ? TIME : r.there - CALL).sum(), runs.stream().mapToInt(r -> r.treads).sum(), late, runs.stream().mapToInt(r -> r.failed).sum(),
                runs.stream().mapToInt(r -> r.cuts).sum());
        SiteStage.check(REPORT || late == 0, late + " could not go back the way they came");
        return true;
    }

    private void advance(MinecraftServer server, Run run) {
        if (run.there >= 0) return;
        var p = SiteStage.player(server, run.agent);
        SiteStage.check(p != null && p.isAlive(), "Lost " + run.agent.alias());
        p.getFoodData().setFoodLevel(20);
        boolean called = now >= CALL;
        if (now == CALL) {
            run.treads = run.trail.length();
            run.deep = TOP - p.getBlockY();
            tasks.cancel(run.agent, p);
            run.works = false;
            run.done = null;
            run.failures = run.turns = 0;
            run.why = "";
        }
        if (called && p.onGround() && p.getBlockY() >= TOP - 1) {
            run.there = now;
            tasks.cancel(run.agent, p);
            // At home they would go on. Here they would stand on the last tread, in the way of the next one.
            SiteStage.put(p, middle(0).offset(-60 - 2 * runs.indexOf(run), SiteStage.FLOOR - TOP, 0));
            return;
        }
        if (run.done != null) {
            if (run.done.status().equals("failed")) {
                run.failures++;
                run.why = run.done.detail();
                if (called) {
                    run.failed++;
                    if (run.first.isEmpty()) run.first = run.why;
                } else if (run.why.startsWith("prospecting") || run.failures >= 2) run.turns++;
            } else {
                run.failures = 0;
                run.why = "";
            }
            run.done = null;
            run.works = false;
        }
        if (run.works || !p.onGround() || Math.floorMod(now - run.agent.slot().hashCode(), 20) != 0) return;
        var next = called ? home(run, p) : dig(run, p);
        if (next == null) return;
        run.works = true;
        tasks.start(run.agent, p, UUID.randomUUID(), next, done -> run.done = done);
    }

    private Skill dig(Run run, EntityPlayerMPFake p) {
        run.trail.retrace(tasks, p, false, false);
        var next = Civilization.diamonds(run.agent, p, tasks, run.failures, run.turns, run.trail, null);
        return next == null ? null : next.action();
    }

    /** As {@code Initiative} chooses it for somebody who has been called. */
    private Skill home(Run run, EntityPlayerMPFake p) {
        run.legs++;
        var broken = run.trail.active() ? run.trail.last() : null;
        if (run.trail.blockedReturn(run.failures, run.why) && !MinerWay.around(p, run.trail, broken)) {
            var rescue = CaveAscent.rescue(p, tasks, run.turns++, true);
            if (rescue != null) {
                run.cuts++;
                return run.trail.active() ? rescue.reconnect(run.trail) : rescue;
            }
        }
        var back = run.trail.retrace(tasks, p, false, true);
        return back != null ? back.action() : CaveAscent.rescue(p, tasks, run.turns++, true);
    }

    private static BlockPos middle(int hill) { return new BlockPos(400 + 160 * hill, TOP, 400); }

    private static void hill(ServerLevel level, BlockPos middle, Random random) {
        for (var at : BlockPos.betweenClosed(middle.offset(-WIDE, -DEEP, -WIDE), middle.offset(WIDE, -1, WIDE))) put(level, at, Blocks.STONE);
        for (int n = 0; n < VEINS_EACH; n++) {
            var at = middle.offset(random.nextInt(2 * WIDE - 6) - WIDE + 3, -4 - random.nextInt(DEEP - 8), random.nextInt(2 * WIDE - 6) - WIDE + 3);
            var block = VEINS.get(random.nextInt(VEINS.size()));
            for (var cell : BlockPos.betweenClosed(at, at.offset(random.nextInt(3), random.nextInt(2), random.nextInt(3)))) put(level, cell, block);
        }
    }

    private static void put(ServerLevel level, BlockPos at, Block block) {
        level.getChunk(at.getX() >> 4, at.getZ() >> 4);
        level.setBlock(at, block.defaultBlockState(), 2 | 16);
    }
}
