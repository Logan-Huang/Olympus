package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
 * Called home from under a lake. In one house of the 26th three of nineteen cut a stair up to the bottom of a lake, shut each opening as they should, and then
 * failed at their own stone over the head, again and again, two of them until the house stood. Each of the twenty-five stands in a pocket nine blocks under
 * the bottom of a lake of their own and is called as the crew is, and again after every failure. The shore lies 5, 9, 15, 23 or 33 blocks off in the direction
 * of the site. The bottom is flat, goes up and down by a block, or is a layer of gravel. Everybody has to stand on the grass in the end, and nobody drowns.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class UnderLakeProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int TIME = 4_000, UNDER = 9, DEEP = 4, HALF = 10, TOP = UNDER + DEEP;
    private static final int[] SHORES = {5, 9, 15, 23, 33};
    private static final List<String> BOTTOMS = List.of("flat", "flat", "uneven", "uneven", "gravel");

    private static final class Run {
        final Agent agent;
        final BlockPos start;
        final int shore;
        final String bottom;
        final MinerCall.Calls calls = new MinerCall.Calls();
        final MineTrail trail = new MineTrail();
        int there = -1, legs, failed, wet;
        boolean works, dead;
        float health = 20;
        String first = "", why = "";
        Tasks.Completion done;
        Run(Agent agent, BlockPos start, int shore, String bottom) { this.agent = agent; this.start = start; this.shore = shore; this.bottom = bottom; }
    }

    private final List<Run> runs = new ArrayList<>();
    private Tasks tasks;
    private int ticks, now;

    @Override public int limit() { return TIME + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (runs.size() < Roster.SLOTS.size()) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            int i = runs.size();
            var slot = Roster.SLOTS.get(i);
            command.accept("mode " + slot + " manual");
            command.accept("combat " + slot + " false");
            var run = new Run(new Agent(slot, slot), new BlockPos(200 + 96 * i, SiteStage.FLOOR + 1, 200), SHORES[i % SHORES.length], BOTTOMS.get(i / SHORES.length));
            lake(server.overworld(), run, new Random(4_100 + i));
            SiteStage.kit(SiteStage.player(server, run.agent), Map.of("iron_pickaxe", 1, "stone_pickaxe", 1, "oak_planks", 24, "stick", 8, "cobblestone", 128, "cooked_beef", 16));
            runs.add(run);
            return false;
        }
        if (now++ < 60) {
            for (var run : runs) SiteStage.put(SiteStage.player(server, run.agent), run.start);
            return false;
        }
        for (var run : runs) advance(server, run);
        if (now < TIME && runs.stream().anyMatch(r -> r.there < 0 && !r.dead)) return false;
        for (var run : runs) {
            var p = SiteStage.player(server, run.agent);
            LOG.info("LAB_RESULT who={} shore={} bottom={} home={} legs={} failed={} wet={} hp={} at={} first={} last={}", run.agent.alias(), run.shore, run.bottom, run.dead ? "DEAD" : run.there,
                    run.legs, run.failed, run.wet, run.health, p == null ? "-" : p.blockPosition().subtract(run.start).toShortString(), run.first, run.why);
            if (p != null) tasks.cancel(run.agent, p);
        }
        long home = runs.stream().filter(r -> r.there >= 0).count(), dead = runs.stream().filter(r -> r.dead).count();
        LOG.info("LAB_RESULT all home={}/{} dead={} ticks={} failed={} wet={}", home, runs.size(), dead, runs.stream().mapToInt(r -> r.there < 0 ? TIME : r.there).sum(),
                runs.stream().mapToInt(r -> r.failed).sum(), runs.stream().mapToInt(r -> r.wet).sum());
        SiteStage.check(dead == 0, dead + " died");
        SiteStage.check(REPORT || home == runs.size(), runs.size() - home + " did not come home");
        return true;
    }

    private void advance(MinecraftServer server, Run run) {
        if (run.there >= 0 || run.dead) return;
        var p = SiteStage.player(server, run.agent);
        if (p == null || !p.isAlive()) {
            run.dead = true;
            return;
        }
        run.health = Math.min(run.health, p.getHealth());
        if (p.isUnderWater()) run.wet++;
        if (p.onGround() && !p.isInWater() && p.getBlockY() >= run.start.getY() + TOP) {
            run.there = now;
            tasks.cancel(run.agent, p);
            return;
        }
        if (run.done != null) {
            if (run.done.status().equals("failed")) {
                run.failed++;
                run.why = run.done.detail();
                if (run.first.isEmpty()) run.first = run.why;
            }
            run.done = null;
            run.works = false;
        }
        if (run.works || !p.onGround() || Math.floorMod(now - run.agent.slot().hashCode(), 20) != 0 || !run.calls.ready(p.getBlockY(), now)) return;
        // As the crew calls somebody, see Initiative.comeUp.
        var site = run.start.offset(run.shore + 60, TOP + 20, 0);
        var climb = MinerWay.next(p, tasks, run.trail, site, run.calls.called(p.getBlockY()));
        if (climb == null) {
            var back = run.trail.retrace(tasks, p, false, true);
            climb = back == null ? null : back.action();
        }
        if (climb == null) return;
        run.legs++;
        run.works = true;
        tasks.start(run.agent, p, UUID.randomUUID(), climb, done -> run.done = done);
    }

    private static void lake(ServerLevel level, Run run, Random random) {
        int back = HALF + 4, side = HALF + 3;
        for (int x = -back; x <= run.shore + 18; x++) for (int z = -side; z <= side; z++) {
            boolean lake = x > -HALF && x < run.shore && Math.abs(z) < HALF;
            int bottom = UNDER + (run.bottom.equals("uneven") ? random.nextInt(3) - 1 : 0);
            for (int y = -1; y < TOP; y++) put(level, run.start.offset(x, y, z), !lake || y < bottom ? y == TOP - 1 ? Blocks.GRASS_BLOCK : Blocks.STONE
                    : Blocks.WATER);
            if (lake && run.bottom.equals("gravel")) put(level, run.start.offset(x, bottom, z), Blocks.GRAVEL);
        }
        for (int up = 0; up <= 1; up++) for (var cell : List.of(run.start, run.start.relative(Direction.WEST))) put(level, cell.above(up), Blocks.AIR);
    }

    private static void put(ServerLevel level, BlockPos at, Block block) {
        level.getChunk(at.getX() >> 4, at.getZ() >> 4);
        level.setBlock(at, block.defaultBlockState(), 2 | 16);
    }
}
