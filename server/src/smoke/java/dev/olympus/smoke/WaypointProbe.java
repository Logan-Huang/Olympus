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
    private enum Stage { SETUP, RIDGE, DIAGONAL, BEGIN, CANCEL, PAUSE, RETURN, EDGE, CANOPY, SHARED_EDGE, DESCEND }
    private final dev.olympus.server.CanopyRouteProbe crown = new dev.olympus.server.CanopyRouteProbe();
    private Stage stage = Stage.SETUP;
    private BlockPos home;
    private Vec3 previous;
    private boolean grounded;
    private int elapsed, ticks, settled;
    private double detour;
    private boolean descended;
    private boolean centered;
    private int firstSwing;
    private float yaw, maxTurn, totalTurn;
    private int diagonalTicks;
    private int sprintTicks;
    private int approachSprint;
    private int ridge, running, idle, longest, stride;
    private boolean crossed;

    boolean tick(ServerPlayer actor, Consumer<String> command) {
        if (stage == Stage.DESCEND) return crown.tick(actor, home);
        if (stage == Stage.SHARED_EDGE) return sharedEdge(actor, command);
        check(++ticks < 1050 + diagonalTicks + ridge, "Home walk timeout at " + stage + " " + actor.position());
        elapsed++;
        var level = actor.level();
        if (previous != null && stage != Stage.PAUSE) {
            var delta = actor.position().subtract(previous);
            // Check the jump impulse separately from horizontal travel on takeoff.
            // The original displacement bound still applies on every other tick.
            boolean launch = grounded && actor.isSprinting() && !actor.onGround()
                    && Math.abs(delta.y - .42) < 1e-5 && delta.horizontalDistance() < .65;
            check(delta.length() < 0.65 || launch, "Unphysical step on long walk " + stage + " delta=" + delta
                    + " tick=" + elapsed + " sprint=" + actor.isSprinting() + " from=" + previous);
            previous = actor.position();
        }
        grounded = actor.onGround();
        switch (stage) {
            case SETUP -> {
                if (elapsed < 20 || !actor.onGround()) return false;
                home = actor.blockPosition().immutable();
                command.accept("sethome Atlas");
                level.getServer().tickRateManager().setTickRate(75);
                for (var p : BlockPos.betweenClosed(home.west(27).north(25), home.west(20).north(10)))
                    level.setBlockAndUpdate(p, Blocks.GRASS_BLOCK.defaultBlockState());
                actor.snapTo(Vec3.atBottomCenterOf(home.west(43).north(31)), -50, 0);
                actor.connection.resetPosition();
                previous = actor.position();
                yaw = actor.getYRot();
                stage = Stage.RIDGE;
            }
            case RIDGE -> {
                check(++ridge < 900, "Stalled on a grass bank at " + actor.position());
                if (elapsed == 12) command.accept("home Atlas");
                if (elapsed < 13) return false;
                var angle = Math.abs(net.minecraft.util.Mth.wrapDegrees(actor.getYRot() - yaw));
                yaw = actor.getYRot();
                totalTurn += angle;
                maxTurn = Math.max(angle, maxTurn);
                if (actor.onGround() && actor.getY() == home.getY() + 1) crossed = true;
                if (actor.isSprinting()) {
                    running++;
                    longest = Math.max(longest, ++stride);
                } else stride = 0;
                if (actor.position().distanceTo(Vec3.atBottomCenterOf(home)) > 1.35) {
                    if (actor.getDeltaMovement().horizontalDistance() < 0.025) idle++;
                    return false;
                }
                if (++settled < 12) return false;
                check(crossed && actor.getHealth() == actor.getMaxHealth() && !actor.isSprinting(),
                        "Did not cross and brake safely");
                LoggerFactory.getLogger("olympus-test").info(
                        "RIDGE blocks=43x31 rise=1 sprint={} longest={} idle={} peakYaw={} totalYaw={} ticks={}",
                        running, longest, idle, maxTurn, totalTurn, ridge);
                check(running >= 110 && longest >= 45 && idle < 50 && ridge < 355,
                        "Too many starts and stops on the ridge");
                check(maxTurn <= 28.01 && totalTurn < 420, "Excessive turning on the ridge");
                settled = 0;
                maxTurn = totalTurn = 0;
                actor.snapTo(Vec3.atBottomCenterOf(home.east(12).south(12)), -30, 0);
                actor.connection.resetPosition();
                previous = actor.position();
                yaw = actor.getYRot();
                stage = Stage.DIAGONAL;
            }
            case DIAGONAL -> {
                check(++diagonalTicks < 135, "Stalled on open diagonal");
                if (elapsed == 12) command.accept("home Atlas");
                float angle = Math.abs(net.minecraft.util.Mth.wrapDegrees(actor.getYRot() - yaw));
                yaw = actor.getYRot();
                totalTurn += angle;
                maxTurn = Math.max(angle, maxTurn);
                check(maxTurn <= 28.01 && totalTurn <= 180, "Snapped or spun on an open walk");
                if (actor.isSprinting()) sprintTicks++;
                check(Math.abs((actor.getX() - home.getX()) - (actor.getZ() - home.getZ())) < 0.15,
                        "Turn took the walker off the safe diagonal");
                if (actor.position().distanceTo(Vec3.atBottomCenterOf(home)) > 1.35 || ++settled < 12) return false;
                check(totalTurn > 150 && actor.getDeltaMovement().horizontalDistance() < 0.025,
                        "Did not finish the turn and settle");
                check(sprintTicks >= 20 && !actor.isSprinting(), "No sustained sprint or failed to brake");
                LoggerFactory.getLogger("olympus-test").info("DIAGONAL blocks=12x12 peakYaw={} totalYaw={} sprint={} ticks={}",
                        maxTurn, totalTurn, sprintTicks, diagonalTicks);
                previous = null;
                settled = 0;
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
                if (!descended && actor.isSprinting()) approachSprint++;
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
                        "WAYPOINTS home=true stop=true descent=3 startDistance=56 detour={} approachSprint={} ticks={}",
                        detour, approachSprint, ticks - ridge);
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
        if (elapsed == 22) {
            yaw = actor.getYRot();
            command.accept("gather Atlas 1");
        }
        if (elapsed >= 22 && elapsed < 80)
            check(Math.abs(net.minecraft.util.Mth.wrapDegrees(actor.getYRot() - yaw)) < 0.01,
                    "Looking for a tree turned the player");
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
        command.accept("spawn Hermes");
        stage = Stage.SHARED_EDGE;
        elapsed = 0;
        settled = 0;
        return false;
    }

    /** Two workers stranded on opposite corners of the same support after a harvest.
     * Recorded offsets put both centers over the lower grass and both heels on the upper grass. */
    private boolean sharedEdge(ServerPlayer actor, Consumer<String> command) {
        var level = actor.level();
        var neighbor = level.getServer().getPlayerList().getPlayerByName("AI.Hermes");
        if (neighbor == null) return false;
        var lip = home.north(8);
        var west = lip.west(37);
        var southEdge = Vec3.atLowerCornerOf(lip.above()).add(0.699999988, 0, 1.067078);
        var westEdge = Vec3.atLowerCornerOf(lip.above()).add(-0.086894, 0, 0.300000012);
        check(++elapsed < 320, "Shared ledge stalled at " + actor.position() + " and " + neighbor.position());
        if (elapsed == 1) {
            neighbor.snapTo(Vec3.atBottomCenterOf(west));
            neighbor.connection.resetPosition();
            level.setBlockAndUpdate(lip, Blocks.GRASS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(lip.above(), Blocks.SHORT_GRASS.defaultBlockState());
            for (var pos : java.util.List.of(lip.north(), lip.east(), lip.south().east()))
                level.setBlockAndUpdate(pos, Blocks.GRASS_BLOCK.defaultBlockState());
            for (var pos : java.util.List.of(lip.south(), lip.west()))
                level.setBlockAndUpdate(pos.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
        }
        if (elapsed == 18) {
            command.accept("sethome Hermes");
            actor.snapTo(southEdge, 0, 0);
            neighbor.snapTo(westEdge, 90, 0);
            actor.connection.resetPosition();
            neighbor.connection.resetPosition();
            command.accept("resume Atlas");
        }
        if (elapsed == 30 || elapsed == 65) {
            check(actor.onGround() && neighbor.onGround() && actor.position().distanceTo(southEdge) < 0.01
                    && neighbor.position().distanceTo(westEdge) < 0.01, "Moved into danger on a shared ledge");
            if (elapsed == 65) {
                for (var pos : java.util.List.of(lip.south(), lip.west()))
                    level.setBlockAndUpdate(pos.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            }
            command.accept("home Atlas");
            command.accept("home Hermes");
        }
        if (elapsed <= 65) return false;
        check(actor.getHealth() == actor.getMaxHealth() && neighbor.getHealth() == neighbor.getMaxHealth()
                && !actor.getBoundingBox().intersects(neighbor.getBoundingBox()), "Unsafe shared ledge exit");
        if (!actor.onGround() || !neighbor.onGround() || actor.position().distanceTo(Vec3.atBottomCenterOf(home)) > 1.35
                || neighbor.position().distanceTo(Vec3.atBottomCenterOf(west)) > 1.35) return false;
        if (++settled < 12) return false;
        check(actor.getDeltaMovement().horizontalDistance() < 0.025
                && neighbor.getDeltaMovement().horizontalDistance() < 0.025, "Still moving at home");
        command.accept("remove Hermes");
        LoggerFactory.getLogger("olympus-test").info("SHARED_EDGE safe=true magmaRefused=true home=2 ticks={}", elapsed);
        stage = Stage.DESCEND;
        return false;
    }
}
