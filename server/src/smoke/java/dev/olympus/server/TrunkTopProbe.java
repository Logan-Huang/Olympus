package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Residents who stand on the top log of a tree, eight or ten blocks up, with a crown and without one. A trip to a place on the
 * ground has to bring each of them down with bare hands and without a scratch. The last one stands on the end of a post that
 * carries boards, which is no tree and has to stay whole. The scene sets up the trunks and puts everybody on top.
 */
public final class TrunkTopProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int APART = 48, AWAY = 34, LIMIT = 5_000;

    private record Case(String name, int logs, boolean crown, boolean post) {}

    private static final List<Case> CASES = List.of(new Case("bare8", 8, false, false), new Case("bare10", 10, false, false),
            new Case("crown8", 8, true, false), new Case("crown10", 10, true, false), new Case("post", 6, false, true));

    private static final class Lane {
        final Case scene;
        final Agent agent;
        final BlockPos foot;
        Walk trip;
        Tasks.Completion end;
        int settle = 30, ticks, down;
        float lowest = 20;
        boolean over;

        Lane(Case scene, Agent agent, BlockPos foot) {
            this.scene = scene;
            this.agent = agent;
            this.foot = foot;
        }
        BlockPos goal() { return foot.offset(AWAY, 0, 0); }
        BlockPos top() { return foot.above(scene.logs); }
    }

    private final List<Lane> lanes = new ArrayList<>();
    private final List<String> wrong = new ArrayList<>();
    private boolean staged;
    private int waited;

    @Override public int limit() { return LIMIT + 4_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (lanes.isEmpty()) {
            for (int i = 0; i < CASES.size(); i++) {
                var agent = new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i));
                lanes.add(new Lane(CASES.get(i), agent, new BlockPos(20, SiteStage.FLOOR, (i - 2) * APART)));
                command.accept("spawn " + agent.alias());
            }
            return false;
        }
        if (!staged) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
            staged = true;
            server.tickRateManager().setTickRate(100);
            // The leaves must not wither while somebody stands in them.
            server.overworld().getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
            for (var lane : lanes) {
                command.accept("mode " + lane.agent.alias() + " manual");
                command.accept("combat " + lane.agent.alias() + " false");
                raise(server.overworld(), lane);
                SiteStage.put(SiteStage.player(server, lane.agent), lane.top());
            }
            return false;
        }
        for (var lane : lanes) if (!lane.over) step(server, lane);
        if (lanes.stream().anyMatch(l -> !l.over)) return false;
        TwinStage.check(wrong.isEmpty(), "On a trunk: " + wrong);
        return true;
    }

    private void step(MinecraftServer server, Lane lane) {
        var p = SiteStage.player(server, lane.agent);
        if (lane.settle > 0) {
            lane.settle--;
            return;
        }
        if (lane.trip == null) {
            LOG.info("LAB_STEP trunk={} at={} stranded={}", lane.scene.name, p.blockPosition().subtract(lane.foot).toShortString(), TreeDescent.stranded(p));
            p.setHealth(20);
            p.getInventory().clearContent();
            // As a job of its own, so that the watch for holes looks after the body as in ordinary life.
            lane.trip = new Walk(lane.goal(), 1);
            StockProbe.tasks().start(lane.agent, p, UUID.randomUUID(), lane.trip, end -> lane.end = end);
        }
        lane.ticks++;
        lane.lowest = Math.min(lane.lowest, p.getHealth());
        if (lane.down == 0 && p.onGround() && p.getBlockY() <= lane.foot.getY()) lane.down = lane.ticks;
        if (lane.end == null && lane.ticks < (lane.scene.post ? 600 : LIMIT)) return;
        String outcome = lane.end == null ? "running" : lane.end.status();
        if (lane.end == null) StockProbe.tasks().cancel(lane.agent, p);
        lane.over = true;
        int left = 0;
        for (int y = 0; y < lane.scene.logs; y++) if (p.level().getBlockState(lane.foot.above(y)).is(Blocks.OAK_LOG)) left++;
        LOG.info("LAB_RESULT trunk={} result={} at={} down={} ticks={} logsLeft={} health={} detail=\"{}\"", lane.scene.name, outcome,
                p.blockPosition().subtract(lane.foot).toShortString(), lane.down, lane.ticks, left, lane.lowest, lane.trip.detail());
        if (lane.lowest < 20) wrong.add(lane.scene.name + " was hurt, health " + lane.lowest);
        if (lane.scene.post) {
            if (left != lane.scene.logs) wrong.add("somebody's post was cut");
        } else if (!outcome.equals("succeeded")) wrong.add(lane.scene.name + " did not arrive: " + lane.trip.detail());
    }

    private static void raise(ServerLevel level, Lane lane) {
        level.getChunk(lane.foot.getX() >> 4, lane.foot.getZ() >> 4);
        for (int y = 0; y < lane.scene.logs; y++) level.setBlock(lane.foot.above(y), Blocks.OAK_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
        if (lane.scene.post) for (var side : Direction.Plane.HORIZONTAL)
            level.setBlock(lane.foot.above(lane.scene.logs - 1).relative(side), Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_CLIENTS);
        if (lane.scene.crown) for (int y = lane.scene.logs - 4; y < lane.scene.logs; y++) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            if ((x != 0 || z != 0) && (y < lane.scene.logs - 1 || Math.abs(x) + Math.abs(z) <= 1)) level.setBlock(lane.foot.offset(x, y, z),
                    Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1), Block.UPDATE_CLIENTS);
    }
}
