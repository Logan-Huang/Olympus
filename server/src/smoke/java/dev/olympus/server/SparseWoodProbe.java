package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One trip for {@code -PlabLogs=24} logs to trees that stand alone, all of them on the chart of the crew. At a house on a snow plain (seed 4, 28th December)
 * 37 trips to spruces 300 blocks away came home with 300 logs, ten to a trip that found any, and the house stood at 663 of 1,240 blocks after 20,000 ticks. Most of
 * them had turned round after the first spot that a mate had felled. {@code row}: six trees 50 blocks apart. {@code bare}: the same, and the first two spots
 * are felled already. {@code poor}: a single tree, and nothing else for miles. {@code near}: the row, 40 blocks from home.
 * How many logs come home, and after how many ticks? {@code -PlabReport=true} only prints the lines.
 */
public final class SparseWoodProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int FAR = Integer.getInteger("olympus.test.labFar", 230), LOGS = Integer.getInteger("olympus.test.labLogs", 24),
            LIMIT = Integer.getInteger("olympus.test.labTicks", 12_000), APART = 700, STEP = 50;
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CASES = List.of("row", "bare", "poor", "near"), WOODS = List.of("spruce", "birch", "jungle", "acacia");

    private static final class Lane {
        final Agent agent;
        final String name, wood;
        final BlockPos home;
        final List<BlockPos> spots = new ArrayList<>();
        MaterialTrip trip;
        Tasks.Completion end;
        int ticks, turned;
        Lane(int i) {
            agent = new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i));
            name = CASES.get(i);
            wood = WOODS.get(i);
            home = new BlockPos(100, SiteStage.FLOOR, i * APART);
            int far = name.equals("near") ? 40 : FAR;
            // To and fro across the line, so that no two of them are seen from one place.
            for (int k = 0; k < (name.equals("poor") ? 1 : 6); k++) spots.add(home.offset(far + (k & 1) * 20, 0, k * STEP - 60));
        }
        boolean stands(int spot) { return !name.equals("bare") || spot > 1; }
    }

    private final List<Lane> lanes = new ArrayList<>();
    private int waited, settle;

    @Override public int limit() { return LIMIT + 4_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (lanes.isEmpty()) {
            for (int i = 0; i < CASES.size(); i++) {
                lanes.add(new Lane(i));
                command.accept("spawn " + lanes.get(i).agent.alias());
            }
            return false;
        }
        var tasks = StockProbe.tasks();
        if (settle == 0) {
            SiteStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, lanes.stream().map(lane -> lane.agent).toList())) return false;
            for (var lane : lanes) stage(server, lane, command);
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
            settle = 1;
            return false;
        }
        if (settle++ < 60) return false;
        boolean over = true;
        for (var lane : lanes) {
            var p = SiteStage.player(server, lane.agent);
            SiteStage.check(p != null && p.isAlive(), "Lost " + lane.agent.alias());
            if (lane.trip == null) start(server, tasks, lane, p);
            if (lane.end != null || lane.ticks >= LIMIT) continue;
            over = false;
            lane.ticks++;
            if (lane.turned == 0 && lane.trip.homebound()) lane.turned = lane.ticks;
            if (lane.ticks % 400 == 0) LOG.info("LAB_PROGRESS case={} ticks={} at={} logs={} {}", lane.name, lane.ticks, p.blockPosition().subtract(lane.home).toShortString(), logs(p, lane), lane.trip.detail());
        }
        if (!over) return false;
        for (var lane : lanes) {
            int logs = logs(SiteStage.player(server, lane.agent), lane);
            LOG.info("LAB_RESULT sparse-wood case={} end={} logs={} ticks={} turned={} per_thousand={}", lane.name, lane.end == null ? "limit" : lane.end.status(), logs, lane.ticks, lane.turned,
                    String.format(Locale.ROOT, "%.2f", 1000.0 * logs / lane.ticks));
        }
        int row = logs(SiteStage.player(server, lanes.getFirst().agent), lanes.getFirst()), bare = logs(SiteStage.player(server, lanes.get(1).agent), lanes.get(1));
        SiteStage.check(REPORT || row >= LOGS - SupplyPlan.TREE && bare >= LOGS / 2, "Sparse wood: " + row + " and " + bare + " logs of " + LOGS + " came home");
        return true;
    }

    private static int logs(EntityPlayerMPFake p, Lane lane) { return p.getInventory().countItem(block(lane.wood + "_log").asItem()); }

    private static Block block(String id) { return BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(id)); }

    private static void stage(MinecraftServer server, Lane lane, Consumer<String> command) {
        command.accept("mode " + lane.agent.alias() + " manual");
        command.accept("combat " + lane.agent.alias() + " false");
        for (int i = 0; i < lane.spots.size(); i++) {
            var foot = lane.spots.get(i);
            server.overworld().getChunk(foot.getX() >> 4, foot.getZ() >> 4);
            if (lane.stands(i)) TwinStage.tree(server.overworld(), foot, block(lane.wood + "_log"), block(lane.wood + "_leaves"));
        }
        var p = SiteStage.player(server, lane.agent);
        SiteStage.kit(p, Map.of("stone_axe", 1, "bread", 16));
        SiteStage.put(p, lane.home);
    }

    private static void start(MinecraftServer server, Tasks tasks, Lane lane, EntityPlayerMPFake p) {
        // What other residents would have reported.
        for (var foot : lane.spots) tasks.claims().vision.forage.remember(lane.wood + "_log", foot.getX(), foot.getY() + 2, foot.getZ(), server.getTickCount());
        lane.trip = new MaterialTrip(tasks.claims(), p, lane.wood + "_log", LOGS, lane.home.offset(-6, 0, -6), lane.home.offset(6, 8, 6));
        tasks.start(lane.agent, p, UUID.randomUUID(), lane.trip, done -> lane.end = done);
    }
}
