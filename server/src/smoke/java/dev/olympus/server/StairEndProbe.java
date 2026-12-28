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
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Stairs in a hill that end in the rock. In a house of the 26th somebody followed such a stair up from Y 14 to Y 58, and was then sent to look for the stairs
 * home four times more from its last tread, with two mates waiting on the stair behind. Each of the twenty-five stands at the foot of a stair of ten treads
 * that ends twelve or five blocks under the grass, and gets the same errand as there, a new one 60 ticks after each failure. Every second one has the house for a
 * goal, the others any way out. Everybody has to stand on the grass. {@code -PlabReport=true} prints the numbers without judging them,
 * and {@code -PlabCase=look} only lets them look for the stairs, as before.
 */
public final class StairEndProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport"), LOOK = System.getProperty("olympus.test.labCase", "").equals("look");
    private static final int TIME = 2_400, TREADS = 10, PAUSE = 60;

    private static final class Run {
        final Agent agent;
        final BlockPos start;
        final int top;
        int there = -1, ends = -1, legs, failed, since;
        boolean works;
        String why = "";
        Tasks.Completion done;
        Run(Agent agent, BlockPos start, int top) { this.agent = agent; this.start = start; this.top = top; }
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
            var run = new Run(new Agent(slot, slot), new BlockPos(200 + 96 * i, SiteStage.FLOOR + 1, 200), TREADS + (i % 4 < 2 ? 12 : 5));
            hill(server.overworld(), run.start, run.top);
            SiteStage.kit(SiteStage.player(server, run.agent), Map.of("iron_pickaxe", 1, "stone_pickaxe", 1, "oak_planks", 24, "stick", 8, "cobblestone", 128, "cooked_beef", 16));
            runs.add(run);
            return false;
        }
        if (now++ < 60) {
            for (var run : runs) SiteStage.put(SiteStage.player(server, run.agent), run.start);
            return false;
        }
        for (var run : runs) advance(server, run);
        if (now < TIME && runs.stream().anyMatch(r -> r.there < 0)) return false;
        for (var run : runs) {
            var p = SiteStage.player(server, run.agent);
            LOG.info("LAB_RESULT who={} goal={} over={} ends={} home={} legs={} failed={} hp={} at={} last={}", run.agent.alias(), house(run) ? "house" : "out", run.top - TREADS, run.ends, run.there, run.legs,
                    run.failed, p.getHealth(), p.blockPosition().subtract(run.start).toShortString(), run.why);
            tasks.cancel(run.agent, p);
        }
        long home = runs.stream().filter(r -> r.there >= 0).count();
        LOG.info("LAB_RESULT all home={}/{} ticks={} failed={}", home, runs.size(), runs.stream().mapToInt(r -> r.there < 0 ? TIME : r.there).sum(),
                runs.stream().mapToInt(r -> r.failed).sum());
        SiteStage.check(REPORT || home == runs.size(), runs.size() - home + " did not come home");
        return true;
    }

    private boolean house(Run run) { return runs.indexOf(run) % 2 == 0; }

    private void advance(MinecraftServer server, Run run) {
        if (run.there >= 0) return;
        var p = SiteStage.player(server, run.agent);
        SiteStage.check(p != null && p.isAlive(), "Lost " + run.agent.alias());
        int up = p.getBlockY() - run.start.getY();
        if (run.ends < 0 && up >= TREADS) run.ends = now;
        if (p.onGround() && up >= run.top) {
            run.there = now;
            tasks.cancel(run.agent, p);
            return;
        }
        if (run.done != null) {
            if (run.done.status().equals("failed")) {
                run.failed++;
                run.why = run.done.detail();
            }
            run.done = null;
            run.works = false;
            run.since = now;
        }
        if (run.works || !p.onGround() || now - run.since < PAUSE) return;
        var site = run.start.offset(60, run.top, 0);
        // As Initiative chooses it for somebody under ground who is not called, or not again.
        var errand = house(run) ? LoadedReturn.stairs(tasks, site) : LoadedReturn.passage(tasks, site, true);
        if (!LOOK) errand.orUp();
        run.legs++;
        run.works = true;
        tasks.start(run.agent, p, UUID.randomUUID(), errand, done -> run.done = done);
    }

    private static void hill(ServerLevel level, BlockPos start, int top) {
        for (int x = -6; x <= TREADS + 40; x++) for (int z = -10; z <= 10; z++) for (int y = -1; y < top; y++)
            put(level, start.offset(x, y, z), y == top - 1 ? Blocks.GRASS_BLOCK : Blocks.STONE);
        for (int tread = 0; tread <= TREADS; tread++) for (int up = 0; up <= 2; up++) put(level, start.offset(tread, tread + up, 0), Blocks.AIR);
        for (int up = 0; up <= 2; up++) put(level, start.relative(Direction.WEST).above(up), Blocks.AIR);
    }

    private static void put(ServerLevel level, BlockPos at, Block block) {
        level.getChunk(at.getX() >> 4, at.getZ() >> 4);
        level.setBlock(at, block.defaultBlockState(), 2 | 16);
    }
}
