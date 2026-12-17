package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable flat world only. Place a test player away from a witnessed home and cut an impassable trench. */
final class WaypointProbe {
    private enum Stage { SETUP, BEGIN, CANCEL, PAUSE, RETURN, EDGE, CANOPY }
    private Stage stage = Stage.SETUP;
    private BlockPos home;
    private Vec3 previous;
    private int elapsed, ticks, settled;
    private double detour;
    private boolean descended;
    private boolean centered;
    private int firstSwing;

    boolean tick(ServerPlayer actor, Consumer<String> command) {
        check(++ticks < 1050, "Home walk timeout at " + stage + " " + actor.position());
        elapsed++;
        var level = actor.level();
        if (previous != null && stage != Stage.PAUSE) {
            check(actor.position().distanceTo(previous) < 0.65, "Unphysical step on long walk");
            previous = actor.position();
        }
        switch (stage) {
            case SETUP -> {
                if (elapsed < 20 || !actor.onGround()) return false;
                home = actor.blockPosition().immutable();
                command.accept("sethome Atlas");
                for (var p : BlockPos.betweenClosed(home.east(29).north(7).below(2), home.east(30).south(7).below())) {
                    level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
                }
                for (var p : BlockPos.betweenClosed(home.east(11).north(5), home.east(11).south(5).above())) {
                    level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
                }
                for (var p : BlockPos.betweenClosed(home.east(48).north(8), home.east(58).south(8).above(2))) {
                    level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
                }
                actor.snapTo(Vec3.atBottomCenterOf(home.east(56).above(3)), 0, 0);
                actor.connection.resetPosition();
                stage = Stage.BEGIN;
            }
            case BEGIN -> {
                if (elapsed < 15 || !actor.onGround()) return false;
                previous = actor.position();
                command.accept("home Atlas");
                stage = Stage.CANCEL;
            }
            case CANCEL -> {
                if (actor.getX() > home.getX() + 51) return false;
                command.accept("stop Atlas");
                stage = Stage.PAUSE;
            }
            case PAUSE -> {
                if (elapsed == 12) previous = actor.position();
                if (elapsed < 32) return false;
                check(previous.distanceTo(actor.position()) < 0.01, "Long walk continued after stop");
                command.accept("resume Atlas");
                command.accept("home Atlas");
                stage = Stage.RETURN;
            }
            case RETURN -> {
                check(actor.getY() >= home.getY() && actor.isAlive(), "Walk entered the trench");
                if (actor.onGround() && actor.getY() == home.getY() && actor.getX() > home.getX() + 43) {
                    check(actor.getHealth() == actor.getMaxHealth(), "Three-block descent caused damage");
                    descended = true;
                }
                detour = Math.max(detour, Math.abs(actor.getZ() - home.getZ() - 0.5));
                if (actor.position().distanceTo(Vec3.atBottomCenterOf(home)) > 1.35) return false;
                if (++settled < 12) return false;
                check(descended && detour >= 7.5 && actor.getDeltaMovement().horizontalDistance() < 0.025,
                        "Did not detour and settle at home");
                LoggerFactory.getLogger("olympus-test").info(
                        "WAYPOINTS home=true stop=true descent=3 startDistance=56 detour={} ticks={}", detour, ticks);
                previous = null;
                settled = 0;
                stage = Stage.EDGE;
            }
            case EDGE -> {
                // Reproduce standing partly over the rim of a remaining stump after a harvest.
                var stump = home.east(7);
                if (elapsed == 1) {
                    level.setBlockAndUpdate(stump, Blocks.OAK_LOG.defaultBlockState());
                    actor.snapTo(Vec3.atBottomCenterOf(stump.above()).add(-0.58, 0, 0), 0, 0);
                    actor.connection.resetPosition();
                }
                if (elapsed == 15) {
                    check(actor.onGround() && actor.getY() == home.getY() + 1
                            && actor.getX() < stump.getX(), "Edge fixture is invalid");
                    previous = actor.position();
                    command.accept("home Atlas");
                }
                if (actor.getX() >= stump.getX() + 0.15 && actor.onGround()) centered = true;
                if (elapsed <= 15 || actor.position().distanceTo(Vec3.atBottomCenterOf(home)) > 1.35) return false;
                if (++settled < 12) return false;
                check(centered && actor.getHealth() == actor.getMaxHealth(), "No safe return to the support");
                LoggerFactory.getLogger("olympus-test").info("EDGE centered=true returned=true");
                previous = null;
                stage = Stage.CANOPY;
            }
            case CANOPY -> { return canopy(actor, command); }
        }
        elapsed = 0;
        return false;
    }

    /** A hidden trunk capped by one natural leaf beside the player's footing. Other leaves are placed. */
    private boolean canopy(ServerPlayer actor, Consumer<String> command) {
        var level = actor.level();
        var top = home.east(78).above(3);
        if (elapsed == 1) {
            for (int i = 1; i <= 3; i++) level.setBlockAndUpdate(top.north().below(i), Blocks.OAK_LOG.defaultBlockState());
            for (var cell : BlockPos.betweenClosed(top.north().west(), top.south().east())) {
                boolean natural = cell.equals(top) || cell.equals(top.north());
                level.setBlockAndUpdate(cell, Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, natural ? 2 : 7)
                        .setValue(BlockStateProperties.PERSISTENT, !natural));
            }
            actor.snapTo(Vec3.atBottomCenterOf(top.above()), 0, 0);
            actor.connection.resetPosition();
        }
        if (elapsed == 22) command.accept("gather Atlas 1");
        if (actor.isSwinging() && firstSwing == 0) firstSwing = elapsed;
        if (!level.getBlockState(top.north()).isAir()) return false;
        check(firstSwing != 0 && elapsed - firstSwing >= 4, "Leaf removed without normal timing");
        for (var cell : BlockPos.betweenClosed(top.north().west(), top.south().east())) {
            if (!cell.equals(top.north())) check(level.getBlockState(cell).is(Blocks.OAK_LEAVES),
                    "Cut a placed leaf or removed footing");
        }
        check(actor.onGround() && actor.getHealth() == actor.getMaxHealth()
                && actor.getInventory().countItem(net.minecraft.world.item.Items.OAK_LOG) == 0,
                "Unsafe canopy cut or credited an unharvested log");
        command.accept("stop Atlas");
        LoggerFactory.getLogger("olympus-test").info("CANOPY naturalLeaf=true footing=true swingTicks={}",
                elapsed - firstSwing + 1);
        return true;
    }
}
