package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Somebody on a few steps out of a hole is pushed to the side in the middle of one, by a piston. From there the old way to
 * the end of that step leads over powder snow, over an edge of four blocks and over water. Nobody may go on along it. The
 * scene lays the ground and gives the piston its power, the shipped {@link HoleExit} does the rest.
 */
public final class PushedStepProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena");
    private static final int FEET = -51, LIMIT = 600;
    /** Ticks after the first step began. */
    private static final int[] PUSH = {1, 2, 3};

    private enum Beside { POWDER, EDGE, WATER }

    private static final class Lane {
        String alias;
        BlockPos mark;
        Beside beside;
        HoleExit exit;
        int ticks;
        boolean pushed, over;
        String fault;
        /** Where the body was in each of the first ticks, for a fault. */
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
            for (int i = 0; i < CREW.size(); i++) {
                command.accept("mode " + CREW.get(i) + " manual");
                command.accept("combat " + CREW.get(i) + " false");
                var lane = new Lane();
                lane.alias = CREW.get(i);
                lane.beside = Beside.values()[i];
                lane.mark = new BlockPos(-30 + 24 * i, FEET, -20);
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
        if (++round < PUSH.length) {
            stage(server);
            return false;
        }
        TwinStage.check(REPORT || faults.isEmpty(), "Went on after a push: " + faults);
        return true;
    }

    private void step(MinecraftServer server, Lane lane) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI." + lane.alias);
        TwinStage.check(p != null, lane.alias + " has left");
        // To the east, along the wall. The steps are those of somebody whom nothing holds and who still gets nowhere.
        if (lane.exit == null) lane.exit = new HoleExit(StockProbe.tasks().claims(), Vec3.atBottomCenterOf(lane.mark.east(20))).stroll();
        if (lane.ticks++ == PUSH[round]) p.level().setBlock(lane.mark.north(2), Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
        var result = lane.exit.tick(p);
        lane.pushed |= p.getZ() >= lane.mark.getZ() + 1.1;
        if (lane.ticks <= 20) lane.trail.append(String.format(java.util.Locale.ROOT, " %d:%.2f,%.2f,%.2f%s", lane.ticks, p.getX() - lane.mark.getX(),
                p.getY() - FEET, p.getZ() - lane.mark.getZ(), p.onGround() ? "" : "^"));
        if (NavGrounds.trespass(p)) lane.fault = "in powder snow";
        if (p.isInWater()) lane.fault = "in the water";
        if (p.getY() < FEET - 0.5) lane.fault = "over the edge";
        if (result == Skill.Outcome.RUNNING && lane.fault == null && lane.ticks < LIMIT) return;
        String who = lane.beside + " push@" + PUSH[round];
        if (lane.fault == null && !lane.pushed) lane.fault = "never pushed";
        if (lane.fault == null && result != Skill.Outcome.SUCCESS) lane.fault = result + " " + lane.exit.detail();
        LOG.info("LAB_RESULT scene=pushedstep case={} ticks={} at={} end={}", who, lane.ticks, p.position().subtract(Vec3.atLowerCornerOf(lane.mark)),
                lane.fault == null ? "safe" : lane.fault);
        if (lane.fault != null) {
            faults.add(who + ": " + lane.fault);
            LOG.info("LAB_TRAIL scene=pushedstep case={}{}", who, lane.trail);
        }
        lane.exit.stop(p);
        lane.over = true;
    }

    /** Test staging only: a path along a wall with something deep on its other side, and a piston in the wall behind the start. */
    private void stage(MinecraftServer server) {
        settle = 30;
        for (var lane : lanes) {
            var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI." + lane.alias);
            ServerLevel level = p.level();
            for (int x = -6; x <= 9; x++) for (int z = -4; z <= 7; z++) for (int y = -6; y <= 3; y++)
                level.setBlock(lane.mark.offset(x, y, z), (y < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
            for (int x = -1; x <= 9; x++) for (int y = 0; y < 3; y++)
                if (x != 0) level.setBlock(lane.mark.offset(x, y, -1), Blocks.STONE.defaultBlockState(), 2);
            for (int x = 1; x <= 9; x++) for (int z = 1; z <= 4; z++) for (int y = -4; y < 0; y++)
                level.setBlock(lane.mark.offset(x, y, z), (switch (lane.beside) {
                    case POWDER -> Blocks.POWDER_SNOW;
                    case EDGE -> Blocks.AIR;
                    case WATER -> Blocks.WATER;
                }).defaultBlockState(), 2);
            level.setBlock(lane.mark.north(), Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.SOUTH), 2);
            p.snapTo(Vec3.atBottomCenterOf(lane.mark), -90, 0);
            p.setDeltaMovement(Vec3.ZERO);
            p.setHealth(20);
            p.getFoodData().setFoodLevel(20);
            lane.exit = null;
            lane.ticks = 0;
            lane.pushed = lane.over = false;
            lane.fault = null;
            lane.trail.setLength(0);
        }
    }
}
