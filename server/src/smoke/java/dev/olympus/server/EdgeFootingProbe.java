package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Two falls of seven blocks from crew scenes, with the bodies where they were. Somebody hangs over the eaves with two hundredths
 * of a block on the lower half of a stair, and somebody hangs on the corner of a pillar that a mate takes down. Both looked for a
 * way out of a hole from there. The scene lays the ground, the shipped {@link HoleExit} and pillar do the rest.
 */
public final class EdgeFootingProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena", "Ares");
    private static final int FLOOR = -51, HIGH = 7, LIMIT = 600, REST = 40, ROUNDS = 3;

    private enum Spot { EAVES, CORNER, SHARED }

    private static final class Lane {
        Spot spot;
        String alias, mate;
        BlockPos mark;
        final Set<BlockPos> scaffold = new HashSet<>();
        HoleExit exit;
        SchematicBuild.SchematicPillar pillar;
        int exits, ticks, rest;
        double from;
        boolean over;
        String fault;
        final StringBuilder trail = new StringBuilder();
    }

    private final List<Lane> lanes = new ArrayList<>();
    private final List<String> faults = new ArrayList<>();
    private int waited, round, settle;
    private boolean called;

    @Override public int limit() { return 20_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            for (var alias : CREW) command.accept("spawn " + alias);
            return false;
        }
        if (lanes.isEmpty()) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (list.getPlayerCount() < CREW.size() || list.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
            for (var alias : CREW) {
                command.accept("mode " + alias + " manual");
                command.accept("combat " + alias + " false");
            }
            for (var spot : Spot.values()) {
                var lane = new Lane();
                lane.spot = spot;
                lane.alias = CREW.get(spot.ordinal());
                lane.mate = spot == Spot.SHARED ? CREW.get(3) : null;
                lane.mark = new BlockPos(-30 + 24 * spot.ordinal(), FLOOR + HIGH, -20);
                lanes.add(lane);
            }
            stage(server);
            return false;
        }
        if (settle > 0) {
            settle--;
            return false;
        }
        for (var lane : lanes) if (!lane.over) step(server, lane);
        if (!lanes.stream().allMatch(l -> l.over)) return false;
        if (++round < ROUNDS) {
            stage(server);
            return false;
        }
        TwinStage.check(REPORT || faults.isEmpty(), "Fell off the edge: " + faults);
        return true;
    }

    private static EntityPlayerMPFake body(MinecraftServer server, String alias) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI." + alias);
        TwinStage.check(p != null, alias + " has left");
        return p;
    }

    private void step(MinecraftServer server, Lane lane) {
        var p = body(server, lane.alias);
        // As in the crew: out of the hole first, and up out of the wall when that has failed.
        if (lane.exit != null && lane.exit.tick(p) != Skill.Outcome.RUNNING || lane.exit == null && lane.exits == 0) {
            if (lane.exit != null) {
                lane.trail.append(" [").append(lane.exit.detail()).append(']');
                lane.exit.stop(p);
            }
            boolean again = lane.exits == 0 || lane.exits == 1 && !"out of the hole".equals(lane.exit.detail());
            lane.exit = again ? new HoleExit(StockProbe.tasks().claims(), null) : null;
            if (again && lane.exits++ == 0) lane.exit.room(SitePocket.ROOM);
        }
        boolean lowered = lane.mate == null;
        if (lane.mate != null) {
            var mate = body(server, lane.mate);
            if (lane.pillar == null) lane.pillar = SchematicBuild.SchematicPillar.down(StockProbe.tasks().claims(), lane.scaffold,
                    lane.mark.below(HIGH), cell -> false, (who, cell) -> false);
            lowered = lane.scaffold.isEmpty();
            if (!lowered && lane.pillar.tick(mate) != Skill.Outcome.RUNNING) {
                lane.trail.append(" [mate ").append(lane.pillar.detail()).append(']');
                lane.pillar.stop(mate);
                lane.pillar = null;
            }
        }
        if (lane.ticks++ % 10 == 0 && lane.trail.length() < 1_500) lane.trail.append(String.format(Locale.ROOT, " %d:%.2f,%.2f,%.2f%s", lane.ticks,
                p.getX() - lane.mark.getX(), p.getY() - lane.mark.getY(), p.getZ() - lane.mark.getZ(), p.onGround() ? "" : "^"));
        // More than three blocks at once cost health. Down a pillar it is one at a time.
        if (p.onGround()) {
            if (lane.from - p.getY() > 3) lane.fault = String.format(Locale.ROOT, "fell %.1f", lane.from - p.getY());
            lane.from = p.getY();
        }
        if (lane.exit == null && lowered) lane.rest++;
        if (lane.fault == null && lane.rest < REST && lane.ticks < LIMIT) return;
        if (lane.fault == null && lane.rest < REST) lane.fault = "not done";
        LOG.info("LAB_RESULT scene=edgefooting case={} round={} ticks={} end={}", lane.spot, round, lane.ticks, lane.fault == null ? "safe" : lane.fault);
        LOG.info("LAB_TRAIL scene=edgefooting case={}{}", lane.spot, lane.trail);
        if (lane.fault != null) faults.add(lane.spot + " " + round + ": " + lane.fault);
        if (lane.exit != null) lane.exit.stop(p);
        if (lane.pillar != null) lane.pillar.stop(body(server, lane.mate));
        lane.over = true;
    }

    /** Test staging only. The mark is the block at the edge: the stair at the corner of the eaves, or the top of the pillar. */
    private void stage(MinecraftServer server) {
        settle = 30;
        for (var lane : lanes) {
            var p = body(server, lane.alias);
            ServerLevel level = p.level();
            for (int x = -6; x <= 9; x++) for (int z = -6; z <= 7; z++) for (int y = -HIGH - 1; y <= 5; y++)
                level.setBlock(lane.mark.offset(x, y, z), (y < -HIGH ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
            lane.scaffold.clear();
            double x, y, z;
            if (lane.spot == Spot.EAVES) {
                for (int i = 0; i <= 6; i++) {
                    level.setBlock(lane.mark.offset(i, 0, 0), Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH), 2);
                    level.setBlock(lane.mark.offset(i, 1, 1), Blocks.SPRUCE_PLANKS.defaultBlockState(), 2);
                    if (i >= 2) for (int down = 0; down <= HIGH; down++) level.setBlock(lane.mark.offset(i, -down, 1), Blocks.STONE_BRICKS.defaultBlockState(), 2);
                }
                x = -0.29;
                y = 0.5;
                z = -0.28;
            } else {
                for (int down = 0; down <= HIGH; down++) {
                    var cell = lane.mark.below(down);
                    level.setBlock(cell, Blocks.DIRT.defaultBlockState(), 2);
                    if (lane.mate != null) lane.scaffold.add(cell);
                }
                x = -0.18;
                y = 1;
                z = -0.21;
            }
            put(p, lane.mark, x, y, z);
            if (lane.mate != null) put(body(server, lane.mate), lane.mark, 0.6, 1, 0.57);
            lane.from = p.getY();
            lane.exit = null;
            lane.pillar = null;
            lane.exits = lane.ticks = lane.rest = 0;
            lane.over = false;
            lane.fault = null;
            lane.trail.setLength(0);
        }
    }

    private static void put(EntityPlayerMPFake p, BlockPos mark, double x, double y, double z) {
        Survival.inputs(p).stopMovement();
        p.snapTo(new Vec3(mark.getX() + x, mark.getY() + y, mark.getZ() + z), 0, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.setHealth(20);
        p.getFoodData().setFoodLevel(20);
    }
}
